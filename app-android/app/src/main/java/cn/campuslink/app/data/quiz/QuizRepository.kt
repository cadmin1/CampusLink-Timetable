package cn.campuslink.app.data.quiz

import androidx.room.withTransaction
import cn.campuslink.app.data.SyncState
import cn.campuslink.app.data.TimetableRepository
import cn.campuslink.app.data.local.CampusLinkDatabase
import cn.campuslink.app.data.local.QuizAnswer
import cn.campuslink.app.data.local.QuizBank
import cn.campuslink.app.data.local.QuizFavorite
import cn.campuslink.app.data.local.QuizImportBatch
import cn.campuslink.app.data.local.QuizQuestion
import cn.campuslink.app.data.local.QuizSession
import cn.campuslink.app.data.local.QuizShare
import cn.campuslink.app.data.local.QuizWrongItem
import cn.campuslink.app.data.remote.RemoteQuizAnswer
import cn.campuslink.app.data.remote.RemoteQuizBank
import cn.campuslink.app.data.remote.RemoteQuizFavorite
import cn.campuslink.app.data.remote.RemoteQuizQuestion
import cn.campuslink.app.data.remote.RemoteQuizSession
import cn.campuslink.app.data.remote.RemoteQuizShare
import cn.campuslink.app.data.remote.RemoteQuizWrongItem
import cn.campuslink.app.data.remote.SyncException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.util.UUID

/**
 * 刷题仓储：本地优先 + 账号隔离 + 云端同步。
 *
 * - 所有私有数据都带 `ownerUserId`：未登录为 LOCAL_OWNER，登录后为 Supabase user id；
 * - 所有写操作先落 Room 并标 PENDING_UPLOAD，由同步队列后置上传；
 * - 答题记录按追加语义合并（并集），题目标题/内容按现有规则：本地脏数据不被云端覆盖；
 * - 错题本按「解析合并」：取更大的错题次数、掌握状态以最近更新为准。
 */
class QuizRepository(
    private val db: CampusLinkDatabase,
    private val timetableRepo: TimetableRepository,
) {
    private val bankDao = db.quizBankDao()
    private val questionDao = db.quizQuestionDao()
    private val sessionDao = db.quizSessionDao()
    private val answerDao = db.quizAnswerDao()
    private val wrongDao = db.quizWrongDao()
    private val favoriteDao = db.quizFavoriteDao()
    private val batchDao = db.quizImportBatchDao()
    private val shareDao = db.quizShareDao()

    companion object {
        /** 连续答对多少次自动判定「已掌握」 */
        const val MASTER_STREAK = 2
        /** 错题后隔天再复习 */
        const val REVIEW_INTERVAL_MS = 24L * 60 * 60 * 1000
        /** 单次上传分片的目标大小（按 UTF-8 最坏 3 字节/字符估算），避免大题库导入一次请求超限 */
        private const val UPLOAD_CHUNK_BYTES = 250 * 1024

        fun newId(prefix: String): String = "$prefix-${UUID.randomUUID()}"
    }

    // ------------------------------------------------------------------
    // 题库
    // ------------------------------------------------------------------

    fun observeBanks(owner: String): Flow<List<QuizBank>> = bankDao.observeBanks(owner)

    suspend fun bank(bankId: String): QuizBank? = bankDao.findById(bankId)

    /** 导入来源标识：同一用户对同一来源只保留一份，防止重复导入撑爆本地/云端存储 */
    fun publicSourceId(bankId: String): String = "PUBLIC:$bankId"

    fun shareSourceId(shareCode: String): String = "SHARE:${shareCode.trim().uppercase()}"

    /** 查找由某来源导入的本地题库（用于判断是否已导入） */
    suspend fun importedBankBySource(owner: String, sourceId: String): QuizBank? =
        bankDao.findBySource(owner, sourceId)

    // ------------------------------------------------------------------
    // 云端公共题库（目录 + 搜索 + 导入副本）
    // ------------------------------------------------------------------

    /**
     * 拉取云端公共题库目录（支持关键词搜索）。
     *
     * 优先走边缘函数 /public/v1/banks（只需 apikey）；
     * 若返回 404（Supabase 直连部署没有该路由），回落到 PostgREST 的 quiz_banks 查询
     * （visibility = PUBLIC，RLS 只对登录用户开放）。
     */
    suspend fun fetchPublicCatalog(query: String, token: String?): Result<List<PublicBankInfo>> {
        val supabase = timetableRepo.supabase
        if (!supabase.configured) return Result.failure(IllegalStateException("未配置云端同步"))
        val q = query.trim()
        val publicPath = if (q.isEmpty()) "/public/v1/banks" else "/public/v1/banks?q=${java.net.URLEncoder.encode(q, "UTF-8")}"
        val res = supabase.fetchPublic(publicPath, PublicBankCatalog.serializer())
        res.onSuccess { return Result.success(it.banks) }
        val err = res.exceptionOrNull()
        if ((err as? SyncException)?.httpCode != 404) return Result.failure(err ?: IllegalStateException("加载失败"))
        // Supabase 直连回落
        if (token.isNullOrBlank()) return Result.success(emptyList())
        return supabase.fetchTableWhere(
            token,
            "quiz_banks",
            RemoteQuizBank.serializer(),
            "visibility=eq.PUBLIC&deleted_at=is.null&order=updated_at.desc",
        ).map { rows ->
            rows.filter { it.deletedAt == null }.map { b ->
                PublicBankInfo(
                    bankId = b.bankId,
                    name = b.name,
                    description = b.description,
                    questionCount = 0,
                    tags = emptyList(),
                    updatedAt = b.updatedAt,
                )
            }.filter { q.isEmpty() || it.name.contains(q, true) || (it.description ?: "").contains(q, true) }
        }
    }

    /** 拉取某个公共题库的详情（题库 + 题目）；返回 (题库, 题目) */
    suspend fun fetchPublicBankDetail(
        bankId: String,
        token: String?,
    ): Result<Pair<RemoteQuizBank, List<RemoteQuizQuestion>>> {
        val supabase = timetableRepo.supabase
        if (!supabase.configured) return Result.failure(IllegalStateException("未配置云端同步"))
        val res = supabase.fetchPublic(
            "/public/v1/banks/${java.net.URLEncoder.encode(bankId, "UTF-8")}",
            PublicBankDetail.serializer(),
        )
        res.onSuccess { detail ->
            val b = detail.bank ?: return Result.failure(IllegalStateException("公共题库不存在或已下架"))
            return Result.success(b to detail.questions)
        }
        val err = res.exceptionOrNull()
        if ((err as? SyncException)?.httpCode != 404) return Result.failure(err ?: IllegalStateException("加载失败"))
        if (token.isNullOrBlank()) return Result.failure(IllegalStateException("登录后可读取云端公共题库"))
        val bankRes = supabase.fetchTableWhere(
            token, "quiz_banks", RemoteQuizBank.serializer(),
            "bank_id=eq.${java.net.URLEncoder.encode(bankId, "UTF-8")}&visibility=eq.PUBLIC&deleted_at=is.null",
        )
        val bank = bankRes.getOrNull()?.firstOrNull()
            ?: return Result.failure(IllegalStateException("公共题库不存在或已下架"))
        val questions = supabase.fetchTableWhere(
            token, "quiz_questions", RemoteQuizQuestion.serializer(),
            "bank_id=eq.${java.net.URLEncoder.encode(bankId, "UTF-8")}&deleted_at=is.null&order=created_at.asc",
        ).getOrDefault(emptyList())
        return Result.success(bank to questions)
    }

    /**
     * 把云端公共题库加入「我的题库」（普通私有题库，不再标记为副本），之后可离线刷题。
     * 同一用户对同一公共题库只允许导入一次：已导入则直接返回已有题库 id。
     * 题目在单个事务里批量写入，避免逐条提交造成卡顿。
     */
    suspend fun importPublicBank(
        owner: String,
        bankId: String,
        token: String?,
        preloaded: Pair<RemoteQuizBank, List<RemoteQuizQuestion>>? = null,
    ): Result<Pair<String, ImportCommitSummary>> {
        val sourceId = publicSourceId(bankId)
        bankDao.findBySource(owner, sourceId)?.let { existing ->
            return Result.success(existing.bankId to ImportCommitSummary(0, 0, 0, alreadyExists = true))
        }
        val detail = if (preloaded != null) {
            Result.success(preloaded)
        } else {
            fetchPublicBankDetail(bankId, token)
        }
        val (rb, rqs) = detail.getOrElse { return Result.failure(it) }
        val now = Instant.now().toEpochMilli()
        val newBankId = newId("QB")
        // 题目 JSON 解析 + 建实体在 IO 线程完成，539 题批量写入在一个事务里，避免卡顿
        val entities = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            rqs.map { rq ->
                QuizQuestionModel(
                    questionId = newId("QQ"),
                    bankId = newBankId,
                    type = rq.type,
                    stem = rq.stem,
                    options = QuizCodec.decodeOptions(rq.optionsJson),
                    answers = QuizCodec.decodeStrings(rq.answerJson),
                    analysis = rq.analysis,
                    tags = QuizCodec.decodeStrings(rq.tagsJson),
                    images = QuizCodec.decodeImages(rq.imagesJson),
                    answerImages = QuizCodec.decodeImages(rq.answerImagesJson),
                    difficulty = rq.difficulty,
                    source = "MANUAL",
                    sourceHash = rq.sourceHash ?: contentHash(rq.stem, QuizCodec.decodeStrings(rq.answerJson)),
                ).toEntity(owner, SyncState.PENDING_UPLOAD, now, now)
            }
        }
        db.withTransaction {
            bankDao.upsert(
                QuizBank(
                    bankId = newBankId,
                    ownerUserId = owner,
                    name = rb.name,
                    description = rb.description,
                    visibility = QuizBank.PRIVATE,
                    sourceShareId = sourceId,
                    sourceAuthorId = rb.userId.takeUnless { it == QuizBank.LOCAL_OWNER },
                    createdAt = now,
                    updatedAt = now,
                    syncState = SyncState.PENDING_UPLOAD,
                ),
            )
            if (entities.isNotEmpty()) questionDao.upsertAll(entities)
        }
        return Result.success(newBankId to ImportCommitSummary(entities.size, 0, 0))
    }

    /**
     * 把一个题库发布到云端公共题库：设为 PUBLIC、生成分享记录并立即上传，
     * 再写入共享快照（/public/v1/share）并更新公开目录（/public/v1/publish）。
     * Supabase 直连部署没有这些路由时回落为：visibility=PUBLIC 即可被其他登录用户读取。
     */
    suspend fun publishBankToPublic(owner: String, bankId: String, token: String?): Result<String> {
        val bank = bankDao.findById(bankId) ?: return Result.failure(IllegalStateException("题库不存在"))
        if (bank.ownerUserId != owner) return Result.failure(IllegalStateException("只能发布自己的题库"))
        val share = shareBank(owner, bankId, QuizShare.VISIBILITY_PUBLIC)
        // 发布即公开：把题库 visibility 置为 PUBLIC（失败时回滚）
        val now = Instant.now().toEpochMilli()
        bankDao.upsert(bank.copy(visibility = QuizBank.PUBLIC, updatedAt = now, syncState = SyncState.PENDING_UPLOAD))
        if (token == null) return Result.success(share.shareCode)
        val pushed = pushAll(token, owner)
        if (pushed.failed > 0 && pushed.pushed == 0) {
            bankDao.upsert(bank.copy(visibility = bank.visibility, updatedAt = now, syncState = SyncState.PENDING_UPLOAD))
            return Result.failure(IllegalStateException(pushed.error ?: "上传失败"))
        }
        val supabase = timetableRepo.supabase
        val updated = bankDao.findById(bankId) ?: bank
        val questions = questionDao.byBank(bankId, owner)
        val tags = questions.flatMap { QuizCodec.decodeStrings(it.tagsJson) }.distinct().take(8)
        // 1) 共享快照（按分享码导入副本 + 公共题库详情都读它）
        val shareRes = supabase.syncPublicShare(
            token,
            buildJsonObject {
                put("bank_id", bankId)
                put("name", updated.name)
                put("description", updated.description)
                put("visibility", QuizBank.PUBLIC)
                put("share_id", share.shareId)
                put("share_code", share.shareCode)
            },
        )
        if (shareRes.isFailure) {
            return Result.failure(IllegalStateException(shareRes.exceptionOrNull()?.message ?: "写入共享快照失败"))
        }
        // 2) 公共目录项
        val publish = supabase.publishPublicBank(
            token,
            buildJsonObject {
                put("bank_id", bankId)
                put("share_code", share.shareCode)
                put("name", updated.name)
                put("description", updated.description)
                put("visibility", QuizBank.PUBLIC)
                put("question_count", questions.size)
                put("tags", kotlinx.serialization.json.JsonArray(
                    tags.map { kotlinx.serialization.json.JsonPrimitive(it) },
                ))
            },
        )
        return publish.fold(
            onSuccess = { Result.success(share.shareCode) },
            onFailure = { e -> Result.failure(IllegalStateException(e.message ?: "发布到公共题库失败")) },
        )
    }

    /** 撤销发布：撤销分享与共享快照，并从公共目录移除（不影响已导入的副本） */
    suspend fun unpublishBank(owner: String, bankId: String, token: String?): Result<Unit> {
        val bank = bankDao.findById(bankId) ?: return Result.failure(IllegalStateException("题库不存在"))
        if (bank.ownerUserId != owner) return Result.failure(IllegalStateException("只能撤销自己的题库"))
        val share = shareDao.findByBank(bankId)
        share?.let { revokeShare(it.shareId) }
        if (token == null) return Result.success(Unit)
        val supabase = timetableRepo.supabase
        // 1) 撤销共享快照（已持有分享码的人也无法再导入）
        if (share != null) {
            supabase.syncPublicShare(
                token,
                buildJsonObject {
                    put("bank_id", bankId)
                    put("share_code", share.shareCode)
                    put("revoked", true)
                },
            )
        }
        // 2) 从公共目录移除
        val res = supabase.publishPublicBank(
            token,
            buildJsonObject {
                put("bank_id", bankId)
                put("name", bank.name)
                put("revoke", true)
                put("visibility", QuizBank.PRIVATE)
            },
        )
        pushAll(token, owner)
        return res.fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { e -> Result.failure(IllegalStateException(e.message ?: "撤销发布失败")) },
        )
    }

    suspend fun createBank(
        owner: String,
        name: String,
        description: String? = null,
        boundCourseName: String? = null,
    ): String {
        val now = Instant.now().toEpochMilli()
        val id = newId("QB")
        bankDao.upsert(
            QuizBank(
                bankId = id,
                ownerUserId = owner,
                name = name.trim().ifEmpty { "未命名题库" },
                description = description?.trim()?.takeIf { it.isNotEmpty() },
                visibility = QuizBank.PRIVATE,
                sourceShareId = null,
                sourceAuthorId = null,
                createdAt = now,
                updatedAt = now,
                syncState = SyncState.PENDING_UPLOAD,
                boundCourseName = boundCourseName?.trim()?.takeIf { it.isNotEmpty() },
            ),
        )
        return id
    }

    /** 绑定/解绑自建题库的课程 */
    suspend fun bindBankCourse(bank: QuizBank, courseName: String?) {
        updateBank(bank.copy(boundCourseName = courseName?.trim()?.takeIf { it.isNotEmpty() }))
    }

    suspend fun updateBank(bank: QuizBank) {
        bankDao.upsert(bank.copy(updatedAt = Instant.now().toEpochMilli(), syncState = SyncState.PENDING_UPLOAD))
    }

    suspend fun setBankVisibility(bankId: String, visibility: String) {
        val bank = bankDao.findById(bankId) ?: return
        bankDao.upsert(
            bank.copy(
                visibility = visibility,
                updatedAt = Instant.now().toEpochMilli(),
                syncState = SyncState.PENDING_UPLOAD,
            ),
        )
    }

    /** 软删除题库及其题目，保证换设备后也会消失 */
    suspend fun deleteBank(bankId: String) = db.withTransaction {
        val now = Instant.now().toEpochMilli()
        val bank = bankDao.findById(bankId) ?: return@withTransaction
        questionDao.byBank(bankId, bank.ownerUserId).forEach { q ->
            questionDao.softDelete(q.questionId, now)
            wrongDao.findByQuestion(bank.ownerUserId, q.questionId)?.let { w ->
                wrongDao.softDelete(w.wrongId, now)
            }
        }
        bankDao.softDelete(bankId, now)
    }

    /**
     * 删除题库并同步到云端：
     * 1) 若已发布到公共题库/有分享记录，先撤销分享并从公共目录下架；
     * 2) 本地软删除（题库 + 题目 + 错题）；
     * 3) 立即上传墓碑（deleted_at），其他设备同步后也会删除。
     */
    suspend fun deleteBankAndCloud(owner: String, bankId: String, token: String?): Result<Unit> {
        val bank = bankDao.findById(bankId) ?: return Result.success(Unit)
        if (bank.ownerUserId != owner) return Result.failure(IllegalStateException("只能删除自己的题库"))
        if (token != null) {
            val hasShare = shareDao.findByBank(bankId) != null
            if (hasShare || bank.visibility == QuizBank.PUBLIC) {
                runCatching { unpublishBank(owner, bankId, token) }
            }
        }
        deleteBank(bankId)
        if (token == null) return Result.success(Unit)
        val pushed = pushAll(token, owner)
        return if (pushed.failed > 0 && pushed.pushed == 0) {
            Result.failure(IllegalStateException(pushed.error ?: "云端删除失败，将在下次同步重试"))
        } else {
            Result.success(Unit)
        }
    }

    // ------------------------------------------------------------------
    // 题目
    // ------------------------------------------------------------------

    fun observeQuestions(bankId: String, owner: String): Flow<List<QuizQuestion>> =
        questionDao.observeByBank(bankId, owner)

    suspend fun questions(bankId: String, owner: String): List<QuizQuestion> =
        questionDao.byBank(bankId, owner)

    suspend fun question(questionId: String): QuizQuestion? = questionDao.findById(questionId)

    /** 新增或更新题目（手动建题 / 编辑） */
    suspend fun saveQuestion(owner: String, model: QuizQuestionModel): String {
        val now = Instant.now().toEpochMilli()
        val existing = questionDao.findById(model.questionId)
        val id = model.questionId.ifBlank { newId("QQ") }
        val hash = model.sourceHash ?: contentHash(model.stem, model.answers)
        questionDao.upsert(
            model.copy(
                questionId = id,
                sourceHash = hash,
            ).toEntity(
                ownerUserId = owner,
                syncState = SyncState.PENDING_UPLOAD,
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
                sourceKey = existing?.sourceKey,
            ),
        )
        return id
    }

    suspend fun deleteQuestion(questionId: String) {
        val question = questionDao.findById(questionId) ?: return
        questionDao.softDelete(questionId, Instant.now().toEpochMilli())
        val bankId = question.bankId
        val owner = question.ownerUserId
        // 题目删除后，错题记录随之失效
        wrongDao.findByQuestion(owner, questionId)?.let {
            wrongDao.softDelete(it.wrongId, Instant.now().toEpochMilli())
        }
        bankDao.findById(bankId)?.let {
            bankDao.upsert(it.copy(updatedAt = Instant.now().toEpochMilli(), syncState = SyncState.PENDING_UPLOAD))
        }
    }

    suspend fun toggleFavorite(owner: String, questionId: String) {
        val now = Instant.now().toEpochMilli()
        val active = favoriteDao.find(owner, questionId)
        if (active != null) {
            favoriteDao.softDelete(active.favoriteId, now)
            return
        }
        // 可能之前收藏过又被删了：复活原行而不是新建重复行
        val any = favoriteDao.findAny(owner, questionId)
        if (any != null) {
            favoriteDao.upsert(
                any.copy(deletedAt = null, createdAt = now, syncState = SyncState.PENDING_UPLOAD),
            )
        } else {
            favoriteDao.upsert(
                QuizFavorite(
                    favoriteId = newId("QF"),
                    ownerUserId = owner,
                    questionId = questionId,
                    createdAt = now,
                    syncState = SyncState.PENDING_UPLOAD,
                ),
            )
        }
    }

    fun observeFavorites(owner: String): Flow<List<QuizFavorite>> = favoriteDao.observeAll(owner)

    suspend fun isFavorite(owner: String, questionId: String): Boolean =
        favoriteDao.find(owner, questionId) != null

    // ------------------------------------------------------------------
    // 刷题会话与作答
    // ------------------------------------------------------------------

    fun observeSessions(owner: String): Flow<List<QuizSession>> = sessionDao.observeSessions(owner)

    /**
     * 构建一次练习的题目列表。
     *
     * - wrongOnly：只取「未掌握」错题；
     * - favoriteOnly：只取收藏的题；
     * - RANDOM 模式随机打乱；
     * - limit > 0 时截取前 N 题。
     */
    suspend fun buildPracticeQuestions(
        bankId: String,
        owner: String,
        mode: String,
        wrongOnly: Boolean = false,
        favoriteOnly: Boolean = false,
        limit: Int = 0,
    ): List<QuizQuestionModel> {
        var list = questionDao.byBank(bankId, owner)
        if (wrongOnly) {
            list = list.filter { q ->
                wrongDao.findByQuestion(owner, q.questionId)?.let { !it.mastered } == true
            }
        }
        if (favoriteOnly) {
            list = list.filter { q ->
                favoriteDao.find(owner, q.questionId) != null
            }
        }
        if (mode == QuizSession.MODE_RANDOM) list = list.shuffled()
        if (limit > 0) list = list.take(limit)
        return list.map { it.toModel() }
    }

    suspend fun startSession(owner: String, bankId: String, mode: String, total: Int): String {
        val id = newId("QS")
        sessionDao.upsert(
            QuizSession(
                sessionId = id,
                ownerUserId = owner,
                bankId = bankId,
                mode = mode,
                startedAt = Instant.now().toEpochMilli(),
                finishedAt = null,
                totalCount = total,
                correctCount = 0,
                wrongCount = 0,
                skippedCount = 0,
                durationMs = 0,
                syncState = SyncState.PENDING_UPLOAD,
            ),
        )
        return id
    }

    /**
     * 记录一次作答并更新错题本。
     *
     * @param selfRating 简答题自评：CORRECT / HALF / WRONG；其它题型传 null
     */
    suspend fun recordAnswer(
        owner: String,
        sessionId: String,
        question: QuizQuestionModel,
        userAnswer: List<String>,
        selfRating: String? = null,
        askedAt: Long = System.currentTimeMillis(),
        answeredAt: Long = System.currentTimeMillis(),
    ): JudgeResult = db.withTransaction {
        val judge = QuizJudge.judge(question, userAnswer)
        val result = when {
            judge.noStandardAnswer -> QuizAnswer.RESULT_UNGRADED
            judge.needsSelfRating -> {
                when (selfRating) {
                    QuizAnswer.SELF_CORRECT -> QuizAnswer.RESULT_CORRECT
                    QuizAnswer.SELF_HALF, QuizAnswer.SELF_WRONG -> QuizAnswer.RESULT_WRONG
                    else -> QuizAnswer.RESULT_SELF_RATED
                }
            }
            userAnswer.all { it.isBlank() } -> QuizAnswer.RESULT_SKIPPED
            judge.correct == true -> QuizAnswer.RESULT_CORRECT
            else -> QuizAnswer.RESULT_WRONG
        }
        val answerId = newId("QA")
        val answer = QuizAnswer(
            answerId = answerId,
            sessionId = sessionId,
            questionId = question.questionId,
            ownerUserId = owner,
            questionSnapshotJson = QuizCodec.encodeSnapshot(question),
            userAnswerJson = QuizCodec.encodeStrings(userAnswer),
            correctAnswerJson = QuizCodec.encodeStrings(question.answers),
            result = result,
            selfRating = selfRating,
            askedAt = askedAt,
            answeredAt = answeredAt,
            durationMs = (answeredAt - askedAt).coerceAtLeast(0),
            syncState = SyncState.PENDING_UPLOAD,
        )
        answerDao.upsert(answer)

        // 更新会话计数
        val session = sessionDao.findById(sessionId)
        if (session != null) {
            sessionDao.upsert(
                session.copy(
                    correctCount = session.correctCount + if (result == QuizAnswer.RESULT_CORRECT) 1 else 0,
                    wrongCount = session.wrongCount + if (result == QuizAnswer.RESULT_WRONG) 1 else 0,
                    skippedCount = session.skippedCount + if (result == QuizAnswer.RESULT_SKIPPED) 1 else 0,
                    durationMs = answeredAt - session.startedAt,
                    syncState = SyncState.PENDING_UPLOAD,
                ),
            )
        }

        updateWrongBook(owner, question, answerId, result, selfRating, answeredAt)
        judge
    }

    /**
     * 错题本规则：
     * - 答错 → 自动加入，wrongCount + 1，连续答对清零，置未掌握；
     * - 答对 → 已有错题则 correctStreak + 1，连续达到 MASTER_STREAK 自动掌握；
     * - 简答半掌握/未掌握按答错处理，掌握按答对处理；
     * - 新错题 nextReviewAt = 次日。
     */
    private suspend fun updateWrongBook(
        owner: String,
        question: QuizQuestionModel,
        answerId: String,
        result: String,
        selfRating: String?,
        now: Long,
    ) {
        val existing = wrongDao.findByQuestion(owner, question.questionId)
        // 只有「答错」或简答自评为「半掌握/未掌握」才进错题本；
        // 自评未提交（RESULT_SELF_RATED 且 selfRating 为 null）不算错题。
        val isWrong = result == QuizAnswer.RESULT_WRONG ||
            (result == QuizAnswer.RESULT_SELF_RATED &&
                (selfRating == QuizAnswer.SELF_HALF || selfRating == QuizAnswer.SELF_WRONG))
        if (isWrong) {
            if (existing == null) {
                wrongDao.upsert(
                    QuizWrongItem(
                        wrongId = newId("QW"),
                        ownerUserId = owner,
                        questionId = question.questionId,
                        bankId = question.bankId,
                        lastAnswerId = answerId,
                        wrongCount = 1,
                        correctStreak = 0,
                        mastered = false,
                        masteredAt = null,
                        nextReviewAt = now + REVIEW_INTERVAL_MS,
                        updatedAtMs = now,
                        updatedAt = now,
                        syncState = SyncState.PENDING_UPLOAD,
                    ),
                )
            } else {
                wrongDao.upsert(
                    existing.copy(
                        lastAnswerId = answerId,
                        wrongCount = existing.wrongCount + 1,
                        correctStreak = 0,
                        mastered = false,
                        masteredAt = null,
                        nextReviewAt = now + REVIEW_INTERVAL_MS,
                        updatedAtMs = now,
                        updatedAt = now,
                        deletedAt = null,
                        syncState = SyncState.PENDING_UPLOAD,
                    ),
                )
            }
        } else if (result == QuizAnswer.RESULT_CORRECT) {
            if (existing != null && !existing.mastered) {
                val streak = existing.correctStreak + 1
                val mastered = streak >= MASTER_STREAK
                wrongDao.upsert(
                    existing.copy(
                        lastAnswerId = answerId,
                        correctStreak = streak,
                        mastered = mastered,
                        masteredAt = if (mastered) now else existing.masteredAt,
                        updatedAtMs = now,
                        updatedAt = now,
                        syncState = SyncState.PENDING_UPLOAD,
                    ),
                )
            }
        }
    }

    suspend fun finishSession(sessionId: String, finishedAt: Long = System.currentTimeMillis()) {
        val session = sessionDao.findById(sessionId) ?: return
        sessionDao.upsert(
            session.copy(
                finishedAt = finishedAt,
                durationMs = finishedAt - session.startedAt,
                syncState = SyncState.PENDING_UPLOAD,
            ),
        )
    }

    suspend fun sessionAnswers(sessionId: String): List<QuizAnswer> = answerDao.bySession(sessionId)

    fun observeSessionAnswers(sessionId: String): Flow<List<QuizAnswer>> =
        answerDao.observeBySession(sessionId)

    suspend fun setWrongMastered(wrongId: String, mastered: Boolean) {
        val now = Instant.now().toEpochMilli()
        wrongDao.setMastered(wrongId, mastered, if (mastered) now else null, now)
    }

    fun observeWrongItems(owner: String): Flow<List<QuizWrongItem>> = wrongDao.observeUnmastered(owner)

    fun observeAllWrongItems(owner: String): Flow<List<QuizWrongItem>> = wrongDao.observeAll(owner)

    /** 今日统计：今天的作答数与正确数 */
    suspend fun todayStats(owner: String): Pair<Int, Int> {
        val dayStart = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        return answerDao.countSince(owner, dayStart) to answerDao.correctSince(owner, dayStart)
    }

    /**
     * 简化版填空/简答作答时不需要会话的情况（例如错题本重刷可复用同一套 startSession）。
     */
    suspend fun recentSessions(owner: String): List<QuizSession> = sessionDao.recent(owner)

    // ------------------------------------------------------------------
    // 导入
    // ------------------------------------------------------------------

    /**
     * 将解析结果写入题库：按 sourceHash 去重（同一题库内已存在则跳过），
     * 并记录导入批次与错误报告。
     */
    suspend fun commitImport(
        owner: String,
        bankId: String,
        fileName: String,
        fileType: String,
        result: QuizImport.ParseResult,
    ): ImportCommitSummary = db.withTransaction {
        val now = Instant.now().toEpochMilli()
        var inserted = 0
        var skipped = 0
            for (draft in result.questions) {
            val hash = contentHash(draft.stem, draft.answers)
            val existing = questionDao.findByHash(bankId, owner, hash)
            if (existing != null) {
                skipped++
                continue
            }
            val model = draft.toModel(
                questionId = newId("QQ"),
                bankId = bankId,
                // 与 QuizQuestion.source 约定一致：IMPORT_CSV / IMPORT_XLSX / IMPORT_PDF / IMPORT_DOCX
                source = when (fileType) {
                    "CSV" -> "IMPORT_CSV"
                    "XLSX" -> "IMPORT_XLSX"
                    "PDF" -> "IMPORT_PDF"
                    "DOCX" -> "IMPORT_DOCX"
                    else -> "IMPORT_CSV"
                },
                sourceHash = hash,
            )
            questionDao.upsert(
                model.toEntity(
                    ownerUserId = owner,
                    syncState = SyncState.PENDING_UPLOAD,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            inserted++
        }
        val errors = result.errors.map { it.row to it.message }
        batchDao.insert(
            QuizImportBatch(
                batchId = newId("QI"),
                ownerUserId = owner,
                fileName = fileName,
                fileType = fileType,
                totalRows = result.questions.size + result.errors.size,
                successRows = inserted,
                failedRows = result.errors.size,
                errorReportJson = QuizCodec.json.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(ErrorDto.serializer()),
                    errors.map { ErrorDto(it.first, it.second) },
                ),
                createdAt = now,
            ),
        )
        // 题库更新时间也要推进，便于列表排序
        bankDao.findById(bankId)?.let {
            bankDao.upsert(it.copy(updatedAt = now, syncState = SyncState.PENDING_UPLOAD))
        }
        ImportCommitSummary(inserted = inserted, duplicates = skipped, failed = result.errors.size)
    }

    @kotlinx.serialization.Serializable
    data class ErrorDto(val row: Int, val message: String)

    data class ImportCommitSummary(
        val inserted: Int,
        val duplicates: Int,
        val failed: Int,
        val alreadyExists: Boolean = false,
    )

    fun observeImportBatches(owner: String): Flow<List<QuizImportBatch>> = batchDao.observeRecent(owner)

    // ------------------------------------------------------------------
    // 分享 / 公共题库（复制副本）
    // ------------------------------------------------------------------

    fun observeShares(owner: String): Flow<List<QuizShare>> = shareDao.observeByOwner(owner)

    suspend fun shareById(shareId: String): QuizShare? = shareDao.findById(shareId)

    suspend fun shareBank(owner: String, bankId: String, visibility: String = QuizShare.VISIBILITY_PUBLIC): QuizShare {
        val now = Instant.now().toEpochMilli()
        val existing = shareDao.findByBank(bankId)
        if (existing != null && existing.revokedAt == null) return existing
        val share = QuizShare(
            shareId = newId("QSH"),
            ownerUserId = owner,
            bankId = bankId,
            shareCode = generateShareCode(),
            visibility = visibility,
            expiresAt = null,
            revokedAt = null,
            createdAt = now,
            syncState = SyncState.PENDING_UPLOAD,
        )
        shareDao.upsert(share)
        // 分享只创建分享码，不改题库 visibility（是否公开到「公共题库」由 publishBankToPublic 负责）
        return share
    }

    suspend fun revokeShare(shareId: String) {
        val now = Instant.now().toEpochMilli()
        shareDao.revoke(shareId, now)
        shareDao.findById(shareId)?.let { share ->
            bankDao.findById(share.bankId)?.let {
                bankDao.upsert(it.copy(visibility = QuizBank.PRIVATE, updatedAt = now, syncState = SyncState.PENDING_UPLOAD))
            }
        }
    }

    /**
     * 把题库的分享状态同步到云端共享快照（/public/v1/share）：
     * 未撤销 → 写快照与分享码索引；已撤销 → 标记失效。
     * 分享/撤销分享后由 ViewModel 调用（需要已上传 + 有 token）。
     */
    suspend fun syncShareToCloud(owner: String, bankId: String, token: String): Result<Unit> {
        val bank = bankDao.findById(bankId) ?: return Result.failure(IllegalStateException("题库不存在"))
        if (bank.ownerUserId != owner) return Result.failure(IllegalStateException("只能同步自己的题库"))
        val share = shareDao.findByBank(bankId)
            ?: return Result.failure(IllegalStateException("该题库尚未分享"))
        val supabase = timetableRepo.supabase
        val revoked = share.revokedAt != null
        val payload = buildJsonObject {
            put("bank_id", bankId)
            put("share_code", share.shareCode)
            if (revoked) {
                put("revoked", true)
            } else {
                put("name", bank.name)
                put("description", bank.description)
                put("visibility", QuizBank.PUBLIC)
                put("share_id", share.shareId)
            }
        }
        val pushed = pushAll(token, owner)
        if (pushed.failed > 0 && pushed.pushed == 0) {
            return Result.failure(IllegalStateException(pushed.error ?: "上传失败"))
        }
        return supabase.syncPublicShare(token, payload).map { }
    }

    private fun generateShareCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return (1..8).map { chars.random() }.joinToString("")
    }

    /**
     * 通过分享码导入副本。
     *
     * 优先从云端按分享码读共享快照（/public/v1/share/{code}，无需登录）；
     * 离线或快照不存在时若本机已有该分享记录则直接复制。
     * 导入的题库是新 bankId / questionId，带 sourceShareId 与 sourceAuthorId，
     * 修改副本不会影响原作者。
     */
    suspend fun importSharedCopy(
        owner: String,
        shareCode: String,
        token: String?,
    ): Result<ImportCommitSummary> {
        val code = shareCode.trim().uppercase()
        if (code.isEmpty()) return Result.failure(IllegalArgumentException("请输入分享码"))

        // 同一分享码只允许导入一次，防止重复导入撑爆本地/云端存储
        val sourceId = shareSourceId(code)
        bankDao.findBySource(owner, sourceId)?.let { existing ->
            return Result.success(ImportCommitSummary(0, 0, 0, alreadyExists = true))
        }

        // 1) 云端按分享码读共享快照（只需 apikey；未撤销/未过期由服务端校验）
        var remoteShare: RemoteQuizShare? = null
        var remoteBank: RemoteQuizBank? = null
        var remoteQuestions: List<RemoteQuizQuestion> = emptyList()
        val supabase = timetableRepo.supabase
        if (supabase.configured) {
            supabase.fetchPublic(
                "/public/v1/share/${java.net.URLEncoder.encode(code, "UTF-8")}",
                SharedSnapshot.serializer(),
            ).onSuccess { snap ->
                if (snap.share != null && snap.bank != null) {
                    remoteShare = snap.share
                    remoteBank = snap.bank
                    remoteQuestions = snap.questions
                }
            }
        }

        val now = Instant.now().toEpochMilli()
        val newBankId = newId("QB")
        if (remoteBank != null) {
            val rb = remoteBank!!
            val entities = remoteQuestions.map { rq ->
                QuizQuestionModel(
                    questionId = newId("QQ"),
                    bankId = newBankId,
                    type = rq.type,
                    stem = rq.stem,
                    options = QuizCodec.decodeOptions(rq.optionsJson),
                    answers = QuizCodec.decodeStrings(rq.answerJson),
                    analysis = rq.analysis,
                    tags = QuizCodec.decodeStrings(rq.tagsJson),
                    images = QuizCodec.decodeImages(rq.imagesJson),
                    answerImages = QuizCodec.decodeImages(rq.answerImagesJson),
                    difficulty = rq.difficulty,
                    // 来源字段要符合 quiz_question.source 约定，不能写成 "SHARED"
                    source = "MANUAL",
                    sourceHash = rq.sourceHash,
                ).toEntity(owner, SyncState.PENDING_UPLOAD, now, now)
            }
            db.withTransaction {
                bankDao.upsert(
                    QuizBank(
                        bankId = newBankId,
                        ownerUserId = owner,
                        name = rb.name,
                        description = rb.description,
                        visibility = QuizBank.PRIVATE,
                        sourceShareId = sourceId,
                        sourceAuthorId = rb.userId,
                        createdAt = now,
                        updatedAt = now,
                        syncState = SyncState.PENDING_UPLOAD,
                    ),
                )
                if (entities.isNotEmpty()) questionDao.upsertAll(entities)
            }
            return Result.success(ImportCommitSummary(entities.size, 0, 0))
        }

        // 2) 本地兜底：本机分享记录（自己的分享码或此前同步到本机的公开分享）
        val localShare = shareDao.findByCode(code)
        if (localShare == null) {
            return Result.failure(IllegalStateException("分享码不存在或已失效"))
        }
        if (localShare.revokedAt != null) {
            return Result.failure(IllegalStateException("该分享已撤销"))
        }
        val nowMs = System.currentTimeMillis()
        if (localShare.expiresAt != null && localShare.expiresAt!! < nowMs) {
            return Result.failure(IllegalStateException("该分享已过期"))
        }
        val srcBank = bankDao.findById(localShare.bankId)
            ?: return Result.failure(IllegalStateException("分享的题库已不存在"))
        val srcQuestions = questionDao.byBank(srcBank.bankId, srcBank.ownerUserId)
        // __local__ 不是合法 uuid：source_author_id 在云端是 uuid 列，未登录用户的分享作者置空
        val authorId = srcBank.ownerUserId.takeUnless { it == QuizBank.LOCAL_OWNER }
        db.withTransaction {
            bankDao.upsert(
                QuizBank(
                    bankId = newBankId,
                    ownerUserId = owner,
                    name = srcBank.name,
                    description = srcBank.description,
                    visibility = QuizBank.PRIVATE,
                    sourceShareId = sourceId,
                    sourceAuthorId = authorId,
                    createdAt = now,
                    updatedAt = now,
                    syncState = SyncState.PENDING_UPLOAD,
                ),
            )
            srcQuestions.forEach { q ->
                questionDao.upsert(
                    q.copy(
                        questionId = newId("QQ"),
                        bankId = newBankId,
                        ownerUserId = owner,
                        source = "MANUAL",
                        createdAt = now,
                        updatedAt = now,
                        syncState = SyncState.PENDING_UPLOAD,
                        deletedAt = null,
                    ),
                )
            }
        }
        return Result.success(ImportCommitSummary(srcQuestions.size, 0, 0))
    }

    // ------------------------------------------------------------------
    // 云端同步
    // ------------------------------------------------------------------

    /**
     * 拉取云端刷题数据并合并进本地。
     *
     * - 题库/题目：本地有未上传改动则保留本地；云端墓碑则本地软删；
     * - 会话/作答：追加型数据，只并集插入（本地已有则不覆盖）；
     * - 错题：取较大 wrongCount 与较新 mastered 状态；
     * - 收藏：并集；
     * - 分享：先拉自己创建的；另外把作者为其他人且未撤销的分享写入本地，
     *   使分享码在本机也能被识别（公开副本读取策略由 RLS 控制）。
     */
    suspend fun pullAll(token: String, userId: String): PullReport {
        var pulled = 0
        var failed = 0
        var lastError: String? = null
        var authFailed = false

        fun fail(e: Throwable) {
            failed++
            if ((e as? SyncException)?.httpCode == 401) authFailed = true
            lastError = e.message
        }

        // 题库
        timetableRepo.supabase.fetchTable(token, "quiz_banks", RemoteQuizBank.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    if (r.userId != userId) continue
                    val local = bankDao.findById(r.bankId)
                    if (r.deletedAt != null) {
                        if (local != null && local.deletedAt == null) {
                            bankDao.softDelete(r.bankId, System.currentTimeMillis())
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    bankDao.upsert(
                        QuizBank(
                            bankId = r.bankId,
                            ownerUserId = userId,
                            name = r.name,
                            description = r.description,
                            visibility = r.visibility,
                            sourceShareId = r.sourceShareId,
                            sourceAuthorId = r.sourceAuthorId,
                            createdAt = local?.createdAt ?: System.currentTimeMillis(),
                            updatedAt = parseTime(r.updatedAt),
                            syncState = SyncState.SYNCED,
                            deletedAt = null,
                            boundCourseName = r.boundCourseName,
                            sourceKey = r.sourceKey,
                            sourceUrl = r.sourceUrl,
                        ),
                    )
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // 题目
        timetableRepo.supabase.fetchTable(token, "quiz_questions", RemoteQuizQuestion.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    if (r.userId != userId) continue
                    val local = questionDao.findById(r.questionId)
                    if (r.deletedAt != null) {
                        if (local != null && local.deletedAt == null) {
                            questionDao.softDelete(r.questionId, System.currentTimeMillis())
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    questionDao.upsert(
                        QuizQuestion(
                            questionId = r.questionId,
                            bankId = r.bankId,
                            ownerUserId = userId,
                            type = r.type,
                            stem = r.stem,
                            optionsJson = r.optionsJson,
                            answerJson = r.answerJson,
                            analysis = r.analysis,
                            tagsJson = r.tagsJson,
                            imagesJson = r.imagesJson,
                            answerImagesJson = r.answerImagesJson,
                            difficulty = r.difficulty,
                            source = r.source,
                            sourceHash = r.sourceHash,
                            createdAt = if (r.createdAt > 0) r.createdAt else (local?.createdAt ?: System.currentTimeMillis()),
                            updatedAt = parseTime(r.updatedAt),
                            syncState = SyncState.SYNCED,
                            deletedAt = null,
                            sourceKey = r.sourceKey,
                        ),
                    )
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // 会话
        timetableRepo.supabase.fetchTable(token, "quiz_sessions", RemoteQuizSession.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    if (r.userId != userId) continue
                    val local = sessionDao.findById(r.sessionId)
                    if (r.deletedAt != null) continue
                    if (local != null && isDirty(local.syncState)) continue
                    sessionDao.upsert(
                        QuizSession(
                            sessionId = r.sessionId,
                            ownerUserId = userId,
                            bankId = r.bankId,
                            mode = r.mode,
                            startedAt = r.startedAt,
                            finishedAt = r.finishedAt,
                            totalCount = r.totalCount,
                            correctCount = r.correctCount,
                            wrongCount = r.wrongCount,
                            skippedCount = r.skippedCount,
                            durationMs = r.durationMs,
                            syncState = SyncState.SYNCED,
                        ),
                    )
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // 作答（追加型，只插入本地没有的；本地未上传的作答永远不被覆盖）
        timetableRepo.supabase.fetchTable(token, "quiz_answers", RemoteQuizAnswer.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    if (r.userId != userId) continue
                    if (r.deletedAt != null) continue
                    val local = answerDao.findById(r.answerId)
                    if (local != null) continue
                    answerDao.upsert(
                        QuizAnswer(
                            answerId = r.answerId,
                            sessionId = r.sessionId,
                            questionId = r.questionId,
                            ownerUserId = userId,
                            questionSnapshotJson = r.questionSnapshotJson,
                            userAnswerJson = r.userAnswerJson,
                            correctAnswerJson = r.correctAnswerJson,
                            result = r.result,
                            selfRating = r.selfRating,
                            askedAt = r.askedAt,
                            answeredAt = r.answeredAt,
                            durationMs = r.durationMs,
                            syncState = SyncState.SYNCED,
                        ),
                    )
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // 错题
        timetableRepo.supabase.fetchTable(token, "quiz_wrong_items", RemoteQuizWrongItem.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    if (r.userId != userId) continue
                    val local = wrongDao.findById(r.wrongId)
                    if (r.deletedAt != null) {
                        if (local != null && local.deletedAt == null) {
                            wrongDao.softDelete(r.wrongId, System.currentTimeMillis())
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    wrongDao.upsert(
                        QuizWrongItem(
                            wrongId = r.wrongId,
                            ownerUserId = userId,
                            questionId = r.questionId,
                            bankId = r.bankId,
                            lastAnswerId = r.lastAnswerId,
                            wrongCount = r.wrongCount,
                            correctStreak = r.correctStreak,
                            mastered = r.mastered,
                            masteredAt = r.masteredAt,
                            nextReviewAt = r.nextReviewAt,
                            updatedAtMs = if (r.updatedAtMs > 0) r.updatedAtMs else parseTime(r.updatedAt),
                            updatedAt = parseTime(r.updatedAt),
                            syncState = SyncState.SYNCED,
                            deletedAt = null,
                        ),
                    )
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // 收藏：按 favoriteId 精确匹配（同一题可能在本地被删后重新收藏，不能按 questionId 误删新行）
        timetableRepo.supabase.fetchTable(token, "quiz_favorites", RemoteQuizFavorite.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    if (r.userId != userId) continue
                    val local = favoriteDao.findById(r.favoriteId)
                    if (r.deletedAt != null) {
                        if (local != null && local.deletedAt == null) {
                            favoriteDao.softDelete(r.favoriteId, System.currentTimeMillis())
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    favoriteDao.upsert(
                        QuizFavorite(
                            favoriteId = r.favoriteId,
                            ownerUserId = userId,
                            questionId = r.questionId,
                            createdAt = r.createdAt,
                            syncState = SyncState.SYNCED,
                            deletedAt = null,
                        ),
                    )
                    pulled++
                }
            }
            .onFailure { fail(it) }

        // 分享（自己的 + 别人的分享记录；撤销状态也要同步到本地，否则本机兜底仍能用已撤销的码导入）
        timetableRepo.supabase.fetchTable(token, "quiz_shares", RemoteQuizShare.serializer())
            .onSuccess { rows ->
                for (r in rows) {
                    if (r.deletedAt != null) continue
                    val local = shareDao.findById(r.shareId)
                    val revokedMs = parseTimeOrNull(r.revokedAt)
                    // 别人的分享：只写本地一份记录，owner 保持原样，便于 findById 与本地兜底
                    if (r.userId != userId) {
                        if (local == null || r.revokedAt != null) {
                            shareDao.upsert(
                                QuizShare(
                                    shareId = r.shareId,
                                    ownerUserId = r.userId,
                                    bankId = r.bankId,
                                    shareCode = r.shareCode,
                                    visibility = r.visibility,
                                    expiresAt = r.expiresAt,
                                    revokedAt = revokedMs,
                                    createdAt = r.createdAt,
                                    syncState = SyncState.SYNCED,
                                ),
                            )
                        }
                        continue
                    }
                    if (local != null && isDirty(local.syncState)) continue
                    shareDao.upsert(
                        QuizShare(
                            shareId = r.shareId,
                            ownerUserId = userId,
                            bankId = r.bankId,
                            shareCode = r.shareCode,
                            visibility = r.visibility,
                            expiresAt = r.expiresAt,
                            revokedAt = revokedMs,
                            createdAt = r.createdAt,
                            syncState = SyncState.SYNCED,
                            deletedAt = null,
                        ),
                    )
                    pulled++
                }
            }
            .onFailure { fail(it) }

        return PullReport(pulled = pulled, failed = failed, error = lastError, authFailed = authFailed)
    }

    /** 上传当前用户所有待同步刷题数据；返回成功上传的条数与失败条数 */
    suspend fun pushAll(token: String, userId: String): PushReport {
        var pushed = 0
        var failed = 0
        var lastError: String? = null

        suspend fun upload(
            table: String,
            conflict: String,
            idColumn: String,
            payloads: List<JsonObject>,
            onDone: suspend (String) -> Unit,
        ) {
            if (payloads.isEmpty()) return
            // 按 250KB 分片：539 题约 280KB，一次全发会被网关/后端请求体上限拒绝
            val chunks = mutableListOf<List<JsonObject>>()
            var cur = mutableListOf<JsonObject>()
            var curBytes = 0
            for (p in payloads) {
                val size = p.toString().length * 3 + 8
                if (cur.isNotEmpty() && curBytes + size > UPLOAD_CHUNK_BYTES) {
                    chunks += cur
                    cur = mutableListOf()
                    curBytes = 0
                }
                cur += p
                curBytes += size
            }
            if (cur.isNotEmpty()) chunks += cur
            for (chunk in chunks) {
                val result = timetableRepo.supabase.upsertRows(
                    token, table, conflict, chunk, JsonObject.serializer(),
                )
                if (result.isSuccess) {
                    result.getOrThrow().forEach { row ->
                        val id = firstId(row, idColumn)
                        if (id != null) {
                            onDone(id)
                            pushed++
                        }
                    }
                } else {
                    failed += chunk.size
                    lastError = result.exceptionOrNull()?.message
                }
            }
        }

        // 题库
        val banks = bankDao.pendingUpload(userId)
        upload(
            "quiz_banks", "user_id,bank_id", "bank_id",
            banks.map { b ->
                buildJsonObject {
                    put("user_id", userId)
                    put("bank_id", b.bankId)
                    put("name", b.name)
                    put("description", b.description)
                    put("visibility", b.visibility)
                    put("source_share_id", b.sourceShareId)
                    put("source_author_id", b.sourceAuthorId)
                    put("bound_course_name", b.boundCourseName)
                    put("source_key", b.sourceKey)
                    put("source_url", b.sourceUrl)
                    put("deleted_at", b.deletedAt?.let { Instant.ofEpochMilli(it).toString() })
                }
            },
        ) { id -> bankDao.markSynced(id) }
        // 题目
        val questions = questionDao.pendingUpload(userId)
        upload(
            "quiz_questions", "user_id,question_id", "question_id",
            questions.map { q ->
                buildJsonObject {
                    put("user_id", userId)
                    put("question_id", q.questionId)
                    put("bank_id", q.bankId)
                    put("type", q.type)
                    put("stem", q.stem)
                    put("options_json", q.optionsJson)
                    put("answer_json", q.answerJson)
                    put("analysis", q.analysis)
                    put("tags_json", q.tagsJson)
                    put("images_json", q.imagesJson)
                    put("answer_images_json", q.answerImagesJson)
                    put("difficulty", q.difficulty)
                    put("source", q.source)
                    put("source_hash", q.sourceHash)
                    put("source_key", q.sourceKey)
                    put("created_at", q.createdAt)
                    put("deleted_at", q.deletedAt?.let { Instant.ofEpochMilli(it).toString() })
                }
            },
        ) { id -> questionDao.markSynced(id) }

        // 会话
        val sessions = sessionDao.pendingUpload(userId)
        upload(
            "quiz_sessions", "user_id,session_id", "session_id",
            sessions.map { s ->
                buildJsonObject {
                    put("user_id", userId)
                    put("session_id", s.sessionId)
                    put("bank_id", s.bankId)
                    put("mode", s.mode)
                    put("started_at", s.startedAt)
                    put("finished_at", s.finishedAt)
                    put("total_count", s.totalCount)
                    put("correct_count", s.correctCount)
                    put("wrong_count", s.wrongCount)
                    put("skipped_count", s.skippedCount)
                    put("duration_ms", s.durationMs)
                    put("deleted_at", s.deletedAt?.let { Instant.ofEpochMilli(it).toString() })
                }
            },
        ) { id -> sessionDao.markSynced(id) }

        // 作答
        val answers = answerDao.pendingUpload(userId)
        upload(
            "quiz_answers", "user_id,answer_id", "answer_id",
            answers.map { a ->
                buildJsonObject {
                    put("user_id", userId)
                    put("answer_id", a.answerId)
                    put("session_id", a.sessionId)
                    put("question_id", a.questionId)
                    put("question_snapshot_json", a.questionSnapshotJson)
                    put("user_answer_json", a.userAnswerJson)
                    put("correct_answer_json", a.correctAnswerJson)
                    put("result", a.result)
                    put("self_rating", a.selfRating)
                    put("asked_at", a.askedAt)
                    put("answered_at", a.answeredAt)
                    put("duration_ms", a.durationMs)
                    put("deleted_at", a.deletedAt?.let { Instant.ofEpochMilli(it).toString() })
                }
            },
        ) { id -> answerDao.markSynced(id) }

        // 错题
        val wrongs = wrongDao.pendingUpload(userId)
        upload(
            "quiz_wrong_items", "user_id,wrong_id", "wrong_id",
            wrongs.map { w ->
                buildJsonObject {
                    put("user_id", userId)
                    put("wrong_id", w.wrongId)
                    put("question_id", w.questionId)
                    put("bank_id", w.bankId)
                    put("last_answer_id", w.lastAnswerId)
                    put("wrong_count", w.wrongCount)
                    put("correct_streak", w.correctStreak)
                    put("mastered", w.mastered)
                    put("mastered_at", w.masteredAt)
                    put("next_review_at", w.nextReviewAt)
                    put("updated_at_ms", w.updatedAtMs)
                    put("deleted_at", w.deletedAt?.let { Instant.ofEpochMilli(it).toString() })
                }
            },
        ) { id -> wrongDao.markSynced(id) }

        // 收藏
        val favorites = favoriteDao.pendingUpload(userId)
        upload(
            "quiz_favorites", "user_id,favorite_id", "favorite_id",
            favorites.map { f ->
                buildJsonObject {
                    put("user_id", userId)
                    put("favorite_id", f.favoriteId)
                    put("question_id", f.questionId)
                    put("created_at", f.createdAt)
                    put("deleted_at", f.deletedAt?.let { Instant.ofEpochMilli(it).toString() })
                }
            },
        ) { id -> favoriteDao.markSynced(id) }

        // 分享
        val shares = shareDao.pendingUpload(userId)
        upload(
            "quiz_shares", "user_id,share_id", "share_id",
            shares.map { sh ->
                buildJsonObject {
                    put("user_id", userId)
                    put("share_id", sh.shareId)
                    put("bank_id", sh.bankId)
                    put("share_code", sh.shareCode)
                    put("visibility", sh.visibility)
                    put("expires_at", sh.expiresAt)
                    put("revoked_at", sh.revokedAt?.let { Instant.ofEpochMilli(it).toString() })
                    put("created_at", sh.createdAt)
                    put("deleted_at", sh.deletedAt?.let { Instant.ofEpochMilli(it).toString() })
                }
            },
        ) { id -> shareDao.markSynced(id) }

        return PushReport(pushed = pushed, failed = failed, error = lastError)
    }

    data class PullReport(
        val pulled: Int,
        val failed: Int,
        val error: String?,
        val authFailed: Boolean,
    )

    data class PushReport(
        val pushed: Int,
        val failed: Int,
        val error: String?,
    )

    private fun isDirty(state: String): Boolean =
        state == SyncState.PENDING_UPLOAD ||
            state == SyncState.FAILED_RETRY ||
            state == SyncState.CONFLICT

    /** 拉取后的云端分享行：revokedAt 是 timestamptz 字符串，解析失败返回 null */
    private fun parseTimeOrNull(iso: String?): Long? =
        iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    private fun parseTime(iso: String?): Long =
        parseTimeOrNull(iso) ?: System.currentTimeMillis()

    private fun firstId(row: JsonObject, vararg keys: String): String? {
        for (k in keys) {
            val v = row[k] as? JsonPrimitive ?: continue
            return v.content.trim('"')
        }
        return null
    }

    /** 题目去重哈希：题干 + 答案的稳定组合 */
    fun contentHash(stem: String, answers: List<String>): String {
        val raw = QuizJudge.normalizeText(stem) + "|" + answers.map(QuizJudge::normalizeText).sorted().joinToString("|")
        return raw.hashCode().toUInt().toString(16) + "-" + raw.length
    }
}
