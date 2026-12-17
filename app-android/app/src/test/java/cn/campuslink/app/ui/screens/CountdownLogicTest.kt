package cn.campuslink.app.ui.screens

import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.ui.TaskUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

/**
 * 倒计时的取值规则。
 *
 * 这段逻辑决定"用户第一眼看到的是哪一件事" —— 选错了不是报错，
 * 是让用户以为快没交的那份作业不是它。所以边界必须钉死。
 */
class CountdownLogicTest {

    // 固定"现在"：2026-10-14 是周三
    private val now: LocalDateTime = LocalDateTime.of(2026, 10, 14, 10, 0)

    private fun task(
        id: String,
        kind: String = ChaoxingTask.KIND_HOMEWORK,
        deadline: String? = null,
        course: String = "高等数学",
        title: String = "作业一",
    ) = TaskUi(
        taskId = id,
        title = title,
        courseName = course,
        kind = kind,
        statusRaw = "未交",
        pending = true,
        deadline = deadline,
        deadlineRaw = null,
        detailUrl = null,
    )

    // ------------------------------------------------------ nextHomeworkCountdown

    @Test
    fun `没有作业时没有倒计时`() {
        assertNull(nextHomeworkCountdown(emptyList(), now))
        // 全是考试：用户要的是**作业**倒计时，考试不算
        assertNull(
            nextHomeworkCountdown(
                listOf(task("e1", ChaoxingTask.KIND_EXAM, "2026-10-16T23:59")),
                now,
            ),
        )
    }

    @Test
    fun `没有截止时间的作业不参与倒计时`() {
        // deadline 认不出来 -> 不参与。倒计时是"还剩多久"，
        // 没有截止时间的作业说不了"还剩多久"
        assertNull(nextHomeworkCountdown(listOf(task("a", deadline = null)), now))
        assertNull(
            nextHomeworkCountdown(listOf(task("a", deadline = "待定")), now),
        )
    }

    @Test
    fun `取最近的未来作业`() {
        val hc = nextHomeworkCountdown(
            listOf(
                task("far", deadline = "2026-10-30T23:59"),
                task("near", deadline = "2026-10-15T23:59", course = "线性代数", title = "习题 3"),
                task("mid", deadline = "2026-10-20T23:59"),
            ),
            now,
        )
        assertEquals("near", hc?.taskId)
        assertEquals("线性代数", hc?.courseName)
        assertEquals("习题 3", hc?.title)
        assertEquals(LocalDateTime.of(2026, 10, 15, 23, 59), hc?.deadline)
    }

    @Test
    fun `已逾期的作业不会盖住未来的作业`() {
        // 逾期的在最上面 —— 用户打开页面第一眼看到的应该是
        // "我接下来要做什么"，不是"我完蛋了"。
        val hc = nextHomeworkCountdown(
            listOf(
                task("late", deadline = "2026-10-10T23:59"),
                task("soon", deadline = "2026-10-15T23:59"),
            ),
            now,
        )
        assertEquals("soon", hc?.taskId)
    }

    @Test
    fun `全都逾期时取逾期最少的`() {
        // 退而求其次：最新的一条。此时显示"已逾期"是对的
        val hc = nextHomeworkCountdown(
            listOf(
                task("older", deadline = "2026-10-01T23:59"),
                task("latest", deadline = "2026-10-13T23:59"),
            ),
            now,
        )
        assertEquals("latest", hc?.taskId)
    }

    // ------------------------------------------------------------ remainingUntil

    @Test
    fun `还剩多久按天小时分钟分档`() {
        val d = LocalDateTime.of(2026, 10, 20, 10, 0)
        val r = remainingUntil(d, now)
        assertEquals(6L, r.value)
        assertEquals("天", r.unit)
        assertEquals(false, r.overdue)
    }

    @Test
    fun `不到一天按小时`() {
        val r = remainingUntil(LocalDateTime.of(2026, 10, 14, 22, 0), now)
        assertEquals(12L, r.value)
        assertEquals("小时", r.unit)
    }

    @Test
    fun `不到一小时按分钟`() {
        val r = remainingUntil(LocalDateTime.of(2026, 10, 14, 10, 40), now)
        assertEquals(40L, r.value)
        assertEquals("分钟", r.unit)
    }

    @Test
    fun `逾期按天或小时`() {
        // 隔天逾期
        val r1 = remainingUntil(LocalDateTime.of(2026, 10, 12, 10, 0), now)
        assertEquals(2L, r1.value)
        assertEquals("天", r1.unit)
        assertEquals(true, r1.overdue)

        // 同一天内逾期：说"逾期 2 天"会把今天早上的事说成前天的事
        val r2 = remainingUntil(LocalDateTime.of(2026, 10, 14, 8, 0), now)
        assertEquals(2L, r2.value)
        assertEquals("小时", r2.unit)
        assertEquals(true, r2.overdue)
    }

    @Test
    fun `带余量的天数不会被截断成整数天`() {
        // 4 天 11 小时：只报"4 天"会让人觉得还剩不到 5 天，
        // 和日历上数出来的 5 天对不上 —— 这就是"剩余天数不准确"
        val r = remainingUntil(LocalDateTime.of(2026, 10, 18, 21, 30), now)
        assertEquals(4L, r.value)
        assertEquals("天", r.unit)
        assertEquals("11 小时 30 分", r.detail)
    }

    @Test
    fun `天数为整数时没有余量`() {
        val r = remainingUntil(LocalDateTime.of(2026, 10, 20, 10, 0), now)
        assertEquals("", r.detail)
    }

    @Test
    fun `小时档也带分钟余量`() {
        val r = remainingUntil(LocalDateTime.of(2026, 10, 14, 17, 45), now)
        assertEquals(7L, r.value)
        assertEquals("小时", r.unit)
        assertEquals("45 分", r.detail)
    }

    @Test
    fun `刚过期几分钟不会说成逾期一天`() {
        // 昨天 23:00 截止，今天 00:10 看：真实差 70 分钟。
        // 旧实现按"日期相减"会说"已逾期 1 天"
        val r = remainingUntil(
            LocalDateTime.of(2026, 10, 13, 23, 0),
            LocalDateTime.of(2026, 10, 14, 0, 10),
        )
        assertEquals(1L, r.value)
        assertEquals("小时", r.unit)
        assertEquals(true, r.overdue)
        assertEquals("10 分", r.detail)
    }

    @Test
    fun `即将到期时说不到一分钟`() {
        val r = remainingUntil(LocalDateTime.of(2026, 10, 14, 10, 0, 30), now)
        assertEquals(0L, r.value)
        assertEquals("不到 1 分钟", r.detail)
    }

    // ------------------------------------------------------- formatCountdownFull

    @Test
    fun `截止时刻显示正确的星期`() {
        // 2026-11-14 是周六。这里原来写死了"周一"，不管哪天都显示周一
        assertEquals(
            "11月14日 周六 23:00",
            formatCountdownFull(LocalDateTime.of(2026, 11, 14, 23, 0)),
        )
        assertEquals(
            "11月9日 周一 08:30",
            formatCountdownFull(LocalDateTime.of(2026, 11, 9, 8, 30)),
        )
    }
}
