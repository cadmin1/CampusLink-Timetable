package cn.campuslink.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 刷题模块的本地表。
 *
 * 设计原则与主课表一致：**本地优先**。题目、答题记录、错题本都先落 Room，
 * 登录后由 QuizRepository 按 `syncState` 上传；离线也能刷题。
 *
 * 云端表与字段一一对应（见 docs/supabase-schema-extended.sql），
 * 但本地多出 `ownerUserId`：同一台设备可能切换账号，私有数据必须按账号隔离，
 * 否则 A 退出后 B 登录会看到 A 的题库。
 *
 * 注意：`updatedAt` 是 Room 侧毫秒时间戳（用于排序/展示）；
 * 错题本额外多一个 `updatedAtMs` 用于云端同步的原始更新时间，见 [QuizWrongItem]。
 */

@Entity(
    tableName = "quiz_bank",
    indices = [
        Index(value = ["ownerUserId"]),
        Index(value = ["syncState"]),
        Index(value = ["visibility"]),
        Index(value = ["ownerUserId", "sourceKey"], name = "index_quiz_bank_sourceKey"),
    ],
)
data class QuizBank(
    @PrimaryKey val bankId: String,
    /** 所属账号；未登录时为 LOCAL_OWNER */
    val ownerUserId: String,
    val name: String,
    val description: String?,
    /** PRIVATE / PUBLIC / SHARED_COPY */
    val visibility: String,
    /** 由哪个分享复制而来（SHARED_COPY 时非空） */
    val sourceShareId: String?,
    val sourceAuthorId: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val syncState: String,
    val deletedAt: Long? = null,
    /** 自建题库绑定的课程名（可空；学习通自动生成的题库自动绑定来源课程） */
    val boundCourseName: String? = null,
    /** 自动生成题库的来源标识（如 CHAOXING:courseId:HOMEWORK:workId），普通题库为 null */
    val sourceKey: String? = null,
    /** 自动生成题库的来源详情页地址（用于「同步更新」时重新抓取），普通题库为 null */
    val sourceUrl: String? = null,
) {
    companion object {
        const val LOCAL_OWNER = "__local__"
        const val PRIVATE = "PRIVATE"
        const val PUBLIC = "PUBLIC"
        const val SHARED_COPY = "SHARED_COPY"
    }
}

@Entity(
    tableName = "quiz_question",
    indices = [
        Index(value = ["bankId"]),
        Index(value = ["ownerUserId"]),
        Index(value = ["syncState"]),
        Index(value = ["sourceHash"]),
        Index(value = ["bankId", "sourceKey"], name = "index_quiz_question_sourceKey"),
    ],
)
data class QuizQuestion(
    @PrimaryKey val questionId: String,
    val bankId: String,
    val ownerUserId: String,
    /** SINGLE / MULTIPLE / TRUE_FALSE / BLANK / SHORT_ANSWER */
    val type: String,
    val stem: String,
    /** JSON 数组：[{"id":"A","text":"..."}]；非选择题为空 */
    val optionsJson: String?,
    /** JSON：选择题存选项 id 数组；填空存标准化后的多答案数组；简答存参考答案 */
    val answerJson: String,
    val analysis: String?,
    val tagsJson: String?,
    /** JSON 数组：data:image/jpeg;base64,... 配图；无图为空 */
    val imagesJson: String? = null,
    /** JSON 数组：答案解析配图；判题后才展示 */
    val answerImagesJson: String? = null,
    /** 1 简单 / 2 中等 / 3 困难 */
    val difficulty: Int,
    /** MANUAL / IMPORT_CSV / IMPORT_XLSX / IMPORT_PDF / IMPORT_DOCX / CHAOXING */
    val source: String,
    /** 导入去重：同一题库内 sourceHash 相同视为重复题 */
    val sourceHash: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val syncState: String,
    val deletedAt: Long? = null,
    /** 自动生成题目的稳定来源标识（如 CHAOXING:courseId:HOMEWORK:workId:qid），普通题为 null */
    val sourceKey: String? = null,
) {
    companion object {
        const val SINGLE = "SINGLE"
        const val MULTIPLE = "MULTIPLE"
        const val TRUE_FALSE = "TRUE_FALSE"
        const val BLANK = "BLANK"
        const val SHORT_ANSWER = "SHORT_ANSWER"
        const val SOURCE_CHAOXING = "CHAOXING"

        val ALL_TYPES = listOf(SINGLE, MULTIPLE, TRUE_FALSE, BLANK, SHORT_ANSWER)
    }
}

@Entity(
    tableName = "quiz_session",
    indices = [
        Index(value = ["ownerUserId"]),
        Index(value = ["bankId"]),
        Index(value = ["syncState"]),
        Index(value = ["startedAt"]),
    ],
)
data class QuizSession(
    @PrimaryKey val sessionId: String,
    val ownerUserId: String,
    val bankId: String,
    /** PRACTICE / WRONG_BOOK / RANDOM / SEQUENTIAL */
    val mode: String,
    val startedAt: Long,
    val finishedAt: Long?,
    val totalCount: Int,
    val correctCount: Int,
    val wrongCount: Int,
    val skippedCount: Int,
    val durationMs: Long,
    val syncState: String,
    val deletedAt: Long? = null,
) {
    companion object {
        const val MODE_SEQUENTIAL = "SEQUENTIAL"
        const val MODE_RANDOM = "RANDOM"
        const val MODE_WRONG_BOOK = "WRONG_BOOK"
        const val MODE_PRACTICE = "PRACTICE"
    }
}

@Entity(
    tableName = "quiz_answer",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["questionId"]),
        Index(value = ["ownerUserId"]),
        Index(value = ["answeredAt"]),
        Index(value = ["syncState"]),
    ],
)
data class QuizAnswer(
    @PrimaryKey val answerId: String,
    val sessionId: String,
    val questionId: String,
    val ownerUserId: String,
    /** 作答时的题目快照 JSON：改题后历史记录仍可还原 */
    val questionSnapshotJson: String,
    /** 用户作答 JSON */
    val userAnswerJson: String,
    /** 当时的正确答案 JSON */
    val correctAnswerJson: String,
    /** CORRECT / WRONG / SKIPPED / SELF_RATED */
    val result: String,
    /** 简答自评：CORRECT / HALF / WRONG；其它题型为空 */
    val selfRating: String?,
    val askedAt: Long,
    val answeredAt: Long,
    val durationMs: Long,
    val syncState: String,
    val deletedAt: Long? = null,
) {
    companion object {
        const val RESULT_CORRECT = "CORRECT"
        const val RESULT_WRONG = "WRONG"
        const val RESULT_SKIPPED = "SKIPPED"
        const val RESULT_SELF_RATED = "SELF_RATED"
        /** 题目暂无标准答案：不判对错，也不进错题本 */
        const val RESULT_UNGRADED = "UNGRADED"

        const val SELF_CORRECT = "CORRECT"
        const val SELF_HALF = "HALF"
        const val SELF_WRONG = "WRONG"
    }
}

@Entity(
    tableName = "quiz_wrong_item",
    indices = [
        Index(value = ["ownerUserId"]),
        Index(value = ["questionId"]),
        Index(value = ["mastered"]),
        Index(value = ["syncState"]),
    ],
)
data class QuizWrongItem(
    @PrimaryKey val wrongId: String,
    val ownerUserId: String,
    val questionId: String,
    val bankId: String,
    val lastAnswerId: String?,
    val wrongCount: Int,
    val correctStreak: Int,
    val mastered: Boolean,
    val masteredAt: Long?,
    /** 下次建议复习时刻（用于后续间隔复习） */
    val nextReviewAt: Long?,
    /** 业务更新时间（epoch ms），云端同步用 */
    val updatedAtMs: Long,
    val updatedAt: Long,
    val syncState: String,
    val deletedAt: Long? = null,
)

@Entity(
    tableName = "quiz_favorite",
    indices = [
        Index(value = ["ownerUserId"]),
        Index(value = ["questionId"]),
        Index(value = ["syncState"]),
    ],
)
data class QuizFavorite(
    @PrimaryKey val favoriteId: String,
    val ownerUserId: String,
    val questionId: String,
    val createdAt: Long,
    val syncState: String,
    val deletedAt: Long? = null,
)

@Entity(
    tableName = "quiz_import_batch",
    indices = [
        Index(value = ["ownerUserId"]),
        Index(value = ["createdAt"]),
    ],
)
data class QuizImportBatch(
    @PrimaryKey val batchId: String,
    val ownerUserId: String,
    val fileName: String,
    val fileType: String,
    val totalRows: Int,
    val successRows: Int,
    val failedRows: Int,
    /** 错误报告 JSON：[{"row":3,"message":"..."}] */
    val errorReportJson: String,
    val createdAt: Long,
)

/**
 * 学习通课程黑名单：按课程记录不想生成题库的作业/考试。
 *
 * 生成课程题库与同步更新时都会跳过这些任务，避免无用的作业/考试混进题库。
 * 键是任务的稳定标识（`CHAOXING:{courseId}:{kind}:{workId|examId}`），
 * 与题库/题目来源标识同源，学习通链接里的 enc 刷新变化不影响匹配。
 */
@Entity(
    tableName = "chaoxing_task_blacklist",
    indices = [
        Index(value = ["ownerUserId", "courseId"]),
    ],
)
data class ChaoxingTaskBlacklist(
    @PrimaryKey val blacklistId: String,
    val ownerUserId: String,
    val courseId: String,
    val taskKey: String,
    val courseName: String,
    val kind: String,
    val title: String,
    val createdAt: Long,
)

@Entity(
    tableName = "quiz_share",
    indices = [
        Index(value = ["ownerUserId"]),
        Index(value = ["shareCode"], unique = true),
        Index(value = ["bankId"]),
        Index(value = ["syncState"]),
    ],
)
data class QuizShare(
    @PrimaryKey val shareId: String,
    val ownerUserId: String,
    val bankId: String,
    /** 唯一短码，供其他用户导入副本 */
    val shareCode: String,
    /** PUBLIC / LINK */
    val visibility: String,
    val expiresAt: Long?,
    val revokedAt: Long?,
    val createdAt: Long,
    val syncState: String,
    val deletedAt: Long? = null,
) {
    companion object {
        const val VISIBILITY_PUBLIC = "PUBLIC"
        const val VISIBILITY_LINK = "LINK"
    }
}
