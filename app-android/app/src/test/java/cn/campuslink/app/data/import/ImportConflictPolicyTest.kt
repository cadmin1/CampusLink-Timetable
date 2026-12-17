package cn.campuslink.app.data.import

import cn.campuslink.app.data.local.LocalEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导入冲突策略测试。
 *
 * 用户场景：上一次导入导错了文件，课表里躺着一份错课表；重新导入时
 * 每一行都撞在错课上。这时"跳过"等于什么都导不进去，"整学期清空"
 * 又会带走手动加的课 —— 所以"只替换撞上的旧课"必须是对的。
 *
 * 最容易写错的两条：
 *  1. 有 ERROR 的行**不能**触发删除（一行坏数据删掉一门好课是事故）；
 *  2. 同一旧课被多行撞上时只删一次。
 */
class ImportConflictPolicyTest {

    private fun sheetOf(vararg rows: List<String>) = RawSheet(
        headers = listOf("课程名", "星期", "开始节次", "结束节次", "周次", "教室"),
        rows = rows.toList(),
        encoding = "UTF-8",
        fileType = "CSV",
    )

    private val fullMapping = mapOf(
        ImportField.COURSE_NAME to 0,
        ImportField.DAY_OF_WEEK to 1,
        ImportField.PERIOD_START to 2,
        ImportField.PERIOD_END to 3,
        ImportField.WEEKS to 4,
        ImportField.CLASSROOM to 5,
    )

    private fun entry(id: String, day: Int, ps: Int, pe: Int) = LocalEntry(
        entryId = id,
        termId = "TRM-2026S",
        courseCode = "C",
        courseName = "旧课$id",
        teachingClassCode = null,
        teacherName = null,
        dayOfWeek = day,
        periodStart = ps,
        periodEnd = pe,
        startTime = null,
        endTime = null,
        weekPattern = "ALL",
        weekNumbers = null,
        classroomRaw = null,
        note = null,
        color = null,
        source = "MANUAL",
        serverVersion = 0,
        syncState = "SYNCED",
        updatedAt = 0L,
        deletedAt = null,
    )

    private fun planWith(vararg existing: LocalEntry) = TimetableImport.plan(
        sheetOf(
            listOf("线性代数", "周一", "1", "2", "1-16周", ""),
            listOf("大学英语", "周二", "3", "4", "1-16周", ""),
        ),
        fullMapping,
        existing.toList(),
    )

    @Test
    fun `冲突行记录全部撞上的旧课`() {
        // 周一 1-2 节同时压着两门旧课
        val plan = planWith(
            entry("e1", day = 1, ps = 1, pe = 2),
            entry("e2", day = 1, ps = 1, pe = 2),
        )
        val row = plan.rows[0]
        assertEquals(listOf("e1", "e2"), row.conflictsWith)
        assertEquals("e1", row.conflictWith)
    }

    @Test
    fun `SKIP 不导冲突行也不删旧课`() {
        val plan = planWith(entry("e1", day = 1, ps = 1, pe = 2))
        val d = TimetableImport.decide(
            plan.rows, keepDuplicates = false,
            replaceExisting = false, policy = ConflictPolicy.SKIP,
        )
        assertEquals(listOf("大学英语"), d.rows.map { it.courseName })
        assertTrue(d.deleteEntryIds.isEmpty())
        assertEquals(1, d.skippedConflicts)
    }

    @Test
    fun `REPLACE 导冲突行并删掉撞上的旧课`() {
        val plan = planWith(
            entry("e1", day = 1, ps = 1, pe = 2),
            entry("e2", day = 1, ps = 1, pe = 2),
        )
        val d = TimetableImport.decide(
            plan.rows, keepDuplicates = false,
            replaceExisting = false, policy = ConflictPolicy.REPLACE,
        )
        assertEquals(2, d.rows.size)
        assertEquals(listOf("e1", "e2"), d.deleteEntryIds)
        assertEquals(0, d.skippedConflicts)
    }

    @Test
    fun `KEEP_BOTH 导冲突行但不删旧课`() {
        val plan = planWith(entry("e1", day = 1, ps = 1, pe = 2))
        val d = TimetableImport.decide(
            plan.rows, keepDuplicates = false,
            replaceExisting = false, policy = ConflictPolicy.KEEP_BOTH,
        )
        assertEquals(2, d.rows.size)
        assertTrue(d.deleteEntryIds.isEmpty())
    }

    @Test
    fun `REPLACE 下坏行不能触发删除`() {
        // 第二行星期无法识别 → ERROR。它撞不撞旧课都不算数，
        // 否则一行坏数据就能删掉一门好课。
        val plan = TimetableImport.plan(
            sheetOf(
                listOf("线性代数", "周一", "1", "2", "1-16周", ""),
                listOf("坏课", "星期八", "1", "2", "1-16周", ""),
            ),
            fullMapping,
            listOf(entry("e1", day = 1, ps = 1, pe = 2)),
        )
        val d = TimetableImport.decide(
            plan.rows, keepDuplicates = false,
            replaceExisting = false, policy = ConflictPolicy.REPLACE,
        )
        // 坏行的冲突字段本身就不该被填
        assertTrue(plan.rows[1].conflictsWith.isEmpty())
        assertEquals(listOf("e1"), d.deleteEntryIds)
        assertEquals(1, d.skippedErrors)
    }

    @Test
    fun `同一旧课被多行撞上只删一次`() {
        val plan = TimetableImport.plan(
            sheetOf(
                listOf("线性代数", "周一", "1", "2", "1-16周", ""),
                listOf("线性代数实验", "周一", "1", "2", "1-16周", ""),
            ),
            fullMapping,
            listOf(entry("e1", day = 1, ps = 1, pe = 2)),
        )
        val d = TimetableImport.decide(
            plan.rows, keepDuplicates = false,
            replaceExisting = false, policy = ConflictPolicy.REPLACE,
        )
        assertEquals(listOf("e1"), d.deleteEntryIds)
    }

    @Test
    fun `整学期替换模式下不逐条删`() {
        val plan = planWith(entry("e1", day = 1, ps = 1, pe = 2))
        val d = TimetableImport.decide(
            plan.rows, keepDuplicates = false,
            replaceExisting = true, policy = ConflictPolicy.REPLACE,
        )
        // 旧课表由 clearTerm 整体清掉，逐条删除必须为空
        assertTrue(d.deleteEntryIds.isEmpty())
        assertEquals(2, d.rows.size)
        assertEquals(0, d.skippedConflicts)
    }
}
