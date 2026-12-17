package cn.campuslink.app.ui.screens

/**
 * 周视图里**同一天内重叠课程块**的分栏计算。
 *
 * ## 为什么需要它
 *
 * 之前网格与时间轴两种画法都把每一天的块摆在同一个 x 上
 * （`offset(x = timeColWidth + colWidth * (d - 1))` + `width(colWidth)`），
 * 于是两门课撞在同一节次时，后画的那个**完全盖住**前一个 ——
 * 被盖住的课既看不见也点不到。
 *
 * 真机实测复现过：把"大学体育"从周三调到周一 1-2 节（那里本来有"毛概"），
 * 毛概直接从网格上消失，点那个格子打开的是大学体育。数据库里两门课都在、
 * 都没被删，所以这是纯渲染缺陷。真实课表里"同一节次两门课"很常见
 * （调课之后尤其常见），用户会以为自己把课弄丢了。
 *
 * ## 分组而不是整列切细
 *
 * 分栏只在**互相重叠的那一组**内部进行，不相关的块仍占满整列。
 * 如果按"这一列最多几门重叠"统一切细，一门课都没有的普通时段也会跟着变窄 ——
 * 而列宽本来就只有 45dp 上下（360dp 的屏排 7 天），白白浪费。
 *
 * 组按**传递重叠**划分：A(1-2) 与 B(2-3) 重叠、B 与 C(3-4) 重叠，
 * 那么 A/B/C 同组，即使 A 与 C 不直接重叠。这是对的 —— 把它们分开的
 * 那条链存在，三个就得在三个不同的栏里才不撞。
 *
 * 纯函数、只收/返 Int，不引 Compose 类型，所以能直接跑 JVM 单元测试
 * （本项目没有 Robolectric，UI 层代码测不了）。
 */

/**
 * 给同一天内的课程块分配栏位。
 *
 * @param spans 每个块的节次区间（**闭区间**，如 `1..2` 表示第 1-2 节），
 *              顺序与调用方渲染顺序一致。
 * @return 与入参**一一对应**的 `(laneIndex, laneCount)`。
 *         `laneIndex` 从 0 开始；`laneCount` 是该块所在重叠组的栏数。
 *         空输入返回空列表。
 */
internal fun assignLanes(spans: List<IntRange>): List<Pair<Int, Int>> {
    val n = spans.size
    if (n == 0) return emptyList()

    // 结果按入参下标写回，所以内部怎么排序都不影响对齐。
    val laneOf = IntArray(n)
    val countOf = IntArray(n)

    // 按起点排序后线性扫描分组：当前组的"最远结束"决定下一个块
    // 是否还落在同一组里（区间连通分量的标准做法）。
    val order = (0 until n).sortedBy { spans[it].first }
    var i = 0
    while (i < n) {
        val groupStart = i
        var groupEnd = spans[order[i]].last
        var j = i + 1
        while (j < n && spans[order[j]].first <= groupEnd) {
            groupEnd = maxOf(groupEnd, spans[order[j]].last)
            j++
        }
        layoutGroup(spans, order, groupStart, j, laneOf, countOf)
        i = j
    }

    return (0 until n).map { laneOf[it] to countOf[it] }
}

/**
 * 组内贪心着色：按起点顺序，把每个块放进**第一个已经空出来**的栏
 * （该栏上一个块的结束节次 < 本块开始节次）。
 *
 * 贪心在"按起点排序"的前提下得到的栏数等于最大重叠数 —— 区间图上这是最优的，
 * 不需要真的去做图着色。
 */
private fun layoutGroup(
    spans: List<IntRange>,
    order: List<Int>,
    from: Int,
    until: Int,
    laneOf: IntArray,
    countOf: IntArray,
) {
    // 每栏记"当前占到的结束节次"；新块要能接上就必须从它之后开始
    val laneEnd = mutableListOf<Int>()
    for (k in from until until) {
        val idx = order[k]
        val span = spans[idx]
        var lane = laneEnd.indexOfFirst { it < span.first }
        if (lane < 0) {
            lane = laneEnd.size
            laneEnd += span.last
        } else {
            laneEnd[lane] = maxOf(laneEnd[lane], span.last)
        }
        laneOf[idx] = lane
    }
    val lanes = laneEnd.size
    for (k in from until until) countOf[order[k]] = lanes
}
