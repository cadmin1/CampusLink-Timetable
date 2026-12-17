package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.local.QuizQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 判题引擎：单选 / 多选 / 判断 / 填空标准化精确匹配 / 简答自评 */
class QuizJudgeTest {

    private fun q(
        type: String,
        answers: List<String>,
        options: List<QuizOption> = emptyList(),
    ) = QuizQuestionModel(
        questionId = "Q1",
        bankId = "B1",
        type = type,
        stem = "题干",
        options = options,
        answers = answers,
        analysis = null,
        tags = emptyList(),
        difficulty = 2,
        source = "MANUAL",
        sourceHash = null,
    )

    @Test
    fun `单选答对`() {
        val r = QuizJudge.judge(q(QuizQuestion.SINGLE, listOf("A")), listOf("A"))
        assertEquals(true, r.correct)
        assertFalse(r.isWrong(null))
    }

    @Test
    fun `单选答错并给出正确答案`() {
        val r = QuizJudge.judge(q(QuizQuestion.SINGLE, listOf("A")), listOf("B"))
        assertEquals(false, r.correct)
        assertTrue(r.isWrong(null))
        assertTrue(r.message.contains("A"))
    }

    @Test
    fun `多选漏选算错`() {
        val r = QuizJudge.judge(q(QuizQuestion.MULTIPLE, listOf("A", "C")), listOf("A"))
        assertEquals(false, r.correct)
    }

    @Test
    fun `多选全对且顺序无关`() {
        val r = QuizJudge.judge(q(QuizQuestion.MULTIPLE, listOf("A", "C")), listOf("c", "A"))
        assertEquals(true, r.correct)
    }

    @Test
    fun `多选题不能多选`() {
        val r = QuizJudge.judge(q(QuizQuestion.MULTIPLE, listOf("A", "C")), listOf("A", "B", "C"))
        assertEquals(false, r.correct)
    }

    @Test
    fun `判断题支持大小写和中文`() {
        val question = q(QuizQuestion.TRUE_FALSE, listOf("T"))
        assertEquals(true, QuizJudge.judge(question, listOf("T")).correct)
        assertEquals(true, QuizJudge.judge(question, listOf("t")).correct)
        assertEquals(false, QuizJudge.judge(question, listOf("F")).correct)
    }

    @Test
    fun `填空标准化后精确匹配`() {
        val question = q(QuizQuestion.BLANK, listOf("TCP/IP"))
        assertEquals(true, QuizJudge.judge(question, listOf("  tcp/ip  ")).correct)
        // 全角字符与中文标点
        assertEquals(true, QuizJudge.judge(question, listOf("ＴＣＰ／ＩＰ")).correct)
        // 不做同义词推断
        assertEquals(false, QuizJudge.judge(question, listOf("IP/TCP")).correct)
    }

    @Test
    fun `填空多个可接受答案`() {
        val question = q(QuizQuestion.BLANK, listOf("北京|北京市"))
        assertEquals(true, QuizJudge.judge(question, listOf("北京市")).correct)
        assertEquals(true, QuizJudge.judge(question, listOf("北京")).correct)
        assertEquals(false, QuizJudge.judge(question, listOf("上海")).correct)
    }

    @Test
    fun `填空多个空`() {
        val question = q(QuizQuestion.BLANK, listOf("A||B"))
        assertEquals(true, QuizJudge.judge(question, listOf("a", "b")).correct)
        assertEquals(false, QuizJudge.judge(question, listOf("a", "c")).correct)
        assertEquals(false, QuizJudge.judge(question, listOf("a")).correct)
    }

    @Test
    fun `简答题不自动判分需要自评`() {
        val r = QuizJudge.judge(q(QuizQuestion.SHORT_ANSWER, listOf("参考答案")), listOf("我的答案"))
        assertEquals(null, r.correct)
        assertTrue(r.needsSelfRating)
        assertTrue(r.isWrong("HALF"))
        assertTrue(r.isWrong("WRONG"))
        assertFalse(r.isWrong("CORRECT"))
    }

    @Test
    fun `normalizeText 去空白与大小写`() {
        assertEquals("hello world", QuizJudge.normalizeText("  Hello   World "))
        assertEquals("a,b.", QuizJudge.normalizeText("Ａ，Ｂ。"))
    }
}
