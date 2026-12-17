package cn.campuslink.app.data.local

import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * v10 → v11 迁移：作业表加「得分」列。
 *
 * 这一列是**可空**的 —— 待做的作业没有分数，0 分和"还没批"是两回事。
 * 迁移要保证：老数据的分数是 NULL 而不是 0，其余列一个字都不能动。
 */
class MigrationV10V11Test {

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
        createSqlOf(10).forEach { db.createStatement().executeUpdate(it) }

        db.createStatement().executeUpdate(
            """
            INSERT INTO chaoxing_task (
                taskId, courseId, courseName, kind, title, statusRaw, pending,
                deadline, deadlineRaw, detailUrl, fetchedAt
            ) VALUES (
                'T1', 'C1', '数据结构', 'HOMEWORK', '作业一', '已完成', 0,
                '2026-11-01T23:59', NULL, NULL, 1000
            )
            """.trimIndent(),
        )
    }

    private fun scoreOf(taskId: String): Any? {
        val rs = db.createStatement().executeQuery(
            "SELECT score FROM chaoxing_task WHERE taskId = '$taskId'",
        )
        return if (rs.next()) {
            val v = rs.getInt(1)
            if (rs.wasNull()) null else v
        } else {
            null
        }
    }

    @Test
    fun `迁移后老作业的分数是空而不是零`() {
        MigrationV10V11.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        // 0 分和"还没批"是两件事，这里必须是 NULL
        assertEquals(null, scoreOf("T1"))
    }

    @Test
    fun `迁移后可以写入分数`() {
        MigrationV10V11.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        db.createStatement().executeUpdate(
            "UPDATE chaoxing_task SET score = 88 WHERE taskId = 'T1'",
        )
        assertEquals(88, scoreOf("T1"))
    }

    @Test
    fun `原有列一条都没丢`() {
        MigrationV10V11.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        val rs = db.createStatement().executeQuery(
            "SELECT courseName, title, statusRaw, deadline FROM chaoxing_task WHERE taskId = 'T1'",
        )
        rs.next()
        assertEquals("数据结构", rs.getString(1))
        assertEquals("作业一", rs.getString(2))
        assertEquals("已完成", rs.getString(3))
        assertEquals("2026-11-01T23:59", rs.getString(4))
    }
}
