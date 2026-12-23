package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.local.QuizAnswer
import cn.campuslink.app.data.local.QuizQuestion
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 题目选项。id 如 "A" / "B" / "1" / "2" */
@Serializable
data class QuizOption(
    val id: String,
    val text: String,
)

/** 题目在界面/判题层使用的不可变模型 */
data class QuizQuestionModel(
    val questionId: String,
    val bankId: String,
    val type: String,
    val stem: String,
    val options: List<QuizOption>,
    val answers: List<String>,
    val analysis: String?,
    val tags: List<String>,
    val difficulty: Int,
    val source: String,
    val sourceHash: String?,
    /** 题目配图：data:image/jpeg;base64,...，公共题库 PDF 中的图 */
    val images: List<String> = emptyList(),
    /** 答案解析中的配图：判题后或学习模式才显示，避免刷题时泄题 */
    val answerImages: List<String> = emptyList(),
) {
    val isObjective: Boolean
        get() = type == QuizQuestion.SINGLE ||
            type == QuizQuestion.MULTIPLE ||
            type == QuizQuestion.TRUE_FALSE

    val typeLabel: String
        get() = quizTypeLabel(type)

    /**
     * 是否没有标准答案：界面统一显示「暂无标准答案」，练习时只作答不判对错。
     *
     * 只有图片答案的题（例如学习通里「正确答案」是一张图片）不算没有答案，
     * 界面会把 answerImages 作为参考答案展示，所以这里只看文字答案。
     */
    val hasNoStandardAnswer: Boolean
        get() = answers.none { it.isNotBlank() } && answerImages.isEmpty()
}

/** 无标准答案时的统一占位文案 */
const val NO_STANDARD_ANSWER = "暂无标准答案"

fun quizTypeLabel(type: String): String = when (type) {
    QuizQuestion.SINGLE -> "单选题"
    QuizQuestion.MULTIPLE -> "多选题"
    QuizQuestion.TRUE_FALSE -> "判断题"
    QuizQuestion.BLANK -> "填空题"
    QuizQuestion.SHORT_ANSWER -> "简答题"
    else -> "题目"
}

/** 作答时的题目快照：题干/选项/答案在修改后仍可还原历史 */
@Serializable
data class QuizQuestionSnapshot(
    val type: String,
    val stem: String,
    val options: List<QuizOption> = emptyList(),
    val answers: List<String> = emptyList(),
    val analysis: String? = null,
    val images: List<String> = emptyList(),
    val answerImages: List<String> = emptyList(),
)

/** 云端公共题库目录项（GET /public/v1/banks） */
@Serializable
data class PublicBankInfo(
    @SerialName("bank_id") val bankId: String,
    val name: String,
    val description: String? = null,
    @SerialName("question_count") val questionCount: Int = 0,
    val tags: List<String> = emptyList(),
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
data class PublicBankCatalog(
    val banks: List<PublicBankInfo> = emptyList(),
)

/** 云端公共题库详情（GET /public/v1/banks/{id}） */
@Serializable
data class PublicBankDetail(
    val bank: cn.campuslink.app.data.remote.RemoteQuizBank? = null,
    val questions: List<cn.campuslink.app.data.remote.RemoteQuizQuestion> = emptyList(),
)

/** 按分享码读取的共享快照（GET /public/v1/share/{code}） */
@Serializable
data class SharedSnapshot(
    val share: cn.campuslink.app.data.remote.RemoteQuizShare? = null,
    val bank: cn.campuslink.app.data.remote.RemoteQuizBank? = null,
    val questions: List<cn.campuslink.app.data.remote.RemoteQuizQuestion> = emptyList(),
)

/** 中途退出的练习快照：只存进度与题目 id，题目正文仍以本地题库为准 */
@Serializable
data class QuizPracticeSnapshot(
    val owner: String,
    val sessionId: String,
    val bankId: String,
    val bankName: String,
    val mode: String = "",
    val questionIds: List<String>,
    val index: Int,
    val resultCount: Int,
    val answeredCount: Int,
    val askedAt: Long,
    val savedAt: Long,
    val selected: Set<String> = emptySet(),
    val textAnswer: String = "",
    val judged: JudgeResult? = null,
    val selfRating: String? = null,
    val skipped: Boolean = false,
)

/** 一次导入解析出的题目草稿 */
data class QuizQuestionDraft(
    val type: String,
    val stem: String,
    val options: List<QuizOption>,
    val answers: List<String>,
    val analysis: String?,
    val tags: List<String>,
    val difficulty: Int,
    /** 原文件中的题号（用于错误报告） */
    val sourceRow: Int,
    /** 从 PDF/DOCX 提取的配图（data URL） */
    val images: List<String> = emptyList(),
    /** 答案解析配图（data URL） */
    val answerImages: List<String> = emptyList(),
) {
    fun toModel(questionId: String, bankId: String, source: String, sourceHash: String?): QuizQuestionModel =
        QuizQuestionModel(
            questionId = questionId,
            bankId = bankId,
            type = type,
            stem = stem,
            options = options,
            answers = answers,
            analysis = analysis,
            tags = tags,
            difficulty = difficulty,
            source = source,
            sourceHash = sourceHash,
            images = images,
            answerImages = answerImages,
        )
}

object QuizCodec {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun encodeOptions(options: List<QuizOption>): String = json.encodeToString(options)

    fun decodeOptions(raw: String?): List<QuizOption> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<QuizOption>>(raw) }.getOrDefault(emptyList())
    }

    fun encodeStrings(values: List<String>): String = json.encodeToString(values)

    fun decodeStrings(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    fun encodeImages(images: List<String>): String? =
        images.filter { it.startsWith("data:image/") }.take(8).let { kept ->
            if (kept.isEmpty()) null else json.encodeToString(kept)
        }

    fun decodeImages(raw: String?): List<String> = decodeStrings(raw)

    fun encodeSnapshot(question: QuizQuestionModel): String = json.encodeToString(
        QuizQuestionSnapshot(
            type = question.type,
            stem = question.stem,
            options = question.options,
            answers = question.answers,
            analysis = question.analysis,
            images = question.images,
            answerImages = question.answerImages,
        ),
    )

    fun decodeSnapshot(raw: String): QuizQuestionSnapshot =
        runCatching { json.decodeFromString<QuizQuestionSnapshot>(raw) }
            .getOrElse { QuizQuestionSnapshot(type = QuizQuestion.SINGLE, stem = raw) }
}

/** QuizQuestion 实体 → 领域模型 */
fun QuizQuestion.toModel(): QuizQuestionModel = QuizQuestionModel(
    questionId = questionId,
    bankId = bankId,
    type = type,
    stem = stem,
    options = QuizCodec.decodeOptions(optionsJson),
    answers = QuizCodec.decodeStrings(answerJson),
    analysis = analysis,
    tags = QuizCodec.decodeStrings(tagsJson),
    images = QuizCodec.decodeImages(imagesJson),
    answerImages = QuizCodec.decodeImages(answerImagesJson),
    difficulty = difficulty,
    source = source,
    sourceHash = sourceHash,
)

/** 题目模型 → 实体 */
fun QuizQuestionModel.toEntity(
    ownerUserId: String,
    syncState: String,
    createdAt: Long = System.currentTimeMillis(),
    updatedAt: Long = System.currentTimeMillis(),
    sourceKey: String? = null,
): QuizQuestion = QuizQuestion(
    questionId = questionId,
    bankId = bankId,
    ownerUserId = ownerUserId,
    type = type,
    stem = stem,
    optionsJson = if (options.isEmpty()) null else QuizCodec.encodeOptions(options),
    answerJson = QuizCodec.encodeStrings(answers),
    analysis = analysis,
    tagsJson = if (tags.isEmpty()) null else QuizCodec.encodeStrings(tags),
    imagesJson = QuizCodec.encodeImages(images),
    answerImagesJson = QuizCodec.encodeImages(answerImages),
    difficulty = difficulty,
    source = source,
    sourceHash = sourceHash,
    createdAt = createdAt,
    updatedAt = updatedAt,
    syncState = syncState,
    sourceKey = sourceKey,
)

/** 答题结果汇总 */
data class QuizProgress(
    val total: Int,
    val correct: Int,
    val wrong: Int,
    val skipped: Int,
) {
    val accuracy: Float get() = if (total == 0) 0f else correct.toFloat() / total
}

fun resultLabel(result: String): String = when (result) {
    QuizAnswer.RESULT_CORRECT -> "答对"
    QuizAnswer.RESULT_WRONG -> "答错"
    QuizAnswer.RESULT_SKIPPED -> "跳过"
    QuizAnswer.RESULT_SELF_RATED -> "自评"
    else -> result
}
