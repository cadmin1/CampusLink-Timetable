package cn.campuslink.app.notify

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.app.NotificationChannel
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import cn.campuslink.app.MainActivity
import cn.campuslink.app.R
import cn.campuslink.app.data.timetable.ClassPhase
import cn.campuslink.app.data.timetable.ClassReminderPlanner
import cn.campuslink.app.data.timetable.PlannedReminder
import java.time.Duration
import java.time.LocalTime

/**
 * 通知渠道与通知构建。
 *
 * 两个渠道分开，因为它们的**打扰程度完全不同**：
 *  - 上课提醒：高优先级，会响铃/震动。用户主动要的。
 *  - 上课中状态：低优先级、静默、不可划掉。它是个状态显示，
 *    不该每次都震动一下。
 *
 * 合成一个渠道的话，用户想静音"状态显示"就得连提醒一起关掉。
 */
object NotificationHelper {

    /**
     * 能不能真的发通知。
     *
     * ## 为什么不能只靠 areNotificationsEnabled()
     *
     * API 33（Android 13）引入了 POST_NOTIFICATIONS **运行时权限**：
     * 用户可以在系统设置里单独关掉某个 App 的通知，也可以**拒绝授权**。
     *
     * `areNotificationsEnabled()` 只反映"通知总开关"的状态，
     * 在 33+ 上**不等价于**持有了运行时权限 —— 拒绝授权时它仍可能返回 true，
     * 此时调用 notify() 直接抛 SecurityException（静默丢弃，用户看不到任何提醒，
     * 也查不出原因）。
     *
     * 所以 33+ 必须额外 checkSelfPermission；33 以下没有这个权限，看总开关即可。
     */
    private fun canPost(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }


    /**
     * 渠道 ID 带版本后缀。
     *
     * ## 为什么要换 ID 而不是改配置
     *
     * Android **不允许 App 修改已存在渠道的重要性/声音/绕过勿扰**：
     * `createNotificationChannel` 对同 ID 的渠道只会应用少数几个无害字段，
     * 其余改动被静默丢弃（用户对渠道的设置优先于代码）。
     *
     * 老版本建出来的 `class_reminder` 没有 bypassDnd、声音也可能被用户
     * 关过，直接改代码不会生效 —— 用户升级后还是"没声音、不弹横幅"。
     * 换一个 ID 等于新建一个干净渠道，配置才会真正落地；旧渠道由系统
     * 在用户清空设置后自然回收。
     */
    const val CHANNEL_REMINDER = "class_reminder_v2"
    const val CHANNEL_ONGOING = "class_ongoing_v2"
    const val CHANNEL_DEADLINE = "deadline_reminder_v2"

    const val NOTIFY_ID_ONGOING = 1002

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REMINDER,
                "上课提醒",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "上课前提醒你该出发了"
                enableVibration(true)
                // 声音和震动都得显式给：只说 IMPORTANCE_HIGH 时，系统会沿用
                // "默认通知音"，但在 MIUI 上默认音可能被用户的全局设置吃掉，
                // 结果就是渠道重要性是 4 却一声不响。
                setSound(
                    android.media.RingtoneManager.getDefaultUri(
                        android.media.RingtoneManager.TYPE_NOTIFICATION,
                    ),
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                vibrationPattern = longArrayOf(0, 250, 200, 250)
                // 锁屏上只显示"该去上课了"，不显示课程名与教室：
                // 课表本身就是"谁几点在哪"的信息，锁屏不该替它广播。
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                // 允许在勿扰模式下响。
                //
                // 没有这一条时，即使 App 拿到了免打扰权限、把手机切到振动，
                // 上课提醒本身仍会被系统的勿扰策略拦掉 —— 用户以为
                // "自动静音把提醒也静掉了"。而"上课前静音"的**目的**
                // 恰恰是让这条提醒在安静的环境里也能被注意到。
                setBypassDnd(true)
            },
        )

        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ONGOING,
                "上课中",
                // LOW：只在状态栏占个位置，不响不震。
                // 它是"我现在在上什么课"，不是"快来处理一件事"。
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "上课期间显示当前课程与剩余时间"
                setShowBadge(false)
            },
        )

        // 截止提醒单独一个渠道，**不复用上课提醒**。
        //
        // 上课提醒是 HIGH（响铃+震动+横幅），因为漏一节课的代价是实打实的；
        // 截止提醒重要但没有到那个程度，用 DEFAULT：会出横幅、会有声音，
        // 但不强制震动。
        //
        // 如果复用上课提醒渠道，用户想给"作业截止"静音时会把上课提醒一起关掉；
        // 如果反过来复用低优先级渠道，作业提醒又容易被当成状态显示划掉。
        // 两个渠道分开，用户才能各自取舍。
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DEADLINE,
                "截止提醒",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "待办与作业截止前的提醒"
                enableVibration(true)
                setSound(
                    android.media.RingtoneManager.getDefaultUri(
                        android.media.RingtoneManager.TYPE_NOTIFICATION,
                    ),
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                vibrationPattern = longArrayOf(0, 250, 200, 250)
                // 锁屏上只显示"有提醒"，不显示作业名与课程名：
                // 宿舍、教室里的锁屏手机谁都看得到，而作业标题属于个人隐私。
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            },
        )
    }

    /**
     * 待办 / 作业截止提醒。
     *
     * 与上课提醒分渠道发（见 [CHANNEL_DEADLINE]）。
     *
     * 文案里必须写**剩余时间**而不是"提前 N 分钟提醒你" —— 用户看到通知时
     * 真正想知道的是"我还有多久"。提前量是触发规则，不是信息。
     */
    fun showDeadlineReminder(
        context: Context,
        title: String,
        text: String,
        /** 截止时刻，用系统计时器做倒计时 */
        deadlineAtMillis: Long,
        /** 通知 id：每条待办/作业一个，互不顶掉 */
        notifyId: Int,
    ) {
        // 与上课提醒同理由：MIUI 读通知对象里的 sound/defaults，
        // 不能只靠 NotificationCompat 写渠道。
        val n = alertingBuilder(context, CHANNEL_DEADLINE)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            // 不挂系统倒计时，正文已经写了截止时间。
            .setShowWhen(false)
            // 截止提醒也用 HIGH：作业快截止是"现在就得处理"的事，
            // DEFAULT 在多数 ROM 上只进通知栏、不弹横幅
            .setPriority(android.app.Notification.PRIORITY_HIGH)
            .setCategory(android.app.Notification.CATEGORY_REMINDER)
            .setVisibility(android.app.Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(contentIntent(context))
            .build()
        notify(context, notifyId, n)
    }

    /**
     * 上课提醒的通知 id。
     *
     * 号段 10_000..89_999：
     * - 常驻通知是 1002
     * - 截止提醒是 2000 + (hash and 0x0FFF) = 2000..6095
     * - 自检通知是 9999
     *
     * 原先用 3000 起、跨度 10 万，和 2000..6095 正面重叠 —— 约 3% 的
     * 上课提醒会和某条截止提醒撞号，后发的把先发的顶掉，而且
     * setTimeoutAfter 到期时会把同号的那条一起撤掉。
     */
    private fun classReminderId(reminder: PlannedReminder): Int =
        classReminderId(reminder.startAtMillis, reminder.courseName)

    /**
     * 由「上课时刻 + 课程名」算通知 id。
     *
     * 提成 public 是因为下课后要**主动撤掉**那条一次性提醒：
     * `setTimeoutAfter` 在 MIUI 上不保证执行，服务轮询时必须自己 cancel。
     * 取消方和发送方必须共用同一个 id 算法，否则撤不掉。
     */
    fun classReminderId(startAtMillis: Long, courseName: String): Int {
        val seed = startAtMillis / 60_000L + courseName.hashCode()
        return 10_000 + Math.floorMod(seed, 80_000L).toInt()
    }

    /**
     * 全屏意图。
     *
     * ## 为什么上课提醒必须带它
     *
     * AOSP 的 `NotificationRecord.calculateInitialImportance()` 里有一条硬规则：
     * 只有 `fullScreenIntent != null` 才会把通知的 importance 强行拉到 HIGH。
     * 而**是否弹横幅**正是由 importance 决定的。
     *
     * 各家 ROM（尤其 MIUI）对"普通高优先级通知"的横幅有额外的 App 级开关，
     * 但"带全屏意图的闹钟类通知"走的是另一条路径 —— 它被当作闹钟处理，
     * 不受那条开关约束。上课提醒在语义上本来就是闹钟（几点必须出门），
     * 用这条路径是合适的。
     *
     * 注意：`USE_FULL_SCREEN_INTENT` 是普通权限（Android 14 起对非闹钟类
     * 应用收紧，但本应用类别是 alarm，仍然放行）。
     */
    private fun fullScreenIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /**
     * MIUI 上真正会响铃/震动的通知构建入口。
     *
     * ## 为什么不用 NotificationCompat.Builder
     *
     * 在 Android 8+（本应用 minSdk 26），`NotificationCompat.Builder` 只是把
     * `setSound` / `setVibrate` / `setDefaults` 写进一个内部的临时 Notification，
     * 而 `buildInternal()` 直接返回原生 `Notification.Builder.build()`。
     * 实测在 MIUI 上：
     *  - 用 NotificationCompat 发出来的通知：`sound=null defaults=0x0`，
     *    SystemUI 的 NotificationController 判定 `beep=F buzz=F`，不响、不震、不弹横幅
     *  - 用原生 Builder 并且显式设置：`sound=default defaults=0x3`，
     *    SystemUI 判定 `beep=T buzz=T`，与小米天气的通知一致
     *
     * 渠道里的声音/震动仍然保留 —— 原生 Android 只认渠道的设置。
     * 两份都写，兼顾原生与 MIUI。
     */
    @Suppress("DEPRECATION")
    private fun alertingBuilder(
        context: Context,
        channelId: String = CHANNEL_REMINDER,
    ): android.app.Notification.Builder {
        val sound: Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        return android.app.Notification.Builder(context, channelId)
            // 用通知音量而不是闹钟音量：上课前 App 已经把手机切到振动
            // （见 AudioHelper.muteForClass），此时若按闹钟流播放，
            // 提醒会绕过静音在课堂上响起来 —— 与通知里"已为你静音"的文案直接矛盾。
            .setSound(sound, AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            .setVibrate(VIBRATION_PATTERN)
            // 不再写 DEFAULT_VIBRATE：MIUI 在实机上把 defaults=0x2 的通知仍判为
            // buzz=F；显式 setVibrate 才是我们唯一能控制的震动描述。
    }

    private val VIBRATION_PATTERN = longArrayOf(0, 250, 200, 250)

    /** 点通知回到课表页 */
    private fun contentIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** 上课前提醒 */
    /**
     * 上课前提醒。
     *
     * 「还剩多久」一律按**上课时刻实时算**，不用设置里的提前量。
     *
     * 提前量只是"什么时候发这条通知"的判据；通知里写的必须是真实剩余时间 ——
     * 提醒可能是**补发**的（用户刚打开 App、或服务刚被系统重启），
     * 那时提前量早就过去了，照它写就会显示"还有 15 分钟"而实际上只剩 3 分钟。
     */
    fun showClassReminder(
        context: Context,
        reminder: PlannedReminder,
        /** 是否已把手机调成振动。true 时在通知里说清楚，免得用户以为手机坏了 */
        muted: Boolean = false,
    ) {
        val where = reminder.classroom?.takeIf { it.isNotBlank() }
        val text = buildString {
            append(reminder.startTime)
            if (where != null) append(" · ").append(where)
            // 下课**不**自动恢复铃声（下课时间未必准，自动恢复会打断课堂），
            // 所以必须在这里告诉用户自己恢复
            if (muted) append(" · 已为你静音，下课记得恢复")
        }
        val n = alertingBuilder(context)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("该去上「${reminder.courseName}」了")
            .setContentText(text)
            // 只显示上课时刻，不挂系统倒计时。
            .setShowWhen(false)
            // PRIORITY_MAX 而不是 HIGH：MIUI 上只有最高优先级 + 横幅权限
            // 才会真的把通知从顶部推下来。HIGH 只会进通知栏、响一声。
            .setPriority(android.app.Notification.PRIORITY_MAX)
            .setCategory(android.app.Notification.CATEGORY_ALARM)
            // 横幅（heads-up）需要这三样同时具备：高优先级、声音/震动、
            // 以及一个"用户会立刻关心"的类别。缺一样就只剩通知栏图标。
            .setVisibility(android.app.Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            // 注意：这里**不能**用 setOnlyAlertOnce(true)。
            //
            // 每节课的通知 id 不同，这条只会发一次；而 onlyAlertOnce 会让
            // 系统认为"这条已经响过"，在部分 ROM 上直接跳过横幅弹出。
            .setContentIntent(contentIntent(context))
            // 全屏意图：源码里它是把 importance 拉到 HIGH 的硬条件，
            // 也是绕过 ROM"普通通知不弹横幅"开关的唯一途径。见函数注释。
            .setFullScreenIntent(fullScreenIntent(context), true)
            // 上课后 1 分钟就自动收起。
            //
            // 不是"10 分钟"：这条通知挂的是**倒计时到上课时刻**，过了上课点
            // 系统会把它显示成 "-0:03" 这样的负数 —— 同一页的截止提醒
            // 专门避免了这件事，上课提醒也得一样。而"正在上什么课"本来
            // 就由常驻通知（另一条 id）接管，不需要它继续留着。
            .setTimeoutAfter(
                (reminder.startAtMillis + 60_000L - System.currentTimeMillis())
                    .coerceAtLeast(30_000L),
            )
            .build()
        // 每节课一个 id，避免后一节把前一节顶掉。
        //
        // 用"上课时刻（分钟）+ 课程名哈希"而不是 triggerAtMillis.toInt()：
        // epoch 毫秒是 Long，截成 Int 之后不同时间可能落到同一个值上，
        // 两条不相干的提醒就会互相覆盖。
        val nid = classReminderId(reminder)
        notify(context, nid, n)
        // 排一个下课后的清理任务兜底：setTimeoutAfter 在 MIUI 上不保证执行，
        // 用户反馈的"下课后通知还在"就是这么来的。
        (context.applicationContext as? cn.campuslink.app.CampusLinkApp)?.let { app ->
            PersistentSummary.endAtMillis(reminder)?.let { endAt ->
                ReminderWorkers.scheduleClassReminderDismiss(app, nid, endAt)
            }
        }
    }

            /**
     * 自检通知独立号段。
     *
     * 必须与上课提醒（10_000..89_999）和截止提醒（1_000_000..1_065_535）
     * 都分开 —— 早先用 9999 + 秒数取模，实际会落到 10000..10898，
     * 可能顶掉一条还没生效的上课提醒；900_000 那版又与截止提醒撞车。
     */
    const val NOTIFY_ID_TEST = 2_000_000

    /**
     * 通知链路的自检结果。
     *
     * "没收到提醒"可能卡在好几个环节：系统没给通知权限、用户把通知总开关关了、
     * 渠道被单独关掉、精确闹钟没允许、或者 App 被限制后台。
     * 让用户挨个去设置里翻太费劲 —— 一次查出来摆在一起，哪一步不对一目了然。
     */
    data class Diagnosis(
        val permissionGranted: Boolean,
        val notificationsEnabled: Boolean,
        val channelEnabled: Boolean,
        /** 监控服务是否在跑。它停了提醒就一定不会来 */
        val serviceRunning: Boolean,
        val backgroundRestricted: Boolean,
        /**
         * 是否已加入系统的"忽略电池优化"白名单。
         *
         * ## 为什么单独列这一项
         *
         * 前台服务在多数国产 ROM 上会被省电策略清理：MIUI/EMUI 的
         * 「后台弹出界面」「省电策略」一旦限制，前台服务可能**活不过
         * 几分钟**，而用户看到的现象是"提醒彻底不响了"——完全查不出原因。
         *
         * 加上 WorkManager 兜底后，重要提醒不依赖这个服务常驻，
         * 但服务仍然负责上课前的准点提醒，所以这个状态必须暴露出来。
         */
        val batteryOptimizedOk: Boolean,
        /**
         * 通知渠道是不是"重要"级别（会弹横幅）。
         *
         * 用户把渠道重要性调成"无声/静默"后，通知只进通知栏、不弹横幅、
         * 不出声 —— 这跟"提醒没发出来"在界面上看起来一模一样，
         * 是"通知不会弹窗"最常见的原因。单独列一项才能让用户找到它。
         */
        val channelImportanceHigh: Boolean,
    )

    /**
     * 监控服务是否在跑。
     *
     * 不再有"精确闹钟权限"这一项了 —— 提醒改由一个前台服务自己轮询，
     * 所以要看的是服务本身活没活。
     */
    fun isWatcherRunning(context: Context): Boolean {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        @Suppress("DEPRECATION")
        return am?.getRunningServices(Int.MAX_VALUE)?.any {
            it.service.className == ClassWatcherService::class.java.name
        } == true
    }

    fun diagnose(context: Context): Diagnosis {
        val permissionGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val nm = context.getSystemService(NotificationManager::class.java)
        // 渠道可能是"没建过"，那也算没通 —— 提醒发出去会没有声音/横幅
        val channel = nm?.getNotificationChannel(CHANNEL_REMINDER)
        val channelEnabled = channel != null &&
            channel.importance != NotificationManager.IMPORTANCE_NONE
        // HIGH(4) 及以上才会弹横幅；DEFAULT(3) 只响不弹，LOW(2) 完全静默
        val channelImportanceHigh = channel != null &&
            channel.importance >= NotificationManager.IMPORTANCE_HIGH

        val activityManager = context.getSystemService(android.app.ActivityManager::class.java)
        val backgroundRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            activityManager?.isBackgroundRestricted == true
        } else {
            false
        }

        val pm = context.getSystemService(android.os.PowerManager::class.java)
        val batteryOptimizedOk = pm?.isIgnoringBatteryOptimizations(context.packageName) == true

        return Diagnosis(
            permissionGranted = permissionGranted,
            notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled(),
            channelEnabled = channelEnabled,
            serviceRunning = isWatcherRunning(context),
            backgroundRestricted = backgroundRestricted,
            batteryOptimizedOk = batteryOptimizedOk,
            channelImportanceHigh = channelImportanceHigh,
        )
    }

    /**
     * 是不是 MIUI / 澎湃 OS。
     *
     * 这两个系统有原生 Android 没有的**应用级**通知开关：
     * 「悬浮通知」（决定弹不弹横幅）和「允许发声」（决定响不响），
     * **两者默认都是关闭的**。
     *
     * 这意味着：渠道 importance=HIGH、通知带 sound、权限全给齐，
     * 在 MIUI 上依然不弹窗、不出声 —— 而且系统不给任何错误。
     * 这是"权限都给了还是没声音没弹窗"最常见的原因。
     */
    fun isMiui(): Boolean {
        val name = runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("get", String::class.java)
            method.invoke(null, "ro.miui.ui.version.name") as? String
        }.getOrNull()
        return !name.isNullOrBlank()
    }

    /**
     * 打开 MIUI 的**应用通知设置页**（含「悬浮通知」「允许发声」开关）。
     *
     * 标准 Android 的渠道页在 MIUI 上不显示这两项，必须走 MIUI 自己的
     * 通知管理入口。这个 Intent 在不同 MIUI 版本上会落到不同页面，
     * 所以准备了几条备选，最后兜底到原生应用详情页。
     */
    fun openMiuiNotificationSettings(context: Context) {
        val candidates = listOf(
            // MIUI 12.5+ / 澎湃 OS：直达本应用的通知管理
            android.content.Intent().apply {
                setClassName(
                    "com.miui.securitycenter",
                    "com.miui.notification.settings.NotificationSettingsActivity",
                )
                putExtra("package_name", context.packageName)
            },
            // 老版 MIUI
            android.content.Intent("miui.intent.action.APP_NOTIFICATION_SETTINGS").apply {
                putExtra("extra_pkgname", context.packageName)
            },
            // 原生兜底
            android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:" + context.packageName)
            },
        )
        for (intent in candidates) {
            val ok = runCatching {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return
        }
    }

    /**
     * 打开本 App 的**通知渠道设置页**。
     *
     * 用户把「上课提醒」渠道调成静默后，代码再怎么写都不会弹横幅 ——
     * 这是系统赋予用户的最终决定权。唯一能做的是把人送到那个开关前面。
     */
    fun openChannelSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, CHANNEL_REMINDER)
            }
        } else {
            android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:" + context.packageName)
            }
        }
        runCatching {
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    /**
     * 立刻发一条通知，用于自检"通知到底通不通"。
     *
     * 返回是否真的发出去了 —— 用户点了按钮却什么都没发生，
     * 比"点了弹出一条提示说权限没给"要难排查得多。
     */
    // 权限已在 canPost() 里显式检查过。lint 的 MissingPermission 只认
    // 同一函数体内的 checkSelfPermission，跨函数追踪不到 —— 这里显式告知。
    @SuppressLint("MissingPermission")
    fun sendTestNotification(context: Context): Boolean {
        ensureChannels(context)
        val n = alertingBuilder(context)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("通知是通的 ✓")
            .setContentText("上课前你会收到这样的提醒（点这条可以先关掉）")
            // 和真正的上课提醒保持完全一致的优先级/类别 ——
            // 测试通知如果比真实提醒"温柔"，用户会以为真实提醒也这样
            .setPriority(android.app.Notification.PRIORITY_MAX)
            .setCategory(android.app.Notification.CATEGORY_ALARM)
            .setVisibility(android.app.Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(contentIntent(context))
            // 和真实上课提醒同路径：MIUI 对"闹钟类通知"（有 fullScreenIntent）
            // 会走单独的响铃/横幅通道，不受普通通知的白名单限制。
            .setFullScreenIntent(fullScreenIntent(context), true)
            .build()
        if (!canPost(context)) {
            android.util.Log.w("NotifyHelper", "test: canPost=false，通知权限或总开关没开")
            return false
        }
        return runCatching {
            // 每次换一个 id。
            //
            // AOSP 的 `isVisuallyInterruptive()` 会拿新通知和**同 id 的旧记录**
            // 比标题和正文；完全相同就判定为"没有新信息"，`mIsInterruptive=false`
            // —— 不弹横幅、不响。固定 id 的测试通知连点两次，第二次必定静默，
            // 用户会以为"通知不弹窗"。
            //
            // 用递增 id，每次都是一条全新的通知，判定必然为打断。
            val id = NOTIFY_ID_TEST + ((System.currentTimeMillis() / 1000) % 900).toInt()
            NotificationManagerCompat.from(context).notify(id, n)
            val ch = NotificationManagerCompat.from(context).getNotificationChannel(CHANNEL_REMINDER)
            android.util.Log.i(
                "NotifyHelper",
                "test: 已发送 channel=${CHANNEL_REMINDER} importance=${ch?.importance} " +
                    "sound=${ch?.sound} bypassDnd=${ch?.canBypassDnd()}",
            )
            true
        }.getOrElse {
            android.util.Log.e("NotifyHelper", "test: notify 抛异常", it)
            false
        }
    }

    /**
     * 占位常驻通知。
     *
     * 前台服务要求 5 秒内挂上第一条通知，否则直接被系统杀 ——
     * 而真正的状态要查一次数据库才知道，来不及。所以先挂这条，
     * 几百毫秒后就会被真实状态替换。
     */
    fun buildIdle(context: Context): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("课程提醒已开启")
            .setContentText("正在等待下一节课")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentIntent(context))
            .build()

        /**
     * 常驻通知：未来 8 小时内的课程/待办 + 48 小时内的作业。
     *
     * 用户要的是"通知栏里的时间会更新"，不再是倒计时：
     * 每条都显示真实的开始/截止时刻，时间到了就自然从列表里消失。
     */
    /**
     * 常驻状态通知。
     *
     * @param lines 未来 8 小时课程/待办、48 小时作业的明细
     * @param ongoing 正在上的课；非 null 时通知栏会显示一条**横轴进度条**，
     *   和软件内「今天」页的 LinearProgressIndicator 是同一套语义：
     *   一眼看出"这节课上到哪了"，而不是自己算"还剩几分钟"。
     * @param progress 0..100 的课堂进度百分比；[ongoing] 为 null 时忽略
     */
    fun buildSummary(
        context: Context,
        lines: List<String>,
        notConfigured: Boolean = false,
        ongoing: PlannedReminder? = null,
        progress: Int = 0,
    ): android.app.Notification {
        val (title, text) = when {
            notConfigured -> "课程提醒已开启" to "设置作息表和开学日后显示未来安排"
            ongoing != null -> "正在上「${ongoing.courseName}」" +
                "${ongoing.startTime}-${ongoing.endTime}" to
                ("${ongoing.classroom?.let { "$it · " }.orEmpty()}已上 $progress% · " +
                    (lines.firstOrNull { it.startsWith("正在上") }?.removePrefix("正在上 ") ?: ""))
            lines.isEmpty() -> "未来暂无安排" to "8 小时内无课程/待办，48 小时内无作业"
            lines.size == 1 -> lines[0] to "点开查看课程表"
            else -> "未来 ${lines.size} 项安排" to lines.joinToString(" · ")
        }
        return NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            // 横轴计时条：和软件内的 LinearProgressIndicator 一模一样的东西，
            // 只是画在通知栏里。进度按分钟算，服务每 20 秒刷新时自然推进。
            .setProgress(
                if (ongoing != null) 100 else 0,
                progress.coerceIn(0, 100),
                false,
            )
            .setContentIntent(contentIntent(context))
            .build()
    }

    /**
     * 发一条通知。
     *
     * 返回是否**真的发出去了** —— 调用方的"内容没变就跳过"缓存必须
     * 以这个结果为准：通知权限关着的时候写进缓存，用户之后重新打开
     * 通知，内容没变就又会被跳过，通知栏一直停在旧内容上。
     */
    @SuppressLint("MissingPermission")
    fun notify(context: Context, id: Int, notification: android.app.Notification): Boolean {
        // 用户没给通知权限时静默跳过 —— 这是正常状态，不是错误
        if (!canPost(context)) return false
        return runCatching {
            NotificationManagerCompat.from(context).notify(id, notification)
            true
        }.getOrDefault(false)
    }

    /**
     * 撤掉一条已发出的通知。
     *
     * 用于下课后清理一次性上课提醒：MIUI 不保证执行 setTimeoutAfter，
     * 所以服务轮询时主动 cancel。必须是 public —— 调用方在别的文件。
     */
    fun cancel(context: Context, id: Int) {
        runCatching { NotificationManagerCompat.from(context).cancel(id) }
    }

    }
