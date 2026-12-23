package cn.campuslink.app.data.import

import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.timetable.WeekRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 导入引擎单元测试。
 *
 * 为什么这里值得写测试：解析器属于"数据看着有值、其实全错"的高危区。
 * 典型例子 —— `第1-2节` 里的 `1-2` 被当成周次区间，于是整门课变成
 * "只上第 1、2 周"。它不报错、不崩、界面上有值，只是全错。
 * 这类问题只能靠断言挡。
 */
class TimetableImportTest {

    // ------------------------------------------------------------------
    // CSV
    // ------------------------------------------------------------------

    @Test
    fun `UTF-8 CSV 正常解析`() {
        val csv = "课程名,星期,开始节次,结束节次,周次,教室\n高等数学,周一,1,2,1-16周,教三201\n"
        val sheet = TimetableImport.read("t.csv", csv.toByteArray(Charsets.UTF_8))

        assertEquals("CSV", sheet.fileType)
        assertEquals("UTF-8", sheet.encoding)
        assertEquals(listOf("课程名", "星期", "开始节次", "结束节次", "周次", "教室"), sheet.headers)
        assertEquals(1, sheet.rows.size)
        assertEquals("高等数学", sheet.rows[0][0])
    }

    @Test
    fun `GBK 编码的 CSV 能被识别`() {
        val csv = "课程名,星期,开始节次,结束节次\n大学物理,周二,3,4\n"
        val bytes = csv.toByteArray(Charset.forName("GBK"))

        val sheet = TimetableImport.read("t.csv", bytes)
        assertEquals("GB18030", sheet.encoding)
        // 关键：解出来必须是中文，不能是乱码
        assertEquals("课程名", sheet.headers[0])
        assertEquals("大学物理", sheet.rows[0][0])
    }

    @Test
    fun `带引号且字段内含换行`() {
        val csv = "课程名,星期,开始节次,备注\n\"程序设计, 上机\",周三,5,\"第一行\n第二行\"\n"
        val sheet = TimetableImport.read("t.csv", csv.toByteArray(Charsets.UTF_8))

        assertEquals(1, sheet.rows.size)
        assertEquals("程序设计, 上机", sheet.rows[0][0])
        assertEquals("第一行\n第二行", sheet.rows[0][3])
    }

    @Test
    fun `制表符分隔也能识别`() {
        val tsv = "课程名\t星期\t开始节次\n线性代数\t周四\t7\n"
        val sheet = TimetableImport.read("t.csv", tsv.toByteArray(Charsets.UTF_8))
        assertEquals("线性代数", sheet.rows[0][0])
        assertEquals(3, sheet.rows[0].size)
    }

    @Test
    fun `表头不在第一行时能自动定位`() {
        val csv = buildString {
            appendLine("2026 春季学期 学生课表")
            appendLine("学号：20230001")
            appendLine()
            appendLine("课程名,星期,开始节次,结束节次")
            appendLine("离散数学,周五,3,4")
        }
        val sheet = TimetableImport.read("t.csv", csv.toByteArray(Charsets.UTF_8))
        assertEquals("课程名", sheet.headers[0])
        assertEquals(1, sheet.rows.size)
        assertEquals("离散数学", sheet.rows[0][0])
    }

    /**
     * 没有表头时**不能把第一行数据当表头吃掉**。
     *
     * 吃掉一行的后果是"课表少了一门课"，而用户在界面上完全看不出来 ——
     * 比"让用户手动指一遍列"严重得多。
     */
    @Test
    fun `无表头文件不会吞掉第一行数据`() {
        val csv = "高等数学,周一,1,2\n大学物理,周二,3,4\n"
        val sheet = TimetableImport.read("t.csv", csv.toByteArray(Charsets.UTF_8))

        assertEquals(listOf("第 1 列", "第 2 列", "第 3 列", "第 4 列"), sheet.headers)
        assertEquals(2, sheet.rows.size)
        assertEquals("高等数学", sheet.rows[0][0])
        assertEquals("大学物理", sheet.rows[1][0])
    }

    // ------------------------------------------------------------------
    // XLSX
    // ------------------------------------------------------------------

    @Test
    fun `XLSX 共享字符串与数值单元格`() {
        val xlsx = buildXlsx(
            shared = listOf("课程名", "星期", "开始节次", "结束节次", "数据结构", "周一"),
            sheetRows = listOf(
                """<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c><c r="D1" t="s"><v>3</v></c></row>""",
                """<row r="2"><c r="A2" t="s"><v>4</v></c><c r="B2" t="s"><v>5</v></c><c r="C2"><v>1.0</v></c><c r="D2"><v>2</v></c></row>""",
            ),
        )
        val sheet = TimetableImport.read("t.xlsx", xlsx)

        assertEquals("XLSX", sheet.fileType)
        assertEquals("课程名", sheet.headers[0])
        assertEquals("数据结构", sheet.rows[0][0])
        // Excel 读出来的 1.0 必须归一成 1，否则节次解析会全挂
        assertEquals("1", sheet.rows[0][2])
        assertEquals("2", sheet.rows[0][3])
    }

    @Test
    fun `XLSX 内联字符串与跳列`() {
        val xlsx = buildXlsx(
            shared = emptyList(),
            sheetRows = listOf(
                """<row r="1"><c r="A1" t="inlineStr"><is><t>课程名</t></is></c><c r="C1" t="inlineStr"><is><t>星期</t></is></c></row>""",
                """<row r="2"><c r="A2" t="inlineStr"><is><t>操作系统</t></is></c><c r="C2" t="inlineStr"><is><t>周三</t></is></c></row>""",
            ),
        )
        val sheet = TimetableImport.read("t.xlsx", xlsx)
        assertEquals(3, sheet.headers.size)
        assertEquals("", sheet.headers[1]) // B 列不存在，补空
        assertEquals("周三", sheet.rows[0][2])
    }

    @Test(expected = ImportException::class)
    fun `损坏的 xlsx 给出明确错误`() {
        TimetableImport.read("t.xlsx", byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00))
    }

    @Test(expected = ImportException::class)
    fun `老式 xls 明确拒绝`() {
        val header = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())
        TimetableImport.read("old.xls", header + ByteArray(64))
    }

    // ------------------------------------------------------------------
    // 字段解析 —— 这一组是最容易静默出错的地方
    // ------------------------------------------------------------------

    @Test
    fun `星期解析覆盖常见写法`() {
        assertEquals(1, TimetableImport.parseDayOfWeek("周一"))
        assertEquals(1, TimetableImport.parseDayOfWeek("星期一"))
        assertEquals(1, TimetableImport.parseDayOfWeek("礼拜一"))
        assertEquals(1, TimetableImport.parseDayOfWeek("1"))
        assertEquals(1, TimetableImport.parseDayOfWeek("1.0"))
        assertEquals(7, TimetableImport.parseDayOfWeek("周日"))
        assertEquals(7, TimetableImport.parseDayOfWeek("星期天"))
        assertEquals(3, TimetableImport.parseDayOfWeek("Wednesday"))
        assertEquals(5, TimetableImport.parseDayOfWeek("Fri"))
        assertNull(TimetableImport.parseDayOfWeek(""))
        assertNull(TimetableImport.parseDayOfWeek("随便什么"))
        assertNull(TimetableImport.parseDayOfWeek("8"))
    }

    @Test
    fun `节次解析覆盖常见写法`() {
        assertEquals(1 to 2, TimetableImport.parsePeriods("1-2"))
        assertEquals(1 to 2, TimetableImport.parsePeriods("第1-2节"))
        assertEquals(3 to 3, TimetableImport.parsePeriods("第3节"))
        assertEquals(1 to 2, TimetableImport.parsePeriods("0102")) // 教务系统四位写法
        assertEquals(3 to 4, TimetableImport.parsePeriods("0304"))
        assertEquals(1 to 3, TimetableImport.parsePeriods("1,3"))
        assertEquals(1 to 2, TimetableImport.parsePeriods("1~2"))
        assertEquals(1 to 2, TimetableImport.parsePeriods("第1—2节"))
        assertNull(TimetableImport.parsePeriods(""))
    }

    /**
     * 回归测试：`第1-2节` 里的 `1-2` **不能**被当成周次。
     *
     * 这是实现时真实踩到的坑 —— 整门课会变成"只上第 1、2 周"，
     * 界面上看不出任何异常。
     */
    @Test
    fun `节次区间不会被误读成周次`() {
        val composite = TimetableImport.parseComposite("星期一第1-2节")
        assertEquals(1, composite.day)
        assertEquals(1 to 2, composite.periods)
        assertNull("没有周次信息时不应凭空造一个", composite.weeks)
    }

    @Test
    fun `周次解析各种写法`() {
        assertEquals(
            TimetableImport.WeekPattern.CUSTOM to (1..16).toList(),
            TimetableImport.parseWeeks("1-16周"),
        )
        assertEquals(
            TimetableImport.WeekPattern.CUSTOM to (1..16).toList(),
            TimetableImport.parseWeeks("{1-16周}"),
        )
        // `(单)` 只修饰紧邻的范围，不代表整门课 → 1..16 里的奇数
        assertEquals(
            TimetableImport.WeekPattern.CUSTOM to (1..16).filter { it % 2 == 1 },
            TimetableImport.parseWeeks("1-16周(单)"),
        )
        // 没有范围时，单双才升级为整门课的模式
        assertEquals(TimetableImport.WeekPattern.EVEN to null, TimetableImport.parseWeeks("双周"))
        assertEquals(TimetableImport.WeekPattern.ODD to null, TimetableImport.parseWeeks("单周"))
        assertEquals(TimetableImport.WeekPattern.ALL to null, TimetableImport.parseWeeks("全周"))
        assertEquals(
            TimetableImport.WeekPattern.CUSTOM to listOf(1, 3, 5),
            TimetableImport.parseWeeks("1,3,5周"),
        )
        // 多段混合：每段独立解释后取并集
        assertEquals(
            TimetableImport.WeekPattern.CUSTOM to ((4..6).filter { it % 2 == 0 } + (7..16)).toSet().sorted(),
            TimetableImport.parseWeeks("4-6周(双),7-16周"),
        )
        // 枚举铺满整学期（到 MAX_WEEK）才退化回 ALL，
        // 不在界面上显示成一长串自定义周次
        assertEquals(
            TimetableImport.WeekPattern.ALL to null,
            TimetableImport.parseWeeks((1..WeekRules.MAX_WEEK).joinToString(",") + "周"),
        )
        // 差一周都不退化：少的那一周是"没有课"
        assertEquals(
            TimetableImport.WeekPattern.CUSTOM to (1 until WeekRules.MAX_WEEK).toList(),
            TimetableImport.parseWeeks((1 until WeekRules.MAX_WEEK).joinToString(",") + "周"),
        )
        assertNull(TimetableImport.parseWeeks(""))
    }

    @Test
    fun `合并列解析`() {
        val a = TimetableImport.parseComposite("星期一第1-2节{1-16周}")
        assertEquals(1, a.day)
        assertEquals(1 to 2, a.periods)
        assertEquals(TimetableImport.WeekPattern.CUSTOM to (1..16).toList(), a.weeks)

        val b = TimetableImport.parseComposite("周三5-6节")
        assertEquals(3, b.day)
        assertEquals(5 to 6, b.periods)
        assertNull(b.weeks)

        val c = TimetableImport.parseComposite("1-16周 周二 3-4节")
        assertEquals(2, c.day)
        assertEquals(3 to 4, c.periods)
        assertEquals(TimetableImport.WeekPattern.CUSTOM to (1..16).toList(), c.weeks)

        val d = TimetableImport.parseComposite("周一第3节")
        assertEquals(1, d.day)
        assertEquals(3 to 3, d.periods)
    }

    // ------------------------------------------------------------------
    // 列映射
    // ------------------------------------------------------------------

    @Test
    fun `表头同义词映射`() {
        val mapping = TimetableImport.suggestMapping(
            listOf("课程名称", "上课星期", "起始节次", "结束节次", "上课周次", "上课地点", "任课教师"),
        )
        assertEquals(0, mapping[ImportField.COURSE_NAME])
        assertEquals(1, mapping[ImportField.DAY_OF_WEEK])
        assertEquals(2, mapping[ImportField.PERIOD_START])
        assertEquals(3, mapping[ImportField.PERIOD_END])
        assertEquals(4, mapping[ImportField.WEEKS])
        assertEquals(5, mapping[ImportField.CLASSROOM])
        assertEquals(6, mapping[ImportField.TEACHER])
    }

    @Test
    fun `一列只归一个字段`() {
        // 「上课时间」既像 COMPOSITE 又像 START_TIME，不能两个都占
        val mapping = TimetableImport.suggestMapping(listOf("课程名", "上课时间"))
        val owners = mapping.entries.filter { it.value == 1 }.map { it.key }
        assertEquals(1, owners.size)
    }

    @Test
    fun `怪表头可以手动指定映射`() {
        val sheet = RawSheet(
            headers = listOf("A", "B", "C", "D"),
            rows = listOf(listOf("高等数学", "周一", "1-2节", "教三201")),
            encoding = "UTF-8",
            fileType = "CSV",
        )
        // 表头认不出来 → 自动映射为空，用户手动指定
        assertTrue(TimetableImport.suggestMapping(sheet.headers).isEmpty())

        val manual = mapOf(
            ImportField.COURSE_NAME to 0,
            ImportField.DAY_OF_WEEK to 1,
            ImportField.PERIOD_START to 2,
            ImportField.CLASSROOM to 3,
        )
        val plan = TimetableImport.plan(sheet, manual)
        assertEquals(0, plan.tableIssues.count { it.level == IssueLevel.ERROR })
        assertEquals(1, plan.rows.size)
        assertEquals("高等数学", plan.rows[0].courseName)
        assertEquals(1, plan.rows[0].dayOfWeek)
        assertEquals("教三201", plan.rows[0].classroom)
    }

    // ------------------------------------------------------------------
    // 校验 / 去重 / 冲突
    // ------------------------------------------------------------------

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

    @Test
    fun `缺课程名与无法识别的星期判为 ERROR`() {
        val plan = TimetableImport.plan(
            sheetOf(
                listOf("", "周一", "1", "2", "1-16周", ""),
                listOf("大学英语", "随便什么", "3", "4", "1-16周", ""),
            ),
            fullMapping,
        )
        assertEquals(2, plan.errorCount)
        assertTrue(plan.rows[0].issues.any { it.code == "COURSE_IMPORT_NAME_MISSING" })
        assertTrue(plan.rows[1].issues.any { it.code == "COURSE_IMPORT_DAY_UNRECOGNIZED" })
        assertTrue(plan.defaultImportable.isEmpty())
    }

    @Test
    fun `节次颠倒判为 ERROR 而不是静默修正`() {
        val plan = TimetableImport.plan(
            sheetOf(listOf("概率论", "周二", "5", "3", "1-16周", "")),
            fullMapping,
        )
        assertEquals(1, plan.errorCount)
        assertTrue(plan.rows[0].issues.any { it.code == "COURSE_IMPORT_PERIOD_REVERSED" })
    }

    @Test
    fun `节次超出范围判为 ERROR`() {
        val plan = TimetableImport.plan(
            sheetOf(listOf("体育", "周三", "1", "99", "1-16周", "")),
            fullMapping,
        )
        assertEquals(1, plan.errorCount)
    }

    @Test
    fun `文件内重复只标一次`() {
        val plan = TimetableImport.plan(
            sheetOf(
                listOf("大学物理", "周四", "1", "2", "1-16周", "教三201"),
                listOf("大学物理", "周四", "1", "2", "1-16周", "教三201"),
            ),
            fullMapping,
        )
        assertEquals(0, plan.errorCount)
        assertEquals(1, plan.duplicateCount)
        assertNull(plan.rows[0].duplicateOf)
        assertEquals(0, plan.rows[1].duplicateOf)
        assertEquals(1, plan.defaultImportable.size)
    }

    @Test
    fun `与本地课表时间冲突会标出来`() {
        val existing = listOf(entry("e1", day = 1, ps = 1, pe = 2, pattern = "ALL"))
        val plan = TimetableImport.plan(
            sheetOf(listOf("线性代数", "周一", "2", "3", "1-16周", "")),
            fullMapping,
            existing,
        )
        assertEquals(1, plan.conflictCount)
        assertEquals("e1", plan.rows[0].conflictWith)
        assertTrue(plan.rows[0].issues.any { it.level == IssueLevel.WARNING })
    }

    /**
     * 单周课与双周课排同一时段**不算**冲突。
     * 漏掉这条会让正常课表被报出一堆假冲突，用户从此不看警告。
     */
    @Test
    fun `单周与双周不算冲突`() {
        val existing = listOf(entry("e1", day = 2, ps = 1, pe = 2, pattern = "ODD"))
        val plan = TimetableImport.plan(
            sheetOf(listOf("形势与政策", "周二", "1", "2", "双周", "")),
            fullMapping,
            existing,
        )
        assertEquals(0, plan.conflictCount)
    }

    @Test
    fun `周次无交集不算冲突`() {
        val existing = listOf(
            entry("e1", day = 3, ps = 1, pe = 2, pattern = "CUSTOM", weeks = listOf(1, 2, 3)),
        )
        val plan = TimetableImport.plan(
            sheetOf(listOf("通识课", "周三", "1", "2", "8-10周", "")),
            fullMapping,
            existing,
        )
        assertEquals(0, plan.conflictCount)
    }

    @Test
    fun `缺必需列给出整表级错误`() {
        val sheet = RawSheet(
            headers = listOf("课程名"),
            rows = listOf(listOf("高等数学")),
            encoding = "UTF-8",
            fileType = "CSV",
        )
        val plan = TimetableImport.plan(sheet, mapOf(ImportField.COURSE_NAME to 0))
        assertTrue(plan.tableIssues.any { it.level == IssueLevel.ERROR })
    }

    // 周次集合的相交判定已迁到 WeekRules，测试见 TimetableRulesTest
    // ------------------------------------------------------------------
    // 落库
    // ------------------------------------------------------------------

    @Test
    fun `转成条目时带上来源与待同步状态`() {
        val plan = TimetableImport.plan(
            sheetOf(listOf("编译原理", "周五", "3", "4", "1-16周", "教五101")),
            fullMapping,
        )
        val e = TimetableImport.toEntry(plan.rows[0], termId = "TRM-2026S", source = "IMPORT_CSV")

        assertEquals("编译原理", e.courseName)
        assertEquals("TRM-2026S", e.termId)
        assertEquals(5, e.dayOfWeek)
        assertEquals(3, e.periodStart)
        assertEquals(4, e.periodEnd)
        assertEquals("CUSTOM", e.weekPattern)
        assertEquals("1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16", e.weekNumbers)
        assertEquals("教五101", e.classroomRaw)
        assertEquals("IMPORT_CSV", e.source)
        assertEquals("PENDING_UPLOAD", e.syncState)
        assertTrue(e.entryId.startsWith("TTE-"))
    }

    @Test
    fun `合并列整列即可导入`() {
        val sheet = RawSheet(
            headers = listOf("课程名", "时间"),
            rows = listOf(listOf("马克思主义基本原理", "星期一第1-2节{1-16周}")),
            encoding = "UTF-8",
            fileType = "CSV",
        )
        val plan = TimetableImport.plan(
            sheet,
            mapOf(ImportField.COURSE_NAME to 0, ImportField.COMPOSITE to 1),
        )
        assertEquals(0, plan.tableIssues.size)
        assertEquals(0, plan.errorCount)
        val r = plan.rows[0]
        assertEquals(1, r.dayOfWeek)
        assertEquals(1, r.periodStart)
        assertEquals(2, r.periodEnd)
        assertEquals(TimetableImport.WeekPattern.CUSTOM, r.weekPattern)
        assertEquals(16, r.weekNumbers?.size)
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    private fun entry(
        id: String,
        day: Int,
        ps: Int,
        pe: Int,
        pattern: String,
        weeks: List<Int>? = null,
    ) = LocalEntry(
        entryId = id,
        termId = "TRM-2026S",
        courseCode = "C",
        courseName = "既有课程",
        teachingClassCode = null,
        teacherName = null,
        dayOfWeek = day,
        periodStart = ps,
        periodEnd = pe,
        startTime = null,
        endTime = null,
        weekPattern = pattern,
        weekNumbers = weeks?.joinToString(","),
        classroomRaw = null,
        note = null,
        color = null,
        source = "MANUAL",
        serverVersion = 0,
        syncState = "SYNCED",
        updatedAt = 0L,
        deletedAt = null,
    )

    /** 在内存里拼一个最小可用的 xlsx */
    private fun buildXlsx(
        shared: List<String>,
        sheetRows: List<String>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            put(
                "xl/sharedStrings.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                   <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                   ${shared.joinToString("") { "<si><t>${it.xmlEscape()}</t></si>" }}
                   </sst>""",
            )
            put(
                "xl/worksheets/sheet1.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
                   <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                   <sheetData>${sheetRows.joinToString("")}</sheetData>
                   </worksheet>""",
            )
        }
        return out.toByteArray()
    }

    private fun String.xmlEscape(): String =
        replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
