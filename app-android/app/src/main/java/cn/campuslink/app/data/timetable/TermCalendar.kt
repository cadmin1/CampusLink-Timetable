package cn.campuslink.app.data.timetable

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * 学期日历：周次 ↔ 日期的换算。
 *
 * 为什么必须有它：周视图回答"我周三上午有没有空"，但**调课与停课是按日期发生的**
 * （"下周三那节课改到周五"）。不知道第 N 周对应哪几天，就没法把一次性的调整
 * 落到具体课次上，也无法自动定位"当前是第几周"。
 *
 * 约定：学期第 1 周 = **包含开学日的那个自然周**（周一至周日）。
 * 这样"第 1 周周三"就是开学日当天或之后两天，符合国内教务的排法。
 *
 * 纯函数，无 Android 依赖，可在 JVM 单元测试里验证。
 */
object TermCalendar {

    private val ISO: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    /**
     * 解析开学日。
     *
     * 容忍常见写法：`2026-09-01`、`2026/9/1`、`2026.9.1`、`2026年9月1日`。
     *
     * 严格只认 ISO 的话，用户写了别的格式就会**静默**解析失败 ——
     * 表现是"我明明设了开学日，怎么还是不对到本周"，
     * 而界面上看不出任何异常。宁可多认几种写法。
     */
    fun parseDate(iso: String?): LocalDate? {
        val raw = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = raw
            .replace('年', '-').replace('月', '-').replace("日", "")
            .replace('/', '-').replace('.', '-')
            .trim('-')

        return runCatching { LocalDate.parse(normalized, ISO) }.getOrNull()
            ?: runCatching { LocalDate.parse(normalized) }.getOrNull()
            ?: runCatching {
                // 手工兜底：`2026-9-1` 这类补零后仍不合规的写法
                val parts = normalized.split('-').mapNotNull { it.trim().toIntOrNull() }
                if (parts.size >= 3) LocalDate.of(parts[0], parts[1], parts[2]) else null
            }.getOrNull()
    }

    fun toIso(date: LocalDate): String = date.format(ISO)

    /** 包含 `startDate` 的那个自然周的周一 */
    fun firstMonday(startDate: LocalDate): LocalDate =
        startDate.minusDays((startDate.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())

    /** 第 `week` 周、星期 `dayOfWeek`（1=周一）对应的日期 */
    fun dateOf(firstMonday: LocalDate, week: Int, dayOfWeek: Int): LocalDate =
        firstMonday.plusDays(((week - 1) * 7 + (dayOfWeek - 1)).toLong())

    /** `date` 落在第几周（可能 ≤0，表示开学前） */
    fun weekOf(firstMonday: LocalDate, date: LocalDate): Int =
        (ChronoUnit.DAYS.between(firstMonday, date) / 7).toInt() + 1

    /** 今天的周次，最小为 1 */
    fun currentWeek(firstMonday: LocalDate, today: LocalDate = LocalDate.now()): Int =
        weekOf(firstMonday, today).coerceAtLeast(1)

    /** 该周对应的周一 */
    fun mondayOfWeek(firstMonday: LocalDate, week: Int): LocalDate =
        firstMonday.plusDays(((week - 1) * 7).toLong())

    /** 该周的日期区间文案，如 `03-04 ~ 03-10` */
    fun weekRangeLabel(firstMonday: LocalDate, week: Int): String {
        val mon = mondayOfWeek(firstMonday, week)
        val sun = mon.plusDays(6)
        val fmt = DateTimeFormatter.ofPattern("MM-dd")
        return "${mon.format(fmt)} ~ ${sun.format(fmt)}"
    }

    /** 星期几的中文短标签 */
    fun dayLabel(dayOfWeek: Int): String =
        listOf("一", "二", "三", "四", "五", "六", "日").getOrElse(dayOfWeek - 1) { "?" }

    /**
     * 某天的"课程日"排序权重：周六周日排在最后。
     * 今日视图里优先展示工作日。
     */
    fun isWeekend(dayOfWeek: Int): Boolean = dayOfWeek >= 6
}
