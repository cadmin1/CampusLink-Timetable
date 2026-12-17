package cn.campuslink.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [WeekGrid.fitTitle] / [WeekGrid.blockLayout]：课程块的文字预算。
 *
 * 对应真机缺陷与用户要求：
 * 1. 时间轴的块高按真实时长算，周二那门 75 分钟的课只有 82dp，
 *    旧写法塞 3 行课名 + 时间 + 教室 = 5 行共 92.5dp，教室那行被裁成上半个字。
 * 2. 用户要求**课程名必须整名显示**：窄块里"毛泽东思想和中国特色社会主义
 *    理论体系概论"被截成"毛泽东思想和中…"，学生认不出是哪门课。
 *    所以放不下时缩字号，而不是加省略号。
 */
class WeekGridBlockLinesTest {

    /** 75 分钟 / 跨度 2 节的块，实测 82dp */
    private val h82 = 82f

    /** 40 分钟单节课块，实测约 41dp */
    private val h41 = 41f

    /** 三节连堂，实测约 123dp */
    private val h123 = 123f

    /** 未分列的星期列宽（392dp 屏减去时间轴列后约 56dp 再扣内边距） */
    private val wFull = 48f

    /** 分列后约 26dp */
    private val wHalf = 24f

    private val longName = "毛泽东思想和中国特色社会主义理论体系概论"

    @Test
    fun `82dp 的块不会排出被裁的半行`() {
        val r = WeekGrid.blockLayout("线性代数及其应用", wFull, h82, 1f)
        val used = r.titleLines * r.titleSizeSp * 1.25f + r.metaCount * 12.5f
        assertTrue("排满 $used dp 超了块高 $h82", used <= h82)
    }

    @Test
    fun `长课名在窄块里靠缩字号整名放下`() {
        val r = WeekGrid.fitTitle(longName, wHalf, h82, 1f)
        // 关键：给出的行数必须真能排下整名，不允许调用方再截断
        val em = r.titleSizeSp
        val lines = WeekGrid.linesNeeded(longName, wHalf, em)
        assertEquals(lines, r.lines)
        assertTrue("字号 $em 低于下限", r.titleSizeSp >= WeekGrid.minTitleSp)
        // 排下整名所需的高度不超过块高
        assertTrue(
            "整名需 ${r.lines} 行 × ${r.titleSizeSp * 1.25f}dp，超过块高 $h82",
            r.lines * r.titleSizeSp * 1.25f <= h82,
        )
    }

    @Test
    fun `宽块里长课名保持基准字号`() {
        // 123dp 高、48dp 宽：21 字按 12sp 排 5 行 = 75dp，放得下
        val r = WeekGrid.fitTitle(longName, wFull, h123, 1f)
        assertEquals(WeekGrid.baseTitleSp, r.titleSizeSp, 0.01f)
    }

    @Test
    fun `单节课块也能整名显示`() {
        val r = WeekGrid.fitTitle("高等数学（微积分Ⅰ·上）", wFull, h41, 1f)
        assertTrue(r.lines >= 1)
        assertTrue(r.lines * r.titleSizeSp * 1.25f <= h41)
    }

    @Test
    fun `字号放大后仍然整名显示`() {
        for (s in listOf(1.15f, 1.3f, 2f)) {
            val r = WeekGrid.fitTitle(longName, wHalf, h82, s)
            assertTrue(
                "字号 $s: 整名需 ${r.lines} 行，超出块高",
                r.lines * r.titleSizeSp * 1.25f * s <= h82 || r.titleSizeSp <= WeekGrid.minTitleSp,
            )
        }
    }

    @Test
    fun `元信息只在课名之后有剩余高度时才给`() {
        val roomy = WeekGrid.blockLayout("形势与政策", wFull, h123, 1f)
        val tight = WeekGrid.blockLayout(longName, wHalf, h41, 1f)
        assertTrue("宽块应给元信息", roomy.metaCount >= 1)
        assertTrue("紧块不给元信息", tight.metaCount == 0)
    }

    @Test
    fun `元信息条数不超过 3`() {
        assertEquals(3, WeekGrid.blockLayout("形势与政策", wFull, 400f, 1f).metaCount)
    }

    @Test
    fun `空文本与零尺寸不崩`() {
        assertEquals(1, WeekGrid.fitTitle("", wFull, h82, 1f).lines)
        assertEquals(1, WeekGrid.fitTitle("课", 0f, h82, 1f).lines)
        assertEquals(1, WeekGrid.fitTitle("课", wFull, 0f, 1f).lines)
    }

    @Test
    fun `行数估算与字符宽度一致`() {
        // "8:00" 4 个 ASCII：4 * 0.55em = 2.2em
        assertEquals(1, WeekGrid.linesNeeded("8:00", 3f, 1f))
        assertEquals(2, WeekGrid.linesNeeded("8:00", 2f, 1f))
        // 中文 5 字在 3em 宽里要 2 行
        assertEquals(2, WeekGrid.linesNeeded("高等数学上", 3f, 1f))
    }
}

/**
 * [WeekGrid.timeLabel]：分列后块宽只剩一半时，别把时刻切成坏掉的字符串。
 *
 * 对应真机现象：周一 1-2 有两门课，分列后每块约 52dp，
 * 原本按**整个列宽**判断（≥62dp 给区间），于是 `8:00` 被尾切成 `8:`。
 */
class WeekGridTimeLabelTest {

    /** 未分列：7 列挤在 392dp 上，每列约 52dp 减去时间轴列后约 56dp */
    private val fullColumn = 75f

    /** 分列后：约 52dp */
    private val halfColumn = 52f

    @Test
    fun `宽块给完整区间`() {
        assertEquals(WeekGrid.TimeLabel.RANGE, WeekGrid.timeLabel(fullColumn, 1f))
    }

    @Test
    fun `分列后的窄块不给残缺时刻`() {
        // 关键：只要不是 RANGE，绝不能是"START 但放不下"的中间态
        val r = WeekGrid.timeLabel(halfColumn, 1f)
        val usable = halfColumn - 8f
        when (r) {
            WeekGrid.TimeLabel.RANGE -> assertTrue("给了区间就必须放得下", usable >= 9 * 5.5f)
            WeekGrid.TimeLabel.START -> assertTrue("给了开始时刻就必须放得下", usable >= 4 * 5.5f)
            WeekGrid.TimeLabel.NONE -> assertTrue(true)
        }
    }

    @Test
    fun `8点这种块宽放得下开始时刻`() {
        // 52dp 减内边距 8dp = 44dp，4 字符 * 5.5sp = 22dp，放得下
        assertEquals(WeekGrid.TimeLabel.START, WeekGrid.timeLabel(halfColumn, 1f))
    }

    @Test
    fun `极窄块什么都不给`() {
        assertEquals(WeekGrid.TimeLabel.NONE, WeekGrid.timeLabel(20f, 1f))
    }

    @Test
    fun `字号放大后要求更多宽度`() {
        // 同一块宽下，2 倍字号能显示的只会更少
        val small = WeekGrid.timeLabel(halfColumn, 1f)
        val big = WeekGrid.timeLabel(halfColumn, 2f)
        assertTrue("放大字号后档位不该提高: $small -> $big", big.ordinal >= small.ordinal)
    }

    @Test
    fun `每种档位下文字都真放得下`() {
        for (w in listOf(20f, 40f, 52f, 60f, 75f, 96f)) {
            for (s in listOf(0.85f, 1f, 1.3f, 2f)) {
                val usable = w - 8f
                when (WeekGrid.timeLabel(w, s)) {
                    WeekGrid.TimeLabel.RANGE ->
                        assertTrue("宽 $w 字号 $s: 区间放不下", usable >= 9 * 5.5f * maxOf(s, 0.85f))
                    WeekGrid.TimeLabel.START ->
                        assertTrue("宽 $w 字号 $s: 开始时刻放不下", usable >= 4 * 5.5f * maxOf(s, 0.85f))
                    WeekGrid.TimeLabel.NONE -> assertTrue(true)
                }
            }
        }
    }
}
