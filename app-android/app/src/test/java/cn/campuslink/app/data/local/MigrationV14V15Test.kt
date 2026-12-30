package cn.campuslink.app.data.local

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.DriverManager

/**
 * v14 → v15：新增学习通课程黑名单表。
 * 既有表与数据必须原样保留，新表可写、索引存在。
 */
class MigrationV14V15Test {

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
        createSqlOf(14).forEach { db.createStatement().executeUpdate(it) }
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_bank (
                bankId, ownerUserId, name, description, visibility, sourceShareId, sourceAuthorId,
                createdAt, updatedAt, syncState, deletedAt, boundCourseName, sourceKey, sourceUrl
            ) VALUES (
                'CB-1', 'u1', '学习通 · 数据结构', '描述', 'PRIVATE', NULL, NULL,
                1000, 2000, 'SYNCED', NULL, '数据结构', 'CHAOXING:COURSE:1', NULL
            )
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO chaoxing_task (
                taskId, courseId, courseName, kind, title, statusRaw, pending, deadline, deadlineRaw,
                detailUrl, fetchedAt, score
            ) VALUES (
                't1', '1', '数据结构', 'HOMEWORK', '第一章作业', '已完成', 0, NULL, NULL,
                'https://mooc1.chaoxing.com/x', 1000, NULL
            )
            """.trimIndent(),
        )
    }

    @Test
    fun createsBlacklistTableAndKeepsExistingData() {
        MigrationV14V15.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        val bank = db.createStatement().executeQuery("SELECT bankId, name, sourceKey FROM quiz_bank WHERE bankId = 'CB-1'")
        assertTrue(bank.next())
        assertEquals("学习通 · 数据结构", bank.getString("name"))
        assertEquals("CHAOXING:COURSE:1", bank.getString("sourceKey"))

        val task = db.createStatement().executeQuery("SELECT taskId, title FROM chaoxing_task WHERE taskId = 't1'")
        assertTrue(task.next())
        assertEquals("第一章作业", task.getString("title"))

        db.createStatement().executeUpdate(
            """
            INSERT INTO chaoxing_task_blacklist
                (blacklistId, ownerUserId, courseId, taskKey, courseName, kind, title, createdAt)
            VALUES ('CBK-1', 'u1', '1', 'CHAOXING:1:HOMEWORK:12345', '数据结构', 'HOMEWORK', '第一章作业', 1000)
            """.trimIndent(),
        )
        val row = db.createStatement().executeQuery(
            "SELECT taskKey, title FROM chaoxing_task_blacklist WHERE ownerUserId = 'u1' AND courseId = '1'",
        )
        assertTrue(row.next())
        assertEquals("CHAOXING:1:HOMEWORK:12345", row.getString("taskKey"))
        assertEquals("第一章作业", row.getString("title"))

        val indexes = mutableSetOf<String>()
        val rs = db.createStatement().executeQuery("SELECT name FROM sqlite_master WHERE type = 'index'")
        while (rs.next()) indexes += rs.getString("name")
        assertTrue("缺少黑名单课程索引", "index_chaoxing_task_blacklist_ownerUserId_courseId" in indexes)
    }
}
