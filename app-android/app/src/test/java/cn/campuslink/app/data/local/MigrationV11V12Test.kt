package cn.campuslink.app.data.local

import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v11 → v12 迁移：新增刷题模块 8 张表。
 *
 * 纯新增表，用户已有的课表/待办/学习通数据一条都不能丢，
 * 且新表可以正常写入。用 sqlite-jdbc 真跑一遍。
 */
class MigrationV11V12Test {

    private lateinit var db: java.sql.Connection

    private fun createSqlOf(version: Int): List<String> {
        val text = javaClass.getResourceAsStream("/schemas/$version.json")
            ?.bufferedReader()?.readText()
            ?: error("找不到 v$version schema 导出")
        val entities = JSONObject(text).getJSONObject("database").getJSONArray("entities")
        return (0 until entities.length()).map { i ->
            val e = entities.getJSONObject(i)
            e.getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName"))
        }
    }

    @Before
    fun setUp() {
        Class.forName("org.sqlite.JDBC")
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        createSqlOf(11).forEach { db.createStatement().executeUpdate(it) }

        db.createStatement().executeUpdate(
            """
            INSERT INTO local_entry (
                entryId, termId, courseCode, courseName, teachingClassCode,
                teacherName, dayOfWeek, periodStart, periodEnd, startTime, endTime,
                weekPattern, weekNumbers, classroomRaw, note, color, source,
                serverVersion, syncState, updatedAt, deletedAt
            ) VALUES (
                'TTE-1', 'TRM-1', 'C1', '高等数学', NULL,
                '张老师', 1, 1, 2, NULL, NULL,
                'ALL', NULL, '教三201', NULL, NULL, 'MANUAL',
                0, 'SYNCED', 1000, NULL
            )
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO local_todo (
                todoId, title, detail, dueDate, dueTime, priority, done, doneAt,
                courseName, remindMinutes, termId, createdAt, updatedAt, syncState
            ) VALUES (
                'TD-1', '交实验报告', NULL, '2026-10-20', '18:00', 1, 0, NULL,
                '高等数学', 30, NULL, 1000, 1000, 'SYNCED'
            )
            """.trimIndent(),
        )
    }

    private fun countTable(table: String): Int {
        val rs = db.createStatement().executeQuery("SELECT COUNT(*) FROM `$table`")
        rs.next()
        return rs.getInt(1)
    }

    @Test
    fun `迁移后所有刷题表存在且可写`() {
        MigrationV11V12.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_bank (bankId, ownerUserId, name, description, visibility,
                sourceShareId, sourceAuthorId, createdAt, updatedAt, syncState, deletedAt)
            VALUES ('QB-1', '__local__', '测试题库', NULL, 'PRIVATE', NULL, NULL, 1000, 1000, 'PENDING_UPLOAD', NULL)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_question (questionId, bankId, ownerUserId, type, stem,
                optionsJson, answerJson, analysis, tagsJson, difficulty, source, sourceHash,
                createdAt, updatedAt, syncState, deletedAt)
            VALUES ('QQ-1', 'QB-1', '__local__', 'SINGLE', '1+1=?',
                NULL, '["B"]', NULL, NULL, 1, 'MANUAL', 'h1', 1000, 1000, 'PENDING_UPLOAD', NULL)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_session (sessionId, ownerUserId, bankId, mode, startedAt,
                finishedAt, totalCount, correctCount, wrongCount, skippedCount, durationMs, syncState, deletedAt)
            VALUES ('QS-1', '__local__', 'QB-1', 'SEQUENTIAL', 1000, NULL, 1, 0, 0, 0, 0, 'PENDING_UPLOAD', NULL)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_answer (answerId, sessionId, questionId, ownerUserId,
                questionSnapshotJson, userAnswerJson, correctAnswerJson, result, selfRating,
                askedAt, answeredAt, durationMs, syncState, deletedAt)
            VALUES ('QA-1', 'QS-1', 'QQ-1', '__local__', '{}', '["A"]', '["B"]', 'WRONG', NULL,
                1000, 2000, 1000, 'PENDING_UPLOAD', NULL)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_wrong_item (wrongId, ownerUserId, questionId, bankId, lastAnswerId,
                wrongCount, correctStreak, mastered, masteredAt, nextReviewAt, updatedAtMs,
                updatedAt, syncState, deletedAt)
            VALUES ('QW-1', '__local__', 'QQ-1', 'QB-1', 'QA-1', 1, 0, 0, NULL, 9000, 2000,
                2000, 'PENDING_UPLOAD', NULL)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_favorite (favoriteId, ownerUserId, questionId, createdAt, syncState, deletedAt)
            VALUES ('QF-1', '__local__', 'QQ-1', 1000, 'PENDING_UPLOAD', NULL)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_import_batch (batchId, ownerUserId, fileName, fileType, totalRows,
                successRows, failedRows, errorReportJson, createdAt)
            VALUES ('QI-1', '__local__', 'a.csv', 'CSV', 1, 1, 0, '[]', 1000)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_share (shareId, ownerUserId, bankId, shareCode, visibility,
                expiresAt, revokedAt, createdAt, syncState, deletedAt)
            VALUES ('QSH-1', '__local__', 'QB-1', 'ABCD2345', 'PUBLIC', NULL, NULL, 1000, 'PENDING_UPLOAD', NULL)
            """.trimIndent(),
        )

        assertEquals(1, countTable("quiz_bank"))
        assertEquals(1, countTable("quiz_question"))
        assertEquals(1, countTable("quiz_session"))
        assertEquals(1, countTable("quiz_answer"))
        assertEquals(1, countTable("quiz_wrong_item"))
        assertEquals(1, countTable("quiz_favorite"))
        assertEquals(1, countTable("quiz_import_batch"))
        assertEquals(1, countTable("quiz_share"))
    }

    @Test
    fun `原有课表与待办一条都没丢`() {
        MigrationV11V12.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(1, countTable("local_entry"))
        assertEquals(1, countTable("local_todo"))
        val rs = db.createStatement().executeQuery("SELECT courseName FROM local_entry WHERE entryId = 'TTE-1'")
        rs.next()
        assertEquals("高等数学", rs.getString(1))
    }

    @Test
    fun `迁移可以重复执行`() {
        MigrationV11V12.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        // 第二次执行全部 IF NOT EXISTS，不应报错
        MigrationV11V12.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertTrue(countTable("quiz_bank") == 0)
    }
}
