package cn.campuslink.app.notify

import android.app.Notification
import android.app.Service
import android.util.Log
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.content.pm.ServiceInfo
import androidx.core.app.ServiceCompat
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.timetable.ClassReminderPlanner
import cn.campuslink.app.data.timetable.TermCalendar
import cn.campuslink.app.data.local.ChaoxingTask
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import java.time.LocalTime
import kotlinx.coroutines.flow.first

/**
 * 上课状态监控服务。
 *
 * ## 为什么用常驻服务而不是 AlarmManager
 *
 * 走 AlarmManager 那条路有三个绕不开的问题：
 *
 * 1. **精确闹钟权限在 Android 14+ 默认被拒**，用户得去
 *    「设置 → 特殊应用权限 → 闹钟和提醒」里手动开 —— 大多数人找不到那儿。
 * 2. 降级成不精确闹钟后，系统可以为了省电推迟几十分钟，
 *    而**上课提醒晚十分钟就等于没有**。
 * 3. 各厂商的「流体云 / 灵动岛 / 实况窗」认的是**前台服务的常驻通知**，
 *    闹钟弹出来的那种一次性通知它们不接。
 *
 * 所以改成：一个前台服务挂着自己轮询（每 20 秒一次，开销可忽略），
 * 状态始终以**常驻通知**的形式挂在通知栏 —— 这既是给用户看的状态，
 * 也是厂商那些胶囊 UI 的数据源。
 *
 * ## 什么时候停
 *
 * 提醒开关关掉、或者没有作息表/开学日（算不出几点上课）就停。
 * 否则一直跑：课表随时会变，"只跑到今天下课"会让明天的提醒消失。
 */
class ClassWatcherService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())


    /**
     * 上一次常驻通知的"标题|正文"。
     *
     * 服务每 20 秒重建一次状态通知，但绝大多数时候内容没变。
     * 每次无条件 notify() 会让系统 UI 走一遍更新流程（MIUI 上能看见
     * 状态栏那条通知闪一下），而且 20 秒一次、一整天就是四千多次。
     * 内容一样就直接跳过。
     */
    private fun postOngoing(notification: Notification) = postOngoingStatic(notification)

    /**
     * 每一轮调度的"代号"。
     *
     * `onStartCommand` 每被调用一次（每次回前台、每 15 分钟的自愈任务）
     * 都会重置一次定时器。如果只做 removeCallbacks + post，正在执行的那一轮
     * check 结束时仍会 postDelayed —— 于是待执行的 tick 越积越多，
     * 20 秒后 2 个、40 秒后 4 个，几分钟后每 20 秒跑几十次数据库查询。
     *
     * 每轮 check 开始时记下代号，结束时只有代号没变才继续排下一轮。
     */
    private var generation = 0

    private val tick = object : Runnable {
        override fun run() {
            val gen = generation
            scope.launch { check(gen) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 必须先挂一条常驻通知：前台服务要求 5 秒内 startForeground，
        // 否则直接被系统杀。这一条随后会被真正的状态替换掉。
        //
        // **startForeground 可能抛异常，必须包住**。Android 12+ 对后台启动
        // 前台服务有限制，Android 14+ 还要求前台服务类型与权限匹配 ——
        // 任一条不满足都会抛，而服务里未捕获的异常会**带着整个进程一起崩**
        // （用户看到的就是"打开 App 崩一下"）。
        val started = runCatching {
            NotificationHelper.ensureChannels(this)
            val notification = NotificationHelper.buildIdle(this)
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                // Android 14+：清单声明了 specialUse，就必须在启动时把类型也传进去，
                // 否则系统按"未声明类型"处理，后台启动会被拦，前台服务会直接死掉。
                ServiceCompat.startForeground(
                    this,
                    NotificationHelper.NOTIFY_ID_ONGOING,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                @Suppress("DEPRECATION")
                startForeground(NotificationHelper.NOTIFY_ID_ONGOING, notification)
            }
        }.isSuccess

        // startForeground 用 idle 文案覆盖了通知栏上的真实状态，
        // 而 postOngoing 的去重缓存还记着旧内容 —— 不清掉的话，
        // 下一轮算出来的内容"和缓存相同"会被直接跳过，通知就卡在
        // "正在等待下一节课"上，最长要等一小时（正文的"X 小时后"变化）
        // 才会自愈。
        lastOngoingKey = null

        // 不管 startForeground 成没成功，都要先把上一代调度收干净。
        // 失败分支如果直接 return，旧 tick 还会在正在停止的服务上继续跑。
        generation++
        handler.removeCallbacks(tick)

        if (!started) {
            // 挂不上通知就没法当前台服务，继续跑只会被系统杀掉，
            // 还会一直报错。停掉更干净 —— 下次打开 App 会再试。
            Log.w(TAG, "onStartCommand: startForeground 失败，停服务")
            stopSelf()
            return START_NOT_STICKY
        }

        handler.post(tick)
        // START_STICKY：被系统杀掉后自动重启，不丢监控
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun check(gen: Int) {
        // 整段包住：这一轮出任何意外（数据库、DataStore、时区）
        // 都不该让进程跟着崩 —— 下一轮还会再来，退化成"这 20 秒没检查"而已。
        runCatching { checkOnce() }.onFailure { e ->
            Log.w(TAG, "check: 本轮检查失败，跳过这轮", e)
        }
        // 这一轮已经不是最新的一代了：说明 onStartCommand 重新起了调度，
        // 再排一次就会多出一个并行的定时器
        if (gen != generation) return
        // **这里排下一轮，而且只有这里能排**。
        //
        // checkOnce() 的每个分支曾经也各排了一次，于是每轮都会多留一个
        // 待执行的 tick：20 秒后 2 个、40 秒后 4 个……几分钟后每 20 秒
        // 要跑几千次数据库查询和通知重建。实测 65 秒内执行了 3670 次，
        // 手机的 CPU 和发热全耗在这上面 —— 用户看到的就是
        // "待办页待久了特别卡"。
        handler.postDelayed(tick, TICK_MS)
    }

    private suspend fun checkOnce() {
        val app = applicationContext as? CampusLinkApp ?: run {
            Log.w(TAG, "check: applicationContext 不是 CampusLinkApp")
            stopSelf()
            return
        }

        // 提醒总开关关了 → 停服务。
        //
        // 但"缺作息表 / 缺开学日"**不能**再当成停服务的理由了：
        // 待办提醒和作业截止提醒同样依赖这个服务活着（常驻通知、诊断面板），
        // 而课表为空恰恰是很多用户的常态。老逻辑在这里 stopSelf()，
        // 结果把待办提醒一起带走了 —— 用户看到的就是"提醒时有时无"。
        //
        // 缺课表只是"算不出几点上课"，不是"没有提醒要做"。
        // 继续轮询只是每 20 秒查一次库，开销可忽略。
        val enabled = app.sessionStore.currentReminderEnabled()
        if (!enabled) {
            Log.i(TAG, "check: 提醒开关关着，停服务")
            stopSelf()
            return
        }

        val schedule = app.repository.scheduleById(app.sessionStore.periodScheduleId.first())
        val term = app.repository.currentTerm()
        val firstMonday = TermCalendar.parseDate(term?.startDate)
            ?.let { TermCalendar.firstMonday(it) }

        // 缺作息表就算不出几点上课，缺开学日就算不出今天是第几周 ——
        // 硬算出来的时间是错的，比不提醒更糟。所以这两项缺了就**不排课**，
        // 但不停止服务（服务还要维持常驻通知）。
        if (schedule == null || firstMonday == null) {
            Log.i(TAG, "check: 缺作息表(${schedule != null})或开学日(${firstMonday != null})，只维持常驻通知")
            withContext(Dispatchers.Main) {
                postOngoing(NotificationHelper.buildSummary(this@ClassWatcherService, emptyList(), true))
            }
            return
        }

        val nowMillisPre = java.time.LocalDateTime.now()
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        pruneReminded(nowMillisPre)

        val entries = app.repository.entriesForReminder()
        val minutes = app.sessionStore.currentReminderMinutes()
        val mute = app.sessionStore.currentMuteOnClass()
        val now = LocalDateTime.now()

        // 1) 正在上课 → 常驻通知显示这节课的状态
        val ongoing = ClassReminderPlanner.ongoingNow(entries, schedule, firstMonday, now)
        // 上课期间也继续汇总 8 小时窗口，保证常驻通知里的时间持续更新。

        // 2) 快到上课时间 → 弹提醒（每门课只弹一次）
        val planned = ClassReminderPlanner.plan(
            entries = entries,
            schedule = schedule,
            firstMonday = firstMonday,
            now = now,
            minutesBefore = minutes,
            horizonDays = 2,
        )
        val nowMillis = now
            .atZone(java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        planned.forEach { r ->
            // **用"上课时刻 − 提前量"判断，不要用 triggerAtMillis**。
            //
            // plan() 对"提醒窗口已经过了但课还没上"的课，会把触发时间
            // 压成 now+30 秒（为了让它尽快补发）。如果拿 triggerAtMillis
            // 跟 now 比，这个值会**每次轮询都往后推 30 秒**，永远等不到 ——
            // 提醒就永远发不出去（实测踩到过）。
            //
            // 上课时刻是固定的，所以用它算出来的"该提醒的时刻"也是固定的。
            val remindAt = r.startAtMillis - minutes * 60_000L
            if (remindAt > nowMillis) return@forEach

            // 去重 key 用**上课时刻**，不能用 triggerAtMillis ——
            // 后者在"提醒窗口已过"时会被压成 now+30 秒，每次轮询都在变，
            // 于是同一门课会被反复弹出来（实测连弹了两条）。
            val key = r.courseName + "@" + r.startAtMillis
            if (reminded.add(key)) {
                // 上课前把手机调成振动。课堂上响铃最尴尬，而"记得手动静音"
                // 这件事本身就会忘（参考 WakeUp 课程表）。
                // 没有免打扰权限时静音会失败，此时不提示 —— 通知文案里
                // 只有真的静音了才会写"已为你静音"，不会说谎。
                val muted = mute && AudioHelper.muteForClass(this@ClassWatcherService)
                NotificationHelper.showClassReminder(
                    this@ClassWatcherService,
                    r,
                    muted = muted,
                )
            }
        }

        Log.i(TAG, "check: entries=${entries.size} planned=${planned.size}")

        // 3) 下课后主动撤掉一次性上课提醒。
        //
        // showClassReminder 带 setTimeoutAfter(上课后 1 分钟)，但 MIUI 等
        // 国产 ROM 常常不执行这个系统级超时 —— 用户看到的就是"下课后
        // 那条提醒还挂在通知栏里"。不能只靠系统，必须 ourselves 撤一次。
        // 遍历当天已经提醒过的 key，上课时刻 + 2 分钟已过的全部 cancel。
        val nowCheck = System.currentTimeMillis()
        reminded.toList().forEach { key ->
            val at = key.substringAfterLast('@').toLongOrNull() ?: return@forEach
            val course = key.substringBeforeLast('@')
            // 用"上课时刻 + 3 小时"兜底判断已下课（一节课不会超过 3 小时）。
            // 精确的下课时刻由 WorkManager 任务负责，这里只清理漏网的 ——
            // 不能只靠 +1 分钟，那会在课刚开始 1 分钟就撤掉提醒。
            if (at + 3 * 60 * 60_000L < nowCheck) {
                val nid = NotificationHelper.classReminderId(at, course)
                NotificationHelper.cancel(this@ClassWatcherService, nid)
                reminded.remove(key)
            }
        }

        // 4) 常驻通知汇总未来 8 小时课程/待办、48 小时作业
        val lines = PersistentSummary.collect(
            app = app,
            planned = planned,
            now = now,
            ongoing = ongoing,
        )
        val progress = ongoing?.let { PersistentSummary.classProgress(it, now.toLocalTime()) } ?: 0
        withContext(Dispatchers.Main) {
            postOngoing(
                NotificationHelper.buildSummary(
                    this@ClassWatcherService,
                    lines,
                    ongoing = ongoing,
                    progress = progress,
                ),
            )
        }
    }

    companion object {
        private const val TAG = "ClassWatcher"

        /**
         * 已经提醒过的课，避免同一门课重复弹。
         *
         * ## 为什么必须在伴生对象里
         *
         * 服务是 START_STICKY 的：被系统杀掉后会自动重启，MIUI 的省电策略
         * 也会随时回收它。放在实例字段里的话，每次重启都是空集合 ——
         * 而"该提醒的时刻已过、但课还没开始"的那一节会被重新判定为待提醒，
         * 于是同一节课连弹几次（用户实测到过）。
         *
         * ## 为什么只留当天
         *
         * key 里含上课时刻，跨天的旧 key 永远不会再匹配。留着只是白占内存，
         * 每次启动清一次就够 —— 一学期的课也就几十个 key。
         */
        private val reminded = mutableSetOf<String>()

        /** 清理超过 1 天的提醒记录 */
        private fun pruneReminded(nowMillis: Long) {
            val cutoff = nowMillis - 24 * 60 * 60_000L
            reminded.removeAll { key ->
                val at = key.substringAfterLast('@').toLongOrNull()
                at != null && at < cutoff
            }
        }

        /**
         * 常驻通知的去重缓存放在伴生对象里：WorkManager 的兜底刷新和前台服务
         * 跑在同一个进程，必须共用这一份，否则兜底写完通知后服务下一轮
         * 还会按自己的旧缓存判定"内容没变"而跳过，通知栏就卡住了。
         */
        private var lastOngoingKey: String? = null

        internal fun postOngoingStatic(notification: Notification) {
            val key = buildString {
                append(notification.extras.getCharSequence(Notification.EXTRA_TITLE))
                append('|')
                append(notification.extras.getCharSequence(Notification.EXTRA_TEXT))
                append('|')
                append(notification.extras.getInt(Notification.EXTRA_PROGRESS))
                append('|')
                append(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            }
            if (key == lastOngoingKey) return
            // 只有真的发出去了才记缓存：通知权限被关时 notify 会静默失败，
            // 记下来的话用户重新打开通知后也不会再更新
            if (NotificationHelper.notify(
                    cn.campuslink.app.CampusLinkApp.instance,
                    NotificationHelper.NOTIFY_ID_ONGOING,
                    notification,
                )
            ) {
                lastOngoingKey = key
            }
        }
        /**
         * 轮询间隔。
         *
         * 20 秒：提醒粒度是分钟级，没必要更勤；再慢又会让"还剩 N 分钟"
         * 在状态栏上明显滞后。每次只是一条 Room 查询加几次时间比较。
         */
        const val TICK_MS = 20_000L
    }
}

