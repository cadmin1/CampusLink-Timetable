package cn.campuslink.app.data.chaoxing

import java.time.LocalDate

/**
 * 判断哪些课已经结课、不该再出现在学习中心里。
 *
 * ## 为什么不只看课程时间
 *
 * 老版课程页里 22 门课只有 13 门带「课程时间」，而且**恰恰是** 2019–2022
 * 那批旧课一个都没带。只看 `endsAt` 等于没过滤 —— 实测 22 门里一门都拦不下，
 * 已完成的列表里塞着 2021 年 C 语言课的 24 条作业。
 *
 * 所以退一步用证据判断：课程时间给了结束日期就用它；没给就看这门课
 * 最新一条作业/考试的截止时间。两样都没有的课不做判断（可能只是刚开的课
 * 还没布置作业），宁可留着也不能误删。
 *
 * ## 为什么要留缓冲
 *
 * 结课日期不等于最后期限。实测「大学生心理健康教育」课程时间写到 12-14，
 * 期末考试却到 12-20；学期结束后还有补交和补批。留 30 天，既不会误杀
 * 刚结课的课，也足够把几年前的旧课清干净。
 */
internal object CourseEnder {

    /** 结课后再保留这么多天，覆盖补交、补考和批阅 */
    const val GRACE_DAYS = 30L

    /**
     * 返回已结课的课程 id。
     *
     * [tasks] 传本轮的原始任务（过滤前）：先按任务判断结课，再谈显示，
     * 顺序反了就会拿不到判断依据。
     */
    fun endedCourseIds(
        courses: List<CourseRef>,
        tasks: List<ParsedTask>,
        today: LocalDate,
    ): Set<String> {
        val lastDeadlineByCourse = tasks
            .mapNotNull { t -> t.deadlineIso?.let { it to t.courseId } }
            .groupBy({ it.second }, { it.first })
            .mapValues { (_, v) -> v.max() }

        return courses.asSequence()
            .filter { !it.notOpen }
            .filter { c ->
                val cutoff = endOf(c, lastDeadlineByCourse[c.courseId]) ?: return@filter false
                cutoff.plusDays(GRACE_DAYS).isBefore(today)
            }
            .map { it.courseId }
            .toSet()
    }

    /** 这门课能拿到的最晚日期；拿不到就是 null（不做判断） */
    private fun endOf(course: CourseRef, lastDeadlineIso: String?): LocalDate? {
        course.endsAt?.let { parseDate(it) }?.let { return it }
        return lastDeadlineIso?.let { parseDate(it.take(10)) }
    }

    private fun parseDate(raw: String): LocalDate? =
        runCatching { LocalDate.parse(raw.trim()) }.getOrNull()
}
