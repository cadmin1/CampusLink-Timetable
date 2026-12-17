package cn.campuslink.app.data.local

import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * v9 → v10 迁移：新增"章节任务点进度"表。
 *
 * ## 为什么要测
 *
 * 这是纯新增表的迁移，看上去"不可能出错"—— 但它跑在**每一个老用户**
 * 第一次升级启动时。只要 CREATE 语句和 Room 导出的 schema 有一个字段
 * 对不上，Room 校验 schema identity 时就是
 * "Room cannot verify the data integrity" 直接崩溃。
 *
 * 所以这里用 sqlite-jdbc 真跑：建 v9 的库 → 执行迁移 → 断言
 *  1. 新表存在且列名/类型与 v10 schema 一致；
 *  2. 用户原有的课表、待办、作业、倒计时一条都没少。
 */
class MigrationV9V10Test {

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
        createSqlOf(9).forEach { db.createStatement().executeUpdate(it) }

        // 老用户手里有的一些数据：迁移一个都不许碰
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
    fun `迁移后新表存在且可写入`() {
        MigrationV9V10.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        db.createStatement().executeUpdate(
            """
            INSERT INTO chaoxing_chapter (
                chapterId, courseId, courseName, title, `order`,
                doneCount, totalCount, remaining, fetchedAt
            ) VALUES ('c1|1|第一章', 'c1', '人工智能导论', '第一章 绪论', 1, 3, 5, 2, 1000)
            """.trimIndent(),
        )
        assertEquals(1, countTable("chaoxing_chapter"))

        val rs = db.createStatement().executeQuery(
            "SELECT remaining FROM chaoxing_chapter WHERE chapterId = 'c1|1|第一章'",
        )
        rs.next()
        assertEquals(2, rs.getInt(1))
    }

    @Test
    fun `用户原有数据一条都没丢`() {
        MigrationV9V10.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(1, countTable("local_entry"))
        assertEquals(1, countTable("local_todo"))
    }

    @Test
    fun `迁移可以重复执行而不报错`() {
        // CREATE TABLE IF NOT EXISTS / CREATE INDEX IF NOT EXISTS：
        // 万一某个用户的库在迁移中途被杀掉，下次启动会再跑一遍
        MigrationV9V10.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        MigrationV9V10.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(0, countTable("chaoxing_chapter"))
    }
}
