package cn.campuslink.app.notify

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.local.LocalTodo
import cn.campuslink.app.data.timetable.TermCalendar
import kotlinx.coroutines.flow.first

/**
 * 启动 / 停止课程监控服务，并排布全部提醒。
 *
 * 提醒是**派生数据**：开关、作息表、开学日、课表、待办、学习通作业
 * 任何一个变了都要重新判断该跑什么。所以 ViewModel 里所有相关变更都回到这里。
 *
 * ## 这里的"提醒"其实是两套东西
 *
 * 1. **上课提醒**：靠 [ClassWatcherService] 前台服务自己轮询。
 *    准、但依赖进程常驻。
 * 2. **待办 / 作业截止提醒**：靠 WorkManager 的一次性任务，
 *    到点由系统拉起进程发通知。不依赖进程常驻。
 *
 * 两套都要排 —— 这正是"后台一关就失效"的解法：前台服务被厂商杀掉了，
 * 截止提醒照样会响。
 */
object ReminderRefresh {

    private const val TAG = "ReminderRefresh"

    /**
     * 判断当前状态，启动或停止 [ClassWatcherService]，并重排所有提醒。
     *
     * ## 起停条件为什么改了
     *
     * 原来只要 `hasEntries`（课表非空）才起服务，理由是"没课可提醒"。
     * 但待办提醒和作业截止提醒**也依赖这个服务做提示**（常驻通知、
     * 诊断面板），而且课表为空恰恰是很多用户的常态（比如还没导入课表，
     * 只用待办功能）。老逻辑会把服务停掉，于是待办提醒一起失效 ——
     * 这就是"有的用户说提醒时有时无"的来源之一。
     *
     * 现在的规则：
     * - 提醒总开关关着 → 停（这是用户自己的意愿，必须尊重）
     * - 开着，但**所有提醒来源都空** → 停。
     *   "所有来源都空"= 没课表条目 + 没有带提前量的未完成待办
     *   + 没有带截止时间的未完成作业。
     *   这时停是为了不留下一个空转的前台服务：既耗电，
     *   又在通知栏挂一条"正在监控课程提醒"的常驻通知，而它什么也监控不到。
     * - 否则 → 起。
     *
     * 顺带排 WorkManager 的任务 —— 哪怕服务起不来，
     * 一次性任务也会让截止提醒准时弹出。
     */
    suspend fun refresh(app: CampusLinkApp) {
        val enabled = app.sessionStore.currentReminderEnabled()

        if (!enabled) {
            stop(app)
            // 开关关了就把任务全撤掉：留着它们可能在用户以为已经关掉之后
            // 偷偷弹一条通知
            ReminderWorkers.cancelAll(app)
            return
        }

        val sources = runCatching { reminderSources(app) }.getOrNull()
        if (sources == null) {
            // 数据源暂时读不出来（迁移/锁库）不能当成"什么都没有"。
            // 这时既不要停服务，也不要撤销已经排好的任务；下一轮自愈会再来。
            Log.w(TAG, "refresh: 读取提醒来源失败，保留现有服务与任务")
            return
        }
        val anythingToRemind = sources.hasClassEntries ||
            sources.hasRemindingTodo ||
            sources.hasHomeworkDeadline

        if (anythingToRemind) {
            start(app)
        } else {
            // 没有任何可提醒的东西 —— 空转的前台服务纯亏电
            stop(app)
        }

        // 无论服务起没起，WorkManager 的任务都要排：
        // 它们不依赖前台服务，是"后台被限制时提醒还能响"的最后一道保险。
        runCatching {
            ReminderWorkers.ensurePeriodic(app)
            ReminderWorkers.rescheduleAll(app)
            // 学习通数据一变就重排作业提醒。只监听一次（内部有幂等保护）。
            ReminderWorkers.watchChaoxing(app)
        }.onFailure { Log.w(TAG, "refresh: 排 WorkManager 任务失败", it) }
    }

    /**
     * 当前有哪些"可提醒的东西"。
     *
     * 单独抽出来是因为"服务该不该起"和"哪些提醒该排"关心的是同一批数据，
     * 一次查完避免两次读数据库。
     */
    private data class ReminderSources(
        val hasClassEntries: Boolean = false,
        val hasRemindingTodo: Boolean = false,
        val hasHomeworkDeadline: Boolean = false,
    )

    /**
     * 判断"有没有东西需要提醒"。
     *
     * ## 判据必须和排期完全一致
     *
     * 排期（[ReminderWorkers.rescheduleTodos]）把"作业副本"也当成要提醒的待办
     * —— 它按 24 小时提前量排了任务。而这里原先只认 `remindMinutes != null`，
     * 于是只有作业副本的用户会被判成"没事可提醒"→ 服务被停掉，
     * 但 WorkManager 的截止提醒照常弹。用户在自检页看到"监控服务未运行"，
     * 却还是收到提醒，两者自相矛盾且无从排查。
     *
     * 现在两边共用 [ReminderWorkers.isHomeworkCopy]，判据不再分叉。
     */
    private suspend fun reminderSources(app: CampusLinkApp): ReminderSources {
        val hasClassEntries = app.repository.entriesForReminder().isNotEmpty()

        val tasks = runCatching { app.database.chaoxingDao().all() }.getOrDefault(emptyList())

        val todos: List<LocalTodo> = runCatching { app.database.todoDao().all() }
            .getOrDefault(emptyList())
        val hasRemindingTodo = todos.any { todo ->
            if (todo.done) return@any false
            if (ReminderDeadline.todoDeadline(todo) == null) return@any false
            // 与排期同一套判据：显式设了提前量，或它是作业副本
            todo.remindMinutes != null || ReminderWorkers.isHomeworkCopy(todo, tasks)
        }

        val hasHomeworkDeadline = tasks.any {
            it.pending && it.kind == cn.campuslink.app.data.local.ChaoxingTask.KIND_HOMEWORK &&
                ReminderDeadline.homeworkDeadline(it) != null
        }

        return ReminderSources(hasClassEntries, hasRemindingTodo, hasHomeworkDeadline)
    }

    /**
     * 启动监控服务。
     *
     * Android 12+ 限制后台启动前台服务，所以这里整体包 runCatching ——
     * 启动失败不崩，只是暂时没有上课提醒；截止提醒仍由 WorkManager 负责。
     */
    fun start(context: Context) {
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ClassWatcherService::class.java),
            )
        }
    }

    fun stop(context: Context) {
        runCatching {
            context.stopService(Intent(context, ClassWatcherService::class.java))
        }
    }
}
