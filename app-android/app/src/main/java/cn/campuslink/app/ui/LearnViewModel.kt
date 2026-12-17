package cn.campuslink.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.chaoxing.ChaoxingClient
import cn.campuslink.app.data.chaoxing.ChaoxingException
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.local.StudyCountdown
import cn.campuslink.app.notify.ReminderWorkers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 学习通的状态容器。
 *
 * ## 为什么不在 AppViewModel 里
 *
 * AppViewModel 已经 1700+ 行。学习通的抓取与缓存生命周期和主课表独立
 * （用户可能一直不登录学习通），塞进去只会让那个本就很胖的类更难维护。
 * 导入向导之所以挂在 AppViewModel，是因为它要写课表主数据，
 * 而这里只读课表，没有那层耦合。
 *
 * ## 这里现在只管学习通
 *
 * 原来这个类还兼管 AI 学习规划（问卷、排计划、AI 网页对话），
 * 那整套功能已经去掉，相关的状态、请求与落库逻辑一并删除。
 * 现在它只回答一件事：**学习通里有哪些作业和考试**。
 */
class LearnViewModel(
    app: Application,
    private val container: CampusLinkApp,
) : AndroidViewModel(app) {


    companion object {
        /** 缓存超过这个时长，打开页面时静默刷新 */
        const val STALE_AFTER_MS = 10 * 60 * 1000L

        fun factory(app: CampusLinkApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    LearnViewModel(app, app) as T
            }
    }

    private val db = container.database
    private val chaoxingDao = db.chaoxingDao()
    private val countdownDao = db.studyCountdownDao()
    private val sessionStore = container.sessionStore

    private val chaoxing = ChaoxingClient(cookie = { sessionStore.chaoxingCookie() })

    private val _state = MutableStateFlow(LearnUiState())
    val state: StateFlow<LearnUiState> = _state.asStateFlow()

    private var refreshJob: Job? = null

    init {
        observeData()
        autoRefreshIfStale()
    }

    // ------------------------------------------------------------------
    // 数据观察
    // ------------------------------------------------------------------

    private fun observeData() {
        viewModelScope.launch {
            chaoxingDao.observePending().collect { tasks ->
                _state.update { it.copy(tasks = tasks.map(TaskUi::from)) }
            }
        }
        viewModelScope.launch {
            chaoxingDao.observeDone().collect { done ->
                _state.update { it.copy(doneTasks = done.map(TaskUi::from)) }
            }
        }
        viewModelScope.launch {
            countdownDao.observeAll().collect { items ->
                _state.update { it.copy(countdowns = items) }
            }
        }
        viewModelScope.launch {
            chaoxingDao.observeCourses().collect { list ->
                _state.update { it.copy(courses = list) }
            }
        }
        viewModelScope.launch {
            chaoxingDao.observeOpenChapters().collect { chapters ->
                _state.update { it.copy(chapters = chapters) }
            }
        }
        viewModelScope.launch {
            sessionStore.chaoxingCookieFlow.collect { cookie ->
                _state.update { it.copy(loggedIn = !cookie.isNullOrBlank()) }
            }
        }
        viewModelScope.launch {
            sessionStore.chaoxingPhoneFlow.collect { phone ->
                _state.update { it.copy(chaoxingPhone = phone) }
            }
        }
    }

    private fun autoRefreshIfStale() {
        viewModelScope.launch {
            val last = chaoxingDao.lastFetchedAt()
            val stale = last == null || System.currentTimeMillis() - last > STALE_AFTER_MS
            val cookie = sessionStore.chaoxingCookie()
            if (stale && !cookie.isNullOrBlank()) {
                refresh(silent = true)
            }
        }
    }

    // ------------------------------------------------------------------
    // 学习通
    // ------------------------------------------------------------------

    fun onLoginSucceeded(cookie: String, phone: String?) {
        viewModelScope.launch {
            sessionStore.saveChaoxingSession(cookie, phone)
            // needLogin 必须一起清掉：它只由失败分支写过，留着的话
            // LaunchedEffect(state.needLogin) 在页面重组时会把登录页再弹一次，
            // 用户刚登完就被弹回去
            _state.update { it.copy(error = null, needLogin = false) }
            refresh(silent = false)
        }
    }

    fun logout() {
        viewModelScope.launch {
            // WebView 的 cookie 是另一份，不清的话"退出"之后
            // 再点进作业详情仍然是以登录身份打开的。
            //
            // 但只能清学习通域名：CookieManager 是全局共用的，
            // removeAllCookies 会把其它站点的登录一起踢掉。
            cn.campuslink.app.data.ChaoxingCookies.expire(sessionStore.chaoxingCookie())
            sessionStore.clearChaoxingSession()
            // **必须清课程与章节缓存**，否则换账号登录后：
            // observeCourses/observeOpenChapters 仍在发射上一个人的数据，
            // 新账号会先看到别人的课程列表，点进去还能看到别人的成绩。
            // 内存里的也要一起清 —— 只清库的话 UI 要等下一次发射才更新。
            runCatching {
                chaoxingDao.clearTasks()
                chaoxingDao.clearCourses()
                chaoxingDao.deleteOrphanChapters()
            }
            _state.update {
                it.copy(
                    tasks = emptyList(),
                    doneTasks = emptyList(),
                    courses = emptyList(),
                    chapters = emptyList(),
                    error = null,
                    needLogin = false,
                    loggedIn = false,
                )
            }
        }
    }

    /**
     * 用户从登录页主动返回。
     *
     * `needLogin` 不清的话，页面一重组 `LaunchedEffect(state.needLogin)`
     * 就把登录页再弹回来，用户出不去。返回 = "我现在不想登录"，
     * 那就该被尊重，下次刷新真过期了会再提醒。
     */
    fun dismissLoginPrompt() = _state.update { it.copy(needLogin = false) }

    fun refresh(silent: Boolean = false) {
        // 没有 cookie 就没有可刷的东西。
        //
        // 否则会退化成：过期 → 清 cookie → 某个调用方又触发一次刷新 →
        // fetchAll 发现"未登录"立刻返回失败 → 又走一遍过期清理 →
        // 又弹一次登录页。用户看到的就是"一直刷新"。
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            if (sessionStore.chaoxingCookie().isNullOrBlank()) {
                _state.update { it.copy(refreshing = false, needLogin = true) }
                return@launch
            }
            _state.update { it.copy(refreshing = true, error = null) }

            val started = System.currentTimeMillis()
            val result = chaoxing.fetchAll()
            result
                .onSuccess { snap ->
                    if (snap.sessionExpired) {
                        handleSessionExpired()
                        _state.update {
                            it.copy(
                                refreshing = false,
                                needLogin = true,
                                error = "学习通登录已过期，请重新登录",
                            )
                        }
                        return@launch
                    }

                    chaoxingDao.upsertCourses(
                        snap.courses.map { c ->
                            cn.campuslink.app.data.local.ChaoxingCourse(
                                courseId = c.courseId,
                                classId = c.classId,
                                cpi = c.cpi,
                                enc = c.enc,
                                title = c.title,
                                teacher = c.teacher,
                                courseUrl = null,
                                fetchedAt = started,
                            )
                        },
                    )
                    chaoxingDao.upsertTasks(snap.tasks.map { t -> t.toEntity(started) })
                    // 章节进度来自课程主页，和 openc 同一次请求拿到的
                    if (snap.chapters.isNotEmpty()) {
                        chaoxingDao.upsertChapters(
                            snap.chapters.map { c ->
                                cn.campuslink.app.data.local.ChaoxingChapter(
                                    chapterId = "${c.courseId}|${c.order}|${c.title}",
                                    courseId = c.courseId,
                                    courseName = c.courseName,
                                    title = c.title,
                                    order = c.order,
                                    // 学习通只给未完成数，完成数/总数未知。
                                    // 存 0 表示"没有这个信息"，界面据此不画进度条。
                                    doneCount = 0,
                                    totalCount = 0,
                                    remaining = c.remaining,
                                    fetchedAt = started,
                                )
                            },
                        )
                    }
                    // 只清"本轮抓成功的课里、这次没再出现的章"。
                    //
                    // 前提是本轮**确实解析出了章节**：学习通改版时解析器
                    // 会静默返回空列表，这时若照常清理，用户之前攒下的
                    // 进度会一次性被抹掉 —— 宁可留旧数据，也不能把他
                    // "哪几章看完了"的记录清空。
                    if (snap.chapters.isNotEmpty() && snap.fetchedCourseIds.isNotEmpty()) {
                        chaoxingDao.pruneStaleChapters(started, snap.fetchedCourseIds)
                    }
                    // 只清理"本轮抓成功的课里、本次没再出现的已完成作业"。
                    // 必须限定 courseIds 且要求本轮真的抓到了课 ——
                    // 解析器一旦返回空（学习通改版/网络抖动），不带限定的清理
                    // 会把用户全部完成记录一次抹掉，且没有任何提示。
                    if (snap.fetchedCourseIds.isNotEmpty()) {
                        chaoxingDao.pruneStaleDone(started, snap.fetchedCourseIds)
                    }
                    // 抓成功的课里，本轮没再出现的待办要删掉：
                    // 学习通里撤掉的作业不该一直挂着，改过 id 规则后的
                    // 残留旧行也靠它清（否则同一条会显示两次）
                    if (snap.fetchedCourseIds.isNotEmpty()) {
                        chaoxingDao.pruneStalePending(started, snap.fetchedCourseIds)
                    }
                    // 已结课的课本轮根本没抓，pruneStaleDone 清不到它们的旧行，
                    // 得按 courseId 整门删（只删已完成的，待办一律留着）
                    if (snap.endedCourseIds.isNotEmpty()) {
                        chaoxingDao.deleteDoneOfCourses(snap.endedCourseIds)
                        chaoxingDao.deleteCourses(snap.endedCourseIds)
                    }
                    // 已结课的课不再出章节任务点
                    if (snap.endedAllCourseIds.isNotEmpty()) {
                        chaoxingDao.deleteChaptersOfCourses(snap.endedAllCourseIds)
                    }
                    // 自愈：把"课程表里已经没有这门课"的章节一并清掉
                    chaoxingDao.deleteOrphanChapters()

                    _state.update {
                        it.copy(
                            refreshing = false,
                            lastRefreshAt = started,
                            failedCourses = snap.failedCourses,
                            notOpenCourses = snap.notOpenCourses,
                            endedCourses = snap.endedCourses,
                            // 刷成功说明 cookie 是好的，登录页不该再弹
                            needLogin = false,
                        )
                    }
                    // 作业的截止时间可能变了（延期、提前、新增），
                    // 重排截止提醒 —— 排的是 WorkManager 的一次性任务，
                    // 不依赖前台服务常驻，息屏/被 MIUI 清后台也能准时弹。
                    runCatching { ReminderWorkers.rescheduleHomeworks(container, chaoxingDao.all()) }
                }
                .onFailure { e ->
                    val expired = (e as? ChaoxingException)?.expired == true
                    if (expired) {
                        // 会话过期走的是这条路，不是 onSuccess(sessionExpired)。
                        //
                        // 两份 cookie 都要清：只清 SessionStore 那份的话，
                        // 登录页一打开，WebView 里那个**已经失效但仍然带
                        // _uid** 的 cookie 会被立刻认成"登录成功"，同一个
                        // 坏 cookie 又被存回来 —— 刷新 → 过期 → 弹登录 →
                        // 秒成功 → 再刷新，无限循环，用户一次都没机会输密码。
                        // 实际清理在 handleSessionExpired() 里，两条过期路径共用。
                        handleSessionExpired()
                    }
                    _state.update {
                        it.copy(
                            refreshing = false,
                            needLogin = expired,
                            error = e.message ?: "刷新失败",
                        )
                    }
                }
        }
    }

    /**
     * 会话过期后的统一收尾：清两份 cookie、清跨账号的缓存、记冷却时刻。
     *
     * 两条路径都会走到这里 —— `fetchAll` 直接返回 `sessionExpired`，
     * 或者抛 `ChaoxingException(expired = true)`。以前清理只写在其中一条上，
     * 另一条就留下坏 cookie，登录页一打开就"秒登录成功"。
     */
    private suspend fun handleSessionExpired() {
        val stale = sessionStore.chaoxingCookie()
        sessionStore.clearChaoxingSession()
        // 必须清 WebView 那份，见 ChaoxingCookies 的说明
        cn.campuslink.app.data.ChaoxingCookies.expire(stale)
        runCatching {
            chaoxingDao.clearTasks()
            chaoxingDao.clearCourses()
            chaoxingDao.deleteOrphanChapters()
        }
    }

    /** 关掉顶部那条错误提示 */
    fun dismissError() = _state.update { it.copy(error = null) }

    // ------------------------------------------------------------------
    // 自定义倒计时
    // ------------------------------------------------------------------

    /**
     * 新增或修改一个自定义倒计时。
     *
     * 预置的考研/国考已经去掉了（用户要的是作业倒计时），现在这张表里
     * 的每一条都是用户自己加的 —— 所以 id 要自己生成，不能沿用"KAOYAN"
     * 那种固定值，否则两个同名倒计时会互相覆盖。
     */
    fun saveCountdown(item: StudyCountdown) {
        viewModelScope.launch {
            countdownDao.upsert(item)
        }
    }

    fun deleteCountdown(id: String) {
        viewModelScope.launch {
            countdownDao.delete(id)
        }
    }
}

// ======================================================================
// UI 状态
// ======================================================================

data class LearnUiState(
    val tasks: List<TaskUi> = emptyList(),
    val doneTasks: List<TaskUi> = emptyList(),
    /** 考研/国考倒计时 */
    val countdowns: List<StudyCountdown> = emptyList(),
    /** 学习通里还有任务点没做完的章节 */
    val chapters: List<cn.campuslink.app.data.local.ChaoxingChapter> = emptyList(),
    /** 学习通课程列表：打开「综合成绩」时要用它拿 classId / cpi */
    val courses: List<cn.campuslink.app.data.local.ChaoxingCourse> = emptyList(),
    val loggedIn: Boolean = false,
    val needLogin: Boolean = false,
    val chaoxingPhone: String? = null,
    val refreshing: Boolean = false,
    val lastRefreshAt: Long? = null,
    val failedCourses: List<String> = emptyList(),
    /** 课程还没开课，抓不到作业是正常的 —— 不能和"失败"混在一起说 */
    val notOpenCourses: List<String> = emptyList(),
    /**
     * 已结课的课程名：它们的作业不再进列表。
     *
     * 必须让用户知道被收起了几门，否则"少了几门课"会被当成又抓漏了。
     */
    val endedCourses: List<String> = emptyList(),
    val error: String? = null,
)

/** 列表用的任务视图模型（把实体里的时间解析一次，避免每次重组都解析） */
data class TaskUi(
    val taskId: String,
    val title: String,
    val courseName: String,
    val kind: String,
    val statusRaw: String,
    val pending: Boolean,
    val deadline: String?,
    val deadlineRaw: String?,
    val detailUrl: String?,
    /** 得分；null = 没批或没交 */
    val score: Int? = null,
) {
    val isExam: Boolean get() = kind == ChaoxingTask.KIND_EXAM

    companion object {
        fun from(t: ChaoxingTask) = TaskUi(
            taskId = t.taskId,
            title = t.title,
            courseName = t.courseName,
            kind = t.kind,
            statusRaw = t.statusRaw,
            pending = t.pending,
            deadline = t.deadline,
            deadlineRaw = t.deadlineRaw,
            detailUrl = t.detailUrl,
            score = t.score,
        )
    }
}

private fun sha256Hex(text: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

private fun cn.campuslink.app.data.chaoxing.ParsedTask.toEntity(fetchedAt: Long) = ChaoxingTask(
    // 用标题的 SHA-256 前 16 位，不用 String.hashCode()：
    // 后者只有 32 位，不同作业撞上同一个值时后一条会把前一条覆盖掉，
    // 一条作业就凭空消失了。
    taskId = "${courseId}_${kind}_${sha256Hex(title).take(16)}",
    courseId = courseId,
    courseName = courseName,
    kind = kind,
    title = title,
    statusRaw = statusRaw,
    pending = pending,
    deadline = deadlineIso,
    deadlineRaw = deadlineRaw,
    detailUrl = detailUrl,
    fetchedAt = fetchedAt,
    score = score,
)

/**
 * TaskUi 转回实体，供列表渲染用。
 *
 * 为什么要兜这一圈：TaskUi 是给界面看的（字段已解析好），
 * 而列表组件吃的是实体。这个方向的转换只用于显示，不写库。
 */
internal fun TaskUi.toEntity() = ChaoxingTask(
    taskId = taskId,
    courseId = "",
    courseName = courseName,
    kind = kind,
    title = title,
    statusRaw = statusRaw,
    pending = pending,
    deadline = deadline,
    deadlineRaw = deadlineRaw,
    detailUrl = detailUrl,
    fetchedAt = 0L,
    score = score,
)
