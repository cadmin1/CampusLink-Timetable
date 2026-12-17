package cn.campuslink.app.data.quiz

import cn.campuslink.app.data.local.QuizQuestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 导入解析：CSV 结构化列、纯文本题目、DOCX 段落提取 */
class QuizImportTest {

    @Test
    fun `CSV 结构化列解析`() {
        val csv = """
            题型,题干,选项A,选项B,选项C,选项D,答案,解析,标签,难度
            单选题,1+1=?,1,2,3,4,B,基础加法,数学,1
            多选题,哪些是质数,2,3,4,5,AB,质数定义,数学,2
        """.trimIndent()
        val result = QuizImport.parse("test.csv", csv.toByteArray())
        assertEquals(2, result.questions.size)
        assertEquals(QuizQuestion.SINGLE, result.questions[0].type)
        assertEquals(listOf("B"), result.questions[0].answers)
        assertEquals(listOf("A", "B"), result.questions[1].answers)
        assertEquals(4, result.questions[1].options.size)
        assertEquals(1, result.questions[0].difficulty)
    }

    @Test
    fun `CSV 缺题干列明确报错`() {
        val csv = "题型,答案\n单选,A\n"
        try {
            QuizImport.parse("bad.csv", csv.toByteArray())
            throw AssertionError("应当抛出异常")
        } catch (e: QuizImportException) {
            assertTrue(e.message!!.contains("题干"))
        }
    }

    @Test
    fun `CSV 缺答案的行进入错误报告`() {
        val csv = """
            题型,题干,选项A,选项B,答案
            单选题,1+1=?,1,2,
            单选题,2+2=?,3,4,B
        """.trimIndent()
        val result = QuizImport.parse("partial.csv", csv.toByteArray())
        assertEquals(1, result.questions.size)
        assertEquals(1, result.errors.size)
        assertEquals(2, result.errors[0].row)
    }

    @Test
    fun `文本模板解析单选多选判断与解析`() {
        val text = """
            1. 1+1=?
            A. 1
            B. 2
            答案：B
            解析：简单加法

            2. 以下哪些是质数
            A. 2
            B. 3
            C. 4
            答案：AB
            解析：4 不是质数

            3. 地球是圆的
            答案：对
        """.trimIndent()
        val result = QuizImport.parse("test.csv", text.toByteArray())
        assertEquals(3, result.questions.size)

        val q1 = result.questions[0]
        assertEquals(QuizQuestion.SINGLE, q1.type)
        assertEquals(listOf("B"), q1.answers)
        assertEquals("简单加法", q1.analysis)
        assertEquals(2, q1.options.size)

        val q2 = result.questions[1]
        assertEquals(QuizQuestion.MULTIPLE, q2.type)
        assertEquals(listOf("A", "B"), q2.answers)

        val q3 = result.questions[2]
        assertEquals(QuizQuestion.TRUE_FALSE, q3.type)
        assertEquals(listOf("T"), q3.answers)
    }

    @Test
    fun `DOCX 段落提取并解析`() {
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
            <w:body>
            <w:p><w:r><w:t>1. 选择题题干</w:t></w:r></w:p>
            <w:p><w:r><w:t>A. 选项一</w:t></w:r></w:p>
            <w:p><w:r><w:t>B. 选项二</w:t></w:r></w:p>
            <w:p><w:r><w:t>答案：A</w:t></w:r></w:p>
            </w:body></w:document>
        """.trimIndent()
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray())
            zip.closeEntry()
        }
        val result = QuizImport.parse("test.docx", out.toByteArray())
        assertEquals(1, result.questions.size)
        assertEquals(QuizQuestion.SINGLE, result.questions[0].type)
        assertEquals(listOf("A"), result.questions[0].answers)
    }

    @Test
    fun `空白与噪声行被忽略`() {
        val text = """
            试卷标题
            判断题：这是标题行不是题
            1. 真正的题目
            答案：对
        """.trimIndent()
        val result = QuizImport.parse("noise.csv", text.toByteArray())
        assertEquals(1, result.questions.size)
        assertEquals(QuizQuestion.TRUE_FALSE, result.questions[0].type)
    }

    @Test
    fun `方括号题型标记格式解析`() {
        val text = """
            人工智能应用导论
            使用说明
            1. 每章按 单选题 → 判断题 排列。
            第1章测验（单选 + 判断 + 填空）
            单选题（2 题）
            1. 【单选题】1.0分　人工智能中的“数据”主要相当于( )。
            　　A. 法律规则
            　　B. 运算引擎
            　　C. 系统接口
            　　D. 学习材料
            【标准答案】D
            2. 【单选题】0.5分　图灵测试用于判断机器是否( )。
            A. 完全复制人脑
            B. 表现出类似人的智能
            【标准答案】B
            【答案解析】行为主义视角。
            判断题（1 题）
            1. 【判断题】0.3分　地球是圆的。
            　　A. 对
            　　B. 错
            【标准答案】对
            填一填（2 题）
            1. 【填一填】1.0分　中国的首都是(待填空)。
            【标准答案】北京
            2. 【填一填】1.0分　参数下限为(待填空)个，上限为(待填空)个。
            【标准答案】15亿;700亿
        """.trimIndent()
        val result = QuizImport.parse("sample.txt", text.toByteArray())
        assertEquals(0, result.errors.size)
        assertEquals(5, result.questions.size)

        val q1 = result.questions[0]
        assertEquals(QuizQuestion.SINGLE, q1.type)
        assertEquals("人工智能中的“数据”主要相当于( )。", q1.stem)
        assertEquals(4, q1.options.size)
        assertEquals(listOf("D"), q1.answers)

        val q2 = result.questions[1]
        assertEquals(QuizQuestion.SINGLE, q2.type)
        assertEquals(listOf("B"), q2.answers)
        assertEquals("行为主义视角。", q2.analysis)

        val q3 = result.questions[2]
        assertEquals(QuizQuestion.TRUE_FALSE, q3.type)
        assertEquals(listOf("T"), q3.answers)
        // 判断题统一使用内置 T/F 选项，不保留文档的 A. 对 / B. 错
        assertTrue(q3.options.isEmpty())

        val q4 = result.questions[3]
        assertEquals(QuizQuestion.BLANK, q4.type)
        assertEquals("中国的首都是______。", q4.stem)
        assertEquals(listOf("北京"), q4.answers)

        val q5 = result.questions[4]
        assertEquals(QuizQuestion.BLANK, q5.type)
        assertEquals(listOf("15亿||700亿"), q5.answers)
        assertEquals(2, Regex("______").findAll(q5.stem).count())
    }

    @Test
    fun `选项文本以括号开头也能识别`() {
        val text = """
            1. 【单选题】Tanh 函数的输出范围是：
            A (-1, 1)
            B [-1, 1]
            C (-∞, ∞)
            D (-∞, -1]
            【标准答案】C
        """.trimIndent()
        val result = QuizImport.parse("formula.txt", text.toByteArray())
        assertEquals(1, result.questions.size)
        assertEquals(4, result.questions[0].options.size)
        assertEquals("(-1, 1)", result.questions[0].options[0].text)
        assertEquals(listOf("C"), result.questions[0].answers)
    }

    @Test
    fun `真实 docx 题库解析出 539 题且题型正确`() {
        val bytes = javaClass.getResourceAsStream("/ai_intro_sample.docx")?.readBytes()
            ?: return // 公开仓库不含原始题库资料；缺失时跳过该集成用例
        val result = QuizImport.parse("人工智能应用导论.docx", bytes)
        assertEquals(0, result.errors.size)
        assertEquals(539, result.questions.size)
        assertEquals(179, result.questions.count { it.type == QuizQuestion.SINGLE })
        assertEquals(180, result.questions.count { it.type == QuizQuestion.TRUE_FALSE })
        assertEquals(180, result.questions.count { it.type == QuizQuestion.BLANK })
        // 全部题目有答案，选择题有选项
        assertTrue(result.questions.all { it.answers.isNotEmpty() })
        val singles = result.questions.filter { it.type == QuizQuestion.SINGLE }
        assertTrue(singles.all { it.options.size >= 2 })
        assertTrue(result.questions.filter { it.type == QuizQuestion.TRUE_FALSE }.all { it.options.isEmpty() })
        // 含公式选项的题（第6章 Tanh）解析出 4 个选项
        val tanh = result.questions.first { it.stem.contains("Tanh") }
        assertEquals(4, tanh.options.size)
        assertEquals("(-∞, ∞)", tanh.options.first { it.id == "C" }.text)
        // 双空填空答案用 || 连接
        val multi = result.questions.filter { it.type == QuizQuestion.BLANK && it.answers.first().contains("||") }
        assertEquals(3, multi.size)
        // 解析字段（判断题有答案解析）
        assertTrue(result.questions.any { it.analysis?.contains("Transformer") == true })
    }

    @Test
    fun `内置格式示例模板本身可解析`() {
        val csv = QuizImport.parse(QuizSampleTemplates.FILE_NAME_CSV, QuizSampleTemplates.CSV.toByteArray())
        assertEquals(0, csv.errors.size)
        assertEquals(5, csv.questions.size)
        assertEquals(
            listOf(
                QuizQuestion.SINGLE,
                QuizQuestion.MULTIPLE,
                QuizQuestion.TRUE_FALSE,
                QuizQuestion.BLANK,
                QuizQuestion.SHORT_ANSWER,
            ),
            csv.questions.map { it.type },
        )

        val txt = QuizImport.parse(QuizSampleTemplates.FILE_NAME_TXT, QuizSampleTemplates.TEXT.toByteArray())
        assertEquals(0, txt.errors.size)
        assertEquals(6, txt.questions.size)
        assertEquals(QuizQuestion.SINGLE, txt.questions[0].type)
        assertEquals(QuizQuestion.MULTIPLE, txt.questions[1].type)
        assertEquals(QuizQuestion.TRUE_FALSE, txt.questions[2].type)
        assertEquals(QuizQuestion.BLANK, txt.questions[3].type)
        assertEquals(listOf("第一空||第二空"), txt.questions[4].answers)
        assertEquals(QuizQuestion.SHORT_ANSWER, txt.questions[5].type)
        assertEquals(listOf("让机器模拟人类智能行为的技术"), txt.questions[5].answers)
    }
}
