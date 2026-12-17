package cn.campuslink.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [WeekGrid] 的字号自适应规则。
 *
 * 对应真机缺陷：时间轴列宽原本是固定 dp，字号放大后文字变宽而布局不变，
 * 1.3× 就出现 `10:00` 折成 `10:0` / `0`、课程块时间被裁成 `8:00-9`。
 */
class WeekGridFontScaleTest {

    private val eps = 0.01f

    @Test
    fun `1倍字号保持原有列宽`() {
        // 回归基线：不能让修复改变正常字号下的观感
        assertEquals(36f, WeekGrid.gutterWidth(WeekGrid.gutterWithSchedule, 1f), eps)
        assertEquals(28f, WeekGrid.gutterWidth(WeekGrid.gutterNoSchedule, 1f), eps)
        assertEquals(44f, WeekGrid.gutterWidth(WeekGrid.gutterTimeline, 1f), eps)
    }

    @Test
    fun `列宽随字号单调增长`() {
        var prev = 0f
        for (s in listOf(1.0f, 1.15f, 1.3f, 1.5f, 2.0f)) {
            val w = WeekGrid.gutterWidth(WeekGrid.gutterWithSchedule, s)
            assertTrue("字号 $s 时列宽应不小于前一个", w >= prev)
            prev = w
        }
    }

    @Test
    fun `列宽不会小于1倍`() {
        // 有些 ROM 允许把字号调小，列宽不该跟着缩到放不下时间
        assertEquals(36f, WeekGrid.gutterWidth(WeekGrid.gutterWithSchedule, 0.85f), eps)
    }

    @Test
    fun `列宽有上限保护`() {
        val capped = WeekGrid.gutterWidth(WeekGrid.gutterWithSchedule, 2.0f)
        assertEquals(36f * WeekGrid.maxGutterScale, capped, eps)
        // 2.0× 若无上限会长到 72dp，等于吃掉小屏的一大半可用宽度
        assertTrue("上限应显著低于无保护值", capped < 36f * 2f)
    }

    @Test
    fun `列宽之和恒等于可用宽度`() {
        // 网格必须正好铺满：等式不成立就会右边留白或被裁
        for (maxW in listOf(360f, 392f, 411f, 480f)) {
            for (s in listOf(1.0f, 1.3f, 2.0f)) {
                val gutter = WeekGrid.gutterWidth(WeekGrid.gutterWithSchedule, s)
                val col = WeekGrid.colWidth(maxW, gutter, 7)
                assertEquals(
                    "maxW=$maxW fontScale=$s",
                    maxW,
                    gutter + col * 7,
                    eps,
                )
            }
        }
    }

    @Test
    fun `2倍字号下列宽仍有可读下限`() {
        // 392dp 是这台真机的实际宽度；7 天排下去，每列不该窄到放不下一个字
        val gutter = WeekGrid.gutterWidth(WeekGrid.gutterWithSchedule, 2.0f)
        val col = WeekGrid.colWidth(392f, gutter, 7)
        assertTrue("2.0x 时列宽 $col dp 过窄", col >= 40f)
    }

    @Test
    fun `dayCount为零不除零`() {
        assertEquals(0f, WeekGrid.colWidth(392f, 36f, 0), eps)
    }

    @Test
    fun `块内时间行在1倍字号下显示`() {
        assertFalse(WeekGrid.hideBlockTime(1.0f))
    }

    @Test
    fun `块内时间行在1点3倍字号下隐藏`() {
        assertTrue(WeekGrid.hideBlockTime(1.3f))
    }

    @Test
    fun `阈值边界`() {
        assertFalse("恰好等于阈值时不该隐藏", WeekGrid.hideBlockTime(WeekGrid.largeFontThreshold))
        assertTrue(WeekGrid.hideBlockTime(WeekGrid.largeFontThreshold + 0.01f))
        assertFalse(WeekGrid.hideGutterTimes(WeekGrid.hugeFontThreshold))
        assertTrue(WeekGrid.hideGutterTimes(WeekGrid.hugeFontThreshold + 0.01f))
    }

    @Test
    fun `1倍字号下时间轴时刻保留`() {
        assertFalse(WeekGrid.hideGutterTimes(1.0f))
        assertFalse(WeekGrid.hideGutterTimes(1.3f))
    }

    @Test
    fun `2倍字号下时间轴时刻隐藏`() {
        assertTrue(WeekGrid.hideGutterTimes(2.0f))
    }
}
