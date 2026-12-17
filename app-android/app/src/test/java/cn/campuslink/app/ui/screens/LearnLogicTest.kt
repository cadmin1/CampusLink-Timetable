package cn.campuslink.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * 作业截止文案与倒计时天数的规则。
 *
 * 这两条都是"看起来只是拼字符串"的纯函数，正因如此才更该测：
 * 它们没有编译期约束，写错一个边界（今天/明天、逾期/未逾期）
 * 界面上完全不会报错，只会让用户看错截止日。
 */
class LearnLogicTest {

    // 固定"现在"：2026-10-14 是周三，取整点是为了让小时差好算
    private val now: LocalDateTime = LocalDateTime.of(2026, 10, 14, 10, 0)

    // ----------------------------------------------------- humanizeDeadline

    @Test
    fun `无截止时间`() {
        assertEquals("无截止时间", humanizeDeadline(null, now))
        assertEquals("无截止时间", humanizeDeadline("  ", now))
        // 认不出的格式也走这条，不能让解析失败变成一个空白截止时间
        assertEquals("无截止时间", humanizeDeadline("今晚之前", now))
    }

    @Test
    fun `今天截止`() {
        assertEquals("今天 23:59 截止", humanizeDeadline("2026-10-14T23:59", now))
        // 同一天但时刻已过：不能说"今天 08:00 截止"当作还有效
        assertEquals("已逾期 2 小时", humanizeDeadline("2026-10-14T08:00", now))
    }

    @Test
    fun `明天`() {
        assertEquals("明天 12:00", humanizeDeadline("2026-10-15T12:00", now))
    }

    @Test
    fun `本周内说周几`() {
        // 2026-10-17 是周六
        assertEquals("周六 18:00", humanizeDeadline("2026-10-17T18:00", now))
    }

    @Test
    fun `更远说月日`() {
        // 8 天后：超出"周几"能表达的范围，必须带上日期
        assertEquals("10月22日 09:00", humanizeDeadline("2026-10-22T09:00", now))
        assertEquals("11月3日 22:00", humanizeDeadline("2026-11-03T22:00", now))
    }

    @Test
    fun `逾期按天算`() {
        assertEquals("已逾期 1 天", humanizeDeadline("2026-10-13T23:59", now))
        assertEquals("已逾期 3 天", humanizeDeadline("2026-10-11T09:00", now))
        // 跨月也要对：10-14 减 9-30 = 14 天
        assertEquals("已逾期 14 天", humanizeDeadline("2026-09-30T09:00", now))
    }

    @Test
    fun `带秒和带时区的格式都认`() {
        assertEquals("今天 23:59 截止", humanizeDeadline("2026-10-14T23:59:30", now))
        assertEquals("明天 12:00", humanizeDeadline("2026-10-15T12:00:00", now))
        // 带偏移的时间取它字面上的钟点，不按本机时区换算 ——
        // 否则同一条数据在不同手机上会显示不同的截止时间
        assertEquals("明天 12:00", humanizeDeadline("2026-10-15T12:00:00+08:00", now))
    }

    // ------------------------------------------------------------ daysUntil

    @Test
    fun `当天开考算 0 天`() {
        assertEquals(0L, daysUntil("2026-10-14T08:30", now))
        // 同一天的晚些时候仍然是"今天"
        assertEquals(0L, daysUntil("2026-10-14T23:59", now))
    }

    @Test
    fun `明天开考算 1 天`() {
        assertEquals(1L, daysUntil("2026-10-15T08:30", now))
    }

    @Test
    fun `已结束返回负数`() {
        assertTrue(daysUntil("2026-10-13T08:30", now) < 0)
        assertTrue(daysUntil("2025-12-20T08:30", now) < 0)
        // 昨天刚考完就是 -1，不是 0
        assertEquals(-1L, daysUntil("2026-10-13T23:59", now))
    }

    @Test
    fun `考研日期跨月跨年天数正确`() {
        // 2026-10-14 → 2026-12-19：17(10月剩余) + 30(11月) + 19 = 66
        assertEquals(66L, daysUntil("2026-12-19T08:30", now))
    }

    @Test
    fun `解析不出返回极小值`() {
        assertEquals(Long.MIN_VALUE, daysUntil("", now))
        assertEquals(Long.MIN_VALUE, daysUntil("待定", now))
    }
}
