package cn.campuslink.app.data.chaoxing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * 学习通 HTML 解析层测试。
 *
 * 为什么值得写：抓来的页面结构随时会变，解析器一旦"静默解析错"，
 * 界面上有值、但全是错的 —— 这类问题只能靠真实形状的 HTML 断言挡。
 * 这里的 HTML 片段按真实页面结构手写，不是空壳。
 */
class ChaoxingParserTest {

    private val fixedNow: LocalDateTime = LocalDateTime.of(2026, 10, 1, 12, 0)

    // ------------------------------------------------------------------
    // 1. 课程列表
    // ------------------------------------------------------------------

    @Test
    fun `课程列表解析出 id 和标题老师`() {
        val html = """
            <html><body>
              <div class="course_list">
                <div class="course" courseid="2045" clazzid="7781" cpi="1743" enc="aBcD12" openc="8F3k">
                  <div class="course-cover"><img src="cover1.jpg" alt=""></div>
                  <div class="course-info">
                    <span class="course-name">高等数学（上）</span>
                    <p class="course-info">王老师</p>
                  </div>
                </div>
                <div class="course" courseid="2046" clazzid="7782" cpi="1744" enc="xYz789" openc="9Qz">
                  <a class="course-name" href="/visit?courseid=2046">大学物理</a>
                  <p class="line2">  李老师 </p>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val courses = ChaoxingParser.parseCourses(html)

        assertEquals(2, courses.size)
        assertEquals("2045", courses[0].courseId)
        assertEquals("7781", courses[0].classId)
        assertEquals("1743", courses[0].cpi)
        assertEquals("aBcD12", courses[0].enc)
        assertEquals("8F3k", courses[0].openc)
        assertEquals("高等数学（上）", courses[0].title)
        assertEquals("王老师", courses[0].teacher)

        assertEquals("2046", courses[1].courseId)
        assertEquals("大学物理", courses[1].title)
        assertEquals("李老师", courses[1].teacher)
    }

    @Test
    fun `课程缺 courseid 或标题时跳过`() {
        val html = """
            <div class="course" clazzid="1">
              <span class="course-name">没有 courseid 的课</span>
            </div>
            <div class="course" courseid="3001" clazzid="2">
              <span class="course-name">   </span>
            </div>
            <div class="course" courseid="3002" clazzid="3" title="用 title 属性兜底">
            </div>
        """.trimIndent()

        val courses = ChaoxingParser.parseCourses(html)

        assertEquals(1, courses.size)
        assertEquals("3002", courses[0].courseId)
        assertEquals("用 title 属性兜底", courses[0].title)
    }

    @Test
    fun `考试时间区间取结束点_不能当成开始时间`() {
        // 线上真实结构：考试没有"截止时间"那一行，只有一段区间
        val html = """
            <div class="ulDiv">
              <ul>
                <li>
                  <div class="titTxt" style="height:128px;">
                    <p><a href="javascript:void(0)" title="第5章测验">第5章测验</a></p>
                    <span title="" class="pt5"><span class="fl">考试时间：</span>2026-11-04 22:05 至 2026-11-17 08:00</span>
                    <span title="" class="pt5"><span class="fl">考试状态：</span> <strong> 待做 </strong> </span>
                  </div>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val task = ChaoxingParser.parseExamList(html, "267429107", "人工智能应用导论").single()

        // 截止时间是 11-17，不是开始的 11-04 —— 否则还能考的试会显示"已逾期"
        assertEquals("2026-11-17T08:00", task.deadlineIso)
        assertTrue("待做的考试应算待办", task.pending)
    }

    @Test
    fun `作业的截止时间仍按标签取`() {
        val html = """
            <div class="ulDiv">
              <ul>
                <li>
                  <div class="titTxt">
                    <p><a href="javascript:void(0)" title="作业5">作业5</a></p>
                    <span title="" class="pt5"><span class="fl">开始时间：</span>2026-11-04 22:08</span>
                    <span title="" class="pt5"><span class="fl">截止时间：</span>2026-11-10 08:00</span>
                    <span title="" class="pt5"><span class="fl">作业状态：</span> 待做 </span>
                  </div>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val task = ChaoxingParser.parseWorkList(html, "267429107", "人工智能应用导论").single()
        assertEquals("2026-11-10T08:00", task.deadlineIso)
    }

    @Test
    fun `老版课程页能解析出新版漏掉的课`() {
        val html = """
            <li style="position:relative;display:none;" class="courseItem ">
              <input type="hidden" name="courseId" value="267429107" />
              <input type="hidden" name="classId" value="155570810" />
              <div class="Mconright httpsClass">
                <h3 class="clearfix" >
                  <a class="courseName" href='/visit/stucoursemiddle?courseid=267429107&clazzid=155570810&vc=1&cpi=570836467' title="人工智能应用导论">人工智能应用导论</a>
                </h3>
                <p title="冯志林">冯志林 </p>
                <p title=""> </p>
                <p title="软工2601-02">软工2601-02</p>
                <p class="">课程时间：2026年09月22日-2028年09月22日</p>
              </div>
            </li>
        """.trimIndent()

        val courses = ChaoxingParser.parseCoursesLegacy(html)

        assertEquals(1, courses.size)
        val c = courses.single()
        assertEquals("267429107", c.courseId)
        assertEquals("155570810", c.classId)
        assertEquals("570836467", c.cpi)
        assertEquals("人工智能应用导论", c.title)
        // 结课日期用来跳过几年前的旧课
        assertEquals("2028-09-22", c.endsAt)
    }

    /**
     * 老版课程页上日期有三种写法，实测同一页里全都有。
     * 只认「课程时间：yyyy年M月d日」的话，最该收起的旧课恰好一个都判不出来。
     */
    @Test
    fun `老版课程页三种日期写法都能取到结课日期`() {
        val html = """
            <ul>
              <li class="courseItem">
                <input type="hidden" name="courseId" value="1" />
                <input type="hidden" name="classId" value="11" />
                <a class="courseName" href="/visit/stucoursemiddle?courseid=1&clazzid=11&cpi=570836467"
                   title="课程时间写法">课程时间写法</a>
                <p title="张惠">张惠</p>
                <p class="">课程时间：2026年09月22日-2028年09月22日</p>
              </li>
              <li class="courseItem">
                <input type="hidden" name="courseId" value="2" />
                <input type="hidden" name="classId" value="22" />
                <a class="courseName" href="/visit/stucoursemiddle?courseid=2&clazzid=22&cpi=207165619"
                   title="开课时间写法">开课时间写法</a>
                <p title="金小明">金小明</p>
                <p title="第5次开课   开课时间：2019-09-16~2020-01-10">第5次开课   开课时间：2019-09-16~2020-01-10</p>
                <p title="应电（3+2）2101">应电（3+2）2101</p>
              </li>
              <li class="courseItem">
                <input type="hidden" name="courseId" value="3" />
                <input type="hidden" name="classId" value="33" />
                <a class="courseName" href="/visit/stucoursemiddle?courseid=3&clazzid=33&cpi=570836467"
                   title="点号写法">点号写法</a>
                <p title="王汀芷">王汀芷</p>
                <p>2019.9.1—2019.12.28</p>
              </li>
            </ul>
        """.trimIndent()

        val byTitle = ChaoxingParser.parseCoursesLegacy(html).associateBy { it.title }

        assertEquals("2028-09-22", byTitle.getValue("课程时间写法").endsAt)
        assertEquals("2020-01-10", byTitle.getValue("开课时间写法").endsAt)
        assertEquals("2019-12-28", byTitle.getValue("点号写法").endsAt)
    }

    /** cpi 这类长数字被当成日期的话，结课判断会莫名其妙地失灵 */
    @Test
    fun `课程块里的长数字不会被当成日期`() {
        val html = """
            <li class="courseItem">
              <input type="hidden" name="courseId" value="9" />
              <input type="hidden" name="classId" value="99" />
              <a class="courseName" href="/visit/stucoursemiddle?courseid=9&clazzid=99&cpi=207165619"
                 title="没有日期的课">没有日期的课</a>
              <p title="林哲">林哲</p>
              <p title="应用电子技术（3 2）2101班">应用电子技术（3 2）2101班</p>
            </li>
        """.trimIndent()

        val c = ChaoxingParser.parseCoursesLegacy(html).single()
        assertNull(c.endsAt)
    }

    @Test
    fun `未开课的课程带上 notOpen 标记`() {
        val html = """
            <div class="course" info="1_2" id="c_9001">
              <div class="course-cover"><div class="not-open-tip">本课程未开课</div></div>
              <div class="course-info">
                <span class="course-name" title="还没开课的课">还没开课的课</span>
              </div>
            </div>
            <div class="course" info="3_4" id="c_9002">
              <div class="course-cover"></div>
              <div class="course-info">
                <span class="course-name" title="正常课">正常课</span>
              </div>
            </div>
        """.trimIndent()

        val courses = ChaoxingParser.parseCourses(html)

        assertEquals(2, courses.size)
        // 未开课不能等于"抓取失败"：界面要把这两件事分开说
        assertTrue(courses.first { it.courseId == "9001" }.notOpen)
        assertFalse(courses.first { it.courseId == "9002" }.notOpen)
    }

    // ------------------------------------------------------------------
    // 2. 作业列表
    // ------------------------------------------------------------------

    @Test
    fun `作业列表区分未交和已完成`() {
        val html = """
            <div class="bottomList">
              <ul>
                <li data="/work/doHomeWorkNew?courseId=2045&workId=123">
                  <p class="overHidden2 fl">第 3 章 极限与连续 习题</p>
                  <p class="status">未交</p>
                  <div class="time notOver">剩余 3 天</div>
                </li>
                <li data="/work/doHomeWorkNew?courseId=2045&workId=124">
                  <p class="overHidden2 fl">第一次作业</p>
                  <p class="status">已完成</p>
                  <div class="time">已完成</div>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "2045", "高等数学（上）", fixedNow)

        assertEquals(2, tasks.size)

        assertEquals("第 3 章 极限与连续 习题", tasks[0].title)
        assertEquals("未交", tasks[0].statusRaw)
        assertTrue(tasks[0].pending)
        assertEquals("剩余 3 天", tasks[0].deadlineRaw)
        assertEquals("2026-10-04T12:00", tasks[0].deadlineIso)
        assertEquals(
            "https://mooc1.chaoxing.com/work/doHomeWorkNew?courseId=2045&workId=123",
            tasks[0].detailUrl,
        )
        assertEquals("2045", tasks[0].courseId)
        assertEquals("高等数学（上）", tasks[0].courseName)
        assertEquals("HOMEWORK", tasks[0].kind)

        assertEquals("第一次作业", tasks[1].title)
        assertEquals("已完成", tasks[1].statusRaw)
        assertFalse(tasks[1].pending)
        assertEquals(
            "https://mooc1.chaoxing.com/work/doHomeWorkNew?courseId=2045&workId=124",
            tasks[1].detailUrl,
        )
    }

    @Test
    fun `作业详情链接退回到 a href`() {
        val html = """
            <div class="bottomList">
              <ul>
                <li>
                  <p class="overHidden2 fl">无 data 属性的作业</p>
                  <p class="status">未交</p>
                  <a href="/work/doHomeWorkNew?workId=999">去完成</a>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "2045", "高等数学", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals(
            "https://mooc1.chaoxing.com/work/doHomeWorkNew?workId=999",
            tasks[0].detailUrl,
        )
    }

    // ------------------------------------------------------------------
    // 3. 考试列表
    // ------------------------------------------------------------------

    @Test
    fun `考试列表按状态判断是否待做`() {
        val html = """
            <div class="bottomList">
              <ul>
                <li data="/exam/test/reVersionTestStartNew?examId=1">
                  <p class="overHidden2 fl">期中考试</p>
                  <p class="status">未开始</p>
                  <div class="time notOver">剩余 5 天</div>
                </li>
                <li data="/exam/test/reVersionTestStartNew?examId=2">
                  <p class="overHidden2 fl">章节测验一</p>
                  <p class="status">待做</p>
                  <div class="time notOver">剩余 2 小时</div>
                </li>
                <li data="/exam/test/reVersionTestStartNew?examId=3">
                  <p class="overHidden2 fl">章节测验二</p>
                  <p class="status">已完成</p>
                  <div class="time">已交卷</div>
                </li>
                <li data="/exam/test/reVersionTestStartNew?examId=4">
                  <p class="overHidden2 fl">期末考试</p>
                  <p class="status">已过期</p>
                  <div class="time">已过期</div>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseExamList(html, "2046", "大学物理", fixedNow)

        assertEquals(4, tasks.size)
        assertEquals(listOf(true, true, false, false), tasks.map { it.pending })
        assertEquals(listOf("未开始", "待做", "已完成", "已过期"), tasks.map { it.statusRaw })
        assertEquals("EXAM", tasks[0].kind)
        assertEquals(
            "https://mooc1.chaoxing.com/exam/test/reVersionTestStartNew?examId=1",
            tasks[0].detailUrl,
        )
        assertEquals("2026-10-01T14:00", tasks[1].deadlineIso)
    }

    @Test
    fun `考试详情链接可以从 onclick 里抠出来`() {
        val html = """
            <div class="bottomList">
              <ul>
                <li onclick="window.open('/exam/test/reVersionTestStartNew?examId=77')">
                  <p class="overHidden2 fl">随堂测验</p>
                  <p class="status">待做</p>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseExamList(html, "2046", "大学物理", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals(
            "https://mooc1.chaoxing.com/exam/test/reVersionTestStartNew?examId=77",
            tasks[0].detailUrl,
        )
    }

    // ------------------------------------------------------------------
    // 4. 截止时间
    // ------------------------------------------------------------------

    @Test
    fun `绝对时间优先`() {
        assertEquals(
            "2026-11-10T23:59",
            ChaoxingParser.parseDeadline("截止时间：2026-11-10 23:59", fixedNow),
        )
        assertEquals(
            "2026-11-10T23:59",
            ChaoxingParser.parseDeadline("2026/11/10 23:59", fixedNow),
        )
        assertEquals(
            "2026-11-10T23:59",
            ChaoxingParser.parseDeadline("2026年11月10日 23:59", fixedNow),
        )
    }

    @Test
    fun `相对剩余时间从 now 往后推`() {
        assertEquals(
            "2026-10-04T12:00",
            ChaoxingParser.parseDeadline("剩余 3 天", fixedNow),
        )
        assertEquals(
            "2026-10-04T16:20",
            ChaoxingParser.parseDeadline("剩余 3天4小时20分", fixedNow),
        )
        assertEquals(
            "2026-10-01T14:00",
            ChaoxingParser.parseDeadline("还剩 2 小时", fixedNow),
        )
    }

    @Test
    fun `短时间按当年`() {
        assertEquals(
            "2026-11-10T23:59",
            ChaoxingParser.parseDeadline("11-10 23:59", fixedNow),
        )
        assertEquals(
            "2026-11-10T23:59",
            ChaoxingParser.parseDeadline("11月10日 23:59", fixedNow),
        )
    }

    @Test
    fun `短时间已过去两个月以上则顺延一年`() {
        val winterNow = LocalDateTime.of(2026, 12, 20, 9, 0)

        assertEquals(
            "2027-01-05T08:00",
            ChaoxingParser.parseDeadline("01-05 08:00", winterNow),
        )
    }

    @Test
    fun `解析不出的时间返回 null`() {
        assertNull(ChaoxingParser.parseDeadline(null, fixedNow))
        assertNull(ChaoxingParser.parseDeadline("", fixedNow))
        assertNull(ChaoxingParser.parseDeadline("   ", fixedNow))
        assertNull(ChaoxingParser.parseDeadline("已完成", fixedNow))
        assertNull(ChaoxingParser.parseDeadline("abc def", fixedNow))
        // 没有"剩余"字样时不把裸数字当时长
        assertNull(ChaoxingParser.parseDeadline("3 天", fixedNow))
        // 非法日期不能崩
        assertNull(ChaoxingParser.parseDeadline("2026-02-30 10:00", fixedNow))
    }

    // ------------------------------------------------------------------
    // 5. 健壮性
    // ------------------------------------------------------------------

    @Test
    fun `空串和乱码输入返回空列表而不是抛异常`() {
        assertTrue(ChaoxingParser.parseCourses("").isEmpty())
        assertTrue(ChaoxingParser.parseWorkList("", "1", "课", fixedNow).isEmpty())
        assertTrue(ChaoxingParser.parseExamList("", "1", "课", fixedNow).isEmpty())

        val garbage = "<div><ul><li><p>没有 bottomList</p></li></ul></div><<<>>>"
        assertTrue(ChaoxingParser.parseCourses(garbage).isEmpty())
        assertTrue(ChaoxingParser.parseWorkList(garbage, "1", "课", fixedNow).isEmpty())
        assertTrue(ChaoxingParser.parseExamList(garbage, "1", "课", fixedNow).isEmpty())
    }

    @Test
    fun `没有状态节点时保持空状态且不待做`() {
        val html = """
            <div class="bottomList">
              <ul>
                <li data="/work/1">
                  <p class="overHidden2 fl">缺状态的作业</p>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "1", "课", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals("", tasks[0].statusRaw)
        assertFalse(tasks[0].pending)
        assertNull(tasks[0].deadlineIso)
        assertNull(tasks[0].deadlineRaw)
    }

    @Test
    fun `没标题的条目被跳过`() {
        val html = """
            <div class="bottomList">
              <ul>
                <li data="/work/1">
                  <p class="status">未交</p>
                  <div class="time notOver">剩余 1 天</div>
                </li>
                <li data="/work/2">
                  <p class="overHidden2 fl">有标题的作业</p>
                  <p class="status">未交</p>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "1", "课", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals("有标题的作业", tasks[0].title)
    }

    @Test
    fun `标题缺失主选择器时退回第一个非空 p`() {
        val html = """
            <div class="bottomList">
              <ul>
                <li>
                  <p class="status">未交</p>
                  <p class="work-title">改版后的标题</p>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "1", "课", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals("改版后的标题", tasks[0].title)
    }

    @Test
    fun `bottomList 没有 ul 包裹也能解析`() {
        val html = """
            <div class="bottomList">
              <li data="/work/1">
                <p class="overHidden2 fl">没有 ul 的作业</p>
                <p class="status">未交</p>
              </li>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "1", "课", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals("没有 ul 的作业", tasks[0].title)
        assertTrue(tasks[0].pending)
        assertNotNull(tasks[0].detailUrl)
    }

    // ------------------------------------------------------------------
    // 6. 空白与实体
    // ------------------------------------------------------------------

    @Test
    fun `标题里的 nbsp 和换行被压缩`() {
        val html = """
            <div class="bottomList">
              <ul>
                <li data="/work/1">
                  <p class="overHidden2 fl">
                      第&nbsp;3&nbsp;&nbsp;章
                      &#160;极限与连续&nbsp;习题
                  </p>
                  <p class="status">  未&nbsp;交  </p>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "1", "课", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals("第 3 章 极限与连续 习题", tasks[0].title)
        assertEquals("未 交", tasks[0].statusRaw)
        // 状态里有 nbsp 变成空格后仍能识别
        assertFalse(tasks[0].pending)
    }

    @Test
    fun `课程标题里的空白和实体被压缩`() {
        val html = """
            <div class="course" courseid="1" clazzid="2">
              <span class="course-name">
                 大学&nbsp;英语
                 （二）
              </span>
            </div>
        """.trimIndent()

        val courses = ChaoxingParser.parseCourses(html)

        assertEquals(1, courses.size)
        assertEquals("大学 英语 （二）", courses[0].title)
    }

    // ------------------------------------------------------------------
    // 2026-11 线上页面结构。课程 id 不在容器属性上，
    // 而在隐藏 input 和容器 id 里 —— 老实现据此把所有课程都丢了。
    // ------------------------------------------------------------------

    private val LIVE_COURSE_CARD = """
        <div class="course-list" id="courseList">
          <div id="stuNormalCourseListDiv">
            <div class="course clearfix  learnCourse stu_159061702"
                 info="159061702_570836467" roleId="stu_159061702" id="c_268921498" >
              <div class="course-cover">
                <input type="hidden" class="clazzId" name="clazzId" value="159061702"/>
                <input type="hidden" class="courseId" name="courseId" value="268921498"/>
                <input type="hidden" class="role" name="role" value="0"/>
                <input type="hidden" class="curPersonId"  value="570836467"/>
                <div class="not-open-tip">本课程未开课</div>
              </div>
              <div class="course-info">
                <h3 class="inlineBlock">
                  <span class="course-name overHidden2" title="智能时代下的创新创业实践">
                    智能时代下的创新创业实践
                  </span>
                </h3>
                <p class="margint10 line2 color2" title="四川大学">四川大学</p>
                <p class="line2 color3" title="黄彦辉">黄彦辉</p>
                <p>开课时间：2026-11-09～2027-01-31</p>
              </div>
            </div>
          </div>
        </div>
    """.trimIndent()

    @Test
    fun `线上版课程卡片能从隐藏 input 里拿到课程号`() {
        val courses = ChaoxingParser.parseCourses(LIVE_COURSE_CARD)

        assertEquals(1, courses.size)
        assertEquals("268921498", courses[0].courseId)
        assertEquals("159061702", courses[0].classId)
        assertEquals("570836467", courses[0].cpi)
        assertEquals("智能时代下的创新创业实践", courses[0].title)
    }

    @Test
    fun `教师取到的是老师而不是学校`() {
        val courses = ChaoxingParser.parseCourses(LIVE_COURSE_CARD)

        // 课程块里有三个 p：学校(color2)、教师(color3)、开课时间
        assertEquals("黄彦辉", courses[0].teacher)
    }

    @Test
    fun `隐藏 input 缺失时退到容器 id 和 info 属性`() {
        val html = """
            <div class="course" id="c_268921498" info="159061702_570836467">
              <span class="course-name">只有容器信息的课</span>
              <p class="line2 color3">某老师</p>
            </div>
        """.trimIndent()

        val courses = ChaoxingParser.parseCourses(html)

        assertEquals(1, courses.size)
        assertEquals("268921498", courses[0].courseId)
        assertEquals("159061702", courses[0].classId)
        assertEquals("570836467", courses[0].cpi)
    }

    // ------------------------------------------------------------------
    // 2026-11 线上作业页结构（div.ulDiv > ul > li + span.pt5）。
    //
    // 关键：**未提交的作业没有 lookLi class**。任何写成 li.lookLi 的选择器
    // 都会正好漏掉全部"待做"条目 —— 也就是 App 唯一需要催的那些。
    // ------------------------------------------------------------------

    @Test
    fun `线上作业页能解析出待做和已完成`() {
        val html = """
            <div class="ulDiv">
              <ul class="clearfix">
                <li style="padding:30px 0">
                  <div class="titTxt" data="0">
                    <p class="clearfix">
                      <a href="javascript:void(0);" class="inspectTask" data="58040097"
                         title="作业5">作业5</a>
                    </p>
                    <span class="pt5"><span class="fl">开始时间：</span>2026-11-04 22:08</span>
                    <span class="pt5"><span class="fl">截止时间：</span>2026-11-10 08:00</span>
                    <span class="pt5"><span class="fl">作业状态：</span><strong>待做</strong></span>
                  </div>
                </li>
                <li class="lookLi" style="padding:30px 0">
                  <div class="titTxt" data="0">
                    <p class="clearfix">
                      <a href="/mooc-ans/work/selectWorkQuestionYiPiYue?courseId=267268742&workId=57802205"
                         title="作业5 类和对象">作业5 类和对象</a>
                    </p>
                    <span class="pt5"><span class="fl">开始时间：</span>2026-10-30 16:05</span>
                    <span class="pt5"><span class="fl">截止时间：</span>2026-11-20 16:05</span>
                    <span class="pt5"><span class="fl">作业状态：</span>
                      <strong>已完成 <a class="inspectTask" data="57802205">[重做]</a></strong>
                    </span>
                  </div>
                </li>
              </ul>
            </div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "267268742", "Java语言程序设计", fixedNow)

        // 两条都要在：漏掉第一条就等于漏掉所有待做作业
        assertEquals(2, tasks.size)

        assertEquals("作业5", tasks[0].title)
        assertEquals("待做", tasks[0].statusRaw)
        assertTrue("待做必须算待办", tasks[0].pending)
        assertEquals("2026-11-10T08:00", tasks[0].deadlineIso)

        assertEquals("作业5 类和对象", tasks[1].title)
        assertEquals("已完成", tasks[1].statusRaw)
        assertFalse("已完成不能算待办", tasks[1].pending)
        assertEquals("2026-11-20T16:05", tasks[1].deadlineIso)
        assertEquals(
            "https://mooc1.chaoxing.com/mooc-ans/work/selectWorkQuestionYiPiYue" +
                "?courseId=267268742&workId=57802205",
            tasks[1].detailUrl,
        )
    }

    @Test
    fun `待批阅是已提交不算待办`() {
        val html = """
            <div class="ulDiv"><ul>
              <li><div class="titTxt">
                <p><a href="/x" title="实验报告">实验报告</a></p>
                <span class="pt5"><span class="fl">截止时间：</span>2026-11-08 23:59</span>
                <span class="pt5"><span class="fl">作业状态：</span><strong>待批阅</strong></span>
              </div></li>
            </ul></div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "1", "某课", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals("待批阅", tasks[0].statusRaw)
        assertFalse("已交上去等批阅的作业不能再催", tasks[0].pending)
    }

    @Test
    fun `截止时间为空的作业不会崩`() {
        val html = """
            <div class="ulDiv"><ul>
              <li><div class="titTxt">
                <p><a href="/x" title="没有截止时间的作业">没有截止时间的作业</a></p>
                <span class="pt5"><span class="fl">截止时间：</span></span>
                <span class="pt5"><span class="fl">作业状态：</span><strong>待做</strong></span>
              </div></li>
            </ul></div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseWorkList(html, "1", "某课", fixedNow)

        assertEquals(1, tasks.size)
        assertNull(tasks[0].deadlineIso)
        assertTrue(tasks[0].pending)
    }

    @Test
    fun `线上考试页按考试状态判断待办`() {
        val html = """
            <div class="ulDiv"><ul>
              <li><div class="titTxt">
                <p><a href="javascript:void(0)" onclick="goTest('267429107',11103271)"
                      title="第5章测验">第5章测验</a></p>
                <span class="pt5"><span class="fl">考试时间：</span>2026-11-17 08:00 至 2026-11-17 10:00</span>
                <span class="pt5"><span class="fl">考试状态：</span><strong>未开始</strong></span>
              </div></li>
            </ul></div>
        """.trimIndent()

        val tasks = ChaoxingParser.parseExamList(html, "267429107", "人工智能应用导论", fixedNow)

        assertEquals(1, tasks.size)
        assertEquals("第5章测验", tasks[0].title)
        assertEquals("未开始", tasks[0].statusRaw)
        assertTrue("未开始的考试要提醒", tasks[0].pending)
        assertEquals("EXAM", tasks[0].kind)
    }

    @Test
    fun `没有条目的作业页返回空列表而不是崩`() {
        // 线上空态：div.ulDiv 下没有 li，只有一句"暂无内容"
        val html = """
            <div class="ulDiv" style="padding-top:10px;">
              <p style="text-align:center;">暂无内容</p>
            </div>
        """.trimIndent()

        assertTrue(ChaoxingParser.parseWorkList(html, "1", "某课", fixedNow).isEmpty())
    }
}
