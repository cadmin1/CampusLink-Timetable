package cn.campuslink.app.ui.screens

import cn.campuslink.app.data.local.LocalTodo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 待办分组的规则。
 *
 * 分组写错了界面上**不会报错** —— 待办只是跑到别的组里去了，
 * 而用户看到的是"我那条待办不见了"。所以这些边界必须测。
 */
class TodoGroupTest {

    private val today: LocalDate = LocalDate.of(2026, 11, 6) // 周五

    private fun todo(id: String, due: String?): LocalTodo = LocalTodo(
        todoId = id,
        title = id,
        detail = null,
        dueDate = due,
        dueTime = null,
        priority = 0,
        done = false,
        doneAt = null,
        courseName = null,
        remindMinutes = null,
        termId = null,
        createdAt = 0,
        updatedAt = 0,
    )

    private fun groupOf(id: String, due: String?): String? =
        groupTodos(listOf(todo(id, due)), today).firstOrNull()?.first

    @Test
    fun `今天和明天各归各`() {
        assertEquals("今天", groupOf("A", "2026-11-06"))
        assertEquals("明天", groupOf("B", "2026-11-07"))
    }

    @Test
    fun `本周以周日收尾`() {
        // 今天是周五（11-06），本周日是 11-08
        assertEquals("本周", groupOf("C", "2026-11-08"))
        // 下周一就不是本周了
        assertEquals("以后", groupOf("D", "2026-11-09"))
    }

    @Test
    fun `过期单独一组`() {
        // 过期必须单独成组：混在"今天"里会让人以为还来得及
        assertEquals("已过期", groupOf("E", "2026-11-05"))
        assertEquals("已过期", groupOf("F", "2026-10-01"))
    }

    @Test
    fun `不限期`() {
        assertEquals("不限期", groupOf("G", null))
    }

    @Test
    fun `空组不出现`() {
        // 组标题出现一个"0"比不出现更让人以为漏了东西
        val groups = groupTodos(listOf(todo("A", "2026-11-06")), today)
        assertEquals(1, groups.size)
        assertEquals("今天", groups[0].first)
        assertTrue(groups.none { it.second.isEmpty() })
    }

    @Test
    fun `全部待办都落进某一组，不会丢`() {
        val todos = listOf(
            todo("today", "2026-11-06"),
            todo("tmr", "2026-11-07"),
            todo("week", "2026-11-08"),
            todo("later", "2026-11-20"),
            todo("past", "2026-11-01"),
            todo("none", null),
        )
        val grouped = groupTodos(todos, today).flatMap { it.second }.map { it.todoId }
        assertEquals(todos.size, grouped.size)
        assertEquals(todos.map { it.todoId }.toSet(), grouped.toSet())
    }

    @Test
    fun `认不出的日期不会被丢掉`() {
        // 脏数据（"下周三"之类）不能让它从列表里消失 ——
        // 该归到"不限期"那一组，至少用户还看得见它
        val groups = groupTodos(listOf(todo("X", "下周三")), today)
        assertEquals(1, groups.size)
        assertEquals("不限期", groups[0].first)
    }

    @Test
    fun `带时间的日期也能正确分组`() {
        // dueDate 存成 "2026-11-06T00:00" 时，字符串相等会失配，
        // 那条待办就会从列表里消失 —— 所以今天/明天也必须走 dateOf
        assertEquals("今天", groupOf("Y", "2026-11-06T00:00"))
        assertEquals("明天", groupOf("Z", "2026-11-07T23:59"))
    }
}
