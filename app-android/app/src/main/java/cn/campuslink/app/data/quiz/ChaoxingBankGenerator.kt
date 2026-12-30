package cn.campuslink.app.data.quiz

import androidx.room.withTransaction
import cn.campuslink.app.data.SyncState
import cn.campuslink.app.data.chaoxing.ChaoxingClient
import cn.campuslink.app.data.chaoxing.ChaoxingException
import cn.campuslink.app.data.chaoxing.ChaoxingQuestion
import cn.campuslink.app.data.local.CampusLinkDatabase
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.local.QuizBank
import cn.campuslink.app.data.local.QuizQuestion
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.util.Base64

/** 生成进度阶段 */
enum class GenerateStage { FETCH, IMAGES, COMMIT, DONE }

/**
 * 生成进度（给进度条用）。
 * [total] <= 0 表示总量未知（不确定进度条）；否则按 current/total 显示确定进度。
 */
data class GenerateProgress(
    val stage: GenerateStage,
    val message: String,
    val current: Int = 0,
    val total: Int = 0,
    /** 批次里的第几个任务（从 1 开始）与总任务数，用于多选批量生成 */
    val taskIndex: Int = 1,
    val taskTotal: Int = 1,
) {
    val fraction: Float
        get() = if (total <= 0) 0f else (current.toFloat() / total).coerceIn(0f, 1f)
}

/** 单个作业/考试生成题库的结果 */
data class GenerateResult(
    val bankId: String,
    val bankName: String,
    val isNewBank: Boolean,
    val inserted: Int,
    val updated: Int,
    val unchanged: Int,
    val removed: Int,
    val noAnswerCount: Int,
    val total: Int,
    val imagesFailed: Int = 0,
)

/**
 * 学习通作业/考试 → 本地题库 生成器。
 *
 * ## 本地进行、不依赖云端
 *
 * 全程只读写本机 Room：抓页面用本机保存的学习通 cookie，配图下载后以 data URL
 * 存进题目行，不经过任何自有服务器。未登录 App 账号（owner = `__local__`）也能用；
 * 登录后只是多一步可选的云同步。
 *
 * ## 增量更新
 *
 * 同一作业/考试再次生成时，按 [ChaoxingBankMapper.bankSourceKey] 找到已有题库，
 * 按题目来源标识做「新增 / 更新 / 跳过 / 软删」，不会重复建库或重复加题；
 * 题目主键是来源标识的 SHA-256，重复同步后错题本与续刷进度仍能对上。
 */
class ChaoxingBankGenerator(
    private val db: CampusLinkDatabase,
    private val repo: QuizRepository,
    private val client: ChaoxingClient,
) {
    private val bankDao = db.quizBankDao()
    private val questionDao = db.quizQuestionDao()
    private val wrongDao = db.quizWrongDao()
    private val favoriteDao = db.quizFavoriteDao()

    /** 单题最多下载几张配图、单次生成最多下载多少张，避免拖慢整体 */
    private val maxImagesPerQuestion = 4
    private val maxImagesPerTask = 24

    /**
     * 生成或更新一条作业/考试的题库。
     *
     * 失败时返回 [Result.failure]，异常是 [ChaoxingException]（`expired = true` 表示登录过期）。
     */
    suspend fun generate(
        owner: String,
        task: ChaoxingTask,
        taskIndex: Int = 1,
        taskTotal: Int = 1,
        onProgress: (GenerateProgress) -> Unit = {},
    ): Result<GenerateResult> {
        try {
            onProgress(GenerateProgress(GenerateStage.FETCH, "正在读取「${task.title}」…", taskIndex = taskIndex, taskTotal = taskTotal))
            val url = task.detailUrl?.takeIf { it.isNotBlank() }
                ?: return Result.failure(ChaoxingException("这条任务没有详情链接，无法读取题目", expired = false))
            val page = client.fetchWorkDetail(url).getOrElse { e ->
                return Result.failure(
                    if (e is ChaoxingException) e else ChaoxingException(e.message ?: "读取题目失败", expired = false),
                )
            }
            val questions = page.detail.questions
            if (questions.isEmpty()) {
                return Result.failure(ChaoxingException("没有读取到题目", expired = false))
            }

            // 1) 下载配图（先统计总量，进度条按张推进）
            val imageJobs = buildImageJobs(questions)
            val downloaded = mutableMapOf<String, String>()
            var imagesFailed = 0
            if (imageJobs.isNotEmpty()) {
                var done = 0
                onProgress(
                    GenerateProgress(
                        GenerateStage.IMAGES,
                        "正在下载配图 0/${imageJobs.size}",
                        current = 0,
                        total = imageJobs.size,
                        taskIndex = taskIndex,
                        taskTotal = taskTotal,
                    ),
                )
                for (imgUrl in imageJobs) {
                    if (downloaded.containsKey(imgUrl)) continue
                    // 不能用 runCatching：它会把 CancellationException 当成普通失败吞掉，
                    // 用户取消后还会继续把剩下的配图跑完。取消必须原样抛出。
                    val dataUrl = try {
                        downloadAsDataUrl(imgUrl)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (dataUrl != null) {
                        downloaded[imgUrl] = dataUrl
                    } else {
                        imagesFailed++
                    }
                    done++
                    onProgress(
                        GenerateProgress(
                            GenerateStage.IMAGES,
                            "正在下载配图 $done/${imageJobs.size}",
                            current = done,
                            total = imageJobs.size,
                            taskIndex = taskIndex,
                            taskTotal = taskTotal,
                        ),
                    )
                }
            }

            // 2) 映射为题库模型
            onProgress(
                GenerateProgress(
                    GenerateStage.COMMIT,
                    "正在写入题库（${questions.size} 题）…",
                    current = 0,
                    total = questions.size,
                    taskIndex = taskIndex,
                    taskTotal = taskTotal,
                ),
            )
            val bankKey = ChaoxingBankMapper.bankSourceKey(task)
            val bankId = ChaoxingBankMapper.bankId(owner, bankKey)
            val generated = questions.mapIndexed { index, q ->
                val sourceKey = ChaoxingBankMapper.questionSourceKey(bankKey, q, index)
                val qid = ChaoxingBankMapper.questionId(sourceKey, owner)
                val stemImages = q.stemImageUrls.mapNotNull { downloaded[it] }.take(8)
                val answerImages = q.answerImageUrls.mapNotNull { downloaded[it] }.take(8)
                GeneratedQuestion(
                    sourceKey = sourceKey,
                    model = ChaoxingBankMapper.toModel(
                        questionId = qid,
                        bankId = bankId,
                        sourceKey = sourceKey,
                        q = q,
                        images = stemImages,
                        answerImages = answerImages,
                    ),
                )
            }

            // 3) 计算增量计划并落库
            val now = Instant.now().toEpochMilli()
            val existingBank = bankDao.findBySourceKey(owner, bankKey)
                ?: bankDao.findById(bankId)?.takeIf { it.ownerUserId == owner && it.deletedAt == null && it.sourceKey == bankKey }
            val existingQuestions: List<QuizQuestion> = if (existingBank != null) {
                questionDao.allByBankIncludingDeleted(existingBank.bankId, owner).filter { !it.sourceKey.isNullOrBlank() }
            } else {
                emptyList()
            }
            // 保护：已有题库的题目骤减（链接过期/页面只返回残片）时拒绝同步，避免把旧题批量软删
            val existingLiveChaoxing = existingQuestions.count {
                it.deletedAt == null && it.source == QuizQuestion.SOURCE_CHAOXING
            }
            if (ChaoxingBankSyncPlan.looksLikeAbnormalDrop(existingLiveChaoxing, generated.size)) {
                return Result.failure(
                    ChaoxingException(
                        "这次只读取到 ${generated.size} 题，而题库里已有 $existingLiveChaoxing 题；" +
                            "为避免误删已取消同步，请刷新待办后再试",
                        expired = false,
                    ),
                )
            }
            // 已有题按旧主键对齐：若历史数据主键不同，按 sourceKey 复用旧主键（由 plan 的 updates 处理）
            val plan = ChaoxingBankSyncPlan.plan(existingQuestions, generated, owner)
            val isNew = existingBank == null
            val description = buildDescription(task, page.detail.title, questions.size)
            val bank = if (existingBank != null) {
                val oldDesc = existingBank.description?.takeIf { it.isNotBlank() }
                existingBank.copy(
                    name = existingBank.name,
                    // 自动生成的描述（「由学习通…共 N 题」）每次同步刷新题数；用户自己改过的描述保留
                    description = if (oldDesc == null || oldDesc.startsWith("由学习通")) description else oldDesc,
                    boundCourseName = existingBank.boundCourseName?.takeIf { it.isNotBlank() } ?: task.courseName,
                    sourceUrl = task.detailUrl ?: existingBank.sourceUrl,
                    updatedAt = now,
                    syncState = SyncState.PENDING_UPLOAD,
                )
            } else {
                QuizBank(
                    bankId = bankId,
                    ownerUserId = owner,
                    name = "学习通 · ${task.title}",
                    description = description,
                    visibility = QuizBank.PRIVATE,
                    sourceShareId = null,
                    sourceAuthorId = null,
                    createdAt = now,
                    updatedAt = now,
                    syncState = SyncState.PENDING_UPLOAD,
                    boundCourseName = task.courseName.takeIf { it.isNotBlank() },
                    sourceKey = bankKey,
                    sourceUrl = task.detailUrl,
                )
            }

            val incomingByKey = generated.associateBy { it.sourceKey }
            val oldQuestionIdBySourceKey = existingQuestions.associate { (it.sourceKey ?: "") to it.questionId }
            db.withTransaction {
                bankDao.upsert(bank)
                // 新增：确定性主键 + 来源标识
                plan.inserts.forEach { (sourceKey, _) ->
                    val g = incomingByKey[sourceKey] ?: return@forEach
                    questionDao.upsert(
                        g.model.copy(questionId = g.model.questionId, bankId = bank.bankId).toEntity(
                            ownerUserId = owner,
                            syncState = SyncState.PENDING_UPLOAD,
                            createdAt = now,
                            updatedAt = now,
                            sourceKey = sourceKey,
                        ),
                    )
                }
                // 更新 / 恢复：保留旧主键与创建时间
                plan.updates.forEach { (old, g) ->
                    questionDao.upsert(
                        g.model.copy(questionId = old.questionId, bankId = old.bankId).toEntity(
                            ownerUserId = owner,
                            syncState = SyncState.PENDING_UPLOAD,
                            createdAt = old.createdAt,
                            updatedAt = now,
                            sourceKey = g.sourceKey,
                        ),
                    )
                }
                // 来源里已消失的题：软删（保留墓碑，云端可同步删除）
                plan.removals.forEach { q -> questionDao.softDelete(q.questionId, now) }
            }
            // 主键迁移（事务外逐条处理，避免与上面的批量写入互相影响）：
            // 历史数据或规则调整前的题目主键与确定性主键不同时，把错题本、收藏里的引用
            // 改到新主键并软删旧行，避免用户进度对不上。
            for ((sourceKey, oldId) in oldQuestionIdBySourceKey) {
                if (sourceKey.isEmpty()) continue
                val deterministicId = ChaoxingBankMapper.questionId(sourceKey, owner)
                if (oldId == deterministicId) continue
                val newQuestion = questionDao.findById(deterministicId)?.takeIf { it.ownerUserId == owner } ?: continue
                val oldQuestion = questionDao.findById(oldId) ?: continue
                if (oldQuestion.bankId != bank.bankId) continue
                if (oldQuestion.deletedAt == null) questionDao.softDelete(oldId, now)
                wrongDao.byBank(owner, bank.bankId)
                    .filter { it.questionId == oldId }
                    .forEach { w -> wrongDao.reassignQuestionRevive(w.wrongId, newQuestion.questionId, now) }
                favoriteDao.allByQuestions(owner, listOf(oldId))
                    .forEach { f -> favoriteDao.reassignQuestion(f.favoriteId, newQuestion.questionId) }
            }
            // 落库后通知刷新（题数、错题映射）
            // 没有任何可展示答案（文字答案为空且没有答案配图）的题才算「暂无标准答案」
            val noAnswer = generated.count { it.model.hasNoStandardAnswer }
            onProgress(
                GenerateProgress(
                    GenerateStage.DONE,
                    "已生成 ${generated.size} 题",
                    current = 1,
                    total = 1,
                    taskIndex = taskIndex,
                    taskTotal = taskTotal,
                ),
            )
            return Result.success(
                GenerateResult(
                    bankId = bank.bankId,
                    bankName = bank.name,
                    isNewBank = isNew,
                    inserted = plan.inserts.size,
                    updated = plan.updates.size,
                    unchanged = plan.unchanged,
                    removed = plan.removals.size,
                    noAnswerCount = noAnswer,
                    total = generated.size,
                    imagesFailed = imagesFailed,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: ChaoxingException) {
            return Result.failure(e)
        } catch (e: Exception) {
            return Result.failure(ChaoxingException("生成失败：${e.message ?: "未知错误"}", expired = false))
        }
    }

    /**
     * 对已生成的题库执行「同步更新」：用保存的来源链接重新抓取并增量合并。
     */
    suspend fun regenerate(
        owner: String,
        bank: QuizBank,
        taskIndex: Int = 1,
        taskTotal: Int = 1,
        onProgress: (GenerateProgress) -> Unit = {},
    ): Result<GenerateResult> {
        val url = bank.sourceUrl
        val key = bank.sourceKey
        if (url.isNullOrBlank() || key.isNullOrBlank()) {
            return Result.failure(ChaoxingException("这个题库不是从学习通生成的，无法同步更新", expired = false))
        }
        val parts = key.split(":")
        val task = ChaoxingTask(
            taskId = key,
            courseId = parts.getOrNull(1).orEmpty(),
            courseName = bank.boundCourseName.orEmpty(),
            kind = parts.getOrNull(2)?.takeIf { it == ChaoxingTask.KIND_EXAM } ?: ChaoxingTask.KIND_HOMEWORK,
            title = bank.name.removePrefix("学习通 · "),
            statusRaw = "",
            pending = false,
            deadline = null,
            deadlineRaw = null,
            detailUrl = url,
            fetchedAt = 0L,
        )
        return generate(owner, task, taskIndex, taskTotal, onProgress)
    }

    private fun buildImageJobs(questions: List<ChaoxingQuestion>): List<String> {
        val out = mutableListOf<String>()
        for (q in questions) {
            val stem = q.stemImageUrls.take(maxImagesPerQuestion)
            val answer = q.answerImageUrls.take(maxImagesPerQuestion)
            for (u in stem + answer) {
                if (u !in out) out += u
                if (out.size >= maxImagesPerTask) return out
            }
        }
        return out
    }

    private suspend fun downloadAsDataUrl(url: String): String? {
        val bytes = client.fetchImage(url) ?: return null
        val mime = when {
            bytes.size >= 4 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() -> "image/png"
            bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "image/jpeg"
            bytes.size >= 4 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() -> "image/gif"
            bytes.size >= 12 && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() -> "image/webp"
            else -> "image/png"
        }
        val b64 = Base64.getEncoder().encodeToString(bytes)
        return "data:$mime;base64,$b64"
    }

    private fun buildDescription(task: ChaoxingTask, pageTitle: String?, count: Int): String {
        val kindLabel = if (task.kind == ChaoxingTask.KIND_EXAM) "考试" else "作业"
        val title = pageTitle?.takeIf { it.isNotBlank() && it != "作业详情" && it != "作业作答" } ?: task.title
        return "由学习通$kindLabel「$title」自动生成，共 $count 题；再次同步会按题目唯一标识增量更新，不重复添加。"
    }
}
