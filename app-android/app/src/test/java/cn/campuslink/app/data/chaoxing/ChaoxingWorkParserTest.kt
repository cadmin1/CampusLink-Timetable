package cn.campuslink.app.data.chaoxing

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 学习通作业/考试详情页解析。
 *
 * 用真实页面片段（脱敏后内联）覆盖：
 * - 有正确答案的作业（单选 / 填空 / 简答 / 程序题 / 论述题）；
 * - 没有正确答案的作业（只有「我的答案」，绝不能把学生答案当标准答案）；
 * - 图片、解析、知识点、题型归一化。
 */
class ChaoxingWorkParserTest {

    private fun singleChoiceWithAnswer(): String = """
        <h2 class="mark_title">数据结构 · 第三章作业</h2>
        <div class="padBom50 questionLi fontLabel singleQuesId" typename="单选题" id="question406237273" data="406237273">
          <h3 class="mark_name colorDeep fontLabel workTextWrap">1.
            <span class="colorShallow">(单选题, 5分)</span>
            图中有关路径的定义是(&nbsp;&nbsp;&nbsp;&nbsp;)。<br>(单选题) (单选题)
          </h3>
          <div class="stem_answer qtDetail">
            <div class="clearfix answerBg workTextWrap" qid="406237273" qtype="0">
              <span data="A" class="choice406237273 num_option fl">A</span>
              <div class="fl answer_p"><p>由顶点和相邻顶点偶构成的边所形成的序列</p></div>
            </div>
            <div class="clearfix answerBg workTextWrap" qid="406237273" qtype="0">
              <span data="B" class="choice406237273 num_option fl">B</span>
              <div class="fl answer_p"><p>由不同顶点所形成的序列</p></div>
            </div>
            <div class="clearfix answerBg workTextWrap" qid="406237273" qtype="0">
              <span data="C" class="choice406237273 num_option fl">C</span>
              <div class="fl answer_p"><p>由不同边所形成的序列</p></div>
            </div>
            <div class="clearfix answerBg workTextWrap" qid="406237273" qtype="0">
              <span data="D" class="choice406237273 num_option fl">D</span>
              <div class="fl answer_p"><p>上述定义都不是</p></div>
            </div>
          </div>
          <div class="mark_answer">
            <div class="mark_key clearfix">
              <span class="colorDeep marginRight40 fl"><i>我的答案:</i><span class="stuAnswerContent">C</span></span>
              <span class="colorGreen marginRight40 fl"><i>正确答案:</i><span class="rightAnswerContent workTextWrap">B</span></span>
            </div>
            <div class="analysisDiv">
              <div class="analysis"><i>答案解析：</i><span class="qtAnalysis workTextWrap"><p>路径是顶点序列，相邻顶点间有边。</p></span></div>
            </div>
            <div class="knowledgePointBx colorGray">
              <span class="answerFont fl">知识点：</span>
              <div class="fl answerCon"><ul class="knowledgeList">
                <li title=""><a href="http://stat2-ans.chaoxing.com/stat2/study-knowledge/detail?topicId=1">图的基本概念</a></li>
              </ul></div>
            </div>
          </div>
        </div>
    """.trimIndent()

    @Test
    fun `有正确答案的单选题只取正确答案而不是我的答案`() {
        val detail = ChaoxingWorkParser.parseDetail(singleChoiceWithAnswer())
        assertEquals("数据结构 · 第三章作业", detail.title)
        assertEquals(1, detail.questions.size)
        val q = detail.questions.single()
        assertEquals("406237273", q.qid)
        assertEquals(ChaoxingQuestionType.SINGLE, q.type)
        assertEquals("单选题", q.typeRaw)
        assertEquals("图中有关路径的定义是( )。", q.stem)
        assertEquals(listOf("A", "B", "C", "D"), q.options.map { it.label })
        assertEquals("由不同顶点所形成的序列", q.options[1].text)
        assertEquals(listOf("B"), q.answers)
        assertTrue(q.hasCorrectAnswer)
        assertEquals("路径是顶点序列，相邻顶点间有边。", q.analysis)
        assertEquals(listOf("图的基本概念"), q.knowledgePoints)
        assertEquals("5", q.score)
    }

    private fun newStyleChoice(): String = """
        <div class="questionLi" id="question1001" data="1001">
          <h3 class="mark_name colorDeep">2. <span class="colorShallow">(多选题, 6分)</span>
            <span class="qtContent workTextWrap"><p>下列属于线性结构的是（ ）。</p></span>
          </h3>
          <ul class="mark_letter">
            <li><span class="num_option">A.</span> 栈</li>
            <li><span class="num_option">B.</span> 队列</li>
            <li><span class="num_option">C.</span> 二叉树</li>
            <li><span class="num_option">D.</span> 串</li>
          </ul>
          <div class="mark_answer">
            <span class="colorDeep"><i>我的答案:</i><span class="stuAnswerContent">A</span></span>
            <span class="colorGreen"><i>正确答案:</i><span class="rightAnswerContent">ABD</span></span>
          </div>
        </div>
    """.trimIndent()

    @Test
    fun `多选题识别新结构选项并解析多个字母`() {
        val q = ChaoxingWorkParser.parseDetail(newStyleChoice()).questions.single()
        assertEquals(ChaoxingQuestionType.MULTIPLE, q.type)
        assertEquals(listOf("A", "B", "C", "D"), q.options.map { it.label })
        assertEquals("栈", q.options[0].text)
        assertEquals("串", q.options[3].text)
        assertEquals(listOf("A", "B", "D"), q.answers)
        assertEquals("下列属于线性结构的是（ ）。", q.stem)
    }

    @Test
    fun `没有正确答案的作业答案留空不拿我的答案冒充`() {
        val html = """
            <div class="questionLi" id="question406237279" data="406237279">
              <h3 class="mark_name colorDeep">7. <span class="colorShallow">(填空题, 5分)</span>
                <span class="qtContent">对于栈只能在 ____ 位置插入和删除元素。<br>(填空题)</span>
              </h3>
              <div class="mark_answer">
                <dl class="mark_fill colorDeep" id="qb406237279">
                  <dt><i>我的答案：</i></dt>
                  <dd><span class="answer_span textwrap stuAnswerContent">(1) 栈顶</span></dd>
                </dl>
              </div>
            </div>
            <div class="questionLi" id="question406237280" data="406237280">
              <h3 class="mark_name colorDeep">8. <span class="colorShallow">(单选题, 5分)</span>
                <span class="qtContent">顺序表是（ ）。</span>
              </h3>
              <ul class="mark_letter"><li>A. 链式存储</li><li>B. 顺序存储</li></ul>
              <div class="mark_answer">
                <span class="colorDeep"><i>我的答案:</i><span class="stuAnswerContent">B</span></span>
              </div>
            </div>
        """.trimIndent()
        val detail = ChaoxingWorkParser.parseDetail(html)
        assertEquals(2, detail.questions.size)
        detail.questions.forEach { q ->
            assertFalse("${q.qid} 不应有标准答案", q.hasCorrectAnswer)
            assertTrue(q.answers.isEmpty())
        }
        assertFalse(detail.hasAnswerSection)
        assertEquals("对于栈只能在 ____ 位置插入和删除元素。", detail.questions[0].stem)
        assertEquals("顺序表是（ ）。", detail.questions[1].stem)
        assertEquals(listOf("A", "B"), detail.questions[1].options.map { it.label })
    }

    @Test
    fun `填空题按空拆分并支持多个空`() {
        val html = """
            <div class="questionLi" data="2001">
              <h3 class="mark_name">1. <span class="colorShallow">(填空题)</span><span class="qtContent">链表的每个结点包含数据域和____，以及____。</span></h3>
              <div class="mark_answer">
                <dl class="mark_fill colorGreen">
                  <dt><i>正确答案：</i></dt>
                  <dd class="rightAnswerContent workTextWrap">(1) <p>指针域</p></dd>
                  <dd class="rightAnswerContent workTextWrap">(2) <p>后继指针</p></dd>
                </dl>
              </div>
            </div>
        """.trimIndent()
        val q = ChaoxingWorkParser.parseDetail(html).questions.single()
        assertEquals(ChaoxingQuestionType.BLANK, q.type)
        assertEquals(listOf("指针域", "后继指针"), q.answers)
    }

    @Test
    fun `简答题保留多行参考答案和解析`() {
        val html = """
            <div class="marBom60 questionLi singleQuesId" id="question406237308" data="406237308">
              <h3 class="mark_name colorDeep">9. <span class="colorShallow">(简答题, 20分)</span><span class="qtContent workTextWrap"><p>什么是线性表？</p></span></h3>
              <div class="mark_answer">
                <dl class="mark_fill colorDeep" id="qb406237308">
                  <dt><i>我的答案：</i></dt>
                  <dd class="textwrap stuAnswerContent reserve-newline">n个数据元素的有限序列</dd>
                </dl>
                <dl class="mark_fill colorGreen">
                  <dt><i> 正确答案：</i></dt>
                  <dd class="rightAnswerContent workTextWrap"><p>&nbsp; &nbsp; &nbsp;线性表是具有相同数据类型的n（n≥0）个数据元素的有限序列。</p>
                  <p>&nbsp; &nbsp; &nbsp;其中，n为表长，当n=0时称为空表。</p></dd>
                </dl>
              </div>
              <div class="analysisDiv">
                <div class="analysis"><i>答案解析：</i><span class="qtAnalysis workTextWrap"><p>相同数据类型的，有限的，一对一顺序序列</p></span></div>
              </div>
              <div class="knowledgePointBx"><div class="answerCon"><ul class="knowledgeList"><li><a>线性表</a></li></ul></div></div>
            </div>
        """.trimIndent()
        val q = ChaoxingWorkParser.parseDetail(html).questions.single()
        assertEquals(ChaoxingQuestionType.SHORT_ANSWER, q.type)
        assertEquals("什么是线性表？", q.stem)
        assertEquals(1, q.answers.size)
        assertTrue(q.answers[0].startsWith("线性表是具有相同数据类型的n（n≥0）个数据元素的有限序列。"))
        assertTrue(q.answers[0].contains("当n=0时称为空表。"))
        assertFalse(q.answers[0].contains("n个数据元素的有限序列"))
        assertEquals("相同数据类型的，有限的，一对一顺序序列", q.analysis)
        assertEquals(listOf("线性表"), q.knowledgePoints)
    }

    @Test
    fun `程序题取代码块并保留换行`() {
        val html = """
            <div class="questionLi" data="3001">
              <h3 class="mark_name colorDeep">12. <span class="colorShallow">(程序题, 25分)</span><span class="qtContent"><p>将顺序表置逆。</p></span></h3>
              <div class="mark_answer">
                <dl class="mark_fill colorDeep"><dt><i>我的答案：</i></dt><dd class="stuAnswerContent"><pre>wrong code</pre></dd></dl>
                <dl class="mark_fill colorGreen">
                  <dt><i>正确答案：</i></dt>
                  <div class="program_answer"><div class="answerDiv">
                    <div class="fl">程序语言 C
                      <pre><code class="language-plain">#include &lt;stdio.h&gt;
void Reverse(int *a, int n) {
    for (int i = 0; i &lt; n / 2; i++) {
        int t = a[i]; a[i] = a[n - 1 - i]; a[n - 1 - i] = t;
    }
}</code></pre>
                    </div>
                  </div></div>
                </dl>
              </div>
            </div>
        """.trimIndent()
        val q = ChaoxingWorkParser.parseDetail(html).questions.single()
        assertEquals(ChaoxingQuestionType.SHORT_ANSWER, q.type)
        assertEquals("程序题", q.typeRaw)
        val ans = q.answers.single()
        assertTrue(ans.startsWith("#include <stdio.h>"))
        assertTrue(ans.contains("void Reverse(int *a, int n) {"))
        assertTrue(ans.lines().size >= 4)
        assertFalse(ans.contains("wrong code"))
    }

    @Test
    fun `论述题题干保留段落与配图地址`() {
        val html = """
            <div class="padBom50 questionLi fontLabel singleQuesId" typename="论述题" id="question406237285" data="406237285">
              <h3 class="mark_name colorDeep fontLabel workTextWrap">13.
                <span class="colorShallow">(论述题, 10分)</span>
                <p>已知一个无向图如图所示。</p>
                <p>（1）用 Prim 算法求最小生成树。</p>
                <p><img src="https://p.ananas.chaoxing.com/star3/origin/aaa.png" data-original="https://p.ananas.chaoxing.com/star3/origin/aaa.png"></p>
                <p><img src="https://p.ananas.chaoxing.com/star3/origin/popClose.png"></p>
              </h3>
              <div class="mark_answer">
                <dl class="mark_fill colorGreen">
                  <dt><i>正确答案：</i></dt>
                  <dd class="rightAnswerContent workTextWrap"><p>按 Prim 算法步骤作答。</p></dd>
                </dl>
              </div>
            </div>
        """.trimIndent()
        val q = ChaoxingWorkParser.parseDetail(html).questions.single()
        assertEquals(ChaoxingQuestionType.SHORT_ANSWER, q.type)
        assertEquals("论述题", q.typeRaw)
        assertTrue(q.stem.contains("已知一个无向图如图所示。"))
        assertTrue(q.stem.contains("（1）用 Prim 算法求最小生成树。"))
        assertEquals(listOf("https://p.ananas.chaoxing.com/star3/origin/aaa.png"), q.stemImageUrls)
        assertEquals(listOf("按 Prim 算法步骤作答。"), q.answers)
    }

    @Test
    fun `判断题答案归一化为TF`() {
        val html = """
            <div class="questionLi" data="4001">
              <h3 class="mark_name">1. <span class="colorShallow">(判断题)</span><span class="qtContent">栈是先进先出的线性表。</span></h3>
              <ul class="mark_letter"><li>A. 正确</li><li>B. 错误</li></ul>
              <div class="mark_answer"><span class="colorGreen"><span class="rightAnswerContent">B</span></span></div>
            </div>
            <div class="questionLi" data="4002">
              <h3 class="mark_name">2. <span class="colorShallow">(判断题)</span><span class="qtContent">队列是先进先出的线性表。</span></h3>
              <div class="mark_answer"><span class="colorGreen"><span class="rightAnswerContent">对</span></span></div>
            </div>
        """.trimIndent()
        val qs = ChaoxingWorkParser.parseDetail(html).questions
        assertEquals(2, qs.size)
        assertEquals(ChaoxingQuestionType.TRUE_FALSE, qs[0].type)
        assertEquals(listOf("F"), qs[0].answers)
        assertEquals(listOf("T"), qs[1].answers)
    }

    @Test
    fun `占位答案如略或无视为暂无标准答案`() {
        val html = """
            <div class="questionLi" data="5001">
              <h3 class="mark_name">1. <span class="colorShallow">(简答题)</span><span class="qtContent">简述栈的特点。</span></h3>
              <div class="mark_answer"><dl class="mark_fill colorGreen"><dt><i>正确答案：</i></dt><dd class="rightAnswerContent">略</dd></dl></div>
            </div>
            <div class="questionLi" data="5002">
              <h3 class="mark_name">2. <span class="colorShallow">(填空题)</span><span class="qtContent">空串长度是____。</span></h3>
              <div class="mark_answer"><dl class="mark_fill colorGreen"><dt><i>正确答案：</i></dt><dd class="rightAnswerContent">(1) 无</dd></dl></div>
            </div>
        """.trimIndent()
        val qs = ChaoxingWorkParser.parseDetail(html).questions
        assertEquals(2, qs.size)
        qs.forEach { assertTrue("${it.qid} 占位答案应留空", it.answers.isEmpty()) }
    }

    @Test
    fun `考试回顾页TiMu容器也能解析`() {
        val html = """
            <div class="TiMu" data="6001">
              <div class="Zy_TItle clearfix"><div class="fl"><i>1</i><span>(单选题)</span></div>
                <div class="clearfix font-cxsecret">下列排序算法中，最坏时间复杂度为 O(n log n) 的是（ ）。</div>
              </div>
              <ul class="Zy_ulTop">
                <li><i>A、</i>冒泡排序</li>
                <li><i>B、</i>快速排序</li>
                <li><i>C、</i>堆排序</li>
                <li><i>D、</i>直接插入排序</li>
              </ul>
              <div class="Py_answer clearfix">
                <span class="fl">正确答案：</span><span class="rightAnswerContent">C</span>
              </div>
            </div>
        """.trimIndent()
        val q = ChaoxingWorkParser.parseDetail(html).questions.single()
        assertEquals(ChaoxingQuestionType.SINGLE, q.type)
        assertEquals("下列排序算法中，最坏时间复杂度为 O(n log n) 的是（ ）。", q.stem)
        assertEquals(listOf("A", "B", "C", "D"), q.options.map { it.label })
        assertEquals("快速排序", q.options[1].text)
        assertEquals(listOf("C"), q.answers)
    }

    @Test
    fun `新工作台结构化标题不会把题号div当成题干`() {
        val html = """
            <div class="questionLi" data="7001">
              <h3 class="mark_name colorDeep">
                <div class="Zy_TItle clearfix">
                  <div class="fl"><i>1</i><span class="colorShallow">(单选题, 6.0分)</span></div>
                  <div class="clearfix font-cxsecret">下列关于栈的说法正确的是（ &nbsp; ）。</div>
                </div>
              </h3>
              <ul class="Zy_ulTop">
                <li><i>A、</i>栈是先进先出的</li>
                <li><i>B、</i>栈是后进先出的</li>
              </ul>
              <div class="Py_tk clearfix">
                <span class="fl">正确答案：</span><span class="rightAnswerContent">B</span>
              </div>
            </div>
        """.trimIndent()
        val q = ChaoxingWorkParser.parseDetail(html).questions.single()
        assertEquals(ChaoxingQuestionType.SINGLE, q.type)
        assertEquals("下列关于栈的说法正确的是（ ）。", q.stem)
        assertEquals(listOf("A", "B"), q.options.map { it.label })
        assertEquals(listOf("B"), q.answers)
    }

    @Test
    fun `判断题否定写法不正确与不对归一化为F`() {
        val html = """
            <div class="questionLi" data="8001">
              <h3 class="mark_name">1. <span class="colorShallow">(判断题)</span><span class="qtContent">栈是先进先出的线性表。</span></h3>
              <div class="mark_answer"><span class="colorGreen"><span class="rightAnswerContent">不正确</span></span></div>
            </div>
            <div class="questionLi" data="8002">
              <h3 class="mark_name">2. <span class="colorShallow">(判断题)</span><span class="qtContent">队列是先进后出的线性表。</span></h3>
              <div class="mark_answer"><span class="colorGreen"><span class="rightAnswerContent">×</span></span></div>
            </div>
        """.trimIndent()
        val qs = ChaoxingWorkParser.parseDetail(html).questions
        assertEquals(2, qs.size)
        assertEquals(listOf("F"), qs[0].answers)
        assertEquals(listOf("F"), qs[1].answers)
    }

    @Test
    fun `空题干且没有配图的残片题不入库`() {
        val html = """
            <div class="TiMu" data="9001">
              <div class="Zy_TItle clearfix"><div class="fl"><i>1</i><span>(单选题)</span></div></div>
              <ul class="Zy_ulTop"><li>主要涉及经济领域</li><li>主要涉及军事和政治领域</li></ul>
            </div>
        """.trimIndent()
        assertEquals(0, ChaoxingWorkParser.parseDetail(html).questions.size)
    }

    @Test
    fun `考试回顾页Cy_TItle带fl clearfix的题干不会丢`() {
        // 真实结构：reVersionPaperMarkContentNew 考试回顾页
        // 题干 div 本身也带 fl class，但里面没有题号 <i>；分值在右侧 span.fr
        val html = """
            <div class="Cy_TItle1"><h2>一、单选题（题数：2，共 4.0 分）</h2></div>
            <div class="TiMu" style="position:relative">
              <div class="Cy_TItle clearfix">
                <i class="fl">1</i>
                <div class="fl clearfix" style="line-height: 35px; font-size: 14px;">灭火及逃生注意事项中错误的是（2.0分）</div>
                <span class="fr col9"><i class="font18 fb">2.0</i>&nbsp;分</span>
              </div>
              <ul class="Cy_ulTop">
                <li><i class="fl">A、</i><div class="clearfix"><a href="javascript:void(0);">若火势较小,可使用灭火器灭火</a></div></li>
                <li><i class="fl">B、</i><div class="clearfix"><a href="javascript:void(0);">火势较大,火势蔓延,需等待消防人员救护</a></div></li>
                <li><i class="fl">C、</i><div class="clearfix"><a href="javascript:void(0);">若无法逃离,进入相对安全的房间避难</a></div></li>
              </ul>
              <div class="Py_answer clearfix">
                <span>正确答案： B </span><span>我的答案：B</span>
              </div>
            </div>
            <div class="TiMu" style="position:relative">
              <div class="Cy_TItle clearfix">
                <i class="fl">2</i>
                <div class="fl clearfix" style="line-height: 35px; font-size: 14px;">关于面罩的使用注意事项，以下错误的是:( )（2.0分）</div>
                <span class="fr col9"><i class="font18 fb">2.0</i>&nbsp;分</span>
              </div>
              <ul class="Cy_ulTop">
                <li><i class="fl">A、</i><div class="clearfix"><a href="javascript:void(0);">佩戴前应检查面罩气密性</a></div></li>
                <li><i class="fl">B、</i><div class="clearfix"><a href="javascript:void(0);">可以戴着手套调整面罩</a></div></li>
              </ul>
              <div class="Py_answer clearfix">
                <span>正确答案： A </span><span>我的答案：A</span>
              </div>
            </div>
        """.trimIndent()
        val qs = ChaoxingWorkParser.parseDetail(html).questions
        assertEquals(2, qs.size)
        assertEquals("灭火及逃生注意事项中错误的是", qs[0].stem)
        assertEquals(listOf("A", "B", "C"), qs[0].options.map { it.label })
        assertEquals(listOf("B"), qs[0].answers)
        assertEquals("关于面罩的使用注意事项，以下错误的是:( )", qs[1].stem)
        assertEquals(listOf("A"), qs[1].answers)
    }

    @Test
    fun `空页面和损坏页面不抛异常`() {
        assertEquals(0, ChaoxingWorkParser.parseDetail("").questions.size)
        assertEquals(0, ChaoxingWorkParser.parseDetail("<html><body><div class=\"questionLi\">").questions.size)
        assertEquals(0, ChaoxingWorkParser.parseDetail("not html at all").questions.size)
        assertEquals(0, Jsoup.parse("<div></div>").select("div.questionLi").size)
    }
}
