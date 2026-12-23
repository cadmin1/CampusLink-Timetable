package cn.campuslink.app.data.chaoxing

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 学习通（超星）页面的纯解析层：只做 HTML -> 数据类 的转换，不碰网络、不碰数据库。
 *
 * 为什么单独抽出来：这些页面是抓来的，结构随时会变。
 * 解析层必须是"最坏情况也不崩"的 —— 选择器对不上就逐级退让，
 * 全对不上就返回空列表，绝不让一次改版把整个刷新流程炸掉。
 *
 * 线程安全：object 里只放不可变的正则和 Formatter（两者都是线程安全的），
 * 没有可变状态，可以被任意线程并发调用。
 */
object ChaoxingParser {

    // 与 data.local.ChaoxingTask.KIND_HOMEWORK / KIND_EXAM 保持一致。
    // 这里写字面量是为了让解析层不依赖 Room 实体，纯 JVM 单测可以直接跑。
    private const val KIND_HOMEWORK = "HOMEWORK"
    private const val KIND_EXAM = "EXAM"

    /** 输出格式：ISO8601 本地时间，精确到分钟，如 2026-11-10T23:59 */
    private val ISO_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    // ------------------------------------------------------------------
    // 课程列表
    // ------------------------------------------------------------------

    /**
     * 解析"我的课程"页。容器是 div.course，凭据在属性上。
     * 缺 courseid（后续请求没法发）或缺标题的条目直接跳过。
     */
    fun parseCourses(html: String): List<CourseRef> = safely(emptyList()) {
        Jsoup.parse(html)
            .select("div.course")
            .mapNotNull { parseCourse(it) }
    }

    /**
     * 老版课程页（`/visit/courses`）的课程列表。
     *
     * 为什么还要读这一页：新版 `courselistdata` 只返回**部分**课程
     * （实测账号：新版 7 门，老版 22 门，"人工智能应用导论"只在老版里）。
     * 只认新接口就会漏课 —— 用户看到的是"这门课没作业"，
     * 其实是根本没去问过这门课。
     */
    fun parseCoursesLegacy(html: String): List<CourseRef> = safely(emptyList()) {
        Jsoup.parse(html)
            .select("li.courseItem")
            .mapNotNull { el ->
                val courseId = hiddenInputValue(el, "courseId")
                    ?: el.selectFirst("input[name=courseId]")?.attr("value")?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                val a = el.selectFirst("a.courseName") ?: return@mapNotNull null
                val href = a.attr("href")
                val title = a.attr("title").ifBlank { a.text() }.trim()
                if (title.isEmpty()) return@mapNotNull null

                // 日期不止一种写法，实测同一页里就有三种：
                //   "课程时间：2026年09月22日-2028年09月22日"（多数课）
                //   "第5次开课   开课时间：2019-09-16~2020-01-10"（"电力电子技术2019年下"）
                //   "2019.9.1—2019.12.28"（"工程识图及CAD制图"，连标签都没有）
                // 只认第一种的话，恰好是那几个最该收起的旧课一个都判不出来。
                // 取所有 p 拼起来，parseCourseEnd 会挑出其中最后一个日期。
                val timeText = el.select("p").joinToString(" ") { it.text() }
                CourseRef(
                    courseId = courseId,
                    classId = hiddenInputValue(el, "classId")
                        ?: el.selectFirst("input[name=classId]")?.attr("value").orEmpty(),
                    cpi = Regex("""[?&]cpi=(\d+)""").find(href)?.groupValues?.get(1),
                    enc = null,
                    openc = null,
                    title = title,
                    teacher = el.select("p").getOrNull(0)?.attr("title")?.takeIf { it.isNotBlank() },
                    endsAt = parseCourseEnd(timeText),
                )
            }
    }

    /**
     * 从课程块文字里取最晚的那个日期作为结课日期。
     *
     * 三种写法都要认：
     * - `课程时间：2026年09月22日-2028年09月22日`
     * - `第5次开课   开课时间：2019-09-16~2020-01-10`
     * - `2019.9.1—2019.12.28`
     */
    private fun parseCourseEnd(text: String): String? {
        val found = mutableListOf<String>()

        // yyyy年M月d日
        Regex("""(\d{4})年(\d{1,2})月(\d{1,2})日""").findAll(text).forEach { m ->
            val (y, mo, d) = m.destructured
            found += "%04d-%02d-%02d".format(y.toInt(), mo.toInt(), d.toInt())
        }
        // yyyy-M-d 与 yyyy.M.d（要求是完整日期，避免把 3 位的班级号当成日期）
        Regex("""(\d{4})[-.](\d{1,2})[-.](\d{1,2})(?!\d)""").findAll(text).forEach { m ->
            val (y, mo, d) = m.destructured
            val mo2 = mo.toInt()
            val d2 = d.toInt()
            if (mo2 in 1..12 && d2 in 1..31) {
                found += "%04d-%02d-%02d".format(y.toInt(), mo2, d2)
            }
        }
        // 字符串比较对 yyyy-MM-dd 就是时间顺序，直接取最大
        return found.maxOrNull()
    }

    /**
     * 课程 id 有三个来源，线上页面实际只用第二种：
     * 1. 容器属性 `courseid` / `clazzid`（旧版页面）；
     * 2. 容器内隐藏输入框 `<input name="courseId" value="268921498">`（2024 年后的线上版）；
     * 3. 容器 id `c_268921498` 与 `info="159061702_570836467"`（最后兜底）。
     */
    private fun parseCourse(el: Element): CourseRef? {
        val courseId = firstNonBlank(
            el.attr("courseid"),
            hiddenInputValue(el, "courseId"),
            el.id().removePrefix("c_").takeIf { it != el.id() && it.all(Char::isDigit) },
        ) ?: return null

        val title = courseTitle(el)
        if (title.isEmpty()) return null

        val info = el.attr("info").split('_')

        return CourseRef(
            courseId = courseId,
            classId = firstNonBlank(
                el.attr("clazzid"),
                hiddenInputValue(el, "clazzId"),
                info.getOrNull(0),
            ).orEmpty(),
            cpi = firstNonBlank(el.attr("cpi"), info.getOrNull(1)),
            enc = cleanAttr(el.attr("enc")),
            openc = cleanAttr(el.attr("openc")),
            title = title,
            teacher = courseTeacher(el),
            notOpen = el.selectFirst(".not-open-tip") != null,
        )
    }

    /** 隐藏输入框的值。name 大小写两种写法线上都出现过。 */
    private fun hiddenInputValue(el: Element, name: String): String? {
        val input = el.selectFirst("input[type=hidden][name=$name]")
            ?: el.selectFirst("input[type=hidden][name=${name.lowercase()}]")
            ?: el.selectFirst("input.$name")
            ?: return null
        return cleanAttr(input.attr("value"))
    }

    private fun courseTitle(el: Element): String {
        // 主路径：span.course-name（.course-name 是它的宽松版）
        textOf(el, "span.course-name", ".course-name").takeIf { it.isNotEmpty() }?.let { return it }
        // 退路：容器自己或内部元素上的 title 属性
        normalizeText(el.attr("title")).takeIf { it.isNotEmpty() }?.let { return it }
        normalizeText(el.selectFirst("[title]")?.attr("title")).takeIf { it.isNotEmpty() }?.let { return it }
        return ""
    }

    /**
     * 教师名。
     *
     * 课程块的 p 依次是"学校""教师"（分别 class=line2 color2 / line2 color3），
     * 所以不能取第一个 `.line2` —— 那会拿到学校名。优先认 `p.color3`，
     * 再退到最后一个 `.line2`，最后才用 p.course-info（旧版结构）。
     */
    private fun courseTeacher(el: Element): String? {
        normalizeText(el.selectFirst("p.color3")?.text()).takeIf { it.isNotEmpty() }?.let { return it }
        el.select("p.line2, p.course-info").lastOrNull()
            ?.let { normalizeText(it.text()) }?.takeIf { it.isNotEmpty() }?.let { return it }
        return null
    }

    // ------------------------------------------------------------------
    // 作业 / 考试列表
    // ------------------------------------------------------------------

    /** 作业列表。now 只在相对时间（"剩余 3 天"）需要换算时用到。 */
    fun parseWorkList(html: String, courseId: String, courseName: String): List<ParsedTask> =
        parseWorkList(html, courseId, courseName, LocalDateTime.now())

    /** 可测试版本：相对截止时间基于传入的 now 计算。 */
    fun parseWorkList(
        html: String,
        courseId: String,
        courseName: String,
        now: LocalDateTime,
    ): List<ParsedTask> = parseTaskList(html, courseId, courseName, KIND_HOMEWORK, now)

    /** 考试列表。 */
    fun parseExamList(html: String, courseId: String, courseName: String): List<ParsedTask> =
        parseExamList(html, courseId, courseName, LocalDateTime.now())

    /** 可测试版本：相对截止时间基于传入的 now 计算。 */
    fun parseExamList(
        html: String,
        courseId: String,
        courseName: String,
        now: LocalDateTime,
    ): List<ParsedTask> = parseTaskList(html, courseId, courseName, KIND_EXAM, now)

    private fun parseTaskList(
        html: String,
        courseId: String,
        courseName: String,
        kind: String,
        now: LocalDateTime,
    ): List<ParsedTask> = safely(emptyList()) {
        val doc = Jsoup.parse(html)
        // 线上容器是 div.ulDiv > ul > li。
        // 千万别加 li.lookLi：**未提交的作业/未开始的考试没有 lookLi class**，
        // 加上就正好漏掉全部的"待做"条目。
        var items = doc.select("div.ulDiv > ul > li")
        if (items.isEmpty()) items = doc.select("div.ulDiv li")
        if (items.isEmpty()) items = doc.select("div.bottomList > ul > li")
        // 没有 ul 包裹的 li 被解析器塞进了 body，所以按类名整体找
        if (items.isEmpty()) items = doc.select("div.bottomList li")
        val pageVars = PageVars.of(html)
        items.mapNotNull { parseTask(it, courseId, courseName, kind, now, pageVars) }
    }

    private fun parseTask(
        li: Element,
        courseId: String,
        courseName: String,
        kind: String,
        now: LocalDateTime,
        pageVars: PageVars? = null,
    ): ParsedTask? {
        val title = extractTitle(li)
        if (title.isEmpty()) return null // 没标题的条目没法展示，直接丢

        val statusRaw = extractStatus(li)

        // 线上新结构：三个 span.pt5 依次是开始时间 / 截止时间 / 状态，按标签文字挑，
        // 不按顺序取 —— 开始时间缺失时顺序会整体前移。
        // 旧结构（div.time）保留为兜底，页面改版是双向的，退路得一直留着。
        val deadlineRaw = labeledValue(li, "截止时间").ifBlank {
            // 考试页没有"截止时间"这一行，只有一段区间：
            // "考试时间：2026-11-04 22:05 至 2026-11-17 08:00"。
            // 早先直接拿第一个日期，于是把**开始时间**当成了截止时间，
            // 明明还能考的试显示成"已逾期"。
            rangeEnd(labeledValue(li, "考试时间"))
        }.ifBlank {
            normalizeText((li.selectFirst("div.time.notOver") ?: li.selectFirst("div.time"))?.text())
        }.ifBlank { null }
        val deadlineIso = deadlineRaw?.let { parseDeadline(it, now) }
            ?: parseDeadline(normalizeText(li.text()), now)

        return ParsedTask(
            courseId = courseId,
            courseName = courseName,
            kind = kind,
            title = title,
            statusRaw = statusRaw,
            pending = isPending(kind, statusRaw),
            deadlineIso = deadlineIso,
            deadlineRaw = deadlineRaw,
            detailUrl = extractDetailUrl(li, pageVars),
        )
    }

    /** 页面内联脚本里声明的课程上下文（inspectTask 点击时用它拼 doHomeWorkNew） */
    private data class PageVars(val courseId: String, val classId: String, val cpi: String) {
        companion object {
            fun of(html: String): PageVars? {
                val courseId = Regex("""var\s+courseId\s*=\s*["']?(\d+)""").find(html)?.groupValues?.get(1) ?: return null
                val classId = Regex("""var\s+classId\s*=\s*["']?(\d+)""").find(html)?.groupValues?.get(1) ?: return null
                val cpi = Regex("""var\s+cpi\s*=\s*["']?(\d+)""").find(html)?.groupValues?.get(1) ?: ""
                return PageVars(courseId, classId, cpi)
            }
        }
    }

    /**
     * 状态是否待办。
     *
     * 作业实测的六种状态：待做 / 已完成 / 待批阅 / 已过期 / 未开始。
     * 「待批阅」是**已提交**，不能算待办，否则用户会发现"交完了还催我"。
     * 考试同理，只是它还有"进行中"要算上。
     */
    private fun isPending(kind: String, statusRaw: String): Boolean = when (kind) {
        KIND_HOMEWORK ->
            statusRaw.contains("待做") || statusRaw.contains("未交") || statusRaw.contains("未开始")
        else ->
            statusRaw.contains("待做") || statusRaw.contains("未开始") || statusRaw.contains("进行中")
    }

    /**
     * 取时间区间的结束点。
     *
     * 学习通的写法有好几种：`起 至 止`、`起-止`、`起 ~ 止`，
     * 也可能只有一个时间（那就是它本身）。
     */
    private fun rangeEnd(text: String): String {
        val v = text.trim()
        if (v.isEmpty()) return ""
        for (sep in listOf("至", "~", "～")) {
            val i = v.lastIndexOf(sep)
            if (i >= 0) return v.substring(i + sep.length).trim()
        }
        // 用连字符时要求两边都有日期，避免把 "2026-11-17 08:00" 自己劈开
        val m = Regex("""\d{1,2}:\d{2}\s*-\s*(\d{4}-\d{1,2}-\d{1,2}.*)$""").find(v)
        if (m != null) return m.groupValues[1].trim()
        return v
    }

    /** 取 `标签：值` 形式文本里的值。span 结构是 `<span><span class="fl">截止时间：</span>2026-11-10 08:00</span>`。 */
    private fun labeledValue(li: Element, label: String): String {
        val hit = li.select("span.pt5").firstOrNull { it.text().contains(label) } ?: return ""
        // 直接抠掉标签自己的那个内层 span，剩下的就是值
        return normalizeText(hit.text().replace(label, "").replace("：", "").trim())
    }

    private fun extractTitle(li: Element): String {
        // 主路径：div.titTxt p a（title 属性最干净，文本可能带空白）
        val anchor = li.selectFirst("div.titTxt p a") ?: li.selectFirst("div.titTxt a")
        normalizeText(anchor?.attr("title")).takeIf { it.isNotEmpty() }?.let { return it }
        normalizeText(anchor?.text()).takeIf { it.isNotEmpty() }?.let { return it }

        // 退路：p.overHidden2.fl 之类的旧结构
        val preferred = li.selectFirst("p.overHidden2.fl")
            ?: li.selectFirst("p[class*=overHidden]")
        normalizeText(preferred?.text()).takeIf { it.isNotEmpty() }?.let { return it }

        for (p in li.select("p")) {
            if (p.classNames().any { it.equals("status", ignoreCase = true) }) continue
            val text = normalizeText(p.text())
            if (text.isNotEmpty()) return text
        }
        return ""
    }

    /**
     * 状态文案：优先 `作业状态：` 那个 span 里的 strong，退到任何 strong。
     * 线上状态放在 `<strong>已完成 <a>[重做]</a></strong>`，所以只要 strong 的直属文本。
     */
    private fun extractStatus(li: Element): String {
        labeledValue(li, "作业状态").takeIf { it.isNotEmpty() }?.let { return stripSubTags(it) }
        labeledValue(li, "考试状态").takeIf { it.isNotEmpty() }?.let { return stripSubTags(it) }

        val strong = li.selectFirst("div.titTxt strong") ?: li.selectFirst("strong")
        stripSubTags(normalizeText(strong?.text())).takeIf { it.isNotEmpty() }?.let { return it }

        // 旧结构：p.status
        val node = li.selectFirst("p.status")
            ?: li.selectFirst("span.status")
            ?: li.selectFirst(".status")
        return normalizeText(node?.text())
    }

    /** 去掉 `[重做]` 这类子标记，只留状态本身。 */
    private fun stripSubTags(raw: String): String =
        raw.replace(Regex("""\[[^\]]*]"""), "").trim()

    /**
     * 详情链接：li 的 data 属性 > a[href] > onclick 里抠出来的 URL。
     * data 不是标准 URL 形态时继续往后找，最后仍原样返回 data（可能是相对路径）。
     *
     * 还没开始的「待做」作业在列表里没有 href，只有 `class="inspectTask"` 的
     * `<a data=workId data2=workAnswerId>`，点击时由页面脚本拼出 doHomeWorkNew
     * 地址；这类作业补一条 doHomeWorkNew 链接（带 workId / workAnswerId）。
     */
    private fun extractDetailUrl(li: Element, pageVars: PageVars? = null): String? {
        val data = cleanAttr(li.attr("data"))

        if (data != null && looksLikeUrl(data)) return absoluteChaoxingUrl(data)

        val href = cleanAttr(li.selectFirst("a[href]")?.attr("href"))
        if (href != null && looksLikeUrl(href)) return absoluteChaoxingUrl(href)

        urlFromOnclick(li.attr("onclick"))?.let { return absoluteChaoxingUrl(it) }

        for (el in li.select("[onclick]")) {
            urlFromOnclick(el.attr("onclick"))?.let { return absoluteChaoxingUrl(it) }
        }

        // 待做作业：inspectTask 按钮（data=workId, data2=workAnswerId）
        val button = li.selectFirst("a.inspectTask, .inspectTask")
        val workId = cleanAttr(button?.attr("data"))
        val answerId = cleanAttr(button?.attr("data2"))
        if (pageVars != null && workId != null && answerId != null &&
            workId.all(Char::isDigit) && answerId.all(Char::isDigit)
        ) {
            return "https://mooc1.chaoxing.com/mooc-ans/work/doHomeWorkNew" +
                "?courseId=${pageVars.courseId}&classId=${pageVars.classId}" +
                "&workId=$workId&workAnswerId=$answerId&isdisplaytable=1&mooc=0&ut=s&cpi=${pageVars.cpi}"
        }

        return data?.let { absoluteChaoxingUrl(it) }
    }

    /**
     * 把学习通页里的链接补成绝对地址。
     *
     * ## 为什么非补不可
     *
     * 列表里给的是 `/mooc-ans/work/selectWorkQuestionYiPiYue?...` 这种相对路径。
     * 原样塞给 WebView，它会把 `/mooc-ans/...` 当成**本地文件**
     * （`file:///mooc-ans/...`），于是用户点进去只看到
     * "网页无法打开 / net::ERR_ACCESS_DENIED"。
     *
     * 协议相对地址（`//host/path`）同理，得补上 https。
     */
    private fun absoluteChaoxingUrl(raw: String): String {
        val v = raw.trim()
        return when {
            v.startsWith("//") -> "https:$v"
            v.startsWith("/") -> "https://mooc1.chaoxing.com$v"
            else -> v
        }
    }

    private fun urlFromOnclick(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        URL_IN_TEXT.find(raw)?.let { return cleanAttr(it.value.trimEnd(')', ';', ',', '\\', '\'')) }
        // 相对路径：onclick="location.href='/work/doHomeWorkNew?id=1'"
        PATH_IN_QUOTES.find(raw)?.let { return cleanAttr(it.groupValues[1]) }
        return null
    }

    private fun looksLikeUrl(value: String): Boolean {
        val v = value.trim()
        if (v.isEmpty() || v == "#") return false
        if (v.startsWith("javascript:", ignoreCase = true)) return false
        return v.startsWith("http://", ignoreCase = true) ||
            v.startsWith("https://", ignoreCase = true) ||
            v.startsWith("/") ||
            v.contains("/") ||
            v.contains("?")
    }

    // ------------------------------------------------------------------
    // 截止时间
    // ------------------------------------------------------------------

    /** 便捷重载；纯解析路径请用带 now 的版本。 */
    fun parseDeadline(raw: String?): String? = parseDeadline(raw, LocalDateTime.now())

    /**
     * 把学习通的各种时间文案解析成 ISO8601（yyyy-MM-ddTHH:mm），解析不出返回 null。
     *
     * 支持的形态（按优先级）：
     *  - 绝对时间：`2026-11-10 23:59` / `2026/11/10 23:59` / `2026年11月10日 23:59`
     *  - 短时间：`11-10 23:59` / `11月10日 23:59` -> 当年；若结果已过去 60 天以上则顺延到明年
     *  - 相对时间：`剩余 3 天 4 小时` -> now + 该时长
     *  - 都不是 -> null（不猜）
     */
    fun parseDeadline(raw: String?, now: LocalDateTime): String? {
        val text = normalizeText(raw)
        if (text.isEmpty()) return null
        val local = parseDeadlineLocal(text, now) ?: return null
        return local.format(ISO_MINUTE)
    }

    private fun parseDeadlineLocal(text: String, now: LocalDateTime): LocalDateTime? {
        // 1) 绝对时间，带不带"时分"都接受（不带时分按当天 23:59 算）
        ABS_DATETIME.find(text)?.let { m ->
            val year = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val day = m.groupValues[3].toInt()
            val hour = m.groupValues[4].toIntOrNull() ?: 23
            val minute = m.groupValues[5].toIntOrNull() ?: 59
            buildDate(year, month, day, hour, minute)?.let { return it }
        }

        // 2) 中文绝对时间：2026年11月10日 23:59
        ABS_DATETIME_CN.find(text)?.let { m ->
            val year = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            val day = m.groupValues[3].toInt()
            val hour = m.groupValues[4].toIntOrNull() ?: 23
            val minute = m.groupValues[5].toIntOrNull() ?: 59
            buildDate(year, month, day, hour, minute)?.let { return it }
        }

        // 3) 中文短时间：11月10日 23:59
        SHORT_DATETIME_CN.find(text)?.let { m ->
            buildShortDate(
                m.groupValues[1].toInt(),
                m.groupValues[2].toInt(),
                m.groupValues[3].toInt(),
                m.groupValues[4].toInt(),
                now,
            )?.let { return it }
        }

        // 4) 短时间：11-10 23:59
        SHORT_DATETIME.find(text)?.let { m ->
            buildShortDate(
                m.groupValues[1].toInt(),
                m.groupValues[2].toInt(),
                m.groupValues[3].toInt(),
                m.groupValues[4].toInt(),
                now,
            )?.let { return it }
        }

        // 5) 相对时间，只有出现"剩余/还剩/还有"才认，避免把标题里的数字当时长
        if (text.contains("剩余") || text.contains("还剩") || text.contains("还有")) {
            relativeDeadline(text, now)?.let { return it }
        }

        return null
    }

    private fun buildDate(year: Int, month: Int, day: Int, hour: Int, minute: Int): LocalDateTime? {
        if (hour !in 0..23 || minute !in 0..59) return null
        return try {
            LocalDateTime.of(year, month, day, hour, minute)
        } catch (e: DateTimeException) {
            null // 2 月 30 日之类的非法日期
        }
    }

    /** 短时间按当年算；超过 60 天才认为是"去年的日期"，顺延一年。 */
    private fun buildShortDate(
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        now: LocalDateTime,
    ): LocalDateTime? {
        val thisYear = buildDate(now.year, month, day, hour, minute)
        if (thisYear != null && !thisYear.isBefore(now.minusDays(60))) return thisYear
        // 当年 2 月 29 日不存在时，下一年可能成立；都不成立则用当年的结果（或 null）
        return buildDate(now.year + 1, month, day, hour, minute) ?: thisYear
    }

    private fun relativeDeadline(text: String, now: LocalDateTime): LocalDateTime? {
        val daysMatch = REL_DAYS.find(text)
        val hoursMatch = REL_HOURS.find(text)
        val minutesMatch = REL_MINUTES.find(text)
        val secondsMatch = REL_SECONDS.find(text)
        if (daysMatch == null && hoursMatch == null && minutesMatch == null && secondsMatch == null) {
            return null
        }

        val days = daysMatch?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val hours = hoursMatch?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val minutes = minutesMatch?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val seconds = secondsMatch?.groupValues?.get(1)?.toLongOrNull() ?: 0L

        return try {
            now.plusDays(days).plusHours(hours).plusMinutes(minutes).plusSeconds(seconds)
        } catch (e: RuntimeException) {
            null
        }
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    /** 解析永远不抛：抓取层拿到的是空列表，而不是一次崩溃。 */
    // ------------------------------------------------------------------
    // 成绩
    // ------------------------------------------------------------------

    /**
     * 解析「我的作业」表格视图里的得分。
     *
     * ## 为什么只有这张页面有分数
     *
     * 作业列表页（`getAllWork`）只给开始/截止时间和状态；同一个列表换成
     * `isdisplaytable=1&mooc=0` 的表格视图，右侧才多出一列「88分」。
     * 实测两者行结构相同（`div.ulDiv > ul > li`），差别只在
     * `.titOper` 里有没有那个红色的分数。
     *
     * 返回 标题 → 分数。标题作为键是因为作业的 workId 只出现在详情页
     * 链接里，而列表本身给的是同一个标题字符串。
     */
    fun parseScores(html: String): Map<String, Int> = safely(emptyMap()) {
        if (html.isBlank()) return@safely emptyMap()
        val doc = Jsoup.parse(html)
        val items = doc.select("div.ulDiv > ul > li")
            .ifEmpty { doc.select("div.ulDiv li") }
        val out = mutableMapOf<String, Int>()
        for (li in items) {
            val title = (li.selectFirst("a[title]")?.attr("title")?.trim()
                ?: li.selectFirst("p a")?.text()?.trim())
                ?.takeIf { it.isNotBlank() } ?: continue
            // 只认 .titOper 那一格里 <span> 的数字。
            // 退到整行文本会撞上"满分 100 分""剩余 3 天"之类的文案，
            // 给一条待做的作业凭空安一个分数 —— 那比没有分数糟得多。
            val oper = li.selectFirst(".titOper")?.text().orEmpty()
            val score = SCORE_IN_TEXT.find(oper)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            out[title] = score
        }
        out
    }

    // ------------------------------------------------------------------
    // 章节任务点
    // ------------------------------------------------------------------

    /**
     * 解析课程主页里的章节与**未完成任务点**数量。
     *
     * ## 真实结构（2026 年 11 月在真机上抓到的）
     *
     * ```html
     * <div class="units">
     *   <h2 class="levelfirst">
     *     <a title="模块一 职业规划基础认知"><span class="chapterNumber">第1章</span> ...</a>
     *   </h2>
     *   <div class="leveltwo">
     *     <h3><a aria-label="1.2 为什么要学习操作系统">
     *       <span class="chapterNumber">1.2</span>
     *       <span class="articlename" title="为什么要学习操作系统">...</span>
     *       <span class="icon">
     *         <input type="hidden" value="1" class="knowledgeJobCount">
     *         <em class="orange">1</em>
     *       </span>
     *     </a></h3>
     *   </div>
     * </div>
     * ```
     *
     * 学习通**只给未完成数**：`knowledgeJobCount` 是它的原始值，
     * `em.orange` 是显示在界面上的那个橙色角标。没有"总数"这一项，
     * 所以这里也只有一个 `remaining` —— 界面不要试图算完成率。
     *
     * `em.openlock`（没任务点 / 未解锁）和 `em.blank`（闯关模式发放）
     * 都不算任务点，遇到时跳过。
     */
    fun parseChapters(html: String, courseId: String, courseName: String): List<ParsedChapter> =
        safely(emptyList()) {
            if (html.isBlank()) return@safely emptyList()
            val doc = Jsoup.parse(html)

            // 章容器。老版页面用 chapter_unit / chapter_item，保留作为退让；
            // 现在的线上版本是 div.units / div.levelfirst。
            val units = listOf("div.units", "div.chapter_unit", "div.chapter_item")
                .asSequence()
                .map { doc.select(it) }
                .firstOrNull { it.isNotEmpty() }
                ?: return@safely emptyList()

            // 嵌套的章容器只算最外层，否则同一批任务点会被数两遍
            val outer = units.filter { unit ->
                generateSequence(unit.parent()) { it.parent() }
                    .none { it in units }
            }.ifEmpty { units }

            outer.mapIndexedNotNull { index, unit ->
                val title = chapterTitle(unit) ?: return@mapIndexedNotNull null
                val remaining = unfinishedPoints(unit)
                // 没有未完成任务点的章不进列表 —— 这一块只回答
                // "还有哪几章没做完"，做完的章只是噪音
                if (remaining <= 0) return@mapIndexedNotNull null
                ParsedChapter(
                    courseId = courseId,
                    courseName = courseName,
                    title = title,
                    order = index + 1,
                    remaining = remaining,
                )
            }.distinctBy { it.title }
        }

    /** 章标题：优先 levelfirst 里的 a[title]，其次 articlename / 文本 */
    private fun chapterTitle(unit: Element): String? {
        val selectors = listOf(
            "h2.levelfirst a[title]",
            "h2.levelfirst",
            ".chapter_text",
            ".chapter_head",
            "h1",
            "h2",
            "h3",
            ".chapter_name",
        )
        for (selector in selectors) {
            val el = unit.selectFirst(selector) ?: continue
            val raw = el.attr("title").ifBlank { el.text() }
            val text = normalizeChapterTitle(raw)
            if (text.isNotBlank()) return text
        }
        return null
    }

    /** HTML 实体、全角空格、换行都按空白处理；"第1章"这种序号前缀去掉 */
    private fun normalizeChapterTitle(raw: String): String {
        val collapsed = raw
            .replace("\u00a0", " ")
            .replace("\u3000", " ")
            .replace("\u2007", " ")
            .replace("\u202f", " ")
            .replace("\u200b", "")
            .replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
        // 标题里常带"第1章"前缀，和界面上的章节号重复，去掉更干净
        return collapsed.replace(Regex("^第\\s*\\d+\\s*章\\s*[:：]?\\s*"), "").trim()
    }

    /**
     * 一章里还剩几个任务点。
     *
     * 以 `span.icon` 为单位：一个 icon 就是一个任务点槽位。
     * 其中 `input.knowledgeJobCount` 是原始数值，`em.orange` 是界面上
     * 显示的那个数字 —— 前者读不到才退到后者；两个都没有就是 0（未解锁）。
     */
    private fun unfinishedPoints(unit: Element): Int {
        val icons = unit.select("span.icon")
        if (icons.isNotEmpty()) {
            return icons.sumOf { icon ->
                icon.selectFirst("input.knowledgeJobCount")
                    ?.attr("value")?.trim()?.toIntOrNull()
                    ?: icon.selectFirst("em.orange")
                        ?.text()?.trim()?.toIntOrNull()
                    ?: 0
            }
        }
        // 退让：老版本把数量直接写在 em.orange 上，外面没有 span.icon
        return unit.select("em.orange").sumOf { it.text().trim().toIntOrNull() ?: 0 }
    }

    private inline fun <T> safely(fallback: T, block: () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            fallback
        }

    private fun textOf(el: Element, vararg selectors: String): String {
        for (selector in selectors) {
            val node = el.selectFirst(selector) ?: continue
            val text = normalizeText(node.text())
            if (text.isNotEmpty()) return text
        }
        return ""
    }

    /** 按顺序取第一个非空值，全空返回 null。 */
    private fun firstNonBlank(vararg candidates: String?): String? {
        for (c in candidates) {
            val v = c?.trim().orEmpty()
            if (v.isNotEmpty()) return v
        }
        return null
    }

    /** 去掉空白/HTML 实体，并把连续空白压成一个空格。 */
    private fun normalizeText(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val decoded = if (raw.indexOf('&') >= 0) decodeEntities(raw) else raw
        return decoded.replace(WHITESPACE_RUN, " ").trim()
    }

    private fun decodeEntities(raw: String): String {
        var s = raw
            .replace("&nbsp;", " ")
            .replace("&ensp;", " ")
            .replace("&emsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
        s = NUMERIC_ENTITY.replace(s) { m ->
            val radix = if (m.groupValues[1].isNotEmpty()) 16 else 10
            val code = m.groupValues[2].toIntOrNull(radix)
            if (code == null || code <= 0 || code > 0x10FFFF) {
                m.value
            } else {
                runCatching { String(Character.toChars(code)) }.getOrDefault(m.value)
            }
        }
        return s
    }

    /** 属性里的值只做 trim + 去掉换行/制表符，不 collapse（URL 里的空格不可信）。 */
    private fun cleanAttr(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return ATTRIBUTE_BREAKS.replace(trimmed, "").ifEmpty { null }
    }

    private val WHITESPACE_RUN = Regex("[\\s\\u00a0\\u3000\\u2007\\u202f\\u200b]+")

    /** 标题里 Jsoup 不会自动折叠的 Unicode 空白（含全角空格、&ensp;、&emsp;）。 */
    private val UNICODE_SPACES = Regex("[\\u00a0\\u1680\\u2000-\\u200a\\u200b\\u202f\\u205f\\u3000]+")

    // 类名词元拆分：icon-yiwancheng / icon_yiwancheng / iconYiwancheng 都能拆开
    private val CAMEL_BOUNDARY = Regex("([a-z0-9])([A-Z])")
    private val CLASS_TOKEN_SEPARATORS = Regex("[-_\\s]+")

    // 只有这些词元才代表完成；icon-jiedian 这类纯任务点标记不在其中
    private val DONE_CLASS_TOKENS = setOf(
        "yiwancheng",
        "finished",
        "complete",
        "completed",
        "done",
        "success",
        "successful",
    )

    // 否定词优先：not-finished / incomplete / undone / weiwancheng 一律不算完成
    private val NOT_DONE_CLASS_TOKENS = setOf(
        "not",
        "no",
        "un",
        "wei",
        "weiwancheng",
        "incomplete",
        "uncompleted",
        "undone",
        "unfinished",
        "false",
    )

    private val ATTRIBUTE_BREAKS = Regex("[\\r\\n\\t]+")
    private val NUMERIC_ENTITY = Regex("""&#(x?)([0-9a-fA-F]+);""")

    // 绝对时间：2026-11-10 23:59 / 2026/11/10 23:59 / 2026.11.10 23:59
    private val ABS_DATETIME =
        Regex("""(\d{4})\s*[-/.]\s*(\d{1,2})\s*[-/.]\s*(\d{1,2})(?:[\sT]+(\d{1,2})\s*[:：]\s*(\d{1,2}))?""")

    // 中文绝对时间：2026年11月10日 23:59
    private val ABS_DATETIME_CN =
        Regex("""(\d{4})\s*年\s*(\d{1,2})\s*月\s*(\d{1,2})\s*[日号]?(?:\s*(\d{1,2})\s*[:：]\s*(\d{1,2}))?""")

    // 中文短时间：11月10日 23:59
    private val SHORT_DATETIME_CN =
        Regex("""(?<!\d)(\d{1,2})\s*月\s*(\d{1,2})\s*[日号]\s*(\d{1,2})\s*[:：]\s*(\d{1,2})""")

    // 短时间：11-10 23:59 / 11/10 23:59。左侧不能紧跟数字或分隔符，否则会从 2026-11-10 里切一段
    private val SHORT_DATETIME =
        Regex("""(?<![\d/.-])(\d{1,2})\s*[-/]\s*(\d{1,2})[\sT]+(\d{1,2})\s*[:：]\s*(\d{1,2})""")

    private val REL_DAYS = Regex("""(\d+)\s*天""")
    private val REL_HOURS = Regex("""(\d+)\s*(?:个)?\s*(?:小时|时)""")
    private val REL_MINUTES = Regex("""(\d+)\s*分""")
    private val REL_SECONDS = Regex("""(\d+)\s*秒""")

    /** "任务点 3/5" / "3/5 个任务点" */
    /** "88分" / "100 分" */
    private val SCORE_IN_TEXT = Regex("""(\d{1,3})\s*分""")

    private val TASKPOINT_RATIO =
        Regex("""任务点[^\d]{0,8}(\d{1,3})\s*/\s*(\d{1,3})""")

    private val URL_IN_TEXT = Regex("""https?://[^\s'"]+""")
    private val PATH_IN_QUOTES = Regex("""['"](/[^'"]*)['"]""")
}
