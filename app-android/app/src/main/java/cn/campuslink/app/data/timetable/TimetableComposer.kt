package cn.campuslink.app.data.timetable

import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.local.LocalOverride
import java.time.LocalDate

/**
 * 某一天要渲染的一节课。
 *
 * 与 [LocalEntry] 的区别：条目是"每周三第 1-2 节"这样的**规则**，
 * 而块是"3 月 5 日周三第 1-2 节"这样的**某一次**。调课改的是后者。
 */
data class CourseBlock(
    val entry: LocalEntry,
    val dayOfWeek: Int,
    val periodStart: Int,
    val periodEnd: Int,
    val classroomRaw: String?,
    /** 这一次是被调课过的（界面要标出来） */
    val moved: Boolean,
    /** 对应的日期；没有开学日时为 null */
    val date: LocalDate?,
)

/**
 * 把"课程规则 + 单次调整"合成为"某一天实际要上什么"。
 *
 * **周视图与今日视图都走这里**，逐日调用。这不是为了省代码，而是为了保证
 * 两个视图永远一致 —— 各写一遍必然出现"周视图显示有课、今日视图说没课"
 * 这种用户无法理解也无法信任的矛盾。
 *
 * 纯函数，无 Android 依赖，可在 JVM 单元测试里验证。
 */
object TimetableComposer {

    /** 某一天实际要上的课，按节次排序 */
    fun blocksForDate(
        entries: List<LocalEntry>,
        overrides: List<LocalOverride>,
        date: LocalDate,
        firstMonday: LocalDate?,
    ): List<CourseBlock> {
        // 法定放假日：这天不上课，直接返回空。
        //
        // **不是删掉这些课**，只是不显示 —— 课还在，放假结束照常上。
        // 所以这里不能去改数据，只能在这里拦住。
        //
        // 调休上班日（周末但要上课）不在这里处理：它本来就是周末，
        // 而课表按星期过滤，用户若在周六排了课，那天自然会显示出来。
        if (Holidays.classesCancelled(date)) return emptyList()

        val dow = date.dayOfWeek.value

        // 没有开学日就无法把"第 N 周"映射到日期，也就无法定位某一次调整。
        // 此时退化为"按星期匹配、忽略调课"——课表仍然可用，只是少了调课层。
        if (firstMonday == null) {
            return entries.asSequence()
                .filter { it.deletedAt == null && it.dayOfWeek == dow }
                .map { it.block(dow, it.periodStart, it.periodEnd, it.classroomRaw, false, null) }
                .sortedBy { it.periodStart }
                .toList()
        }

        val week = TermCalendar.weekOf(firstMonday, date)
        if (week < 1) return emptyList()

        val out = mutableListOf<CourseBlock>()
        val byId = entries.associateBy { it.entryId }
        val overridesByEntry = overrides.groupBy { it.entryId }

        // 1) 原本就排在这一天的课（排除被调整掉的那一次）
        for (e in entries) {
            if (e.deletedAt != null) continue
            if (e.dayOfWeek != dow) continue
            if (!WeekRules.showsInWeek(e.weekPattern, e.weekNumbers, week)) continue

            val originalDate = TermCalendar.dateOf(firstMonday, week, e.dayOfWeek)
            val hit = overridesByEntry[e.entryId]
                ?.firstOrNull { it.date == TermCalendar.toIso(originalDate) }
            if (hit != null) continue // 这一次被调整了，交给下面处理

            out += e.block(dow, e.periodStart, e.periodEnd, e.classroomRaw, false, originalDate)
        }

        // 2) 被调进这一天的课
        for (ov in overrides) {
            if (ov.cancelled) continue
            val newDow = ov.dayOfWeek ?: continue
            if (newDow != dow) continue

            val originalDate = TermCalendar.parseDate(ov.date) ?: continue
            val originalWeek = TermCalendar.weekOf(firstMonday, originalDate)
            // 调课只在**原课次所在的同一周内**生效：跨周调课会让两边的
            // 周次过滤都算不准，而且现实中极少发生
            if (originalWeek != week) continue

            val e = byId[ov.entryId] ?: continue
            if (!WeekRules.showsInWeek(e.weekPattern, e.weekNumbers, week)) continue

            out += e.block(
                dayOfWeek = newDow,
                periodStart = ov.periodStart ?: e.periodStart,
                periodEnd = ov.periodEnd ?: e.periodEnd,
                classroom = ov.classroomRaw ?: e.classroomRaw,
                moved = true,
                date = date,
            )
        }

        return out.sortedBy { it.periodStart }
    }

    /** 某一周逐日的课（周视图用） */
    fun blocksForWeek(
        entries: List<LocalEntry>,
        overrides: List<LocalOverride>,
        week: Int,
        firstMonday: LocalDate?,
        dayCount: Int = 7,
    ): Map<Int, List<CourseBlock>> {
        if (firstMonday == null) {
            // 没有开学日：按星期过滤，忽略调课。
            // 同样要跳过法定放假日 —— 但这一天算不出具体日期，
            // 只能退化为"不判断放假"（周次本身也算不出来，前后一致）
            return (1..dayCount).associateWith { dow ->
                entries.asSequence()
                    .filter { it.deletedAt == null && it.dayOfWeek == dow }
                    .filter { WeekRules.showsInWeek(it.weekPattern, it.weekNumbers, week) }
                    .map { it.block(dow, it.periodStart, it.periodEnd, it.classroomRaw, false, null) }
                    .sortedBy { it.periodStart }
                    .toList()
            }
        }
        return (1..dayCount).associateWith { dow ->
            blocksForDate(
                entries = entries,
                overrides = overrides,
                date = TermCalendar.dateOf(firstMonday, week, dow),
                firstMonday = firstMonday,
            )
        }
    }

    /**
     * 某一周里有课的、但被法定假日冲掉的日期。
     *
     * 用于提示"这周有几天放假，几门课需要调" —— 放假本身是好事，
     * 但**课不会自己补上**，用户得知道要去找老师调课。
     */
    fun cancelledDaysInWeek(
        entries: List<LocalEntry>,
        week: Int,
        firstMonday: LocalDate?,
        dayCount: Int = 7,
    ): List<Pair<LocalDate, String>> {
        if (firstMonday == null) return emptyList()
        val out = mutableListOf<Pair<LocalDate, String>>()
        for (dow in 1..dayCount) {
            val date = TermCalendar.dateOf(firstMonday, week, dow)
            val holiday = Holidays.on(date) ?: continue
            // 只提示"本来有课"的那些天，没课的日子放假不算损失
            val hasClass = entries.any {
                it.deletedAt == null &&
                    it.dayOfWeek == dow &&
                    WeekRules.showsInWeek(it.weekPattern, it.weekNumbers, week)
            }
            if (hasClass) out += date to holiday.name
        }
        return out
    }

    /** 某门课在给定日期的那一次是否被调整过（详情页用） */
    fun overrideFor(
        entryId: String,
        overrides: List<LocalOverride>,
        date: LocalDate,
    ): LocalOverride? =
        overrides.firstOrNull {
            it.entryId == entryId && it.date == TermCalendar.toIso(date)
        }

    private fun LocalEntry.block(
        dayOfWeek: Int,
        periodStart: Int,
        periodEnd: Int,
        classroom: String?,
        moved: Boolean,
        date: LocalDate?,
    ) = CourseBlock(
        entry = this,
        dayOfWeek = dayOfWeek,
        periodStart = periodStart,
        periodEnd = periodEnd,
        classroomRaw = classroom,
        moved = moved,
        date = date,
    )
}
