package cn.campuslink.app.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.quiz.JudgeResult
import cn.campuslink.app.data.quiz.ChaoxingBankMapper
import cn.campuslink.app.data.quiz.PublicBankInfo
import cn.campuslink.app.data.quiz.QuizCodec
import cn.campuslink.app.data.quiz.QuizPracticeSnapshot
import cn.campuslink.app.data.quiz.QuizImport
import cn.campuslink.app.data.quiz.QuizImportException
import cn.campuslink.app.data.quiz.QuizJudge
import cn.campuslink.app.data.quiz.QuizQuestionDraft
import cn.campuslink.app.data.quiz.QuizQuestionModel
import cn.campuslink.app.data.quiz.QuizRepository
import cn.campuslink.app.data.quiz.toModel
import cn.campuslink.app.data.remote.friendlyNetworkMessage
import cn.campuslink.app.data.local.QuizAnswer
import cn.campuslink.app.data.local.QuizBank
import cn.campuslink.app.data.local.QuizImportBatch
import cn.campuslink.app.data.local.QuizQuestion
import cn.campuslink.app.data.local.QuizSession
import cn.campuslink.app.data.local.QuizShare
import cn.campuslink.app.data.local.QuizWrongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** 一次练习的界面状态 */
data class PracticeUiState(
    val sessionId: String = "",
    val bankId: String = "",
    val bankName: String = "",
    val mode: String = QuizSession.MODE_SEQUENTIAL,
    val questions: List<QuizQuestionModel> = emptyList(),
    val index: Int = 0,
    val selected: Set<String> = emptySet(),
    /** 填空题/简答题的文本作答（填空多空用 || 分隔，简答为整段文本） */
    val textAnswer: String = "",
    val judged: JudgeResult? = null,
    val selfRating: String? = null,
    /** 当前题已跳过：不参与自评，也不能重复提交 */
    val skipped: Boolean = false,
    /** 正在提交判题（防止连点重复写入） */
    val submitting: Boolean = false,
    val finished: Boolean = false,
    val askedAt: Long = System.currentTimeMillis(),
    /** 本次练习答对题数 */
    val resultCount: Int = 0,
    /** 本次练习已作答题数（不含跳过） */
    val answeredCount: Int = 0,
) {
    val current: QuizQuestionModel? get() = questions.getOrNull(index)
    val progressText: String get() = if (questions.isEmpty()) "0/0" else "${index + 1}/${questions.size}"
}

data class PublicBankPreview(
    val bankId: String = "",
    val name: String = "",
    val description: String? = null,
    val questions: List<QuizQuestionModel> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val alreadyImported: Boolean = false,
)

data class ChaoxingGenerateUiState(
    val running: Boolean = false,
    val stage: cn.campuslink.app.data.quiz.GenerateStage = cn.campuslink.app.data.quiz.GenerateStage.FETCH,
    val message: String = "",
    val current: Int = 0,
    val total: Int = 0,
    val taskIndex: Int = 1,
    val taskTotal: Int = 1,
    /** 当前正在处理的作业/考试标题 */
    val taskTitle: String = "",
    /** 批次里已完成的结果 */
    val results: List<cn.campuslink.app.data.quiz.GenerateResult> = emptyList(),
    val errors: List<String> = emptyList(),
    val finished: Boolean = false,
    /** 生成结束后的提示（含登录过期） */
    val needLogin: Boolean = false,
) {
    val fraction: Float
        get() = if (total <= 0) 0f else (current.toFloat() / total).coerceIn(0f, 1f)
    val overallFraction: Float
        get() {
            val tt = taskTotal.coerceAtLeast(1)
            val perTask = if (total > 0) fraction else if (finished) 1f else 0f
            val base = (taskIndex - 1).coerceIn(0, tt)
            return ((base + perTask) / tt).coerceIn(0f, 1f)
        }
}

data class QuizUiState(
    val owner: String = QuizBank.LOCAL_OWNER,
    val loggedIn: Boolean = false,
    val banks: List<QuizBank> = emptyList(),
    /** 云端公共题库目录（搜索结果） */
    val publicBanks: List<PublicBankInfo> = emptyList(),
    val publicQuery: String = "",
    val publicLoading: Boolean = false,
    val publicError: String? = null,
    /** 公共题库预览弹窗 */
    val publicPreview: PublicBankPreview? = null,
    /** 正在导入的公共题库 id（防止重复点击） */
    val importingPublicId: String? = null,
    /** 每题库的题数 */
    val questionCounts: Map<String, Int> = emptyMap(),
    val wrongItems: List<QuizWrongItem> = emptyList(),
    val wrongQuestionMap: Map<String, QuizQuestionModel> = emptyMap(),
    val todayAnswered: Int = 0,
    val todayCorrect: Int = 0,
    val recentSessions: List<QuizSession> = emptyList(),
    val practice: PracticeUiState? = null,
    /** 是否存在可恢复的中断练习 */
    val resumablePractice: Boolean = false,
    /** 每个题库的续刷进度标签：bankId -> 例如 12/114 */
    val practiceProgress: Map<String, String> = emptyMap(),
    /** 学习模式筛选条件 */
    val studyBankId: String = "",
    val studyQuery: String = "",
    val studyTypeFilter: String = "",
    val studyQuestions: List<QuizQuestionModel> = emptyList(),
    /** 导入流程 */
    val importStage: QuizImportStage = QuizImportStage.IDLE,
    val importFileName: String = "",
    val importFileType: String = "",
    val importResult: QuizImport.ParseResult? = null,
    val importTargetBankId: String? = null,
    val importError: String? = null,
    val importSummary: QuizRepository.ImportCommitSummary? = null,
    /** 分享流程 */
    val shareCode: String = "",
    val exportShare: QuizShare? = null,
    val shareError: String? = null,
    val shareSuccess: String? = null,
    val toast: String? = null,
    val busy: Boolean = false,
    /** 学习通作业/考试自动生成题库：选择项与进度 */
    val generateCandidates: List<cn.campuslink.app.data.local.ChaoxingTask> = emptyList(),
    val generateSelected: Set<String> = emptySet(),
    /** 生成页当前课程筛选（"" = 全部课程） */
    val generateCourseFilter: String = "",
    /** 学习通课程黑名单：courseId -> 黑名单条目（生成/同步时跳过） */
    val blacklistByCourse: Map<String, List<cn.campuslink.app.data.local.ChaoxingTaskBlacklist>> = emptyMap(),
    val generate: ChaoxingGenerateUiState = ChaoxingGenerateUiState(),
    /** 课程绑定候选（课表课程 + 学习通课程） */
    val courseOptions: List<String> = emptyList(),
)

enum class QuizImportStage { IDLE, PREVIEW, DONE }

/**
 * 刷题模块状态容器。
 *
 * 与 AppViewModel 平级：刷题是独立域（题库/刷题/错题/分享），
 * 只读取账号与 Supabase 会话，不反向依赖主课表。
 */
class QuizViewModel(private val app: CampusLinkApp) : ViewModel() {

    private val repo = app.quizRepository
    private val session = app.sessionStore
    private val generator = cn.campuslink.app.data.quiz.ChaoxingBankGenerator(
        db = app.database,
        repo = repo,
        client = cn.campuslink.app.data.chaoxing.ChaoxingClient(cookie = { session.chaoxingCookie() }),
    )
    private var generateJob: kotlinx.coroutines.Job? = null

    /** 生成期间暂存进度，节流写入 StateFlow（大批量配图下载时避免每张图都重组界面） */
    @Volatile private var pendingProgress: cn.campuslink.app.data.quiz.GenerateProgress? = null
    private var progressFlushJob: kotlinx.coroutines.Job? = null

    private fun publishProgress(p: cn.campuslink.app.data.quiz.GenerateProgress, task: cn.campuslink.app.data.local.ChaoxingTask) {
        pendingProgress = p
        if (progressFlushJob?.isActive == true) return
        progressFlushJob = viewModelScope.launch {
            while (true) {
                val latest = pendingProgress ?: break
                pendingProgress = null
                _state.update { s ->
                    s.copy(
                        generate = s.generate.copy(
                            stage = latest.stage,
                            message = latest.message,
                            current = latest.current,
                            total = latest.total,
                            taskIndex = latest.taskIndex,
                            taskTotal = latest.taskTotal,
                            taskTitle = task.title,
                        ),
                    )
                }
                kotlinx.coroutines.delay(80)
                if (pendingProgress == null) break
            }
        }
    }

    /** 结束进度节流：清掉未发出的进度，避免覆盖最终状态文案 */
    private fun stopProgressFlush() {
        pendingProgress = null
        progressFlushJob?.cancel()
        progressFlushJob = null
    }

    private val _state = MutableStateFlow(QuizUiState())
    val state: StateFlow<QuizUiState> = _state.asStateFlow()

    init {
        observeOwner()
        observeCourseOptions()
        viewModelScope.launch {
            migrateLegacyPractice()
            _state.update { it.copy(resumablePractice = session.quizPracticeMap().isNotEmpty()) }
            refreshPracticeProgress()
        }
    }

    /** 课程绑定候选：当前学期课表课程 + 学习通课程，去重排序 */
    private fun observeCourseOptions() {
        viewModelScope.launch {
            runCatching {
                val termId = app.database.termDao().current()?.termId
                val timetable = if (termId != null) {
                    app.database.timetableDao().byTerm(termId).map { it.courseName }
                } else {
                    app.database.termDao().all().flatMap { term ->
                        app.database.timetableDao().byTerm(term.termId).map { it.courseName }
                    }
                }
                val chaoxing = app.database.chaoxingDao().courses().map { it.title }
                (timetable + chaoxing)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .sorted()
            }.onSuccess { list ->
                _state.update { it.copy(courseOptions = list) }
            }
        }
    }

    /** 旧版只有一条全局快照；升级后并入按题库索引的快照，避免「开始刷题」读不到旧进度 */
    private suspend fun migrateLegacyPractice() {
        val raw = session.quizPractice() ?: return
        val snap = runCatching { QuizCodec.json.decodeFromString<QuizPracticeSnapshot>(raw) }.getOrNull()
        if (snap == null || snap.questionIds.isEmpty()) {
            session.clearQuizPracticeLegacy()
            return
        }
        val mode = snap.mode.ifBlank { QuizSession.MODE_SEQUENTIAL }
        if (session.quizPracticeFor(snap.owner, snap.bankId, mode) == null) {
            session.saveQuizPracticeFor(snap.owner, snap.bankId, mode, raw)
        }
        session.clearQuizPracticeLegacy()
    }

    // ------------------------------------------------------------------
    // 云端公共题库
    // ------------------------------------------------------------------

    private var publicSearchJob: kotlinx.coroutines.Job? = null

    /** 加载公共题库目录（可带搜索词）；搜索期间保留旧列表，避免每敲一个字就整屏闪烁 */
    fun loadPublicBanks(query: String = _state.value.publicQuery) {
        _state.update { it.copy(publicQuery = query, publicLoading = true, publicError = null) }
        publicSearchJob?.cancel()
        publicSearchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(250)
            val token = session.currentAccessToken()
            val result = repo.fetchPublicCatalog(query, token)
            result.onSuccess { list ->
                _state.update { it.copy(publicBanks = list, publicLoading = false, publicError = null) }
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        publicLoading = false,
                        publicError = friendlyNetworkMessage(e) ?: e.message ?: "加载公共题库失败",
                    )
                }
            }
        }
    }

    fun setPublicQuery(query: String) {
        _state.update { it.copy(publicQuery = query) }
        loadPublicBanks(query)
    }

    /** 已加入我的题库的公共题库 id 集合（用于列表显示「已加入」） */
    fun importedPublicBankIds(): Set<String> {
        val prefix = "PUBLIC:"
        return _state.value.banks.mapNotNull { b ->
            b.sourceShareId?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
        }.toSet()
    }

    /** 打开公共题库预览：拉取题目详情（不写入本地），便于导入前查看内容 */
    fun previewPublicBank(bankId: String) {
        val bank = _state.value.publicBanks.firstOrNull { it.bankId == bankId }
        val already = importedPublicBankIds().contains(bankId)
        _state.update {
            it.copy(
                publicPreview = PublicBankPreview(
                    bankId = bankId,
                    name = bank?.name.orEmpty(),
                    description = bank?.description,
                    loading = true,
                    alreadyImported = already,
                ),
            )
        }
        viewModelScope.launch {
            val token = session.currentAccessToken()
            repo.fetchPublicBankDetail(bankId, token)
                .onSuccess { (rb, rqs) ->
                    val models = rqs.map { rq ->
                        QuizQuestionModel(
                            questionId = rq.questionId,
                            bankId = rq.bankId,
                            type = rq.type,
                            stem = rq.stem,
                            options = QuizCodec.decodeOptions(rq.optionsJson),
                            answers = QuizCodec.decodeStrings(rq.answerJson),
                            analysis = rq.analysis,
                            tags = QuizCodec.decodeStrings(rq.tagsJson),
                            images = QuizCodec.decodeImages(rq.imagesJson),
                            answerImages = QuizCodec.decodeImages(rq.answerImagesJson),
                            difficulty = rq.difficulty,
                            source = rq.source,
                            sourceHash = rq.sourceHash,
                        )
                    }
                    _state.update { st ->
                        st.copy(
                            publicPreview = st.publicPreview?.copy(
                                name = rb.name,
                                description = rb.description,
                                questions = models,
                                loading = false,
                                error = null,
                            ),
                        )
                    }
                }
                .onFailure { e ->
                    _state.update { st ->
                        st.copy(
                            publicPreview = st.publicPreview?.copy(
                                loading = false,
                                error = friendlyNetworkMessage(e) ?: e.message ?: "加载题库内容失败",
                            ),
                        )
                    }
                }
        }
    }

    fun dismissPublicPreview() = _state.update { it.copy(publicPreview = null) }

    /**
     * 把云端公共题库加入「我的题库」。
     * 若已打开预览且题目已加载，直接复用预览数据，避免再次网络请求造成卡顿。
     */
    fun importPublicBank(bankId: String, onDone: (String?) -> Unit = {}) {
        if (_state.value.importingPublicId != null) return
        // 本地已有该来源题库（按 sourceShareId 判断）：不重复导入
        val existingLocal = _state.value.banks.firstOrNull {
            it.sourceShareId == repo.publicSourceId(bankId)
        }
        if (existingLocal != null) {
            toast("该题库已在你的题库中")
            _state.update { it.copy(publicPreview = null) }
            onDone(existingLocal.bankId)
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, importingPublicId = bankId) }
            val token = session.currentAccessToken()
            val owner = _state.value.owner
            val preview = _state.value.publicPreview?.takeIf { it.bankId == bankId && it.questions.isNotEmpty() }
            try {
                // 若预览已加载，直接用预览数据（转回远程模型）避免重复网络请求导致卡顿
                val preloaded = preview?.let { pv ->
                    val bank = cn.campuslink.app.data.remote.RemoteQuizBank(
                        userId = owner,
                        bankId = pv.bankId,
                        name = pv.name,
                        description = pv.description,
                        visibility = QuizBank.PUBLIC,
                    )
                    val qs = pv.questions.map { q ->
                        cn.campuslink.app.data.remote.RemoteQuizQuestion(
                            userId = owner,
                            questionId = q.questionId,
                            bankId = q.bankId,
                            type = q.type,
                            stem = q.stem,
                            optionsJson = if (q.options.isEmpty()) null else QuizCodec.encodeOptions(q.options),
                            answerJson = QuizCodec.encodeStrings(q.answers),
                            analysis = q.analysis,
                            tagsJson = if (q.tags.isEmpty()) null else QuizCodec.encodeStrings(q.tags),
                            imagesJson = QuizCodec.encodeImages(q.images),
                            answerImagesJson = QuizCodec.encodeImages(q.answerImages),
                            difficulty = q.difficulty,
                            source = q.source,
                            sourceHash = q.sourceHash,
                        )
                    }
                    bank to qs
                }
                repo.importPublicBank(owner, bankId, token, preloaded)
                    .onSuccess { (newBankId, summary) ->
                        _state.update {
                            it.copy(
                                busy = false,
                                importingPublicId = null,
                                publicPreview = null,
                                toast = if (summary.alreadyExists) "该题库已在你的题库中" else "已加入我的题库（${summary.inserted} 题）",
                            )
                        }
                        refreshCounts(owner)
                        scheduleAutoSync()
                        onDone(newBankId)
                    }
                    .onFailure { e ->
                        _state.update {
                            it.copy(
                                busy = false,
                                importingPublicId = null,
                                toast = friendlyNetworkMessage(e) ?: e.message ?: "导入失败",
                            )
                        }
                        onDone(null)
                    }
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, importingPublicId = null, toast = e.message ?: "导入失败") }
                onDone(null)
            }
        }
    }

    /** 把自己的题库发布到公共题库（设为 PUBLIC + 上传 + 更新云端目录） */
    fun publishBank(bankId: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val token = session.currentAccessToken()
            if (token == null) {
                _state.update { it.copy(busy = false, toast = "登录后才能发布到公共题库") }
                return@launch
            }
            try {
                repo.publishBankToPublic(_state.value.owner, bankId, token)
                    .onSuccess {
                        _state.update { it.copy(busy = false, toast = "已发布到公共题库") }
                        loadPublicBanks()
                    }
                    .onFailure { e ->
                        _state.update {
                            it.copy(busy = false, toast = friendlyNetworkMessage(e) ?: e.message ?: "发布失败")
                        }
                    }
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, toast = e.message ?: "发布失败") }
            }
        }
    }

    /** 从公共题库下架（撤销分享） */
    fun unpublishBank(bankId: String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val token = session.currentAccessToken()
            if (token == null) {
                _state.update { it.copy(busy = false, toast = "登录后才能操作") }
                return@launch
            }
            try {
                repo.unpublishBank(_state.value.owner, bankId, token)
                    .onSuccess {
                        _state.update { it.copy(busy = false, toast = "已从公共题库下架") }
                        loadPublicBanks()
                    }
                    .onFailure { e ->
                        _state.update {
                            it.copy(busy = false, toast = friendlyNetworkMessage(e) ?: e.message ?: "下架失败")
                        }
                    }
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, toast = e.message ?: "下架失败") }
            }
        }
    }

    private fun observeOwner() {
        viewModelScope.launch {
            session.quizOwnerFlow.collectLatest { owner ->
                val loggedIn = owner != QuizBank.LOCAL_OWNER
                _state.update { it.copy(owner = owner, loggedIn = loggedIn) }
                observeData(owner)
                refreshStats(owner)
            }
        }
    }

    private var observeJob: kotlinx.coroutines.Job? = null

    private fun observeData(owner: String) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            launch {
                repo.observeBanks(owner).collectLatest { banks ->
                    _state.update { it.copy(banks = banks) }
                    refreshCounts(owner)
                }
            }
            // 题目表变化时重算题数（云端拉取/导入后，题库 Flow 可能先于题目落库触发）
            launch {
                app.database.quizQuestionDao().observeAllCounts().collectLatest {
                    refreshCounts(owner)
                }
            }
            launch {
                repo.observeWrongItems(owner).collectLatest { list ->
                    _state.update { it.copy(wrongItems = list) }
                    val map = mutableMapOf<String, QuizQuestionModel>()
                    list.forEach { w ->
                        repo.question(w.questionId)?.let { map[w.questionId] = it.toModel() }
                    }
                    _state.update { it.copy(wrongQuestionMap = map) }
                }
            }
            launch {
                repo.observeSessions(owner).collectLatest { list ->
                    _state.update { it.copy(recentSessions = list) }
                }
            }
            // 学习通课程黑名单：任何页面加入/移除后，生成页与题库详情实时刷新
            launch {
                app.database.chaoxingTaskBlacklistDao().observeByOwner(owner).collectLatest { list ->
                    _state.update { it.copy(blacklistByCourse = list.groupBy { b -> b.courseId }) }
                }
            }
        }
    }

    private fun refreshStats(owner: String) {
        viewModelScope.launch {
            val (total, correct) = repo.todayStats(owner)
            _state.update { it.copy(todayAnswered = total, todayCorrect = correct) }
        }
    }

    /** 统计各题库题数 */
    private fun refreshCounts(owner: String) {
        viewModelScope.launch {
            val s = _state.value
            val counts = mutableMapOf<String, Int>()
            s.banks.forEach { b ->
                counts[b.bankId] = app.database.quizQuestionDao().countByBank(b.bankId, owner)
            }
            _state.update { it.copy(questionCounts = counts) }
        }
    }

    fun consumeToast() = _state.update { it.copy(toast = null) }

    private fun toast(msg: String) = _state.update { it.copy(toast = msg) }

    // ------------------------------------------------------------------
    // 题库
    // ------------------------------------------------------------------

    fun createBank(name: String, description: String? = null, boundCourseName: String? = null) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            toast("请输入题库名称")
            return
        }
        viewModelScope.launch {
            repo.createBank(_state.value.owner, trimmed, description, boundCourseName)
            toast("已创建题库「$trimmed」")
            scheduleAutoSync()
        }
    }

    fun renameBank(bank: QuizBank, name: String, description: String?, boundCourseName: String? = bank.boundCourseName) {
        if (name.isBlank()) return
        viewModelScope.launch {
            repo.updateBank(
                bank.copy(
                    name = name.trim(),
                    description = description?.trim()?.takeIf { it.isNotEmpty() },
                    boundCourseName = boundCourseName?.trim()?.takeIf { it.isNotEmpty() },
                ),
            )
            toast("已保存")
            scheduleAutoSync()
        }
    }

    /** 单独修改题库绑定的课程（题库卡片上的「绑定课程」） */
    fun bindBankCourse(bank: QuizBank, courseName: String?) {
        viewModelScope.launch {
            repo.bindBankCourse(bank, courseName)
            toast(if (courseName.isNullOrBlank()) "已取消课程绑定" else "已绑定课程「$courseName」")
            scheduleAutoSync()
        }
    }

    // ------------------------------------------------------------------
    // 学习通作业/考试 → 自动生成题库（本地进行，不依赖云端）
    // ------------------------------------------------------------------

    /** 打开生成页：从本机已缓存的学习通作业/考试里取候选列表（黑名单任务不进候选，也不默认选中） */
    fun openChaoxingGenerate(resetSelection: Boolean = true) {
        viewModelScope.launch {
            val owner = _state.value.owner
            val tasks = withContext(Dispatchers.IO) { app.database.chaoxingDao().all() }
            val blacklisted = runCatching { generator.blacklistedTaskKeysFor(owner) }.getOrDefault(emptySet())
            // 有详情链接的排前面；同课程内按截止时间/标题排序
            val sorted = tasks.filter { !it.detailUrl.isNullOrBlank() }
                .sortedWith(compareBy({ it.courseName }, { it.pending == false }, { it.deadline ?: "9999" }, { it.title }))
            // 黑名单任务：不显示在可生成候选里，避免误选
            val eligible = sorted.filter { ChaoxingBankMapper.bankSourceKey(it) !in blacklisted }
            // 默认全选：有详情链接的任务
            // 正在生成/同步更新时只刷新候选列表，不能把进度或刚刚完成的同步结果清掉；
            // 「从刷题首页进入」的清理由 resetGenerateState() 在跳转前完成，
            // 「从待办直达」与「同步更新」会在开始前自行重置生成状态。
            _state.update { st ->
                if (st.generate.running || generateJob?.isActive == true || !resetSelection) {
                    val validIds = eligible.map { t -> t.taskId }.toSet()
                    st.copy(
                        generateCandidates = eligible,
                        generateSelected = st.generateSelected.intersect(validIds),
                    )
                } else {
                    st.copy(
                        generateCandidates = eligible,
                        generateSelected = eligible.map { t -> t.taskId }.toSet(),
                        generateCourseFilter = "",
                    )
                }
            }
        }
    }

    /** 某门课的课程黑名单条目（实时） */
    fun blacklistOfCourse(courseId: String): List<cn.campuslink.app.data.local.ChaoxingTaskBlacklist> =
        _state.value.blacklistByCourse[courseId].orEmpty()

    /** 黑名单管理弹层用：从数据库重载候选（含最新黑名单状态），不重置已勾选项 */
    fun ensureGenerateCandidates() {
        openChaoxingGenerate(resetSelection = false)
    }

    /** 把作业/考试加入课程黑名单（之后生成与同步更新都不会再加入题库） */
    fun addTaskToBlacklist(task: cn.campuslink.app.data.local.ChaoxingTask) {
        val owner = _state.value.owner
        viewModelScope.launch {
            generator.addToBlacklist(owner, task)
            // 候选列表与已选中集合同步剔除
            _state.update { st ->
                st.copy(
                    generateCandidates = st.generateCandidates.filter { it.taskId != task.taskId },
                    generateSelected = st.generateSelected - task.taskId,
                )
            }
            toast("已将「${task.title}」加入黑名单，生成和同步时不再加入")
        }
    }

    /** 从课程黑名单移除（之后可重新生成/同步到题库） */
    fun removeTaskFromBlacklist(taskKey: String, title: String = "") {
        val owner = _state.value.owner
        viewModelScope.launch {
            generator.removeFromBlacklist(owner, taskKey)
            toast(if (title.isBlank()) "已移出黑名单" else "已将「$title」移出黑名单")
            openChaoxingGenerate(resetSelection = false)
        }
    }

    /** 清空某门课的黑名单 */
    fun clearCourseBlacklist(courseId: String, courseName: String = "") {
        val owner = _state.value.owner
        viewModelScope.launch {
            generator.clearBlacklist(owner, courseId)
            toast(if (courseName.isBlank()) "已清空该课程黑名单" else "已清空「$courseName」的黑名单")
            openChaoxingGenerate(resetSelection = false)
        }
    }

    /** 生成页按课程筛选：只显示该课程的作业/考试 */
    fun setGenerateCourseFilter(course: String) {
        _state.update { it.copy(generateCourseFilter = course) }
    }

    /** 勾选/取消某门课程下的全部作业/考试（「未分类课程」匹配空 courseName） */
    fun toggleGenerateCourseSelection(course: String, selected: Boolean) {
        _state.update { st ->
            val ids = st.generateCandidates
                .filter { it.courseName.ifBlank { "未分类课程" } == course }
                .map { it.taskId }
            st.copy(generateSelected = if (selected) st.generateSelected + ids else st.generateSelected - ids)
        }
    }

    fun toggleGenerateCandidate(taskId: String) {
        _state.update { st ->
            val next = if (taskId in st.generateSelected) st.generateSelected - taskId else st.generateSelected + taskId
            st.copy(generateSelected = next)
        }
    }

    fun selectAllGenerateCandidates(selected: Boolean) {
        _state.update { st ->
            st.copy(generateSelected = if (selected) st.generateCandidates.map { it.taskId }.toSet() else emptySet())
        }
    }

    /**
     * 开始生成：按课程合并生成题库（一门课一个题库）。
     * 选中的作业/考试按 courseId 分组，每组调用一次 [ChaoxingBankGenerator.generateCourse]。
     * 进度通过 [QuizUiState.generate] 暴露给界面进度条；可随时 [cancelGenerate]。
     */
    fun startGenerate() {
        val st = _state.value
        val owner = st.owner
        // 黑名单任务不加入题库：待办直达等入口即使选中也剔除（用已观察的黑名单状态，避免在非协程里查库）
        val blacklisted = st.blacklistByCourse.values.flatten().map { it.taskKey }.toSet()
        val selected = st.generateCandidates.filter { it.taskId in st.generateSelected && ChaoxingBankMapper.bankSourceKey(it) !in blacklisted }
        if (selected.isEmpty()) {
            toast("选中的作业 / 考试都在黑名单里，已跳过；可到生成页「黑名单管理」移出")
            return
        }
        if (generateJob?.isActive == true) return
        // 按课程分组：同一门课的作业/考试合并成一个题库
        val groups = selected.groupBy { it.courseId.ifBlank { it.courseName } }.values.toList()
        _state.update {
            it.copy(
                generate = ChaoxingGenerateUiState(
                    running = true,
                    stage = cn.campuslink.app.data.quiz.GenerateStage.FETCH,
                    message = "准备中…",
                    taskIndex = 1,
                    taskTotal = groups.size,
                    taskTitle = groups.firstOrNull()?.firstOrNull()?.let { g -> g.courseName.ifBlank { g.title } }.orEmpty(),
                ),
            )
        }
        val job = viewModelScope.launch {
            val results = mutableListOf<cn.campuslink.app.data.quiz.GenerateResult>()
            val errors = mutableListOf<String>()
            var needLogin = false
            groups.forEachIndexed { index, tasks ->
                val idx = index + 1
                val courseId = tasks.first().courseId.ifBlank { tasks.first().courseName }
                val courseName = tasks.first().courseName.ifBlank { "未分类课程" }
                if (needLogin) {
                    errors += "「$courseName」：学习通登录已过期，已跳过"
                    return@forEachIndexed
                }
                _state.update { s ->
                    s.copy(generate = s.generate.copy(taskIndex = idx, taskTitle = courseName, current = 0, total = 0))
                }
                val result = generator.generateCourse(
                    owner = owner,
                    courseId = courseId,
                    courseName = courseName,
                    tasks = tasks,
                    taskIndex = idx,
                    taskTotal = groups.size,
                ) { p ->
                    publishProgress(p, tasks.first())
                }
                result.onSuccess { r ->
                    results += r
                    _state.update { s -> s.copy(generate = s.generate.copy(results = results.toList())) }
                }.onFailure { e ->
                    val expired = (e as? cn.campuslink.app.data.chaoxing.ChaoxingException)?.expired == true
                    if (expired) needLogin = true
                    val msg = "「$courseName」：${e.message ?: "生成失败"}"
                    errors += msg
                    _state.update { s -> s.copy(generate = s.generate.copy(errors = errors.toList())) }
                }
            }
            stopProgressFlush()
            _state.update { s ->
                s.copy(
                    generate = s.generate.copy(
                        running = false,
                        finished = true,
                        stage = cn.campuslink.app.data.quiz.GenerateStage.DONE,
                        message = "完成：成功 ${results.size} 门课程，失败 ${errors.size} 门",
                        needLogin = needLogin,
                    ),
                )
            }
            if (results.isNotEmpty()) {
                val skipped = results.sumOf { it.skippedBlacklisted }
                val skipNote = if (skipped > 0) " · 黑名单跳过 $skipped 项" else ""
                toast("已生成 ${results.size} 个课程题库（新增 ${results.sumOf { it.inserted }} 题 · 更新 ${results.sumOf { it.updated }} 题$skipNote）")
                refreshCounts(owner)
                scheduleAutoSync()
            } else if (errors.isNotEmpty()) {
                toast(errors.first())
            }
        }
        generateJob = job
    }

    /** 取消生成：已写入的题库保留，未完成的任务停止 */
    fun cancelGenerate() {
        generateJob?.cancel()
        generateJob = null
        stopProgressFlush()
        _state.update { s ->
            s.copy(
                generate = s.generate.copy(
                    running = false,
                    finished = true,
                    message = "已取消生成",
                ),
            )
        }
    }

    /**
     * 从学习通某条任务直接生成题库（待办页详情里的「生成题库」按钮）。
     * 生成页会自动定位到该任务并开始。
     */
    fun requestGenerateFor(task: cn.campuslink.app.data.local.ChaoxingTask) {
        pendingGenerateTaskId = task.taskId
    }

    private var pendingGenerateTaskId: String? = null

    /** 生成页打开时调用：若从待办页指定了任务，则只选中该任务并立即开始 */
    fun consumePendingGenerate(): Boolean {
        val taskId = pendingGenerateTaskId ?: return false
        pendingGenerateTaskId = null
        val st = _state.value
        if (st.generateCandidates.none { it.taskId == taskId }) return false
        // 清掉上次留下的课程筛选，保证从待办直达的这条任务在完成后仍然可见
        _state.update { it.copy(generateSelected = setOf(taskId), generateCourseFilter = "") }
        startGenerate()
        return true
    }

    /** 重新打开生成页时清空上次结果 */
    fun resetGenerateState() {
        pendingGenerateTaskId = null
        if (_state.value.generate.running) return
        _state.update { it.copy(generate = ChaoxingGenerateUiState()) }
    }

    /**
     * 对学习通课程题库执行「同步更新」：向学习通检查该课程有没有新的作业/考试，
     * 只抓新增的部分增量合并，已有题目不会重复添加。
     */
    fun regenerateBank(bank: QuizBank) {
        if (_state.value.generate.running) {
            toast("正在生成中，请稍候")
            return
        }
        val owner = _state.value.owner
        _state.update {
            it.copy(
                generate = ChaoxingGenerateUiState(
                    running = true,
                    stage = cn.campuslink.app.data.quiz.GenerateStage.FETCH,
                    message = "正在检查「${bank.name}」有没有更新…",
                    taskIndex = 1,
                    taskTotal = 1,
                    taskTitle = bank.name,
                ),
            )
        }
        val job = viewModelScope.launch {
            val result = generator.regenerate(owner, bank) { p ->
                _state.update { s ->
                    s.copy(
                        generate = s.generate.copy(
                            stage = p.stage,
                            message = p.message,
                            current = p.current,
                            total = p.total,
                        ),
                    )
                }
            }
            stopProgressFlush()
            result.onSuccess { r ->
                val upToDate = r.taskCount == 0
                val skippedNote = if (r.blacklistedCount > 0) "，黑名单跳过 ${r.blacklistedCount} 项" else ""
                val summary = if (upToDate) {
                    "已是最新：没有新的作业 / 考试（共 ${r.total} 题${skippedNote}）"
                } else {
                    "已同步：发现 ${r.taskCount} 个新任务 · 新增 ${r.inserted} 题 · 更新 ${r.updated} 题 · 共 ${r.total} 题${skippedNote}"
                }
                _state.update { s ->
                    s.copy(
                        generate = s.generate.copy(
                            running = false,
                            finished = true,
                            stage = cn.campuslink.app.data.quiz.GenerateStage.DONE,
                            message = summary,
                            results = listOf(r),
                        ),
                    )
                }
                toast(if (upToDate) "「${r.bankName}」已是最新" else "已同步「${r.bankName}」：新增 ${r.inserted} 题，更新 ${r.updated} 题")
                refreshCounts(owner)
                scheduleAutoSync()
            }.onFailure { e ->
                stopProgressFlush()
                val expired = (e as? cn.campuslink.app.data.chaoxing.ChaoxingException)?.expired == true
                _state.update { s ->
                    s.copy(
                        generate = s.generate.copy(
                            running = false,
                            finished = true,
                            message = e.message ?: "同步失败",
                            errors = listOf(e.message ?: "同步失败"),
                            needLogin = expired,
                        ),
                    )
                }
                toast(e.message ?: "同步失败")
            }
        }
        generateJob = job
    }

    fun deleteBank(bank: QuizBank) {
        viewModelScope.launch {
            val token = session.currentAccessToken()
            val owner = _state.value.owner
            val result = repo.deleteBankAndCloud(owner, bank.bankId, token)
            result.onSuccess {
                toast("已删除题库「${bank.name}」")
            }.onFailure { e ->
                toast(e.message ?: "已本地删除，云端同步将在下次重试")
            }
            refreshCounts(owner)
        }
    }

    // ------------------------------------------------------------------
    // 题目编辑
    // ------------------------------------------------------------------

    fun saveQuestion(owner: String, bankId: String, model: QuizQuestionModel) {
        viewModelScope.launch {
            if (model.stem.isBlank()) {
                toast("题干不能为空")
                return@launch
            }
            repo.saveQuestion(owner, model.copy(bankId = bankId))
            toast("已保存题目")
            scheduleAutoSync()
        }
    }

    /** 编辑页题干为空时的提示（不落库） */
    fun notifyEmptyStem() = toast("题干不能为空")

    fun deleteQuestion(questionId: String) {
        viewModelScope.launch {
            repo.deleteQuestion(questionId)
            toast("已删除题目")
            scheduleAutoSync()
        }
    }

    fun toggleFavorite(questionId: String) {
        viewModelScope.launch {
            repo.toggleFavorite(_state.value.owner, questionId)
        }
    }

    // ------------------------------------------------------------------
    // 练习
    // ------------------------------------------------------------------

    /**
     * 开始练习。
     *
     * @param mode SEQUENTIAL / RANDOM / WRONG_BOOK
     * @param wrongOnly 只刷错题（错题本入口）
     * @param favoriteOnly 只刷收藏
     * @param onResult 题目构建完成后回调 true=已就绪可导航
     */
    fun startPractice(
        bankId: String,
        mode: String,
        wrongOnly: Boolean = false,
        favoriteOnly: Boolean = false,
        limit: Int = 0,
        onResult: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            val owner = _state.value.owner
            val existing = session.quizPracticeFor(owner, bankId, mode)?.let { raw ->
                runCatching { QuizCodec.json.decodeFromString<QuizPracticeSnapshot>(raw) }.getOrNull()
            }
            if (existing != null) {
                val byId = app.database.quizQuestionDao()
                    .byIds(owner, existing.questionIds).associateBy { it.questionId }
                val questions = existing.questionIds.mapNotNull { byId[it] }.map { it.toModel() }
                if (questions.isNotEmpty()) {
                    setPracticeState(
                        PracticeUiState(
                            sessionId = existing.sessionId,
                            bankId = existing.bankId,
                            bankName = existing.bankName,
                            mode = existing.mode.ifBlank { mode },
                            questions = questions,
                            index = existing.index.coerceIn(0, questions.lastIndex),
                            resultCount = existing.resultCount,
                            answeredCount = existing.answeredCount,
                            askedAt = existing.askedAt,
                            selected = existing.selected,
                            textAnswer = existing.textAnswer,
                            judged = existing.judged,
                            selfRating = existing.selfRating,
                            skipped = existing.skipped,
                        ),
                    )
                    toast("已继续上次进度")
                    onResult(true)
                    return@launch
                }
                session.clearQuizPracticeFor(owner, bankId, mode)
            }
            val bank = repo.bank(bankId)
            val questions = repo.buildPracticeQuestions(bankId, owner, mode, wrongOnly, favoriteOnly, limit)
            if (questions.isEmpty()) {
                toast(if (wrongOnly) "没有待复习的错题" else "这个题库还没有题目，先导入或手动添加")
                onResult(false)
                return@launch
            }
            val sessionId = repo.startSession(owner, bankId, mode, questions.size)
            setPracticeState(
                PracticeUiState(
                    sessionId = sessionId,
                    bankId = bankId,
                    bankName = bank?.name ?: "题库",
                    mode = mode,
                    questions = questions,
                    askedAt = System.currentTimeMillis(),
                ),
            )
            onResult(true)
        }
    }

    /** 恢复中断练习：优先恢复最近保存的题库进度，兼容旧版单条快照 */
    fun resumePractice(onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val owner = _state.value.owner
            val raw = session.quizPracticeMap().values.maxByOrNull { raw ->
                runCatching { QuizCodec.json.decodeFromString<QuizPracticeSnapshot>(raw).savedAt }.getOrDefault(0L)
            } ?: session.quizPractice()
            if (raw == null) {
                toast("没有可恢复的练习")
                onResult(false)
                return@launch
            }
            val snap = runCatching { QuizCodec.json.decodeFromString<QuizPracticeSnapshot>(raw) }.getOrNull()
            if (snap == null || snap.owner != _state.value.owner) {
                session.clearQuizPractice()
                _state.update { it.copy(resumablePractice = false) }
                toast("练习记录已失效")
                onResult(false)
                return@launch
            }
            val byId = app.database.quizQuestionDao().byIds(snap.owner, snap.questionIds).associateBy { it.questionId }
            val questions = snap.questionIds.mapNotNull { byId[it] }.map { it.toModel() }
            if (questions.isEmpty()) {
                session.clearQuizPractice()
                _state.update { it.copy(resumablePractice = false) }
                toast("练习里的题目已不存在")
                onResult(false)
                return@launch
            }
            setPracticeState(
                PracticeUiState(
                    sessionId = snap.sessionId,
                    bankId = snap.bankId,
                    bankName = snap.bankName,
                    mode = snap.mode.ifBlank { QuizSession.MODE_SEQUENTIAL },
                    questions = questions,
                    index = snap.index.coerceIn(0, questions.lastIndex),
                    resultCount = snap.resultCount,
                    answeredCount = snap.answeredCount,
                    askedAt = snap.askedAt,
                    selected = snap.selected,
                    textAnswer = snap.textAnswer,
                    judged = snap.judged,
                    selfRating = snap.selfRating,
                    skipped = snap.skipped,
                ),
            )
            onResult(true)
        }
    }

    private suspend fun setPracticeState(practice: PracticeUiState) {
        _state.update { it.copy(practice = practice, busy = false, resumablePractice = true) }
        savePracticeSnapshot(practice)
    }

    private suspend fun savePracticeSnapshot(p: PracticeUiState) {
        if (p.finished || p.questions.isEmpty()) return
        val mode = p.mode.ifBlank { QuizSession.MODE_SEQUENTIAL }
        val snap = QuizPracticeSnapshot(
            owner = _state.value.owner,
            sessionId = p.sessionId,
            bankId = p.bankId,
            bankName = p.bankName,
            mode = mode,
            questionIds = p.questions.map { it.questionId },
            index = p.index,
            resultCount = p.resultCount,
            answeredCount = p.answeredCount,
            askedAt = p.askedAt,
            savedAt = System.currentTimeMillis(),
            selected = p.selected,
            textAnswer = p.textAnswer,
            judged = p.judged,
            selfRating = p.selfRating,
            skipped = p.skipped,
        )
        val json = QuizCodec.json.encodeToString(QuizPracticeSnapshot.serializer(), snap)
        runCatching { session.saveQuizPracticeFor(snap.owner, snap.bankId, mode, json) }
    }

    private fun persistPractice() {
        val p = _state.value.practice ?: return
        persistPractice(p)
    }

    private fun persistPractice(p: PracticeUiState) {
        viewModelScope.launch {
            savePracticeSnapshot(p)
            _state.update { it.copy(resumablePractice = true) }
            refreshPracticeProgress()
        }
    }

    private suspend fun refreshPracticeProgress() {
        val owner = _state.value.owner
        val progress = mutableMapOf<String, Pair<Long, String>>()
        session.quizPracticeMap().entries.forEach { (key, raw) ->
            val snap = runCatching { QuizCodec.json.decodeFromString<QuizPracticeSnapshot>(raw) }.getOrNull()
                ?: return@forEach
            if (snap.owner != owner || snap.questionIds.isEmpty()) return@forEach
            val label = "${snap.index.coerceAtLeast(0) + 1}/${snap.questionIds.size}"
            val old = progress[snap.bankId]
            if (old == null || snap.savedAt > old.first) {
                progress[snap.bankId] = snap.savedAt to label
            }
            @Suppress("UNUSED_VARIABLE") val unusedKey = key
        }
        val labels = progress.mapValues { it.value.second }
        _state.update {
            it.copy(
                practiceProgress = labels,
                resumablePractice = labels.isNotEmpty() || session.quizPractice() != null,
            )
        }
    }

    /** 重置指定题库的所有练习进度（所有模式） */
    fun resetBankProgress(bankId: String) {
        viewModelScope.launch {
            session.clearQuizPracticeBank(_state.value.owner, bankId)
            refreshPracticeProgress()
            toast("已重置该题库进度")
        }
    }

    // ------------------------------------------------------------------
    // 学习模式
    // ------------------------------------------------------------------

    fun startStudy(bankId: String) {
        _state.update {
            it.copy(studyBankId = bankId, studyQuery = "", studyTypeFilter = "", studyQuestions = emptyList())
        }
        refreshStudyQuestions()
    }

    fun setStudyQuery(query: String) {
        _state.update { it.copy(studyQuery = query) }
        refreshStudyQuestions()
    }

    fun setStudyTypeFilter(type: String) {
        _state.update { it.copy(studyTypeFilter = type) }
        refreshStudyQuestions()
    }

    fun clearStudyFilters() {
        _state.update { it.copy(studyQuery = "", studyTypeFilter = "") }
        refreshStudyQuestions()
    }

    private fun refreshStudyQuestions() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { computeStudyQuestions() }
            _state.update { it.copy(studyQuestions = list) }
        }
    }

    /** 按当前筛选从本地题库计算学习模式题目（IO 线程调用） */
    private suspend fun computeStudyQuestions(): List<QuizQuestionModel> {
        val s = _state.value
        return s.banks
            .filter { bank -> s.studyBankId.isBlank() || bank.bankId == s.studyBankId }
            .flatMap { bank ->
                app.database.quizQuestionDao()
                    .byBank(bank.bankId, bank.ownerUserId)
                    .map { it.toModel() }
            }
            .filter { q -> s.studyTypeFilter.isBlank() || q.type == s.studyTypeFilter }
            .filter { q ->
                val query = s.studyQuery.trim()
                if (query.isEmpty()) true else {
                    val haystack = buildString {
                        append(q.stem).append(' ').append(q.answers.joinToString(" "))
                        append(' ').append(q.options.joinToString(" ") { it.text })
                        append(' ').append(q.analysis.orEmpty())
                        append(' ').append(q.tags.joinToString(" "))
                    }
                    haystack.contains(query, ignoreCase = true)
                }
            }
    }

    // ------------------------------------------------------------------
    // 错题本
    // ------------------------------------------------------------------
    /**
     * 选择选项。
     *
     * 单选 / 判断题点选即判题（不用再点「提交答案」），提高刷题效率；
     * 多选题仍点「提交答案」提交，避免漏选。
     */
    fun selectOption(optionId: String) {
        val p = _state.value.practice ?: return
        val q = p.current ?: return
        if (p.judged != null) return
        val next = when (q.type) {
            QuizQuestion.MULTIPLE -> {
                if (optionId in p.selected) p.selected - optionId else p.selected + optionId
            }
            QuizQuestion.TRUE_FALSE -> setOf(optionId)
            else -> setOf(optionId)
        }
        _state.update { it.copy(practice = p.copy(selected = next)) }
        persistPractice()
        if (q.type == QuizQuestion.SINGLE || q.type == QuizQuestion.TRUE_FALSE) {
            submitAnswer()
        }
    }

    fun setTextAnswer(text: String) {
        val p = _state.value.practice ?: return
        if (p.judged != null) return
        _state.update { it.copy(practice = p.copy(textAnswer = text)) }
        persistPractice()
    }

    /** 提交当前题并根据题型即时判题；简答题只给参考答案，等待自评 */
    fun submitAnswer() {
        val p = _state.value.practice ?: return
        val q = p.current ?: return
        if (p.judged != null || p.submitting || p.skipped) return
        // 没有标准答案（且没有参考答案图）的题：只作答不判对错、不计入正确率与错题本。
        // 直接从本地得到 noStandardAnswer 结果，不依赖后端/云端也能稳定走对分支。
        if (q.hasNoStandardAnswer) {
            val userAnswer: List<String> = when (q.type) {
                QuizQuestion.BLANK, QuizQuestion.SHORT_ANSWER -> listOf(p.textAnswer.trim()).filter { it.isNotEmpty() }
                else -> p.selected.toList()
            }
            if (q.type != QuizQuestion.SHORT_ANSWER && userAnswer.all { it.isBlank() }) {
                toast("请先选择或填写答案")
                return
            }
            // 先上锁再落库：与普通分支一致，连点提交/点选不会重复写两条作答
            _state.update { st ->
                st.copy(practice = st.practice?.copy(submitting = true))
            }
            val judge = cn.campuslink.app.data.quiz.QuizJudge.judge(q, userAnswer)
            viewModelScope.launch {
                runCatching {
                    repo.recordAnswer(
                        owner = _state.value.owner,
                        sessionId = p.sessionId,
                        question = q,
                        userAnswer = userAnswer,
                        selfRating = null,
                        askedAt = p.askedAt,
                        answeredAt = System.currentTimeMillis(),
                    )
                }
                _state.update { st ->
                    val cur = st.practice ?: return@update st
                    st.copy(
                        practice = cur.copy(
                            judged = judge,
                            submitting = false,
                            selfRating = null,
                        ),
                    )
                }
                scheduleAutoSync()
                persistPractice()
            }
            return
        }
        val userAnswer: List<String> = when (q.type) {
            QuizQuestion.BLANK -> {
                val multiBlank = q.answers.size > 1 || q.answers.any { it.contains("||") }
                if (multiBlank) {
                    p.textAnswer.split("||").map { it.trim() }
                } else {
                    listOf(p.textAnswer.trim())
                }
            }
            QuizQuestion.SHORT_ANSWER -> listOf(p.textAnswer.trim())
            else -> p.selected.toList()
        }
        if (q.type != QuizQuestion.SHORT_ANSWER && userAnswer.all { it.isBlank() }) {
            toast("请先选择或填写答案")
            return
        }
        // 先上锁再落库：连点提交不会重复写两条作答
        _state.update { st ->
            st.copy(practice = st.practice?.copy(submitting = true))
        }
        viewModelScope.launch {
            val judge = repo.recordAnswer(
                owner = _state.value.owner,
                sessionId = p.sessionId,
                question = q,
                userAnswer = userAnswer,
                selfRating = null,
                askedAt = p.askedAt,
                answeredAt = System.currentTimeMillis(),
            )
            val scored = !judge.needsSelfRating && !judge.noStandardAnswer
            _state.update { st ->
                val cur = st.practice ?: return@update st
                val prev = st.copy(
                    practice = cur.copy(
                        judged = judge,
                        submitting = false,
                        resultCount = if (judge.correct == true) cur.resultCount + 1 else cur.resultCount,
                        // 简答题提交只算「已作答」，正确率等自评后再算，避免 SELF_RATED 重复计入
                        answeredCount = if (scored) cur.answeredCount + 1 else cur.answeredCount,
                        selfRating = null,
                    ),
                )
                if (scored) {
                    prev.copy(
                        todayAnswered = st.todayAnswered + 1,
                        todayCorrect = st.todayCorrect + if (judge.correct == true) 1 else 0,
                    )
                } else if (judge.noStandardAnswer) {
                    // 暂无标准答案：作答不计入正确率，也不进错题本
                    prev.copy(
                        todayAnswered = st.todayAnswered,
                        todayCorrect = st.todayCorrect,
                    )
                } else {
                    prev
                }
            }
            scheduleAutoSync()
            persistPractice()
        }
    }

    /**
     * 简答题自评：CORRECT / HALF / WRONG。
     * 自评后补写一条作答记录并更新错题本，同时把这次作答计入今日统计。
     */
    fun selfRate(rating: String) {
        val p = _state.value.practice ?: return
        val q = p.current ?: return
        if (p.judged == null || p.judged.correct != null) return
        if (p.selfRating != null || p.submitting || p.skipped || p.judged.needsSelfRating.not()) return
        _state.update { st ->
            st.copy(practice = st.practice?.copy(selfRating = rating, submitting = true))
        }
        viewModelScope.launch {
            repo.recordAnswer(
                owner = _state.value.owner,
                sessionId = p.sessionId,
                question = q,
                userAnswer = listOf(p.textAnswer.trim()),
                selfRating = rating,
                askedAt = p.askedAt,
                answeredAt = System.currentTimeMillis(),
            )
            _state.update { st ->
                val cur = st.practice ?: return@update st
                st.copy(
                    practice = cur.copy(
                        selfRating = rating,
                        submitting = false,
                        answeredCount = cur.answeredCount + 1,
                        resultCount = cur.resultCount + if (rating == QuizAnswer.SELF_CORRECT) 1 else 0,
                    ),
                    todayAnswered = st.todayAnswered + 1,
                    todayCorrect = st.todayCorrect + if (rating == QuizAnswer.SELF_CORRECT) 1 else 0,
                )
            }
            scheduleAutoSync()
            persistPractice()
        }
    }

    /** 跳过当前题：记录一次跳过，不计入正确/错误，也不允许再自评 */
    fun skipQuestion() {
        val p = _state.value.practice ?: return
        val q = p.current ?: return
        if (p.judged != null || p.submitting || p.skipped) return
        _state.update { st ->
            st.copy(practice = st.practice?.copy(submitting = true))
        }
        viewModelScope.launch {
            val judge = repo.recordAnswer(
                owner = _state.value.owner,
                sessionId = p.sessionId,
                question = q,
                userAnswer = emptyList(),
                askedAt = p.askedAt,
                answeredAt = System.currentTimeMillis(),
            )
            _state.update { st ->
                val cur = st.practice ?: return@update st
                st.copy(
                    practice = cur.copy(
                        judged = judge.copy(correct = null, message = "已跳过"),
                        skipped = true,
                        submitting = false,
                    ),
                )
            }
            scheduleAutoSync()
            persistPractice()
        }
    }

    /** 下一题；已是最后一题则结束本次练习 */
    fun nextQuestion() {
        val p = _state.value.practice ?: return
        if (p.index >= p.questions.lastIndex) {
            finishPractice()
            return
        }
        _state.update {
            it.copy(
                practice = p.copy(
                    index = p.index + 1,
                    selected = emptySet(),
                    textAnswer = "",
                    judged = null,
                    selfRating = null,
                    skipped = false,
                    submitting = false,
                    askedAt = System.currentTimeMillis(),
                ),
            )
        }
        persistPractice()
    }

    fun finishPractice() {
        val p = _state.value.practice ?: return
        viewModelScope.launch {
            repo.finishSession(p.sessionId)
            // 用最新状态置 finished：异步期间 state 可能已被更新，不能用捕获的旧 p 覆盖
            _state.update {
                it.copy(practice = it.practice?.copy(finished = true, submitting = false))
            }
            val mode = p.mode.ifBlank { QuizSession.MODE_SEQUENTIAL }
            session.clearQuizPracticeFor(_state.value.owner, p.bankId, mode)
            session.clearQuizPracticeLegacy()
            _state.update { it.copy(resumablePractice = false) }
            refreshPracticeProgress()
            refreshStats(_state.value.owner)
            scheduleAutoSync()
        }
    }

    fun closePractice() {
        val p = _state.value.practice
        // 中途退出只保留现场，不结束 session；否则恢复后会把答案写进已结束的会话。
        if (p != null && !p.finished && p.sessionId.isNotEmpty()) {
            persistPractice(p)
        }
        _state.update { it.copy(practice = null) }
    }

    /** 最近一次作答记录（题目历史回顾用） */
    fun loadHistory(questionId: String, onLoaded: (QuizAnswer?) -> Unit) {
        viewModelScope.launch { onLoaded(lastAnswerFor(questionId)) }
    }

    /**
     * 错题本直接开始复习。
     *
     * 错题可能来自多个题库：优先取第一个有题目的题库开练；
     * 结果通过回调通知，调用方据此决定是否跳转练习页。
     */
    fun startWrongPractice(onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val wrongs = _state.value.wrongItems
            if (wrongs.isEmpty()) {
                toast("错题本是空的，先去刷题吧")
                onResult(false)
                return@launch
            }
            for (bankId in wrongs.map { it.bankId }.distinct()) {
                val owner = _state.value.owner
                val questions = repo.buildPracticeQuestions(
                    bankId, owner, QuizSession.MODE_WRONG_BOOK, wrongOnly = true,
                )
                if (questions.isEmpty()) continue
                val bank = repo.bank(bankId)
                val sessionId = repo.startSession(owner, bankId, QuizSession.MODE_WRONG_BOOK, questions.size)
                setPracticeState(
                    PracticeUiState(
                        sessionId = sessionId,
                        bankId = bankId,
                        bankName = bank?.name ?: "错题复习",
                        mode = QuizSession.MODE_WRONG_BOOK,
                        questions = questions,
                        askedAt = System.currentTimeMillis(),
                    ),
                )
                onResult(true)
                return@launch
            }
            toast("没有待复习的错题")
            onResult(false)
        }
    }

    suspend fun lastAnswerFor(questionId: String): QuizAnswer? =
        app.database.quizAnswerDao().historyFor(questionId).firstOrNull()

    // ------------------------------------------------------------------
    // 错题本
    // ------------------------------------------------------------------

    fun setWrongMastered(wrongId: String, mastered: Boolean) {
        viewModelScope.launch {
            repo.setWrongMastered(wrongId, mastered)
            scheduleAutoSync()
        }
    }

    // ------------------------------------------------------------------
    // 导入
    // ------------------------------------------------------------------

    /** 选择导入目标题库后解析文件并进入预览 */
    fun startImport(bankId: String, fileName: String, bytes: ByteArray) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    importTargetBankId = bankId,
                    importFileName = fileName,
                    importStage = QuizImportStage.IDLE,
                    importError = null,
                    importSummary = null,
                )
            }
            try {
                val result = withContext(Dispatchers.IO) { QuizImport.parse(fileName, bytes) }
                _state.update {
                    it.copy(
                        importStage = QuizImportStage.PREVIEW,
                        importFileType = result.fileType,
                        importResult = result,
                    )
                }
            } catch (e: QuizImportException) {
                _state.update { it.copy(importError = e.message, importStage = QuizImportStage.IDLE) }
            } catch (e: Exception) {
                _state.update { it.copy(importError = e.message ?: "解析失败", importStage = QuizImportStage.IDLE) }
            }
        }
    }

    fun commitImport() {
        val s = _state.value
        val bankId = s.importTargetBankId ?: return
        val result = s.importResult ?: return
        viewModelScope.launch {
            val summary = repo.commitImport(
                owner = s.owner,
                bankId = bankId,
                fileName = s.importFileName,
                fileType = s.importFileType,
                result = result,
            )
            _state.update {
                it.copy(
                    importStage = QuizImportStage.DONE,
                    importSummary = summary,
                )
            }
            scheduleAutoSync()
        }
    }

    fun resetImport() {
        _state.update {
            it.copy(
                importStage = QuizImportStage.IDLE,
                importResult = null,
                importSummary = null,
                importError = null,
                importFileName = "",
                importFileType = "",
            )
        }
    }

    /** 文件读取失败（超过大小限制或无法读取），在导入页显示明确错误 */
    fun reportImportFileError(bankId: String, fileName: String) {
        _state.update {
            it.copy(
                importTargetBankId = bankId,
                importFileName = fileName,
                importStage = QuizImportStage.IDLE,
                importResult = null,
                importSummary = null,
                importError = "无法读取该文件（可能超过 ${QuizImport.MAX_BYTES / 1024 / 1024}MB 或格式不受支持），请换一个文件",
            )
        }
    }

    // ------------------------------------------------------------------
    // 分享 / 公共题库
    // ------------------------------------------------------------------

    fun shareBank(bankId: String) {
        // 先清掉上一次导出的分享码，避免弹窗短暂显示别的题库的码
        _state.update { it.copy(exportShare = null, shareError = null, shareSuccess = null) }
        viewModelScope.launch {
            runCatching { repo.shareBank(_state.value.owner, bankId) }
                .onSuccess { share ->
                    _state.update { it.copy(exportShare = share) }
                    // 上传分享记录并写云端共享快照（其他用户才能按分享码导入）
                    val token = session.currentAccessToken()
                    if (token != null) {
                        runCatching { repo.syncShareToCloud(_state.value.owner, bankId, token) }
                    }
                    scheduleAutoSync()
                }
                .onFailure { e ->
                    _state.update { it.copy(shareError = e.message ?: "生成分享码失败") }
                }
        }
    }

    fun revokeShare(shareId: String) {
        viewModelScope.launch {
            val owner = _state.value.owner
            val share = repo.shareById(shareId)
            repo.revokeShare(shareId)
            _state.update { it.copy(exportShare = null, toast = "已撤销分享") }
            val token = session.currentAccessToken()
            if (token != null && share != null) {
                runCatching { repo.syncShareToCloud(owner, share.bankId, token) }
            }
            scheduleAutoSync()
        }
    }

    fun clearExportShare() = _state.update { it.copy(exportShare = null) }

    /** 导出指定本地题库为 CSV / TXT 文本（在 IO 线程读取 Room 数据） */
    suspend fun exportBankContent(bankId: String, format: String): String? = withContext(Dispatchers.IO) {
        val bank = _state.value.banks.firstOrNull { it.bankId == bankId } ?: return@withContext null
        val rows = app.database.quizQuestionDao().byBank(bankId, bank.ownerUserId)
        val models = rows.map { it.toModel() }
        if (format == "TXT") cn.campuslink.app.data.quiz.QuizExport.toTxt(models)
        else cn.campuslink.app.data.quiz.QuizExport.toCsv(models)
    }

    /** 导出公共题库预览中已加载的题目（无需先加入我的题库） */
    fun exportPublicPreviewContent(format: String): String {
        val qs = _state.value.publicPreview?.questions.orEmpty()
        return if (format == "TXT") cn.campuslink.app.data.quiz.QuizExport.toTxt(qs)
        else cn.campuslink.app.data.quiz.QuizExport.toCsv(qs)
    }

    fun setShareCode(code: String) {
        _state.update { it.copy(shareCode = code.uppercase(), shareError = null, shareSuccess = null) }
    }

    fun importByShareCode() {
        val code = _state.value.shareCode.trim().uppercase()
        if (code.isEmpty()) {
            _state.update { it.copy(shareError = "请输入分享码") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, shareError = null, shareSuccess = null) }
            val token = session.currentAccessToken()
            val result = repo.importSharedCopy(_state.value.owner, code, token)
            result.onSuccess { summary ->
                _state.update {
                    it.copy(
                        shareSuccess = "已导入副本，共 ${summary.inserted} 道题",
                        shareCode = "",
                        busy = false,
                    )
                }
                scheduleAutoSync()
            }.onFailure { e ->
                _state.update {
                    it.copy(
                        shareError = friendlyNetworkMessage(e) ?: e.message ?: "导入失败",
                        busy = false,
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 同步
    // ------------------------------------------------------------------

    private var autoSyncJob: kotlinx.coroutines.Job? = null

    /** 本地写操作后自动上传（防抖 1.5 秒），仅登录且配置云端时生效 */
    private fun scheduleAutoSync(delayMs: Long = 1500L) {
        val s = _state.value
        if (!s.loggedIn) return
        if (!app.repository.cloudConfigured) return
        autoSyncJob?.cancel()
        autoSyncJob = viewModelScope.launch {
            kotlinx.coroutines.delay(delayMs)
            val token = session.currentAccessToken() ?: return@launch
            val userId = session.currentUserId() ?: return@launch
            repo.pushAll(token, userId)
        }
    }

    /** 手动同步（登录后可用）：先拉后推 */
    fun syncNow() {
        viewModelScope.launch {
            val s = _state.value
            if (!s.loggedIn) {
                toast("登录后才能同步题库")
                return@launch
            }
            val token = session.currentAccessToken()
            val userId = session.currentUserId()
            if (token.isNullOrBlank() || userId.isNullOrBlank()) {
                toast("登录状态已失效，请重新登录")
                return@launch
            }
            _state.update { it.copy(busy = true) }
            try {
                val pulled = repo.pullAll(token, userId)
                if (pulled.authFailed) {
                    toast("账号已失效，请重新登录")
                    return@launch
                }
                val pushed = repo.pushAll(token, userId)
                val total = pulled.pulled + pushed.pushed
                toast(
                    when {
                        pulled.error != null -> "同步失败：${pulled.error}"
                        total == 0 -> "已是最新"
                        else -> "已同步 · 拉取 ${pulled.pulled} · 上传 ${pushed.pushed}"
                    },
                )
                refreshStats(userId)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** 登录成功后调用：拉一次云端题库到本地 */
    fun onLoginPull() {
        viewModelScope.launch {
            val token = session.currentAccessToken() ?: return@launch
            val userId = session.currentUserId() ?: return@launch
            repo.pullAll(token, userId)
            refreshStats(userId)
            refreshCounts(_state.value.owner)
        }
    }

    override fun onCleared() {
        generateJob?.cancel()
        stopProgressFlush()
        super.onCleared()
    }

    companion object {
        fun factory(app: CampusLinkApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    QuizViewModel(app) as T
            }
    }
}
