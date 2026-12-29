package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.local.QuizQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 题库导出 → 重新导入闭环测试。
 *
 * 验证 QuizExport 导出的 CSV / TXT 可以直接交给 QuizImport 解析，
 * 题型、题干、选项与答案保持原意（不丢题、答案字母不错位）。
 */
class QuizExportTest {

    private fun model(
        type: String,
        stem: String,
        options: List<Pair<String, String>> = emptyList(),
        answers: List<String> = emptyList(),
        analysis: String? = null,
        tags: List<String> = emptyList(),
    ) = QuizQuestionModel(
        questionId = "q-" + stem.hashCode(),
        bankId = "bank-1",
        type = type,
        stem = stem,
        options = options.map { QuizOption(it.first, it.second) },
        answers = answers,
        analysis = analysis,
        tags = tags,
        difficulty = 2,
        source = "test",
        sourceHash = null,
    )

    @Test
    fun `CSV 导出后回导保持题型与答案一致`() {
        val qs = listOf(
            model(
                QuizQuestion.SINGLE, "1+1=?（基础，逗号测试）",
                listOf("A" to "1", "B" to "2", "C" to "3"),
                listOf("B"), "简单\"加法\"", listOf("数学", "基础"),
            ),
            model(QuizQuestion.MULTIPLE, "哪些是质数?", listOf("A" to "2", "B" to "3", "C" to "4"), listOf("A", "B")),
            model(QuizQuestion.TRUE_FALSE, "地球是圆的", answers = listOf("T")),
            model(QuizQuestion.BLANK, "首都是____，简称____", answers = listOf("北京", "京")),
            model(QuizQuestion.SHORT_ANSWER, "什么是人工智能?", answers = listOf("模拟人类智能的技术"), analysis = "概念题"),
        )
        val csv = QuizExport.toCsv(qs)
        assertTrue(csv.startsWith("﻿"))
        val parsed = QuizImport.parse("test.csv", csv.toByteArray(Charsets.UTF_8))
        assertEquals("不应有解析错误：${parsed.errors}", 0, parsed.errors.size)
        assertEquals(qs.size, parsed.questions.size)

        val r0 = parsed.questions[0]
        assertEquals(QuizQuestion.SINGLE, r0.type)
        assertEquals(qs[0].stem, r0.stem)
        assertEquals("B", r0.answers.joinToString(""))
        assertEquals("简单\"加法\"", r0.analysis)

        val r1 = parsed.questions[1]
        assertEquals(QuizQuestion.MULTIPLE, r1.type)
        assertEquals(setOf("A", "B"), r1.answers.toSet())

        val r2 = parsed.questions[2]
        assertEquals(QuizQuestion.TRUE_FALSE, r2.type)
        assertEquals(listOf("T"), r2.answers)

        // 多空用 || 连接回导，判题时 QuizJudge 按 || 分包
        val r3 = parsed.questions[3]
        assertEquals(QuizQuestion.BLANK, r3.type)
        assertEquals(listOf("北京||京"), r3.answers)
    }

    @Test
    fun `非字母选项 id 导出时自动映射到正确列字母`() {
        // 有些外部导入的题选项 id 是 "1" "2" "3"，答案也存的是 "2"
        val qs = listOf(
            model(QuizQuestion.SINGLE, "选第 2 个", listOf("1" to "甲", "2" to "乙"), listOf("2")),
        )
        val parsed = QuizImport.parse("t.csv", QuizExport.toCsv(qs).toByteArray(Charsets.UTF_8))
        assertEquals(1, parsed.questions.size)
        assertEquals(listOf("B"), parsed.questions[0].answers)
    }

    @Test
    fun `TXT 导出后回导解析出全部题目且判断与多选正确`() {
        val qs = listOf(
            model(QuizQuestion.SINGLE, "1+1=?", listOf("A" to "1", "B" to "2"), listOf("B"), "加法"),
            model(QuizQuestion.TRUE_FALSE, "太阳从东边升起", answers = listOf("T")),
            model(QuizQuestion.MULTIPLE, "偶数有哪些", listOf("A" to "2", "B" to "3", "C" to "4"), listOf("A", "C")),
        )
        val txt = QuizExport.toTxt(qs)
        val parsed = QuizImport.parse("t.txt", txt.toByteArray(Charsets.UTF_8))
        assertEquals(3, parsed.questions.size)
        assertEquals(listOf("B"), parsed.questions[0].answers)
        assertEquals(QuizQuestion.TRUE_FALSE, parsed.questions[1].type)
        assertEquals(setOf("A", "C"), parsed.questions[2].answers.toSet())
    }
}
