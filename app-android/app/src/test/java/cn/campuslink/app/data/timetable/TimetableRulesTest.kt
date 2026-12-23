package cn.campuslink.app.data.timetable

import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.local.LocalOverride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 周次 / 学期日历 / 冲突 / 合成 的单元测试。
 *
 * 这一组逻辑决定"某一天到底上不上这门课"，错了不会崩、不会报错，
 * 只会安安静静地显示错的课表 —— 只能靠断言挡。
 */
class TimetableRulesTest {

    // ==================================================================
    // TermCalendar：开学日解析与周次换算
    // ==================================================================

    @Test
    fun `开学日容忍常见写法`() {
        val expect = LocalDate.of(2026, 9, 1)
        // 严格只认 ISO 的话，用户写别的格式会**静默**解析失败 ——
        // 界面看不出异常，表现只是"设了开学日却没跳到本周"。
        assertEquals(expect, TermCalendar.parseDate("2026-09-01"))
        assertEquals(expect, TermCalendar.parseDate("2026/9/1"))
        assertEquals(expect, TermCalendar.parseDate("2026.9.1"))
        assertEquals(expect, TermCalendar.parseDate("2026年9月1日"))
        assertEquals(expect, TermCalendar.parseDate("  2026-9-1  "))
        // 真的解析不出来时才返回 null，而不是抛异常
        assertNull(TermCalendar.parseDate("下周一"))
        assertNull(TermCalendar.parseDate(""))
        assertNull(TermCalendar.parseDate(null))
    }

    @Test
    fun `开学日落在周中时归到那一周的周一`() {
        // 2026-09-03 是周四
        val thursday = LocalDate.of(2026, 9, 3)
        assertEquals(java.time.DayOfWeek.THURSDAY, thursday.dayOfWeek)
        assertEquals(LocalDate.of(2026, 8, 31), TermCalendar.firstMonday(thursday))
    }

    @Test
    fun `周次换算`() {
        val firstMonday = LocalDate.of(2026, 8, 31)
        // 开学当天 = 第 1 周
        assertEquals(1, TermCalendar.currentWeek(firstMonday, LocalDate.of(2026, 8, 31)))
        // 第 1 周周日仍是第 1 周
        assertEquals(1, TermCalendar.currentWeek(firstMonday, LocalDate.of(2026, 9, 6)))
        // 第 2 周周一
        assertEquals(2, TermCalendar.currentWeek(firstMonday, LocalDate.of(2026, 9, 7)))
        // 开学前不会算出 0 或负数（界面会出现"第 0 周"）
        assertEquals(1, TermCalendar.currentWeek(firstMonday, LocalDate.of(2026, 8, 1)))
        // 第 10 周
        assertEquals(10, TermCalendar.currentWeek(firstMonday, LocalDate.of(2026, 11, 2)))
    }

    @Test
    fun `按周次反推开学日能回到同一周`() {
        // 用户回答"现在是第 7 周"，我们反推开学日；反推出来的日期
        // 必须让 currentWeek 算回 7 —— 否则用户答了也不对。
        val today = LocalDate.of(2026, 10, 15)
        val thisMonday = TermCalendar.firstMonday(today)
        val derived = thisMonday.minusWeeks(6)      // 第 7 周 → 回退 6 周
        assertEquals(7, TermCalendar.currentWeek(derived, today))
    }


    // ==================================================================
    // WeekRules
    // ==================================================================

    @Test
    fun `周次过滤`() {
        assertTrue(WeekRules.showsInWeek(WeekRules.ALL, null, 7))
        assertTrue(WeekRules.showsInWeek(WeekRules.ODD, null, 3))
        assertFalse(WeekRules.showsInWeek(WeekRules.ODD, null, 4))
        assertTrue(WeekRules.showsInWeek(WeekRules.EVEN, null, 4))
        assertFalse(WeekRules.showsInWeek(WeekRules.EVEN, null, 3))
        assertTrue(WeekRules.showsInWeek(WeekRules.CUSTOM, "1,3,5", 3))
        assertFalse(WeekRules.showsInWeek(WeekRules.CUSTOM, "1,3,5", 4))
    }

    @Test
    fun `全周与任何非空周次都相交`() {
        assertTrue(WeekRules.intersect(null, null))
        assertTrue(WeekRules.intersect(null, setOf(3)))
        assertTrue(WeekRules.intersect(setOf(3), null))
        assertFalse(WeekRules.intersect(setOf(1, 3), setOf(2, 4)))
        assertTrue(WeekRules.intersect(setOf(1, 3), setOf(3, 5)))
    }

    @Test
    fun `周次模式之间是否相交`() {
        // 单周课与双周课排同一时段**不算**冲突
        assertFalse(WeekRules.intersects(WeekRules.ODD, null, WeekRules.EVEN, null))
        assertTrue(WeekRules.intersects(WeekRules.ODD, null, WeekRules.ALL, null))
        assertTrue(WeekRules.intersects(WeekRules.ODD, null, WeekRules.CUSTOM, "1,3,7"))
        assertFalse(WeekRules.intersects(WeekRules.ODD, null, WeekRules.CUSTOM, "2,4,6"))
    }

    @Test
    fun `周次文案`() {
        assertNull(WeekRules.label(WeekRules.ALL, null))
        assertEquals("单周", WeekRules.label(WeekRules.ODD, null))
        assertEquals("双周", WeekRules.label(WeekRules.EVEN, null))
        assertEquals("1-16 周", WeekRules.label(WeekRules.CUSTOM, "1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16"))
        assertEquals("1,3,5 周", WeekRules.label(WeekRules.CUSTOM, "1,3,5"))
        assertEquals("第 7 周", WeekRules.label(WeekRules.CUSTOM, "7"))
        // 区间要压缩，不能把 16 个数字全列出来
        assertEquals("1-3,7 周", WeekRules.label(WeekRules.CUSTOM, "1,2,3,7"))
    }

    @Test
    fun `周次数字解析会去重排序并过滤越界`() {
        assertEquals(listOf(1, 3, 5), WeekRules.parseNumbers("5,1,3,1"))
        assertNull(WeekRules.parseNumbers("0,99"))
        assertNull(WeekRules.parseNumbers(""))
        assertNull(WeekRules.parseNumbers(null))
    }

    // ==================================================================
    // TermCalendar
    // ==================================================================

    @Test
    fun `第一周是包含开学日的那个自然周`() {
        // 2026-09-02 是周三
        val start = LocalDate.of(2026, 9, 2)
        val monday = TermCalendar.firstMonday(start)
        assertEquals(LocalDate.of(2026, 8, 31), monday)
        assertEquals(1, TermCalendar.weekOf(monday, start))
        assertEquals(1, TermCalendar.weekOf(monday, LocalDate.of(2026, 9, 6)))
        assertEquals(2, TermCalendar.weekOf(monday, LocalDate.of(2026, 9, 7)))
    }

    @Test
    fun `周次与日期互转`() {
        val monday = TermCalendar.firstMonday(LocalDate.of(2026, 9, 2))
        assertEquals(LocalDate.of(2026, 8, 31), TermCalendar.dateOf(monday, 1, 1))
        assertEquals(LocalDate.of(2026, 9, 2), TermCalendar.dateOf(monday, 1, 3))
        assertEquals(LocalDate.of(2026, 9, 7), TermCalendar.dateOf(monday, 2, 1))
        assertEquals(LocalDate.of(2026, 9, 11), TermCalendar.dateOf(monday, 2, 5))
    }

    @Test
    fun `开学前算作第 0 周以内 当前周最小为 1`() {
        val monday = TermCalendar.firstMonday(LocalDate.of(2026, 9, 2))
        assertEquals(0, TermCalendar.weekOf(monday, LocalDate.of(2026, 8, 24)))
        assertEquals(1, TermCalendar.currentWeek(monday, LocalDate.of(2026, 8, 24)))
    }

    // ==================================================================
    // CourseConflict
    // ==================================================================

    private fun entry(
        id: String,
        name: String = "课",
        day: Int = 1,
        ps: Int = 1,
        pe: Int = 2,
        pattern: String = WeekRules.ALL,
        weeks: String? = null,
        room: String? = null,
        term: String = "TRM-2026F",
    ) = LocalEntry(
        entryId = id,
        termId = term,
        courseCode = "C",
        courseName = name,
        teachingClassCode = null,
        teacherName = null,
        dayOfWeek = day,
        periodStart = ps,
        periodEnd = pe,
        startTime = null,
        endTime = null,
        weekPattern = pattern,
        weekNumbers = weeks,
        classroomRaw = room,
        note = null,
        color = null,
        source = "MANUAL",
        serverVersion = 0,
        syncState = "SYNCED",
        updatedAt = 0L,
        deletedAt = null,
    )

    @Test
    fun `同时段同周次判为时间冲突`() {
        val existing = listOf(entry("e1", name = "高数", day = 1, ps = 1, pe = 2))
        val target = entry("e2", name = "物理", day = 1, ps = 2, pe = 3)
        val hits = CourseConflict.find(target, existing)
        assertEquals(1, hits.size)
        assertEquals(ConflictKind.TIME, hits[0].kind)
    }

    @Test
    fun `节次只是相邻不算冲突`() {
        val existing = listOf(entry("e1", day = 1, ps = 1, pe = 2))
        val target = entry("e2", day = 1, ps = 3, pe = 4)
        assertTrue(CourseConflict.find(target, existing).isEmpty())
    }

    @Test
    fun `单周与双周不算冲突`() {
        val existing = listOf(entry("e1", day = 2, ps = 1, pe = 2, pattern = WeekRules.ODD))
        val target = entry("e2", day = 2, ps = 1, pe = 2, pattern = WeekRules.EVEN)
        assertTrue(CourseConflict.find(target, existing).isEmpty())
    }

    @Test
    fun `周次无交集不算冲突`() {
        val existing = listOf(
            entry("e1", day = 3, ps = 1, pe = 2, pattern = WeekRules.CUSTOM, weeks = "1,2,3"),
        )
        val target = entry("e2", day = 3, ps = 1, pe = 2, pattern = WeekRules.CUSTOM, weeks = "8,9")
        assertTrue(CourseConflict.find(target, existing).isEmpty())
    }

    @Test
    fun `同教室但时段不重叠算软冲突`() {
        val existing = listOf(entry("e1", day = 4, ps = 1, pe = 2, room = "教三201"))
        val target = entry("e2", day = 4, ps = 5, pe = 6, room = "教三 201")
        val hits = CourseConflict.find(target, existing)
        assertEquals(1, hits.size)
        assertEquals(ConflictKind.ROOM, hits[0].kind)
    }

    @Test
    fun `自己跟自己不算冲突`() {
        val self = entry("e1", day = 1, ps = 1, pe = 2)
        assertTrue(CourseConflict.find(self, listOf(self)).isEmpty())
    }

    @Test
    fun `不同学期的课互不冲突`() {
        val existing = listOf(entry("e1", day = 1, ps = 1, pe = 2, term = "TRM-2025F"))
        val target = entry("e2", day = 1, ps = 1, pe = 2, term = "TRM-2026F")
        assertTrue(CourseConflict.find(target, existing).isEmpty())
    }

    // ==================================================================
    // TimetableComposer
    // ==================================================================

    private val start = LocalDate.of(2026, 9, 2) // 周三
    private val monday = TermCalendar.firstMonday(start) // 2026-08-31

    @Test
    fun `没有开学日时按星期匹配并忽略调课`() {
        val entries = listOf(entry("e1", day = 3, ps = 1, pe = 2))
        val overrides = listOf(
            LocalOverride(
                overrideId = "o1", entryId = "e1", date = "2026-09-02",
                cancelled = true, dayOfWeek = null, periodStart = null,
                periodEnd = null, classroomRaw = null, note = null, createdAt = 0L,
            ),
        )
        val blocks = TimetableComposer.blocksForDate(
            entries, overrides, LocalDate.of(2026, 9, 2), firstMonday = null,
        )
        // 无法定位日期，调课不生效，但课表照常显示
        assertEquals(1, blocks.size)
        assertFalse(blocks[0].moved)
    }

    @Test
    fun `正常课次按日期渲染`() {
        val entries = listOf(entry("e1", day = 3, ps = 1, pe = 2))
        val blocks = TimetableComposer.blocksForDate(
            entries, emptyList(), LocalDate.of(2026, 9, 2), monday,
        )
        assertEquals(1, blocks.size)
        assertEquals(3, blocks[0].dayOfWeek)
        assertFalse(blocks[0].moved)
    }

    @Test
    fun `停课后那一天不再出现`() {
        val entries = listOf(entry("e1", day = 3, ps = 1, pe = 2))
        val overrides = listOf(
            LocalOverride(
                overrideId = "o1", entryId = "e1", date = "2026-09-02",
                cancelled = true, dayOfWeek = null, periodStart = null,
                periodEnd = null, classroomRaw = null, note = null, createdAt = 0L,
            ),
        )
        val blocks = TimetableComposer.blocksForDate(
            entries, overrides, LocalDate.of(2026, 9, 2), monday,
        )
        assertTrue("停课的课次不应该出现", blocks.isEmpty())
    }

    @Test
    fun `调课后出现在新的星期且标记为已调课`() {
        val entries = listOf(entry("e1", day = 3, ps = 1, pe = 2))
        val overrides = listOf(
            LocalOverride(
                overrideId = "o1", entryId = "e1", date = "2026-09-02",
                cancelled = false, dayOfWeek = 5, periodStart = 3, periodEnd = 4,
                classroomRaw = "教五101", note = null, createdAt = 0L,
            ),
        )
        // 原来的周三不应该再有课
        assertTrue(
            TimetableComposer.blocksForDate(
                entries, overrides, LocalDate.of(2026, 9, 2), monday,
            ).isEmpty(),
        )
        // 调到的周五应该出现，并且带调课标记与新教室
        val moved = TimetableComposer.blocksForDate(
            entries, overrides, LocalDate.of(2026, 9, 4), monday,
        )
        assertEquals(1, moved.size)
        assertTrue(moved[0].moved)
        assertEquals(3, moved[0].periodStart)
        assertEquals("教五101", moved[0].classroomRaw)
    }

    @Test
    fun `调课只在原课次所在那一周生效`() {
        val entries = listOf(entry("e1", day = 3, ps = 1, pe = 2))
        val overrides = listOf(
            LocalOverride(
                overrideId = "o1", entryId = "e1", date = "2026-09-02",
                cancelled = false, dayOfWeek = 5, periodStart = 3, periodEnd = 4,
                classroomRaw = null, note = null, createdAt = 0L,
            ),
        )
        // 下一周的周五不该带着上一周的调课
        val nextWeekFriday = LocalDate.of(2026, 9, 11)
        assertTrue(
            TimetableComposer.blocksForDate(entries, overrides, nextWeekFriday, monday).isEmpty(),
        )
    }

    @Test
    fun `周视图逐日合成与今日视图一致`() {
        val entries = listOf(
            entry("e1", day = 1, ps = 1, pe = 2),
            entry("e2", day = 3, ps = 3, pe = 4, pattern = WeekRules.ODD),
        )
        val week = TimetableComposer.blocksForWeek(entries, emptyList(), 1, monday, dayCount = 7)
        assertEquals(1, week[1]?.size)
        assertEquals(1, week[3]?.size) // 第 1 周是单周，双周课不出现
        assertTrue(week[2].orEmpty().isEmpty())

        val week2 = TimetableComposer.blocksForWeek(entries, emptyList(), 2, monday, dayCount = 7)
        assertTrue("第 2 周不该有单周课", week2[3].orEmpty().isEmpty())
    }

    @Test
    fun `按星期过滤会排除其它天的课`() {
        val entries = listOf(
            entry("e1", day = 1, ps = 1, pe = 2),
            entry("e2", day = 5, ps = 1, pe = 2),
        )
        val blocks = TimetableComposer.blocksForDate(
            entries, emptyList(), LocalDate.of(2026, 9, 4), monday, // 周五
        )
        assertEquals(1, blocks.size)
        assertEquals("e2", blocks[0].entry.entryId)
    }
}
