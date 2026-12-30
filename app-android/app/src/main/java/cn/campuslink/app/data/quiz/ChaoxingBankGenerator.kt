package cn.campuslink.app.data.quiz

import androidx.room.withTransaction
import cn.campuslink.app.data.SyncState
import cn.campuslink.app.data.chaoxing.ChaoxingClient
import cn.campuslink.app.data.chaoxing.ChaoxingException
import cn.campuslink.app.data.chaoxing.ChaoxingQuestion
import cn.campuslink.app.data.chaoxing.ChaoxingWorkParser
import cn.campuslink.app.data.local.CampusLinkDatabase
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.local.ChaoxingTaskBlacklist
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
    /** 批次里的第几个课程任务（从 1 开始）与总任务数，用于多课程批量生成 */
    val taskIndex: Int = 1,
    val taskTotal: Int = 1,
) {
    val fraction: Float
        get() = if (total <= 0) 0f else (current.toFloat() / total).coerceIn(0f, 1f)
}

/** 一个课程题库的生成结果 */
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
    /** 本次覆盖到的作业/考试数量（新增或更新过的） */
    val taskCount: Int = 0,
    /** 被课程黑名单跳过、没有加入题库的任务数 */
    val skippedBlacklisted: Int = 0,
    /** 同步时发现但已在黑名单里、没有加入的任务数 */
    val blacklistedCount: Int = 0,
)

/**
 * 学习通作业/考试 → 本地题库 生成器（按课程合并）。
 *
 * ## 一门课一个题库
 *
 * 同一门课下的所有作业、考试题目合并进**同一个**课程题库：
 * - 题库来源标识：`CHAOXING:COURSE:{courseId}`；
 * - 题目来源标识：`{taskKey}:Q:{qid}` 或 `{taskKey}:H:{hash}:{index}`，
 *   其中 taskKey = `CHAOXING:{courseId}:{kind}:{workId|examId}`（旧的单任务题库标识）。
 *   题目主键仍是来源标识的 SHA-256，因此错题本、收藏、续刷进度在合并后仍对得上。
 * - 旧的「一考试一题库」（sourceKey 形如 `CHAOXING:{courseId}:EXAM:xxx`）在生成课程题库时
 *   会被自动合并迁移进课程题库并软删，避免列表里出现重复的题库。
 *
 * ## 增量与去重
 *
 * - 同一题目（同一 taskKey + 同一 qid/题干哈希）重复生成不会重复加题：按 sourceKey 匹配，
 *   内容一致跳过、变化则更新；
 * - 「同步更新」先向学习通现查该课程的作业/考试列表，只抓题库里还没有的新任务，
 *   已抓过的任务不再重复请求；不会因为只抓新任务而误删旧任务的题。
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
    private val chaoxingDao = db.chaoxingDao()
    private val blacklistDao = db.chaoxingTaskBlacklistDao()

    /** 单题最多下载几张配图、单次生成最多下载多少张，避免拖慢整体 */
    private val maxImagesPerQuestion = 4
    private val maxImagesPerTask = 24

    /**
     * 按课程生成/更新题库（核心入口）。
     *
     * @param tasks 本次要抓取的作业/考试（同一门课）。可以为空——只做旧题库迁移。
     * @param onlyMissing true 时跳过题库里已经覆盖过的任务（同步更新用）
     * @param fetchedTaskKeys 本次成功抓取的任务标识集合（用于限定移除范围，只对它们判定「来源里消失」）
     */
    private suspend fun generateCourseInternal(
        owner: String,
        courseId: String,
        courseName: String,
        tasks: List<ChaoxingTask>,
        onlyMissing: Boolean,
        taskIndex: Int = 1,
        taskTotal: Int = 1,
        onProgress: (GenerateProgress) -> Unit = {},
    ): Result<GenerateResult> {
        try {
            val bankKey = ChaoxingBankMapper.courseBankSourceKey(courseId)
            val bankId = ChaoxingBankMapper.bankId(owner, bankKey)

            // 1) 先找已有课程题库 + 旧版单任务题库（要合并迁移）
            val existingCourseBank = bankDao.findBySourceKey(owner, bankKey)
            val legacyBanks = bankDao.banks(owner).filter { b ->
                val sk = b.sourceKey.orEmpty()
                sk.startsWith("CHAOXING:$courseId:") && !sk.startsWith(ChaoxingBankMapper.COURSE_PREFIX)
            }
            val existingBank = existingCourseBank
            val legacyQuestionIds = legacyBanks.flatMap { b ->
                questionDao.allByBankIncludingDeleted(b.bankId, owner)
                    .filter { it.deletedAt == null && it.source == QuizQuestion.SOURCE_CHAOXING }
                    .map { it.questionId }
            }
            val existingQuestions: List<QuizQuestion> = buildList {
                if (existingBank != null) {
                    addAll(
                        questionDao.allByBankIncludingDeleted(existingBank.bankId, owner)
                            .filter { !it.sourceKey.isNullOrBlank() && it.deletedAt == null && it.source == QuizQuestion.SOURCE_CHAOXING },
                    )
                }
                // 旧单任务题库里的题也算已有：按 sourceKey 去重（迁移时原样搬过来，主键不变）
                legacyBanks.forEach { b ->
                    addAll(
                        questionDao.allByBankIncludingDeleted(b.bankId, owner)
                            .filter { !it.sourceKey.isNullOrBlank() && it.deletedAt == null && it.source == QuizQuestion.SOURCE_CHAOXING },
                    )
                }
            }.distinctBy { it.sourceKey }

            // 2) 已覆盖的任务标识
            val coveredTaskKeys = existingQuestions.mapNotNull { q -> q.sourceKey?.let { ChaoxingBankMapper.taskKeyOf(it) } }.toSet()

            // 2b) 课程黑名单：用户标记为「无用、不加入题库」的作业/考试，本次直接跳过
            val blacklistedKeys = blacklistDao.taskKeysOfCourse(owner, courseId).toSet()
            val eligibleTasks = tasks.filter { ChaoxingBankMapper.bankSourceKey(it) !in blacklistedKeys }
            val skippedBlacklisted = tasks.size - eligibleTasks.size

            // 3) 决定这次要抓哪些任务
            val toFetch = if (onlyMissing) eligibleTasks.filter { ChaoxingBankMapper.bankSourceKey(it) !in coveredTaskKeys } else eligibleTasks

            // 4) 逐个任务抓详情 → 映射题目
            val generated = mutableListOf<GeneratedQuestion>()
            val fetchedTaskKeys = mutableSetOf<String>()
            val errors = mutableListOf<String>()
            var imagesFailed = 0
            val now = Instant.now().toEpochMilli()

            // 4a) 同一门课里可能同一任务重复传入：按 taskKey 去重
            val uniqueTasks = toFetch.distinctBy { ChaoxingBankMapper.bankSourceKey(it) }
            uniqueTasks.forEachIndexed { idx, task ->
                val taskKey = ChaoxingBankMapper.bankSourceKey(task)
                onProgress(
                    GenerateProgress(
                        GenerateStage.FETCH,
                        "正在读取「${task.title}」(${idx + 1}/${uniqueTasks.size})…",
                        taskIndex = taskIndex,
                        taskTotal = taskTotal,
                    ),
                )
                val url = task.detailUrl?.takeIf { it.isNotBlank() }
                if (url == null) {
                    errors += "「${task.title}」没有详情链接，已跳过"
                    return@forEachIndexed
                }
                val page = client.fetchWorkDetail(url).getOrElse { e ->
                    val msg = e.message ?: "读取题目失败"
                    errors += "「${task.title}」：$msg"
                    if (e is ChaoxingException && e.expired) throw e
                    return@forEachIndexed
                }
                val questions: List<ChaoxingQuestion> = page.detail.questions
                if (questions.isEmpty()) {
                    errors += "「${task.title}」没有读取到题目"
                    return@forEachIndexed
                }

                // 下载配图
                val imageJobs = buildImageJobs(questions)
                val downloaded = mutableMapOf<String, String>()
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
                        val dataUrl = try {
                            downloadAsDataUrl(imgUrl)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        if (dataUrl != null) downloaded[imgUrl] = dataUrl else imagesFailed++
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

                // 映射题目：sourceKey 用 taskKey 前缀（同一课程不同任务的题目不会冲突）
                questions.forEachIndexed { index, q ->
                    val sourceKey = ChaoxingBankMapper.questionSourceKey(taskKey, q, index)
                    val qid = ChaoxingBankMapper.questionId(sourceKey, owner)
                    val stemImages = q.stemImageUrls.mapNotNull { downloaded[it] }.take(8)
                    val answerImages = q.answerImageUrls.mapNotNull { downloaded[it] }.take(8)
                    generated += GeneratedQuestion(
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
                fetchedTaskKeys += taskKey
            }

            // 5) 保护：只抓了部分任务且全部失败 → 不改库
            if (generated.isEmpty() && existingQuestions.isEmpty() && uniqueTasks.isNotEmpty()) {
                val msg = errors.firstOrNull() ?: "没有读取到题目"
                return Result.failure(ChaoxingException(msg, expired = false))
            }
            if (uniqueTasks.isNotEmpty() && generated.isEmpty() && fetchedTaskKeys.isEmpty() && existingQuestions.isNotEmpty()) {
                // 全是失败（例如登录过期）：不删旧题，直接报错
                return Result.failure(ChaoxingException(errors.firstOrNull() ?: "同步失败", expired = false))
            }

            // 6) 增量计划：只对本次成功抓取的任务判定移除；旧任务（未抓）的题保留
            val plan = ChaoxingBankSyncPlan.plan(
                existing = existingQuestions,
                incoming = generated,
                owner = owner,
                removableTaskKeys = fetchedTaskKeys,
            )
            val isNew = existingBank == null
            val totalCount = existingQuestions.size - plan.removals.size + plan.inserts.size
            val description = buildDescription(courseName, totalCount)
            val bank = if (existingBank != null) {
                val oldDesc = existingBank.description?.takeIf { it.isNotBlank() }
                existingBank.copy(
                    name = existingBank.name,
                    description = if (oldDesc == null || oldDesc.startsWith("由学习通")) description else oldDesc,
                    boundCourseName = existingBank.boundCourseName?.takeIf { it.isNotBlank() } ?: courseName,
                    updatedAt = now,
                    syncState = SyncState.PENDING_UPLOAD,
                )
            } else {
                QuizBank(
                    bankId = bankId,
                    ownerUserId = owner,
                    name = "学习通 · ${courseName.ifBlank { "未命名课程" }}",
                    description = description,
                    visibility = QuizBank.PRIVATE,
                    sourceShareId = null,
                    sourceAuthorId = null,
                    createdAt = now,
                    updatedAt = now,
                    syncState = SyncState.PENDING_UPLOAD,
                    boundCourseName = courseName.takeIf { it.isNotBlank() },
                    sourceKey = bankKey,
                    sourceUrl = null,
                )
            }

            val incomingByKey = generated.associateBy { it.sourceKey }
            val oldQuestionIdBySourceKey = existingQuestions.associate { (it.sourceKey ?: "") to it.questionId }

            // 7) 事务落库：建/更新课程题库 + 迁移旧单任务题库的题（改 bankId，主键不变）+ 增量写入
            db.withTransaction {
                bankDao.upsert(bank)
                // 迁移旧单任务题库：题目的 bankId 改成课程题库（主键/sourceKey 不变），旧题库软删
                if (legacyBanks.isNotEmpty()) {
                    legacyBanks.forEach { lb ->
                        val rows = questionDao.allByBankIncludingDeleted(lb.bankId, owner)
                            .filter { it.deletedAt == null && it.source == QuizQuestion.SOURCE_CHAOXING }
                        rows.forEach { q ->
                            questionDao.upsert(q.copy(bankId = bank.bankId, updatedAt = now, syncState = SyncState.PENDING_UPLOAD))
                        }
                        bankDao.softDelete(lb.bankId, now)
                    }
                }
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
                plan.updates.forEach { (old, g) ->
                    questionDao.upsert(
                        g.model.copy(questionId = old.questionId, bankId = bank.bankId).toEntity(
                            ownerUserId = owner,
                            syncState = SyncState.PENDING_UPLOAD,
                            createdAt = old.createdAt,
                            updatedAt = now,
                            sourceKey = g.sourceKey,
                        ),
                    )
                }
                plan.removals.forEach { q -> questionDao.softDelete(q.questionId, now) }
            }

            // 8) 主键迁移（兼容旧数据主键不同）：错题本/收藏改引用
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

            // 9) 统计
            val finalQuestions = questionDao.byBank(bank.bankId, owner)
            val noAnswer = finalQuestions.count { q ->
                val answers = QuizCodec.decodeStrings(q.answerJson)
                answers.none { it.isNotBlank() } && (q.answerImagesJson.isNullOrBlank() || q.answerImagesJson == "[]")
            }
            onProgress(
                GenerateProgress(
                    GenerateStage.DONE,
                    "已生成 ${finalQuestions.size} 题",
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
                    total = finalQuestions.size,
                    imagesFailed = imagesFailed,
                    taskCount = fetchedTaskKeys.size,
                    skippedBlacklisted = skippedBlacklisted,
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
     * 按课程生成/更新题库（对外入口）。
     * 同一门课的多个作业/考试会合并写入同一个课程题库。
     */
    suspend fun generateCourse(
        owner: String,
        courseId: String,
        courseName: String,
        tasks: List<ChaoxingTask>,
        taskIndex: Int = 1,
        taskTotal: Int = 1,
        onProgress: (GenerateProgress) -> Unit = {},
    ): Result<GenerateResult> =
        generateCourseInternal(owner, courseId, courseName, tasks, onlyMissing = false, taskIndex = taskIndex, taskTotal = taskTotal, onProgress = onProgress)

    /** 兼容单任务调用：按该任务所属课程合并生成 */
    suspend fun generate(
        owner: String,
        task: ChaoxingTask,
        taskIndex: Int = 1,
        taskTotal: Int = 1,
        onProgress: (GenerateProgress) -> Unit = {},
    ): Result<GenerateResult> =
        generateCourseInternal(owner, task.courseId, task.courseName, listOf(task), onlyMissing = false, taskIndex = taskIndex, taskTotal = taskTotal, onProgress = onProgress)

    /**
     * 同步更新一个课程题库：
     * 1. 向学习通现查该课程当前的作业/考试列表（需要本地有该课程的 classId/cpi，来自待办页刷新）；
     * 2. 对比题库里已覆盖的任务，只抓新增的作业/考试（不重复抓旧的）；
     * 3. 增量合并写入同一题库；若没有新任务则直接返回「已是最新」。
     */
    suspend fun regenerate(
        owner: String,
        bank: QuizBank,
        taskIndex: Int = 1,
        taskTotal: Int = 1,
        onProgress: (GenerateProgress) -> Unit = {},
    ): Result<GenerateResult> {
        val bankKey = bank.sourceKey
        val courseId = ChaoxingBankMapper.courseIdOf(bankKey)
            ?: return Result.failure(ChaoxingException("这个题库不是学习通课程题库，无法同步更新", expired = false))
        val course = chaoxingDao.courses().firstOrNull { it.courseId == courseId }
            ?: return Result.failure(ChaoxingException("本地没有该课程的学习通信息，请先到待办页刷新学习通", expired = false))
        val courseName = bank.boundCourseName?.takeIf { it.isNotBlank() } ?: course.title

        onProgress(GenerateProgress(GenerateStage.FETCH, "正在检查「$courseName」有没有新的作业 / 考试…", taskIndex = taskIndex, taskTotal = taskTotal))
        val listed = client.fetchCourseTasks(
            courseId = courseId,
            classId = course.classId,
            cpi = course.cpi,
            courseTitle = courseName,
        ).getOrElse { e ->
            return Result.failure(
                if (e is ChaoxingException) e else ChaoxingException(e.message ?: "读取课程作业列表失败", expired = false),
            )
        }
        // 转成 ChaoxingTask，并取稳定 taskKey 去重
        val now = Instant.now().toEpochMilli()
        val tasks = listed.map { p ->
            ChaoxingTask(
                taskId = "${p.courseId}|${p.kind}|${p.title}|${p.deadlineIso}",
                courseId = p.courseId,
                courseName = p.courseName.ifBlank { courseName },
                kind = p.kind,
                title = p.title,
                statusRaw = p.statusRaw,
                pending = p.pending,
                deadline = p.deadlineIso,
                deadlineRaw = p.deadlineRaw,
                detailUrl = p.detailUrl,
                fetchedAt = now,
                score = p.score,
            )
        }.distinctBy { ChaoxingBankMapper.bankSourceKey(it) }

        // 题库已覆盖的任务（按题目 sourceKey 前缀）
        val existing = questionDao.allByBankIncludingDeleted(bank.bankId, owner)
            .filter { it.deletedAt == null && it.source == QuizQuestion.SOURCE_CHAOXING && !it.sourceKey.isNullOrBlank() }
        val covered = existing.mapNotNull { q -> q.sourceKey?.let { ChaoxingBankMapper.taskKeyOf(it) } }.toSet()
        // 课程黑名单：已标记「不加入」的任务同步时不抓、不添加
        val blacklisted = blacklistDao.taskKeysOfCourse(owner, courseId).toSet()
        val notCovered = tasks.filter { ChaoxingBankMapper.bankSourceKey(it) !in covered }
        val blacklistedNew = notCovered.count { ChaoxingBankMapper.bankSourceKey(it) in blacklisted }
        val newTasks = notCovered.filter { ChaoxingBankMapper.bankSourceKey(it) !in blacklisted && it.detailUrl?.isNotBlank() == true }

        if (newTasks.isEmpty()) {
            return Result.success(
                GenerateResult(
                    bankId = bank.bankId,
                    bankName = bank.name,
                    isNewBank = false,
                    inserted = 0,
                    updated = 0,
                    unchanged = existing.size,
                    removed = 0,
                    noAnswerCount = 0,
                    total = existing.size,
                    taskCount = 0,
                    blacklistedCount = blacklistedNew,
                ),
            )
        }
        onProgress(
            GenerateProgress(
                GenerateStage.FETCH,
                "发现 ${newTasks.size} 个新的作业 / 考试，正在读取题目…",
                taskIndex = taskIndex,
                taskTotal = taskTotal,
            ),
        )
        return generateCourseInternal(
            owner = owner,
            courseId = courseId,
            courseName = courseName,
            tasks = newTasks,
            onlyMissing = true,
            taskIndex = taskIndex,
            taskTotal = taskTotal,
            onProgress = onProgress,
        ).map { it.copy(blacklistedCount = blacklistedNew) }
    }

    // ------------------------------------------------------------------
    // 课程黑名单：按课程记录「无用、不加入题库」的作业/考试
    // ------------------------------------------------------------------

    /** 某门课的黑名单任务标识集合 */
    suspend fun blacklistedTaskKeys(owner: String, courseId: String): Set<String> =
        blacklistDao.taskKeysOfCourse(owner, courseId).toSet()

    /** 账号下全部黑名单任务标识（生成页过滤候选用） */
    suspend fun blacklistedTaskKeysFor(owner: String): Set<String> =
        blacklistDao.all(owner).map { it.taskKey }.toSet()

    /** 全部黑名单（按账号） */
    suspend fun allBlacklisted(owner: String) = blacklistDao.all(owner)

    /** 把任务加入课程黑名单；已存在则更新标题等展示信息（保持原 createdAt） */
    suspend fun addToBlacklist(owner: String, task: ChaoxingTask) {
        val taskKey = ChaoxingBankMapper.bankSourceKey(task)
        val courseId = task.courseId.ifBlank { ChaoxingBankMapper.courseIdOfTaskKey(taskKey) }
        val old = blacklistDao.byCourse(owner, courseId).firstOrNull { it.taskKey == taskKey }
        blacklistDao.upsert(
            ChaoxingTaskBlacklist(
                blacklistId = ChaoxingBankMapper.blacklistId(owner, taskKey),
                ownerUserId = owner,
                courseId = courseId,
                taskKey = taskKey,
                courseName = task.courseName,
                kind = task.kind,
                title = task.title,
                createdAt = old?.createdAt ?: Instant.now().toEpochMilli(),
            ),
        )
    }

    suspend fun removeFromBlacklist(owner: String, taskKey: String) {
        blacklistDao.remove(owner, taskKey)
    }

    suspend fun clearBlacklist(owner: String, courseId: String) {
        blacklistDao.clearCourse(owner, courseId)
    }

    /** 某门课当前缓存的任务（生成页/题库详情展示「可加入黑名单」用） */
    suspend fun tasksOfCourse(courseId: String): List<ChaoxingTask> =
        chaoxingDao.all().filter { it.courseId == courseId }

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

    private fun buildDescription(courseName: String, count: Int): String {
        val name = courseName.ifBlank { "未命名课程" }
        return "由学习通课程「$name」的作业 / 考试自动合并生成，共 $count 题；同步更新时会检查该课程新增的作业 / 考试并增量合并，不重复添加。"
    }
}
