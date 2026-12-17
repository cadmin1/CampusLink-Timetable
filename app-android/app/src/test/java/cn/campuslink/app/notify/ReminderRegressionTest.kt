package cn.campuslink.app.notify

import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** 通知/提醒链路的纯逻辑回归测试。 */
class ReminderRegressionTest {

    @Test
    fun `带时区的截止时间按系统时区换算`() {
        val previous = System.getProperty("user.timezone")
        System.setProperty("user.timezone", "UTC")
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
            val parsed = ReminderDeadline.parseDateTime("2026-11-06T00:30+08:00")
            assertEquals(LocalDateTime.of(2026, 11, 5, 16, 30), parsed)
        } finally {
            java.util.TimeZone.setDefault(previous?.let(java.util.TimeZone::getTimeZone) ?: java.util.TimeZone.getDefault())
        }
    }

    @Test
    fun `不带时区的截止时间按墙上时钟解析`() {
        assertEquals(
            LocalDateTime.of(2026, 11, 6, 0, 30),
            ReminderDeadline.parseDateTime("2026-11-06T00:30"),
        )
    }

    @Test
    fun `课堂进度条从不开始时为零到结束时为一百`() {
        val reminder = cn.campuslink.app.data.timetable.PlannedReminder(
            triggerAtMillis = 0,
            startAtMillis = 0,
            courseName = "数据结构",
            classroom = null,
            startTime = "14:00",
            endTime = "15:40",
            periodStart = 5,
            periodEnd = 6,
        )
        assertEquals(0, PersistentSummary.classProgress(reminder, java.time.LocalTime.of(13, 59)))
        assertEquals(0, PersistentSummary.classProgress(reminder, java.time.LocalTime.of(14, 0)))
        assertEquals(50, PersistentSummary.classProgress(reminder, java.time.LocalTime.of(14, 50)))
        assertEquals(100, PersistentSummary.classProgress(reminder, java.time.LocalTime.of(15, 40)))
    }

    @Test
    fun `上课提醒 id 由时刻和课名唯一决定`() {
        val start = 1_800_000_000_000L
        val id1 = NotificationHelper.classReminderId(start, "数据结构")
        val id2 = NotificationHelper.classReminderId(start, "数据结构")
        val id3 = NotificationHelper.classReminderId(start, "高等数学")
        assertEquals(id1, id2)
        org.junit.Assert.assertNotEquals(id1, id3)
        org.junit.Assert.assertTrue(id1 in 10_000..89_999)
    }

    @Test
    fun `常驻通知窗口常量符合需求`() {
        assertEquals(8L, PersistentSummary.CLASS_TODO_HOURS)
        assertEquals(48L, PersistentSummary.HOMEWORK_HOURS)
    }

    @Test
    fun `测试通知号段与上课提醒号段不重叠`() {
        val base = NotificationHelper.NOTIFY_ID_TEST
        val ids = (0 until 900).map { base + it }
        assertFalse(ids.any { it in 10_000..89_999 })
    }

    @Test
    fun `截止提醒号段不与上课提醒和自检通知重叠`() {
        val ids = (0 until 0x10000).map { ReminderWorkers.notifyIdFor("k$it") }
        assertFalse(ids.any { it in 10_000..89_999 })
        assertFalse(ids.any { it >= NotificationHelper.NOTIFY_ID_TEST })
        assertFalse(ids.any { it == NotificationHelper.NOTIFY_ID_ONGOING })
    }

    @Test
    fun `截止提醒通知 id 对同一 key 稳定`() {
        // 同一个待办必须永远落在同一个 id 上，否则改一次待办就多一条旧通知
        assertEquals(
            ReminderWorkers.notifyIdFor("todo-abc"),
            ReminderWorkers.notifyIdFor("todo-abc"),
        )
    }

    @Test
    fun `一百个截止提醒不会撞号`() {
        val keys = (0 until 100).map { "todo-$it" }
        val ids = keys.map { ReminderWorkers.notifyIdFor(it) }
        assertEquals("100 个 key 应得到 100 个不同的通知 id", 100, ids.toSet().size)
    }

    @Test
    fun `触发时刻按绝对时间计算`() {
        val deadline = LocalDateTime.of(2026, 12, 8, 14, 0)
        val expected = deadline.minusMinutes(15).toInstant(ZoneOffset.UTC).toEpochMilli()
        val previous = System.getProperty("user.timezone")
        System.setProperty("user.timezone", "UTC")
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"))
        try {
            assertEquals(expected, ReminderDeadline.triggerAtMillis(deadline, 15))
        } finally {
            java.util.TimeZone.setDefault(previous?.let(java.util.TimeZone::getTimeZone) ?: java.util.TimeZone.getDefault())
        }
    }
}
