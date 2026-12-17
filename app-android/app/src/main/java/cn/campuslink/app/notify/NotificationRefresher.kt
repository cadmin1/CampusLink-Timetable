package cn.campuslink.app.notify

import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.timetable.ClassReminderPlanner
import cn.campuslink.app.data.timetable.TermCalendar
import cn.campuslink.app.data.local.ChaoxingTask
import java.time.LocalDateTime
import kotlinx.coroutines.flow.first

/**
 * 按当前时刻重算一次常驻通知。
 *
 * ## 为什么需要它
 *
 * 常驻通知平时由 [ClassWatcherService] 每 20 秒刷新一次。但那个服务靠
 * `Handler.postDelayed` 驱动 —— **进程被系统冻结后它就不跑了**：
 * 用户切到后台、锁屏、厂商省电策略接管，定时器停摆，通知栏上
 * "14:00 上课 · 21 小时后"会一直停在冻结那一刻。
 *
 * 用户在通知栏里看到的恰恰是这条常驻通知，所以"切后台后信息不更新"
 * 是他们最容易注意到的症状。
 *
 * 这里被 [RefreshWorker]（WorkManager，由系统调度，不依赖进程常驻）
 * 定期调用，负责把通知追上真实时间。服务活着时这是空操作 ——
 * 内容没变会被 [ClassWatcherService] 的去重逻辑跳过。
 */
object NotificationRefresher {

    suspend fun refreshNow(app: CampusLinkApp) {
        val schedule = app.repository.scheduleById(app.sessionStore.periodScheduleId.first())
        val term = app.repository.currentTerm()
        val firstMonday = TermCalendar.parseDate(term?.startDate)
            ?.let { TermCalendar.firstMonday(it) }

        // 算不出课表时给"请先设置"的说明，而不是"今天没有课了" ——
        // 后者会让用户以为 App 读到了课表、只是今天空着
        if (schedule == null || firstMonday == null) {
            ClassWatcherService.postOngoingStatic(
                NotificationHelper.buildSummary(app, emptyList(), true),
            )
            return
        }

        val entries = app.repository.entriesForReminder()
        val now = LocalDateTime.now()

        val ongoing = ClassReminderPlanner.ongoingNow(entries, schedule, firstMonday, now)

        val planned = ClassReminderPlanner.plan(
            entries = entries,
            schedule = schedule,
            firstMonday = firstMonday,
            now = now,
            minutesBefore = app.sessionStore.currentReminderMinutes(),
            horizonDays = 2,
        )
        val next = planned.firstOrNull()
        val nowMillis = now.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

        val lines = PersistentSummary.collect(app, planned, now, ongoing)
        val progress = ongoing?.let { PersistentSummary.classProgress(it, now.toLocalTime()) } ?: 0
        ClassWatcherService.postOngoingStatic(
            NotificationHelper.buildSummary(app, lines, ongoing = ongoing, progress = progress),
        )
    }
}
