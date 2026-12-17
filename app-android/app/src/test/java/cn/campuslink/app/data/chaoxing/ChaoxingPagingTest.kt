package cn.campuslink.app.data.chaoxing

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 分页页数解析。
 *
 * 只取第一页时，作业一多就会"看不见" —— 这是用户报的"内容不完全"
 * 的主要来源，所以这里的解析必须稳。
 */
class ChaoxingPagingTest {

    @Test
    fun `作业页直接写数字`() {
        assertEquals(1, chaoxingTotalPages("""page.showPage(1, 1, "changePage", "首页", "尾页");"""))
        assertEquals(3, chaoxingTotalPages("""page.showPage(2, 3, "changePage", "首页", "尾页");"""))
    }

    @Test
    fun `考试页用 Math_ceil 表达总页数`() {
        // 9 条 1 页、10 条 2 页、27 条 3 页
        assertEquals(1, chaoxingTotalPages("""page.showPage(0/9+1,Math.ceil(9/9),"changePage","首页","尾页");"""))
        assertEquals(2, chaoxingTotalPages("""page.showPage(9/9+1,Math.ceil(10/9),"changePage","首页","尾页");"""))
        assertEquals(3, chaoxingTotalPages("""page.showPage(18/9+1,Math.ceil(27/9),"changePage","首页","尾页");"""))
    }

    @Test
    fun `没有分页控件时只取一页`() {
        assertEquals(1, chaoxingTotalPages("<html></html>"))
    }

    @Test
    fun `页数有上限_防止参数异常时无限翻`() {
        assertEquals(10, chaoxingTotalPages("""page.showPage(1, 999, "changePage", "首页", "尾页");"""))
    }
}
