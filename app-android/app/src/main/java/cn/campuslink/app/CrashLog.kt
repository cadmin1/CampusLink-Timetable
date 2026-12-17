package cn.campuslink.app

import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * 崩溃兜底：把未捕获异常的堆栈写到文件，下次启动时读出来给用户看。
 *
 * ## 为什么需要它
 *
 * "每次启动都闪退一下"这种问题，**光靠猜是定位不了的** —— 可疑的路径有好几条
 * （前台服务、数据库首次建表、权限弹窗、UI 组合），逐个试的成本远高于让 App
 * 自己说出来。崩溃日志是唯一能一锤定音的东西。
 *
 * ## 为什么捕获之后还要让系统继续崩
 *
 * 异常既然已经发生了，进程状态大概率不完整（可能卡在半初始化的数据库连接上）。
 * 强行吞掉异常、让 App 带着坏状态继续跑，比让它干净地崩掉再重启更危险。
 * 所以这里只负责**留证据**，然后照常交给系统处理。
 */
object CrashLog {

    private const val TAG = "CrashLog"
    private const val FILE_NAME = "last-crash.txt"
    private val FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /**
     * 安装兜底 handler。在 Application.onCreate 里最早调用。
     *
     * @param app 必须由调用方传进来，**不能**用 CampusLinkApp.instance：
     * install() 在 instance 赋值之前就执行了，而启动早期的崩溃
     * （正是这个机制要抓的那类）发生在赋值之前 —— 用全局单例会在
     * handler 内部抛 UninitializedPropertyAccessException，
     * 被 runCatching 吞掉后什么日志都没留下。
     */
    fun install(app: android.app.Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { write(app, thread, throwable) }
                .onFailure { Log.w(TAG, "写崩溃日志失败", it) }
            // 继续原来的崩溃流程，让系统正常处理（弹"已停止"、或静默重启）
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun write(app: android.app.Application, thread: Thread, throwable: Throwable) {
        val dir = File(app.filesDir, "logs").apply { mkdirs() }
        val text = buildString {
            appendLine("时间：${LocalDateTime.now().format(FMT)}")
            appendLine("线程：${thread.name}")
            appendLine("机型/系统：${android.os.Build.MANUFACTURER} " +
                "${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} " +
                "(API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("应用版本：${versionName(app)}")
            appendLine("─".repeat(40))
            appendLine(throwable.stackTraceToString())
        }
        File(dir, FILE_NAME).writeText(text)
        // logcat 里只放摘要：堆栈正文里常有课程名、作业标题、请求 URL，
        // 而 logcat 是任何拿到手机的人都能读的。完整内容只留在应用私有目录。
        Log.e(TAG, "已记录崩溃日志：${throwable.javaClass.name}: ${throwable.message?.take(80)}")
    }

    private fun versionName(app: android.app.Application): String = runCatching {
        val pm = app.packageManager
        pm.getPackageInfo(app.packageName, 0).versionName
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"

    /** 上一次崩溃的日志；没有则 null */
    fun last(): String? = runCatching {
        File(CampusLinkApp.instance.filesDir, "logs/$FILE_NAME")
            .takeIf { it.exists() }
            ?.readText()
    }.getOrNull()

    fun clear() {
        runCatching {
            File(CampusLinkApp.instance.filesDir, "logs/$FILE_NAME").delete()
        }
    }
}
