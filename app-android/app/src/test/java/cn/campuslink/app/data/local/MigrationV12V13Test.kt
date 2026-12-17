package cn.campuslink.app.data.local

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.sql.DriverManager

/** v12 → v13：给题目表加配图列，既有题目不能丢。 */
class MigrationV12V13Test {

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
        createSqlOf(12).forEach { db.createStatement().executeUpdate(it) }
        db.createStatement().executeUpdate(
            """
            INSERT INTO quiz_question (
                questionId, bankId, ownerUserId, type, stem, optionsJson, answerJson,
                analysis, tagsJson, difficulty, source, sourceHash,
                createdAt, updatedAt, syncState, deletedAt
            ) VALUES (
                'QQ-1', 'QB-1', 'u1', 'SINGLE', '旧题目', NULL, '["A"]',
                NULL, NULL, 2, 'MANUAL', 'hash-1',
                1000, 2000, 'SYNCED', NULL
            )
            """.trimIndent(),
        )
    }

    @Test
    fun preservesExistingQuestionAndAddsNullImagesColumn() {
        MigrationV12V13.STATEMENTS.forEach { db.createStatement().executeUpdate(it) }

        val rs = db.createStatement().executeQuery(
            "SELECT questionId, stem, syncState, imagesJson, answerImagesJson FROM quiz_question WHERE questionId = 'QQ-1'",
        )
        assertEquals(true, rs.next())
        assertEquals("QQ-1", rs.getString("questionId"))
        assertEquals("旧题目", rs.getString("stem"))
        assertEquals("SYNCED", rs.getString("syncState"))
        assertNull(rs.getString("imagesJson"))
        assertNull(rs.getString("answerImagesJson"))
    }
}
