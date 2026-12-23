package cn.campuslink.app.data.import

import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.import.pdf.PdfFormatException
import cn.campuslink.app.data.import.pdf.PdfReader
import cn.campuslink.app.data.import.pdf.PdfTimetable
import cn.campuslink.app.data.timetable.CourseConflict
import cn.campuslink.app.data.timetable.CourseSlot
import cn.campuslink.app.data.timetable.WeekRules
import java.util.UUID

/**
 * 课表导入引擎（**在客户端**）。
 *
 * 为什么解析放在客户端而不是服务端：
 *
 * 1. **课表是本地优先的数据**。`entryId` 由客户端生成，未登录时本地就是
 *    唯一的数据源。导入要求联网等于把最常用的录入路径锁在门外。
 * 2. **文件不出设备**。课表里常含学号、姓名、院系，不上传就没有出域问题。
 * 3. 冲突检查要跟**本地课表**比。服务端没有未登录用户的本地数据。
 *
 * 校验分两档，与服务端同一口径：
 *  - `ERROR`：缺课程名、星期无法识别、节次颠倒 —— 一律不导入；
 *  - `WARNING`：文件内重复、与既有课表冲突 —— 默认跳过，用户可显式保留。
 */
object TimetableImport {

    /** 与服务端一致的上限，避免超大文件把手机拖死 */
    const val MAX_ROWS = 2000
    const val MAX_BYTES = 5 * 1024 * 1024

    private const val MAX_PERIOD = 20

    // ------------------------------------------------------------------
    // 1. 读文件
    // ------------------------------------------------------------------

    fun read(fileName: String, bytes: ByteArray): RawSheet {
        if (bytes.isEmpty()) {
            throw ImportException("COURSE_IMPORT_FORMAT_INVALID", "文件是空的")
        }
        if (bytes.size > MAX_BYTES) {
            throw ImportException("COURSE_IMPORT_TOO_LARGE", "文件超过 5MB，请拆分后再导入")
        }

        val lower = fileName.lowercase()
        val isXlsx = lower.endsWith(".xlsx") ||
            // 有些导出工具不给扩展名，靠 zip 魔数兜底
            (bytes.size > 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte())

        // PDF：先还原成表，再走与 CSV/XLSX **完全相同**的下游流程。
        // 必须在 CSV 兜底之前 —— 否则 PDF 的二进制会被当成"单列 CSV"读进去，
        // 报出一串毫无意义的解析错误。
        if (lower.endsWith(".pdf")) {
            // 多页合并：表格排版会把节次拆到第二页，且第二页不带表头
            val sheet = try {
                val pages = PdfReader.pages(bytes)
                val merged = PdfTimetable.toRawSheets(pages)
                merged
            } catch (e: PdfFormatException) {
                throw ImportException("COURSE_IMPORT_FORMAT_INVALID", e.message ?: "无法解析该 PDF")
            } catch (e: ImportException) {
                throw e
            }
            if (sheet.rows.isEmpty()) {
                throw ImportException(
                    "COURSE_IMPORT_FORMAT_INVALID",
                    "没能从这份 PDF 里识别出课程。请确认导出的是「学生课表」页，" +
                        "而不是成绩单、选课结果或考试安排等其他页面",
                )
            }
            return sheet
        }

        val grid: List<List<String>>
        val encoding: String
        val type: String

        if (lower.endsWith(".xls") && !isXlsx) {
            // BIFF 老格式是另一套二进制结构，不做半吊子支持
            throw ImportException(
                "COURSE_IMPORT_FORMAT_INVALID",
                "不支持老式 .xls。请在 Excel 里「另存为」.xlsx 或 CSV 后再导入",
            )
        } else if (isXlsx) {
            grid = XlsxReader.read(bytes)
            encoding = "—"
            type = "XLSX"
        } else {
            val (text, enc) = CsvReader.decode(bytes)
            grid = CsvReader.parse(text)
            encoding = enc
            type = "CSV"
        }

        if (grid.isEmpty()) {
            throw ImportException("COURSE_IMPORT_FORMAT_INVALID", "文件里没有可读内容")
        }
        if (grid.size > MAX_ROWS + 1) {
            throw ImportException(
                "COURSE_IMPORT_TOO_LARGE",
                "数据超过 $MAX_ROWS 行，请拆分后再导入",
            )
        }

        // 表头可能不在第一行（教务系统爱在前面插标题行）。
        val headerIndex = detectHeaderRow(grid)
        val headers: List<String>
        val rows: List<List<String>>

        if (headerIndex == NO_HEADER) {
            // 认不出表头：合成列名，把**所有行都当数据**。
            // 反过来（把第一行当表头）会静默吃掉一门课 —— 用户不会发现；
            // 而合成列名最多让用户手动指一遍列，且问题在预览页是可见的。
            val width = grid.maxOf { it.size }
            headers = (1..width).map { "第 $it 列" }
            rows = grid
        } else {
            headers = grid[headerIndex].map { it.trim() }
            rows = grid.drop(headerIndex + 1)
        }

        return RawSheet(headers = headers, rows = rows, encoding = encoding, fileType = type)
    }

    /** 未识别到表头 */
    private const val NO_HEADER = -1

    /**
     * 找表头行。
     *
     * 判据是"这一行有多少个单元格能对上已知字段名"。前 8 行里命中最多的一行胜出，
     * 但**至少要命中 2 列**才算表头；否则返回 `NO_HEADER`。
     */
    private fun detectHeaderRow(grid: List<List<String>>): Int {
        var bestIndex = 0
        var bestHits = 0
        for (i in 0 until minOf(8, grid.size)) {
            val hits = grid[i].count { headerFieldOf(it) != null }
            if (hits > bestHits) {
                bestHits = hits
                bestIndex = i
            }
        }
        return if (bestHits >= 2) bestIndex else NO_HEADER
    }

    // ------------------------------------------------------------------
    // 2. 列映射
    // ------------------------------------------------------------------

    private val SYNONYMS: Map<ImportField, List<String>> = mapOf(
        ImportField.COURSE_NAME to listOf(
            "课程名", "课程名称", "课程", "课名", "科目", "教学班名称", "名称",
            "coursename", "course", "name", "subject",
        ),
        ImportField.DAY_OF_WEEK to listOf(
            "星期", "周几", "星期几", "上课星期", "星期(1-7)", "星期（1-7）",
            "dayofweek", "day", "weekday",
        ),
        ImportField.PERIOD_START to listOf(
            "开始节次", "起始节", "起始节次", "开始节", "起始节数", "节次",
            "上课节次", "节次范围", "startperiod", "period",
        ),
        ImportField.PERIOD_END to listOf(
            "结束节次", "结束节", "终止节次", "结束节数", "endperiod",
        ),
        ImportField.WEEKS to listOf(
            "周次", "上课周次", "具体周次", "周次列表", "周数", "weeks", "weeknumbers",
        ),
        ImportField.CLASSROOM to listOf(
            "教室", "上课教室", "地点", "上课地点", "教室名称", "room", "classroom",
            "location",
        ),
        ImportField.TEACHER to listOf(
            "教师", "老师", "任课教师", "授课教师", "教师姓名", "teacher",
        ),
        ImportField.COURSE_CODE to listOf(
            "课程代码", "课程号", "课程编号", "课号", "coursecode",
        ),
        ImportField.NOTE to listOf("备注", "说明", "note", "remark"),
        ImportField.START_TIME to listOf(
            "开始时间", "上课时间起", "起始时间", "starttime",
        ),
        ImportField.END_TIME to listOf(
            "结束时间", "下课时间", "终止时间", "endtime",
        ),
        ImportField.COMPOSITE to listOf(
            "上课时间", "时间", "时间安排", "上课时间地点", "time",
        ),
    )

    private fun normalizeHeader(raw: String): String =
        raw.lowercase()
            .replace(" ", "")
            .replace("\u00A0", "")
            .replace("（", "(").replace("）", ")")
            .replace("：", ":")
            .trim()

    /** 表头 → 字段（精确优先，其次包含） */
    private fun headerFieldOf(raw: String): ImportField? {
        val h = normalizeHeader(raw)
        if (h.isEmpty()) return null
        for ((field, words) in SYNONYMS) {
            if (words.any { normalizeHeader(it) == h }) return field
        }
        for ((field, words) in SYNONYMS) {
            if (words.any { w -> h.contains(normalizeHeader(w)) }) return field
        }
        return null
    }

    /**
     * 根据表头猜列映射。
     *
     * 一列只归一个字段（先到先得），否则"上课时间"会同时命中
     * COMPOSITE 和 START_TIME，解析时互相覆盖。
     */
    fun suggestMapping(headers: List<String>): Map<ImportField, Int> {
        val mapping = mutableMapOf<ImportField, Int>()
        headers.forEachIndexed { index, header ->
            val field = headerFieldOf(header) ?: return@forEachIndexed
            if (mapping.containsKey(field)) return@forEachIndexed
            mapping[field] = index
        }
        return mapping
    }

    // ------------------------------------------------------------------
    // 3. 生成导入方案
    // ------------------------------------------------------------------

    fun plan(
        sheet: RawSheet,
        mapping: Map<ImportField, Int>,
        existing: List<LocalEntry> = emptyList(),
        /**
         * 导入的目标学期。
         *
         * 必须显式传：冲突判定要求"同学期"才比较，而导入的行本身
         * 还没有学期归属。默认取既有课表的学期，是因为导入总是导入到
         * 当前正在看的那个学期。
         */
        termId: String = existing.firstOrNull()?.termId ?: "",
    ): ImportPlan {
        val tableIssues = mutableListOf<ImportIssue>()

        // 合并列（「周一第1-2节{1-16周}」）能同时提供星期与节次，
        // 所以指定了它就不该再报"缺星期/缺节次"——否则用户被指去填一个
        // 他根本没有的列，只能放弃导入。
        val hasComposite = mapping[ImportField.COMPOSITE] != null

        val missing = ImportField.entries.filter { f ->
            when {
                !f.required -> false
                mapping[f] != null -> false
                hasComposite &&
                    (f == ImportField.DAY_OF_WEEK || f == ImportField.PERIOD_START) -> false
                else -> true
            }
        }
        for (f in missing) {
            tableIssues += ImportIssue(
                rowIndex = -1,
                level = IssueLevel.ERROR,
                code = "COURSE_IMPORT_COLUMN_MISSING",
                message = "缺少必需列「${f.label}」，请在上方指定它对应哪一列",
            )
        }

        val results = mutableListOf<ImportRowResult>()
        val seen = mutableMapOf<String, Int>()

        sheet.rows.forEachIndexed { index, raw ->
            val result = parseRow(index, raw, mapping, existing, termId)
            // 整行都是空的不算数据行
            if (raw.all { it.isBlank() } && result.courseName.isBlank()) return@forEachIndexed

            val dedupeKey = result.dedupeKey()
            val dup = if (dedupeKey != null) seen[dedupeKey] else null
            if (dedupeKey != null && dup == null) seen[dedupeKey] = index

            results += result.copy(duplicateOf = dup)
        }

        return ImportPlan(
            sheet = sheet,
            mapping = mapping,
            rows = results,
            tableIssues = tableIssues,
        )
    }

    private fun parseRow(
        index: Int,
        raw: List<String>,
        mapping: Map<ImportField, Int>,
        existing: List<LocalEntry>,
        termId: String,
    ): ImportRowResult {
        fun get(f: ImportField): String {
            val col = mapping[f] ?: return ""
            return raw.getOrElse(col) { "" }.trim()
        }

        val issues = mutableListOf<ImportIssue>()

        // 先解析合并列（如「星期一第1-2节{1-16周}」），独立列再覆盖它 ——
        // 独立列更明确，冲突时应该以它为准
        val composite = parseComposite(get(ImportField.COMPOSITE))

        var day = composite.day
        var periods = composite.periods
        var weeks = composite.weeks

        parseDayOfWeek(get(ImportField.DAY_OF_WEEK))?.let { day = it }

        val startRaw = get(ImportField.PERIOD_START)
        if (startRaw.isNotBlank()) {
            val p = parsePeriods(startRaw)
            if (p == null) {
                issues += ImportIssue(
                    index, IssueLevel.ERROR, "COURSE_IMPORT_PERIOD_INVALID",
                    "无法识别节次「$startRaw」",
                )
            } else {
                periods = p
            }
        }
        // 结束节次列只有本身带区间时才覆盖；否则只取它的结束值。
        // （反过来做的话，起始列的解析结果会被单值结束列冲掉，
        //   `5 → 3` 这种颠倒数据会被静默修正成合法值，校验就形同虚设了。）
        val endRaw = get(ImportField.PERIOD_END)
        if (endRaw.isNotBlank()) {
            val p = parsePeriods(endRaw)
            if (p == null) {
                // 不能静默忽略：结束节次读不出来时必须报错，
                // 否则用户会以为"结束节次"这一列生效了，实际用的是起始列的值
                issues += ImportIssue(
                    index, IssueLevel.ERROR, "COURSE_IMPORT_PERIOD_INVALID",
                    "无法识别节次「$endRaw」",
                )
            } else {
                periods = (periods?.first ?: p.first) to p.second
            }
        }

        val weeksRaw = get(ImportField.WEEKS)
        if (weeksRaw.isNotBlank()) {
            parseWeeks(weeksRaw)?.let { weeks = it }
        }

        val courseName = get(ImportField.COURSE_NAME)
        if (courseName.isBlank()) {
            issues += ImportIssue(
                index, IssueLevel.ERROR, "COURSE_IMPORT_NAME_MISSING", "缺少课程名",
            )
        }
        if (day == null) {
            issues += ImportIssue(
                index, IssueLevel.ERROR, "COURSE_IMPORT_DAY_UNRECOGNIZED",
                "无法识别星期「${get(ImportField.DAY_OF_WEEK).ifBlank { "（空）" }}」",
            )
        }
        if (periods == null) {
            issues += ImportIssue(
                index, IssueLevel.ERROR, "COURSE_IMPORT_PERIOD_INVALID",
                "无法识别节次",
            )
        } else {
            val (ps, pe) = periods
            if (ps < 1 || pe > MAX_PERIOD) {
                issues += ImportIssue(
                    index, IssueLevel.ERROR, "COURSE_IMPORT_PERIOD_INVALID",
                    "节次超出 1~$MAX_PERIOD 范围（读到 $ps-$pe）",
                )
            }
            if (ps > pe) {
                issues += ImportIssue(
                    index, IssueLevel.ERROR, "COURSE_IMPORT_PERIOD_REVERSED",
                    "节次颠倒（开始 $ps > 结束 $pe）",
                )
            }
        }

        val weekInfo = weeks ?: (WeekPattern.ALL to null)

        val base = ImportRowResult(
            rowIndex = index,
            raw = raw,
            courseName = courseName,
            courseCode = get(ImportField.COURSE_CODE),
            dayOfWeek = day,
            periodStart = periods?.first,
            periodEnd = periods?.second,
            weekPattern = weekInfo.first,
            weekNumbers = weekInfo.second,
            classroom = get(ImportField.CLASSROOM).ifBlank { null },
            teacher = get(ImportField.TEACHER).ifBlank { null },
            note = get(ImportField.NOTE).ifBlank { null },
            issues = issues,
            duplicateOf = null,
            conflictWith = null,
        )

        if (base.hasError) return base

        val conflicts = findConflicts(base, existing, termId)
        return if (conflicts.isEmpty()) {
            base
        } else {
            base.copy(
                issues = issues + ImportIssue(
                    index, IssueLevel.WARNING, "COURSE_IMPORT_CONFLICT",
                    "与已导入的课程时间冲突",
                ),
                conflictWith = conflicts.first(),
                conflictsWith = conflicts,
            )
        }
    }

    /** 去重键：同一天、同一时段、同一周次模式、同一门课，视为同一条 */
    private fun ImportRowResult.dedupeKey(): String? {
        if (hasError) return null
        return listOf(
            courseName.trim(),
            dayOfWeek?.toString() ?: "",
            periodStart?.toString() ?: "",
            periodEnd?.toString() ?: "",
            weekPattern,
            weekNumbers?.joinToString(",") ?: "",
            classroom ?: "",
        ).joinToString("|")
    }

    // ------------------------------------------------------------------
    // 4. 字段解析
    // ------------------------------------------------------------------

    private val DAY_WORDS = mapOf(
        "一" to 1, "二" to 2, "三" to 3, "四" to 4, "五" to 5, "六" to 6, "日" to 7,
        "天" to 7,
    )

    fun parseDayOfWeek(raw: String): Int? {
        val s = raw.trim()
        if (s.isEmpty()) return null

        // 纯数字：1~7（含 Excel 读出来的 "1.0"）
        s.toDoubleOrNull()?.let { d ->
            val n = d.toInt()
            return if (n in 1..7) n else null
        }

        // 周一 / 星期一 / 礼拜一 / 周日 / 周天
        Regex("[周星期礼拜]+\\s*([一二三四五六日天])").find(s)?.let {
            return DAY_WORDS[it.groupValues[1]]
        }
        // 只有"一"这种裸字（少见但见过）
        if (s.length == 1) return DAY_WORDS[s]

        // 英文
        val lower = s.lowercase()
        listOf(
            "monday" to 1, "tuesday" to 2, "wednesday" to 3, "thursday" to 4,
            "friday" to 5, "saturday" to 6, "sunday" to 7,
        ).firstOrNull { lower.startsWith(it.first) }?.let { return it.second }
        listOf("mon" to 1, "tue" to 2, "wed" to 3, "thu" to 4, "fri" to 5, "sat" to 6, "sun" to 7)
            .firstOrNull { lower.startsWith(it.first) }?.let { return it.second }

        return null
    }

    /**
     * 解析节次，返回 `(起始, 结束)`。
     *
     * 支持：
     *   `1-2` / `1~2` / `第1-2节` / `1,2` / `1、2` / `0102`（教务系统常见的四位）
     *   `第3节` → (3,3)
     */
    fun parsePeriods(raw: String): Pair<Int, Int>? {
        val s = raw.trim().replace("第", "").replace("节", "").replace(" ", "")
        if (s.isEmpty()) return null

        // 四位数字 0102 = 第1-2节（前两位起、后两位止）
        Regex("^(\\d{2})(\\d{2})$").find(s)?.let {
            val a = it.groupValues[1].toInt()
            val b = it.groupValues[2].toInt()
            if (a in 1..MAX_PERIOD && b in a..MAX_PERIOD) return a to b
        }

        // 区间
        Regex("(\\d{1,2})\\s*[-~－—到至]\\s*(\\d{1,2})").find(s)?.let {
            val a = it.groupValues[1].toInt()
            val b = it.groupValues[2].toInt()
            if (a in 1..MAX_PERIOD && b in 1..MAX_PERIOD) {
                return if (a <= b) a to b else b to a
            }
        }

        // 枚举 1,3 或 1、3 → 取最小到最大
        val nums = Regex("\\d{1,2}").findAll(s).map { it.value.toInt() }
            .filter { it in 1..MAX_PERIOD }.toList()
        if (nums.isNotEmpty()) {
            return nums.min() to nums.max()
        }
        return null
    }

    /**
     * 周次模式常量。
     *
     * 实际语义定义在 [WeekRules]，这里只是给导入模块留一个顺手的别名 ——
     * 规则必须只有一份，否则"导入说没冲突、界面说冲突"就会发生。
     */
    object WeekPattern {
        const val ALL = WeekRules.ALL
        const val ODD = WeekRules.ODD
        const val EVEN = WeekRules.EVEN
        const val CUSTOM = WeekRules.CUSTOM
    }

    /**
     * 解析周次，返回 `(模式, 具体周次)`。
     *
     * **关键：数字必须锚定在"周"字上。**
     * `第1-2节` 里的 `1-2` 如果被当成周次，整门课会变成"只上第 1、2 周"——
     * 这是最容易写错、也最难被发现的一类 bug（数据看着"有值"，就是全错）。
     */
    /**
     * 解析周次，返回 `(模式, 具体周次)`。
     *
     * **关键：数字必须锚定在"周"字上。**
     * `第1-2节` 里的 `1-2` 如果被当成周次，整门课会变成"只上第 1、2 周"——
     * 这是最容易写错、也最难被发现的一类 bug（数据看着"有值"，就是全错）。
     *
     * **第二个关键：「范围」与「单双修饰」必须分开解释。**
     * `4-6周(双)` 的正确结果是 `{4,6}`，不是"所有双周" ——
     * `(双)` 只修饰紧邻它的那段范围。整串判单双会把范围信息整体丢掉。
     */
    fun parseWeeks(raw: String): Pair<String, List<Int>?>? {
        if (raw.isBlank()) return null
        var s = raw.replace("[０-９]".toRegex()) { c ->
            (c.value[0].code - 0xFEE0).toChar().toString()
        }

        // 多段（`4-6周(双),7-16周`）：每段独立解析后取并集。
        // 单双修饰只在**没有范围**时才代表"全部单/双周"。
        //
        // 但 `1,3,5周` 这种**枚举**不能分段：拆开后 `1`、`3` 两段没有"周"字，
        // 会被逐一丢弃，最后只剩 `[5]`。判据是"是否存在 数字-数字 区间"。
        val hasRange = Regex("\\d{1,2}\\s*[-~－—到至]\\s*\\d{1,2}\\s*周").containsMatchIn(s)
        val hasSeparator = s.any { it in charArrayOf(',', '，', ';', '；') }
        if (hasSeparator && hasRange) {
            val union = LinkedHashSet<Int>()
            var sawOdd = false
            var sawEven = false
            var sawAll = false
            var anyParsed = false

            for (seg in s.split(',', '，', ';', '；')) {
                if (seg.isBlank()) continue
                val r = parseWeeksSegment(seg) ?: continue
                anyParsed = true
                val (mode, weeks) = r
                when (mode) {
                    WeekPattern.ODD -> sawOdd = true
                    WeekPattern.EVEN -> sawEven = true
                    WeekPattern.ALL -> sawAll = true
                    else -> union.addAll(weeks ?: emptyList())
                }
            }
            if (anyParsed) {
                // 只有单/双/全一种属性、没有任何显式周次时才整体用该模式
                if (union.isEmpty()) {
                    when {
                        sawOdd && !sawEven && !sawAll -> return WeekPattern.ODD to null
                        sawEven && !sawOdd && !sawAll -> return WeekPattern.EVEN to null
                        sawAll && !sawOdd && !sawEven -> return WeekPattern.ALL to null
                    }
                }
                val out = LinkedHashSet<Int>()
                if (sawAll) out.addAll(1..WeekRules.MAX_WEEK)
                if (sawOdd) out.addAll((1..WeekRules.MAX_WEEK).filter { it % 2 == 1 })
                if (sawEven) out.addAll((1..WeekRules.MAX_WEEK).filter { it % 2 == 0 })
                out.addAll(union)
                return collapse(out)
            }
        }

        // 单段路径也过一遍收敛：`1,2,…,16周` 这种枚举铺满全学期时，
        // 结果该是 ALL，而不是界面上显示成一长串自定义周次。
        val single = parseWeeksSegment(s) ?: return null
        return if (single.first == WeekPattern.CUSTOM && single.second != null) {
            collapse(single.second!!.toSet())
        } else {
            single
        }
    }

    /**
     * 解析**单段**周次。
     *
     * 顺序很重要：先摘花括号（最明确），再读范围，最后才看单双修饰。
     * 单双修饰只在**没有范围**时才升级为整门课的模式。
     */
    private fun parseWeeksSegment(seg: String): Pair<String, List<Int>?>? {
        var s = seg.trim()
        if (s.isEmpty()) return null

        // 花括号优先：教务系统把周次写在花括号里
        Regex("\\{([^}]*)\\}").find(s)?.let { m -> s = m.groupValues[1] }

        val odd = Regex("单周|单数周|奇数周|\\(单\\)|（单）|奇周").containsMatchIn(s)
        val even = Regex("双周|双数周|偶数周|\\(双\\)|（双）|偶周").containsMatchIn(s)

        // 范围：区间
        Regex("(\\d{1,2})\\s*[-~－—到至]\\s*(\\d{1,2})\\s*周").find(s)?.let {
            val a = it.groupValues[1].toInt()
            val b = it.groupValues[2].toInt()
            if (a in 1..WeekRules.MAX_WEEK && b in a..WeekRules.MAX_WEEK) {
                val range = (a..b).toList()
                return when {
                    odd -> WeekPattern.CUSTOM to range.filter { it % 2 == 1 }
                    even -> WeekPattern.CUSTOM to range.filter { it % 2 == 0 }
                    else -> WeekPattern.CUSTOM to range
                }
            }
        }

        // 范围：枚举（`1、3、5周`）
        val nums = Regex("\\d{1,2}").findAll(s).map { it.value.toInt() }
            .filter { it in 1..WeekRules.MAX_WEEK }.toList()
        if (nums.isNotEmpty() && s.contains("周")) {
            val list = nums.distinct().sorted()
            return when {
                odd -> WeekPattern.CUSTOM to list.filter { it % 2 == 1 }
                even -> WeekPattern.CUSTOM to list.filter { it % 2 == 0 }
                else -> WeekPattern.CUSTOM to list
            }
        }

        // 没有范围：单双修饰此时代表全部
        if (odd && !even) return WeekPattern.ODD to null
        if (even && !odd) return WeekPattern.EVEN to null
        if (Regex("全周|每周|全部周次").containsMatchIn(s)) return WeekPattern.ALL to null

        // 兜底：`1-16` 这种没写"周"字的区间。上限 20 周 ——
        // 超过 20 的更可能是节次或日期
        Regex("(\\d{1,2})\\s*[-~－—]\\s*(\\d{1,2})").find(s)?.let {
            val a = it.groupValues[1].toInt()
            val b = it.groupValues[2].toInt()
            if (a in 1..20 && b in a..20) return WeekPattern.CUSTOM to (a..b).toList()
        }
        return null
    }

    /** 周次集合收敛：满周退化成 ALL，避免界面显示成一长串自定义周次 */
    private fun collapse(out: Set<Int>): Pair<String, List<Int>?> {
        val sorted = out.filter { it in 1..WeekRules.MAX_WEEK }.sorted()
        if (sorted.isEmpty()) return WeekPattern.ALL to null
        return if (sorted.size >= WeekRules.MAX_WEEK) {
            WeekPattern.ALL to null
        } else {
            WeekPattern.CUSTOM to sorted
        }
    }

    /** 合并列解析结果 */
    data class Composite(
        val day: Int? = null,
        val periods: Pair<Int, Int>? = null,
        val weeks: Pair<String, List<Int>?>? = null,
    )

    /**
     * 解析"一整列什么都有"的单元格。
     *
     * 例：`星期一第1-2节{1-16周}`、`周三5-6节`、`1-16周 周一 3-4节`、
     * `周一 1-2节 1-16周 教三201`
     *
     * 策略：分段处理，各取所需 —— 周次先摘掉（它在花括号里，最明确），
     * 再从剩下的部分取星期与节次。
     */
    fun parseComposite(raw: String): Composite {
        val s = raw.trim()
        if (s.isEmpty()) return Composite()

        // 先摘周次段，避免它里面的数字干扰节次解析
        val weekSegment = Regex("\\{[^}]*\\}").find(s)?.value
            ?: Regex("\\d{1,2}\\s*[-~－—]\\s*\\d{1,2}\\s*周").find(s)?.value
            ?: Regex("(单周|双周|全周)").find(s)?.value

        val weeks = weekSegment?.let { parseWeeks(it) }

        // 去掉周次段后再找节次：`第1-2节` 或 `1-2节` 或裸 `1-2`
        val rest = s.replace(weekSegment ?: "\u0000", "")

        val periods = Regex("第?\\s*(\\d{1,2})\\s*[-~－—]\\s*(\\d{1,2})\\s*节")
            .find(rest)?.let {
                val a = it.groupValues[1].toInt()
                val b = it.groupValues[2].toInt()
                if (a in 1..MAX_PERIOD && b in 1..MAX_PERIOD) {
                    if (a <= b) a to b else b to a
                } else {
                    null
                }
            } ?: Regex("第\\s*(\\d{1,2})\\s*节").find(rest)?.let {
            val n = it.groupValues[1].toInt()
            if (n in 1..MAX_PERIOD) n to n else null
        }

        val day = parseDayOfWeek(rest)

        return Composite(day = day, periods = periods, weeks = weeks)
    }

    // ------------------------------------------------------------------
    // 5. 与既有课表的冲突判定
    // ------------------------------------------------------------------

    /**
     * 与既有课表的冲突判定。
     *
     * 复用 [CourseConflict]，与"手动添加课程"走同一套规则 ——
     * 两条路径各写一遍必然漂移，而漂移的表现是"导入时不报冲突、
     * 手动添加时又报"，用户无法理解也无法信任。
     */
    private fun findConflicts(
        row: ImportRowResult,
        existing: List<LocalEntry>,
        termId: String,
    ): List<String> {
        val day = row.dayOfWeek ?: return emptyList()
        val ps = row.periodStart ?: return emptyList()
        val pe = row.periodEnd ?: ps

        val slot = CourseSlot(
            termId = termId,
            courseName = row.courseName,
            dayOfWeek = day,
            periodStart = ps,
            periodEnd = pe,
            weekPattern = row.weekPattern,
            weekNumbers = row.weekNumbers?.joinToString(","),
            classroomRaw = row.classroom,
        )
        // 全部命中都要记下来：替换模式删的是"所有"撞上的旧课，
        // 只记第一个会留下一门删不掉的旧课继续和新课叠着。
        return CourseConflict.find(slot, existing).mapNotNull { it.other.entryId }
    }

    // ------------------------------------------------------------------
    // 6. 落库
    // ------------------------------------------------------------------

    /**
     * 一次导入的最终决定：哪些行写入、删哪些旧课、各跳过几行。
     *
     * 纯函数，[cn.campuslink.app.ui.AppViewModel.commitImport] 只负责执行 ——
     * "替换还是跳过"这套规则是导入里最容易写错的部分（删早了丢课、
     * 删晚了新旧叠着），必须有测试兜着。
     */
    fun decide(
        rows: List<ImportRowResult>,
        keepDuplicates: Boolean,
        replaceExisting: Boolean,
        policy: ConflictPolicy,
    ): CommitDecision {
        var skippedErrors = 0
        var skippedDuplicates = 0
        var skippedConflicts = 0

        // 整学期替换：旧课表先清空，冲突无从谈起，也不删单条。
        if (replaceExisting) {
            val imported = rows.filter {
                !it.hasError && (it.duplicateOf == null || keepDuplicates)
            }
            for (row in rows) {
                when {
                    row.hasError -> skippedErrors++
                    row.duplicateOf != null && !keepDuplicates -> skippedDuplicates++
                }
            }
            return CommitDecision(imported, emptyList(), skippedErrors, skippedDuplicates, 0)
        }

        val deleteIds = linkedSetOf<String>()
        if (policy == ConflictPolicy.REPLACE) {
            for (row in rows) {
                if (row.hasError) continue
                if (row.duplicateOf != null && !keepDuplicates) continue
                deleteIds += row.conflictsWith
            }
        }

        val imported = mutableListOf<ImportRowResult>()
        for (row in rows) {
            when {
                row.hasError -> skippedErrors++
                row.duplicateOf != null && !keepDuplicates -> skippedDuplicates++
                row.conflictWith != null && policy == ConflictPolicy.SKIP -> skippedConflicts++
                else -> imported += row
            }
        }
        return CommitDecision(
            rows = imported,
            deleteEntryIds = deleteIds.toList(),
            skippedErrors = skippedErrors,
            skippedDuplicates = skippedDuplicates,
            skippedConflicts = skippedConflicts,
        )
    }

    data class CommitDecision(
        val rows: List<ImportRowResult>,
        val deleteEntryIds: List<String>,
        val skippedErrors: Int,
        val skippedDuplicates: Int,
        val skippedConflicts: Int,
    )

    /** 把一行结果转成可写入 Room 的条目 */
    fun toEntry(
        row: ImportRowResult,
        termId: String,
        source: String,
        entryId: String = "TTE-${UUID.randomUUID()}",
    ): LocalEntry = LocalEntry(
        entryId = entryId,
        termId = termId,
        // 课程代码留空，不用课程名兜底。用课名顶替会让详情页「课程代码」
        // 一栏显示一个不存在的值 —— 比留空更糟。留空时该行自动隐藏。
        courseCode = row.courseCode,
        courseName = row.courseName,
        teachingClassCode = null,
        teacherName = row.teacher,
        dayOfWeek = row.dayOfWeek ?: 1,
        periodStart = row.periodStart ?: 1,
        periodEnd = row.periodEnd ?: 1,
        startTime = null,
        endTime = null,
        weekPattern = row.weekPattern,
        weekNumbers = row.weekNumbers?.joinToString(","),
        classroomRaw = row.classroom,
        note = row.note,
        color = null,
        source = source,
        serverVersion = 0,
        syncState = "PENDING_UPLOAD",
        updatedAt = System.currentTimeMillis(),
        deletedAt = null,
    )
}
