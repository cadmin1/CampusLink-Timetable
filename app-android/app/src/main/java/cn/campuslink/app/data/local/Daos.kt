package cn.campuslink.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TimetableDao {

    /** 课程表是本地优先：所有读取都直接来自 Room，不等待网络 */
    @Query(
        "SELECT * FROM local_entry WHERE termId = :termId AND deletedAt IS NULL " +
            "ORDER BY dayOfWeek ASC, periodStart ASC",
    )
    fun observeByTerm(termId: String): Flow<List<LocalEntry>>

    @Query("SELECT * FROM local_entry WHERE entryId = :entryId LIMIT 1")
    suspend fun findById(entryId: String): LocalEntry?

    /**
     * 待上传的有效课程。
     *
     * **必须排除 CONFLICT**：冲突条目是"用户还没决定保留哪一份"的中间状态，
     * 自动上传会悄悄覆盖另一台设备的版本 —— 而"冲突不自动合并、交给用户决定"
     * 是本应用对用户的承诺（见 TimetableRepository 类注释第 3 条）。
     * 排除后冲突行只留在本地，等用户做出选择才重新进入上传队列。
     */
    @Query(
        "SELECT * FROM local_entry WHERE syncState IN ('PENDING_UPLOAD', 'FAILED_RETRY') " +
            "AND deletedAt IS NULL",
    )
    suspend fun pendingUpload(): List<LocalEntry>

    /**
     * 待上传的**软删行**（墓碑）。
     *
     * 为什么要单独一个查询：pendingUpload 带 `deletedAt IS NULL`，
     * 排除了软删的行 —— 结果是**删除永远不会同步到云端**，
     * 换设备后被删的课又冒出来。软删行必须单独拿出来上传（带 deleted_at）。
     */
    @Query("SELECT * FROM local_entry WHERE syncState = 'PENDING_UPLOAD' AND deletedAt IS NOT NULL")
    suspend fun pendingDeletions(): List<LocalEntry>

    @Query("SELECT COUNT(*) FROM local_entry WHERE termId = :termId AND deletedAt IS NULL")
    suspend fun countByTerm(termId: String): Int

    /** 同步取全量（冲突检查用；Flow 版本是给界面渲染的） */
    @Query(
        "SELECT * FROM local_entry WHERE termId = :termId AND deletedAt IS NULL " +
            "ORDER BY dayOfWeek ASC, periodStart ASC",
    )
    suspend fun byTerm(termId: String): List<LocalEntry>

    @Upsert
    suspend fun upsert(entry: LocalEntry)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<LocalEntry>)

    /** 软删除：保留行、置 deletedAt 与 syncState，供同步队列处理 */
    @Query(
        "UPDATE local_entry SET deletedAt = :now, updatedAt = :now, " +
            "syncState = 'PENDING_UPLOAD' WHERE entryId = :entryId",
    )
    suspend fun softDelete(entryId: String, now: Long)

    @Query("UPDATE local_entry SET syncState = :state, serverVersion = :version WHERE entryId = :entryId")
    suspend fun markSynced(entryId: String, state: String, version: Int)

    @Query("UPDATE local_entry SET syncState = 'CONFLICT' WHERE entryId = :entryId")
    suspend fun markConflict(entryId: String)

    @Query("DELETE FROM local_entry WHERE entryId = :entryId")
    suspend fun hardDelete(entryId: String)

    /**
     * 清空某学期的全部课程。
     *
     * 「替换导入」用：用户重新导一份课表时，旧的必须先清掉 ——
     * 否则所有行都会被判成"与已有课表冲突"而跳过，一份也导不进去。
     */
    @Query("DELETE FROM local_entry WHERE termId = :termId")
    suspend fun deleteByTerm(termId: String)

    /** 某学期的全部有效条目。提醒排期需要一次性拿到，不能靠 Flow 订阅 */
    @Query("SELECT * FROM local_entry WHERE termId = :termId AND deletedAt IS NULL")
    suspend fun listByTerm(termId: String): List<LocalEntry>
}

@Dao
interface TombstoneDao {
    @Upsert
    suspend fun upsert(tombstone: LocalTombstone)

    @Query("SELECT * FROM local_tombstone WHERE updatedAt > :since")
    suspend fun since(since: Long): List<LocalTombstone>

    /** 全部墓碑（同步时用来把删除也推到云端） */
    @Query("SELECT * FROM local_tombstone")
    suspend fun all(): List<LocalTombstone>

    @Query("SELECT * FROM local_tombstone WHERE entityType = :type")
    suspend fun byType(type: String): List<LocalTombstone>

    @Query("DELETE FROM local_tombstone WHERE entityId = :entityId")
    suspend fun remove(entityId: String)
}

@Dao
interface TermDao {
    @Query("SELECT * FROM local_term ORDER BY sortKey DESC, createdAt DESC")
    fun observeAll(): Flow<List<LocalTerm>>

    @Query("SELECT * FROM local_term ORDER BY sortKey DESC, createdAt DESC")
    suspend fun all(): List<LocalTerm>

    @Query("SELECT * FROM local_term WHERE termId = :termId LIMIT 1")
    suspend fun findById(termId: String): LocalTerm?

    @Query("SELECT * FROM local_term WHERE isCurrent = 1 LIMIT 1")
    suspend fun current(): LocalTerm?

    @Query("SELECT COUNT(*) FROM local_term")
    suspend fun count(): Int

    /** 学期 id 全表唯一：先清掉当前标记再置新的，避免出现两个"当前学期" */
    @Query("UPDATE local_term SET isCurrent = 0")
    suspend fun clearCurrent()

    @Query("UPDATE local_term SET isCurrent = 1 WHERE termId = :termId")
    suspend fun markCurrent(termId: String)

    @Upsert
    suspend fun upsert(term: LocalTerm)

    @Query("SELECT * FROM local_term WHERE syncState IN ('PENDING_UPLOAD', 'FAILED_RETRY')")
    suspend fun pendingUpload(): List<LocalTerm>

    @Query("UPDATE local_term SET syncState = :state WHERE termId = :termId")
    suspend fun markSynced(termId: String, state: String)

    @Query("DELETE FROM local_term WHERE termId = :termId")
    suspend fun delete(termId: String)

    /** 已存在的课程里用到的学期 id（用于老数据补建学期记录） */
    @Query("SELECT DISTINCT termId FROM local_entry")
    suspend fun distinctEntryTerms(): List<String>
}

@Dao
interface OverrideDao {
    @Query("SELECT * FROM local_override WHERE entryId = :entryId ORDER BY date ASC")
    suspend fun forEntry(entryId: String): List<LocalOverride>

    @Query("SELECT * FROM local_override ORDER BY date ASC")
    fun observeAll(): Flow<List<LocalOverride>>

    @Query("SELECT * FROM local_override ORDER BY date ASC")
    suspend fun all(): List<LocalOverride>

    /** 待上传的调课记录 */
    @Query("SELECT * FROM local_override WHERE syncState IN ('PENDING_UPLOAD', 'FAILED_RETRY')")
    suspend fun pendingUpload(): List<LocalOverride>

    @Query("UPDATE local_override SET syncState = :state WHERE overrideId = :id")
    suspend fun markSynced(id: String, state: String)

    /** 同一次课次只保留一条调整记录，重复设置视为覆盖 */
    @Query("SELECT * FROM local_override WHERE entryId = :entryId AND date = :date LIMIT 1")
    suspend fun find(entryId: String, date: String): LocalOverride?

    @Upsert
    suspend fun upsert(override: LocalOverride)

    @Query("DELETE FROM local_override WHERE overrideId = :overrideId")
    suspend fun delete(overrideId: String)

    /** 删课程时把它的调课记录一起清掉，避免留下悬空数据 */
    @Query("DELETE FROM local_override WHERE entryId = :entryId")
    suspend fun deleteForEntry(entryId: String)

    /**
     * 某门课的全部调课记录（含已同步的）。
     * 删课程前要先给它们逐条写墓碑，否则下次同步会把调课"复活"。
     */
    @Query("SELECT * FROM local_override WHERE entryId = :entryId")
    suspend fun listByEntry(entryId: String): List<LocalOverride>
}

/**
 * 自建作息表。
 *
 * 排序按创建时间倒序：新建的排在最前，用户刚建完就能看到它。
 */
@Dao
interface ScheduleDao {
    @Query("SELECT * FROM local_schedule ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<LocalSchedule>>

    @Query("SELECT * FROM local_schedule ORDER BY createdAt DESC")
    suspend fun all(): List<LocalSchedule>

    @Query("SELECT * FROM local_schedule WHERE syncState IN ('PENDING_UPLOAD', 'FAILED_RETRY')")
    suspend fun pendingUpload(): List<LocalSchedule>

    @Query("UPDATE local_schedule SET syncState = :state WHERE scheduleId = :id")
    suspend fun markSynced(id: String, state: String)

    @Query("SELECT * FROM local_schedule WHERE scheduleId = :id LIMIT 1")
    suspend fun findById(id: String): LocalSchedule?

    @Upsert
    suspend fun upsert(schedule: LocalSchedule)

    @Query("DELETE FROM local_schedule WHERE scheduleId = :id")
    suspend fun delete(id: String)
}

/**
 * 待办事项。
 *
 * 排序刻意写成"未完成在前 + 有截止的在前 + 截止早的在前 + 优先级高的在前"：
 * 待办列表的价值全在**顺序**上 —— 顺序错了，用户就得自己在一堆条目里找
 * 哪件最要紧，那还不如记在纸上。
 */
@Dao
interface TodoDao {
    @Query(
        """
        SELECT * FROM local_todo
        ORDER BY done ASC,
                 dueDate IS NULL ASC,
                 dueDate ASC,
                 dueTime IS NULL ASC,
                 dueTime ASC,
                 priority DESC,
                 createdAt DESC
        """,
    )
    fun observeAll(): Flow<List<LocalTodo>>

    @Query("SELECT * FROM local_todo WHERE todoId = :id LIMIT 1")
    suspend fun findById(id: String): LocalTodo?

    @Query("SELECT * FROM local_todo")
    suspend fun all(): List<LocalTodo>

    /**
     * 未完成且带截止日期的待办。
     *
     * 常驻通知每 20 秒刷新一次，用它代替 `all()`：
     * 没有截止日期的待办永远进不了"未来 8 小时"窗口，已完成的同理 ——
     * 让数据库按条件过滤，比每 20 秒把整表搬进内存再筛省得多。
     */
    @Query(
        "SELECT * FROM local_todo WHERE done = 0 AND dueDate IS NOT NULL",
    )
    suspend fun openWithDueDate(): List<LocalTodo>

    @Query("SELECT * FROM local_todo WHERE syncState IN ('PENDING_UPLOAD', 'FAILED_RETRY')")
    suspend fun pendingUpload(): List<LocalTodo>

    @Query("UPDATE local_todo SET syncState = :state WHERE todoId = :id")
    suspend fun markSynced(id: String, state: String)

    @Query("SELECT * FROM local_todo WHERE done = 0 AND dueDate = :date ORDER BY dueTime IS NULL, dueTime, priority DESC")
    suspend fun forDate(date: String): List<LocalTodo>

    @Upsert
    suspend fun upsert(todo: LocalTodo)

    @Query("DELETE FROM local_todo WHERE todoId = :id")
    suspend fun delete(id: String)

    @Query(
        "UPDATE local_todo SET done = :done, doneAt = :at, updatedAt = :now, " +
            "syncState = 'PENDING_UPLOAD' WHERE todoId = :id",
    )
    suspend fun setDone(id: String, done: Boolean, at: Long?, now: Long)
}

// ======================================================================
// 学习中心
// ======================================================================

@Dao
interface ChaoxingDao {

    /**
     * 待完成的作业/考试，按截止时间排。
     *
     * 排序规则和待办页保持同一套时间观：
     * 有截止的按截止排，没截止的（多数考试）排在后面而不是最前 ——
     * 没有 deadline 不等于最紧急。
     */
    @Query(
        """
        SELECT * FROM chaoxing_task
        WHERE pending = 1
        ORDER BY deadline IS NULL ASC,
                 deadline ASC,
                 fetchedAt DESC
        """,
    )
    fun observePending(): Flow<List<ChaoxingTask>>

    /** 已完成/已过期。默认折叠，但用户要看历史时得有 */
    @Query(
        """
        SELECT * FROM chaoxing_task
        WHERE pending = 0
        ORDER BY deadline DESC, fetchedAt DESC
        """,
    )
    fun observeDone(): Flow<List<ChaoxingTask>>

    @Query("SELECT * FROM chaoxing_task")
    suspend fun all(): List<ChaoxingTask>

    /**
     * 待交的作业（常驻通知用）。
     *
     * 同 [TodoDao.openWithDueDate]：把"待交 + 是作业"两个条件交给数据库，
     * 每 20 秒的刷新不必再全表扫描。
     */
    @Query(
        "SELECT * FROM chaoxing_task WHERE pending = 1 AND kind = :homeworkKind",
    )
    suspend fun pendingHomework(homeworkKind: String): List<ChaoxingTask>

    @Query("SELECT MAX(fetchedAt) FROM chaoxing_task")
    suspend fun lastFetchedAt(): Long?

    @Query("SELECT * FROM chaoxing_course ORDER BY title ASC")
    suspend fun courses(): List<ChaoxingCourse>

    @Query("SELECT * FROM chaoxing_course ORDER BY title ASC")
    fun observeCourses(): Flow<List<ChaoxingCourse>>

    @Upsert
    suspend fun upsertTasks(tasks: List<ChaoxingTask>)

    @Upsert
    suspend fun upsertCourses(courses: List<ChaoxingCourse>)

    @Query("DELETE FROM chaoxing_course")
    suspend fun clearCourses()

    /**
     * 一次刷新后清掉"这次没再出现、且从未待办"的条目。
     *
     * 不能整表清空再插入：已完成的作业下次刷新可能不再出现在学习通的
     * 待办列表里，清空会让用户的完成记录凭空消失。
     * 只清“已不是待办且本次未出现”的旧数据。
     */
    /**
     * 清掉"本轮抓成功的课里、这次没再出现的已完成作业"。
     *
     * **必须限定 courseIds**：不带限定时，只要本轮解析器没抓回任何课程
     * （学习通改版、302 到登录页被漏判、网络抖动），所有 done 行的
     * fetchedAt 都小于 refreshStart，用户的全部完成记录会被一次清空 ——
     * 而且没有任何提示。宁可留旧数据，也不能抹掉用户的学习记录。
     */
    @Query(
        "DELETE FROM chaoxing_task WHERE pending = 0 AND fetchedAt < :refreshStart " +
            "AND courseId IN (:courseIds)",
    )
    suspend fun pruneStaleDone(refreshStart: Long, courseIds: List<String>)

    /**
     * 清掉"这门课本轮抓取成功、但已经不在待办里"的旧行。
     *
     * 限定 courseIds 是必须的：某门课这次没抓成功时，它的待办一条都
     * 不会刷新 fetchedAt，若不限定就会把整门课的待办误删。
     * 作用有两个：学习通里撤掉的作业不再一直挂着；改过 id 规则后
     * 残留的旧行也能被清掉（否则同一条作业会显示两次）。
     */
    @Query(
        "DELETE FROM chaoxing_task WHERE pending = 1 AND fetchedAt < :refreshStart " +
            "AND courseId IN (:courseIds)",
    )
    suspend fun pruneStalePending(refreshStart: Long, courseIds: List<String>)

    /**
     * 已结课课程的历史记录整门删掉。
     *
     * `pruneStaleDone` 依赖"本轮没再出现"，但已结课的课**本轮根本没抓**，
     * 它们的旧行 fetchedAt 永远不变，光靠它清不掉 —— 2021 年 C 语言课的
     * 24 条作业会一直躺在"已完成"里。所以按课程 id 直接删。
     *
     * `pending = 0` 是硬性限制：[ChaoxingClient] 也保证待办不会被过滤，
     * 万一结课判断错了，用户还没交的作业绝不能跟着一起消失。
     */
    @Query("DELETE FROM chaoxing_task WHERE pending = 0 AND courseId IN (:courseIds)")
    suspend fun deleteDoneOfCourses(courseIds: List<String>)

    @Query("DELETE FROM chaoxing_course WHERE courseId IN (:courseIds)")
    suspend fun deleteCourses(courseIds: List<String>)

    /**
     * 清空全部作业/考试缓存。
     *
     * 登出与会话过期时必须调：作业表按 courseId 归属，pruneStale* 只覆盖
     * "本轮抓到的课"，换账号登录后上一个账号的作业会一直留在库里，
     * 新账号会看到别人的作业和成绩。
     */
    @Query("DELETE FROM chaoxing_task")
    suspend fun clearTasks()

    // ---------------- 章节任务点 ----------------

    /**
     * 还有任务点没做完的章，按"剩得最多的课"排。
     *
     * 先按 courseId 聚在一起（同一门课的章连着出现），再按章节顺序
     * 排 —— 用户脑子里是"这门课的第几章"，不是"全站第几章"。
     */
    @Query(
        """
        SELECT * FROM chaoxing_chapter
        WHERE remaining > 0
        ORDER BY courseName ASC, `order` ASC
        """,
    )
    fun observeOpenChapters(): Flow<List<ChaoxingChapter>>

    @Query("SELECT * FROM chaoxing_chapter")
    suspend fun allChapters(): List<ChaoxingChapter>

    @Upsert
    suspend fun upsertChapters(chapters: List<ChaoxingChapter>)

    /**
     * 清掉本轮没再出现的章。
     *
     * 只清 `fetchedAt < refreshStart` 的：本轮没抓成功的课，
     * 它的章不会刷新时间戳，不这样限定就会把整门课的进度误删。
     */
    @Query(
        "DELETE FROM chaoxing_chapter WHERE fetchedAt < :refreshStart " +
            "AND courseId IN (:courseIds)",
    )
    suspend fun pruneStaleChapters(refreshStart: Long, courseIds: List<String>)

    @Query("DELETE FROM chaoxing_chapter WHERE courseId IN (:courseIds)")
    suspend fun deleteChaptersOfCourses(courseIds: List<String>)

    /**
     * 清掉课程表里已经不存在的课留下的章节。
     *
     * 课程被整门收起（结课）时 [deleteChaptersOfCourses] 会清一次，
     * 但用户可能在旧版本里升级上来 —— 那时库里已经躺着若干门结课的章节。
     * 这条自愈查询不需要知道"哪些课结课了"，只看"这门课还在不在"。
     */
    @Query(
        "DELETE FROM chaoxing_chapter WHERE courseId NOT IN " +
            "(SELECT courseId FROM chaoxing_course)",
    )
    suspend fun deleteOrphanChapters()
}

@Dao
interface StudyCountdownDao {

    @Query("SELECT * FROM study_countdown ORDER BY sortOrder ASC")
    fun observeAll(): Flow<List<StudyCountdown>>

    @Query("SELECT * FROM study_countdown ORDER BY sortOrder ASC")
    suspend fun all(): List<StudyCountdown>

    @Upsert
    suspend fun upsertAll(items: List<StudyCountdown>)

    @Upsert
    suspend fun upsert(item: StudyCountdown)

    @Query("DELETE FROM study_countdown WHERE id = :id")
    suspend fun delete(id: String)
}
