package cn.campuslink.app.data.local

import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v6 → v7 迁移：新增学习中心五张表（学习通课程/作业考试/学习计划/倒计时/对话）。
 *
 * ## 为什么要测
 *
 * 这次迁移的风险和 v5→v6 那批"加列"不同，是**纯新增表**，看起来安全，
 * 但仍有三个真会出事的地方：
 *
 *  1. **老数据一条都不能丢** —— 迁移跑在升级路径上，任何 DROP 都会毁掉
 *     用户手工录入的课表。这是本项目最不可接受的失败方式。
 *  2. **索引必须真的建出来** —— DAO 的排序依赖
 *     `(pending, deadline)` 复合索引；漏建不会报错，只会在数据多了以后
 *     悄悄变慢，属于"不崩但错"的典型。
 *  3. **种子倒计时必须写进去** —— 考研/国考日期是官方公告值，
 *     靠迁移种入，否则用户首次打开计划页是空的。
 *
 * 这些都只在真机升级时暴露，所以用 sqlite-jdbc 真跑一遍。
 */
class MigrationV6V7Test {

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
        // v6 结构 + 一份老数据（迁移必须保住它）
        createSqlOf(6).forEach { db.createStatement().executeUpdate(it) }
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
    }

    private fun migrate() {
        MigrationV6V7.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
    }

    private fun count(sql: String): Int =
        db.createStatement().executeQuery(sql).use { rs -> if (rs.next()) rs.getInt(1) else 0 }

    private fun tableNames(): Set<String> =
        db.createStatement().executeQuery(
            "SELECT name FROM sqlite_master WHERE type='table'",
        ).use { rs ->
            buildSet { while (rs.next()) add(rs.getString("name")) }
        }

    private fun indexNames(): Set<String> =
        db.createStatement().executeQuery(
            "SELECT name FROM sqlite_master WHERE type='index' AND name NOT LIKE 'sqlite_%'",
        ).use { rs ->
            buildSet { while (rs.next()) add(rs.getString("name")) }
        }

    @Test
    fun `五张新表都建出来了`() {
        migrate()
        val tables = tableNames()
        listOf(
            "chaoxing_course",
            "chaoxing_task",
            "study_plan",
            "study_countdown",
            "study_chat",
        ).forEach { assertEquals("缺表 $it", true, it in tables) }
    }

    @Test
    fun `老数据一条都不能丢`() {
        migrate()
        // 这条断言是整个迁移最重要的：课表是用户一条条录进来的，丢了没法恢复
        assertEquals(1, count("SELECT COUNT(*) FROM local_entry"))
        assertEquals(1, count("SELECT COUNT(*) FROM local_todo"))
        assertEquals(
            "课表内容应原样保留",
            1,
            count("SELECT COUNT(*) FROM local_entry WHERE courseName = '高等数学' AND syncState = 'SYNCED'"),
        )
    }

    @Test
    fun `索引真的建出来了`() {
        migrate()
        val idx = indexNames()
        // 列表查询靠 (pending, deadline) 排序；漏建只会悄悄变慢
        assertTrue("缺 pending+deadline 复合索引", "index_chaoxing_task_pending_deadline" in idx)
        assertTrue("缺 courseId 索引", "index_chaoxing_task_courseId" in idx)
        assertTrue("缺对话时间索引", "index_study_chat_createdAt" in idx)
    }

    @Test
    fun `种子倒计时写进去了`() {
        migrate()
        assertEquals(2, count("SELECT COUNT(*) FROM study_countdown"))
        assertEquals(
            "考研初试日期应与教育部公告一致",
            1,
            count("SELECT COUNT(*) FROM study_countdown WHERE id = 'KAOYAN' AND examAt = '2026-12-19T08:30'"),
        )
        assertEquals(
            "国考公共科目日期应与国家公务员局公告一致",
            1,
            count("SELECT COUNT(*) FROM study_countdown WHERE id = 'KAOGONG' AND examAt = '2026-11-29T09:00'"),
        )
        // 种子是官方值，不该被标成用户自定义
        assertEquals(
            2,
            count("SELECT COUNT(*) FROM study_countdown WHERE custom = 0"),
        )
    }

    @Test
    fun `新表可以正常写入和读取`() {
        migrate()
        db.createStatement().executeUpdate(
            "INSERT INTO chaoxing_task (taskId, courseId, courseName, kind, title, statusRaw, " +
                "pending, deadline, deadlineRaw, detailUrl, fetchedAt) " +
                "VALUES ('T1','C1','高等数学','HOMEWORK','第三章习题','未交',1," +
                "'2026-11-10T23:59','剩余 6 天',NULL,1000)",
        )
        assertEquals(
            1,
            count("SELECT COUNT(*) FROM chaoxing_task WHERE pending = 1 AND kind = 'HOMEWORK'"),
        )
        // pending 是整数列，DAO 查询要能按它过滤（SQLite 无布尔类型）
        db.createStatement().executeUpdate(
            "INSERT INTO chaoxing_task (taskId, courseId, courseName, kind, title, statusRaw, " +
                "pending, deadline, deadlineRaw, detailUrl, fetchedAt) " +
                "VALUES ('T2','C1','高等数学','EXAM','期中考试','已过期',0,NULL,NULL,NULL,1000)",
        )
        assertEquals(1, count("SELECT COUNT(*) FROM chaoxing_task WHERE pending = 1"))
        assertEquals(1, count("SELECT COUNT(*) FROM chaoxing_task WHERE pending = 0"))
    }

    @Test
    fun `迁移可以重复执行而不报错`() {
        migrate()
        // 全部语句都带 IF NOT EXISTS / OR IGNORE，
        // 这样即使某次迁移中途失败重跑也不会炸
        migrate()
        assertEquals(2, count("SELECT COUNT(*) FROM study_countdown"))
        assertEquals(1, count("SELECT COUNT(*) FROM local_entry"))
    }
}
