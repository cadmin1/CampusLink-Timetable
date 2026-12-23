package cn.campuslink.app.data.timetable

/**
 * 周次规则。
 *
 * 抽成独立模块是因为"这门课第 N 周上不上"这个问题会在**三个地方**被问到：
 * 导入时校验、手动编辑时查冲突、界面渲染时过滤。三处各写一遍必然漂移，
 * 而漂移的后果是"导入时说没冲突、界面上却重叠"这种无法解释的现象。
 *
 * CUSTOM 用**周次集合**而不是区间字符串（docs/02 FR-106 明确要求）：
 * 区间表达不了 `1,3,5-8` 这种真实存在的排课。
 */
object WeekRules {

    const val ALL = "ALL"
    const val ODD = "ODD"
    const val EVEN = "EVEN"
    const val CUSTOM = "CUSTOM"

    /** 学期最多按 30 周算 */
    const val MAX_WEEK = 30

    /** 该课程在第 `week` 周是否上课 */
    fun showsInWeek(pattern: String, weekNumbersCsv: String?, week: Int): Boolean =
        when (pattern) {
            ALL -> true
            ODD -> week % 2 == 1
            EVEN -> week % 2 == 0
            CUSTOM -> week in (parseNumbers(weekNumbersCsv) ?: emptyList())
            else -> true
        }

    /**
     * 展开成具体周次集合。
     *
     * 返回 `null` 表示**全周**（与任何非空集合都相交）。
     * 用 null 而不是 `1..30` 是为了让"全周"与"自定义 1-30 周"在语义上
     * 保持可区分——虽然判定结果一样，但未来如果学期周数可配，两者会分叉。
     */
    fun weekSet(pattern: String, weekNumbersCsv: String?): Set<Int>? = when (pattern) {
        ALL -> null
        ODD -> (1..MAX_WEEK).filter { it % 2 == 1 }.toSet()
        EVEN -> (1..MAX_WEEK).filter { it % 2 == 0 }.toSet()
        else -> parseNumbers(weekNumbersCsv)?.toSet()?.ifEmpty { null }
    }

    /** 两个周次集合是否有交集 */
    fun intersect(a: Set<Int>?, b: Set<Int>?): Boolean = when {
        a == null && b == null -> true
        a == null -> b!!.isNotEmpty()
        b == null -> a.isNotEmpty()
        else -> a.any { it in b }
    }

    fun intersects(
        patternA: String,
        numbersA: String?,
        patternB: String,
        numbersB: String?,
    ): Boolean = intersect(weekSet(patternA, numbersA), weekSet(patternB, numbersB))

    fun parseNumbers(csv: String?): List<Int>? =
        csv?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it in 1..MAX_WEEK }
            ?.distinct()
            ?.sorted()
            ?.takeIf { it.isNotEmpty() }

    fun toCsv(numbers: Collection<Int>?): String? =
        numbers?.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(",")

    /**
     * 周次的展示文案。
     * 连续区间写成 `1-16 周`，不连续写成 `1,3,5 周`——真实排课里两种都有。
     */
    fun label(pattern: String, weekNumbersCsv: String?): String? {
        when (pattern) {
            ALL -> return null
            ODD -> return "单周"
            EVEN -> return "双周"
        }
        val nums = parseNumbers(weekNumbersCsv) ?: return null
        if (nums.isEmpty()) return null
        return if (nums.size == 1) "第 ${nums.first()} 周" else "${compact(nums)} 周"
    }

    private fun compact(sorted: List<Int>): String {
        val parts = mutableListOf<String>()
        var start = sorted.first()
        var prev = start
        for (i in 1 until sorted.size) {
            val n = sorted[i]
            if (n == prev + 1) {
                prev = n
                continue
            }
            parts += if (start == prev) "$start" else "$start-$prev"
            start = n
            prev = n
        }
        parts += if (start == prev) "$start" else "$start-$prev"
        return parts.joinToString(",")
    }
}
