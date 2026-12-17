package cn.campuslink.app.data.local

import java.sql.DriverManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 数据库迁移测试。
 *
 * 这条测试要守住的是一件**不可接受的事故**：用户升级应用后，
 * 自己一条条录进来的课表没了。
 *
 * 之前的代码用 `fallbackToDestructiveMigration()`，任何 schema 变更都会
 * 静默清库。现在改成显式迁移，但"迁移写对了"不能靠肉眼 ——
 * 所以这里用 sqlite-jdbc 按 **v1 的权威 DDL** 建一个旧库、灌入真实形状的数据，
 * 再执行与 `Room` 迁移**同一份** SQL，然后逐项断言数据还在。
 *
 * 为什么从 `1.json` 读 DDL：那是 Room 自己导出的 v1 schema，
 * 比我在测试里手抄一份更可信，也避免了"测试里的旧结构和真机上的不一致"。
 */
class MigrationV1V2Test {

    private lateinit var db: java.sql.Connection

    /** v1 的权威 DDL，按 schema 导出文件里的顺序执行 */
    private val v1CreateSql: List<String> by lazy {
        val text = javaClass.getResourceAsStream("/schemas/1.json")
            ?.bufferedReader()
            ?.readText()
            ?: error("找不到 v1 schema 导出（app/schemas/.../1.json）")
        val entities = JSONObject(text).getJSONObject("database").getJSONArray("entities")
        (0 until entities.length()).map { i ->
            val e = entities.getJSONObject(i)
            e.getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName"))
        }
    }

    @Before
    fun setUp() {
        Class.forName("org.sqlite.JDBC")
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        v1CreateSql.forEach { db.createStatement().executeUpdate(it) }
    }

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

    private fun count(sql: String): Int =
        db.createStatement().executeQuery(sql).use { it.next(); it.getInt(1) }

    @Test
    fun `迁移后已有课表一条都不少`() {
        val n = 12
        repeat(n) { insertEntry("TTE-$it", "TRM-2026F-001", "课程$it") }

        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        assertEquals(n.toLong(), count("SELECT COUNT(*) FROM local_entry").toLong())
        assertEquals(
            "软删除标记不能被迁移顺手清掉",
            0,
            count("SELECT COUNT(*) FROM local_entry WHERE deletedAt IS NOT NULL"),
        )
    }

    @Test
    fun `老课表所属学期被自动回填`() {
        insertEntry("TTE-a", "TRM-2025F-A", "高数")
        insertEntry("TTE-b", "TRM-2025F-A", "线代")
        insertEntry("TTE-c", "TRM-2026F-B", "离散")

        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        // 两个不同学期 → 两条记录；同学期去重
        assertEquals(2, count("SELECT COUNT(*) FROM local_term"))
        assertTrue(
            "学期名不能为空，否则下拉里是空白项",
            count(
                "SELECT COUNT(*) FROM local_term WHERE name IS NULL OR name = ''",
            ) == 0,
        )
        // 回填的学期不能抢"当前学期"：哪个是当前学期只能由用户定
        assertEquals(
            "回填的学期不应默认置为当前",
            0,
            count("SELECT COUNT(*) FROM local_term WHERE isCurrent != 0"),
        )
    }

    @Test
    fun `学期回填可重复执行`() {
        insertEntry("TTE-a", "TRM-1", "高数")
        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        // 幂等：重复执行不应报错或造出重复学期（INSERT OR IGNORE 的意义）
        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        assertEquals(1, count("SELECT COUNT(*) FROM local_term"))
    }

    @Test
    fun `新表与索引都建出来了`() {
        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_term'"))
        assertEquals(1, count("SELECT COUNT(*) FROM sqlite_master WHERE name='local_override'"))
        // 索引名与 Room 生成的必须一致，否则 Room 启动时校验 schema 会直接崩
        assertEquals(
            1,
            count("SELECT COUNT(*) FROM sqlite_master WHERE name='index_local_override_entryId'"),
        )
        assertEquals(
            1,
            count("SELECT COUNT(*) FROM sqlite_master WHERE name='index_local_override_date'"),
        )
    }

    @Test
    fun `迁移后的新表可以正常写入调课记录`() {
        insertEntry("TTE-a", "TRM-1", "高数")
        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        db.createStatement().executeUpdate(
            """
            INSERT INTO local_override
                (overrideId, entryId, date, cancelled, dayOfWeek, periodStart,
                 periodEnd, classroomRaw, note, createdAt)
            VALUES
                ('OVR-1', 'TTE-a', '2026-03-02', 1, NULL, NULL, NULL, NULL, '老师出差', 999)
            """.trimIndent(),
        )
        assertEquals(1, count("SELECT COUNT(*) FROM local_override WHERE cancelled != 0"))
        assertEquals(
            "停课记录必须记住取消的是哪一门课",
            "TTE-a",
            db.createStatement().executeQuery("SELECT entryId FROM local_override")
                .use { it.next(); it.getString(1) },
        )
    }

    @Test
    fun `v1 原有的墓碑与预览缓存不受影响`() {
        db.createStatement().executeUpdate(
            "INSERT INTO local_tombstone (entityId, entityType, entityVersion, updatedAt) " +
                "VALUES ('TTE-x', 'TIMETABLE_ENTRY', 1, 500)",
        )
        db.createStatement().executeUpdate(
            "INSERT INTO cached_preview_message " +
                "(messageId, roomType, roomLabel, authorAlias, content, publishedAt, delaySeconds) " +
                "VALUES ('M-1', 'CLASSROOM', '教室', '甲', 'hello', 700, 3600)",
        )

        MigrationV1V2.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        assertEquals(1, count("SELECT COUNT(*) FROM local_tombstone"))
        assertEquals(1, count("SELECT COUNT(*) FROM cached_preview_message"))
    }
}
