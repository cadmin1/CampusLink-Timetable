package cn.campuslink.app.data.local

import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v7 → v8 迁移：删掉 AI 学习规划的两张表（`study_plan` / `study_chat`）。
 *
 * ## 为什么要测
 *
 * 去掉 AI 规划后这两张表没有读写方了。留一张没人读写的表只会让
 * 后来的人以为还有用 —— 删掉是对的。但删表属于**破坏性**操作，
 * 边界必须守住：
 *
 *  1. **只删该删的两张** —— `study_countdown`（考研/国考倒计时）与 AI 无关，
 *     还在待办页显示；`chaoxing_task`（学习通作业）是待办页的数据源。
 *     多删一张，用户的东西就没了。
 *  2. **用户数据一条都不能丢** —— 课表、待办、学习通作业都不动。
 *  3. **迁移可以重复执行** —— 全部语句都带 IF EXISTS。
 *
 * 这些都只在真机升级时暴露，所以用 sqlite-jdbc 真跑一遍。
 */
class MigrationV7V8Test {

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
        // v7 结构 + 一份老数据（迁移必须保住它）
        createSqlOf(7).forEach { db.createStatement().executeUpdate(it) }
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
            "INSERT INTO local_todo (todoId, title, detail, dueDate, dueTime, priority, " +
                "done, doneAt, courseName, remindMinutes, termId, createdAt, updatedAt, syncState) " +
                "VALUES ('TODO-1','交作业',NULL,'2026-11-10',NULL,1,0,NULL,NULL,NULL,'TRM-1',1,1,'LOCAL_ONLY')",
        )
        db.createStatement().executeUpdate(
            "INSERT INTO chaoxing_task (taskId, courseId, courseName, kind, title, statusRaw, " +
                "pending, deadline, deadlineRaw, detailUrl, fetchedAt) " +
                "VALUES ('T1','C1','高等数学','HOMEWORK','第三章习题','未交',1," +
                "'2026-11-10T23:59','剩余 6 天',NULL,1000)",
        )
        db.createStatement().executeUpdate(
            "INSERT INTO study_countdown (id, label, examAt, note, sortOrder, custom) " +
                "VALUES ('KAOYAN','考研初试','2026-12-19T08:30',NULL,1,0)",
        )
        db.createStatement().executeUpdate(
            "INSERT INTO study_plan (id, goalJson, planJson, updatedAt) " +
                "VALUES ('current','{}','{}',1000)",
        )
        db.createStatement().executeUpdate(
            "INSERT INTO study_chat (msgId, role, content, createdAt) " +
                "VALUES ('MSG-1','user','hi',1000)",
        )
    }

    private fun migrate() {
        MigrationV7V8.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
    }

    private fun count(sql: String): Int =
        db.createStatement().executeQuery(sql).use { rs -> if (rs.next()) rs.getInt(1) else 0 }

    private fun tableNames(): Set<String> =
        db.createStatement().executeQuery(
            "SELECT name FROM sqlite_master WHERE type='table'",
        ).use { rs ->
            buildSet { while (rs.next()) add(rs.getString("name")) }
        }

    @Test
    fun `AI 规划的两张表没了`() {
        migrate()
        val tables = tableNames()
        assertTrue("study_plan 应该被删掉", "study_plan" !in tables)
        assertTrue("study_chat 应该被删掉", "study_chat" !in tables)
    }

    @Test
    fun `倒计时和用户数据都还在`() {
        migrate()
        val tables = tableNames()
        // 倒计时与 AI 无关，还在待办页顶部显示
        assertTrue("study_countdown 必须留着", "study_countdown" in tables)
        assertTrue("chaoxing_task 必须留着", "chaoxing_task" in tables)
        assertTrue("local_todo 必须留着", "local_todo" in tables)

        // 这条断言是整个迁移最重要的：课表是用户一条条录进来的，丢了没法恢复
        assertEquals(1, count("SELECT COUNT(*) FROM local_entry"))
        assertEquals(1, count("SELECT COUNT(*) FROM local_todo"))
        assertEquals(
            "课表内容应原样保留",
            1,
            count("SELECT COUNT(*) FROM local_entry WHERE courseName = '高等数学' AND syncState = 'SYNCED'"),
        )
        assertEquals(1, count("SELECT COUNT(*) FROM chaoxing_task WHERE taskId = 'T1'"))
        assertEquals(
            "倒计时应原样保留",
            1,
            count("SELECT COUNT(*) FROM study_countdown WHERE id = 'KAOYAN' AND examAt = '2026-12-19T08:30'"),
        )
    }

    @Test
    fun `迁移可以重复执行而不报错`() {
        migrate()
        // 全部语句都带 IF EXISTS，这样即使某次迁移中途失败重跑也不会炸
        migrate()
        assertEquals(1, count("SELECT COUNT(*) FROM local_entry"))
        assertEquals(1, count("SELECT COUNT(*) FROM study_countdown"))
    }
}
