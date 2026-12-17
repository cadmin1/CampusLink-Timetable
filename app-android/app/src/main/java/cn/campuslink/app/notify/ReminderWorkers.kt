package cn.campuslink.app.notify

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.local.LocalTodo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * 提醒的调度兜底层（WorkManager）。
 *
 * ## 为什么除了前台服务还要 WorkManager
 *
 * 前台服务（[ClassWatcherService]）靠自己 `Handler.postDelayed` 每 20 秒轮询，
 * 这在系统"配合"的时候很好用，但国产 ROM 不配合：
 *
 * - MIUI 的「省电策略 → 后台限制」会直接**杀掉前台服务**；
 * - 厂商在息屏后冻结进程，`Handler` 的消息根本不会被执行；
 * - 用户在系统设置里一键"后台弹出界面"关闭，服务立刻失效。
 *
 * 于是用户看到的现象是"切后台一会儿提醒就不响了"，而且**无法从 App 内部查出来**
 * —— 服务被杀得干干净净，没有崩溃日志。
 *
 * WorkManager 走的是系统级调度（JobScheduler / AlarmManager / 兼容层），
 * 由系统保证"到点会拉起进程执行"，**不依赖进程常驻**。这就是本文件存在的意义：
 * 即使前台服务被清掉，重要提醒仍然会准时弹出。
 *
 * ## 两类工作
 *
 * 1. [PeriodicWorkRequest]：每 15 分钟把前台服务**重新拉起来**（被杀了就复活）。
 *    15 分钟是系统允许的最小周期，再短会被直接拒绝。
 * 2. [OneTimeWorkRequest]：**每个**待办/作业各排一个，Worker 里直接发通知。
 *    这是与 Handler 轮询的本质区别 —— 轮询是"我一直在看表"，
 *    一次性任务是"到点有人来敲门"，后者不依赖进程活着。
 *
 * ## 为什么每个提醒要单独排一个任务
 *
 * 排一个共同的任务再去遍历数据库是不行的：那需要任务**准点**执行，
 * 而系统对后台任务的执行时间有几十秒到几分钟的浮动，浮动是随机的。
 * 分成多个任务后，每个任务各自带自己的 initialDelay，
 * 浮动也只影响单个提醒，不会造成"整批提醒一起晚 5 分钟"。
 */
object ReminderWorkers {

    private const val TAG = "ReminderWorkers"

    /** 周期性自愈任务的唯一名 */
    private const val PERIODIC_NAME = "reminder_selfheal"

    /**
     * 自愈周期。系统允许的最小周期就是 15 分钟。
     *
     * 这个任务除了"被杀了就复活前台服务"，还负责**让常驻通知不僵在旧内容上**：
     * 进程被系统冻结时 Handler 定时器不跑，通知栏上的"X 小时后"会一直停在
     * 冻结那一刻。WorkManager 由系统调度，能定期把进程叫醒一次。
     *
     * 15 分钟意味着通知最多滞后 15 分钟 —— 对"下节课还有多久"来说够用，
     * 而想更频繁只能靠前台服务活着（它活着时本来就是每 20 秒更新）。
     */
    private const val PERIODIC_MINUTES = 15L

    /** 通知 id 的基准段，避免和上课提醒（1001/1002）撞号 */
    /**
     * 截止提醒的 id 起点。
     *
     * 必须与上课提醒（10_000..89_999）、自检通知（900_000+）都分开。
     * 取 1_000_000 起、跨度 65536：一学期作业+待办远不到这个量级，
     * 碰撞率可忽略，且永远不会撞上其它两类。
     */
    private const val NOTIFY_ID_DEADLINE_BASE = 1_000_000

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ------------------------------------------------------------------
    // 周期自愈
    // ------------------------------------------------------------------

    /**
     * 确保周期性自愈任务已排上。
     *
     * 用 KEEP 而不是 REPLACE：REPLACE 每次调用都会**重新计算下次执行时间**，
     * 而 refresh() 在很多地方都会调用（非幂等），REPLACE 会让这个任务
     * 永远被推迟到"下次调用之后 15 分钟"，等于形同虚设。
     */
    fun ensurePeriodic(app: CampusLinkApp) {
        val request = PeriodicWorkRequest.Builder(
            RefreshWorker::class.java,
            PERIODIC_MINUTES,
            TimeUnit.MINUTES,
        ).build()
        runCatching {
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }.onFailure { Log.w(TAG, "ensurePeriodic: 排自愈任务失败", it) }
    }

    /**
     * 停掉提醒时把自愈任务也撤了。
     *
     * 用户把提醒开关关了还留着一个每 15 分钟醒一次的任务，
     * 既费电又可能在用户以为"已经关掉了"的时候偷偷发通知。
     */
    fun cancelAll(app: CampusLinkApp) {
        runCatching {
            val wm = WorkManager.getInstance(app)
            wm.cancelUniqueWork(PERIODIC_NAME)
            wm.cancelAllWorkByTag(TAG_DEADLINE)
        }
    }

    // ------------------------------------------------------------------
    // 一次性提醒的排布
    // ------------------------------------------------------------------

    /**
     * 重排所有待办/作业提醒。
     *
     * 提醒是**派生数据**：待办改了、删了、学习通刷新了，任何一个变化
     * 都要重新算一遍触发时刻。这里不做防抖 —— 一次重排就是
     * "取消若干个任务 + 注册若干个"，开销远小于"提醒响在错误的时间"。
     */
    suspend fun rescheduleAll(app: CampusLinkApp) {
        // 提醒总开关关着就不排任务。
        // 否则用户明明关了提醒，保存一条待办又偷偷把提醒排回来了 ——
        // 开关就形同虚设了。
        val enabled = runCatching { app.sessionStore.currentReminderEnabled() }.getOrDefault(false)
        if (!enabled) {
            cancelAll(app)
            return
        }
        val db = app.database
        // 三类数据源各自排，互不影响
        val todos = runCatching { db.todoDao().all() }.getOrDefault(emptyList())
        val tasks = runCatching { db.chaoxingDao().all() }.getOrDefault(emptyList())
        runCatching { rescheduleTodos(app, todos, tasks) }
            .onFailure { Log.w(TAG, "rescheduleTodos 失败", it) }
        runCatching { rescheduleHomeworks(app, tasks) }
            .onFailure { Log.w(TAG, "rescheduleHomeworks 失败", it) }
    }

    /**
     * 排待办提醒。
     *
     * 触发时刻 = 截止时刻 − 提前量。
     *
     * ## 提前量怎么定
     *
     * 普通待办用用户自己设的 remindMinutes；没设（null）就**不提醒** ——
     * 擅自替他决定提前量就是打扰。
     *
     * 但有一条例外：**这条待办其实是从学习通作业抄过来的**（课程名对得上、
     * 标题对得上）。作业是硬截止，过了就是没交，不存在"下次再说"。
     * 这时即使没设提前量，也按作业的 [ReminderDeadline.HOMEOWORK_LEAD_HOURS]
     * 小时提醒 —— 与 [rescheduleHomeworks] 的口径保持一致，
     * 否则同一条作业在两个界面里表现会不一致（一条响一条不响）。
     */
    private suspend fun rescheduleTodos(
        app: CampusLinkApp,
        todos: List<LocalTodo>,
        tasks: List<ChaoxingTask>,
    ) {
        val wm = WorkManager.getInstance(app)
        val now = System.currentTimeMillis()

        // 同上：开关关着就不排待办提醒
        val enabled = runCatching { app.sessionStore.currentReminderEnabled() }.getOrDefault(false)
        if (!enabled) {
            runCatching { wm.cancelAllWorkByTag(TAG_DEADLINE) }
            return
        }

        todos.forEach { todo ->
            val name = todoWorkName(todo.todoId)
            // 已经完成的、没设提醒的、没有截止时间的：撤掉旧任务，不排新的
            val deadline = if (todo.done) null else ReminderDeadline.todoDeadline(todo)
            val lead = todo.remindMinutes
                ?: if (isHomeworkCopy(todo, tasks)) {
                    ReminderDeadline.HOMEOWORK_LEAD_HOURS * 60
                } else {
                    null
                }
            if (deadline == null || lead == null) {
                cancelUnique(wm, name)
                return@forEach
            }
            val trigger = ReminderDeadline.triggerAtMillis(deadline, lead)
            // 已经过点的提醒不补发：用户会收到一条"还剩 -3 天"的通知。
            // 宁可漏一次，也不要发一条明显不对的通知。
            if (trigger <= now) {
                cancelUnique(wm, name)
                return@forEach
            }
            val delay = trigger - now
            val data = Data.Builder()
                .putString(KEY_TYPE, TYPE_TODO)
                .putString(KEY_ID, todo.todoId)
                // 把这次用的提前量带进 Worker：执行时不必再猜一次
                .putInt(KEY_LEAD, lead)
                .build()
            val request = OneTimeWorkRequest.Builder(DeadlineWorker::class.java)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .addTag(TAG_DEADLINE)
                .build()
            enqueueUnique(wm, name, request)
        }
    }

    /**
     * 这条待办是不是某条学习通作业的副本。
     *
     * 判据：课程名对得上 **且** 标题对得上。
     *
     * 为什么不能只看课程名：同一个课程下往往有好几条待办，
     * 只有课程名相同会把所有待办都当成作业提醒 ——
     * 用户只想提醒其中一条，结果全响了。
     *
     * ## 为什么提成 internal 顶层函数
     *
     * 排期时（[rescheduleTodos]）和发通知时（[DeadlineWorker.isHomeworkCopy]）
     * 都要判一次，两处各写一遍迟早走偏 —— 而一旦走偏，
     * 表现是"排期按 24 小时提前，通知却按 5 分钟提前"，用户完全无法理解。
     */
    internal fun isHomeworkCopy(todo: LocalTodo, tasks: List<ChaoxingTask>): Boolean {
        val course = todo.courseName?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val title = todo.title.trim()
        return tasks.any {
            it.pending &&
                it.kind == ChaoxingTask.KIND_HOMEWORK &&
                it.courseName.trim() == course &&
                it.title.trim() == title
        }
    }

    /**
     * 排学习通作业的截止提醒。
     *
     * 作业是**硬截止**：过了就是没交，不存在"下次再说"。所以即使用户
     * 没给任何设置，作业也必须在截止前提醒（提前 [ReminderDeadline.HOMEOWORK_LEAD_HOURS] 小时）。
     *
     * 只处理 HOMEWORK：考试没有 deadline（学习通通常不给），
     * 而且考试日期常常超出课程周期，提醒提前 24 小时意义不大。
     */
    internal suspend fun rescheduleHomeworks(app: CampusLinkApp, tasks: List<ChaoxingTask>) {
        val wm = WorkManager.getInstance(app)
        val now = System.currentTimeMillis()

        // 提醒总开关关着 → 不排，并把已经排过的撤掉。
        //
        // 这一段以前是漏的：学习通一刷新就无条件重排作业提醒，
        // 于是用户明明把提醒关了，作业提醒照样会响。
        // 开关是用户对"要不要被 App 打扰"的唯一表态，不能被绕过。
        val enabled = runCatching { app.sessionStore.currentReminderEnabled() }.getOrDefault(false)
        if (!enabled) {
            runCatching { wm.cancelAllWorkByTag(TAG_DEADLINE) }
            return
        }

        tasks.forEach { task ->
            val name = homeworkWorkName(task.taskId)
            val deadline = if (task.pending && task.kind == ChaoxingTask.KIND_HOMEWORK) {
                ReminderDeadline.homeworkDeadline(task)
            } else {
                null
            }
            if (deadline == null) {
                cancelUnique(wm, name)
                return@forEach
            }
            val trigger = ReminderDeadline.triggerAtMillis(
                deadline,
                ReminderDeadline.HOMEOWORK_LEAD_HOURS * 60,
            )
            if (trigger <= now) {
                cancelUnique(wm, name)
                return@forEach
            }
            val delay = trigger - now
            val data = Data.Builder()
                .putString(KEY_TYPE, TYPE_HOMEWORK)
                .putString(KEY_ID, task.taskId)
                .build()
            val request = OneTimeWorkRequest.Builder(DeadlineWorker::class.java)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(data)
                .addTag(TAG_DEADLINE)
                .build()
            enqueueUnique(wm, name, request)
        }
    }

    /**
     * 排一个一次性任务。
     *
     * ## 为什么正在运行时保留旧任务
     *
     * 直接 REPLACE 会**取消正在执行的那个任务**。而周期自愈任务
     * 每 15 分钟就会重排一遍 —— 如果正好有一条截止提醒正在弹，
     * 它会被当场取消，提醒就丢了。
     *
     * 只在 RUNNING 时保留旧任务；ENQUEUED（已排队未执行）是正常状态，
     * 那时 REPLACE 才是对的 —— 触发时刻变了必须换掉旧任务，
     * 否则提醒会响在旧的时间上。
     */
    private suspend fun enqueueUnique(
        wm: WorkManager,
        name: String,
        request: OneTimeWorkRequest,
    ) {
        runCatching {
            val running = wm.getWorkInfosForUniqueWork(name).get()
                .any { it.state == WorkInfo.State.RUNNING }
            if (running) {
                // 正在执行 —— 动它就等于把这条提醒取消掉了
                return
            }
            wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
        }.onFailure { Log.w(TAG, "enqueueUnique($name) 失败", it) }
    }

    private suspend fun cancelUnique(wm: WorkManager, name: String) {
        runCatching { wm.cancelUniqueWork(name) }
    }

    /**
     * 监听学习通数据变化并重排作业提醒。
     *
     * 为什么不放在 LearnViewModel 里做：那个文件正在被别的地方改。
     * 观察数据库的 Flow 是等价的 —— 学习通一刷新，observePending()
     * 就会发射新列表，这里跟着重排。
     */
    fun watchChaoxing(app: CampusLinkApp) {
        // 只监听一次。collectPending 是一条永不结束的流，
        // 反复调用会叠出多条监听，每条都会重排一遍任务。
        if (watching.compareAndSet(false, true)) {
            appScope.launch {
                runCatching {
                    app.database.chaoxingDao().observePending().collectLatest {
                        runCatching { rescheduleHomeworks(app, app.database.chaoxingDao().all()) }
                            .onFailure { e -> Log.w(TAG, "watchChaoxing 重排失败", e) }
                    }
                }.onFailure {
                    Log.w(TAG, "watchChaoxing 监听失败", it)
                    // 流异常结束后必须复位，否则后续 refresh() 再调用只会空转，
                    // 作业截止时间的后续变化就再也进不了重排。
                    watching.set(false)
                }
            }
        }
    }

    /** 是否已经在监听学习通数据 */
    private val watching = java.util.concurrent.atomic.AtomicBoolean(false)

    // ------------------------------------------------------------------
    // 上课提醒的下课清理
    // ------------------------------------------------------------------

    /**
     * 排一个"下课后撤掉上课提醒"的任务。
     *
     * ## 为什么不能只靠 setTimeoutAfter
     *
     * AOSP 的 `Notification.Builder.setTimeoutAfter()` 会在到点后自动移除通知，
     * 但 MIUI 等 ROM 常常不执行（实测用户反馈"下课后通知还挂在通知栏"）。
     * 所以用 WorkManager 再排一个精确的一次性任务兜底，到点主动 cancel。
     *
     * 任务名带 notification id，同一节课重复排也不会叠加。
     */
    fun scheduleClassReminderDismiss(app: CampusLinkApp, notificationId: Int, endAtMillis: Long) {
        val delay = endAtMillis + 60_000L - System.currentTimeMillis()
        if (delay <= 0) {
            // 下课时间已过（补发场景）：直接撤
            NotificationHelper.cancel(app, notificationId)
            return
        }
        val data = Data.Builder()
            .putInt(KEY_CLASS_NOTIFY_ID, notificationId)
            .build()
        val request = OneTimeWorkRequest.Builder(ClassReminderDismissWorker::class.java)
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(data)
            .addTag(TAG_CLASS_DISMISS)
            .build()
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(
                "$TAG_CLASS_DISMISS-$notificationId",
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }.onFailure { Log.w(TAG, "排下课清理任务失败 id=$notificationId", it) }
    }

    // ------------------------------------------------------------------
    // 名字与 id
    // ------------------------------------------------------------------

    private fun todoWorkName(id: String) = "$TAG_DEADLINE-todo-$id"

    private fun homeworkWorkName(id: String) = "$TAG_DEADLINE-hw-$id"

    /**
     * 通知 id。
     *
     * 同一个待办必须永远落在同一个通知 id 上，否则用户改一次待办
     * 就多出一条旧通知，堆在通知栏里清不掉 —— 所以必须是 key 的纯函数，
     * 不能带随机数或计数器。
     *
     * ## 为什么号段从 4096 扩到 65536
     *
     * 原来只取 12 位（4096 个槽）。64 条待办时生日悖论下碰撞概率约 40%，
     * 两条撞号的提醒会互相覆盖 —— 后发的那条把先发的顶掉，
     * 用户就少收到一条提醒，而且完全没有提示。
     * 扩到 16 位后，同样 64 条的碰撞概率降到约 3%。
     *
     * 号段 2000..67535 与上课提醒（10000..89999）仍不重叠吗？**不再保证** ——
     * 所以这里改用独立的高位号段，彻底避开上课提醒。
     */
    fun notifyIdFor(key: String): Int =
        NOTIFY_ID_DEADLINE_BASE + (key.hashCode() and 0xFFFF)

    const val TAG_DEADLINE = "reminder_deadline"
    const val TAG_CLASS_DISMISS = "class_reminder_dismiss"
    const val KEY_CLASS_NOTIFY_ID = "class_notify_id"

    const val KEY_TYPE = "type"
    const val KEY_ID = "id"
    const val KEY_LEAD = "lead"
    const val TYPE_TODO = "todo"
    const val TYPE_HOMEWORK = "homework"
}

/**
 * 下课后撤掉一次性上课提醒。
 *
 * 只做一件事：cancel 通知 id。数据只带 id，不查库 ——
 * 下课时刻是固定的，任务在排期时已经算好，执行时没必要再问数据库。
 */
class ClassReminderDismissWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getInt(ReminderWorkers.KEY_CLASS_NOTIFY_ID, -1)
        if (id < 0) return Result.success()
        NotificationHelper.cancel(applicationContext, id)
        return Result.success()
    }
}

/**
 * 周期性自愈 Worker：把前台服务重新拉起来。
 *
 * 服务被系统/厂商杀掉后，这里是唯一的复活途径 —— 用户不需要重启手机，
 * 也不需要记得打开过 App。
 */
class RefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? CampusLinkApp
        if (app == null) {
            // 不是我们的 Application（理论不会发生），重试意义不大
            return Result.failure()
        }
        return try {
            ReminderRefresh.refresh(app)
            // 顺带把常驻通知刷新一次。
            //
            // 进程被冻结时 ClassWatcherService 的 Handler 停摆，通知栏上
            // "21 小时后"会一直挂着；这里由系统把进程叫醒后重算一次，
            // 至少每 15 分钟追上真实时间。服务活着时这行是空操作
            // （内容没变会被 postOngoing 去重掉）。
            runCatching { NotificationRefresher.refreshNow(app) }
            // refresh 成功就是成功。失败时 retry 而不是 failure ——
            // 失败多半是数据库暂时不可用（比如正在迁移），重试还能好；
            // 直接 failure 就等于这个提醒永远没有了。
            Result.success()
        } catch (e: Exception) {
            Log.w("ReminderWorkers", "RefreshWorker 失败", e)
            Result.retry()
        }
    }
}

/**
 * 截止提醒 Worker：**到点发通知**。
 *
 * ## 为什么 Worker 里要自己再查一次数据
 *
 * Worker 只带了 id，不带标题和截止时间 —— 因为任务可能在系统队列里
 * 躺好几天，期间用户改了待办、删了待办、勾了完成、刷新了学习通。
 * 带上旧数据直接发通知，就可能出现"提醒一条已经被删掉的待办"。
 * 所以执行时重新查当前状态：
 * - 已被删除 / 已完成 → 什么都不做（Result.success，不是 failure）
 * - 截止时间变了 → 按新的算
 */
class DeadlineWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? CampusLinkApp ?: return Result.failure()
        val type = inputData.getString(ReminderWorkers.KEY_TYPE) ?: return Result.success()
        val id = inputData.getString(ReminderWorkers.KEY_ID) ?: return Result.success()

        return try {
            when (type) {
                ReminderWorkers.TYPE_TODO -> notifyTodo(app, id)
                ReminderWorkers.TYPE_HOMEWORK -> notifyHomework(app, id)
                else -> Unit
            }
            Result.success()
        } catch (e: Exception) {
            Log.w("ReminderWorkers", "DeadlineWorker 失败", e)
            Result.retry()
        }
    }

    private suspend fun notifyTodo(app: CampusLinkApp, id: String) {
        val todo = app.database.todoDao().findById(id) ?: return
        // 已完成就别提醒了 —— 用户刚勾完完成还收到通知，是纯粹的骚扰
        if (todo.done) return
        // 提前量必须以**这条任务入队时用的值**为准。用户中途改了
        // remindMinutes 时，正在运行的旧任务不能被新值重新解释，否则
        // 通知会提前一天发出却只写"还剩 5 分钟"。
        val remind = inputData.getInt(ReminderWorkers.KEY_LEAD, 0).takeIf { it > 0 }
            ?: todo.remindMinutes
            ?: (if (isHomeworkCopy(app, todo)) {
                ReminderDeadline.HOMEOWORK_LEAD_HOURS * 60
            } else {
                null
            })
            ?: return
        val deadline = ReminderDeadline.todoDeadline(todo) ?: return
        val now = LocalDateTime.now()
        // 已经过了截止时刻就别弹了。WorkManager 的 initialDelay 不是精确的：
        // Doze 与厂商省电会把它推迟几分钟到几小时，作业的提前量又是 24 小时，
        // 迟到的提醒只会显示"已截止"——那是噪音，不是提醒。
        if (!deadline.isAfter(now)) {
            Log.i("ReminderWorkers", "待办 $id 已过截止时刻，跳过迟到的提醒")
            return
        }
        val course = todo.courseName?.takeIf { it.isNotBlank() }
        val title = course?.let { "「$it」待办即将截止" } ?: "待办即将截止"
        val text = buildString {
            append(todo.title)
            append(" · 截止 ").append(ReminderDeadline.format(deadline))
            append(" · ").append(ReminderDeadline.humanRemaining(deadline, now))
        }
        NotificationHelper.ensureChannels(applicationContext)
        NotificationHelper.showDeadlineReminder(
            context = applicationContext,
            title = title,
            text = text,
            deadlineAtMillis = deadline.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            notifyId = ReminderWorkers.notifyIdFor("todo-$id"),
        )
        // remind 用上了，防止 lint 说没用（逻辑上这里只用 deadline）
        Log.i("ReminderWorkers", "待办提醒 $id 已发出（提前 $remind 分钟）")
    }

    /** 与排布时共用同一套判据（见 [ReminderWorkers.isHomeworkCopy]） */
    private suspend fun isHomeworkCopy(app: CampusLinkApp, todo: LocalTodo): Boolean =
        ReminderWorkers.isHomeworkCopy(todo, app.database.chaoxingDao().all())

    private suspend fun notifyHomework(app: CampusLinkApp, id: String) {
        val task = app.database.chaoxingDao().all().firstOrNull { it.taskId == id } ?: return
        if (!task.pending) return
        if (task.kind != ChaoxingTask.KIND_HOMEWORK) return
        val deadline = ReminderDeadline.homeworkDeadline(task) ?: return
        val now = LocalDateTime.now()
        // 同 notifyTodo：迟到的提醒没有价值，只显示"已截止"
        if (!deadline.isAfter(now)) {
            Log.i("ReminderWorkers", "作业 $id 已过截止时刻，跳过迟到的提醒")
            return
        }
        val text = buildString {
            append(task.title)
            append(" · 截止 ").append(ReminderDeadline.format(deadline))
            append(" · ").append(ReminderDeadline.humanRemaining(deadline, now))
        }
        NotificationHelper.ensureChannels(applicationContext)
        NotificationHelper.showDeadlineReminder(
            context = applicationContext,
            title = "「${task.courseName}」作业即将截止",
            text = text,
            deadlineAtMillis = deadline.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
            notifyId = ReminderWorkers.notifyIdFor("hw-$id"),
        )
    }
}
