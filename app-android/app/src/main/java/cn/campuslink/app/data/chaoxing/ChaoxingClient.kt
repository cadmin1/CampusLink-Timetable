package cn.campuslink.app.data.chaoxing

import android.util.Log
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 学习通抓取客户端。
 *
 * ## 为什么是抓页面而不是调 API
 *
 * 学习通没有公开 API。作业与考试只有"每门课一个列表页"，
 * 没有"跨课程全部待办"的接口 —— 所以必须：
 * 先拿课程列表 → 再逐门课拉作业和考试，然后解析 HTML。
 *
 * ## 每门课都要先换一张"门票"
 *
 * 作业/考试接口要求的 `enc` 和 `openc` **不在课程列表里**，必须先去课程主页
 * 换一次：`stucoursemiddle` 会 302 到带 `enc` 的地址，课程主页 HTML 里带着
 * `openc`。两个都缺一不可，缺了只会拿到"暂无内容"或"您长时间没有操作"，
 * 看起来和"这门课没作业"一模一样。
 *
 * ## 参数大小写不能想当然
 *
 * 课程列表用全小写 `courseid/clazzid`；作业和考试改用驼峰 `courseId/classId`。
 * 混用不是"没有结果"，是 403 或"无权限的操作"。
 *
 * ## 限流
 *
 * 实测学习通对这套接口没有硬限流（连续 20 次无间隔请求全部正常），
 * 唯一的"风控"是 `enc` 本身 10~30 分钟的 TTL。仍然保留请求间隔：
 * 26 门课多花十几秒，换来的是不会在别人账号上触发风控。
 *
 * ## 部分失败不能拖垮整体
 *
 * 十门课里有一门失败，不应该让整个列表变空。失败的课程记进
 * [ChaoxingSnapshot.failedCourses]，其余照常返回。
 */
class ChaoxingClient(
    private val cookie: suspend () -> String?,
    private val http: OkHttpClient = defaultHttp(),
) {


    companion object {
        private const val TAG = "Chaoxing"

        /** 同一条链路上两次请求的最小间隔（跨课程是并发的，互不叠加） */
        const val REQUEST_GAP_MS = 120L

        /**
         * 同时抓几门课。
         *
         * 逐门串行时 10 门课要 40 次请求、二十多秒；4 路并发把总时长
         * 压到最慢那条链路，实测从二十多秒降到 6 秒左右。
         * 不设更高：学习通的 enc 换取与列表页都有风控，4 路已经够快。
         */
        private const val MAX_PARALLEL = 6

        /** 列表最多翻几页，防分页参数异常时无限翻 */
        private const val MAX_PAGES = 10

        private const val UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        // 课程列表：全小写参数
        private const val URL_COURSE_LIST =
            "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/courselistdata"

        // 换 enc 的入口：全小写参数，读 302 的 Location
        private const val URL_COURSE_MIDDLE =
            "https://mooc1.chaoxing.com/visit/stucoursemiddle"

        // 课程主页：从里面抠 openc
        private const val URL_COURSE_HOME =
            "https://mooc1.chaoxing.com/mooc-ans/mycourse/studentcourse"

        // 老版课程页：比新版 courselistdata 全（实测 7 门 vs 22 门）
        private const val URL_COURSE_LEGACY = "https://mooc1.chaoxing.com/visit/courses"

        // 作业与考试：驼峰参数，且带 enc / openc / ut=s
        private const val URL_WORK_LIST = "https://mooc1.chaoxing.com/work/getAllWork"

        // 同一个列表的"表格视图"：右侧多一列分数
        private const val URL_WORK_TABLE =
            "https://mooc1.chaoxing.com/mooc-ans/work/getAllWork"
        private const val URL_EXAM_LIST = "https://mooc1.chaoxing.com/exam-ans/exam/test"

        fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            // 不跟随重定向：登录态失效时学习通会 302 到 passport，
            // 换 enc 时我们要的也是 302 的 Location 本身。
            .followRedirects(false)
            .build()
    }

    /**
     * 一门课的作业/考试接口所需的签名参数，外加从同一张主页里读出的章节进度。
     *
     * 章节和 openc 来自**同一个页面**，所以抓章节不额外发请求 ——
     * 这是把它做进这次刷新而不是单独一个"抓章节"按钮的原因。
     */
    private data class CourseParams(
        val enc: String,
        val openc: String,
        val chapters: List<ParsedChapter> = emptyList(),
    )

    /**
     * 拉一次全量。
     */
    suspend fun fetchAll(): Result<ChaoxingSnapshot> = withContext(Dispatchers.IO) {
        val cookieStr = cookie()
        if (cookieStr.isNullOrBlank()) {
            return@withContext Result.failure(ChaoxingException("未登录学习通", expired = true))
        }

        try {
            val coursesHtml = post(URL_COURSE_LIST, formBody())
                ?: return@withContext Result.failure(ChaoxingException("网络异常", expired = false))

            if (looksLikeLoginPage(coursesHtml)) {
                return@withContext Result.failure(
                    ChaoxingException("学习通登录已过期", expired = true),
                )
            }

            val courses = mergeCourses(
                primary = ChaoxingParser.parseCourses(coursesHtml),
                legacy = ChaoxingParser.parseCoursesLegacy(get(URL_COURSE_LEGACY).orEmpty()),
            )
            if (courses.isEmpty()) {
                return@withContext Result.success(
                    ChaoxingSnapshot(
                        courses = emptyList(),
                        tasks = emptyList(),
                        failedCourses = emptyList(),
                        sessionExpired = false,
                    ),
                )
            }

            // 逐门串行是"提取很慢"的主因：每门课要换一次 enc、拉一次主页、
            // 再拉作业和考试，四步之间有间隔，十门课叠起来二十多秒。
            // 门与门之间没有依赖，并发做，总时长约等于最慢的那一门。
            val semaphore = Semaphore(MAX_PARALLEL)
            val results = coroutineScope {
                courses.map { c ->
                    async {
                        semaphore.withPermit { fetchCourse(c) }
                    }
                }.awaitAll()
            }

            val rawTasks = results.flatMap { it.tasks }
                .distinctBy { "${it.courseId}|${it.kind}|${it.title}|${it.deadlineIso}" }

            // 已结课的课不再占着列表：实测老版课程页会给到 2019–2022 的课，
            // 它们的作业全堆在"已完成"里，把本学期的压到看不见。
            // 判断依据见 CourseEnder：课程时间优先，没有就看最晚的截止时间。
            val endedIds = CourseEnder.endedCourseIds(
                courses = courses,
                tasks = rawTasks,
                today = java.time.LocalDate.now(),
            )
            // 待做的作业一条都不能被过滤掉 —— 万一判断错了，
            // 用户漏交作业的代价远大于列表里多几行旧数据
            val tasks = rawTasks
                .filter { it.courseId !in endedIds || it.pending }
                .sortedWith(compareBy({ it.deadlineIso == null }, { it.deadlineIso }))

            // 还有待办的课必须留着：判断错的时候，那条作业得跟着课一起留在界面上
            val liveCourseIds = tasks.map { it.courseId }.toSet()
            val keptCourses = courses.filter { c ->
                c.courseId !in endedIds || c.courseId in liveCourseIds
            }
            // 只有"整门都收起了"的课才连同课程行一起删；留着待办的那门
            // 课程记录还得在，否则下次刷新它就成了没头没尾的一条作业
            val droppedIds = endedIds - liveCourseIds

            // 已结课的课一律不出章节任务点 —— 哪怕它因为还有一条待交作业
            // 而留在列表里。任务点是"这学期还要看什么"，课都结束了就没有意义。
            val chapters = results.flatMap { it.chapters }
                .filter { it.courseId !in endedIds }
                .distinctBy { "${it.courseId}|${it.title}" }

            Result.success(
                ChaoxingSnapshot(
                    courses = keptCourses,
                    tasks = tasks,
                    chapters = chapters,
                    failedCourses = results.flatMap { it.failed }.distinct(),
                    sessionExpired = false,
                    notOpenCourses = keptCourses.filter { it.notOpen }.map { it.title },
                    fetchedCourseIds = results.filter { it.ok }.map { it.courseId },
                    endedCourses = courses.filter { it.courseId in endedIds }.map { it.title },
                    endedCourseIds = droppedIds.toList(),
                    endedAllCourseIds = endedIds.toList(),
                ),
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 取消不是失败，必须原样抛出去。吞掉的话外层会把"用户切走了"
            // 当成"这门课抓取失败"，然后 delay 立即返回、循环继续把
            // 剩下的课全部打完 —— 用户已经离开页面，请求还在跑。
            throw e
        } catch (e: Exception) {
            // 只记录类型，不打印 URL 与 cookie —— cookie 出现在日志里等于泄漏账号
            Log.w(TAG, "抓取失败: ${e.javaClass.simpleName}")
            Result.failure(ChaoxingException("抓取失败：${e.message ?: "未知错误"}", expired = false))
        }
    }

    // ------------------------------------------------------------------

    /**
     * 换一门课的 enc + openc。拿不全就返回 null（这门课跳过）。
     *
     * `enc` 有 10~30 分钟 TTL，所以每次都重新换，不做缓存：
     * 缓存带来的"用过期 enc 换一屋子空列表"比多花一次请求糟得多。
     */
    private suspend fun resolveParams(c: CourseRef): CourseParams? {
        delay(REQUEST_GAP_MS)
        val enc = resolveEnc(c) ?: return null
        delay(REQUEST_GAP_MS)
        val page = resolveCoursePage(c, enc) ?: return null
        return CourseParams(enc, page.first, page.second)
    }

    /** `stucoursemiddle` 会 302 到带 enc 的地址，enc 就在 Location 里。 */
    private suspend fun resolveEnc(c: CourseRef): String? {
        val url = buildString {
            append(URL_COURSE_MIDDLE)
            // 这个端点只认全小写
            append("?courseid=").append(c.courseId)
            append("&clazzid=").append(c.classId)
            append("&vc=1")
            c.cpi?.let { append("&cpi=").append(it) }
        }
        val location = locationOf(get(url)) ?: return null
        return ENC_IN_URL.find(location)?.groupValues?.get(1)
    }

    /**
     * 课程主页 HTML 里带着 openc（在作业/考试的内链上），
     * 同时也是章节列表页 —— 顺手把章节任务点一起读出来。
     */
    private suspend fun resolveCoursePage(
        c: CourseRef,
        enc: String,
    ): Pair<String, List<ParsedChapter>>? {
        val url = buildString {
            append(URL_COURSE_HOME)
            append("?courseId=").append(c.courseId)
            append("&clazzid=").append(c.classId)
            c.cpi?.let { append("&cpi=").append(it) }
            append("&enc=").append(enc)
            append("&fromMiddle=1&vc=1")
        }
        val html = get(url) ?: return null
        if (looksLikeLoginPage(html)) return null
        val openc = OPEN_C_IN_HTML.find(html)?.groupValues?.get(1) ?: return null
        // 章节解析失败不能影响作业抓取：openc 拿到了就继续，
        // 章节列表空着只是"没读到进度"，不是这门课失败
        val chapters = runCatching {
            ChaoxingParser.parseChapters(html, c.courseId, c.title)
        }.getOrDefault(emptyList())
        return openc to chapters
    }

    /**
     * 合并两套课程列表。
     *
     * 新版接口只给了一部分课，老版页给全了但没有"未开课"标记，
     * 所以以新版为准（它带 notOpen），老版补齐新版没给的。
     *
     * 这里**不**按结课日期剔除：老版页 22 门课里只有 13 门带「课程时间」，
     * 而且 2019–2022 那批旧课一个都没带 —— 早期在这里按 endsAt 过滤，
     * 一门都没拦下来，白跑了几十次请求。真正有效的判断要用抓回来的
     * 截止时间，见 [CourseEnder]，它得等任务到手才能下结论。
     */
    private fun mergeCourses(primary: List<CourseRef>, legacy: List<CourseRef>): List<CourseRef> {
        val seen = mutableSetOf<String>()
        val out = mutableListOf<CourseRef>()
        for (c in primary) {
            val key = "${c.courseId}_${c.classId}"
            if (seen.add(key)) out += c
        }
        for (c in legacy) {
            val key = "${c.courseId}_${c.classId}"
            if (key in seen) continue
            seen += key
            out += c.copy(notOpen = false)
        }
        return out
    }

    /** 一门课的结果：作业 + 考试，以及这门课自己的失败记录 */
    private data class CourseResult(
        val courseId: String,
        val ok: Boolean = true,
        val tasks: List<ParsedTask> = emptyList(),
        val failed: List<String> = emptyList(),
        val chapters: List<ParsedChapter> = emptyList(),
    )

    /**
     * 抓一门课。
     *
     * 未开课的课直接返回空：它没有任何作业/考试，也不该被算作失败。
     */
    private suspend fun fetchCourse(c: CourseRef): CourseResult {
        if (c.notOpen) return CourseResult(courseId = c.courseId)

        // 换不到 enc 多半是"这门课已经结束/没有权限"（老版课程页里躺着
        // 好几年前的课）。这种事不该报成"获取失败"，否则用户会以为
        // 是登录或网络坏了，一遍遍点刷新。
        val params = resolveParams(c) ?: return CourseResult(courseId = c.courseId, ok = false)

        val work = fetchWork(c, params)
        val exam = fetchExam(c, params)
        // 分数只在这张「表格视图」里，而且只对已批阅的作业有值 ——
        // 没有作业可批阅的课不必多发一次请求
        val scored = if (work.isNullOrEmpty()) emptyList() else fetchScores(c, params, work)
        if (work == null || exam == null) {
            return CourseResult(
                courseId = c.courseId,
                ok = false,
                tasks = (scored.ifEmpty { work } ?: exam).orEmpty(),
                failed = listOf(c.title),
                // 作业没抓全，但章节是另一张页面读出来的，照常带上
                chapters = params.chapters,
            )
        }
        return CourseResult(
            courseId = c.courseId,
            tasks = scored + exam,
            chapters = params.chapters,
        )
    }

    private suspend fun fetchWork(c: CourseRef, params: CourseParams): List<ParsedTask>? {
        // 「我的作业」列表，分页参数是 pageNum
        val base = buildString {
            append(URL_WORK_LIST)
            append("?courseId=").append(c.courseId)
            append("&classId=").append(c.classId)
            append("&ut=s")
            append("&enc=").append(params.enc)
            c.cpi?.let { append("&cpi=").append(it) }
            append("&openc=").append(params.openc)
        }
        return fetchAllPages(
            urlForPage = { page -> if (page == 1) base else "$base&pageNum=$page" },
            parse = { html -> ChaoxingParser.parseWorkList(html, c.courseId, c.title) },
        )
    }

    /**
     * 把列表里的作业补上分数。
     *
     * 「我的作业」表格视图（`isdisplaytable=1&mooc=0`）和普通列表是同一份
     * 数据的两种渲染，行结构一致，只是多了 `.titOper` 里那个红色分数。
     * 所以只发一次请求、解析出 标题→分数，再按标题合并 ——
     * 不给每条作业各发一次详情请求。
     */
    private suspend fun fetchScores(
        c: CourseRef,
        params: CourseParams,
        work: List<ParsedTask>,
    ): List<ParsedTask> {
        delay(REQUEST_GAP_MS)
        val url = buildString {
            append(URL_WORK_TABLE)
            append("?classId=").append(c.classId)
            append("&courseId=").append(c.courseId)
            append("&isdisplaytable=1&mooc=0&ut=s")
            append("&enc=").append(params.enc)
            c.cpi?.let { append("&cpi=").append(it) }
            append("&openc=").append(params.openc)
        }
        val html = get(url) ?: return work
        if (looksLikeLoginPage(html) || looksLikeExpiredTicket(html)) return work
        val scores = ChaoxingParser.parseScores(html)
        if (scores.isEmpty()) return work
        return work.map { task ->
            task.copy(score = scores[task.title.trim()])
        }
    }

    private suspend fun fetchExam(c: CourseRef, params: CourseParams): List<ParsedTask>? {
        // 考试列表的分页是 start/size 而不是 pageNum（见页面里的 changePage）
        val base = buildString {
            append(URL_EXAM_LIST)
            append("?courseId=").append(c.courseId)
            append("&classId=").append(c.classId)
            append("&ut=s")
            append("&enc=").append(params.enc)
            c.cpi?.let { append("&cpi=").append(it) }
            append("&openc=").append(params.openc)
        }
        return fetchAllPages(
            urlForPage = { page ->
                if (page == 1) "$base&examsystem=0"
                else "$base&examsystem=0&start=${(page - 1) * EXAM_PAGE_SIZE}&size=$EXAM_PAGE_SIZE"
            },
            parse = { html -> ChaoxingParser.parseExamList(html, c.courseId, c.title) },
        )
    }

    /**
     * 把一个分页列表全部取回。
     *
     * 早先只取第一页 —— 一学期作业多起来之后，第二页开始的条目
     * 永远是"看不见"，这就是"内容不完全"的直接原因。
     *
     * 返回 null 表示这一页本身就失败了（登录失效 / 门票过期 / 网络），
     * 调用方据此记一笔失败；返回空列表才是"真的没有"。
     */
    private suspend fun fetchAllPages(
        urlForPage: (Int) -> String,
        parse: (String) -> List<ParsedTask>,
    ): List<ParsedTask>? {
        val first = get(urlForPage(1)) ?: return null
        if (looksLikeLoginPage(first) || looksLikeExpiredTicket(first)) return null

        val out = parse(first).toMutableList()
        val total = totalPages(first)
        if (total > 1) {
            for (page in 2..total.coerceAtMost(MAX_PAGES)) {
                delay(REQUEST_GAP_MS)
                val html = get(urlForPage(page)) ?: break
                if (looksLikeLoginPage(html) || looksLikeExpiredTicket(html)) break
                val parsed = parse(html)
                // 有些翻页参数不被识别时会原样返回第一页，去重后即停止
                if (parsed.isEmpty() || parsed.all { it in out }) break
                out += parsed
            }
        }
        return out.distinctBy { "${it.kind}|${it.title}|${it.deadlineIso}" }
    }

    private fun totalPages(html: String): Int = chaoxingTotalPages(html, MAX_PAGES)

    private fun formBody(): FormBody = FormBody.Builder()
        .add("courseType", "1")
        .add("courseFolderId", "0")
        .add("query", "")
        .add("superstarClass", "0")
        .build()

    /**
     * 登录失效的判定。
     *
     * 学习通失效时不会返回 401，而是把请求 302 到 passport 登录页、
     * 或者直接渲染登录表单。所以只能看内容里有没有 passport 域名或登录框。
     */
    private fun looksLikeLoginPage(html: String): Boolean {
        if (html.isBlank()) return true
        val head = html.take(4000)
        return head.contains("passport2.chaoxing.com") ||
            head.contains("请先登录") ||
            head.contains("id=\"loginForm\"") ||
            head.contains("name=\"uname\"")
    }

    /**
     * "门票过期"页。
     *
     * enc/openc 过期时学习通返回 HTTP 200 的 880 字节提示页，正文是
     * "您长时间没有操作…"。它既不是登录页也不是空列表，不单独识别就会被
     * 解析成"这门课没作业"——用户永远不知道自己漏了作业。
     */
    private fun looksLikeExpiredTicket(html: String): Boolean {
        if (html.isBlank()) return false
        if (html.length > 4000) return false // 正常列表页都远大于这个尺寸
        val head = html.take(2000)
        return head.contains("长时间没有操作") ||
            head.contains("无权限的操作") ||
            head.contains("没有此页面访问权限")
    }

    /** 从重定向响应里取出 Location。我们的 [get] 把 3xx 折叠成了这个标记字符串。 */
    private fun locationOf(body: String?): String? =
        body?.takeIf { it.startsWith(LOCATION_PREFIX) }?.removePrefix(LOCATION_PREFIX)

    private suspend fun post(url: String, body: FormBody): String? {
        val req = Request.Builder()
            .url(url)
            .post(body)
            .header("User-Agent", UA)
            .header("Cookie", cookie() ?: "")
            .build()
        return execute(req)
    }

    private suspend fun get(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Cookie", cookie() ?: "")
            .build()
        return execute(req)
    }

    private fun execute(req: Request): String? {
        http.newCall(req).execute().use { res ->
            if (res.code == 403) {
                throw IOException("被拒绝访问")
            }
            if (res.code in 300..399) {
                // 不跟随重定向：调用方要靠 Location 拿 enc，或者判断是否跳去了登录页
                return LOCATION_PREFIX + (res.header("Location") ?: "")
            }
            if (!res.isSuccessful) return null
            return res.body?.string()
        }
    }
}

/** 302 Location 的临时载体。用前缀而不是额外返回值，是为了让 [get] 保持单一返回类型。 */
private const val LOCATION_PREFIX = "\u0000redirect:"

private val ENC_IN_URL = Regex("""[?&]enc=([A-Za-z0-9]+)""")
private val PAGER_CALL = Regex("""page\.showPage\(\s*[^,]+,\s*([^,]+),""")
private val CEIL_ARGS = Regex("""(\d+)\s*/\s*(\d+)""")
/** 考试列表每页 9 条，和页面里 changePage 的 size 必须一致 */
private const val EXAM_PAGE_SIZE = 9
private val OPEN_C_IN_HTML = Regex("""openc=([a-f0-9]{16,})""")

/** 刷新结果 */
data class ChaoxingSnapshot(
    val courses: List<CourseRef>,
    val tasks: List<ParsedTask>,
    /** 课程章节的任务点进度。读不到的课不在这里，界面按"没读到"处理 */
    val chapters: List<ParsedChapter> = emptyList(),
    val failedCourses: List<String>,
    val sessionExpired: Boolean,
    /** 还没开课的课程名：不是失败，界面上要分开说 */
    val notOpenCourses: List<String> = emptyList(),
    /** 本轮成功抓到的课程 id —— 只在这些课里清理过期待办 */
    val fetchedCourseIds: List<String> = emptyList(),
    /**
     * 已经结课的课程名。
     *
     * 它们的作业/考试不再进列表，但要说一声 —— 悄悄少几门课，
     * 用户会以为抓漏了（之前正是"作业不全"那个问题的直觉）。
     */
    val endedCourses: List<String> = emptyList(),
    /** 已结课的课程 id：库里它们的历史记录要整门清掉 */
    val endedCourseIds: List<String> = emptyList(),
    /**
     * 所有被判定为已结课的课程 id（含那些因为还有待交作业而留在列表里的）。
     * 章节任务点按这个整批清掉。
     */
    val endedAllCourseIds: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = tasks.isEmpty()
}

class ChaoxingException(
    override val message: String,
    /** true 表示需要用户重新登录（而不是网络问题） */
    val expired: Boolean,
) : Exception(message)

/**
 * 解析分页控件的总页数。
 *
 * 页面里是 `page.showPage(当前页, 总页数, "changePage", ...)`，但两种写法
 * 都出现过：直接写数字（作业页），或者 `Math.ceil(总数/每页)`（考试页）。
 * 两种都要能读 —— 读不出来就只取第一页，宁可少翻也不能把列表搞空。
 */
internal fun chaoxingTotalPages(html: String, maxPages: Int = 10): Int {
    val raw = PAGER_CALL.find(html)?.groupValues?.getOrNull(1)?.trim() ?: return 1
    val total = when {
        raw.all(Char::isDigit) -> raw.toIntOrNull()
        raw.startsWith("Math.ceil") -> CEIL_ARGS.find(raw)?.let { m ->
            val count = m.groupValues[1].toIntOrNull() ?: return@let null
            val size = m.groupValues[2].toIntOrNull() ?: return@let null
            if (size > 0) (count + size - 1) / size else 1
        }
        else -> null
    } ?: return 1
    return total.coerceIn(1, maxPages)
}
