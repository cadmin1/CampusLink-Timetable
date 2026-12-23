package cn.campuslink.app.data.timetable

import cn.campuslink.app.data.local.LocalEntry

/** 冲突类型 */
enum class ConflictKind {
    /** 同一天 + 节次重叠 + 周次有交集 */
    TIME,

    /** 同一天、同教室、周次有交集（时段可以不重叠，属软提示） */
    ROOM,
}

/**
 * 待检查的课程时段。
 *
 * 独立于 `LocalEntry` 是因为**导入的行还不是条目**（没写库、没有 entryId），
 * 但它同样需要参与冲突检查。用同一套判定逻辑，才不会出现
 * "导入时说没冲突、手动添加时又说有冲突"这种自相矛盾。
 */
data class CourseSlot(
    val termId: String,
    val courseName: String,
    val dayOfWeek: Int,
    val periodStart: Int,
    val periodEnd: Int,
    val weekPattern: String,
    val weekNumbers: String?,
    val classroomRaw: String?,
    /** 与自身比较时用来排除自己 */
    val entryId: String? = null,
)

fun LocalEntry.toSlot(): CourseSlot = CourseSlot(
    termId = termId,
    courseName = courseName,
    dayOfWeek = dayOfWeek,
    periodStart = periodStart,
    periodEnd = periodEnd,
    weekPattern = weekPattern,
    weekNumbers = weekNumbers,
    classroomRaw = classroomRaw,
    entryId = entryId,
)

data class ConflictHit(
    val kind: ConflictKind,
    val other: CourseSlot,
) {
    val message: String
        get() = when (kind) {
            ConflictKind.TIME ->
                "与《${other.courseName}》时间重叠" +
                    "（周${TermCalendar.dayLabel(other.dayOfWeek)} " +
                    "第 ${other.periodStart}-${other.periodEnd} 节）"
            ConflictKind.ROOM ->
                "与《${other.courseName}》在同一间教室（${other.classroomRaw}）"
        }
}

/**
 * 课程冲突判定。
 *
 * 两条硬规则：
 *  1. **周次必须有交集**。单周课与双周课排在同一时段**不算**冲突 ——
 *     漏掉这条会把正常课表报出一堆假冲突，用户从此不看警告，
 *     等于冲突提示失效。
 *  2. **只提示、不阻断**（docs/02 FR-108）。排课本就有大量"看起来冲突但实际
 *     没问题"的情况（临时借用、教师轮换），工具没有资格替用户下结论。
 *
 * 教室冲突单独成一类：同教室同时段必然是硬冲突；但时段不重叠却同教室
 * 只是**软提示**（可能是同一门课的两段，也可能只是登记习惯）。
 */
object CourseConflict {

    fun find(target: LocalEntry, others: List<LocalEntry>): List<ConflictHit> =
        find(target.toSlot(), others.map { it.toSlot() })

    /**
     * 保持 [LocalEntry] 入参的重载：调用方（导入、手动保存）传的是数据库条目，
     * 这里负责过滤掉已删除的 —— [CourseSlot] 没有 `deletedAt`，槽位版自己看不到这条信息。
     */
    @JvmName("findAgainstEntries")
    fun find(target: CourseSlot, others: List<LocalEntry>): List<ConflictHit> =
        find(
            target,
            others.filter { it.deletedAt == null }.map { it.toSlot() },
        )

    /**
     * 槽位对槽位的判定。
     *
     * 调课（单次课次覆盖）没有"应用 override 之后的 LocalEntry"可传 ——
     * 那门课实际所在的星期/节次与它自己的 `dayOfWeek/periodStart` 已经不一致了，
     * 直接传原始条目会**把要检测的那门课自己过滤掉**（下面的 dayOfWeek 相等判定）。
     * 所以比对双方都收敛成 [CourseSlot]。
     */
    fun find(target: CourseSlot, others: List<CourseSlot>): List<ConflictHit> {
        val out = mutableListOf<ConflictHit>()

        for (o in others) {
            if (target.entryId != null && o.entryId == target.entryId) continue
            if (o.termId != target.termId) continue
            if (o.dayOfWeek != target.dayOfWeek) continue
            if (!WeekRules.intersects(
                    target.weekPattern, target.weekNumbers,
                    o.weekPattern, o.weekNumbers,
                )
            ) {
                continue
            }

            val timeOverlap =
                target.periodStart <= o.periodEnd && target.periodEnd >= o.periodStart
            if (timeOverlap) {
                out += ConflictHit(ConflictKind.TIME, o)
                continue
            }

            if (sameRoom(target.classroomRaw, o.classroomRaw)) {
                out += ConflictHit(ConflictKind.ROOM, o)
            }
        }

        return out
    }

    fun hasConflict(target: LocalEntry, others: List<LocalEntry>): Boolean =
        find(target, others).isNotEmpty()

    /** 同教室判定要忽略大小写、空格与全角差异 —— "教三 201" 与 "教三201" 是同一间 */
    private fun sameRoom(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        return normalizeRoom(a) == normalizeRoom(b)
    }

    private fun normalizeRoom(raw: String): String =
        raw.lowercase()
            .replace(" ", "")
            .replace("\u00A0", "")
            .replace("（", "(")
            .replace("）", ")")
}
