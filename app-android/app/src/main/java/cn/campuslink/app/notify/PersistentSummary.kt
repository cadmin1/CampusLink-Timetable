package cn.campuslink.app.notify

import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.timetable.ClassReminderPlanner
import cn.campuslink.app.data.timetable.PlannedReminder
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 常驻通知里展示的"未来安排"。
 *
 * 用户明确要求：去掉倒计时；常驻通知只显示未来 8 小时内的事，
 * 课程和待办窗口 8 小时，作业窗口 48 小时。每条显示真实时刻，
 * 服务/WorkManager 每次刷新时重算，时间一过就自然消失。
 */
object PersistentSummary {

    const val CLASS_TODO_HOURS = 8L
    const val HOMEWORK_HOURS = 48L

    suspend fun collect(
        app: CampusLinkApp,
        planned: List<PlannedReminder>,
        now: LocalDateTime,
        ongoing: PlannedReminder? = null,
    ): List<String> {
        val zone = ZoneId.systemDefault()
        val nowMillis = now.atZone(zone).toInstant().toEpochMilli()
        val classEnd = now.plusHours(CLASS_TODO_HOURS)
        val homeworkEnd = now.plusHours(HOMEWORK_HOURS)
        val result = mutableListOf<String>()

        // 正在上的课：只显示课程和上课时间段，不显示剩余时间
        if (ongoing != null) {
            result += "正在上 ${ongoing.courseName} ${ongoing.startTime}-${ongoing.endTime}"
        }

        // 未来 8 小时内的课程（包括 ongoing 之后的第一节）
        planned.forEach { r ->
            val start = LocalDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(r.startAtMillis), zone,
            )
            if (start > now && start <= classEnd) {
                result += "${r.startTime} ${r.courseName}"
            }
        }

        // 8 小时内截止的待办。
        //
        // 查询本身就把"未完成 + 有截止日"过滤掉了：常驻通知每 20 秒刷新一次，
        // 一天 4320 次，全表扫描再在内存里筛是白烧电。
        val todos = runCatching { app.database.todoDao().openWithDueDate() }
            .getOrDefault(emptyList())
        todos.mapNotNull { todo -> ReminderDeadline.todoDeadline(todo)?.let { todo to it } }
            .filter { (_, deadline) -> deadline > now && deadline <= classEnd }
            .forEach { (todo, deadline) ->
                result += "${ReminderDeadline.format(deadline)} 待办 ${todo.title}"
            }

        // 48 小时内截止的作业（同上，过滤下推到 SQL）
        val tasks = runCatching {
            app.database.chaoxingDao().pendingHomework(ChaoxingTask.KIND_HOMEWORK)
        }.getOrDefault(emptyList())
        tasks.mapNotNull { task -> ReminderDeadline.homeworkDeadline(task)?.let { task to it } }
            .filter { (_, deadline) -> deadline > now && deadline <= homeworkEnd }
            .forEach { (task, deadline) ->
                result += "${ReminderDeadline.format(deadline)} 作业 ${task.courseName} ${task.title}"
            }

        val all = result.distinct()
        // 被截断时补一行说明，否则用户会以为"只有这 6 件事"
        if (all.size > MAX_LINES) {
            return all.take(MAX_LINES) + "…还有 ${all.size - MAX_LINES} 项"
        }
        return all
    }

    /**
     * 这节课的下课时刻（epoch millis）。
     *
     * 下课提醒的清理任务按它排期 —— 上课时刻 + 1 分钟是错的，
     * 那会在课刚开始 1 分钟就把提醒撤掉。
     */
    fun endAtMillis(reminder: PlannedReminder, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val end = parseHm(reminder.endTime) ?: return null
        val date = java.time.Instant.ofEpochMilli(reminder.startAtMillis)
            .atZone(zone).toLocalDate()
        return date.atTime(end).atZone(zone).toInstant().toEpochMilli()
    }

    /**
     * 正在上课的课堂进度（0..100）。
     *
     * 用真实的墙上时钟算，不用"剩余分钟数"倒推 ——
     * 后者的取整误差会让进度条一格一格跳，而这个是连续的。
     * 下课时刻之后返回 100，调用方据此判断"这节课结束了"。
     */
    fun classProgress(reminder: PlannedReminder, now: LocalTime): Int {
        val start = parseHm(reminder.startTime) ?: return 0
        val end = parseHm(reminder.endTime) ?: return 0
        val total = java.time.Duration.between(start, end).toMinutes()
        if (total <= 0) return 0
        val elapsed = java.time.Duration.between(start, now).toMinutes()
        return (elapsed.toFloat() / total * 100).toInt().coerceIn(0, 100)
    }

    private fun parseHm(hm: String): LocalTime? {
        val parts = hm.trim().split(':')
        if (parts.size != 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        return runCatching { LocalTime.of(h, m) }.getOrNull()
    }

    /** 通知栏最多显示几条明细 */
    const val MAX_LINES = 6
}
