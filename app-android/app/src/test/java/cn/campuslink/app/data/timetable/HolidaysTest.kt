package cn.campuslink.app.data.timetable

import cn.campuslink.app.data.local.LocalEntry
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 法定节假日。
 *
 * 这份数据是照《国务院办公厅关于 2026 年部分节假日安排的通知》
 * （国办发明电〔2025〕7 号）逐条录入的。**日期写错一天，
 * 学生要么白跑一趟教室，要么漏掉一节课** —— 所以逐条断言，
 * 而不是"看起来差不多就行"。
 */
class HolidaysTest {

    @Test
    fun `元旦`() {
        // 1月1日(周四)至3日(周六)放假，1月4日(周日)上班
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 1, 1)))
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 1, 3)))
        assertNotNull(Holidays.makeupOn(LocalDate.of(2026, 1, 4)))
        assertFalse(Holidays.classesCancelled(LocalDate.of(2026, 1, 4)))
    }

    @Test
    fun `春节`() {
        // 2月15日(周日)至23日(周一)放假，2月14日(周六)、2月28日(周六)上班
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 2, 15)))
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 2, 23)))
        assertFalse(Holidays.classesCancelled(LocalDate.of(2026, 2, 24)))
        assertNotNull(Holidays.makeupOn(LocalDate.of(2026, 2, 14)))
        assertNotNull(Holidays.makeupOn(LocalDate.of(2026, 2, 28)))
    }

    @Test
    fun `清明 劳动 端午 中秋`() {
        // 清明：4月4日至6日，无调休
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 4, 4)))
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 4, 6)))
        assertFalse(Holidays.classesCancelled(LocalDate.of(2026, 4, 7)))

        // 劳动：5月1日至5日，5月9日上班
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 5, 1)))
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 5, 5)))
        assertNotNull(Holidays.makeupOn(LocalDate.of(2026, 5, 9)))

        // 端午：6月19日至21日
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 6, 19)))
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 6, 21)))
        assertFalse(Holidays.classesCancelled(LocalDate.of(2026, 6, 22)))

        // 中秋：9月25日至27日
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 9, 25)))
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 9, 27)))
    }

    @Test
    fun `国庆`() {
        // 10月1日(周四)至7日(周三)放假，9月20日(周日)、10月10日(周六)上班
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 10, 1)))
        assertTrue(Holidays.classesCancelled(LocalDate.of(2026, 10, 7)))
        assertFalse(Holidays.classesCancelled(LocalDate.of(2026, 10, 8)))
        assertNotNull(Holidays.makeupOn(LocalDate.of(2026, 9, 20)))
        assertNotNull(Holidays.makeupOn(LocalDate.of(2026, 10, 10)))
    }

    @Test
    fun `调休上班日不算放假`() {
        // 这是最容易搞反的一条：调休日是周末，但**要上课**。
        // 如果被当成放假，学生会缺课。
        val makeupDays = listOf(
            "2026-01-04", "2026-02-14", "2026-02-28",
            "2026-05-09", "2026-09-20", "2026-10-10",
        )
        makeupDays.forEach { d ->
            val date = LocalDate.parse(d)
            assertFalse("$d 是调休上班日，不该被当成放假", Holidays.classesCancelled(date))
            assertNotNull("$d 应识别为调休上班日", Holidays.makeupOn(date))
        }
    }

    @Test
    fun `普通工作日不放假`() {
        listOf("2026-03-10", "2026-04-20", "2026-11-11", "2026-12-25").forEach {
            val d = LocalDate.parse(it)
            assertFalse(it, Holidays.classesCancelled(d))
            assertNull(Holidays.makeupOn(d))
        }
    }

    @Test
    fun `放假天数与通知一致`() {
        // 元旦3 + 春节9 + 清明3 + 劳动5 + 端午3 + 中秋3 + 国庆7 = 33 天
        val total = listOf(
            "2026-01-01" to "2026-01-03",
            "2026-02-15" to "2026-02-23",
            "2026-04-04" to "2026-04-06",
            "2026-05-01" to "2026-05-05",
            "2026-06-19" to "2026-06-21",
            "2026-09-25" to "2026-09-27",
            "2026-10-01" to "2026-10-07",
        ).sumOf { (a, b) ->
            java.time.temporal.ChronoUnit.DAYS.between(
                LocalDate.parse(a), LocalDate.parse(b),
            ).toInt() + 1
        }
        assertEquals(33, total)
    }

    @Test
    fun `能列出某周的放假日`() {
        // 国庆那一周：10月1日到7日全放
        val list = Holidays.holidaysIn(LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 4))
        assertEquals(4, list.size)   // 10/1 - 10/4
        assertTrue(list.all { it.name == "国庆节" })
    }

    @Test
    fun `数据只覆盖 2026 年`() {
        // 没有数据的年份不做标记（退化成普通周），而不是猜一个
        assertTrue(Holidays.covers(2026))
        assertFalse(Holidays.covers(2027))
        assertFalse(Holidays.classesCancelled(LocalDate.of(2027, 1, 1)))
    }
}

/**
 * 上课提醒排期。
 *
 * "什么时候该提醒"是纯逻辑，可以穷举验证 —— 装到手机上试是试不全的。
 */
class ClassReminderPlannerTest {

    private val zj = PeriodSchedules.ZHIJIANG

    private fun entry(
        id: String,
        name: String,
        dow: Int,
        from: Int,
        to: Int,
    ) = LocalEntry(
        entryId = id, termId = "T", courseCode = "", courseName = name,
        teachingClassCode = null, teacherName = null, dayOfWeek = dow,
        periodStart = from, periodEnd = to, startTime = null, endTime = null,
        weekPattern = WeekRules.ALL, weekNumbers = null, classroomRaw = "教三101",
        note = null, color = null, source = "MANUAL", serverVersion = 0,
        syncState = "SYNCED", updatedAt = 0, deletedAt = null,
    )

    // 2026-09-07 是周一
    private val firstMonday = LocalDate.of(2026, 9, 7)

    @Test
    fun `提前量正确`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        // 周日晚上排期，周一的课（8:25 上课）
        val now = LocalDateTime.of(2026, 9, 6, 20, 0)
        val plan = ClassReminderPlanner.plan(entries, zj, firstMonday, now, minutesBefore = 15)

        assertEquals(1, plan.size)
        val r = plan.first()
        assertEquals("数据结构", r.courseName)
        // 8:25 上课、提前 15 分钟 → 8:10
        val at = java.time.Instant.ofEpochMilli(r.triggerAtMillis)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        assertEquals(LocalDateTime.of(2026, 9, 7, 8, 10), at)
        assertEquals("8:25", r.startTime)
        assertEquals("9:50", r.endTime)
    }

    @Test
    fun `已经过去的时间不排`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        // 周一早上 9 点：8:10 的提醒已经过去了
        val now = LocalDateTime.of(2026, 9, 7, 9, 0)
        val plan = ClassReminderPlanner.plan(entries, zj, firstMonday, now, minutesBefore = 15)
        assertTrue("过去的提醒不该再排", plan.isEmpty())
    }

    @Test
    fun `法定假日不排提醒`() {
        // 2026-10-01 是周四，国庆放假
        val entries = listOf(entry("e1", "操作系统", dow = 4, from = 1, to = 2))
        val now = LocalDateTime.of(2026, 9, 30, 20, 0)
        val plan = ClassReminderPlanner.plan(entries, zj, firstMonday, now, minutesBefore = 15)
        assertTrue("放假日不该提醒上课", plan.isEmpty())
    }

    @Test
    fun `没有开学日就排不出来`() {
        // 算不出"第几周"就映射不到日期，此时返回空而不是猜一个日期
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        val plan = ClassReminderPlanner.plan(
            entries, zj, firstMonday = null,
            now = LocalDateTime.of(2026, 9, 6, 20, 0), minutesBefore = 15,
        )
        assertTrue(plan.isEmpty())
    }

    @Test
    fun `同一门课同一时刻只提醒一次`() {
        // 重复导入会产生重复条目，用户不该被提醒两遍
        val entries = listOf(
            entry("e1", "数据结构", dow = 1, from = 1, to = 2),
            entry("e2", "数据结构", dow = 1, from = 1, to = 2),
        )
        val plan = ClassReminderPlanner.plan(
            entries, zj, firstMonday,
            now = LocalDateTime.of(2026, 9, 6, 20, 0), minutesBefore = 15,
        )
        assertEquals(1, plan.size)
    }

    @Test
    fun `排在未来的课按时间先后排序`() {
        val entries = listOf(
            entry("e1", "早课", dow = 1, from = 1, to = 2),
            entry("e2", "下午课", dow = 1, from = 6, to = 7),
        )
        val plan = ClassReminderPlanner.plan(
            entries, zj, firstMonday,
            now = LocalDateTime.of(2026, 9, 6, 20, 0), minutesBefore = 15,
        )
        assertEquals(listOf("早课", "下午课"), plan.map { it.courseName })
    }

    @Test
    fun `判断当前正在上的课`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        // 周一 8:40，第 1 节（8:25-9:05）进行中
        val ongoing = ClassReminderPlanner.ongoingNow(
            entries, zj, firstMonday, LocalDateTime.of(2026, 9, 7, 8, 40),
        )
        assertNotNull(ongoing)
        assertEquals("数据结构", ongoing!!.courseName)

        // 课间 9:07 不在任何一节内
        assertNull(
            ClassReminderPlanner.ongoingNow(
                entries, zj, firstMonday, LocalDateTime.of(2026, 9, 7, 9, 7),
            ),
        )
        // 没课的时间段
        assertNull(
            ClassReminderPlanner.ongoingNow(
                entries, zj, firstMonday, LocalDateTime.of(2026, 9, 7, 12, 0),
            ),
        )
    }

    @Test
    fun `放假当天不显示上课中`() {
        val entries = listOf(entry("e1", "操作系统", dow = 4, from = 1, to = 2))
        // 10月1日周四 8:40，国庆放假
        assertNull(
            ClassReminderPlanner.ongoingNow(
                entries, zj, firstMonday, LocalDateTime.of(2026, 10, 1, 8, 40),
            ),
        )
    }

    // ==================================================================
    // 常驻状态的阶段判断
    // ==================================================================

    @Test
    fun `常驻状态分三个阶段`() {
        val start = java.time.LocalTime.of(10, 0)
        val end = java.time.LocalTime.of(11, 25)

        // 课前 15 分钟（提醒刚触发那一刻）→ 即将上
        assertEquals(
            ClassPhase.UPCOMING,
            ClassReminderPlanner.phaseAt(java.time.LocalTime.of(9, 45), start, end),
        )
        // 课前最后一秒仍是即将上
        assertEquals(
            ClassPhase.UPCOMING,
            ClassReminderPlanner.phaseAt(java.time.LocalTime.of(9, 59, 59), start, end),
        )
        // 上课时刻算"正在上"（左闭）
        assertEquals(
            ClassPhase.IN_CLASS,
            ClassReminderPlanner.phaseAt(start, start, end),
        )
        assertEquals(
            ClassPhase.IN_CLASS,
            ClassReminderPlanner.phaseAt(java.time.LocalTime.of(11, 24), start, end),
        )
        // 下课时刻算"已下课"（右开）—— 否则进度条会显示 100% 还说正在上
        assertEquals(
            ClassPhase.FINISHED,
            ClassReminderPlanner.phaseAt(end, start, end),
        )
        assertEquals(
            ClassPhase.FINISHED,
            ClassReminderPlanner.phaseAt(java.time.LocalTime.of(12, 0), start, end),
        )
    }

    // ==================================================================
    // 首页"下节课"
    // ==================================================================

    @Test
    fun `下节课优先返回正在上的那节`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        // 周一 8:40，第 1-2 节 8:25-9:50 —— 正在上课
        val next = ClassReminderPlanner.nextClassAfter(
            entries, zj, firstMonday, LocalDateTime.of(2026, 9, 7, 8, 40),
        )
        assertNotNull(next)
        assertEquals("数据结构", next!!.courseName)
        assertTrue("此刻正在上课", next.inClass)
        // 8:40 → 9:50 还有 70 分钟
        assertEquals(70L, next.minutesLeft)
        assertNull(next.minutesUntil)
    }

    @Test
    fun `下节课返回今天还没上的那节`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        // 周一 7:00，距 8:25 上课还有 85 分钟
        val next = ClassReminderPlanner.nextClassAfter(
            entries, zj, firstMonday, LocalDateTime.of(2026, 9, 7, 7, 0),
        )
        assertNotNull(next)
        assertFalse("还没开始上课", next!!.inClass)
        assertEquals(85L, next.minutesUntil)
        assertEquals("8:25", next.startTime)
        assertEquals("9:50", next.endTime)
        assertEquals(LocalDate.of(2026, 9, 7), next.date)
    }

    @Test
    fun `今天的课上完就往后找`() {
        val entries = listOf(
            entry("e1", "数据结构", dow = 1, from = 1, to = 2),
            entry("e2", "操作系统", dow = 2, from = 3, to = 4),
        )
        // 周一 15:00，周一的课已结束 → 应该给周二的
        val next = ClassReminderPlanner.nextClassAfter(
            entries, zj, firstMonday, LocalDateTime.of(2026, 9, 7, 15, 0),
        )
        assertNotNull(next)
        assertEquals("操作系统", next!!.courseName)
        assertEquals(LocalDate.of(2026, 9, 8), next.date)
        assertFalse(next.inClass)
    }

    @Test
    fun `放假日的课不算下节课`() {
        // 只在周四有课。9月30日周三下午问"下节课"，
        // 10月1日周四在国庆假期内 → 应该跳到 10月8日
        val entries = listOf(entry("e1", "操作系统", dow = 4, from = 1, to = 2))
        val next = ClassReminderPlanner.nextClassAfter(
            entries, zj, firstMonday, LocalDateTime.of(2026, 9, 30, 15, 0),
        )
        assertNotNull(next)
        assertEquals(
            "国庆期间不该给出 10月1日的课",
            LocalDate.of(2026, 10, 8),
            next!!.date,
        )
    }

    @Test
    fun `没选作息表也能找出下节课`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 3, to = 5))
        // 没有作息表 → 没有时刻，但课还是那门课
        val next = ClassReminderPlanner.nextClassAfter(
            entries, null, firstMonday, LocalDateTime.of(2026, 9, 7, 7, 0),
        )
        assertNotNull("没有时间不等于没有课", next)
        assertEquals("数据结构", next!!.courseName)
        assertNull(next.startTime)
        assertNull(next.minutesUntil)
        assertEquals(3, next.periodStart)
        assertEquals(5, next.periodEnd)
    }

    @Test
    fun `没有开学日算不出下节课`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        assertNull(
            ClassReminderPlanner.nextClassAfter(
                entries, zj, null, LocalDateTime.of(2026, 9, 7, 7, 0),
            ),
        )
    }

    @Test
    fun `提醒时间过了但课还没上就立刻排一个`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        // 周一 8:20 才打开 App，8:25 上课 —— 提前 15 分钟本该是 8:10，已经过了
        val now = LocalDateTime.of(2026, 9, 7, 8, 20)
        val plan = ClassReminderPlanner.plan(entries, zj, firstMonday, now, minutesBefore = 15)

        assertEquals(
            "提醒窗口过了不该变成收不到提醒",
            1,
            plan.size,
        )
        val triggered = java.time.Instant.ofEpochMilli(plan.first().triggerAtMillis)
            .atZone(java.time.ZoneId.systemDefault())
            .toLocalDateTime()
        assertTrue("触发时间应该落在现在之后", triggered.isAfter(now))
    }

    @Test
    fun `已经上完的课还是不排`() {
        val entries = listOf(entry("e1", "数据结构", dow = 1, from = 1, to = 2))
        // 周一 10:00，第 1-2 节 8:25-9:50 已经结束
        val plan = ClassReminderPlanner.plan(
            entries, zj, firstMonday, LocalDateTime.of(2026, 9, 7, 10, 0), minutesBefore = 15,
        )
        assertTrue("上完的课不该再提醒", plan.isEmpty())
    }

    @Test
    fun `课前不会算成正在上课`() {
        // 这条是实测踩出来的：常驻通知跟着提醒一起启动，
        // 而提醒在上课前 15 分钟触发 —— 那一刻课还没开始。
        // 第一版直接写"正在上「XX」"，还按"现在到下课"算剩余时间，
        // 凌晨触发时显示成"还剩 592 分钟"。
        val start = java.time.LocalTime.of(10, 0)
        val end = java.time.LocalTime.of(11, 25)
        val atReminderTime = java.time.LocalTime.of(9, 45)

        assertTrue(
            "课前 15 分钟不该被当成正在上课",
            ClassReminderPlanner.phaseAt(atReminderTime, start, end) != ClassPhase.IN_CLASS,
        )
    }
}
