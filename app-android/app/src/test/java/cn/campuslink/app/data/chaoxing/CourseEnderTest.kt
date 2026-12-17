package cn.campuslink.app.data.chaoxing

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseEnderTest {

    private val today = LocalDate.of(2026, 11, 12)

    private fun course(
        id: String,
        title: String = "课$id",
        endsAt: String? = null,
        notOpen: Boolean = false,
    ) = CourseRef(
        courseId = id, classId = "c$id", cpi = null, enc = null, openc = null,
        title = title, teacher = null, notOpen = notOpen, endsAt = endsAt,
    )

    private fun task(courseId: String, deadline: String?, pending: Boolean = false) = ParsedTask(
        courseId = courseId, courseName = "课$courseId", kind = "HOMEWORK",
        title = "作业", statusRaw = if (pending) "待做" else "已完成", pending = pending,
        deadlineIso = deadline, deadlineRaw = null, detailUrl = null,
    )

    @Test
    fun `课程时间已经过去很久的课算结课`() {
        val ended = CourseEnder.endedCourseIds(
            courses = listOf(course("1", endsAt = "2022-12-29")),
            tasks = emptyList(),
            today = today,
        )
        assertEquals(setOf("1"), ended)
    }

    @Test
    fun `课程时间还没到的不算结课`() {
        val ended = CourseEnder.endedCourseIds(
            courses = listOf(course("1", endsAt = "2028-09-20")),
            tasks = emptyList(),
            today = today,
        )
        assertTrue(ended.isEmpty())
    }

    /**
     * 这条是真机数据里最关键的一条：老版课程页 22 门课只有 13 门带
     * 「课程时间」，2019–2022 那批旧课**一个都没带**。只看课程时间
     * 等于没过滤 —— 早先就是这里一门都拦不下来。
     */
    @Test
    fun `没有课程时间时用最晚的截止时间判断`() {
        val ended = CourseEnder.endedCourseIds(
            courses = listOf(course("1")),  // 没有 endsAt，就像"电力电子技术2019年下"
            tasks = listOf(
                task("1", "2022-09-23T13:51"),
                task("1", "2022-12-26T08:28"),
                task("1", "2021-11-10T23:25"),
            ),
            today = today,
        )
        assertEquals(setOf("1"), ended)
    }

    /** 判断依据都拿不到时不能乱删：可能是刚开课还没布置作业 */
    @Test
    fun `课程时间和截止时间都没有的课不动`() {
        val ended = CourseEnder.endedCourseIds(
            courses = listOf(course("1")),
            tasks = emptyList(),
            today = today,
        )
        assertTrue(ended.isEmpty())
    }

    /**
     * 结课日期不等于最后期限。实测「大学生心理健康教育」课程时间写到
     * 12-14，期末考试却到 12-20，所以必须有缓冲期。
     */
    @Test
    fun `刚结课的课在缓冲期内不收起`() {
        val ended = CourseEnder.endedCourseIds(
            courses = listOf(course("1", endsAt = "2026-10-20")),
            tasks = emptyList(),
            today = today,
        )
        assertTrue("结课 23 天，还在 30 天缓冲期内", ended.isEmpty())
    }

    @Test
    fun `超过缓冲期才收起`() {
        val ended = CourseEnder.endedCourseIds(
            courses = listOf(
                course("1", endsAt = "2026-10-12"),  // 结课 31 天
                course("2", endsAt = "2026-10-13"),  // 结课 30 天
            ),
            tasks = emptyList(),
            today = today,
        )
        assertEquals(setOf("1"), ended)
    }

    @Test
    fun `本学期的课不会被误判`() {
        // 真机数据：这些课的课程时间都在 2027 年以后
        val ended = CourseEnder.endedCourseIds(
            courses = listOf(
                course("267429107", "人工智能应用导论", endsAt = "2028-09-22"),
                course("267335333", "数据结构", endsAt = "2028-09-20"),
                course("267268742", "Java语言程序设计(26/27-1)", endsAt = "2028-09-19"),
            ),
            tasks = listOf(task("267429107", "2026-11-10T08:00", pending = true)),
            today = today,
        )
        assertTrue(ended.isEmpty())
    }

    /** 未开课的课没有作业是正常的，不该被当成"已结课"藏起来 */
    @Test
    fun `未开课的课不参与结课判断`() {
        val ended = CourseEnder.endedCourseIds(
            courses = listOf(course("1", endsAt = "2020-01-01", notOpen = true)),
            tasks = emptyList(),
            today = today,
        )
        assertTrue(ended.isEmpty())
    }
}
