package cn.campuslink.app.data.chaoxing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 作业得分解析。
 *
 * 学习通只在「我的作业」表格视图里给分，HTML 长这样：
 * `<div class="titOper"><span class="fl"> 88分 </span>...</div>`。
 *
 * 这里要守住两条：
 *  1. 没批阅的作业**不能**被当成 0 分；
 *  2. "剩余 3 天"这类文案里的数字不能被当成分数。
 */
class ChaoxingScoreParserTest {

    private fun row(title: String, oper: String, status: String = "已完成") = """
        <div class="ulDiv"><ul>
          <li class="lookLi">
            <div class="titTxt">
              <p><a title="$title">$title</a></p>
              <span class="pt5"><span class="fl">作业状态：</span><strong>$status</strong></span>
            </div>
            <div class="titOper">$oper</div>
          </li>
        </ul></div>
    """.trimIndent()

    @Test
    fun `解析已批阅作业的得分`() {
        val html = row("5.第四章：队列的练习课", """<span class="fl"> 88分 </span>""")
        assertEquals(88, ChaoxingParser.parseScores(html)["5.第四章：队列的练习课"])
    }

    @Test
    fun `没有分数的行不会出现在结果里`() {
        // 待做/待批的作业 .titOper 里只有按钮，没有数字
        val html = row(
            "6.第五章：树", """<a class="Btn_blue_1">交作业</a>""", status = "待做",
        )
        assertTrue(ChaoxingParser.parseScores(html).isEmpty())
    }

    @Test
    fun `剩余天数里的数字不会被当成分数`() {
        val html = row(
            "7.第六章", """<span class="fl">剩余 3 天</span>""", status = "待做",
        )
        assertTrue(ChaoxingParser.parseScores(html).isEmpty())
    }

    @Test
    fun `百分制满分也能解析`() {
        val html = row("实验一", """<span class="fl">100分</span>""")
        assertEquals(100, ChaoxingParser.parseScores(html)["实验一"])
    }

    @Test
    fun `空页面返回空表`() {
        assertTrue(ChaoxingParser.parseScores("").isEmpty())
        assertTrue(
            ChaoxingParser.parseScores("<html><body>暂无作业</body></html>").isEmpty(),
        )
    }
}
