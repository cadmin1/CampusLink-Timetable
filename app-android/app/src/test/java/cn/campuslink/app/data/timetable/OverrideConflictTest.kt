package cn.campuslink.app.data.timetable

import cn.campuslink.app.data.local.LocalEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 调课路径的冲突判定。
 *
 * 对应真机缺陷：把一门课调到已经有课的节次，全程没有任何提示 ——
 * 因为 `saveOverride` 直接落库，从来没查过冲突；而"新增/编辑课程"那条
 * 路径是会提示的。同一件事两条路径结论不同，用户没法理解。
 *
 * ## 这里的核心陷阱
 *
 * [CourseConflict.find] 用 `dayOfWeek` 相等做前置过滤。而被调课的那门课
 * **原始星期和它实际所在的星期已经不一样了**（周三的课被调到周一）。
 * 所以比对集必须是"应用 override 之后的有效课表"，拿数据库原始条目去比，
 * 要抓的那门课会被过滤掉 —— 恰好漏掉全部该报的冲突。
 */
class OverrideConflictTest {

    private fun entry(
        id: String,
        name: String,
        dow: Int,
        start: Int,
        end: Int,
        weeks: String = "1-16",
        pattern: String = "ALL",
        room: String? = null,
        deletedAt: Long? = null,
    ) = LocalEntry(
        entryId = id,
        termId = "T1",
        courseCode = "C-$id",
        courseName = name,
        teachingClassCode = null,
        teacherName = null,
        dayOfWeek = dow,
        periodStart = start,
        periodEnd = end,
        startTime = null,
        endTime = null,
        weekPattern = pattern,
        weekNumbers = weeks,
        classroomRaw = room,
        note = null,
        color = null,
        source = "MANUAL",
        serverVersion = 0,
        syncState = "LOCAL_ONLY",
        updatedAt = 0,
        deletedAt = deletedAt,
    )

    private fun slot(
        id: String?,
        name: String,
        dow: Int,
        start: Int,
        end: Int,
        room: String? = null,
    ) = CourseSlot(
        termId = "T1",
        courseName = name,
        dayOfWeek = dow,
        periodStart = start,
        periodEnd = end,
        weekPattern = "ALL",
        weekNumbers = "1-16",
        classroomRaw = room,
        entryId = id,
    )

    @Test
    fun `调到已被占用的节次会报时间冲突`() {
        val target = slot("E2", "大学体育", dow = 1, start = 1, end = 2)
        val others = listOf(slot("E1", "毛概", dow = 1, start = 1, end = 2))
        val hits = CourseConflict.find(target, others)
        assertEquals(1, hits.size)
        assertEquals(ConflictKind.TIME, hits[0].kind)
        assertEquals("毛概", hits[0].other.courseName)
    }

    @Test
    fun `原始星期不同但调课后同格 必须报冲突`() {
        // 这就是原始 LocalEntry 比对会漏掉的场景：
        // 目标课自己原始 dow=3（周三），被调到 dow=1（周一）；
        // 对手课原始就在周一。用原始条目比，目标会被 dow 过滤掉。
        val raw = listOf(
            entry("E2", "大学体育", dow = 3, start = 7, end = 8),
            entry("E1", "毛概", dow = 1, start = 1, end = 2),
        )
        // 错的比法：直接拿原始条目当目标
        val wrong = CourseConflict.find(raw[0], raw)
        assertTrue("原始条目比对必然漏判 —— 这正是要修的", wrong.isEmpty())

        // 正确的比法：目标用"调课后的有效星期/节次"
        val moved = slot("E2", "大学体育", dow = 1, start = 1, end = 2)
        val right = CourseConflict.find(moved, raw.map { it.toSlot() })
        assertEquals(1, right.size)
        assertEquals(ConflictKind.TIME, right[0].kind)
    }

    @Test
    fun `改自己不算冲突`() {
        // 把一门课从第 1-2 节挪到第 3-4 节，不该跟自己撞
        val target = slot("E1", "毛概", dow = 1, start = 3, end = 4)
        val others = listOf(slot("E1", "毛概", dow = 1, start = 1, end = 2))
        assertTrue(CourseConflict.find(target, others).isEmpty())
    }

    @Test
    fun `同教室不同时段是软提示`() {
        val target = slot("E2", "大学体育", dow = 1, start = 5, end = 6, room = "教一205")
        val others = listOf(slot("E1", "毛概", dow = 1, start = 1, end = 2, room = "教一205"))
        val hits = CourseConflict.find(target, others)
        assertEquals(1, hits.size)
        assertEquals(ConflictKind.ROOM, hits[0].kind)
    }

    @Test
    fun `同一间教室时段也重叠时只报时间冲突`() {
        val target = slot("E2", "大学体育", dow = 1, start = 1, end = 2, room = "教一205")
        val others = listOf(slot("E1", "毛概", dow = 1, start = 1, end = 2, room = "教一205"))
        val hits = CourseConflict.find(target, others)
        assertEquals("时间冲突优先，不重复报教室", 1, hits.size)
        assertEquals(ConflictKind.TIME, hits[0].kind)
    }

    @Test
    fun `不同星期互不冲突`() {
        val target = slot("E2", "大学体育", dow = 1, start = 1, end = 2)
        val others = listOf(slot("E1", "毛概", dow = 2, start = 1, end = 2))
        assertTrue(CourseConflict.find(target, others).isEmpty())
    }

    @Test
    fun `相邻节次不算冲突`() {
        // 第 2 节结束、第 3 节开始：没有交集
        val target = slot("E2", "大学体育", dow = 1, start = 3, end = 4)
        val others = listOf(slot("E1", "毛概", dow = 1, start = 1, end = 2))
        assertTrue(CourseConflict.find(target, others).isEmpty())
    }

    @Test
    fun `单双周没有交集不算冲突`() {
        val target = CourseSlot(
            termId = "T1", courseName = "大学体育", dayOfWeek = 1,
            periodStart = 1, periodEnd = 2, weekPattern = "ODD", weekNumbers = null,
            classroomRaw = null, entryId = "E2",
        )
        val other = CourseSlot(
            termId = "T1", courseName = "毛概", dayOfWeek = 1,
            periodStart = 1, periodEnd = 2, weekPattern = "EVEN", weekNumbers = null,
            classroomRaw = null, entryId = "E1",
        )
        assertTrue(
            "单周与双周排同一时段是正常课表，报冲突会让用户不再看提示",
            CourseConflict.find(target, listOf(other)).isEmpty(),
        )
    }

    @Test
    fun `已删除的课不参与冲突`() {
        // LocalEntry 入参的重载必须自己过滤 deletedAt ——
        // CourseSlot 没有这个字段，槽位版看不到
        val raw = listOf(
            entry("E1", "毛概", dow = 1, start = 1, end = 2, deletedAt = 123L),
        )
        val target = slot("E2", "大学体育", dow = 1, start = 1, end = 2)
        assertTrue(CourseConflict.find(target, raw).isEmpty())
    }

    @Test
    fun `冲突文案使用对方调课后的星期`() {
        // 报错信息里必须写对手课实际所在的星期，
        // 否则用户按提示去找一门"周三第1-2节"的课，那里根本没有东西
        val target = slot("E2", "大学体育", dow = 1, start = 1, end = 2)
        val other = slot("E1", "毛概", dow = 1, start = 1, end = 2)
        val msg = CourseConflict.find(target, listOf(other)).single().message
        assertTrue("文案应含课名: $msg", msg.contains("毛概"))
        assertTrue("文案应含周几: $msg", msg.contains("一"))
        assertTrue("文案应含节次: $msg", msg.contains("1-2"))
    }

    @Test
    fun `互不相关的多门课只报真正冲突的`() {
        val target = slot("E9", "大学体育", dow = 1, start = 1, end = 2)
        val others = listOf(
            slot("E1", "毛概", dow = 1, start = 1, end = 2),      // 冲突
            slot("E2", "高数", dow = 1, start = 3, end = 4),      // 不冲突
            slot("E3", "英语", dow = 2, start = 1, end = 2),      // 不同天
            slot("E4", "线代", dow = 1, start = 7, end = 8),      // 不冲突
        )
        val hits = CourseConflict.find(target, others)
        assertEquals(1, hits.size)
        assertEquals("毛概", hits[0].other.courseName)
    }
}
