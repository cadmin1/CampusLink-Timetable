package cn.campuslink.app.data.import.pdf

import cn.campuslink.app.data.import.ImportField
import cn.campuslink.app.data.import.RawSheet
import cn.campuslink.app.data.import.TimetableImport

/**
 * 把 PDF 页面上的文本**重建成表格**，再交给导入引擎。
 *
 * ## 为什么中间要过一层 RawSheet
 *
 * 因为"列映射 → 字段解析 → 校验 → 去重 → 冲突"这套规则必须只有一份。
 * 如果 PDF 直接产出课程对象，就等于有第二套解析/校验实现，
 * 迟早出现"PDF 导入的说没冲突、手动添加的说冲突"这种无法信任的分裂。
 *
 * 所以 PDF 的职责到此为止：**还原出一张表**。表怎么读，交给 [TimetableImport]。
 *
 * ## 表格重建策略：锚点驱动，不靠绝对坐标
 *
 * 教务系统导出的 PDF 布局各异（列宽、边距、页宽都不同），用"x 小于某值就是
 * 第一列"这种硬编码阈值只能适配一所学校。这里改为：
 *
 * 1. **按 y 聚行**（差值 < [ROW_TOLERANCE] 视为同一行）
 * 2. **天锚点**：`星期一`/`周三` 这类文本是行内最可靠的锚
 * 3. 行内**按 x 排序**，锚点右侧依次是 节次 → 课程名 → 详情
 * 4. 没有锚点但含 `周数:`/`地点:` 等键值对的行，归属其上最近的数据行
 *    （iText 常把课程名与详情分在两个 BT 块里，y 相差几个点）
 *
 * 纯 JVM 逻辑，无 Android 依赖，可单元测试。
 */
object PdfTimetable {

    /** 同一行的 y 容差（pt）。仅在无线框表格时使用。 */
    private const val ROW_TOLERANCE = 3.5f

    /** 课程名里的类型符号（图例：★讲课 ☆实验 ◆上机 ■实践 〇课外） */
    private val TYPE_SYMBOLS = charArrayOf('★', '☆', '◆', '■', '〇', '●', '◎', '△', '▲', '◇')

    private val DAY_ANCHOR = Regex("^(星期|周|礼拜)[一二三四五六日天]$")
    private val PERIOD_CELL = Regex("^\\d{1,2}\\s*([-~—－]\\s*\\d{1,2})?$")
    private val DETAIL_KEY =
        Regex("周数\\s*[:：]|地点\\s*[:：]|教师\\s*[:：]|教室\\s*[:：]|教学班|考核")

    /** PDF 产出的表头（固定 8 列，映射也固定，用户在预览页仍可改） */
    val HEADERS = listOf("课程名", "星期", "起始节次", "结束节次", "周次", "教室", "教师", "备注")

    /** PDF 读取器的固定列映射 */
    val MAPPING: Map<ImportField, Int> = mapOf(
        ImportField.COURSE_NAME to 0,
        ImportField.DAY_OF_WEEK to 1,
        ImportField.PERIOD_START to 2,
        ImportField.PERIOD_END to 3,
        ImportField.WEEKS to 4,
        ImportField.CLASSROOM to 5,
        ImportField.TEACHER to 6,
        ImportField.NOTE to 7,
    )

    /** 一行的分类 */
    private enum class RowKind { DATA, DETAIL, OTHER, META }

    private class Row(
        val kind: RowKind,
        val runs: List<TextRun>,
        /** 这一行属于星期几（由星期列矩形推断，支持合并单元格） */
        val day: Int? = null,
        /**
         * 同格上一行带传下来的节次文本（如 "6-8"）。
         *
         * PDF 里同一时段排了多门课时，只有第一门标了节次，
         * 后面的行带里没有 —— 不继承就会整行报"缺节次"。
         */
        val inheritedPeriod: String? = null,
    ) {
        val y: Float get() = runs.firstOrNull()?.y ?: 0f
        val text: String get() = runs.joinToString(" ") { it.text.trim() }
    }

    /**
     * 页面 → RawSheet。
     *
     * 解析不出任何课程时返回空表而不是抛异常：用户该看到的是
     * "没识别出课程，换个文件或手动录入"，而不是一个错误栈。
     */
    /**
     * 多页 -> 一张表。
     *
     * 表格排版（行=节次、列=星期几）常把节次拆到第二页，且第二页
     * **不带表头**，所以列位置要从第一页继承过来。
     * 行式排版每页独立解析，直接追加。
     */
    fun toRawSheets(pages: List<PdfPage>): RawSheet {
        val out = mutableListOf<List<String>>()
        var carried: List<DayColumn>? = null
        for (page in pages) {
            val table = tryTableLayout(page, carried)
            if (table != null) {
                out.addAll(table.rows)
                carried = table.columns
            } else {
                out.addAll(toRawSheet(page).rows)
            }
        }
        return RawSheet(
            headers = HEADERS,
            rows = out,
            encoding = "UTF-16BE(inferred)/PDF",
            fileType = "PDF",
        )
    }

    /** 表格排版里"星期几"的列 */
    private data class DayColumn(val day: Int, val lo: Float, val hi: Float)

    private data class TableResult(
        val rows: List<List<String>>,
        val columns: List<DayColumn>,
    )

    /**
     * 尝试按**转置表格**解析：行是节次、列是星期几。
     *
     * 典型排版（教务系统导出的那种横向表）：
     *
     * ```
     * 时间段 节次 | 星期一 | 星期二 | ... | 星期日
     *        1    | 人工智能应用导论*
     *             |   (1-2节)1-16周/场地:3C226/教师:冯志林/教学班:...
     * ```
     *
     * 与行式排版的区别：课程名和详情在**同一列的不同行**，
     * 而且一门课常常跨多个节次行（合并单元格）。
     * 所以不能按行聚，要**按列取整段文本再切分**。
     *
     * 判定条件：页面上能找到 >=5 个"星期X"表头且大致等距。
     * 行式排版（每行一个 `星期一 6-8 课程名`）不会误触发。
     */
    private fun tryTableLayout(page: PdfPage, carried: List<DayColumn>?): TableResult? {
        val dayNames = listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
        val headers = page.runs
            .filter { r -> dayNames.any { r.text.trim() == it } }
            .sortedBy { it.x }
        if (headers.size < 5) {
            // 没有表头但带了上一页的列 → 表格的续页，沿用列位置。
            // 教务系统把节次拆到第二页时第二页不带表头，不继承就会整页丢课。
            val cols = carried ?: return null
            return parseTablePage(page, cols)
        }

        // 列宽：相邻表头的间距（等距表格）
        val xs = headers.map { it.x }
        val span = if (headers.size > 1) (xs.last() - xs.first()) / (headers.size - 1) else 0f
        if (span <= 1f) return null
        val midpoints = (0 until headers.size - 1).map { (xs[it] + xs[it + 1]) / 2f }

        val columns = headers.mapIndexed { i, r ->
            val day = dayNames.indexOfFirst { r.text.trim() == it } + 1
            val lo = midpoints.getOrNull(i - 1) ?: (xs[i] - span * 0.35f)
            val hi = midpoints.getOrNull(i) ?: (xs[headers.size - 1] + span * 0.75f)
            DayColumn(day, lo, hi)
        }
        return parseTablePage(page, columns)
    }

    /** 用给定列解析一页表格的数据区 */
    private fun parseTablePage(page: PdfPage, columns: List<DayColumn>): TableResult {
        val headerY = page.runs
            .filter { r -> listOf("星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日")
                .any { r.text.trim() == it } }
            .maxOfOrNull { it.y }

        // 数据区在表头**下方**。注意 PDF 的 y 轴向上 —— y 小才是页面下方，
        // 所以"表头以下"是 y < headerY - 2f（写反了会把数据全滤掉，实测踩过）。
        // 续页没有表头，整页都是数据。
        val dataRuns = page.runs.filter {
            it.text.isNotBlank() && (headerY == null || it.y < headerY - 2f)
        }

        val rows = mutableListOf<List<String>>()
        for (col in columns) {
            val cell = dataRuns
                .filter { it.x >= col.lo && it.x < col.hi }
                // y 降序：PDF y 轴向上，先处理页面顶部
                .sortedWith(compareByDescending<TextRun> { it.y }.thenBy { it.x })
            if (cell.isEmpty()) continue
            rows.addAll(parseTableColumn(cell, col.day))
        }
        return TableResult(rows, columns)
    }

    /**
     * 解析表格里**一列**的文本 -> 若干行。
     *
     * 步骤：
     * 1. 按 y 聚成"视觉行"（同一 y 的 run 连起来）
     * 2. 找课程名行：短、含类型符号、不含 '/'（详情行才有 '/'）
     * 3. 从一个课名行到下一个课名行之间是一个课程块
     * 4. 块内找 `(n-m节)` 拿节次，其余按既有规则解析详情
     */
    private fun parseTableColumn(cell: List<TextRun>, day: Int): List<List<String>> {
        val lines = mutableListOf<MutableList<TextRun>>()
        for (run in cell) {
            val last = lines.lastOrNull()
            if (last != null && kotlin.math.abs(last[0].y - run.y) <= ROW_TOLERANCE) {
                last.add(run)
            } else {
                lines.add(mutableListOf(run))
            }
        }
        val texts = lines.map { group ->
            group.sortedBy { it.x }.joinToString(" ") { it.text.trim() }
        }

        val nameIdx = texts.withIndex().filter { (_, t) -> isCourseNameLine(t) }.map { it.index }
        if (nameIdx.isEmpty()) return emptyList()

        val out = mutableListOf<List<String>>()
        nameIdx.forEachIndexed { k, start ->
            val end = nameIdx.getOrNull(k + 1) ?: texts.size
            val block = texts.subList(start, end).joinToString(" ")

            val period = PERIOD_IN_CELL.find(block) ?: return@forEachIndexed
            // 第 2、3 组在"单节次"（如 `(3节)`）时是空串，不能直接 groupValues[3]
            // （组不存在时 Kotlin 抛 IndexOutOfBounds，实测崩过）
            val g1 = period.groupValues.getOrNull(1).orEmpty()
            val g2 = period.groupValues.getOrNull(2).orEmpty()
            val g3 = period.groupValues.getOrNull(3).orEmpty()
            val pStart = g1.ifEmpty { g2 }.toIntOrNull() ?: return@forEachIndexed
            val pEnd = g3.ifEmpty { g1 }.toIntOrNull() ?: pStart

            val nameLine = texts[start]
            val name = nameLine.substringBefore(period.value).trim().ifEmpty {
                stripTypeSymbols(nameLine.trim())
            }
            if (name.isEmpty()) return@forEachIndexed

            val detailRaw = block.substring(period.range.last + 1).trim()
            val d = parseDetail(normalizeCellDetail(detailRaw))
            out.add(
                listOf(
                    stripTypeSymbols(name),
                    day.toString(),
                    pStart.toString(),
                    pEnd.toString(),
                    d.weeks,
                    d.classroom,
                    d.teacher,
                    d.extra,
                ),
            )
        }
        return out
    }

    /** 表格单元格里的节次：`(1-2节)` / `(6-8节)` / `(3节)` */
    private val PERIOD_IN_CELL =
        Regex("\\((\\d{1,2})(?:\\s*[-~\u2014\uff0d]\\s*(\\d{1,2}))?\\s*节\\)")

    /**
     * 是不是"课程名行"。
     *
     * 课程名行的特征：含类型符号、短、且不含 '/' ——
     * 详情行一定带 '/'（`/场地:` `/教师:`），用它区分最稳。
     */
    private fun isCourseNameLine(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 30) return false
        if (t.contains('/')) return false
        return TYPE_SYMBOLS.any { t.contains(it) }
    }

    /**
     * 把表格单元格里的详情规范化成行式排版那种 `周数: x/地点: y/教师: z` 形式，
     * 这样就能直接复用 [parseDetail]。
     *
     * 表格里的原文形如：
     * `1-16周/场地:3C226/教师:冯志林/教学班:(2026-2027-1)-10200290-03764-1/...`
     * 注意**没有"周数:"前缀**，周数紧跟在节次括号后面。
     */
    private fun normalizeCellDetail(raw: String): String {
        if (raw.isBlank()) return ""
        val weeks = CELL_WEEKS.find(raw)?.groupValues?.get(1)?.trim()
        val rest = if (weeks != null) raw.substring(weeks.length).trim() else raw
        // 表格排版用"场地:"，行式用"地点:"，统一成后者
        val normalized = rest.replace("场地", "地点")
        return if (weeks != null) "周数:$weeks/$normalized" else normalized
    }

    /**
     * 单元格开头那段周数：`1-16周` / `4-6周(双),7-16周` / `1-2周,4-16周` / `3周`。
     *
     * 分隔符必须同时接受连字符与逗号：学校教务系统导出的 PDF 里
     * `1-16周` 是绝对主流写法，而原正则的重复组只认逗号，
     * 导致连字符区间**全部匹配失败** → 周次列留空 → 下游 `weeks ?: ALL`
     * 把课程变成"全 30 周"。用户看到的课表是错的，而且没有任何报错。
     */
    internal val CELL_WEEKS = Regex(
        // 一段 = 「数字(分隔符数字)*」+ 可选单双修饰 + 「周」
        // 整体可重复多段（`4-6周(双),7-16周`），用逗号连接后一并交给
        // parseWeeks 取并集 —— 只截第一段会丢掉后续区间。
        "^(" +
            "(?:[0-9]{1,2}(?:\\s*[-~－—,、]\\s*[0-9]{1,2})*\\s*[（(]?[单双]?[)）]?\\s*周" +
            "(?:\\s*[（(][单双][)）])?" +
            "(?:\\s*[,，、;；]\\s*)?" +
            ")+" +
            ")",
    )

    fun toRawSheet(page: PdfPage): RawSheet {
        val rows = clusterRows(page)
        val out = mutableListOf<List<String>>()

        var pendingDetail = StringBuilder()

        for (row in rows) {
            when (row.kind) {
                RowKind.META -> Unit

                RowKind.DETAIL -> {
                    // 归属上一个数据行；没有前驱就丢弃（孤立的详情块）
                    if (out.isNotEmpty()) pendingDetail.append(row.text).append(' ')
                }

                RowKind.OTHER -> out.addAll(parseOtherCourses(row.text))

                RowKind.DATA -> {
                    val record = buildRecord(row, pendingDetail.toString())
                    pendingDetail = StringBuilder()
                    if (record != null) out.add(record)
                }
            }
        }

        return RawSheet(
            headers = HEADERS,
            rows = out,
            encoding = "UTF-16BE(推断)/PDF",
            fileType = "PDF",
        )
    }

    // ---------------------------------------------------------------- 行分区

    /**
     * 行分区优先用**表格线**，其次才是 y 聚类。
     *
     * 为什么必须这样：教务系统 PDF 里同一单元格的课程名、节次、详情
     * y 坐标最多能差 11pt（iText 对同格内不同文本用了不同的定位基准）。
     * 固定容差聚类会把"课程名"和"属于它的节次"劈成两行，
     * 结果是这门课的节次配给了隔壁的课 —— 错得无声无息。
     *
     * 而 `re` 画出的内容列矩形与数据行严格一一对应（13 行课 → 13 个矩形），
     * 这是页面上唯一可靠的"行"定义。
     */
    private fun clusterRows(page: PdfPage): List<Row> {
        // 表格内的行带（由表格线推出）
        val tableBands = bandsFromRects(page.rects)
            ?: bandsFromProximity(page.runs)

        // 星期列：每个格子 = (y 范围, 星期几)
        val cells = dayCells(page.rects, page.runs)

        // 只给**表格内**的行带分星期。表格外的「其他课程」、图例、
        // 打印时间不参与分配 —— 它们本来就不属于任何一天。
        val tableDays = assignDaysByCellHeight(cells, tableBands)
        val dayOfBand = tableBands.indices.associate { tableBands[it] to tableDays[it] }

        // 表格线只覆盖表格区。底部的「其他课程」、图例、打印时间
        // 落在矩形之外，用 y 聚类补行带 —— 否则整块内容会无声消失。
        val allBands = if (tableBands.isEmpty()) {
            bandsFromProximity(page.runs)
        } else {
            val used = page.runs.filter { r -> tableBands.any { b -> r.y >= b.first && r.y < b.second } }
            val rest = page.runs - used.toSet()
            (tableBands + bandsFromProximity(rest)).sortedByDescending { it.first }
        }

        // 继承链必须按"从上到下"（y 升序）走。
        //
        // allBands 是 y **降序**的（PDF 的 y 轴向上，页面越靠下 y 越大），
        // 直接遍历会把页面下方那行当成"上一行" —— 节次于是传反了：
        // 该被补上的那门还是空的。所以先按 y 升序算好每个行带继承到什么，
        // 再按原顺序输出（下游依赖 y 降序）。
        val inherited = arrayOfNulls<String>(allBands.size)
        var lastDay: Int? = null
        var lastPeriodText: String? = null
        allBands.indices.sortedBy { allBands[it].first }.forEach { i ->
            val band = allBands[i]
            val runs = page.runs.filter { it.y >= band.first && it.y < band.second }
            val day = dayOfBand[band]

            // 换到另一天时把节次链断掉，否则星期六的节次会串到星期一
            if (day != lastDay) {
                lastDay = day
                lastPeriodText = null
            }

            val periodRun = runs.firstOrNull {
                PERIOD_CELL.matches(it.text.trim()) && !DAY_ANCHOR.matches(it.text.trim())
            }
            val own = periodRun?.text?.trim()
            if (own != null) lastPeriodText = own
            inherited[i] = own ?: lastPeriodText
        }

        return allBands.mapIndexed { i, band ->
            val runs = page.runs.filter { it.y >= band.first && it.y < band.second }
            val day = dayOfBand[band]
            Row(
                classify(runs, day),
                runs.sortedBy { it.x },
                day,
                inheritedPeriod = inherited[i],
            )
        }.filter { it.runs.isNotEmpty() }
    }

    /**
     * 星期列的每个格子：`(y 范围, 星期几)`，按 y 降序。
     *
     * 星期列是合并单元格，一个矩形跨多行，所以"行内找锚点"会漏掉大部分行 ——
     * 只有每格的第一行带锚点。这里按矩形范围反查里面的锚点文字。
     */
    private fun dayCells(
        rects: List<Rect>,
        runs: List<TextRun>,
    ): List<Pair<Pair<Float, Float>, Int>> {
        if (rects.isEmpty()) return emptyList()

        // 最左的一列矩形即星期列。**只取窄格**：页面上还有横跨全表的矩形
        // （w 与内容列相当），它们也是 x 最小的，混进来会让归属彻底错乱。
        val minX = rects.minOf { it.x }
        val widest = rects.maxOf { it.w }
        val dayColumn = rects.filter {
            kotlin.math.abs(it.x - minX) < 0.5f && it.w < widest * 0.5f
        }
        if (dayColumn.isEmpty()) return emptyList()

        return dayColumn
            .map { it.y to (it.y + it.h) }
            .sortedByDescending { it.first }
            .mapNotNull { range ->
                val day = runs.firstOrNull {
                    it.y >= range.first && it.y < range.second &&
                        DAY_ANCHOR.matches(it.text.trim())
                }?.let { TimetableImport.parseDayOfWeek(it.text.trim()) }
                day?.let { range to it }
            }
    }

    /**
     * 按"每天几门课"把行带依次归到各天。
     *
     * 返回与 [bands] 等长的星期数组（null = 归属不出来）。
     *
     * 平均行高 = 星期列总高度 ÷ 行带数。每天的行数 = 该格高度 ÷ 平均行高，
     * 四舍五入到整数。排课多的那天格子高，自然分到更多行带 ——
     * 不需要知道具体哪门课属于哪天，只需要顺序。
     */
    private fun assignDaysByCellHeight(
        cells: List<Pair<Pair<Float, Float>, Int>>,
        bands: List<Pair<Float, Float>>,
    ): List<Int?> {
        if (cells.isEmpty() || bands.isEmpty()) return bands.map { null }

        // cells 与 bands 都是 y 降序，直接按下标顺序配
        var totalHeight = 0f
        cells.forEach { totalHeight += it.first.second - it.first.first }
        val avgRowHeight = if (bands.isNotEmpty()) totalHeight / bands.size else totalHeight
        if (avgRowHeight <= 0f) return bands.map { null }

        val counts = cells.map { (range, _) ->
            kotlin.math.round((range.second - range.first) / avgRowHeight)
                .toInt()
                .coerceAtLeast(1)
        }

        val out = mutableListOf<Int?>()
        var cellIndex = 0
        var usedInCell = 0
        for (band in bands) {
            while (cellIndex < counts.size && usedInCell >= counts[cellIndex]) {
                cellIndex++
                usedInCell = 0
            }
            if (cellIndex >= cells.size) {
                out.add(null)
            } else {
                out.add(cells[cellIndex].second)
                usedInCell++
            }
        }
        return out
    }

    private fun overlap(a: Pair<Float, Float>, b: Pair<Float, Float>): Float =
        (minOf(a.second, b.second) - maxOf(a.first, b.first)).coerceAtLeast(0f)

    /**
     * 从表格线推出行带：取**内容列**（最宽的那一列矩形）的上下边界。
     *
     * 只看最宽列是因为它在每一数据行都有边框；左侧的星期列是合并单元格
     * （一个矩形跨多行），拿它的边界会把若干行并成一行。
     */
    private fun bandsFromRects(rects: List<Rect>): List<Pair<Float, Float>>? {
        if (rects.isEmpty()) return null

        // 按 (x, w) 聚类，找成员最多且最宽的列
        val byColumn = rects.groupBy { it.x to it.w }
        val contentColumn = byColumn.maxByOrNull { it.value.size * it.key.second } ?: return null
        val cells = contentColumn.value.sortedBy { it.y }
        if (cells.size < 3) return null

        // **必须降序**：PDF 的 y 轴向上，y 大才是页面顶部。
        // 升序会先处理页面底部，详情行跑到它的课程行之前 → 全部被丢弃。
        val bands = mutableListOf<Pair<Float, Float>>()
        for (c in cells) bands.add(c.y to (c.y + c.h))
        bands.sortByDescending { it.first }
        // 相邻格之间可能有缝隙（不同行高），用上一格的上界补齐
        for (i in 1 until bands.size) {
            if (bands[i].first > bands[i - 1].second + 0.5f) {
                bands[i] = bands[i - 1].second to bands[i].second
            }
        }
        return bands
    }

    /** 无线框表格：按 y 容差聚类（退化路径，精度较低） */
    private fun bandsFromProximity(runs: List<TextRun>): List<Pair<Float, Float>> {
        if (runs.isEmpty()) return emptyList()
        val ys = runs.map { it.y }.sorted()
        val bands = mutableListOf<Pair<Float, Float>>()
        var start = ys.first()
        var prev = ys.first()
        for (y in ys.drop(1)) {
            if (y - prev > ROW_TOLERANCE) {
                bands.add(start to (prev + ROW_TOLERANCE))
                start = y
            }
            prev = y
        }
        bands.add(start to (prev + ROW_TOLERANCE))
        return bands
    }

    /**
     * 判断一个行带是课程格、详情块，还是其他区域。
     *
     * 只看内容不看位置：标题/学号/图例/打印时间靠关键字与字号排除，
     * 课程格靠"有星期归属 + 有节次或课程名候选"。
     */
    private fun classify(runs: List<TextRun>, day: Int?): RowKind {
        if (runs.isEmpty()) return RowKind.META
        val joined = runs.joinToString(" ") { it.text.trim() }
        if (joined.isBlank()) return RowKind.META

        if (joined.contains("其他课程")) return RowKind.OTHER
        if (DETAIL_KEY.containsMatchIn(joined) && !hasCourseNameCandidate(runs)) return RowKind.DETAIL

        // 标题 / 学号 / 图例 / 打印时间
        if (joined.contains("打印时间")) return RowKind.META
        if (Regex("^[★☆◆■〇]\\s*[:：]").containsMatchIn(joined)) return RowKind.META
        if (joined.contains("学号") || joined.contains("学期")) return RowKind.META
        if (runs.any { it.fontSize >= 16f }) return RowKind.META

        // 在表格主体里、有课程名候选 → 课程格
        if (day != null && hasCourseNameCandidate(runs)) return RowKind.DATA

        return RowKind.META
    }

    /** 行内是否存在"像课程名"的文本：短、不是节次、不是星期锚点、非空 */
    private fun hasCourseNameCandidate(runs: List<TextRun>): Boolean =
        runs.any {
            val t = it.text.trim()
            t.isNotEmpty() &&
                t.length <= 20 &&
                !PERIOD_CELL.matches(t) &&
                !DAY_ANCHOR.matches(t) &&
                !DETAIL_KEY.containsMatchIn(t)
        }

    // ---------------------------------------------------------------- 记录组装

    /**
     * 从一行（含归属它的详情块）组装 8 列。
     *
     * 星期与节次允许缺失：PDF 本身就可能缺（实测有课程在教务系统里
     * 就没排节次）。此时产出空值让下游校验报错、用户在预览页手动补，
     * 比整行丢弃好 —— 丢弃会让用户以为导全了。
     */
    private fun buildRecord(row: Row, detail: String): List<String>? {
        val day = row.day
        if (day == null) return null

        val periodRun = row.runs.firstOrNull {
            PERIOD_CELL.matches(it.text.trim()) && !DAY_ANCHOR.matches(it.text.trim())
        }
        val periodText = periodRun?.text?.trim() ?: row.inheritedPeriod
        val periods = periodText?.let { TimetableImport.parsePeriods(it) }

        // 课程名：节次右侧最近的、不像详情、也不是天锚点的文本
        val afterX = periodRun?.x ?: (row.runs.firstOrNull()?.x ?: 0f)
        val nameRun = row.runs
            .filter { it !== periodRun && it.x >= afterX - 0.5f }
            .filterNot { DAY_ANCHOR.matches(it.text.trim()) }
            .filterNot { DETAIL_KEY.containsMatchIn(it.text) }
            .filterNot { it.text.length > 40 }
            .sortedBy { if (it === periodRun) Float.MAX_VALUE else it.x }
            .firstOrNull { it !== periodRun && it.text.isNotBlank() }
            ?: return null

        val name = stripTypeSymbols(nameRun.text.trim())
        if (name.isEmpty()) return null

        // 详情有两个来源：**同一行带内**的（常见，iText 把课程名与详情
        // 放在同一单元格），以及跨行带被 pendingDetail 累积的。
        // 只取 pendingDetail 会全部落空 —— 那正是周次/教室/教师为空的原因。
        val inline = row.runs
            .filter { DETAIL_KEY.containsMatchIn(it.text) }
            .joinToString(" ") { it.text }
        val d = parseDetail((detail.trim() + " " + inline).trim())

        val note = buildList {
            val symbols = nameRun.text.filter { it in TYPE_SYMBOLS }.toSet()
            if (symbols.isNotEmpty()) add(symbols.joinToString("") { symbolLabel(it.toString()) })
            if (d.extra.isNotBlank()) add(d.extra)
        }.joinToString("；")

        return listOf(
            name,
            day.toString(),
            periods?.first?.toString() ?: "",
            periods?.second?.toString() ?: "",
            d.weeks,
            d.classroom,
            d.teacher,
            note,
        )
    }

    /** 从详情块里取 周次/教室/教师/其他 */
    private fun parseDetail(detail: String): Detail {
        if (detail.isBlank()) return Detail("", "", "", "")
        var weeks = ""
        var classroom = ""
        var teacher = ""
        val extra = StringBuilder()

        // 详情是 `周数: x/地点: y/教师: z/教学班: ...` 的连续串，按 "/" 切开再逐段读
        for (seg in detail.split('/', '；', ';')) {
            val s = seg.trim()
            when {
                s.isEmpty() -> Unit
                s.startsWith("周数") -> weeks = s.substringAfter(':').substringAfter('：').trim()
                s.startsWith("地点") || s.startsWith("教室") ->
                    classroom = s.substringAfter(':').substringAfter('：').trim()
                s.startsWith("教师") || s.startsWith("老师") ->
                    teacher = s.substringAfter(':').substringAfter('：').trim()
                s.startsWith("教学班") -> {
                    val v = s.substringAfter(':').substringAfter('：').trim()
                    if (v.isNotEmpty()) extra.append("教学班:").append(v).append(' ')
                }
                s.startsWith("考核方式") -> {
                    val v = s.substringAfter(':').substringAfter('：').trim()
                    if (v.isNotEmpty()) extra.append("考核:").append(v).append(' ')
                }
                else -> if (s.isNotBlank()) extra.append(s).append(' ')
            }
        }
        return Detail(weeks, classroom, teacher, extra.toString().trim())
    }

    private data class Detail(
        val weeks: String,
        val classroom: String,
        val teacher: String,
        val extra: String,
    )

    // ---------------------------------------------------------------- 其他课程

    /**
     * 「其他课程」区。
     *
     * 这些课没有固定上课时间（安全教育、体能训练通常线上或自主安排），
     * 在周网格里放不下，教务系统单独列在底部。格式：
     * `课程名★教师(共16周)/周次/地点;课程名■教师(共16周)/周次/无;`
     *
     * **没有时间的课无法直接导入**（`LocalEntry.dayOfWeek` 非空），
     * 所以这里产出空时间行并让校验报错、由用户手动补 ——
     * 静默丢弃会让用户以为导全了，这是更坏的结果。
     */
    private fun parseOtherCourses(text: String): List<List<String>> {
        val body = text.substringAfter("其他课程", "").removePrefix("：").removePrefix(":").trim()
        if (body.isEmpty()) return emptyList()

        return body.split(';', '；')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { seg ->
                // 形如 `国家安全教育★俞薇薇(共16周)/1-16周/无`
                val parts = seg.split('/', '／')
                val head = parts.firstOrNull()?.trim().orEmpty()
                if (head.isEmpty()) return@mapNotNull null

                // 类型符号在**中间**（课程名与教师之间），不能只 trim 首尾 ——
                // 那样"体质健康训练Ⅰ■周建华"会整个当成课程名。
                val symbolRun = head.indexOfFirst { it in TYPE_SYMBOLS }
                val nameRaw = if (symbolRun >= 0) head.substring(0, symbolRun) else head
                val name = nameRaw.trim()
                if (name.isEmpty()) return@mapNotNull null

                // 教师是符号之后、括号之前的片段
                val tail = if (symbolRun >= 0) head.substring(symbolRun + 1) else ""
                val teacher = tail.substringBefore('(').substringBefore('（').trim()
                val weeks = parts.getOrNull(1)?.trim().orEmpty()
                val classroom = parts.getOrNull(2)?.trim()?.takeIf { it != "无" }.orEmpty()

                val typeLabel = if (symbolRun >= 0) symbolLabel(head[symbolRun].toString()) else ""
                val note = listOf("其他课程（无固定时间）", typeLabel)
                    .filter { it.isNotBlank() }
                    .joinToString("；")

                listOf(name, "", "", "", weeks, classroom, teacher, note)
            }
    }

    // ---------------------------------------------------------------- 工具

    /** 去掉课程名尾部的类型符号（★☆◆■〇…），它属于元信息不属于课程名 */
    private fun stripTypeSymbols(s: String): String =
        s.trim().trim(*TYPE_SYMBOLS).trim()

    private fun symbolLabel(symbol: String): String = when (symbol) {
        "★" -> "讲课"
        "☆" -> "实验"
        "◆" -> "上机"
        "■" -> "实践"
        "〇" -> "课外"
        else -> symbol
    }
}
