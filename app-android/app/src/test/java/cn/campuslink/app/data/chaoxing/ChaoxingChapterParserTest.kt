package cn.campuslink.app.data.chaoxing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 章节任务点解析。
 *
 * 这里的 HTML 是**真机抓到的结构**（2026-11），不是凭印象手写的：
 * 学习通的章节页是 `div.units` → `div.leveltwo`，未完成任务点数挂在
 * `span.icon` 里的 `input.knowledgeJobCount` / `em.orange` 上。
 *
 * 之所以要钉死：页面只给"还剩几个"，读错一个字段，用户就会以为
 * 这一章已经看完了 —— 那比不显示更糟。
 */
class ChaoxingChapterParserTest {

    @Test
    fun `按真实结构统计每章未完成任务点`() {
        val html = """
            <html><body>
              <div class="units">
                <h2 class="levelfirst"><a title="模块一 职业规划基础认知">
                  <span class="chapterNumber">第1章</span> 模块一 职业规划基础认知
                </a></h2>
                <div class="leveltwo">
                  <h3><a aria-label="1.1 课程说明">
                    <span class="chapterNumber">1.1</span>
                    <span class="articlename" title="课程说明">课程说明</span>
                    <span class="icon"><em class="openlock"></em></span>
                  </a></h3>
                </div>
                <div class="leveltwo">
                  <h3><a aria-label="1.2 为什么要学习">
                    <span class="chapterNumber">1.2</span>
                    <span class="articlename" title="为什么要学习">为什么要学习</span>
                    <span class="icon">
                      <input type="hidden" value="1" class="knowledgeJobCount">
                      <em class="orange">1</em>
                    </span>
                  </a></h3>
                </div>
                <div class="leveltwo">
                  <h3><a aria-label="1.3 操作系统的概念">
                    <span class="chapterNumber">1.3</span>
                    <span class="articlename" title="操作系统的概念">操作系统的概念</span>
                    <span class="icon">
                      <input type="hidden" value="2" class="knowledgeJobCount">
                      <em class="orange">2</em>
                    </span>
                  </a></h3>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val chapters = ChaoxingParser.parseChapters(html, "c1", "操作系统")

        // 第 1 章合计还剩 1 + 2 = 3 个任务点；openlock 那个不算
        assertEquals(1, chapters.size)
        assertEquals("模块一 职业规划基础认知", chapters[0].title)
        assertEquals(3, chapters[0].remaining)
        assertEquals(1, chapters[0].order)
    }

    @Test
    fun `没有未完成任务点的章不出现`() {
        val html = """
            <html><body>
              <div class="units">
                <h2 class="levelfirst"><a title="模块二 全是锁的章"></a></h2>
                <div class="leveltwo">
                  <h3><a><span class="articlename">2.1</span>
                    <span class="icon"><em class="openlock"></em></span>
                  </a></h3>
                </div>
              </div>
              <div class="units">
                <h2 class="levelfirst"><a title="模块三 有任务的章"></a></h2>
                <div class="leveltwo">
                  <h3><a><span class="articlename">3.1</span>
                    <span class="icon">
                      <input type="hidden" value="4" class="knowledgeJobCount">
                      <em class="orange">4</em>
                    </span>
                  </a></h3>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val chapters = ChaoxingParser.parseChapters(html, "c2", "操作系统")

        assertEquals(1, chapters.size)
        assertEquals("模块三 有任务的章", chapters[0].title)
        // 序号保留页面里的原始位置，不因为前面的章被跳过就重排
        assertEquals(2, chapters[0].order)
    }

    @Test
    fun `没有 knowledgeJobCount 时退回 em orange 的数字`() {
        val html = """
            <html><body>
              <div class="units">
                <h2 class="levelfirst"><a title="模块一"></a></h2>
                <div class="leveltwo">
                  <h3><a><span class="articlename">1.1</span>
                    <span class="icon"><em class="orange">3</em></span>
                  </a></h3>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        assertEquals(3, ChaoxingParser.parseChapters(html, "c3", "课").first().remaining)
    }

    @Test
    fun `闯关模式发放的 blank 不算任务点`() {
        val html = """
            <html><body>
              <div class="units">
                <h2 class="levelfirst"><a title="模块一"></a></h2>
                <div class="leveltwo">
                  <h3><a><span class="articlename">1.1</span>
                    <span class="icon"><em class="blank" title="闯关模式发放"></em></span>
                  </a></h3>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        assertTrue(ChaoxingParser.parseChapters(html, "c4", "课").isEmpty())
    }

    @Test
    fun `嵌套的章容器只算最外层`() {
        val html = """
            <html><body>
              <div class="units">
                <h2 class="levelfirst"><a title="外层章"></a></h2>
                <div class="leveltwo">
                  <h3><a><span class="articlename">1.1</span>
                    <span class="icon">
                      <input type="hidden" value="2" class="knowledgeJobCount">
                      <em class="orange">2</em>
                    </span>
                  </a></h3>
                </div>
                <div class="units">
                  <h2 class="levelfirst"><a title="内层章"></a></h2>
                  <div class="leveltwo">
                    <h3><a><span class="articlename">1.1.1</span>
                      <span class="icon">
                        <input type="hidden" value="5" class="knowledgeJobCount">
                        <em class="orange">5</em>
                      </span>
                    </a></h3>
                  </div>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val chapters = ChaoxingParser.parseChapters(html, "c5", "课")
        // 内层是外层的一部分：任务点归外层，不能单独再出一条
        assertEquals(1, chapters.size)
        assertEquals("外层章", chapters[0].title)
        assertEquals(7, chapters[0].remaining)
    }

    @Test
    fun `标题去掉第几章前缀和多余空白`() {
        val html = """
            <html><body>
              <div class="units">
                <h2 class="levelfirst">
                  <a title="第 1 章　 模块一 职业规划基础认知"></a>
                </h2>
                <div class="leveltwo">
                  <h3><a><span class="articlename">1.1</span>
                    <span class="icon"><em class="orange">1</em></span>
                  </a></h3>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        assertEquals(
            "模块一 职业规划基础认知",
            ChaoxingParser.parseChapters(html, "c6", "课").first().title,
        )
    }

    @Test
    fun `页面里没有章节时返回空列表`() {
        assertTrue(ChaoxingParser.parseChapters("", "c7", "课").isEmpty())
        assertTrue(
            ChaoxingParser.parseChapters("<html><body><p>暂无内容</p></body></html>", "c7", "课")
                .isEmpty(),
        )
    }
}
