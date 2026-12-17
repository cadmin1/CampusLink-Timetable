package cn.campuslink.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 周视图网格的尺寸规则。
 *
 * ## 为什么需要一套"随字号变"的规则
 *
 * 时间轴列宽原来是写死的 dp（36dp / 44dp），注释里的标定依据是
 * "36dp 刚好放下 10sp 的 10:00"。这个标定只在 **fontScale = 1.0** 成立：
 * 字号放大后 sp 换算成像素变多，而 dp 宽度不变，于是必然溢出。
 *
 * 真机实测（Redmi K30，392dp 宽）：1.3× 时时间轴的 `10:00` 就折成
 * `10:0` / `0` 两行，课程块里的 `8:00-9:40` 被裁成 `8:00-9`；
 * 2.0× 时每格只剩一个字。而 docs 里"1.3× 无溢出截断"的结论
 * 是在固定密度下测的，不成立。
 *
 * ## 为什么是线性缩放
 *
 * 文字宽度随 `fontScale` 线性增长，dp 布局宽度不随之变化，
 * 所以"所需宽度 = 基准宽度 × fontScale"是准确的模型，不是拍系数。
 *
 * ## 为什么还要上限保护
 *
 * 只放大不封顶的话，2.0× 时时间轴列会吃掉半屏 —— 列宽本来就只有 45dp 上下
 * （360dp 排 7 天）。所以列宽封在 [maxGutterScale]，
 * 超出的部分靠**降级内容**吸收（见 [hugeFontThreshold] / [largeFontThreshold]）。
 */
object WeekGrid {
    /** 网格样式（有时间轴列）的基准列宽 */
    const val gutterWithSchedule = 36f
    /** 网格样式（不显示时间）的基准列宽 */
    const val gutterNoSchedule = 28f
    /** 时间轴样式的基准列宽 */
    const val gutterTimeline = 44f

    /** 时间轴列宽随字号放大的上限。再大就吃掉半屏 */
    const val maxGutterScale = 1.35f

    /** 超过此字号：课程块里的时间行不再画（它与时间轴列重复，且是挤爆的直接原因） */
    const val largeFontThreshold = 1.15f

    /** 超过此字号：连时间轴列的起止时刻也不画，只留节次号 */
    const val hugeFontThreshold = 1.35f

    /**
     * 时间轴列宽。
     *
     * @param baseDp 基准宽度，取上面三个常量之一
     * @param fontScale 系统字体缩放（`LocalDensity.current.fontScale`）
     */
    fun gutterWidth(baseDp: Float, fontScale: Float): Float =
        baseDp * fontScale.coerceIn(1f, maxGutterScale)

    /**
     * 单个星期列的宽度。**恒等式**：`gutter + colWidth * dayCount == maxWidth`
     * —— 网格必须正好铺满，否则右边会留白或被裁。
     */
    fun colWidth(maxWidthDp: Float, gutterDp: Float, dayCount: Int): Float =
        if (dayCount <= 0) 0f else (maxWidthDp - gutterDp) / dayCount

    /** 是否该隐藏课程块里的时间行 */
    fun hideBlockTime(fontScale: Float): Boolean = fontScale > largeFontThreshold

    /** 是否该连时间轴列的起止时刻一起隐藏（只保留节次号） */
    fun hideGutterTimes(fontScale: Float): Boolean = fontScale > hugeFontThreshold

    /**
     * 课程块里的时刻该显示成什么样。
     *
     * 分列（同一时段有两门课）之后块宽只有原来一半，`8:00-9:40` 会被尾切成
     * `8:00-9...`，再窄就只剩 `8:` —— 那不比不显示好，它看起来像坏掉的字符串。
     * 按**块宽是否真放得下**决定：放得下完整区间就给区间，放得下开始时刻就给
     * 开始时刻，都放不下就不画（时间轴列和详情页里还有）。
     *
     * @param blockWidthDp 课程块实际宽度（已扣除分列）
     */
    fun timeLabel(
        blockWidthDp: Float,
        fontScale: Float,
    ): TimeLabel {
        val scale = fontScale.coerceAtLeast(0.85f)
        val usable = blockWidthDp - blockHPaddingDp
        // 10sp 数字约 0.55em 宽，"8:00-9:40" 9 个字符、冒号略窄，按 0.5em 估
        val rangeW = 9f * metaCharWidthSp * scale
        val startW = 4f * metaCharWidthSp * scale
        return when {
            usable >= rangeW -> TimeLabel.RANGE
            usable >= startW -> TimeLabel.START
            else -> TimeLabel.NONE
        }
    }

    /** [timeLabel] 的三种结果 */
    enum class TimeLabel { RANGE, START, NONE }

    /**
     * 课程名必须**整名显示**，块里放不下就缩字号，不许用省略号截断。
     *
     * 原来固定 12sp + `maxLines` + `Ellipsis`，窄块里
     * "毛泽东思想和中国特色社会主义理论体系概论" 只剩 "毛泽东思想和中
     * 国…" —— 学生要靠这几个字认出是哪门课（毛概、马原、形策都长得很像），
     * 截断了等于没显示。
     *
     * 这里按"给定字号下这段文字在给定宽度、行数预算内能否排完"来定字号：
     * 从基准往下找第一个放得下的字号；找到最小字号还放不下，就继续加行
     * （行长跟着变短，行数反而更能容下），实在不行才允许超出块高由调用方
     * 自行滚动 —— 但**绝不截字**。
     *
     * 字宽按字符类别估算（中文 1em、ASCII 0.55em），纯 Kotlin 可测，
     * 不必把 Android 的文本引擎拖进单测。
     *
     * @param text 课程名
     * @param blockWidthDp 块宽（已扣内边距）
     * @param blockHeightDp 块高（已扣内边距）
     * @param fontScale 系统字体缩放
     */
    fun fitTitle(
        text: String,
        blockWidthDp: Float,
        blockHeightDp: Float,
        fontScale: Float,
    ): TitleFit {
        if (text.isBlank() || blockWidthDp <= 0f || blockHeightDp <= 0f) {
            return TitleFit(titleSizeSp = baseTitleSp, lines = 1)
        }
        var size = baseTitleSp
        while (size >= minTitleSp) {
            val lines = linesNeeded(text, blockWidthDp, size * fontScale)
            if (lines * lineHeightOf(size) * fontScale <= blockHeightDp) {
                return TitleFit(size, lines)
            }
            size -= stepSp
        }
        // 最小字号还放不下：保持最小字号并照实行数，由调用方决定是否滚动 ——
        // 但绝不截字
        val lines = linesNeeded(text, blockWidthDp, minTitleSp * fontScale)
        return TitleFit(minTitleSp, lines)
    }

    /** [fitTitle] 的结果 */
    data class TitleFit(val titleSizeSp: Float, val lines: Int)

    /**
     * 课程块的完整排版预算：课名占多少、还剩下几条元信息的位置。
     *
     * 课名优先——它是块里唯一要认的信息，时间和教室在时间轴列、
     * 详情页里都有。所以先把课名按块宽整名排下（必要时缩字号），
     * 剩下的高度才分给时间 / 教室 / 周次。
     *
     * @param blockWidthDp 块宽（已扣色条与内边距）
     * @param blockHeightDp 块高（已扣内边距）
     */
    fun blockLayout(
        text: String,
        blockWidthDp: Float,
        blockHeightDp: Float,
        fontScale: Float,
    ): BlockLayout {
        val fit = fitTitle(text, blockWidthDp, blockHeightDp, fontScale)
        val scale = fontScale.coerceAtLeast(0.85f)
        val consumed = fit.lines * fit.titleSizeSp * titleLineRatio * scale
        val metaRoom = ((blockHeightDp - consumed) / (metaLineHeightSp * scale)).toInt()
        return BlockLayout(fit.titleSizeSp, fit.lines, metaRoom.coerceIn(0, 3))
    }

    /** [blockLayout] 的结果 */
    data class BlockLayout(val titleSizeSp: Float, val titleLines: Int, val metaCount: Int)

    /**
     * 排下 [text] 需要的行数。
     *
     * 按字符折行、不处理英文单词边界：课表里中文课名占绝对多数，
     * 为个别英文课名引入断词逻辑不值得。
     *
     * @param emDp 当前字号下一个全角字符的宽度（dp）
     */
    fun linesNeeded(text: String, widthDp: Float, emDp: Float): Int {
        if (text.isEmpty() || widthDp <= 0f || emDp <= 0f) return 1
        var lines = 1
        var used = 0f
        for (ch in text) {
            if (ch == '\n') {
                lines++
                used = 0f
                continue
            }
            val w = emDp * emRatioOf(ch)
            if (used + w > widthDp && used > 0f) {
                lines++
                used = w
            } else {
                used += w
            }
        }
        return lines
    }

    /**
     * 字符宽度 / 字号。
     *
     * 中文、全角标点是 1em；ASCII 取 0.55em（"8:00" 里的数字和冒号比这还窄，
     * 估大一点只会让字号缩得更保守，不会挤爆）。
     */
    fun emRatioOf(ch: Char): Float = when {
        ch.code < 0x80 -> 0.55f
        ch == '　' -> 1f
        else -> 1f
    }

    private fun lineHeightOf(sizeSp: Float): Float = sizeSp * titleLineRatio

    /** 课名字号的基准值（见 [Tok.GridType.blockTitle]） */
    const val baseTitleSp = 12f

    /**
     * 课名字号的下限。
     *
     * 5.5sp 在 440dpi 屏上约 15px，是"还认得出来"的底：再小就不是显示，
     * 是装饰。分列后的窄块（约 25dp）里 21 字课名要靠这个下限才排得下。
     */
    const val minTitleSp = 5.5f
    /** 每次缩小的步长 */
    private const val stepSp = 0.5f
    /** 行高 / 字号，取 blockTitle 的 15/12 */
    private const val titleLineRatio = 1.25f

    /** 课程块左右内边距之和 */
    private const val blockHPaddingDp = 8f
    /** [Tok.GridType.blockMeta] 一个字符的估算宽度（sp） */
    private const val metaCharWidthSp = 5.5f

    /** [Tok.GridType.blockMeta] 的 lineHeight */
    private const val metaLineHeightSp = 12.5f
}

/**
 * 文字层级。
 *
 * ## 对比度是硬要求，不是审美偏好
 *
 * 之前次要信息用 `onSurfaceVariant.copy(alpha = 0.45f)` 之类的写法，
 * 看着"轻盈"，但实际对比度只有 **2.2:1** —— 远低于 WCAG AA 要求的 4.5:1。
 * 课表上的时间、教室都是要读的信息，看不清就是没给。
 *
 * 实测（浅色主题，背景 `#F7F8FA`）：
 *
 * | 层级 | 对比度 | 结论 |
 * |---|---|---|
 * | [primary] | 16.1:1 | 优秀 |
 * | [secondary] | 8.8:1 | 良好 |
 * | [tertiary] | 5.1:1 | 达标 |
 * | alpha 0.55 | 2.8:1 | **不合格** |
 *
 * 所以承载信息的文字最低用 [tertiary]。
 * 更淡的 alpha 只能用于**纯装饰**（分隔线、背景块），不能放文字。
 */
object AppText {
    @Composable
    fun primary(): Color = MaterialTheme.colorScheme.onSurface

    /** 次要信息：教室、教师、周次 */
    @Composable
    fun secondary(): Color = MaterialTheme.colorScheme.onSurfaceVariant

    /**
     * 第三级：时间轴刻度这类"看一眼就够"的辅助信息。
     *
     * 仍然是 5.1:1，不是靠牺牲可读性换来的"淡"。
     */
    @Composable
    fun tertiary(): Color =
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f)

    /** 纯装饰：分隔线、色块底。**不要用来放文字** */
    @Composable
    fun decorative(alpha: Float = 0.12f): Color =
        MaterialTheme.colorScheme.onSurface.copy(alpha = alpha)
}

/**
 * 对比度计算（WCAG 2.1 相对亮度公式）。
 *
 * 放这里是为了**能被测试调用** —— "文字要看得清"如果只写在文档里，
 * 下一个人加一行 `copy(alpha = 0.45f)` 就又退回去了。
 * 有了它，[cn.campuslink.app.ui.theme.DesignContrastTest] 就能把
 * "对比度不低于 4.5:1"变成一条会失败的测试。
 */
object Contrast {
    /** AA 级正文最低对比度 */
    const val AA_NORMAL = 4.5

    /** AA 级大字（>=18.66sp 或 >=14sp 加粗）最低对比度 */
    const val AA_LARGE = 3.0

    fun relativeLuminance(color: Color): Double {
        fun channel(v: Float): Double {
            val c = v.toDouble()
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }

    fun ratio(a: Color, b: Color): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    /**
     * 把半透明前景叠到背景上，得到实际呈现的颜色。
     *
     * 文字加 alpha 之后真正的对比度要看**混合后**的颜色 ——
     * 直接拿前景原色算会得出虚高的结论。
     */
    fun blend(fg: Color, bg: Color, alpha: Float): Color = Color(
        red = fg.red * alpha + bg.red * (1f - alpha),
        green = fg.green * alpha + bg.green * (1f - alpha),
        blue = fg.blue * alpha + bg.blue * (1f - alpha),
    )

    /** 前景带透明度时，对背景的实际对比度 */
    fun ratioOver(fg: Color, bg: Color, alpha: Float): Double =
        ratio(blend(fg, bg, alpha), bg)

    /**
     * 把强调色调到在 [bg] 上可读，返回调好的颜色。
     *
     * ## 为什么不能用一个固定加深量
     *
     * 课程块原本统一用 `lerp(accent, Black, 0.30f)` 当文字色。
     * 实测 8 个色相里有 5 个不达标：
     *
     * | 色相 | 对比度 |
     * |---|---|
     * | 靛蓝 | 5.32 ✅ |
     * | 蜜橙 | **3.47** ❌ |
     * | 青碧 | **3.95** ❌ |
     * | 天蓝 | **4.20** ❌ |
     *
     * 原因是**不同色相本身的亮度差很多** —— 蜜橙天生比靛蓝亮得多，
     * 同样的加深量下，一个够深、一个还是浅的。
     *
     * 所以改成按需加深：从 0.20 起逐步加，直到达标为止。
     * 暗的色相很快收敛（保持原来的明快），亮的色相自动多压一点。
     *
     * @param lighten true = 往白里提（深色主题），false = 往黑里压（浅色主题）
     */
    fun readableOn(accent: Color, bg: Color, lighten: Boolean): Color {
        val target = if (lighten) Color.White else Color.Black
        var amount = 0.20f
        var result = lerp(accent, target, amount)
        while (ratio(result, bg) < AA_NORMAL && amount < 0.94f) {
            amount += 0.04f
            result = lerp(accent, target, amount)
        }
        return result
    }
}

private fun Double.pow(exp: Double): Double = Math.pow(this, exp)
