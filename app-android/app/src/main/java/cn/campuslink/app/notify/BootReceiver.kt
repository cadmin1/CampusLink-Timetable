package cn.campuslink.app.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import cn.campuslink.app.CampusLinkApp

/**
 * 开机后拉起课程监控服务。
 *
 * ## 为什么是独立文件而不是嵌套类
 *
 * 早先它作为 `ReminderRefresh` 的嵌套类，manifest 里写
 * `.notify.ReminderRefresh$BootReceiver` —— **AndroidManifest 不认这个写法**，
 * 系统分发 BOOT_COMPLETED 时实例化直接抛 ClassNotFoundException，
 * 而 receiver 崩溃会**带着整个进程一起崩**（真机上表现为"打开 App 闪一下"）。
 *
 * 声明在 manifest 里的组件必须是**独立的顶层类**。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        // 开机广播是系统允许启动前台服务的少数场景之一。
        // 服务起来后会自己判断该不该继续跑（开关没开就停），
        // 所以这里不需要先查数据库。
        ReminderRefresh.start(context)

        // 顺带把 WorkManager 的自愈任务排上：开机后前台服务不一定能起来
        // （MIUI 首启会拦自启动），但一次性提醒任务由系统调度，不依赖进程。
        val app = context.applicationContext as? CampusLinkApp
        if (app != null) {
            runCatching { ReminderWorkers.ensurePeriodic(app) }
        }
    }
}
