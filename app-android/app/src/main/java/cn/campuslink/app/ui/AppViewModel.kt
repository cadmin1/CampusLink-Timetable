package cn.campuslink.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import android.util.Log
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.SessionStore
import cn.campuslink.app.data.import.ConflictPolicy
import cn.campuslink.app.data.import.ImportException
import cn.campuslink.app.data.import.ImportField
import cn.campuslink.app.data.import.ImportPlan
import cn.campuslink.app.data.import.RawSheet
import cn.campuslink.app.data.import.TimetableImport
import cn.campuslink.app.data.SyncState
import cn.campuslink.app.data.TimetableRepository
import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.local.LocalTodo
import cn.campuslink.app.data.local.LocalOverride
import cn.campuslink.app.data.local.LocalTerm
import cn.campuslink.app.data.timetable.ConflictHit
import cn.campuslink.app.data.timetable.CourseConflict
import cn.campuslink.app.data.timetable.CourseSlot
import cn.campuslink.app.data.timetable.PeriodSchedule
import cn.campuslink.app.data.timetable.PeriodSchedules
import cn.campuslink.app.data.timetable.PeriodTime
import cn.campuslink.app.data.timetable.TimetableComposer
import cn.campuslink.app.notify.ReminderRefresh
import cn.campuslink.app.notify.ReminderWorkers
import cn.campuslink.app.data.timetable.TermCalendar
import cn.campuslink.app.data.remote.ApiException
import cn.campuslink.app.data.remote.MeResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/**
 * 单 Activity 的状态容器。
 *
 * 设计取舍：用一个 ViewModel，因为页面间共享的状态
 * （角色、离线模式、当前学期）远多于各自独立的状态。
 * 等页面各自长了独立生命周期再拆。
 */
class AppViewModel(
    private val repo: TimetableRepository,
    private val session: SessionStore,
    /** 只为上课提醒的闹钟调度用；其余逻辑一律走 repo / session */
    private val app: CampusLinkApp,
) : ViewModel() {

    /**
     * 上次自动定位用的键（`termId|开学日`）。
     *
     * 存值而不是布尔：用户补设或改了开学日时要重新定位一次，
     * 布尔会把它当成"已经定位过"直接跳过。
     */
    private var lastLocatedKey: String? = null

    /**
     * 本次会话里用户是否手动切过周次。
     *
     * 手动切过就不再自动定位 —— 用户翻了半天课表，被一个后台刷新
     * 弹回本周是很烦的。进程重启后重置，所以每次打开还是会对到本周。
     */
    private var weekTouchedByUser = false

    /** 本次会话是否已判断过"要不要引导设置开学日" */
    private var startDatePrompted = false

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        // 鉴权信息由会话流统一驱动赋值：登录/登出/恢复身份三条路径
        // 都走这里，不存在"某条路径忘了给 ApiClient 塞令牌"的可能。
        viewModelScope.launch {
            combine(session.accessToken, session.deviceId) { t, d -> t to d }
                .collect { (t, d) -> repo.setAuth(t, d) }
        }
        // 网络可达性由 HTTP 层上报，而不是问系统"有没有连 WiFi" ——
        // 校园网里"连着网但到不了服务端"太常见了。
        repo.onNetworkReachable = { reachable ->
        }
        // 课程表：本地优先，直接观察 Room，不等网络。
        //
        // 必须用 flatMapLatest 跟着 termId 走：写成
        // `repo.observeTerm(_uiState.value.termId)` 的话 termId 只在
        // 初始化时读一次，之后切换学期**课表根本不会刷新** ——
        // 用户看到的是上一个学期的课，还会以为是自己看错了。
        viewModelScope.launch {
            _uiState
                .map { it.termId }
                .distinctUntilChanged()
                .flatMapLatest { termId -> repo.observeTerm(termId) }
                .collect { list ->
                    _uiState.update { it.copy(entries = list) }
                    // 课表到位之后才判断"要不要引导设开学日" ——
                    // 空课表时提示没有意义，用户还不知道自己需要它
                    maybePromptStartDate()
                    // 课表变了，提醒必须跟着变：否则会出现
                    // "课已经调走了，提醒还在原来的时间响"
                    refreshReminders()
                }
        }
        viewModelScope.launch {
            session.offlineManual.collect { off ->
                // 启动时就要生效：用户上次选了本地模式，这次一进来就不能联网
                repo.setLocalOnly(off)
                _uiState.update { it.copy(offlineManual = off) }
            }
        }
        // 学期以本地库为准（唯一真相来源），不再读 session 的旧值
        viewModelScope.launch {
            repo.ensureDefaultTerm()
            repo.observeTerms().collect { list ->
                val current = list.firstOrNull { it.isCurrent } ?: list.firstOrNull()
                _uiState.update {
                    it.copy(
                        terms = list,
                        termId = current?.termId ?: it.termId,
                        week = it.week.coerceAtLeast(1),
                    )
                }
                // 按开学日定位到当前周。
                //
                // 定位键用 `termId|开学日` 而不是只用开学日：切到另一个
                // 开学日恰好相同的学期时，只用开学日会判定成"没变化"而
                // 不重定位。
                //
                // 且只在用户本次会话没手动切过周次时才动 —— 用户翻了半天
                // 课表，后台一个数据刷新把他弹回本周是很烦的。
                val startIso = current?.startDate
                val start = TermCalendar.parseDate(startIso)
                val key = "${current?.termId}|$startIso"
                if (start != null && key != lastLocatedKey) {
                    lastLocatedKey = key
                    autoLocateWeek(start)
                }

                // 学期数据就绪后也判断一次：entries 可能先于 terms 到达，
                // 那样上面那次调用会因为 terms 为空而直接返回。
                maybePromptStartDate()

            }
        }
        viewModelScope.launch {
            repo.observeOverrides().collect { list ->
                _uiState.update { it.copy(overrides = list) }
            }
        }
        // 待办列表。
        //
        // 这一段之前**漏了** —— UiState.todos 声明了、界面也在读，
        // 但没有任何地方往里写。后果是：待办能保存进数据库，
        // 但列表永远显示"还没有待办"，用户以为没存上。
        // 界面上完全看不出异常（空状态是合法的），只有对着数据库才发现。
        viewModelScope.launch {
            repo.observeTodos().collect { list ->
                _uiState.update { it.copy(todos = list) }
            }
        }
        viewModelScope.launch {
            session.notifyPermissionAsked.collect { asked ->
                _uiState.update { it.copy(notifyPermissionAsked = asked) }
            }
        }
        viewModelScope.launch {
            session.muteOnClass.collect { on ->
                _uiState.update { it.copy(muteOnClass = on) }
            }
        }
        // 提醒设置必须从存储同步回界面。
        //
        // 不接这一段的话，UiState 里那个写死的默认值会一直挂在界面上，
        // 用户点开关也看不到变化 —— 而真正生效的是存储里的值，
        // 两者一旦不一致，就会出现"开关是开的但提醒不响"。
        viewModelScope.launch {
            session.reminderEnabled.collect { on ->
                _uiState.update { it.copy(reminderEnabled = on) }
            }
        }
        viewModelScope.launch {
            session.reminderMinutes.collect { m ->
                _uiState.update { it.copy(reminderMinutes = m) }
            }
        }

        // 选中项要从**合并后的列表**里找，不能只查内置 ——
        // 用户自己建的作息表不在 PeriodSchedules 里
        viewModelScope.launch {
            combine(
                session.periodScheduleId,
                repo.observeSchedules(),
            ) { id, all -> id to all }
                .collect { (id, all) ->
                    _uiState.update {
                        it.copy(
                            allSchedules = all,
                            schedule = all.firstOrNull { sc -> sc.id == id },
                        )
                    }
                    // 作息表决定了"几点上课"，换了作息就要重排提醒
                    refreshReminders()
                }
        }
        restoreIdentity()
    }

    // ------------------------------------------------------------------
    // 身份
    // ------------------------------------------------------------------

    /**
     * 恢复身份。
     * **未登录不阻塞**：没有令牌就保持 GUEST，本地课表照常可用。
     */
    private fun restoreIdentity() {
        viewModelScope.launch {
            val token = session.currentAccessToken()
            if (token.isNullOrBlank()) {
                _uiState.update { it.copy(role = UserRole.GUEST, account = null) }
                return@launch
            }

            // 有令牌就是登录态。**不依赖 cachedUserState**：那只是离线启动用的
            // 缓存，缓存缺失（清过数据但 token 还在）不该把用户踢成未登录。
            _uiState.update { it.copy(role = UserRole.LOGGED_IN) }
            session.cacheUserState("LOGGED_IN")
            // 本地存的展示名先把名字点亮 —— 冷启动到网络校验返回之间
            // 不该出现"已登录但没名字"的空档；断网时它就是唯一的名字来源。
            session.currentDisplayName()?.let { name ->
                _uiState.update { it.copy(account = name) }
            }

            // 验证令牌是否还有效。**按配置分流**：Supabase 模式问 Supabase，
            // 旧后端模式才问 /auth/me。之前无条件调 applyIdentity(repo.me())，
            // 结果是 Supabase 登录的用户每次冷启动都在请求一个不存在的服务，
            // 失败后 role 又回落 GUEST —— 表现就是"刚登录又变成未登录"。
            if (repo.cloudConfigured) {
                // 先续期：access token 可能已经过期（App 以前从不调用 refresh，
                // 一小时后冷启动就会被 401 踢下线）
                ensureFreshSession()
                val freshToken = session.currentAccessToken()
                if (freshToken.isNullOrBlank()) {
                    session.clearSession()
                    _uiState.update { it.copy(role = UserRole.GUEST, account = null) }
                    return@launch
                }
                val result = repo.currentCloudUser(freshToken)
                val user = result.getOrElse {
                    // 网络失败 ≠ 令牌失效。**必须保留会话**：
                    // 到 Supabase 的连接间歇性被阻断是常态（实测过），
                    // 断网冷启动一次就踢下线比不同步伤人得多。
                    // 名字用上面本地缓存的那份，网络恢复后下次启动再校准。
                    return@launch
                }
                if (user == null) {
                    // 服务端明确 401：令牌真的失效了，才清会话
                    session.clearSession()
                    _uiState.update {
                        it.copy(role = UserRole.GUEST, account = null)
                    }
                    return@launch
                }
                // 账号（邮箱）从令牌里现取。界面显示时只取 @ 前的用户名
                _uiState.update { it.copy(account = user.email) }
            } else {
                verifyLegacyIdentity()
                return@launch
            }
        }
    }

    /** 旧后端模式的身份校验。逻辑与原来一致，只是从 restoreIdentity 里抽出来。 */
    private suspend fun verifyLegacyIdentity() {
        try {
            applyIdentity(repo.me())
        } catch (e: ApiException) {
            // 关键区分：**网络不可达不等于令牌失效**。
            // 只有服务端明确拒绝（401/403）才登出；断网时必须保留会话，
            // 否则"没网打开一次 App 就被登出"，这是最伤离线体验的一类 bug。
            if (isAuthRejection(e)) {
                session.clearSession()
                _uiState.update {
                    it.copy(role = UserRole.GUEST, account = null)
                }
            } else {
            }
        }
    }

    /**
     * 是否属于"服务端明确拒绝"。
     * 判据是**收到了 HTTP 响应**（httpStatus > 0）且状态码是 401/403；
     * 网络异常时 httpStatus 为 0，必须排除。
     */
    private fun isAuthRejection(e: ApiException): Boolean =
        e.httpStatus == 401 || e.httpStatus == 403

    private fun applyIdentity(me: MeResponse) {
        _uiState.update {
            it.copy(
                // 只要 /auth/me 拿得到，就是已登录
                role = UserRole.LOGGED_IN,
                account = me.username,
                authScreen = null,
            )
        }
        // 缓存 userState 供离线启动展示（**不是权限依据**，服务端每次实时派生）
        viewModelScope.launch { session.cacheUserState(me.userState) }
    }

    /**
     * Supabase 登录。
     *
     * 界面上的输入框仍叫「账号」，但 Supabase 只认邮箱。这里的约定：
     * 含 `@` 就按邮箱处理，否则补一个本地域名 —— 用户既可以填真实邮箱，
     * 也可以填一个用户名，不用为了同步去注册邮箱。
     */
    private suspend fun loginWithSupabase(username: String, password: String) {
        val email = username.toSupabaseEmail()
        val result = repo.supabase.signIn(email, password)
        val sessionData = result.getOrElse {
            _uiState.update { it.copy(toast = it.friendlyAuthMessage(result.exceptionOrNull())) }
            return
        }
        saveSupabaseSession(sessionData, username)
        pullAfterLogin()
    }

    private suspend fun loginWithLegacyBackend(username: String, password: String) {
        try {
            val deviceId = session.currentDeviceId()
            val resp = repo.login(username, password, deviceId)
            session.saveSession(
                accessToken = resp.tokens.accessToken,
                refreshToken = resp.tokens.refreshToken,
                userId = resp.userId,
                deviceId = resp.deviceId,
                nickname = username,
            )
            applyIdentity(repo.me())
        } catch (e: ApiException) {
            _uiState.update { it.copy(toast = friendly(e)) }
        }
    }

    /**
     * 保存 Supabase 会话并点亮登录态。
     *
     * [fallbackName] 只在令牌里没有 email 时兜底（正常不会发生）。
     * DataStore 的 nickname 槽位保留，但只存账号展示名（`@` 前的
     * 用户名）—— 界面显示一律走 [UiState.account]，不读这个槽。
     */
    private suspend fun saveSupabaseSession(
        auth: cn.campuslink.app.data.remote.AuthSession,
        fallbackName: String,
    ) {
        // 缓存登录标记。**这一行不能省**：restoreIdentity() 靠它点亮登录态，
        // 不写的话冷启动会把已登录用户显示成未登录，界面上又是登录/注册按钮。
        session.cacheUserState("LOGGED_IN")
        val email = auth.user?.email ?: fallbackName
        session.saveSession(
            accessToken = auth.accessToken,
            refreshToken = auth.refreshToken,
            userId = auth.user?.id.orEmpty(),
            deviceId = session.currentDeviceId() ?: "",
            nickname = accountDisplayName(email) ?: email,
        )
        _uiState.update {
            it.copy(
                role = UserRole.LOGGED_IN,
                account = email,
                authScreen = null,
            )
        }
    }

    /**
     * 登录成功后立刻拉一次云端课表。
     *
     * 这是「换新设备登录后课表消失」的修复点：只推不拉的话，
     * 新设备本地是空的，推完还是空的。
     */
    private suspend fun pullAfterLogin() {
        val token = session.currentAccessToken()
        val userId = session.currentUserId()
        if (token.isNullOrBlank() || userId.isNullOrBlank()) return
        val report = repo.pullAll(token, userId)
        if (report.authFailed) {
            forceLogout("账号已失效，请重新登录")
            return
        }
        applyRemoteSchedule(report.periodScheduleId)
        refreshAfterPull()
        if (report.error == null && report.pulled > 0) {
            _uiState.update {
                it.copy(toast = "已从云端恢复 ${report.pulled} 项")
            }
        }
    }

    /**
     * 服务端拒绝令牌时清掉本地登录态。
     *
     * 账号在别处被删除后，旧 access token 在有效期内仍然"能通过签名校验"，
     * 于是界面一直显示已登录、点同步还提示"已同步"（其实一条都没同步）。
     * 用户完全没有线索知道账号已经不存在了 —— 必须主动退回未登录状态。
     *
     * 本地课表**不清**：那是用户自己的数据，重新登录后还能继续用/再上传。
     */
    private suspend fun forceLogout(message: String) {
        session.clearSession()
        _uiState.update {
            it.copy(
                role = UserRole.GUEST,
                account = null,
                toast = message,
            )
        }
    }

    /**
     * 拉取落库后，把学期 / 作息表 / 课表**立即**同步到界面，并定位到当前周。
     *
     * 为什么不只靠 Room 的 Flow：
     * 1. 登录时 UI 还停在登录页，Flow 的 emit 到达时 NavGraph 可能还没切到
     *    课表页，切过去用的还是"本地默认学期（无开学日）"那份快照，
     *    结果停在"设置开学日"引导页（实测踩过）。
     * 2. 周次定位挂在 Flow 的回调里，会受 `weekTouchedByUser` 影响 ——
     *    用户之前翻过周次，登录后就永远不跳回本周。
     *    拉取是"拿到云端权威副本"的时刻，这时候**必须**按开学日重新定位。
     */
    private suspend fun refreshAfterPull() {
        val terms = repo.allTerms()
        val current = terms.firstOrNull { it.isCurrent } ?: terms.firstOrNull()
        val termId = current?.termId ?: _uiState.value.termId
        val schedule = repo.scheduleById(session.periodScheduleId.first())
            ?: _uiState.value.schedule

        _uiState.update {
            it.copy(
                terms = terms,
                termId = termId,
                schedule = schedule,
                dataVersion = it.dataVersion + 1,
            )
        }

        // 拉取后强制按开学日定位：不受"用户手动翻过周次"的影响
        val start = current?.let { TermCalendar.parseDate(it.startDate) }
        if (start != null && current != null) {
            weekTouchedByUser = false
            lastLocatedKey = "${current.termId}|${current.startDate}"
            autoLocateWeek(start)
        }
    }

    /**
     * 把云端记录的"选中的作息表"回填到本机。
     *
     * 只在本地确实有这张作息表时才回填 —— 自建作息表可能还没同步过来，
     * 那时 id 对不上，硬填会显示一个不存在的作息表。
     */
    private suspend fun applyRemoteSchedule(remoteId: String?) {
        if (remoteId.isNullOrBlank()) return
        if (remoteId == _uiState.value.schedule?.id) return
        // 自建作息在数据库里，内置作息（之江学院/通用…）不在。
        // 只查数据库会把"选了内置方案"的用户永远跳过 ——
        // 换设备后上课时间一直显示"需先设置上课时间"（实测踩过）。
        val exists = repo.findSchedule(remoteId) != null ||
            PeriodSchedules.byId(remoteId) != null
        if (!exists) return
        session.setPeriodScheduleId(remoteId)
    }

    // ------------------------------------------------------------------
    // 课程表（不依赖登录）
    // ------------------------------------------------------------------

    fun deleteCourse(entryId: String) {
        viewModelScope.launch {
            repo.deleteEntry(entryId)
            scheduleAutoSync()
        }
    }

    /**
     * 新增或编辑课程（同一个入口）。
     *
     * 编辑时**不动 entryId** —— 它是同步的身份标识，换掉等于
     * "删一条 + 加一条"，跨设备的编辑历史会断。
     */
    fun saveCourse(entry: LocalEntry) {
        viewModelScope.launch {
            val conflicts = repo.conflictsFor(entry)
            if (conflicts.isNotEmpty()) {
                // 先弹提示，用户确认后再落库 —— 但**不阻止保存**
                _uiState.update {
                    it.copy(pendingConflict = PendingConflict(entry, conflicts))
                }
                return@launch
            }
            persistCourse(entry)
        }
    }

    /** 用户看过冲突提示后选择"仍然保存" */
    fun saveCourseDespiteConflict() {
        val pending = _uiState.value.pendingConflict ?: return
        _uiState.update { it.copy(pendingConflict = null) }
        viewModelScope.launch { persistCourse(pending.entry) }
    }

    fun dismissConflict() = _uiState.update { it.copy(pendingConflict = null) }

    private suspend fun persistCourse(entry: LocalEntry) {
        repo.saveEntry(
            entry.copy(
                updatedAt = System.currentTimeMillis(),
                syncState = SyncState.PENDING_UPLOAD,
            ),
        )
        // 转化点：录入第 3 门课后才提示注册，且不阻断（docs/01 §4.1）
        if (_uiState.value.role == UserRole.GUEST &&
            repo.countInTerm(entry.termId) >= 3
        ) {
            _uiState.update {
                it.copy(toast = "注册后可同步到其他设备，换手机不丢课表")
            }
        }
        scheduleAutoSync()
    }

    // ==================================================================
    // 学期
    // ==================================================================

    fun switchTerm(termId: String) {
        viewModelScope.launch {
            // 切学期是一次"重新开始看"：把用户手动切周的痕迹清掉，
            // 让下面 observeTerms 的定位逻辑决定落在第几周。
            // 直接写 week = 1 会跟那个异步定位抢，谁后跑谁赢 ——
            // 表现就是"切了学期但没跳到本周"。
            weekTouchedByUser = false
            lastLocatedKey = null
            repo.setCurrentTerm(termId)
            session.setCurrentTerm(termId)
        }
    }

    /**
     * 新建学期。
     *
     * `startDate` 可空：不填也能用（课表照常按周次渲染），
     * 但填了才能自动定位当前周、并在今日视图里按日期应用调课。
     */
    fun createTerm(name: String, startDateIso: String?) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val year = Regex("[0-9]{4}").find(name)?.value?.toIntOrNull()
                ?: java.time.LocalDate.now().year
            val season = if (name.contains("春")) "S" else "F"
            val termId = "TRM-$year$season-${System.currentTimeMillis() % 100000}"
            repo.upsertTerm(
                LocalTerm(
                    termId = termId,
                    name = name.trim(),
                    startDate = startDateIso,
                    isCurrent = true,
                    sortKey = year * 10L + if (season == "F") 2 else 1,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            session.setCurrentTerm(termId)
            // 不写 week = 1：新建学期带开学日时应当直接落在本周。
            // 重置定位状态，让 observeTerms 的定位逻辑接管。
            weekTouchedByUser = false
            lastLocatedKey = null
            _uiState.update { it.copy(toast = "已创建学期「${name.trim()}」") }
        }
    }

    /** 修改学期（改名 / 设置开学日） */
    fun updateTerm(term: LocalTerm) {
        viewModelScope.launch {
            val prev = _uiState.value.terms.firstOrNull { it.termId == term.termId }
            if (prev?.startDate != term.startDate) {
                // 改开学日是用户明确表达"按这个日期对齐周次"的意图，
                // 必须强制重定位。
                //
                // 这条是实测踩出来的：用户发现不跳本周 → 于是自己一格格翻到本周
                // → 再去设开学日 → 但"手动翻过"的状态还在，定位被跳过，
                // 结果就是"设了开学日还是不跳"。
                weekTouchedByUser = false
                lastLocatedKey = null
            }
            repo.upsertTerm(term)
            // 开学日 / 当前学期改动要同步到别的设备，否则换机后周次对不上
            scheduleAutoSync()
        }
    }

    /**
     * 删除学期。**不删课程** —— 学期只是分组，课程是用户自己的数据。
     * 因此删除前界面必须说清"课程会保留"，否则用户不敢点。
     */
    fun deleteTerm(termId: String) {
        viewModelScope.launch {
            repo.deleteTerm(termId)
            _uiState.update { it.copy(toast = "已删除学期（课程仍保留）") }
        }
    }

    /** 用户手动切周（上/下一天按钮） */
    fun setWeek(week: Int) {
        weekTouchedByUser = true
        _uiState.update { it.copy(week = week.coerceIn(1, 30)) }
    }

    /**
     * 自动定位。用户本次会话手动切过周次就不再动他。
     *
     * 这条规则是为了避免"用户正在看第 5 周，后台一个数据刷新把他弹回本周"。
     */
    private fun autoLocateWeek(startDate: java.time.LocalDate) {
        if (weekTouchedByUser) return
        _uiState.update {
            it.copy(
                week = TermCalendar
                    .currentWeek(TermCalendar.firstMonday(startDate))
                    .coerceIn(1, 30),
            )
        }
    }

    /** 跳到当前周。没有开学日时不做任何事（界面上此时显示的是「设置开学日」）。 */
    fun goCurrentWeek() {
        val state = _uiState.value
        val start = TermCalendar.parseDate(
            state.terms.firstOrNull { it.termId == state.termId }?.startDate,
        ) ?: return
        // 用户主动要求回本周，等于撤销"我在手动翻"的状态
        weekTouchedByUser = false
        autoLocateWeek(start)
    }

    /**
     * 有课表但没有开学日时，提示一次去设置。
     *
     * **不自己猜一个开学日**：猜错会让"第 N 周"整体偏移，
     * 用户看到的课表内容就是错的 —— 那比停在第 1 周更糟，
     * 因为错误数据不会让人产生"我需要核对一下"的念头。
     */
    private fun maybePromptStartDate() {
        if (startDatePrompted) return
        val snapshot = _uiState.value
        // 两个都就绪才判断：terms 没加载完时 term 是 null，
        // 会被误判成"没有开学日"，于是明明设过也会弹引导。
        if (snapshot.entries.isEmpty()) return
        if (snapshot.terms.isEmpty()) return
        viewModelScope.launch {
            if (session.startDatePrompted()) {
                startDatePrompted = true
                return@launch
            }
            val state = _uiState.value
            if (state.entries.isEmpty() || state.terms.isEmpty()) return@launch
            val term = state.terms.firstOrNull { it.termId == state.termId }
            if (term?.startDate != null) return@launch
            startDatePrompted = true
            session.markStartDatePrompted()
            _uiState.update { it.copy(showStartDatePrompt = true) }
        }
    }

    fun dismissStartDatePrompt() =
        _uiState.update { it.copy(showStartDatePrompt = false) }

    /**
     * 选择作息时间表。
     *
     * 传 [PeriodSchedules.NONE_ID] 表示不显示时间。
     */
    fun setSchedule(id: String?) {
        viewModelScope.launch {
            val real = id?.takeIf { it != PeriodSchedules.NONE_ID }
            session.setPeriodScheduleId(real)
            val picked = _uiState.value.allSchedules.firstOrNull { it.id == real }
            _uiState.update {
                it.copy(
                    schedule = picked,
                    toast = if (real == null) "已隐藏上课时间" else "已切换到「${picked?.name}」",
                )
            }
            // 换作息要同步到云端：内置方案（之江学院/通用…）的 id 也要推，
            // 否则换设备登录时拿到的还是上一台选的作息 —— 上课时间对不上。
            scheduleAutoSync()
        }
    }

    /**
     * 新建或修改自建作息表。保存后**自动选中它** ——
     * 用户刚建完一份，下一步一定是想看课表上的效果。
     */
    fun saveSchedule(scheduleId: String?, name: String, periods: List<PeriodTime>) {
        if (name.isBlank() || periods.isEmpty()) return
        viewModelScope.launch {
            val id = repo.saveSchedule(scheduleId, name, periods)
            session.setPeriodScheduleId(id)
            _uiState.update {
                it.copy(toast = "已保存作息表「${name.trim()}」")
            }
            // 作息表也是要跨设备跟着走的：新建/编辑后自动推上去
            scheduleAutoSync()
        }
    }

    // ------------------------------------------------------------------
    // 上课提醒
    // ------------------------------------------------------------------

    /**
     * 重排上课提醒。
     *
     * 提醒是**派生数据**，任何源数据变了都要重来一遍。
     * 这里不做防抖：一次重排就是"取消几十个闹钟 + 注册几十个"，
     * 开销远小于"提醒响在错误的时间"的代价。
     */
    private fun refreshReminders() {
        viewModelScope.launch {
            runCatching { ReminderRefresh.refresh(app) }
        }
    }

    /**
     * 开关提醒。
     *
     * **必须重排**：只写存储不重排的话，用户打开开关后要等下次
     * 课表变化才会真正排上闹钟 —— 而"我明明开了提醒"和
     * "但它没响"之间隔了好几天，没人会把两件事联系起来。
     */
    fun setReminderEnabled(enabled: Boolean) {
        viewModelScope.launch {
            session.setReminderEnabled(enabled)
            refreshReminders()
        }
    }

    /** 改提前量同理：换了提前量，已排的闹钟时间就不对了，必须重排 */
    fun setMuteOnClass(enabled: Boolean) {
        viewModelScope.launch {
            session.setMuteOnClass(enabled)
            refreshReminders()
        }
    }

    /** 记下"已索要过"，之后不再弹 */
    fun markNotifyAsked() {
        viewModelScope.launch { session.markNotifyPermissionAsked() }
    }

    fun setReminderMinutes(minutes: Int) {
        viewModelScope.launch {
            session.setReminderMinutes(minutes)
            refreshReminders()
        }
    }

    // ------------------------------------------------------------------
    // 待办
    // ------------------------------------------------------------------

    fun openTodos() = _uiState.update { it.copy(todoScreenOpen = true) }

    fun closeTodos() = _uiState.update { it.copy(todoScreenOpen = false) }

    fun saveTodo(
        todoId: String?,
        title: String,
        detail: String?,
        dueDate: String?,
        dueTime: String?,
        priority: Int,
        courseName: String?,
        remindMinutes: Int?,
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            repo.saveTodo(
                todoId, title, detail, dueDate, dueTime, priority, courseName, remindMinutes,
            )
            // 保存完立刻重排提醒：新待办的截止时刻和提前量可能和原来完全不同，
            // 不重排的话这条待办要么不响、要么响在旧的时间上。
            rescheduleDeadlineReminders()
            scheduleAutoSync()
            _uiState.update { it.copy(toast = "已保存「${title.trim()}」") }
        }
    }

    fun deleteTodo(id: String) {
        viewModelScope.launch {
            repo.deleteTodo(id)
            // 删了就要把已经排好的那条提醒撤掉 ——
            // 否则用户会收到一条"你刚删掉的东西要截止了"的通知。
            rescheduleDeadlineReminders()
            scheduleAutoSync()
        }
    }

    fun toggleTodo(id: String, done: Boolean) {
        viewModelScope.launch {
            repo.setTodoDone(id, done)
            // 勾完完成就该撤掉这条提醒 —— 用户都做完了还收到截止提醒是骚扰
            rescheduleDeadlineReminders()
            scheduleAutoSync()
        }
    }

    /**
     * 重排待办/作业的截止提醒。
     *
     * 单独抽一个方法而不是直接调 [ReminderRefresh.refresh]：refresh 还会去
     * 起停前台服务，而这里只需要改一次性任务 —— 少做一件无关的事。
     */
    private suspend fun rescheduleDeadlineReminders() {
        runCatching { ReminderWorkers.rescheduleAll(app) }
    }

    fun deleteSchedule(id: String) {
        viewModelScope.launch {
            repo.deleteSchedule(id)
            scheduleAutoSync()
            // 删掉的正好是当前选中的 → 清空选择，避免课表还挂着一份不存在的时间表
            if (_uiState.value.schedule?.id == id) {
                session.setPeriodScheduleId(null)
            }
            _uiState.update { it.copy(toast = "已删除该作息表") }
        }
    }

    // ==================================================================
    // 调课 / 停课（单次课次覆盖）
    // ==================================================================

    fun saveOverride(override: LocalOverride) {
        viewModelScope.launch {
            // 冲突要先查：调到已经有课的节次（或两门课都被调到同一格）是常见情况，
            // 而新增/编辑课程那条路径早就会提示。这里同样**只提示、不阻断**。
            val conflicts = overrideConflicts(override)
            if (conflicts.isNotEmpty()) {
                _uiState.update {
                    it.copy(pendingOverrideConflict = PendingOverrideConflict(override, conflicts))
                }
                return@launch
            }
            persistOverride(override)
        }
    }

    /** 用户看过冲突提示后选择"仍然保存" */
    fun saveOverrideDespiteConflict() {
        val pending = _uiState.value.pendingOverrideConflict ?: return
        _uiState.update { it.copy(pendingOverrideConflict = null) }
        viewModelScope.launch { persistOverride(pending.override) }
    }

    fun dismissOverrideConflict() =
        _uiState.update { it.copy(pendingOverrideConflict = null) }

    private suspend fun persistOverride(override: LocalOverride) {
        repo.saveOverride(override)
        scheduleAutoSync()
        _uiState.update {
            it.copy(toast = if (override.cancelled) "已标记停课" else "已调整这一次课")
        }
    }

    /**
     * 调课落库前的冲突检查。
     *
     * 关键点：比对集必须是**应用 override 之后的有效课表**。
     * 那门课原始 `dayOfWeek` 和它实际被调到的星期已经不一致了，
     * 拿数据库里的原始条目去比，会把它自己过滤掉。
     *
     * 拿不到开学日就算不出具体日期，此时直接跳过（调课本身也需要开学日才有意义）。
     */
    private suspend fun overrideConflicts(override: LocalOverride): List<ConflictHit> {
        if (override.cancelled) return emptyList()
        val newDow = override.dayOfWeek ?: return emptyList()
        val newStart = override.periodStart ?: return emptyList()
        val newEnd = override.periodEnd ?: return emptyList()

        val state = _uiState.value
        val entry = state.entries.firstOrNull { it.entryId == override.entryId } ?: return emptyList()
        val firstMonday = TermCalendar.parseDate(
            state.terms.firstOrNull { it.termId == state.termId }?.startDate,
        ) ?: return emptyList()
        // 注意：这里要的是**调课后的目标日期**，不是 override.date。
        // override.date 记的是"被调整的那一次课次的原始日期"（比如周三），
        // 而冲突要在新课次所在的**那一天**里找（周一）。用错日期会取到周三的
        // 课表，于是周一那门课压根不在比对集里 —— 冲突永远报不出来。
        val originalDate = TermCalendar.parseDate(override.date) ?: return emptyList()
        val originalWeek = TermCalendar.weekOf(firstMonday, originalDate)
        if (originalWeek < 1) return emptyList()
        val targetDate = TermCalendar.dateOf(firstMonday, originalWeek, newDow)

        // 应用 override 后的当天有效课次；把这次还没落库的 override 也算进去，
        // 否则"两门课都被调到同一格"会漏判。
        val blocks = TimetableComposer.blocksForDate(
            entries = state.entries,
            overrides = state.overrides
                .filterNot { it.overrideId == override.overrideId } + override,
            date = targetDate,
            firstMonday = firstMonday,
        )

        val target = CourseSlot(
            termId = entry.termId,
            courseName = entry.courseName,
            dayOfWeek = newDow,
            periodStart = newStart,
            periodEnd = newEnd,
            weekPattern = entry.weekPattern,
            weekNumbers = entry.weekNumbers,
            classroomRaw = override.classroomRaw?.takeIf { it.isNotBlank() } ?: entry.classroomRaw,
            entryId = entry.entryId,
        )

        return CourseConflict.find(
            target,
            blocks.map { block ->
                CourseSlot(
                    termId = block.entry.termId,
                    courseName = block.entry.courseName,
                    dayOfWeek = block.dayOfWeek,
                    periodStart = block.periodStart,
                    periodEnd = block.periodEnd,
                    weekPattern = block.entry.weekPattern,
                    weekNumbers = block.entry.weekNumbers,
                    classroomRaw = block.classroomRaw,
                    entryId = block.entry.entryId,
                )
            },
        )
    }

    fun deleteOverride(overrideId: String) {
        viewModelScope.launch {
            repo.deleteOverride(overrideId)
            scheduleAutoSync()
            _uiState.update { it.copy(toast = "已撤销调整") }
        }
    }

    /** 当前学期的开学日（未设置则为 null，界面据此提示无法按日期定位） */
    fun termStartDate(): java.time.LocalDate? =
        _uiState.value.terms
            .firstOrNull { it.termId == _uiState.value.termId }
            ?.startDate
            ?.let { TermCalendar.parseDate(it) }

    private var autoSyncJob: Job? = null
    private var lastAutoSyncAt = 0L

    /**
     * 本地改动后自动**上传**（防抖 1.5 秒）。
     *
     * 注意只推不拉：拉取只在「首次登录」和「用户主动点同步」时发生。
     * 否则每次改一门课都要拉一次全量，又慢又费流量，用户感知是"有点频繁"。
     */
    private fun scheduleAutoSync(delayMs: Long = 1500L) {
        if (!repo.cloudConfigured) return
        if (_uiState.value.role == UserRole.GUEST) return
        autoSyncJob?.cancel()
        autoSyncJob = viewModelScope.launch {
            delay(delayMs)
            if (!ensureFreshSession()) return@launch
            lastAutoSyncAt = System.currentTimeMillis()
            uploadOnly()
        }
    }

    /**
     * App 回到前台时补一次**上传**（不拉取）。
     *
     * 60 秒内刚同步过就跳过。离线期间的改动在这里补传到云端。
     */
    fun onAppForeground() {
        // 提醒自愈必须放在**云同步的前面判断之外**：
        // 游客（没登录）也能用待办和提醒，如果把自愈挂在"云已配置 + 已登录"
        // 的判断后面，游客就永远拉不起提醒服务。
        //
        // 为什么需要自愈：厂商 ROM 会杀掉前台服务，被杀之后如果没有别的
        // 途径把它拉回来，提醒就彻底哑了（用户得重启手机才行）。
        // 回到前台是一个**免费且可靠**的重启时机。
        viewModelScope.launch {
            runCatching { ReminderRefresh.refresh(app) }
        }

        if (!repo.cloudConfigured) return
        if (_uiState.value.role == UserRole.GUEST) return
        if (System.currentTimeMillis() - lastAutoSyncAt < 60_000L) return
        viewModelScope.launch {
            if (!ensureFreshSession()) return@launch
            lastAutoSyncAt = System.currentTimeMillis()
            uploadOnly()
        }
    }

    /**
     * 只上传本地待同步数据，不从云端拉取。
     *
     * 拉取与上传分开是有意的：
     * - 拉取 = 拿云端的权威副本，只在首次登录和主动同步时做
     * - 上传 = 把本地改动推上去，可以随时做
     * 两者混在一起会导致"改一门课就拉一次全量"。
     */
    private suspend fun uploadOnly() {
        val token = session.currentAccessToken() ?: return
        val userId = session.currentUserId() ?: return
        val pushed = repo.pushAll(
            token,
            userId,
            accountDisplayName(_uiState.value.account),
            _uiState.value.schedule?.id,
        )
        if (pushed.failed > 0) {
            _uiState.update { it.copy(toast = "有 ${pushed.failed} 项上传失败，稍后自动重试") }
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            if (_uiState.value.role == UserRole.GUEST) {
                _uiState.update { it.copy(toast = "登录后才能同步") }
                return@launch
            }
            _uiState.update { it.copy(busy = true) }
            try {
                if (repo.cloudConfigured) {
                    // 同步前先确保令牌可用：access token 过期了就先换新的，
                    // 否则拉取会以 401 失败，用户看到的是"同步失败"而不是自动恢复
                    if (!ensureFreshSession()) {
                        _uiState.update { it.copy(toast = "登录已过期，请重新登录") }
                        return@launch
                    }
                    syncWithSupabase()
                } else {
                    syncWithLegacyBackend()
                }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * 云同步（Supabase）。
     *
     * **先拉后推**，顺序不能反：
     * 1. 拉：换新设备登录时，云端才是权威副本，先拉下来课表才出现
     * 2. 推：本地离线期间的改动补上去
     *
     * 如果先推后拉，本地新增的行会先上传，接着拉回来的又是同一批 ——
     * 虽然结果一样，但会多一轮无效写入，而且拉的时候本地状态已变，
     * 合并规则的分支判断更容易出错。
     */
    private suspend fun syncWithSupabase() {
        val token = session.currentAccessToken()
        val userId = session.currentUserId()
        if (token.isNullOrBlank() || userId.isNullOrBlank()) {
            _uiState.update { it.copy(toast = "登录状态已失效，请重新登录") }
            return
        }

        // **先拉后推**，顺序不能反：
        // 换新设备登录时云端才是权威副本，先拉课表才会出现；
        // 再把本地离线期间的改动补上去。反过来会多一轮无效写入，
        // 而且拉的时候本地状态已变，合并规则的判断更容易出错。
        val pulled = repo.pullAll(token, userId)
        if (pulled.authFailed) {
            forceLogout("账号已失效，请重新登录")
            return
        }
        if (pulled.error != null) {
            _uiState.update { it.copy(toast = "同步失败：${pulled.error}") }
            return
        }
        // 换设备后：云端记着"选了哪个作息表"，本地也有该作息表时就地回填。
        // **必须在推送之前** —— 否则本机还没选中时会用 null 把云端的值覆盖掉。
        applyRemoteSchedule(pulled.periodScheduleId)

        // 把"当前选中的作息表"一起推上去，换设备登录后课表才显示正确的时间
        val pushed = repo.pushAll(
            token,
            userId,
            accountDisplayName(_uiState.value.account),
            _uiState.value.schedule?.id,
        )

        // 主动同步同样是"拿到云端权威副本"：学期/作息表/周次都要立刻落到界面上
        refreshAfterPull()

        val total = pulled.pulled + pulled.deleted + pushed.pushed
        val msg = when {
            pushed.failed > 0 -> "有 ${pushed.failed} 项上传失败，稍后自动重试"
            total == 0 -> "已是最新"
            else -> buildString {
                append("已同步")
                if (pulled.pulled > 0) append(" · 拉取 ${pulled.pulled} 项")
                if (pulled.deleted > 0) append(" · 删除 ${pulled.deleted} 项")
                if (pushed.pushed > 0) append(" · 上传 ${pushed.pushed} 项")
            }
        }
        _uiState.update { it.copy(toast = msg) }
    }

    /** 旧后端（自建 NestJS）。没配 Supabase 时的回落路径。 */
    private suspend fun syncWithLegacyBackend() {
        val r = repo.pushPending()
        val msg = when {
            r.conflict > 0 -> "有 ${r.conflict} 条课程在其他设备被修改，请逐条确认"
            r.failed > 0 -> "有 ${r.failed} 条同步失败，稍后自动重试"
            else -> "已同步 ${r.synced} 条"
        }
        _uiState.update { it.copy(toast = msg) }
    }

    // ------------------------------------------------------------------
    // 在线 / 离线
    // ------------------------------------------------------------------

    /**
     * 切换本地（离线）模式。
     *
     * 这个开关必须**真的切断网络**，而不只是改一个 UI 标志位 ——
     * 之前它只更新了一个布尔值并顺手发了一次在线状态请求，
     * 于是"用户明明选了离线，App 还在偷偷联网"。
     *
     * 打开后所有请求在传输层短路，一个字节都不发出去。
     */
    fun setOfflineManual(offline: Boolean) {
        viewModelScope.launch {
            session.setOfflineManual(offline)
            repo.setLocalOnly(offline)
            if (offline) {
                _uiState.update {
                    it.copy(
                        offlineManual = true,
                        toast = "已切换到本地模式：不联网，课表照常可用",
                    )
                }
            } else {
                _uiState.update {
                    it.copy(offlineManual = false, toast = "已恢复联网")
                }
                // 恢复联网后再同步身份
                restoreIdentity()
            }
        }
    }

    fun consumeToast() = _uiState.update { it.copy(toast = null) }

    // ------------------------------------------------------------------
    // 课表导入（**纯本地**）
    // ------------------------------------------------------------------

    /**
     * 解析课表文件。
     *
     * 全部在本地完成，**不联网、不需要登录**。原因：
     *  - 课表本来就是本地优先的数据（entryId 由客户端生成，未登录时本地就是
     *    唯一数据源）；
     *  - 课表文件常含学号、姓名、院系，不上传就没有出域问题；
     *  - 冲突检查要跟**本地课表**比。
     */
    fun startImport(filename: String, bytes: ByteArray) {
        viewModelScope.launch {
            // 先取当前课表数，好在预览页告诉用户"替换会清掉几门"。
            //
            // 必须查库而不是读 `_uiState.value.entries`：App 刚启动就走导入时
            // 内存里的课表还没从 Room 加载完，那样 entriesInTerm 会算成 0，
            // 「替换当前课表」开关根本不出现 —— 而冲突检测也会跟着失效。
            val existingCount = repo.entriesForReminder().size
            _uiState.update {
                it.copy(
                    importState = ImportUiState(
                        stage = ImportStage.PARSING,
                        filename = filename,
                        entriesInTerm = existingCount,
                    ),
                )
            }
            try {
                // **解析必须在 IO 线程**。xlsx/pdf 解压 + 全表解析对 5MB 的课表
                // 要 1~3 秒，放主线程会让"正在解析…"的转圈动画整个冻住 ——
                // 用户看到的是一个卡死的 App，而不是"它正在忙"。
                //
                // 一次算完整条链路（读表 → 猜列 → 排计划），中间不再回主线程：
                // 期间用户改不了映射（预览页还没出来），没必要分段。
                val (sheet, mapping, plan, total) = withContext(Dispatchers.IO) {
                    val sheet = TimetableImport.read(filename, bytes)
                    val mapping = TimetableImport.suggestMapping(sheet.headers)
                    // 同一份 existing 复用：原来查了三次库，课表大时是三倍开销。
                    val existing = repo.entriesForReminder()
                    val plan = TimetableImport.plan(
                        sheet = sheet,
                        mapping = mapping,
                        existing = existing,
                        termId = _uiState.value.termId,
                    )
                    ImportParseResult(sheet, mapping, plan, existing.size)
                }
                _uiState.update {
                    it.copy(
                        importState = ImportUiState(
                            stage = ImportStage.PREVIEW,
                            filename = filename,
                            plan = plan,
                            mapping = mapping,
                            // 必须带上：这里新建了一个 ImportUiState，
                            // 漏掉这个字段的话预览页就不知道"当前有几门课"，
                            // 「替换当前课表」开关根本不会出现。
                            entriesInTerm = total,
                        ),
                    )
                }
            } catch (e: ImportException) {
                _uiState.update {
                    it.copy(
                        importState = ImportUiState(
                            stage = ImportStage.SELECT,
                            filename = filename,
                            error = e.message,
                        ),
                    )
                }
            }
        }
    }

    /** 一次解析的产物。用 data class 是为了能一次性从 IO 线程带回来 */
    private data class ImportParseResult(
        val sheet: RawSheet,
        val mapping: Map<ImportField, Int>,
        val plan: ImportPlan,
        val total: Int,
    )

    /** 用户改列映射 → 本地立刻重算（不需要往返服务端） */
    fun updateImportMapping(field: ImportField, columnIndex: Int?) {
        val cur = _uiState.value.importState ?: return
        val sheet = cur.plan?.sheet ?: return
        val next = cur.mapping.toMutableMap()
        if (columnIndex == null) next.remove(field) else next[field] = columnIndex

        val plan = TimetableImport.plan(
            sheet = sheet,
            mapping = next,
            existing = currentEntries(),
            termId = _uiState.value.termId,
        )
        _uiState.update { it.copy(importState = cur.copy(mapping = next, plan = plan)) }
    }

    fun setImportKeepDuplicates(keep: Boolean) {
        val cur = _uiState.value.importState ?: return
        _uiState.update { it.copy(importState = cur.copy(keepDuplicates = keep)) }
    }

    fun setConflictPolicy(policy: ConflictPolicy) {
        val cur = _uiState.value.importState ?: return
        _uiState.update { it.copy(importState = cur.copy(conflictPolicy = policy)) }
    }

    fun setReplaceExisting(replace: Boolean) {
        val cur = _uiState.value.importState ?: return
        _uiState.update { it.copy(importState = cur.copy(replaceExisting = replace)) }
    }

    /**
     * 写入本地课表。
     *
     * ERROR 行一律跳过（宁可少导，不写脏数据）；
     * 重复与冲突默认跳过，用户显式勾选后才保留。
     */
    fun commitImport() {
        val s = _uiState.value.importState ?: return
        val plan = s.plan ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(importState = s.copy(stage = ImportStage.COMMITTING)) }

            val source = if (plan.sheet.fileType == "XLSX") "IMPORT_EXCEL" else "IMPORT_CSV"
            val termId = _uiState.value.termId

            val decision = TimetableImport.decide(
                rows = plan.rows,
                keepDuplicates = s.keepDuplicates,
                replaceExisting = s.replaceExisting,
                policy = s.conflictPolicy,
            )

            // 替换模式：先清空，再导入。顺序很重要 ——
            // 先导入再清空会把刚导进来的也删掉。
            if (s.replaceExisting) {
                repo.clearTerm(termId)
            }

            // 冲突替换：先删旧课后插新课。删的是"被文件里某行撞上的旧条目"，
            // 不是整学期清空 —— 用户说"之前的导入错了"时，错的往往只是撞上的那几门。
            for (entryId in decision.deleteEntryIds) {
                repo.deleteEntry(entryId)
            }
            for (row in decision.rows) {
                repo.saveEntry(TimetableImport.toEntry(row, termId, source))
            }
            val imported = decision.rows.size

            _uiState.update {
                it.copy(
                    importState = s.copy(
                        stage = ImportStage.DONE,
                        result = ImportResult(
                            imported = imported,
                            skipped = decision.skippedErrors +
                                decision.skippedDuplicates +
                                decision.skippedConflicts,
                            duplicates = decision.skippedDuplicates,
                            conflicts = decision.skippedConflicts,
                            replaced = decision.deleteEntryIds.size,
                        ),
                    ),
                )
            }
            // 导入是批量插入，不走 saveCourse，所以要单独触发一次同步。
            // 否则用户导完 13 门课，云端还是空的，换设备看不到（实测踩过）。
            if (imported > 0) scheduleAutoSync()
        }
    }

    fun dismissImport() = _uiState.update { it.copy(importState = null) }

    /** 打开导入向导（还没选文件）。未登录与离线都可用。 */
    fun openImport() {
        _uiState.update { it.copy(importState = ImportUiState(stage = ImportStage.SELECT)) }
    }

    /** 重置到选文件步骤（失败后重试用） */
    fun resetImport() =
        _uiState.update { it.copy(importState = ImportUiState(stage = ImportStage.SELECT)) }

    /** 文件读取失败（本地侧问题：超大 / 无法读取） */
    fun reportImportFileError(filename: String) {
        _uiState.update {
            it.copy(
                importState = ImportUiState(
                    stage = ImportStage.SELECT,
                    filename = filename,
                    error = "无法读取该文件（可能超过 5MB 或格式不受支持），请换一个文件",
                ),
            )
        }
    }

    /** 当前学期的课表快照，供导入冲突检查 */
    private fun currentEntries(): List<LocalEntry> = _uiState.value.entries

    /** 服务端错误码 → 用户可理解的文案（docs/07 §7 对照表） */
    private fun friendly(e: ApiException): String = when (e.code) {
        "NET_UNREACHABLE" -> "网络不可用，课表仍可离线使用"
        "OFFLINE_MODE" -> "当前处于本地模式，未联网"
        "AUTH_INVALID_CREDENTIALS" -> "账号或密码不对"
        "AUTH_TOKEN_EXPIRED" -> "登录已过期，请重新登录"
        "RATE_LIMIT_EXCEEDED" -> "操作过于频繁，请稍后再试"
        "SYNC_VERSION_CONFLICT" -> "该课程在其他设备被改过，已标记待你确认"
        "SYNC_VERSION_CONFLICT" -> "该课程条目已在其他设备被修改"
        "AUTH_INVALID_CREDENTIALS" -> "用户名或密码错误"
        else -> e.message
    }

    // ==================================================================
    // 登录 / 注册
    // ==================================================================

    fun openAuth(mode: AuthScreenMode) = _uiState.update { it.copy(authScreen = mode) }
    fun switchAuthMode(mode: AuthScreenMode) = _uiState.update { it.copy(authScreen = mode) }
    fun closeAuth() = _uiState.update { it.copy(authScreen = null) }

    /**
     * 登录（AuthScreen 的实际入口）。
     *
     * 配了 SUPABASE_URL 走 Supabase，否则回落自建后端。
     */
    fun doLogin(username: String, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                if (repo.cloudConfigured) {
                    loginWithSupabase(username, password)
                } else {
                    loginWithLegacyBackend(username, password)
                }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    fun doRegister(username: String, password: String) {
        if (password.length < 8) {
            _uiState.update { it.copy(toast = "密码至少 8 位") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                if (repo.cloudConfigured) {
                    registerWithSupabase(username, password)
                } else {
                    registerWithLegacyBackend(username, password)
                }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * Supabase 注册。
     *
     * 注册成功后 Supabase 直接返回 token（除非项目开了邮箱确认），
     * 所以这里注册完即登录，不用让用户再填一次密码。
     */
    private suspend fun registerWithSupabase(
        username: String,
        password: String,
    ) {
        val email = username.toSupabaseEmail()
        val result = repo.supabase.signUp(email, password)
        val auth = result.getOrElse {
            _uiState.update { it.copy(toast = it.friendlyAuthMessage(result.exceptionOrNull())) }
            return
        }
        saveSupabaseSession(auth, username)
        _uiState.update { it.copy(toast = "注册成功，登录状态已保存") }
        // 注册后立刻拉一次：账号可能是"删了又重注册"的，云端还有课表和
        // 开学日；不拉的话新设备上是空课表，用户还得手动再设一遍开学日。
        pullAfterLogin()
    }

    private suspend fun registerWithLegacyBackend(
        username: String,
        password: String,
    ) {
        try {
            val resp = repo.register(username, password, username)
            session.saveSession(
                accessToken = resp.tokens.accessToken,
                refreshToken = resp.tokens.refreshToken,
                userId = resp.userId,
                deviceId = resp.deviceId,
                nickname = username,
            )
            applyIdentity(repo.me())
            _uiState.update { it.copy(toast = "注册成功，登录状态已保存") }
        } catch (e: ApiException) {
            _uiState.update { it.copy(toast = friendly(e)) }
        }
    }

    /**
     * 退出登录。
     *
     * **不清空本地课表** —— 课表是用户自己的数据，与账号解绑无关。
     * 只清令牌与账号态，避免"退出登录顺手删了人家录入的课"。
     */
    fun logout() {
        viewModelScope.launch {
            session.clearSession()
            _uiState.update {
                it.copy(
                    role = UserRole.GUEST,
                    account = null,
                    toast = "已退出登录，课表仍保留在本机",
                )
            }
        }
    }

    // ==================================================================
    // 课程编辑器（整屏路由）
    // ==================================================================

    fun openCourseEditor(entry: LocalEntry? = null) =
        _uiState.update { it.copy(courseEditor = CourseEditorRequest(entry)) }

    fun closeCourseEditor() = _uiState.update { it.copy(courseEditor = null) }

    /**
     * 把界面上的「账号」映射成 Supabase 认的邮箱。
     *
     * 域名不能用 `.local` —— Supabase 的邮箱校验会直接拒绝
     * （`email_address_invalid`，`.local`/`.test` 是保留域名）。
     * 实测 `users.campuslink.app` 这种正常格式的后缀可以通过。
     */
    private fun String.toSupabaseEmail(): String =
        if (contains('@')) trim() else "${trim()}@users.campuslink.app"

    /**
     * 本地判断 access token 是否快过期（默认提前 10 分钟）。
     *
     * 只解 JWT 的 payload 看 exp，不验签 —— 客户端不需要验签
     * （服务端才验），这里只用来决定"要不要先续个期"。
     */
    private fun jwtExpiringSoon(token: String, skewSeconds: Long = 600): Boolean {
        val payload = token.split('.').getOrNull(1) ?: return false
        return runCatching {
            val json = String(
                android.util.Base64.decode(
                    payload,
                    android.util.Base64.URL_SAFE or
                        android.util.Base64.NO_WRAP or
                        android.util.Base64.NO_PADDING,
                ),
            )
            val exp = org.json.JSONObject(json).optLong("exp", 0L)
            exp == 0L || exp * 1000 - System.currentTimeMillis() < skewSeconds * 1000
        }.getOrDefault(false)
    }

    /**
     * 确保 access token 可用，快过期就先换新的。
     *
     * **这是补上的一个真 bug**：App 之前从不调用 refresh，access token
     * 一小时过期后，冷启动校验令牌拿到 401，用户就被静默登出了。
     * 现在在冷启动与同步前先续期，续期失败才按未登录处理。
     *
     * @return true = 令牌可用；false = 续期也失败，需要重新登录
     */
    private suspend fun ensureFreshSession(): Boolean {
        val access = session.currentAccessToken() ?: return false
        if (!jwtExpiringSoon(access)) return true

        val refresh = session.currentRefreshToken() ?: return false
        val result = repo.supabase.refresh(refresh)
        val fresh = result.getOrNull() ?: run {
            Log.w("AppViewModel", "refresh token 续期失败：${result.exceptionOrNull()?.message}")
            return false
        }
        saveSupabaseSession(fresh, fallbackName = accountDisplayName(_uiState.value.account) ?: "")
        return true
    }
    /** 把 Supabase 的英文错误翻成用户能看懂的话 */
    private fun UiState.friendlyAuthMessage(e: Throwable?): String {
        val raw = e?.message.orEmpty()
        return when {
            raw.contains("Invalid login credentials", true) -> "账号或密码不对"
            raw.contains("already registered", true) -> "这个账号已注册，直接登录就行"
            raw.contains("Email not confirmed", true) ->
                "邮箱还没验证。测试期可在 Supabase 控制台关掉 Confirm email"
            raw.contains("Password should be", true) -> "密码太短，至少 6 位"
            raw.isBlank() -> "登录失败，请检查网络"
            else -> raw
        }
    }

    companion object {
        fun factory(app: CampusLinkApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AppViewModel(
                        app.repository,
                        app.sessionStore,
                        app,
                    ) as T
            }
    }
}
