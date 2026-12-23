package cn.campuslink.app.data.local

import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v5 → v6 迁移：给学期 / 调课 / 作息 / 待办四张表加 `syncState` 列。
 *
 * ## 为什么要测
 *
 * 这一列决定了这些表**能不能上云**：没有它，本地新建的学期、待办、
 * 作息、调课永远是 LOCAL_ONLY，同步时永远查不到。
 *
 * 而 `ALTER TABLE ADD COLUMN` 看着简单，实际有三个坑：
 *  1. NOT NULL 不给默认值时，已有行会迁移失败
 *  2. 表名写错（ migrations 里是反引号包裹的 Room 表名）
 *  3. 漏一张表 —— 四张表都要加，漏一张那类数据就永远不同步
 *
 * 这些都只在真机升级时暴露，所以用 sqlite-jdbc 真跑一遍。
 */
class MigrationV5V6Test {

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
        // v5 结构：建表 + 插入老数据（迁移必须保住它们）
        createSqlOf(5).forEach { db.createStatement().executeUpdate(it) }
        db.createStatement().executeUpdate(
            """
            INSERT INTO local_term (termId, name, startDate, isCurrent, sortKey, createdAt)
            VALUES ('TRM-OLD', '2026 秋季', '2026-09-01', 1, 0, 1000)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO local_todo
                (todoId, title, detail, dueDate, dueTime, priority, done, doneAt,
                 courseName, remindMinutes, termId, createdAt, updatedAt)
            VALUES ('TDO-OLD', '交实验报告', NULL, '2026-10-01', NULL, 1, 0, NULL,
                    '操作系统', NULL, 'TRM-OLD', 1000, 1000)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO local_schedule
                (scheduleId, name, periodsRaw, authorName, remoteId, source, createdAt, updatedAt)
            VALUES ('USR-OLD', '我的作息', '1|8:25|9:05', NULL, NULL, 'LOCAL', 1000, 1000)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO local_entry
                (entryId, termId, courseCode, courseName, teachingClassCode, teacherName,
                 dayOfWeek, periodStart, periodEnd, startTime, endTime, weekPattern,
                 weekNumbers, classroomRaw, note, color, source, serverVersion,
                 syncState, updatedAt, deletedAt)
            VALUES ('TTE-OLD', 'TRM-OLD', 'CS101', '高等数学', 'C01', '张三', 1, 1, 2,
                        '8:25', '9:05', 'ALL', NULL, '教一101', NULL, '#2C6BED',
                        'MANUAL', 3, 'SYNCED', 1000, NULL)
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO local_override
                (overrideId, entryId, date, cancelled, dayOfWeek, periodStart,
                 periodEnd, classroomRaw, note, createdAt)
            VALUES ('OVR-OLD', 'TTE-OLD', '2026-10-08', 0, 3, 5, 6, '教二201', NULL, 1000)
            """.trimIndent(),
        )
    }

    private fun columnOf(table: String, column: String): Boolean = try {
        db.createStatement().executeQuery("SELECT $column FROM $table LIMIT 1").close()
        true
    } catch (e: Exception) {
        false
    }

    private fun count(sql: String): Int =
        db.createStatement().executeQuery(sql).use { it.next(); it.getInt(1) }

    @Test
    fun `四张表都加上 syncState 列`() {
        MigrationV5V6.STATEMENTS.forEach {
            db.createStatement().executeUpdate(it)
        }
        listOf(
            "local_term", "local_override", "local_schedule", "local_todo",
        ).forEach { t ->
            assertTrue("$t 应有 syncState 列", columnOf(t, "syncState"))
        }
        // 课表条目本来就有，不该被加第二次
        assertTrue("local_entry 应有 syncState 列", columnOf("local_entry", "syncState"))
    }

    @Test
    fun `迁移后已有数据一条不少`() {
        MigrationV5V6.STATEMENTS.forEach {
            db.createStatement().executeUpdate(it)
        }
        assertEquals(1, count("SELECT COUNT(*) FROM local_term"))
        assertEquals(1, count("SELECT COUNT(*) FROM local_todo"))
        assertEquals(1, count("SELECT COUNT(*) FROM local_schedule"))
        assertEquals(1, count("SELECT COUNT(*) FROM local_entry"))
        assertEquals(1, count("SELECT COUNT(*) FROM local_override"))
    }

    @Test
    fun `老行的 syncState 默认 LOCAL_ONLY`() {
        MigrationV5V6.STATEMENTS.forEach {
            db.createStatement().executeUpdate(it)
        }
        // 默认值决定"老数据会不会被当成待上传"——若是 NULL，同步逻辑全乱
        listOf("local_term", "local_override", "local_schedule", "local_todo").forEach { t ->
            assertEquals(
                "$t 的老行应是 LOCAL_ONLY",
                1,
                count("SELECT COUNT(*) FROM $t WHERE syncState = 'LOCAL_ONLY'"),
            )
        }
        // 课表条目原本就有 syncState，迁移不该改动它
        assertEquals(
            "local_entry 的 SYNCED 不该被改掉",
            1,
            count("SELECT COUNT(*) FROM local_entry WHERE syncState = 'SYNCED'"),
        )
    }


    @Test
    fun `syncState 列只有一列没有重复`() {
        MigrationV5V6.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        // ALTER TABLE ADD COLUMN 不可重复执行（SQLite 会报 duplicate column），
        // Room 也保证每个迁移只跑一次。这里退一步验证结果：列确实只有一列。
        listOf("local_term", "local_override", "local_schedule", "local_todo").forEach { t ->
            val rs = db.createStatement().executeQuery("PRAGMA table_info($t)")
            var n = 0
            while (rs.next()) {
                if (rs.getString("name") == "syncState") n++
            }
            rs.close()
            assertEquals("$t 的 syncState 应只有一列", 1, n)
        }
    }
}
