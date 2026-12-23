package cn.campuslink.app.data.local

import cn.campuslink.app.data.timetable.ScheduleCodec
import cn.campuslink.app.data.timetable.PeriodTime
import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 数据库迁移与作息表编解码。
 *
 * 这里守的是同一件事的两半：
 *  1. **升级不能丢课表**（v1→v2→v3 全链路）
 *  2. 自建作息表的存取**不能因为一行坏数据整张表打不开**
 *
 * 数据库加表是"编译能过、真机才炸"的典型场景，所以用 sqlite-jdbc 真跑。
 */
class MigrationV2V3Test {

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
    }

    private fun count(sql: String): Int =
        db.createStatement().executeQuery(sql).use { it.next(); it.getInt(1) }

    private fun insertEntry(entryId: String, termId: String, name: String) {
        db.createStatement().executeUpdate(
            """
            INSERT INTO local_entry
                (entryId, termId, courseCode, courseName, teachingClassCode, teacherName,
                 dayOfWeek, periodStart, periodEnd, startTime, endTime, weekPattern,
                 weekNumbers, classroomRaw, note, color, source, serverVersion,
                 syncState, updatedAt, deletedAt)
            VALUES
                ('$entryId', '$termId', 'CS101', '$name', 'C01', '张三', 1,
                 1, 2, '08:00', '09:40', 'ALL', NULL, '教三101', NULL, NULL, 'MANUAL', 0,
                 'SYNCED', 2000, NULL)
            """.trimIndent(),
        )
    }

    // ---------------------------------------------------------------- 迁移

    @Test
    fun `v2 升 v3 不动已有课表`() {
        createSqlOf(2).forEach { db.createStatement().executeUpdate(it) }
        repeat(8) { insertEntry("TTE-$it", "TRM-1", "课程$it") }

        MigrationV2V3.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        assertEquals(8, count("SELECT COUNT(*) FROM local_entry"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_schedule'"))
        assertEquals(
            1,
            count("SELECT COUNT(*) FROM sqlite_master WHERE name='index_local_schedule_remoteId'"),
        )
    }

    @Test
    fun `老用户从 v1 直升 v3 课表一条不少`() {
        // 跨两级升级：先建 v1 库、灌数据，再依次跑两次迁移。
        // 这是真实用户会走的路径（装了很老的版本一直没更新）。
        createSqlOf(1).forEach { db.createStatement().executeUpdate(it) }
        repeat(15) { insertEntry("TTE-$it", "TRM-2026F", "课程$it") }

        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        MigrationV2V3.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        assertEquals("升级后课表必须一条不少", 15, count("SELECT COUNT(*) FROM local_entry"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_term'"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_override'"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_schedule'"))
        // 老课表的学期被回填
        assertEquals(1, count("SELECT COUNT(*) FROM local_term WHERE termId='TRM-2026F'"))
    }

    @Test
    fun `迁移可重复执行`() {
        createSqlOf(2).forEach { db.createStatement().executeUpdate(it) }
        MigrationV2V3.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        // 幂等：CREATE ... IF NOT EXISTS 保证重跑不报错
        MigrationV2V3.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_schedule'"))
    }

    @Test
    fun `新表能写入自建作息`() {
        createSqlOf(2).forEach { db.createStatement().executeUpdate(it) }
        MigrationV2V3.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        db.createStatement().executeUpdate(
            """
            INSERT INTO local_schedule
                (scheduleId, name, periodsRaw, authorName, remoteId, source, createdAt, updatedAt)
            VALUES
                ('USR-1', '之江学院 2 号楼', '1|8:25|9:05;2|9:10|9:50',
                 NULL, NULL, 'LOCAL', 100, 100)
            """.trimIndent(),
        )
        assertEquals(1, count("SELECT COUNT(*) FROM local_schedule"))
        // 可空字段真的能空着（同步前没有 remoteId / authorName）
        assertEquals(1, count("SELECT COUNT(*) FROM local_schedule WHERE remoteId IS NULL"))
    }

    // ---------------------------------------------------------------- v3 → v4

    @Test
    fun `v3 升 v4 不动已有课表`() {
        createSqlOf(3).forEach { db.createStatement().executeUpdate(it) }
        repeat(6) { insertEntry("TTE-$it", "TRM-1", "课程$it") }
        db.createStatement().executeUpdate(
            "INSERT INTO local_schedule (scheduleId,name,periodsRaw,authorName,remoteId,source,createdAt,updatedAt) " +
                "VALUES ('USR-1','自建','1|8:25|9:05',NULL,NULL,'LOCAL',1,1)",
        )

        MigrationV3V4.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        assertEquals(6, count("SELECT COUNT(*) FROM local_entry"))
        assertEquals(1, count("SELECT COUNT(*) FROM local_schedule"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_todo'"))
        assertEquals(
            1,
            count("SELECT COUNT(*) FROM sqlite_master WHERE name='index_local_todo_dueDate'"),
        )
    }

    @Test
    fun `老用户从 v1 连升三级课表一条不少`() {
        // 装了最老版本一直没更新的人会走这条路：v1 → v2 → v3 → v4
        createSqlOf(1).forEach { db.createStatement().executeUpdate(it) }
        repeat(20) { insertEntry("TTE-$it", "TRM-2026F", "课程$it") }

        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        MigrationV2V3.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        MigrationV3V4.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        assertEquals("跨三级升级后课表必须一条不少", 20, count("SELECT COUNT(*) FROM local_entry"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_term'"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_schedule'"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_todo'"))
    }

    @Test
    fun `待办表能写入并支持可空字段`() {
        createSqlOf(3).forEach { db.createStatement().executeUpdate(it) }
        MigrationV3V4.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        db.createStatement().executeUpdate(
            """
            INSERT INTO local_todo
                (todoId,title,detail,dueDate,dueTime,priority,done,doneAt,
                 courseName,remindMinutes,termId,createdAt,updatedAt)
            VALUES
                ('TDO-1','交实验报告',NULL,'2026-10-20','18:00',2,0,NULL,
                 '数据结构',30,NULL,1,1)
            """.trimIndent(),
        )
        assertEquals(1, count("SELECT COUNT(*) FROM local_todo"))
        // 只有日期没有时刻的待办要能存（"周五前交"这种）
        db.createStatement().executeUpdate(
            """
            INSERT INTO local_todo
                (todoId,title,detail,dueDate,dueTime,priority,done,doneAt,
                 courseName,remindMinutes,termId,createdAt,updatedAt)
            VALUES
                ('TDO-2','还书',NULL,'2026-10-23',NULL,0,0,NULL,NULL,NULL,NULL,2,2)
            """.trimIndent(),
        )
        assertEquals(1, count("SELECT COUNT(*) FROM local_todo WHERE dueTime IS NULL"))
        // 只有日期、没有时刻/课程/提醒的待办要能存下
        assertEquals(
            1,
            count(
                "SELECT COUNT(*) FROM local_todo " +
                    "WHERE dueTime IS NULL AND courseName IS NULL AND remindMinutes IS NULL",
            ),
        )
    }

    @Test
    fun `v3 升 v4 可重复执行`() {
        createSqlOf(3).forEach { db.createStatement().executeUpdate(it) }
        MigrationV3V4.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        MigrationV3V4.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_todo'"))
    }

    // ---------------------------------------------------------------- 编解码

    @Test
    fun `作息表编解码往返一致`() {
        val periods = listOf(
            PeriodTime(1, "8:25", "9:05"),
            PeriodTime(2, "9:10", "9:50"),
            PeriodTime(13, "20:31", "21:10"),
        )
        val raw = ScheduleCodec.encode(periods)
        assertEquals("1|8:25|9:05;2|9:10|9:50;13|20:31|21:10", raw)
        assertEquals(periods, ScheduleCodec.decode(raw))
    }

    @Test
    fun `坏行被跳过而不是让整张表打不开`() {
        // 用户还得靠这张表看几点上课，一行坏了不该整个报废
        val decoded = ScheduleCodec.decode("1|8:25|9:05;坏行;3||;4|9:10|9:50")
        assertEquals(2, decoded.size)
        assertEquals(listOf(1, 4), decoded.map { it.index })
    }

    @Test
    fun `解码后按节次排序`() {
        val decoded = ScheduleCodec.decode("5|11:30|12:10;1|8:25|9:05;3|10:00|10:40")
        assertEquals(listOf(1, 3, 5), decoded.map { it.index })
    }

    @Test
    fun `空字符串解出空列表`() {
        assertTrue(ScheduleCodec.decode("").isEmpty())
    }
}
