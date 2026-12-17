package cn.campuslink.app.data.import.pdf

import cn.campuslink.app.data.import.ImportField
import cn.campuslink.app.data.import.ImportIssue
import cn.campuslink.app.data.import.ImportPlan
import cn.campuslink.app.data.import.IssueLevel
import cn.campuslink.app.data.import.TimetableImport
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * PDF 课表导入测试。
 *
 * Fixture 是一份**真实的教务系统导出**（iText 5.5.10 生成），
 * 已做身份脱敏（姓名/学号替换为虚构值），结构原样保留：
 * 表格线、多种周次写法、★类型符号、「其他课程」区、罗马数字课程名。
 *
 * 为什么用真实 PDF 而不是手写字节：这份文件里藏着几个只有真机才会遇到、
 * 且错了几乎发现不了的细节 —— 见下面各个用例的名字。
 */
class PdfTimetableTest {

    private lateinit var bytes: ByteArray

    @Before
    fun setUp() {
        val f = File("src/test/resources/fixtures/timetable-sample.pdf")
        check(f.exists()) { "fixture 不存在：${f.absolutePath}" }
        bytes = f.readBytes()
    }

    private fun page(): PdfPage = PdfReader.firstPage(bytes)

    private fun sheet() = PdfTimetable.toRawSheet(page())

    private fun plan(existing: List<cn.campuslink.app.data.local.LocalEntry> = emptyList()) =
        TimetableImport.plan(
            sheet = sheet(),
            mapping = TimetableImport.suggestMapping(PdfTimetable.HEADERS),
            existing = existing,
            termId = "TRM-TEST",
        )

    // ---------------------------------------------------------------- 读取层

    @Test
    fun `能从 PDF 解出文本`() {
        val p = page()
        assertTrue("解出的文本太少：${p.runs.size}", p.runs.size >= 40)
        assertTrue("没解出表格线矩形：${p.rects.size}", p.rects.size >= 20)
        // UTF-16BE 解码后的可读中文，而不是 CID 乱码
        assertTrue(p.runs.any { it.text.contains("数据库技术") })
        assertTrue(p.runs.any { it.text.contains("操作系统") })
    }

    @Test
    fun `字节等于反斜杠的字符也要能解出来`() {
        // UTF-16BE 下「作」是 0x5C4F，而 0x5C 正是 PDF 字符串的转义符。
        // 不处理转义的解码器会把「操作系统」读成乱码 —— 而「数据库技术」
        // 没有这类字节，照样能读对。这类 bug 只会让一部分课程出错。
        val p = page()
        assertTrue(
            "「操作系统」解不出来，说明转义处理有误",
            p.runs.any { it.text.contains("操作系统") },
        )
        // 「大学英语Ⅰ」带罗马数字；详情里还有含括号的周次
        assertTrue(p.runs.any { it.text.contains("大学英语") })
        assertTrue(
            "含英文括号的文本解不出来",
            p.runs.any { it.text.contains("4-6周") },
        )
    }

    // ---------------------------------------------------------------- 表格重建

    @Test
    fun `课程全部识别出来且数量正确`() {
        val rows = sheet().rows
        // 主体 13 行 + 其他课程区 2 门 = 15
        assertEquals("课程行数不符：$rows", 15, rows.size)
    }

    @Test
    fun `星期五排四门课操作系统归周五`() {
        // 这份课表星期五排了 4 门（Java×2 + 操作系统×2），星期六只有 2 门。
        // 归属曾经被改错：按"星期文字的位置"划界（上方最近/下方最近/
        // 相邻中点）都会把操作系统判到星期六 —— 因为星期五的课多、
        // 它的文字标签不在那批课的正中间。
        val fri = plan().rows.filter { it.dayOfWeek == 5 }
        assertEquals("星期五应有 4 门课", 4, fri.size)
        assertEquals(
            "两门操作系统都该在星期五",
            2,
            fri.count { it.courseName.contains("操作系统") },
        )
        val sat = plan().rows.filter { it.dayOfWeek == 6 }
        assertEquals("星期六应有 2 门课", 2, sat.size)
    }

    @Test
    fun `列映射能被自动猜中`() {
        val mapping = TimetableImport.suggestMapping(PdfTimetable.HEADERS)
        assertEquals(PdfTimetable.MAPPING, mapping)
    }

    @Test
    fun `星期节次教室教师都对上`() {
        val plan = plan()
        val first = plan.rows.firstOrNull { it.courseName.contains("数据库技术") }
        assertNotNull("没找到数据库技术", first)
        requireNotNull(first)
        assertEquals("星期一应是 1", 1, first.dayOfWeek)
        assertEquals(6, first.periodStart)
        assertEquals(8, first.periodEnd)
        assertEquals("应用开发一2C107", first.classroom)
        assertEquals("金海溶", first.teacher)
    }

    @Test
    fun `同一门课的多个时间段不会被误判为重复`() {
        val rows = plan().rows
        val dataStructures = rows.filter { it.courseName.contains("数据结构") }
        assertEquals("数据结构应有 2 个时间段", 2, dataStructures.size)
        // 两个都在星期四、但节次不同 → 都不能被判成重复
        assertTrue(dataStructures.all { it.duplicateOf == null })
        assertTrue(dataStructures.any { it.periodStart == 3 })
        assertTrue(dataStructures.any { it.periodStart == 6 })

        val java = rows.filter { it.courseName.contains("Java语言程序设计") }
        assertEquals("Java 应有 2 个时间段", 2, java.size)
        assertTrue(java.all { it.duplicateOf == null })
    }

    @Test
    fun `课程名的类型符号被剥离并记入备注`() {
        val row = plan().rows.first { it.courseName.contains("数据库技术") }
        // 课程名干净，不带 ★
        assertEquals("数据库技术", row.courseName)
        // 类型信息没丢，只是搬了地方
        assertTrue("备注应记录课程类型", row.note?.contains("讲课") == true)
    }

    // ---------------------------------------------------------------- 周次

    @Test
    fun `单双周只作用于紧邻的那段范围`() {
        val row = plan().rows.first { it.courseName.contains("AI辅助编程基础") && it.periodStart == 1 }
        // 原始文本是 `4-6周(双),7-16周`：正确结果是 {4,6} ∪ {7..16}
        // 如果 (双) 被当成整门课的属性，7-16 周会全部消失
        val weeks = row.weekNumbers?.toSet() ?: emptySet()
        assertTrue("4、6 应在", 4 in weeks && 6 in weeks)
        assertTrue("7..16 应全在", (7..16).all { it in weeks })
        assertFalse("5 不应在（它是单周）", 5 in weeks)
        assertFalse("3 不应在", 3 in weeks)
    }

    @Test
    fun `多段周次取并集`() {
        val row = plan().rows.first { it.courseName.contains("大学英语") }
        // `1-2周,4-16周` → {1,2,4,...,16}，注意 3 周没有课
        val weeks = row.weekNumbers?.toSet() ?: emptySet()
        assertTrue(weeks.containsAll(listOf(1, 2, 4, 16)))
        assertFalse("第 3 周没有英语课", 3 in weeks)
    }

    @Test
    fun `分散周次也能解析`() {
        val rows = plan().rows.filter { it.courseName.contains("操作系统") }
        // 两门同名排课，同在周六下午 6-8 节。PDF 只在第一门上标了节次，
        // 第二门靠同格继承 —— 否则那门会报"缺节次"而被当成坏数据
        assertEquals(2, rows.size)
        rows.forEach {
            assertEquals("两门都该落在 6-8 节", 6, it.periodStart)
            assertEquals(8, it.periodEnd)
        }
        val early = rows.first { it.weekNumbers?.contains(1) == true }
        assertEquals((1..9).toList() + (14..16).toList(), early.weekNumbers)
        val late = rows.first { it.weekNumbers?.contains(10) == true }
        assertEquals(listOf(10, 11, 12, 13), late.weekNumbers)
    }

    // ---------------------------------------------------------------- 其他课程

    @Test
    fun `其他课程区被单独解析`() {
        val others = plan().rows.filter { it.note?.contains("其他课程") == true }
        assertEquals(2, others.size)
        val safety = others.firstOrNull { it.courseName.contains("国家安全教育") }
        assertNotNull("国家安全教育没解出来", safety)
        requireNotNull(safety)
        assertEquals("俞薇薇", safety.teacher)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16), safety.weekNumbers)
    }

    @Test
    fun `其他课程没有上课时间会报错而不是静默丢弃`() {
        val safety = plan().rows.first { it.courseName.contains("国家安全教育") }
        // 没有星期/节次 → 报错，用户看得到并手动补。
        // 静默丢弃会让用户以为导全了，那更糟。
        assertTrue(safety.issues.any { it.level == IssueLevel.ERROR })
        assertTrue(safety.hasError)
    }

    // ---------------------------------------------------------------- 端到端

    @Test
    fun `整份课表跑完导入方案`() {
        val p = plan()
        // 15 行里只有 2 门「其他课程」无时间 → 2 行带错（用户能在预览页
        // 看到并手动补），其余 13 行干净。
        // 操作系统那两门同在 6-8 节，节次靠同格继承，不再算错。
        val ok = p.rows.filter { !it.hasError }
        assertEquals("无错误的课程数", 13, ok.size)
        // 类型符号不该留在任何课程名里
        assertTrue(
            "课程名仍带 ★",
            p.rows.none { it.courseName.contains('★') || it.courseName.contains('■') },
        )
    }

    @Test
    fun `同格的课继承节次而不是报缺节次`() {
        // 同一时段连续排多门课时，PDF 只给第一门标节次。
        // 后面那些必须继承，否则会报"缺节次"——
        // 而用户看到的是"有一行有问题"，根本不知道那是一整门完整的课
        val rows = plan().rows.filter { it.courseName.contains("操作系统") }
        assertEquals(2, rows.size)
        rows.forEach { assertTrue("节次不该为空", it.periodStart != null) }
    }

    fun `真正没有节次参照的仍然报错`() {
        // 「其他课程」区不在任何时段里，没有可继承的节次 —— 必须报错让用户补。
        // 伪造一个节次会让课表凭空多出一节课，而这种错误在周视图上看不出来
        val others = plan().rows.filter {
            it.note?.contains("其他课程") == true && it.periodStart == null
        }
        assertEquals(2, others.size)
        others.forEach {
            assertTrue(
                "应报缺节次",
                it.issues.any { i -> i.message.contains("节次") },
            )
        }
    }

    @Test
    fun `罗马数字课程名能正确解出`() {
        val row = plan().rows.first { it.courseName.contains("大学英语") }
        // Ⅰ 是全角罗马数字，不能被当成分隔符或噪声
        assertTrue(row.courseName.contains("Ⅰ"))
    }

    @Test
    fun `格式错误的文件给出可读错误`() {
        val junk = "这不是 PDF".toByteArray()
        val e = runCatching { PdfReader.firstPage(junk) }.exceptionOrNull()
        assertTrue("应抛 PdfFormatException，实际 ${e}", e is PdfFormatException)
        assertTrue("错误信息应可读", (e as? PdfFormatException)?.message?.isNotBlank() == true)
    }

    @Test
    fun `空文件给出可读错误`() {
        val e = runCatching { PdfReader.firstPage(ByteArray(0)) }.exceptionOrNull()
        assertTrue(e is PdfFormatException)
    }

    // ---------------------------------------------------------------- 表格版周数解析

    /**
     * 表格版 PDF 的周数正则必须认得连字符区间。
     *
     * 这个 bug 曾经真实存在：重复组只认逗号，`1-16周` 全部匹配失败 →
     * 周次列留空 → 下游 `weeks ?: ALL` 把课程变成"全 30 周"，
     * 用户的课表是错的而且没有任何报错。
     */
    @Test
    fun `表格版周数正则认得连字符区间`() {
        val re = PdfTimetable.CELL_WEEKS
        listOf("1-16周", "1~16周", "1－16周", "3周", "1,3,5周").forEach { raw ->
            val m = re.find(raw)
            assertNotNull("应匹配 $raw", m)
            assertEquals(raw, m!!.groupValues[1].trim())
        }
    }

    @Test
    fun `表格版周数正则一次取全多段`() {
        val m = PdfTimetable.CELL_WEEKS.find("4-6周(双),7-16周")
        assertNotNull("多段周次应整体匹配", m)
        // 只截第一段会丢掉 7-16 周，下游并集就不完整
        assertEquals("4-6周(双),7-16周", m!!.groupValues[1].trim())
    }

    @Test
    fun `表格版周数正则不误伤非周数文本`() {
        assertNull(PdfTimetable.CELL_WEEKS.find("数据结构"))
        assertNull(PdfTimetable.CELL_WEEKS.find("教师:张三"))
    }

    @Test
    fun `表格版周数正则不会把后面的教室吞进来`() {
        val m = PdfTimetable.CELL_WEEKS.find("1-16周 教一205")
        assertNotNull(m)
        assertEquals("1-16周", m!!.groupValues[1].trim())
    }
}
