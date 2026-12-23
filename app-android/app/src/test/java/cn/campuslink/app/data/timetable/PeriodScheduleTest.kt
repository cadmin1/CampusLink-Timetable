package cn.campuslink.app.data.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 内置作息表。
 *
 * 这些时间是学生**照它出门**的数据 —— 错一分钟就会迟到，
 * 而错了以后没人会怀疑是 App 的问题。所以逐条断言，
 * 而不是"看起来对就行"。
 */
class PeriodScheduleTest {

    private val zj = PeriodSchedules.ZHIJIANG

    @Test
    fun `之江学院作息与官方课程时间表一致`() {
        // 逐条核对：上午 1-5、下午 6-9、晚上 10-13
        assertEquals("8:25-9:05", zj.timeOf(1)!!.range)
        assertEquals("9:10-9:50", zj.timeOf(2)!!.range)
        assertEquals("10:00-10:40", zj.timeOf(3)!!.range)
        assertEquals("10:45-11:25", zj.timeOf(4)!!.range)
        assertEquals("11:30-12:10", zj.timeOf(5)!!.range)
        assertEquals("13:20-14:00", zj.timeOf(6)!!.range)
        assertEquals("14:05-14:45", zj.timeOf(7)!!.range)
        assertEquals("14:55-15:35", zj.timeOf(8)!!.range)
        assertEquals("15:40-16:20", zj.timeOf(9)!!.range)
        assertEquals("18:30-19:10", zj.timeOf(10)!!.range)
        // 11 节 19:11 开始 —— 与 10 节只隔 1 分钟，看着奇怪但原表如此
        assertEquals("19:11-19:50", zj.timeOf(11)!!.range)
        assertEquals("19:51-20:30", zj.timeOf(12)!!.range)
        assertEquals("20:31-21:10", zj.timeOf(13)!!.range)
    }

    @Test
    fun `节次是连续且从 1 开始的`() {
        val indexes = zj.periods.map { it.index }
        assertEquals((1..13).toList(), indexes)
    }

    @Test
    fun `每节的结束时间都晚于开始时间`() {
        // 手录数据最容易把两个时间写反，而写反了在界面上看不太出来
        zj.periods.forEach { p ->
            assertTrue(
                "第 ${p.index} 节时间颠倒了：${p.range}",
                toMinutes(p.end) > toMinutes(p.start),
            )
        }
    }

    @Test
    fun `跨节次区间取首节的开始与末节的结束`() {
        // "3-4 节" 应当显示 10:00-11:25，中间那 5 分钟休息不体现在区间里
        assertEquals("10:00-11:25", zj.rangeOf(3, 4))
        assertEquals("8:25-9:50", zj.rangeOf(1, 2))
        assertEquals("18:30-19:50", zj.rangeOf(10, 11))
        // 单节
        assertEquals("8:25-9:05", zj.rangeOf(1, 1))
    }

    @Test
    fun `超出范围的节次返回 null 而不是编一个时间`() {
        // 编一个时间比不显示更糟：学生会按它去上课
        assertNull(zj.timeOf(0))
        assertNull(zj.timeOf(99))
        assertNull(zj.rangeOf(12, 99))
        assertNull(zj.rangeOf(99, 100))
    }

    @Test
    fun `左侧时间轴取开始时间`() {
        assertEquals("8:25", zj.startOf(1))
        assertEquals("13:20", zj.startOf(6))
        assertNull(zj.startOf(20))
    }

    @Test
    fun `按 id 查表`() {
        assertEquals("之江学院", PeriodSchedules.byId("zhijiang")?.name)
        assertEquals("通用（8:00 上课）", PeriodSchedules.byId("common")?.name)
        // 未知 id 与"不显示时间"都返回 null，界面据此隐藏时间
        assertNull(PeriodSchedules.byId("nope"))
        assertNull(PeriodSchedules.byId(PeriodSchedules.NONE_ID))
        assertNull(PeriodSchedules.byId(null))
    }

    @Test
    fun `通用作息也要自洽`() {
        val c = PeriodSchedules.COMMON
        assertTrue(c.periods.size >= 8)
        c.periods.forEach { p ->
            assertTrue("第 ${p.index} 节时间颠倒", toMinutes(p.end) > toMinutes(p.start))
        }
        assertEquals((1..c.periods.size).toList(), c.periods.map { it.index })
    }

    // ==================================================================
    // 倒计时用的时刻判断
    // ==================================================================

    @Test
    fun `判断现在在第几节`() {
        val zj = PeriodSchedules.ZHIJIANG
        // 第 1 节 8:25-9:05
        assertEquals(1, zj.periodAt(java.time.LocalTime.of(8, 25)))
        assertEquals(1, zj.periodAt(java.time.LocalTime.of(8, 50)))
        // 结束时刻算"已经下课"，否则进度条会显示成 100% 还在上课
        assertNull(zj.periodAt(java.time.LocalTime.of(9, 5)))
        // 课间 9:05-9:10 不属于任何一节
        assertNull(zj.periodAt(java.time.LocalTime.of(9, 7)))
        // 第 2 节
        assertEquals(2, zj.periodAt(java.time.LocalTime.of(9, 10)))
        // 下午预备铃 13:15 —— 不是正课，不该被当成在上课
        assertNull(zj.periodAt(java.time.LocalTime.of(13, 15)))
        // 晚上最后一节
        assertEquals(13, zj.periodAt(java.time.LocalTime.of(20, 40)))
        assertNull(zj.periodAt(java.time.LocalTime.of(23, 0)))
    }

    @Test
    fun `找下一节`() {
        val zj = PeriodSchedules.ZHIJIANG
        // 课间 9:55 → 下一节是第 3 节（10:00）
        assertEquals(3, zj.nextPeriodAfter(java.time.LocalTime.of(9, 55))!!.index)
        assertEquals("10:00", zj.nextPeriodAfter(java.time.LocalTime.of(9, 55))!!.start)
        // 早上 6 点 → 第 1 节
        assertEquals(1, zj.nextPeriodAfter(java.time.LocalTime.of(6, 0))!!.index)
        // 晚上 22 点 → 今天已经没有课了
        assertNull(zj.nextPeriodAfter(java.time.LocalTime.of(22, 0)))
    }

    @Test
    fun `开始与结束时刻能解析成 LocalTime`() {
        val zj = PeriodSchedules.ZHIJIANG
        // "8:25" 不是补零写法，直接用 LocalTime.parse 会抛异常
        assertEquals(java.time.LocalTime.of(8, 25), zj.startAt(1))
        assertEquals(java.time.LocalTime.of(9, 5), zj.endAt(1))
        assertEquals(java.time.LocalTime.of(13, 20), zj.startAt(6))
        assertNull(zj.startAt(99))
    }

    // ==================================================================
    // 按午休 / 晚饭分段
    // ==================================================================

    @Test
    fun `之江学院按午休和晚饭切成三段`() {
        val zj = PeriodSchedules.ZHIJIANG
        val groups = zj.groups()
        assertEquals("应切成上午/下午/晚上三段", 3, groups.size)
        // 上午 1-5、下午 6-9、晚上 10-13
        assertEquals(listOf(1, 2, 3, 4, 5), groups[0].map { it.index })
        assertEquals(listOf(6, 7, 8, 9), groups[1].map { it.index })
        assertEquals(listOf(10, 11, 12, 13), groups[2].map { it.index })
    }

    @Test
    fun `分段依据是实际间隔而不是写死的节次号`() {
        val zj = PeriodSchedules.ZHIJIANG
        // 上午最后一节 12:10 结束、下午第一节 13:20 开始 → 70 分钟
        assertTrue(zj.isGroupStart(6))
        assertTrue(zj.isGroupStart(10))
        assertTrue(zj.isGroupStart(1))
        // 课间只有 5-10 分钟，不该被切开
        assertFalse(zj.isGroupStart(2))
        assertFalse(zj.isGroupStart(3))
        assertFalse(zj.isGroupStart(7))
    }

    @Test
    fun `分组归属正确`() {
        val zj = PeriodSchedules.ZHIJIANG
        assertEquals(0, zj.groupIndexOf(1))
        assertEquals(0, zj.groupIndexOf(5))
        assertEquals(1, zj.groupIndexOf(6))
        assertEquals(2, zj.groupIndexOf(13))
        assertEquals(-1, zj.groupIndexOf(99))
    }

    @Test
    fun `没有长间隔时只有一段`() {
        // 一份连续排课的作息（每节间隔 10 分钟）不该被切碎
        val tight = PeriodSchedule(
            id = "t", name = "t",
            periods = listOf(
                PeriodTime(1, "8:00", "8:45"),
                PeriodTime(2, "8:55", "9:40"),
                PeriodTime(3, "9:50", "10:35"),
            ),
        )
        assertEquals(1, tight.groups().size)
    }

    @Test
    fun `自定义间隔阈值`() {
        val zj = PeriodSchedules.ZHIJIANG
        // 把线降到 30 分钟，5-6 之间（70 分钟）仍然切，但 4-5 之间（5 分钟）不切
        assertEquals(3, zj.groups(gapMinutes = 30).size)
        // 把线提到 200 分钟，连晚饭那段（130 分钟）也不算断了
        assertEquals(1, zj.groups(gapMinutes = 200).size)
    }

    private fun toMinutes(hhmm: String): Int {
        val parts = hhmm.split(':')
        return parts[0].toInt() * 60 + parts[1].toInt()
    }
}
