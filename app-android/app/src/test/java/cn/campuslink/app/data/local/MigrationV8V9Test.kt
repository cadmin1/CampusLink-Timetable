package cn.campuslink.app.data.local

import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v8 → v9 迁移：把预置的考试倒计时换成用户自定义的倒计时。
 *
 * ## 为什么要测
 *
 * 预置的考研初试、国考笔试被删掉了 —— 用户要的是"即将过期的作业还剩多久"，
 * 而不是两个跟他今天没什么关系的远期考试日期。
 *
 * 但删的是**种子数据**，不是用户的东西：
 *
 *  1. **只删预置那两条** —— 用户自己加的倒计时（哪怕 id 一样）不能被误删。
 *  2. **用户改过的预置项要留下** —— 他把"考研初试"改成了自己的日期，
 *     那条 `custom = 1` 的记录是他的数据。
 *  3. **其他表一条都不能动** —— 课表、待办、学习通作业全都不碰。
 *
 * 这些只在真机升级时暴露，所以用 sqlite-jdbc 真跑一遍。
 */
class MigrationV8V9Test {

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
        createSqlOf(8).forEach { db.createStatement().executeUpdate(it) }

        // 老库里的三条倒计时。
        //
        // id 是主键，所以"预置的那条被用户改过"和"预置的那条没被改过"
        // 不可能是同一个 id 的两行 —— 用户改过之后 custom 变成 1，
        // 这就是迁移能分辨"种子"和"用户数据"的唯一依据。
        //
        // - KAOGONG：预置的，用户没改过（custom=0）→ 该删
        // - KAOYAN：预置的，但用户改过日期（custom=1）→ 该留
        // - CUSTOM：用户自己加的 → 该留
        db.createStatement().executeUpdate(
            """
            INSERT INTO study_countdown (id, label, examAt, note, sortOrder, custom)
            VALUES ('KAOGONG', '国考笔试', '2026-11-29T09:00', '官方公告', 2, 0)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO study_countdown (id, label, examAt, note, sortOrder, custom)
            VALUES ('KAOYAN', '我的考研', '2027-01-09T08:30', '我自己改的日期', 1, 1)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO study_countdown (id, label, examAt, note, sortOrder, custom)
            VALUES ('CUSTOM', '毕业答辩', '2027-05-20T09:00', '教三201', 3, 1)
            """.trimIndent(),
        )

        // 一条用户数据：课表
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
        // 一条待办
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

    private fun labelOf(id: String): String? {
        val rs = db.createStatement().executeQuery(
            "SELECT label FROM study_countdown WHERE id = '$id'",
        )
        return if (rs.next()) rs.getString(1) else null
    }

    @Test
    fun `没被改过的预置倒计时被删掉`() {
        MigrationV8V9.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(null, labelOf("KAOGONG"))
    }

    @Test
    fun `用户自己加的倒计时留着`() {
        MigrationV8V9.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals("毕业答辩", labelOf("CUSTOM"))
    }

    @Test
    fun `用户改过日期的那条预置项也留着`() {
        MigrationV8V9.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        // 同 id 但 custom = 1 —— 那是用户改的，不是种子
        assertEquals("我的考研", labelOf("KAOYAN"))
    }

    @Test
    fun `预置那两条都被清掉后只剩用户自己的`() {
        MigrationV8V9.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        // KAOGONG（种子）没了，KAOYAN（用户改过）和 CUSTOM（用户自己加的）都还在
        assertEquals(2, countTable("study_countdown"))
    }

    @Test
    fun `课表和待办一条都没丢`() {
        MigrationV8V9.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(1, countTable("local_entry"))
        assertEquals(1, countTable("local_todo"))
    }

    @Test
    fun `迁移可以重复执行而不报错`() {
        MigrationV8V9.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        // 再跑一遍：DELETE 是幂等的，不该抛异常也不该再删别的
        MigrationV8V9.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(2, countTable("study_countdown"))
    }
}
