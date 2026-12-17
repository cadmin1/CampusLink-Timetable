package cn.campuslink.app.notify

import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.local.LocalTodo
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 截止时刻的解析与换算。
 *
 * ## 为什么单独抽一个文件
 *
 * 「什么时刻该响铃」这件事至少被三处用到：排 WorkManager 时算触发点、
 * Worker 里发通知时算剩余时间、界面上显示截止时间。三处各写一遍解析逻辑，
 * 迟早会出现"排提醒时按一种格式解析、发通知时按另一种格式解析"，
 * 结果是提醒在错误的时间响 —— 而且很难查。
 *
 * 所以解析规则只在这里写一次，其余地方都调这里。
 *
 * ## 为什么解析必须容错
 *
 * 待办的 dueDate 是用户手输 + 学习通导入**两种来源**：
 * - 用户自己建的一般是 `2026-11-06`
 * - 学习通导入/别的路径写进来的是 `2026-11-06T00:00`
 *
 * 项目里已有先例（ui/screens/TodoScreen.kt 的 dateOf()）：先试
 * LocalDate.parse，失败再试 LocalDateTime.parse。**只能试两种** ——
 * 试更多等于猜，猜错一个就悄悄把提醒排到错的时间。
 * 两种都失败就当"没有截止时间"，宁可不提醒也不要提醒错时间。
 */
object ReminderDeadline {

    /**
     * 作业截止的提前量。
     *
     * 作业是**硬截止**：过了就是不及格，没有任何补救余地，所以必须提醒。
     * 24 小时是权衡出来的：太短（比如 1 小时）用户来不及安排，
     * 太长（比如 3 天）会变成"通知疲劳"，用户直接关掉。
     */
    const val HOMEOWORK_LEAD_HOURS = 24

    /** 一天里"只有日期、没有时刻"的待办，其截止时刻取当天末尾 */
    private val END_OF_DAY: LocalTime = LocalTime.of(23, 59)

    /**
     * 解析日期部分。
     *
     * 两种回退的顺序很重要：先纯日期，再带时间的 ISO。
     * 反过来的话 `LocalDate.parse("2026-11-06T00:00")` 会抛
     * DateTimeParseException，落到第二种才对。
     */
    fun parseDate(raw: String?): LocalDate? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        runCatching { return LocalDate.parse(s) }
        runCatching { return LocalDateTime.parse(s).toLocalDate() }
        return null
    }

    /**
     * 解析带时刻的 ISO 串（学习通的 deadline 就是这种）。
     *
     * 学习通给的时间有时带时区偏移（`...Z` 或 `+08:00`），有时不带。
     * 带偏移的**必须转成系统本地时区**再比较 —— 直接 LocalDateTime.parse
     * 会把它当成 UTC，比对时会差 8 小时，提醒整整差一天。
     */
    fun parseDateTime(raw: String?): LocalDateTime? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        // 先试带偏移的格式：OffsetDateTime.parse 不接受不带偏移的串，
        // 所以顺序调换不会把普通本地时间误当成带时区时间。
        runCatching { return OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() }
        runCatching { return LocalDateTime.parse(s) }
        // 有些来源用空格分隔日期和时刻（"2026-11-06 23:59:00"），
        // ISO 解析器不认空格。只做这一种替换，不做更多花样。
        runCatching { return LocalDateTime.parse(s.replace(' ', 'T')) }
        return null
    }

    /** 解析 `HH:mm`。用户可能写成 "8:00"（少个 0），所以不直接用 LocalTime.parse */
    fun parseTime(raw: String?): LocalTime? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        val p = s.split(':')
        if (p.size < 2) return null
        val h = p[0].trim().toIntOrNull() ?: return null
        val m = p[1].trim().toIntOrNull() ?: return null
        return runCatching { LocalTime.of(h, m) }.getOrNull()
    }

    /**
     * 待办的截止时刻。
     *
     * 组合规则：
     * - 日期取自 dueDate（两种格式都试）
     * - 时刻优先取 dueTime；没有 dueTime 但 dueDate 里带了时刻，就用它
     * - 两者都没有时刻 → 当天 23:59 截止（"这天之内做完"）
     *
     * 返回 null 表示"没有截止时间"，调用方据此不给这条待办排提醒。
     */
    fun todoDeadline(todo: LocalTodo): LocalDateTime? {
        val date = parseDate(todo.dueDate) ?: return null
        val time = parseTime(todo.dueTime)
            ?: parseDateTime(todo.dueDate)?.toLocalTime()
            ?: END_OF_DAY
        return runCatching { LocalDateTime.of(date, time) }.getOrNull()
    }

    /** 学习通作业的截止时刻 */
    fun homeworkDeadline(task: ChaoxingTask): LocalDateTime? = parseDateTime(task.deadline)

    /**
     * 触发时刻（epoch 毫秒）。
     *
     * ## 为什么按"绝对时刻"算而不是相对量
     *
     * 相对量（比如"延迟 3 小时"）在**排完那一刻**是对的，但只要发生：
     * - 设备时区变了（跨时区/飞行模式自动校时）
     * - 系统把 WorkManager 的执行时间推迟了
     * - 进程被杀后重建
     *
     * 相对量就会漂。所以这里算出的是**墙上时钟的绝对时刻**，
     * 排进 WorkManager 的也是这个时刻 —— 系统推迟执行只能推迟，
     * 不会让提醒时刻本身改变。
     */
    fun triggerAtMillis(deadline: LocalDateTime, leadMinutes: Int): Long =
        deadline.minusMinutes(leadMinutes.toLong())
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    /**
     * 把剩余时间写成一句人话。
     *
     * 写"还剩 3 小时"而不是"还剩 180 分钟" —— 后者没人愿意读。
     */
    fun humanRemaining(deadline: LocalDateTime, now: LocalDateTime): String {
        val minutes = java.time.Duration.between(now, deadline).toMinutes()
        return when {
            minutes < 0 -> "已截止"
            minutes < 60 -> "还剩 ${minutes} 分钟"
            minutes < 60 * 24 -> "还剩 ${minutes / 60} 小时"
            else -> "还剩 ${minutes / (60 * 24)} 天"
        }
    }

    /** 截止时刻的显示文案 */
    fun format(deadline: LocalDateTime): String =
        deadline.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
}
