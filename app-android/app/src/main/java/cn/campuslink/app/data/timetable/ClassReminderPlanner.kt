package cn.campuslink.app.data.timetable

import cn.campuslink.app.data.local.LocalEntry
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 一条待触发的上课提醒。
 *
 * 纯数据，不带任何 Android 依赖 —— 这样"什么时候该提醒"这件事
 * 可以在 JVM 单元测试里穷举验证，而不是靠装到手机上试。
 */
data class PlannedReminder(
    val triggerAtMillis: Long,
    /**
     * 上课时刻的毫秒时间戳。
     *
     * 区别于 [triggerAtMillis]：后者是"到点提醒"的时刻，
     * 而提醒窗口已过时它会被压成 now+30 秒（每次算都在变）。
     * 判断"该不该发这条提醒"要用这个 —— 上课时刻是固定的。
     */
    val startAtMillis: Long,
    val courseName: String,
    val classroom: String?,
    /** 上课时刻 `8:25` */
    val startTime: String,
    /** 下课时刻 `9:05` */
    val endTime: String,
    val periodStart: Int,
    val periodEnd: Int,
)

/**
 * 首页"下节课"卡片的内容。
 *
 * 打开课表最想知道的就是"接下来上什么"，所以这件事不该需要翻周视图、
 * 数节次、再对照时间才能回答。
 */
data class UpcomingClass(
    /** 对应课程条目的 id，用于点开详情 */
    val entryId: String,
    val courseName: String,
    val classroom: String?,
    /** 上课那天。用来判断该说"下节课"还是"明天"/"周三" */
    val date: LocalDate,
    val periodStart: Int,
    val periodEnd: Int,
    /** 作息表给得出时间时才有；没选作息表时为 null */
    val startTime: String?,
    val endTime: String?,
    /** 此刻是否正在上这节课 */
    val inClass: Boolean,
    /** 距上课还有几分钟；[inClass] 为 true 或没有作息表时为 null */
    val minutesUntil: Long?,
    /** 距下课还有几分钟；不在上课时为 null */
    val minutesLeft: Long?,
)

/**
 * 常驻状态所处的阶段。
 *
 * 常驻状态是跟着提醒一起启动的，而提醒在**上课前 15 分钟**触发 ——
 * 那一刻课还没开始。第一版直接写死"正在上「XX」"，于是课前 15 分钟
 * 就宣称正在上课，而"还剩 N 分钟"从当下算到下课，凌晨触发时
 * 会显示"还剩 592 分钟"这种荒谬数字。
 *
 * 抽成纯函数是为了能单测：这类错误在界面上只是"文字有点怪"，
 * 不会报错也不会崩，靠人看很难发现。
 */
enum class ClassPhase {
    /** 还没开始上课（提醒刚触发的那段时间） */
    UPCOMING,

    /** 正在上课 */
    IN_CLASS,

    /** 已经下课 */
    FINISHED,
}

/**
 * 排上课提醒。
 *
 * ## 为什么要有提前量而不是准点提醒
 *
 * 准点提醒对上课没用 —— 铃响的时候人已经在路上了。
 * 提醒的价值在于"现在该出发了"，所以默认提前 15 分钟。
 *
 * ## 为什么只排未来几天
 *
 * 一次性把整个学期排完会产生上千个闹钟（Android 对每个应用有数量上限），
 * 而且课表随时可能变。只排 [horizonDays] 天，每次打开 App 或课表变化时重排，
 * 既能覆盖"忘了打开 App"的情况，又不会撞上限。
 */
object ClassReminderPlanner {

    /**
     * 排出 [now] 之后 [horizonDays] 天内需要触发的提醒。
     *
     * @param firstMonday 开学日的周一；为 null 时无法把周次映射到日期，
     *   也就排不出具体时间 —— 返回空列表而不是猜一个日期
     */
    fun plan(
        entries: List<LocalEntry>,
        schedule: PeriodSchedule,
        firstMonday: LocalDate?,
        now: LocalDateTime,
        minutesBefore: Int,
        horizonDays: Int = 3,
    ): List<PlannedReminder> {
        if (firstMonday == null) return emptyList()
        if (minutesBefore < 0) return emptyList()

        val out = mutableListOf<PlannedReminder>()
        val today = now.toLocalDate()

        for (offset in 0 until horizonDays) {
            val date = today.plusDays(offset.toLong())
            val dow = date.dayOfWeek.value
            val week = TermCalendar.weekOf(firstMonday, date)
            if (week < 1) continue

            // 法定假日不上课，自然也不提醒
            if (Holidays.classesCancelled(date)) continue

            entries.asSequence()
                .filter { it.deletedAt == null && it.dayOfWeek == dow }
                .filter { WeekRules.showsInWeek(it.weekPattern, it.weekNumbers, week) }
                .forEach { e ->
                    val start = schedule.startAt(e.periodStart) ?: return@forEach
                    val end = schedule.endAt(e.periodEnd) ?: return@forEach
                    val startAt = LocalDateTime.of(date, start)
                    // 已经上完的课不排（用"上课时刻"判断，不是"提醒时刻"）
                    if (!startAt.isAfter(now)) return@forEach

                    val at = startAt.minusMinutes(minutesBefore.toLong())
                    // 提醒时间已过、但课还没开始 → 立刻排一个。
                    //
                    // 不排的话会出现这个洞：10:00 上课、提前 15 分钟提醒，
                    // 用户 09:50 才打开 App（或刚装好），09:45 已经过了 ——
                    // 于是今天一个提醒都收不到，而他恰恰是在提醒窗口之后
                    // 才用上这个功能的。触发时间压到"现在 + 30 秒"，
                    // 让他立刻知道马上要上课。
                    val triggerAt = if (at.isAfter(now)) at else now.plusSeconds(30)
                    val zone = java.time.ZoneId.systemDefault()
                    out += PlannedReminder(
                        triggerAtMillis = triggerAt.atZone(zone).toInstant().toEpochMilli(),
                        startAtMillis = startAt.atZone(zone).toInstant().toEpochMilli(),
                        courseName = e.courseName,
                        classroom = e.classroomRaw,
                        startTime = schedule.startOf(e.periodStart).orEmpty(),
                        endTime = schedule.timeOf(e.periodEnd)?.end.orEmpty(),
                        periodStart = e.periodStart,
                        periodEnd = e.periodEnd,
                    )
                }
        }

        // 同一门课在同一时刻只提醒一次（重复导入会产生重复条目）
        return out
            .distinctBy { it.triggerAtMillis to it.courseName }
            .sortedBy { it.triggerAtMillis }
    }

    /**
     * 现在正在上的课（用于常驻状态通知）。
     *
     * 返回 null 表示此刻没有课 —— 界面据此收起常驻通知，
     * 而不是留一个"正在上课"的空壳。
     */
    fun ongoingNow(
        entries: List<LocalEntry>,
        schedule: PeriodSchedule,
        firstMonday: LocalDate?,
        now: LocalDateTime,
    ): PlannedReminder? {
        val date = now.toLocalDate()
        if (Holidays.classesCancelled(date)) return null
        val period = schedule.periodAt(now.toLocalTime()) ?: return null
        val dow = date.dayOfWeek.value
        val week = firstMonday?.let { TermCalendar.weekOf(it, date) } ?: return null
        if (week < 1) return null

        val hit = entries.firstOrNull {
            it.deletedAt == null &&
                it.dayOfWeek == dow &&
                period in it.periodStart..it.periodEnd &&
                WeekRules.showsInWeek(it.weekPattern, it.weekNumbers, week)
        } ?: return null

        return PlannedReminder(
            triggerAtMillis = 0,
            startAtMillis = 0,
            courseName = hit.courseName,
            classroom = hit.classroomRaw,
            startTime = schedule.startOf(hit.periodStart).orEmpty(),
            endTime = schedule.timeOf(hit.periodEnd)?.end.orEmpty(),
            periodStart = hit.periodStart,
            periodEnd = hit.periodEnd,
        )
    }

    /**
     * 找"下一节课"。
     *
     * 顺序：正在上的（如果有）→ 今天还没上的 → 往后 [horizonDays] 天。
     *
     * ## 几个刻意的选择
     *
     * - **正在上的那节也算"下节课"**。用户打开课表时，"现在这节是什么"
     *   比"下一节是什么"更该先看到；否则会出现"正在上课却显示下节课"
     *   的错位。
     * - **放假日的课直接跳过**，不给用户一个"假期要上课"的假象。
     * - **没有作息表也能算**（只是没有时间）：按节次号排，
     *   卡片上显示"第 3-5 节"而不是时刻。没有时间不等于没有课。
     * - **往后找 14 天而不是 7 天**：国庆、春节这种长假有 7-8 天，
     *   窗口太小时假期里打开 App 会显示"没有下节课"，
     *   而用户真正想知道的是"假期后第一节什么时候上"。
     */
    fun nextClassAfter(
        entries: List<LocalEntry>,
        schedule: PeriodSchedule?,
        firstMonday: LocalDate?,
        now: LocalDateTime,
        horizonDays: Int = 14,
    ): UpcomingClass? {
        if (firstMonday == null) return null
        val today = now.toLocalDate()
        val nowTime = now.toLocalTime()

        for (offset in 0 until horizonDays) {
            val date = today.plusDays(offset.toLong())
            // 放假日的课不显示 —— 显示出来只会让人以为假期要上课
            if (Holidays.classesCancelled(date)) continue
            val week = TermCalendar.weekOf(firstMonday, date)
            if (week < 1) continue
            val dow = date.dayOfWeek.value

            val todayList = entries.asSequence()
                .filter { it.deletedAt == null && it.dayOfWeek == dow }
                .filter { WeekRules.showsInWeek(it.weekPattern, it.weekNumbers, week) }
                .sortedBy { it.periodStart }
                .toList()

            for (e in todayList) {
                val start = schedule?.startAt(e.periodStart)
                val end = schedule?.endAt(e.periodEnd)

                // 今天已经上完的跳过；未来几天的不用判断
                if (offset == 0 && end != null && !nowTime.isBefore(end)) continue

                val inClass = offset == 0 && start != null && !nowTime.isBefore(start)
                return UpcomingClass(
                    entryId = e.entryId,
                    courseName = e.courseName,
                    classroom = e.classroomRaw,
                    date = date,
                    periodStart = e.periodStart,
                    periodEnd = e.periodEnd,
                    startTime = schedule?.startOf(e.periodStart),
                    endTime = schedule?.timeOf(e.periodEnd)?.end,
                    inClass = inClass,
                    // 必须带日期算：只比"当天第几分钟"的话，明天 8:00 的课
                    // 在今天 22:00 看是负数，被夹到 0 就成了"马上开始"。
                    minutesUntil = if (!inClass && start != null) {
                        Duration.between(now, date.atTime(start)).toMinutes().coerceAtLeast(0)
                    } else {
                        null
                    },
                    minutesLeft = if (inClass && end != null) {
                        Duration.between(nowTime, end).toMinutes().coerceAtLeast(0)
                    } else {
                        null
                    },
                )
            }
        }
        return null
    }

    /**
     * 当前处于哪个阶段。
     *
     * 边界取"左闭右开"：上课时刻算**正在上**，下课时刻算**已下课**。
     * 下课时刻若算成上课中，进度条会显示 100% 却还说"正在上"。
     */
    fun phaseAt(now: LocalTime, start: LocalTime, end: LocalTime): ClassPhase = when {
        now.isBefore(start) -> ClassPhase.UPCOMING
        now.isBefore(end) -> ClassPhase.IN_CLASS
        else -> ClassPhase.FINISHED
    }

    /** 距下课还有几分钟，用于常驻通知的"还剩 X 分钟" */
    fun minutesLeft(schedule: PeriodSchedule, periodEnd: Int, now: LocalTime): Int {
        val end = schedule.endAt(periodEnd) ?: return 0
        return Duration.between(now, end).toMinutes().coerceAtLeast(0).toInt()
    }
}
