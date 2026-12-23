package cn.campuslink.app.data.local

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.sql.DriverManager

/**
 * v13 → v14：题库表加绑定课程/来源标识/来源链接，题目表加来源标识。
 * 既有题库与题目必须原样保留，新列为 NULL。
 */
class MigrationV13V14Test {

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
        createSqlOf(13).forEach { db.createStatement().executeUpdate(it) }
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_bank (
                bankId, ownerUserId, name, description, visibility, sourceShareId, sourceAuthorId,
                createdAt, updatedAt, syncState, deletedAt
            ) VALUES (
                'QB-1', 'u1', '旧题库', '描述', 'PRIVATE', NULL, NULL,
                1000, 2000, 'SYNCED', NULL
            )
            """.trimIndent(),
        )
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_question (
                questionId, bankId, ownerUserId, type, stem, optionsJson, answerJson,
                analysis, tagsJson, difficulty, source, sourceHash,
                imagesJson, answerImagesJson, createdAt, updatedAt, syncState, deletedAt
            ) VALUES (
                'QQ-1', 'QB-1', 'u1', 'SINGLE', '旧题目', NULL, '["A"]',
                NULL, NULL, 2, 'MANUAL', 'hash-1',
                NULL, NULL, 1000, 2000, 'SYNCED', NULL
            )
            """.trimIndent(),
        )
    }

    @Test
    fun preservesExistingRowsAndAddsNullableColumns() {
        MigrationV13V14.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        val bank = db.createStatement().executeQuery(
            "SELECT bankId, name, syncState, boundCourseName, sourceKey, sourceUrl FROM quiz_bank WHERE bankId = 'QB-1'",
        )
        assertTrue(bank.next())
        assertEquals("旧题库", bank.getString("name"))
        assertEquals("SYNCED", bank.getString("syncState"))
        assertNull(bank.getString("boundCourseName"))
        assertNull(bank.getString("sourceKey"))
        assertNull(bank.getString("sourceUrl"))

        val question = db.createStatement().executeQuery(
            "SELECT questionId, stem, syncState, sourceKey FROM quiz_question WHERE questionId = 'QQ-1'",
        )
        assertTrue(question.next())
        assertEquals("旧题目", question.getString("stem"))
        assertEquals("SYNCED", question.getString("syncState"))
        assertNull(question.getString("sourceKey"))
    }

    @Test
    fun newColumnsAreWritableAndIndexesExist() {
        MigrationV13V14.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }
        db.createStatement().executeUpdate(
            "UPDATE quiz_bank SET boundCourseName = '数据结构', sourceKey = 'CHAOXING:1:HOMEWORK:2', sourceUrl = 'https://mooc1.chaoxing.com/x' WHERE bankId = 'QB-1'",
        )
        db.createStatement().executeUpdate(
            "UPDATE quiz_question SET sourceKey = 'CHAOXING:1:HOMEWORK:2:Q:3' WHERE questionId = 'QQ-1'",
        )
        val bank = db.createStatement().executeQuery(
            "SELECT boundCourseName, sourceKey FROM quiz_bank WHERE sourceKey = 'CHAOXING:1:HOMEWORK:2'",
        )
        assertTrue(bank.next())
        assertEquals("数据结构", bank.getString("boundCourseName"))
        val question = db.createStatement().executeQuery(
            "SELECT questionId FROM quiz_question WHERE bankId = 'QB-1' AND sourceKey = 'CHAOXING:1:HOMEWORK:2:Q:3'",
        )
        assertTrue(question.next())
        assertEquals("QQ-1", question.getString("questionId"))

        val indexes = mutableSetOf<String>()
        val rs = db.createStatement().executeQuery("SELECT name FROM sqlite_master WHERE type = 'index'")
        while (rs.next()) indexes += rs.getString("name")
        assertTrue("缺少题库来源标识索引", "index_quiz_bank_sourceKey" in indexes)
        assertTrue("缺少题目来源标识索引", "index_quiz_question_sourceKey" in indexes)
    }
}
