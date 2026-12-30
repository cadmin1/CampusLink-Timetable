package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.chaoxing.ChaoxingQuestion
import cn.campuslink.app.data.chaoxing.ChaoxingQuestionType
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.local.QuizQuestion
import java.security.MessageDigest

/**
 * 学习通作业/考试 → 题库的稳定标识与映射规则（纯逻辑，可单测）。
 *
 * ## 唯一标识（防止重复更新）
 *
 * - **题库级**：`CHAOXING:{courseId}:{kind}:{workId|examId}`。
 *   学习通列表里每条作业/考试的 `enc` 每次刷新都会变，但 `workId`/`examId`
 *   是稳定的，所以只用它做来源标识。重复对同一条作业生成时，会找到已有题库
 *   并在原题库上增量更新，而不是再建一个新题库。
 * - **题目级**：`{题库标识}:Q:{题目 id}`（页面上的 `div.questionLi[data]`）。
 *   题目 id 由学习通分配，作业更新后同一题仍是同一个 id；拿不到 id 时
 *   退化为题干/选项的哈希。
 * - **本地主键**：由题目来源标识做 SHA-256 得到确定性 `CQ-...`。
 *   这样重复同步时题目主键不变，错题本、收藏、续刷进度都还对得上。
 */
object ChaoxingBankMapper {

    const val SOURCE_PREFIX = "CHAOXING"

    /** 课程级题库来源标识前缀：`CHAOXING:COURSE:{courseId}`，一门课一个题库 */
    const val COURSE_PREFIX = "CHAOXING:COURSE:"

    private val WORK_ID = Regex("""[?&](?:workId|workid)=([^&#]+)""")
    private val EXAM_ID = Regex("""[?&](?:examId|examid)=([^&#]+)""")
    private val COURSE_ID = Regex("""[?&](?:courseId|courseid)=([^&#]+)""")

    /** 课程级题库来源标识（一门课一个题库，作业/考试题目合并进来） */
    fun courseBankSourceKey(courseId: String): String = "$COURSE_PREFIX$courseId"

    /** 从课程级题库 sourceKey 解析出 courseId；不是课程级返回 null */
    fun courseIdOf(bankSourceKey: String?): String? =
        bankSourceKey?.takeIf { it.startsWith(COURSE_PREFIX) }?.removePrefix(COURSE_PREFIX)?.takeIf { it.isNotBlank() }

    /** 单个作业/考试的来源标识：`CHAOXING:{courseId}:{kind}:{workId|examId}`，也用作题目的前缀 */
    fun bankSourceKey(task: ChaoxingTask): String {
        val url = task.detailUrl.orEmpty()
        val workId = WORK_ID.find(url)?.groupValues?.getOrNull(1)
            ?: EXAM_ID.find(url)?.groupValues?.getOrNull(1)
        val courseId = task.courseId.ifBlank { COURSE_ID.find(url)?.groupValues?.getOrNull(1).orEmpty() }
        val stable = workId?.takeIf { it.isNotBlank() } ?: "T" + sha256Hex(task.title).take(16)
        return "$SOURCE_PREFIX:$courseId:${task.kind}:$stable"
    }

    /** 从题目 sourceKey 里取出所属任务标识（`CHAOXING:{courseId}:{kind}:{stable}`） */
    fun taskKeyOf(questionSourceKey: String): String {
        val idxQ = questionSourceKey.indexOf(":Q:")
        val idxH = questionSourceKey.indexOf(":H:")
        val cut = listOf(idxQ, idxH).filter { it > 0 }.minOrNull() ?: return questionSourceKey
        return questionSourceKey.substring(0, cut)
    }

    /** 从任务标识 `CHAOXING:{courseId}:{kind}:{stable}` 解析出 courseId；解析不了返回空串 */
    fun courseIdOfTaskKey(taskKey: String): String {
        val parts = taskKey.split(':')
        return if (parts.size >= 4 && parts[0] == SOURCE_PREFIX) parts[1] else ""
    }

    /** 黑名单主键：按账号 + 任务标识确定性生成（同账号跨设备一致） */
    fun blacklistId(owner: String, taskKey: String): String =
        "CBK-" + sha256Hex(if (owner.isBlank()) taskKey else "$owner|$taskKey").take(24)

    /** 题目来源标识：优先页面题目 id，否则题干哈希 */
    fun questionSourceKey(bankKey: String, q: ChaoxingQuestion, index: Int): String {
        val qid = q.qid.trim()
        if (qid.isNotEmpty()) return "$bankKey:Q:$qid"
        val raw = buildString {
            append(q.type).append('|').append(q.stem)
            q.options.forEach { append('|').append(it.label).append(':').append(it.text) }
        }
        return "$bankKey:H:${sha256Hex(raw).take(16)}:$index"
    }

    /**
     * 题目本地主键：由来源标识确定性生成。
     *
     * 传入 [owner] 时把账号也算进哈希：同一台设备切换账号后，如果两个账号
     * 生成了同一条学习通作业，主键不会互相覆盖（题库与题目按账号隔离）。
     * 同一账号在不同设备上仍得到相同主键，跨设备同步不会重复。
     */
    fun questionId(sourceKey: String, owner: String = ""): String =
        "CQ-" + sha256Hex(if (owner.isBlank()) sourceKey else "$owner|$sourceKey").take(24)

    /** 题库本地主键：同样按账号隔离，同一账号跨设备保持稳定 */
    fun bankId(owner: String, bankKey: String): String =
        "CB-" + sha256Hex(if (owner.isBlank()) bankKey else "$owner|$bankKey").take(20)

    /** 把学习通题目映射成题库模型 */
    fun toModel(
        questionId: String,
        bankId: String,
        sourceKey: String,
        q: ChaoxingQuestion,
        images: List<String> = emptyList(),
        answerImages: List<String> = emptyList(),
    ): QuizQuestionModel {
        val type = when (q.type) {
            ChaoxingQuestionType.SINGLE -> QuizQuestion.SINGLE
            ChaoxingQuestionType.MULTIPLE -> QuizQuestion.MULTIPLE
            ChaoxingQuestionType.TRUE_FALSE -> QuizQuestion.TRUE_FALSE
            ChaoxingQuestionType.BLANK -> QuizQuestion.BLANK
            else -> QuizQuestion.SHORT_ANSWER
        }
        val options = if (type == QuizQuestion.SINGLE || type == QuizQuestion.MULTIPLE) {
            q.options.map { QuizOption(it.label, it.text) }
        } else {
            emptyList()
        }
        val answers = normalizeAnswers(type, q.answers)
        val tags = q.knowledgePoints.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8)
        return QuizQuestionModel(
            questionId = questionId,
            bankId = bankId,
            type = type,
            stem = q.stem.trim(),
            options = options,
            answers = answers,
            analysis = q.analysis?.trim()?.takeIf { it.isNotEmpty() },
            tags = tags,
            difficulty = 2,
            source = QuizQuestion.SOURCE_CHAOXING,
            sourceHash = contentHash(q.stem.trim(), answers),
            images = images.filter { it.startsWith("data:image/") }.take(8),
            answerImages = answerImages.filter { it.startsWith("data:image/") }.take(8),
        )
    }

    /** 答案规范化：选择题只留合法选项字母；判断题统一 T/F；其余去掉空白占位 */
    fun normalizeAnswers(type: String, raw: List<String>): List<String> {
        val cleaned = raw.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return emptyList()
        return when (type) {
            QuizQuestion.SINGLE -> cleaned.first().filter { it in 'A'..'H' }.map { it.toString() }.distinct().take(1)
            QuizQuestion.MULTIPLE -> cleaned.flatMap { s -> s.filter { it in 'A'..'H' }.map { it.toString() } }
                .distinct().sorted()
            QuizQuestion.TRUE_FALSE -> {
                val v = cleaned.first().uppercase()
                when {
                    // 否定写法优先：「不正确」「不对」都含「正确」「对」
                    v.startsWith("F") || v.contains("不正确") || v.contains("不对") ||
                        v.contains("错误") || v.contains("错") || v.contains("×") ||
                        v.contains("✗") || v.contains("否") || v.startsWith("N") -> listOf("F")
                    v.startsWith("T") || v.contains("正确") || v.contains("对") ||
                        v.contains("√") || v.contains("✓") || v.contains("是") || v.startsWith("Y") -> listOf("T")
                    else -> emptyList()
                }
            }
            QuizQuestion.BLANK -> cleaned.map { s ->
                s.replace(Regex("""^\s*[（(]\s*\d{1,2}\s*[)）]\s*"""), "")
                    .trim()
                    .trimEnd('；', ';', '。')
                    .trim()
            }.filter { it.isNotEmpty() }
            else -> listOf(cleaned.joinToString("\n"))
        }
    }

    /** 与 QuizRepository.contentHash 同一算法（此处独立实现，避免纯逻辑依赖数据库） */
    fun contentHash(stem: String, answers: List<String>): String {
        val raw = QuizJudge.normalizeText(stem) + "|" +
            answers.map(QuizJudge::normalizeText).sorted().joinToString("|")
        return raw.hashCode().toUInt().toString(16) + "-" + raw.length
    }

    fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/** 待写入题库的一条生成题 */
data class GeneratedQuestion(
    val sourceKey: String,
    val model: QuizQuestionModel,
)

/** 一次增量同步计划（纯计算，便于测试） */
data class GeneratedSyncPlan(
    /** 需要新增/恢复的题：来源标识 + 目标主键 */
    val inserts: List<Pair<String, String>>,
    /** 需要更新内容的已有题（同一主键） */
    val updates: List<Pair<QuizQuestion, GeneratedQuestion>>,
    val unchanged: Int,
    /** 源页面里已经不存在、需要软删的旧题 */
    val removals: List<QuizQuestion>,
)

/**
 * 计算增量同步计划。
 *
 * - 已有题按 `sourceKey` 匹配（包含已软删的行，恢复时复用原主键）；
 * - 内容完全一致 → 跳过，不写库、不推进 updatedAt（避免无意义上传）；
 * - 内容变化 → 更新；
 * - 新题 → 用确定性主键插入；
 * - 来源里消失的题 → 软删。
 */
object ChaoxingBankSyncPlan {

    /**
     * 来源页面这次解析出的题数是否骤减到可疑程度。
     *
     * 学习通链接过期、页面改版或只返回残片时，可能只解析出 1 道题；
     * 直接按「来源里消失的题 → 软删」处理会把几十道旧题全部删掉。
     * 已有题 >= 10 且这次不到一半时视为异常，拒绝同步。
     */
    fun looksLikeAbnormalDrop(existingLive: Int, incoming: Int): Boolean =
        existingLive >= 10 && incoming < existingLive / 2

    fun plan(
        existing: List<QuizQuestion>,
        incoming: List<GeneratedQuestion>,
        owner: String,
        /**
         * 只允许对这些任务（`taskKeyOf(sourceKey)`）里的「来源里消失的题」做软删。
         * 同步更新只抓了新增的任务时，旧任务的题不在 incoming 里，不能误删；
         * 传 null 表示全部旧题都可被判定移除（兼容旧调用与单测）。
         */
        removableTaskKeys: Set<String>? = null,
    ): GeneratedSyncPlan {
        val unique = incoming.distinctBy { it.sourceKey }
        val byKey = existing.filter { !it.sourceKey.isNullOrBlank() }.associateBy { it.sourceKey!! }
        val incomingKeys = unique.map { it.sourceKey }.toSet()
        val inserts = mutableListOf<Pair<String, String>>()
        val updates = mutableListOf<Pair<QuizQuestion, GeneratedQuestion>>()
        var unchanged = 0
        val now = 0L
        for (g in unique) {
            val old = byKey[g.sourceKey]
            if (old == null) {
                inserts += g.sourceKey to g.model.questionId
                continue
            }
            val normalized = g.model.copy(questionId = old.questionId, bankId = old.bankId)
                .toEntity(owner, old.syncState, old.createdAt, now)
            val sameContent = old.deletedAt == null &&
                old.type == normalized.type &&
                old.stem == normalized.stem &&
                old.optionsJson == normalized.optionsJson &&
                old.answerJson == normalized.answerJson &&
                old.analysis == normalized.analysis &&
                old.tagsJson == normalized.tagsJson &&
                old.imagesJson == normalized.imagesJson &&
                old.answerImagesJson == normalized.answerImagesJson &&
                old.difficulty == normalized.difficulty &&
                old.source == normalized.source &&
                old.sourceHash == normalized.sourceHash
            if (sameContent) unchanged++ else updates += old to g
        }
        val removals = existing.filter { q ->
            q.deletedAt == null &&
                !q.sourceKey.isNullOrBlank() &&
                q.source == QuizQuestion.SOURCE_CHAOXING &&
                q.sourceKey !in incomingKeys &&
                (removableTaskKeys == null || ChaoxingBankMapper.taskKeyOf(q.sourceKey!!) in removableTaskKeys)
        }
        return GeneratedSyncPlan(inserts = inserts, updates = updates, unchanged = unchanged, removals = removals)
    }
}
