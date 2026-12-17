package cn.campuslink.app.data.timetable

import java.time.LocalDate

/**
 * 法定节假日的一天。
 *
 * [isMakeupWorkday] 为 true 表示**调休上班日** —— 它通常是周末，
 * 但要照常上课。这两类日期必须分开，因为它们在课表上的表现完全相反：
 * 放假日不显示课，调休日要显示课。
 */
data class Holiday(
    val date: LocalDate,
    val name: String,
    val isMakeupWorkday: Boolean = false,
)

/**
 * 法定节假日。
 *
 * ## 数据来源
 *
 * 《国务院办公厅关于 2026 年部分节假日安排的通知》
 * （国办发明电〔2025〕7 号，2025-11-04 发布）。
 *
 * **放假日期必须准确**：写错一天，学生要么白跑一趟教室，要么漏掉一节课。
 * 所以这份数据是照官方通知逐条录入的，没有做任何"大致是这几天"的推断。
 *
 * ## 每年要更新
 *
 * 国务院一般在**前一年 11 月**发布次年安排。新的一年到来前需要把
 * [ALL] 换成新的通知内容 —— 数据里没有的年份不会报错，只是不做放假标记
 * （退化成普通周），这是可接受的降级：宁可少提醒，也不能标错。
 *
 * 各校的校历假期（运动会、寒暑假）不在国务院通知范围内，
 * 那部分靠用户自己判断，App 不做假设。
 */
object Holidays {

    /** 一天的放假/调休记录 */
    private val ALL: List<Holiday> = buildList {
        // 元旦：1月1日(周四)至3日(周六)，1月4日(周日)上班
        addRange("元旦", "2026-01-01", "2026-01-03")
        add(Holiday(LocalDate.parse("2026-01-04"), "元旦调休", isMakeupWorkday = true))

        // 春节：2月15日(周日)至23日(周一)，2月14日(周六)、2月28日(周六)上班
        addRange("春节", "2026-02-15", "2026-02-23")
        add(Holiday(LocalDate.parse("2026-02-14"), "春节调休", isMakeupWorkday = true))
        add(Holiday(LocalDate.parse("2026-02-28"), "春节调休", isMakeupWorkday = true))

        // 清明节：4月4日(周六)至6日(周一)，无调休
        addRange("清明节", "2026-04-04", "2026-04-06")

        // 劳动节：5月1日(周五)至5日(周二)，5月9日(周六)上班
        addRange("劳动节", "2026-05-01", "2026-05-05")
        add(Holiday(LocalDate.parse("2026-05-09"), "劳动节调休", isMakeupWorkday = true))

        // 端午节：6月19日(周五)至21日(周日)，无调休
        addRange("端午节", "2026-06-19", "2026-06-21")

        // 中秋节：9月25日(周五)至27日(周日)，无调休
        addRange("中秋节", "2026-09-25", "2026-09-27")

        // 国庆节：10月1日(周四)至7日(周三)，9月20日(周日)、10月10日(周六)上班
        addRange("国庆节", "2026-10-01", "2026-10-07")
        add(Holiday(LocalDate.parse("2026-09-20"), "国庆调休", isMakeupWorkday = true))
        add(Holiday(LocalDate.parse("2026-10-10"), "国庆调休", isMakeupWorkday = true))
    }.sortedBy { it.date }

    private fun MutableList<Holiday>.addRange(name: String, from: String, to: String) {
        val start = LocalDate.parse(from)
        val end = LocalDate.parse(to)
        var d = start
        while (!d.isAfter(end)) {
            add(Holiday(d, name))
            d = d.plusDays(1)
        }
    }

    /** 这一天是放假日吗（含调休上班日之外的法定假期） */
    fun on(date: LocalDate): Holiday? =
        ALL.firstOrNull { it.date == date && !it.isMakeupWorkday }

    /** 这一天是调休上班日吗（周末但要上课） */
    fun makeupOn(date: LocalDate): Holiday? =
        ALL.firstOrNull { it.date == date && it.isMakeupWorkday }

    /**
     * 这一天要不要上课。
     *
     * - 放假日 → 不上课（**即使这天是周一到周五**）
     * - 调休上班日 → 要上课（**即使这天是周末**）
     * - 其他 → 按星期判断，交给调用方
     */
    fun classesCancelled(date: LocalDate): Boolean = on(date) != null

    /** 某个日期区间内的放假日（不含调休），用于提示"这周要调课" */
    fun holidaysIn(from: LocalDate, to: LocalDate): List<Holiday> =
        ALL.filter { !it.isMakeupWorkday && !it.date.isBefore(from) && !it.date.isAfter(to) }

    /** 数据覆盖的最早/最晚日期，便于判断"这份数据还能用吗" */
    val coveredFrom: LocalDate get() = ALL.firstOrNull()?.date ?: LocalDate.MIN
    val coveredTo: LocalDate get() = ALL.lastOrNull()?.date ?: LocalDate.MAX

    /** 数据是否覆盖这一年 */
    fun covers(year: Int): Boolean =
        ALL.any { it.date.year == year }
}
