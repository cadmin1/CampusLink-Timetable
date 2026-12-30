package cn.campuslink.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface QuizBankDao {
    /** 我的题库：包含通过公共题库/分享码导入的题库（导入后就是自己的题库，不再单独分区） */
    @Query("SELECT * FROM quiz_bank WHERE ownerUserId = :owner AND deletedAt IS NULL ORDER BY updatedAt DESC")
    fun observeBanks(owner: String): Flow<List<QuizBank>>

    @Query("SELECT * FROM quiz_bank WHERE ownerUserId = :owner AND deletedAt IS NULL ORDER BY updatedAt DESC")
    suspend fun banks(owner: String): List<QuizBank>

    /** 按来源标识查重（如 PUBLIC:<bankId> / SHARE:<shareCode>），防止同一题库被重复导入 */
    @Query("SELECT * FROM quiz_bank WHERE ownerUserId = :owner AND sourceShareId = :sourceId AND deletedAt IS NULL LIMIT 1")
    suspend fun findBySource(owner: String, sourceId: String): QuizBank?

    /** 自动生成题库按稳定来源标识查找（同一作业/考试重复同步时复用同一个题库） */
    @Query("SELECT * FROM quiz_bank WHERE ownerUserId = :owner AND sourceKey = :sourceKey AND deletedAt IS NULL LIMIT 1")
    suspend fun findBySourceKey(owner: String, sourceKey: String): QuizBank?

    @Query("SELECT * FROM quiz_bank WHERE bankId = :id LIMIT 1")
    suspend fun findById(id: String): QuizBank?

    @Upsert
    suspend fun upsert(bank: QuizBank)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(banks: List<QuizBank>)

    @Query("UPDATE quiz_bank SET deletedAt = :now, updatedAt = :now, syncState = 'PENDING_UPLOAD' WHERE bankId = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("SELECT * FROM quiz_bank WHERE ownerUserId = :owner AND syncState IN ('PENDING_UPLOAD','FAILED_RETRY')")
    suspend fun pendingUpload(owner: String): List<QuizBank>

    @Query("UPDATE quiz_bank SET syncState = 'SYNCED' WHERE bankId = :id")
    suspend fun markSynced(id: String)

    @Query("UPDATE quiz_bank SET syncState = 'FAILED_RETRY' WHERE bankId = :id")
    suspend fun markFailed(id: String)
}

@Dao
interface QuizQuestionDao {
    @Query("SELECT * FROM quiz_question WHERE bankId = :bankId AND ownerUserId = :owner AND deletedAt IS NULL ORDER BY createdAt ASC")
    fun observeByBank(bankId: String, owner: String): Flow<List<QuizQuestion>>

    /** 任意题目表变化时触发（用于刷新各题库题数） */
    @Query("SELECT COUNT(*) FROM quiz_question WHERE deletedAt IS NULL")
    fun observeAllCounts(): Flow<Int>

    @Query("SELECT * FROM quiz_question WHERE bankId = :bankId AND ownerUserId = :owner AND deletedAt IS NULL ORDER BY createdAt ASC")
    suspend fun byBank(bankId: String, owner: String): List<QuizQuestion>

    @Query("SELECT * FROM quiz_question WHERE bankId = :bankId AND ownerUserId = :owner AND deletedAt IS NULL ORDER BY createdAt ASC LIMIT :limit")
    suspend fun byBankLimit(bankId: String, owner: String, limit: Int): List<QuizQuestion>

    @Query("SELECT * FROM quiz_question WHERE questionId = :id LIMIT 1")
    suspend fun findById(id: String): QuizQuestion?

    @Query("SELECT * FROM quiz_question WHERE ownerUserId = :owner AND questionId IN (:ids) AND deletedAt IS NULL")
    suspend fun byIds(owner: String, ids: List<String>): List<QuizQuestion>

    @Query("SELECT COUNT(*) FROM quiz_question WHERE bankId = :bankId AND ownerUserId = :owner AND deletedAt IS NULL")
    suspend fun countByBank(bankId: String, owner: String): Int

    @Query("SELECT * FROM quiz_question WHERE bankId = :bankId AND ownerUserId = :owner AND sourceHash = :hash AND deletedAt IS NULL LIMIT 1")
    suspend fun findByHash(bankId: String, owner: String, hash: String): QuizQuestion?

    /** 自动生成题目按稳定来源标识查找（用于增量更新） */
    @Query("SELECT * FROM quiz_question WHERE bankId = :bankId AND ownerUserId = :owner AND sourceKey = :sourceKey LIMIT 1")
    suspend fun findBySourceKey(bankId: String, owner: String, sourceKey: String): QuizQuestion?

    @Query("SELECT * FROM quiz_question WHERE bankId = :bankId AND ownerUserId = :owner")
    suspend fun allByBankIncludingDeleted(bankId: String, owner: String): List<QuizQuestion>

    @Query("SELECT * FROM quiz_question WHERE bankId = :bankId AND ownerUserId = :owner AND source = :source AND deletedAt IS NULL ORDER BY createdAt ASC")
    suspend fun byBankAndSource(bankId: String, owner: String, source: String): List<QuizQuestion>

    @Upsert
    suspend fun upsert(question: QuizQuestion)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(questions: List<QuizQuestion>)

    @Query("UPDATE quiz_question SET deletedAt = :now, updatedAt = :now, syncState = 'PENDING_UPLOAD' WHERE questionId = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("SELECT * FROM quiz_question WHERE ownerUserId = :owner AND syncState IN ('PENDING_UPLOAD','FAILED_RETRY')")
    suspend fun pendingUpload(owner: String): List<QuizQuestion>

    @Query("UPDATE quiz_question SET syncState = 'SYNCED' WHERE questionId = :id")
    suspend fun markSynced(id: String)

    @Query("UPDATE quiz_question SET syncState = 'FAILED_RETRY' WHERE questionId = :id")
    suspend fun markFailed(id: String)

    @Query("SELECT * FROM quiz_question WHERE ownerUserId = :owner AND deletedAt IS NULL AND stem LIKE '%' || :keyword || '%' ORDER BY updatedAt DESC LIMIT 200")
    suspend fun search(owner: String, keyword: String): List<QuizQuestion>
}

@Dao
interface QuizSessionDao {
    @Query("SELECT * FROM quiz_session WHERE ownerUserId = :owner AND deletedAt IS NULL ORDER BY startedAt DESC")
    fun observeSessions(owner: String): Flow<List<QuizSession>>

    @Query("SELECT * FROM quiz_session WHERE ownerUserId = :owner AND deletedAt IS NULL ORDER BY startedAt DESC LIMIT 100")
    suspend fun recent(owner: String): List<QuizSession>

    @Query("SELECT * FROM quiz_session WHERE sessionId = :id LIMIT 1")
    suspend fun findById(id: String): QuizSession?

    @Upsert
    suspend fun upsert(session: QuizSession)

    @Query("SELECT * FROM quiz_session WHERE ownerUserId = :owner AND syncState IN ('PENDING_UPLOAD','FAILED_RETRY')")
    suspend fun pendingUpload(owner: String): List<QuizSession>

    @Query("UPDATE quiz_session SET syncState = 'SYNCED' WHERE sessionId = :id")
    suspend fun markSynced(id: String)

    @Query("UPDATE quiz_session SET syncState = 'FAILED_RETRY' WHERE sessionId = :id")
    suspend fun markFailed(id: String)
}

@Dao
interface QuizAnswerDao {
    @Query("SELECT * FROM quiz_answer WHERE sessionId = :sessionId AND deletedAt IS NULL ORDER BY answeredAt ASC")
    suspend fun bySession(sessionId: String): List<QuizAnswer>

    @Query("SELECT * FROM quiz_answer WHERE sessionId = :sessionId AND deletedAt IS NULL ORDER BY answeredAt ASC")
    fun observeBySession(sessionId: String): Flow<List<QuizAnswer>>

    @Query("SELECT * FROM quiz_answer WHERE ownerUserId = :owner AND deletedAt IS NULL ORDER BY answeredAt DESC LIMIT 500")
    fun observeRecent(owner: String): Flow<List<QuizAnswer>>

    @Query("SELECT * FROM quiz_answer WHERE ownerUserId = :owner AND deletedAt IS NULL")
    suspend fun allByOwner(owner: String): List<QuizAnswer>

    @Query("SELECT * FROM quiz_answer WHERE questionId = :questionId AND deletedAt IS NULL ORDER BY answeredAt DESC LIMIT 20")
    suspend fun historyFor(questionId: String): List<QuizAnswer>

    @Query("SELECT * FROM quiz_answer WHERE answerId = :id LIMIT 1")
    suspend fun findById(id: String): QuizAnswer?

    @Query("SELECT COUNT(*) FROM quiz_answer WHERE ownerUserId = :owner AND deletedAt IS NULL AND answeredAt >= :since AND result IN ('CORRECT','WRONG')")
    suspend fun countSince(owner: String, since: Long): Int

    @Query("SELECT COUNT(*) FROM quiz_answer WHERE ownerUserId = :owner AND deletedAt IS NULL AND answeredAt >= :since AND result = 'CORRECT'")
    suspend fun correctSince(owner: String, since: Long): Int

    @Upsert
    suspend fun upsert(answer: QuizAnswer)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(answers: List<QuizAnswer>)

    @Query("UPDATE quiz_answer SET deletedAt = :now, syncState = 'PENDING_UPLOAD' WHERE answerId = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("SELECT * FROM quiz_answer WHERE ownerUserId = :owner AND syncState IN ('PENDING_UPLOAD','FAILED_RETRY')")
    suspend fun pendingUpload(owner: String): List<QuizAnswer>

    @Query("UPDATE quiz_answer SET syncState = 'SYNCED' WHERE answerId = :id")
    suspend fun markSynced(id: String)

    @Query("UPDATE quiz_answer SET syncState = 'FAILED_RETRY' WHERE answerId = :id")
    suspend fun markFailed(id: String)
}

@Dao
interface QuizWrongDao {
    @Query("SELECT * FROM quiz_wrong_item WHERE ownerUserId = :owner AND deletedAt IS NULL AND mastered = 0 ORDER BY updatedAt DESC")
    fun observeUnmastered(owner: String): Flow<List<QuizWrongItem>>

    @Query("SELECT * FROM quiz_wrong_item WHERE ownerUserId = :owner AND deletedAt IS NULL ORDER BY updatedAt DESC")
    fun observeAll(owner: String): Flow<List<QuizWrongItem>>

    @Query("SELECT * FROM quiz_wrong_item WHERE ownerUserId = :owner AND questionId = :questionId AND deletedAt IS NULL LIMIT 1")
    suspend fun findByQuestion(owner: String, questionId: String): QuizWrongItem?

    @Query("SELECT * FROM quiz_wrong_item WHERE wrongId = :id LIMIT 1")
    suspend fun findById(id: String): QuizWrongItem?

    @Upsert
    suspend fun upsert(item: QuizWrongItem)

    @Query("UPDATE quiz_wrong_item SET questionId = :newQuestionId WHERE wrongId = :wrongId")
    suspend fun reassignQuestion(wrongId: String, newQuestionId: String)

    @Query("SELECT * FROM quiz_wrong_item WHERE ownerUserId = :owner AND bankId = :bankId AND deletedAt IS NULL")
    suspend fun byBank(owner: String, bankId: String): List<QuizWrongItem>

    @Query("UPDATE quiz_wrong_item SET questionId = :newQuestionId, deletedAt = NULL, updatedAt = :now, updatedAtMs = :now, syncState = 'PENDING_UPLOAD' WHERE wrongId = :wrongId")
    suspend fun reassignQuestionRevive(wrongId: String, newQuestionId: String, now: Long)

    @Query("SELECT * FROM quiz_wrong_item WHERE ownerUserId = :owner AND questionId IN (:questionIds) AND deletedAt IS NULL")
    suspend fun byQuestions(owner: String, questionIds: List<String>): List<QuizWrongItem>

    @Query("UPDATE quiz_wrong_item SET mastered = :mastered, masteredAt = :at, updatedAt = :now, updatedAtMs = :now, syncState = 'PENDING_UPLOAD' WHERE wrongId = :id")
    suspend fun setMastered(id: String, mastered: Boolean, at: Long?, now: Long)

    @Query("DELETE FROM quiz_wrong_item WHERE wrongId = :id")
    suspend fun hardDelete(id: String)

    @Query("UPDATE quiz_wrong_item SET deletedAt = :now, updatedAt = :now, updatedAtMs = :now, syncState = 'PENDING_UPLOAD' WHERE wrongId = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("SELECT * FROM quiz_wrong_item WHERE ownerUserId = :owner AND syncState IN ('PENDING_UPLOAD','FAILED_RETRY')")
    suspend fun pendingUpload(owner: String): List<QuizWrongItem>

    @Query("UPDATE quiz_wrong_item SET syncState = 'SYNCED' WHERE wrongId = :id")
    suspend fun markSynced(id: String)

    @Query("UPDATE quiz_wrong_item SET syncState = 'FAILED_RETRY' WHERE wrongId = :id")
    suspend fun markFailed(id: String)
}

@Dao
interface QuizFavoriteDao {
    @Query("SELECT * FROM quiz_favorite WHERE ownerUserId = :owner AND deletedAt IS NULL ORDER BY createdAt DESC")
    fun observeAll(owner: String): Flow<List<QuizFavorite>>

    /** 只看有效收藏（deletedAt 为空） */
    @Query("SELECT * FROM quiz_favorite WHERE ownerUserId = :owner AND questionId = :questionId AND deletedAt IS NULL LIMIT 1")
    suspend fun find(owner: String, questionId: String): QuizFavorite?

    /** 不看 deletedAt：用于复活已被软删的收藏（避免重复建行） */
    @Query("SELECT * FROM quiz_favorite WHERE ownerUserId = :owner AND questionId = :questionId ORDER BY createdAt DESC LIMIT 1")
    suspend fun findAny(owner: String, questionId: String): QuizFavorite?

    @Query("SELECT * FROM quiz_favorite WHERE favoriteId = :id LIMIT 1")
    suspend fun findById(id: String): QuizFavorite?

    @Upsert
    suspend fun upsert(favorite: QuizFavorite)

    @Query("SELECT * FROM quiz_favorite WHERE ownerUserId = :owner AND questionId IN (:questionIds)")
    suspend fun allByQuestions(owner: String, questionIds: List<String>): List<QuizFavorite>

    @Query("UPDATE quiz_favorite SET questionId = :newQuestionId, deletedAt = NULL, syncState = 'PENDING_UPLOAD' WHERE favoriteId = :favoriteId")
    suspend fun reassignQuestion(favoriteId: String, newQuestionId: String)

    @Query("UPDATE quiz_favorite SET deletedAt = :now, syncState = 'PENDING_UPLOAD' WHERE favoriteId = :id")
    suspend fun softDelete(id: String, now: Long)

    @Query("SELECT * FROM quiz_favorite WHERE ownerUserId = :owner AND syncState IN ('PENDING_UPLOAD','FAILED_RETRY')")
    suspend fun pendingUpload(owner: String): List<QuizFavorite>

    @Query("UPDATE quiz_favorite SET syncState = 'SYNCED' WHERE favoriteId = :id")
    suspend fun markSynced(id: String)

    @Query("UPDATE quiz_favorite SET syncState = 'FAILED_RETRY' WHERE favoriteId = :id")
    suspend fun markFailed(id: String)
}

@Dao
interface QuizImportBatchDao {
    @Query("SELECT * FROM quiz_import_batch WHERE ownerUserId = :owner ORDER BY createdAt DESC LIMIT 50")
    fun observeRecent(owner: String): Flow<List<QuizImportBatch>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(batch: QuizImportBatch)
}

@Dao
interface ChaoxingTaskBlacklistDao {
    @Query("SELECT * FROM chaoxing_task_blacklist WHERE ownerUserId = :owner AND courseId = :courseId ORDER BY createdAt DESC")
    suspend fun byCourse(owner: String, courseId: String): List<ChaoxingTaskBlacklist>

    @Query("SELECT * FROM chaoxing_task_blacklist WHERE ownerUserId = :owner ORDER BY createdAt DESC")
    suspend fun all(owner: String): List<ChaoxingTaskBlacklist>

    @Query("SELECT * FROM chaoxing_task_blacklist WHERE ownerUserId = :owner ORDER BY createdAt DESC")
    fun observeByOwner(owner: String): Flow<List<ChaoxingTaskBlacklist>>

    @Query("SELECT taskKey FROM chaoxing_task_blacklist WHERE ownerUserId = :owner AND courseId = :courseId")
    suspend fun taskKeysOfCourse(owner: String, courseId: String): List<String>

    @Upsert
    suspend fun upsert(item: ChaoxingTaskBlacklist)

    @Upsert
    suspend fun upsertAll(items: List<ChaoxingTaskBlacklist>)

    @Query("DELETE FROM chaoxing_task_blacklist WHERE ownerUserId = :owner AND taskKey = :taskKey")
    suspend fun remove(owner: String, taskKey: String)

    @Query("DELETE FROM chaoxing_task_blacklist WHERE ownerUserId = :owner AND courseId = :courseId")
    suspend fun clearCourse(owner: String, courseId: String)
}

@Dao
interface QuizShareDao {
    @Query("SELECT * FROM quiz_share WHERE ownerUserId = :owner AND deletedAt IS NULL ORDER BY createdAt DESC")
    fun observeByOwner(owner: String): Flow<List<QuizShare>>

    @Query("SELECT * FROM quiz_share WHERE shareCode = :code AND revokedAt IS NULL AND deletedAt IS NULL LIMIT 1")
    suspend fun findByCode(code: String): QuizShare?

    @Query("SELECT * FROM quiz_share WHERE bankId = :bankId AND deletedAt IS NULL ORDER BY createdAt DESC LIMIT 1")
    suspend fun findByBank(bankId: String): QuizShare?

    @Query("SELECT * FROM quiz_share WHERE shareId = :id LIMIT 1")
    suspend fun findById(id: String): QuizShare?

    @Upsert
    suspend fun upsert(share: QuizShare)

    @Query("SELECT * FROM quiz_share WHERE ownerUserId = :owner AND syncState IN ('PENDING_UPLOAD','FAILED_RETRY')")
    suspend fun pendingUpload(owner: String): List<QuizShare>

    @Query("UPDATE quiz_share SET syncState = 'SYNCED' WHERE shareId = :id")
    suspend fun markSynced(id: String)

    @Query("UPDATE quiz_share SET syncState = 'FAILED_RETRY' WHERE shareId = :id")
    suspend fun markFailed(id: String)

    @Query("UPDATE quiz_share SET revokedAt = :now, syncState = 'PENDING_UPLOAD' WHERE shareId = :id")
    suspend fun revoke(id: String, now: Long)
}
