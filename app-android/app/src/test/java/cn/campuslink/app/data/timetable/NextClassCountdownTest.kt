package cn.campuslink.app.data.timetable

import cn.campuslink.app.data.local.LocalEntry
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

/**
 * "下一节课"倒计时测试。
 *
 * 回归点：明天的课在今天晚上看，`minutesUntil` 曾经是 0 ——
 * 只比"当天第几分钟"，明天 8:00 减今天 22:00 是负数，夹到 0，
 * 首屏卡片就写着"马上开始"。用户以为课要迟到了。
 */
class NextClassCountdownTest {

    private val schedule = PeriodSchedule(
        id = "S",
        name = "通用",
        periods = listOf(
            PeriodTime(1, "8:00", "9:40"),
            PeriodTime(2, "10:00", "11:40"),
        ),
    )

    private fun entry(day: Int, ps: Int, pe: Int) = LocalEntry(
        entryId = "TTE-$day-$ps",
        termId = "TRM",
        courseCode = "",
        courseName = "课$day-$ps",
        teachingClassCode = null,
        teacherName = null,
        dayOfWeek = day,
        periodStart = ps,
        periodEnd = pe,
        startTime = null,
        endTime = null,
        weekPattern = "ALL",
        weekNumbers = null,
        classroomRaw = null,
        note = null,
        color = null,
        source = "MANUAL",
        serverVersion = 0,
        syncState = "SYNCED",
        updatedAt = 0L,
        deletedAt = null,
    )

    @Test
    fun `明天的课不能显示马上开始`() {
        // 2026-11-04 是周三；周四第 1 节 8:00 开始
        val now = LocalDateTime.of(2026, 11, 4, 22, 0)
        val next = ClassReminderPlanner.nextClassAfter(
            entries = listOf(entry(day = 4, ps = 1, pe = 1)),
            schedule = schedule,
            firstMonday = LocalDateTime.of(2026, 11, 2, 0, 0).toLocalDate(),
            now = now,
        )
        assertEquals("课4-1", next?.courseName)
        // 22:00 → 次日 8:00 = 600 分钟，绝不是 0
        assertEquals(600L, next?.minutesUntil)
    }

    @Test
    fun `今天稍后的课按分钟算`() {
        val now = LocalDateTime.of(2026, 11, 4, 7, 30)
        val next = ClassReminderPlanner.nextClassAfter(
            entries = listOf(entry(day = 3, ps = 1, pe = 1)),
            schedule = schedule,
            firstMonday = LocalDateTime.of(2026, 11, 2, 0, 0).toLocalDate(),
            now = now,
        )
        assertEquals(30L, next?.minutesUntil)
    }
}
