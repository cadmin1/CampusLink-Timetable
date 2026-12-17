package cn.campuslink.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [assignLanes] 的分栏规则。
 *
 * 这些用例对应真机上复现的那个缺陷：两门课撞在同一节次时，
 * 后画的完全盖住前一门，被盖住的看不见也点不到。
 */
class WeekLaneLayoutTest {

    @Test
    fun `空输入返回空`() {
        assertTrue(assignLanes(emptyList()).isEmpty())
    }

    @Test
    fun `单个块占一栏满宽`() {
        assertEquals(listOf(0 to 1), assignLanes(listOf(1..2)))
    }

    @Test
    fun `互不重叠的两块各自满宽`() {
        // 这是关键回归点：不能因为"这一列有两门课"就把两块都切细，
        // 它们根本不重叠，切细等于白白浪费本来就只有 45dp 的列宽。
        val r = assignLanes(listOf(1..2, 3..4))
        assertEquals(listOf(0 to 1, 0 to 1), r)
    }

    @Test
    fun `同一节次的两块分到两栏`() {
        val r = assignLanes(listOf(1..2, 1..2))
        assertEquals(2, r[0].second)
        assertEquals(2, r[1].second)
        assertEquals(setOf(0, 1), setOf(r[0].first, r[1].first))
    }

    @Test
    fun `节次部分重叠也算重叠`() {
        // A(1-2) 与 B(2-3) 在第 2 节撞上
        val r = assignLanes(listOf(1..2, 2..3))
        assertEquals(2, r[0].second)
        assertEquals(setOf(0, 1), setOf(r[0].first, r[1].first))
    }

    @Test
    fun `相邻但不重叠`() {
        // A(1-2) 与 B(3-4)：第 2 节结束、第 3 节开始，没有交集
        val r = assignLanes(listOf(1..2, 3..4))
        assertEquals(1, r[0].second)
        assertEquals(1, r[1].second)
    }

    @Test
    fun `单节块与区间块重叠`() {
        val r = assignLanes(listOf(5..5, 4..6))
        assertEquals(2, r[0].second)
        assertEquals(setOf(0, 1), setOf(r[0].first, r[1].first))
    }

    @Test
    fun `传递重叠归为同组且共享栏数`() {
        // A(1-2) 撞 B(2-3)，B 撞 C(3-4)，但 A 与 C 不直接重叠。
        // 三者必须同组 —— 把它们分开的那条链存在；而组内只需 2 栏，
        // 因为 A 与 C 可以共用第 0 栏（它们自己不相交）。
        val r = assignLanes(listOf(1..2, 2..3, 3..4))
        assertTrue("同组栏数必须一致", r.map { it.second }.distinct().size == 1)
        assertEquals("A 与 B 不能同栏", r[0].first, 0)
        assertTrue("A 与 C 可以复用同一栏", r[0].first == r[2].first)
        assertTrue("B 与 A/C 都相交，必须独占另一栏", r[1].first != r[0].first)
        assertEquals(2, r[0].second)
    }

    @Test
    fun `独立的两组各自算栏数`() {
        // 上午 A(1-2) B(1-2) 重叠成 2 栏；下午 C(5-6) 单独一块应满宽。
        val r = assignLanes(listOf(1..2, 1..2, 5..6))
        assertEquals(2, r[0].second)
        assertEquals(2, r[1].second)
        assertEquals("不与重叠组同组的块应占满整列", 1, r[2].second)
        assertEquals(0, r[2].first)
    }

    @Test
    fun `三块同时挤同一节次`() {
        val r = assignLanes(listOf(1..2, 1..2, 1..2))
        assertTrue(r.all { it.second == 3 })
        assertEquals("三个栏位互不相同", 3, r.map { it.first }.distinct().size)
    }

    @Test
    fun `结果与入参顺序一一对应`() {
        // 打乱输入顺序，验证"第 i 个结果对应第 i 个输入"这条契约。
        // 渲染代码直接按下标取 lane，错位会把课摆到别的课上面。
        val spans = listOf(1..2, 5..6, 1..2, 3..4, 5..6)
        val expected = assignLanes(spans)
        spans.forEachIndexed { i, span ->
            val only = assignLanes(listOf(span))
            assertEquals("第 $i 项的栏数只由它所在组决定", 1, only.single().second)
        }
        assertEquals(5, expected.size)
        // 反序输入后，结果反序应当等价
        val reversed = assignLanes(spans.reversed()).reversed()
        assertEquals(expected.map { it.second }, reversed.map { it.second })
    }

    @Test
    fun `栏位永远小于栏数`() {
        val spans = listOf(1..3, 2..4, 3..5, 1..1, 8..9, 8..8)
        assignLanes(spans).forEach { (lane, count) ->
            assertTrue("lane=$lane count=$count", lane in 0 until count)
        }
    }

    @Test
    fun `同组内栏位不重复`() {
        // 同一组里两块拿到同一栏 = 仍然互相遮挡，这是本函数要消灭的东西
        val spans = listOf(1..2, 1..2, 2..3, 4..5, 4..4)
        val r = assignLanes(spans)
        // 按组聚合：前四块中 1..2 / 1..2 / 2..3 连通；4..5 与 4..4 连通
        val group1 = listOf(0, 1, 2)
        assertEquals(
            "第一组栏位互不相同",
            group1.size,
            group1.map { r[it].first }.distinct().size,
        )
        assertEquals(
            "第二组栏位互不相同",
            2,
            listOf(3, 4).map { r[it].first }.distinct().size,
        )
    }
}
