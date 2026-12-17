package cn.campuslink.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设计令牌（v2）。
 *
 * ## 和 [Spacing] / [Radius] / [AppType] 的关系
 *
 * 那三个是第一版令牌，仍在被大量旧代码引用。这里**不删除它们**，
 * 而是给出第二版：更细的字号阶梯、明确的语义色、动效常量。
 * 新代码只用 [Tok]；旧代码随页面重构逐步迁移，全部迁完再删旧令牌。
 *
 * 命名用 `Tok.Space.md` 这种形式，是为了和旧对象一眼区分开 ——
 * 迁移期间两套并存，读代码时必须能立刻看出用的是哪套。
 */
object Tok {

    /** 间距。4 的倍数，页面只用这几档 */
    object Space {
        val xxs = 2.dp
        val xs = 4.dp
        val sm = 8.dp
        val md = 12.dp
        val lg = 16.dp
        val xl = 24.dp
        val xxl = 32.dp
        val xxxl = 48.dp

        /** 页面左右边距 */
        val page = 16.dp

        /** 卡片内边距 */
        val card = 16.dp

        /** 列表行左右内边距 */
        val row = 16.dp
    }

    /**
     * 圆角。
     *
     * 整体比第一版更圆一档：现代移动端的容器普遍在 16–24dp，
     * 8/12 的直角感偏"表格"，不像卡片。这里是"胶囊语言"的基准 ——
     * 凡是能做成胶囊的（按钮、输入框、标签、分段控件）一律 [pill]，
     * 容器用 [lg]/[xl]，只有网格里的小块才用 [md]。
     */
    object Radii {
        val sm = 10.dp
        val md = 14.dp
        val lg = 20.dp
        val xl = 28.dp
        val pill = 999.dp

        val smShape = RoundedCornerShape(sm)
        val mdShape = RoundedCornerShape(md)
        val lgShape = RoundedCornerShape(lg)
        val xlShape = RoundedCornerShape(xl)
        val pillShape = RoundedCornerShape(pill)
    }

    /**
     * 字号阶梯。
     *
     * 比第一版多了 `display`/`title`/`headline` 三档，正文回到 15sp ——
     * 旧版把课表正文压到 9.5sp 是为了塞进 45dp 宽的格子，
     * 那是布局问题，不该靠牺牲可读性解决。
     */
    object TypeScale {
        /** 页面大标题 */
        val display = TextStyle(
            fontSize = 28.sp,
            lineHeight = 34.sp,
            fontWeight = FontWeight.SemiBold,
        )

        /** 弹层标题、区块主标题 */
        val title = TextStyle(
            fontSize = 22.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
        )

        /** 卡片标题、列表主行 */
        val headline = TextStyle(
            fontSize = 17.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.SemiBold,
        )

        /** 正文 */
        val body = TextStyle(
            fontSize = 15.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Normal,
        )

        /** 次要正文 */
        val callout = TextStyle(
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Normal,
        )

        /** 元信息：教室、周次 */
        val caption = TextStyle(
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Normal,
        )

        /** 标签、徽标 */
        val micro = TextStyle(
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
        )

        /** 按钮文字 */
        val button = TextStyle(
            fontSize = 16.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Medium,
        )
    }

    /**
     * 课表网格专用字号。
     *
     * 为什么单独一档：周视图的格子只有 45dp 宽、40dp 高，
     * 用 [TypeScale] 的正文档（15sp）一行放不下两个字。
     * 这些值只在课程块、时间轴刻度里用，别处一律用 [TypeScale]。
     */
    object GridType {
        /** 时间轴刻度：小但要能读清 */
        val tick = TextStyle(fontSize = 10.sp, lineHeight = 12.sp)

        /** 时间轴节次号：视觉主体 */
        val tickStrong = TextStyle(
            fontSize = 13.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )

        /** 课程块里的课程名 */
        val blockTitle = TextStyle(
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )

        /** 课程块里的次要行（教室、周次） */
        val blockMeta = TextStyle(fontSize = 10.sp, lineHeight = 12.5.sp)
    }

    /** 尺寸 */
    object Size {
        /** 触控目标下限 */
        val touch = 48.dp

        /** 二级页顶栏高度 */
        val topBar = 56.dp

        /** 列表单行 / 双行 */
        val rowSingle = 56.dp
        val rowDouble = 72.dp

        /** 底部弹层拖拽把手 */
        val handleWidth = 36.dp
        val handleHeight = 4.dp

        /** 卡片描边 */
        val hairline = 1.dp
    }
}

/**
 * 语义色。
 *
 * 与 `MaterialTheme.colorScheme` 的区别：这里给的是**用途**，不是色板槽位。
 * 页面里应该问"这是次要文字还是装饰线"，而不是"该用 onSurfaceVariant 还是 outline"。
 */
object AppColor {

    /** 页面底色。浅色纯白，深色近黑 */
    @Composable
    fun page(): Color = MaterialTheme.colorScheme.background

    /** 卡片 / 分组底。浅色模式是极浅灰，与白色页面形成层次 */
    @Composable
    fun surface(): Color = MaterialTheme.colorScheme.surface

    /** 浮起元素（底部弹层、悬浮栏） */
    @Composable
    fun raised(): Color = MaterialTheme.colorScheme.surfaceContainerLowest

    /**
     * **容器内的输入区/未选中项**底色。
     *
     * 与 [surface] 的区别是它比容器略深一档：输入框、未选中的选项块
     * 必须靠这层灰度差才能在白色弹层/卡片上看出边界。用 surface（纯白）
     * 的话它们会融进背景，用户只看到浮着的文字，找不到可点区域。
     */
    @Composable
    fun inset(): Color = MaterialTheme.colorScheme.surfaceVariant

    /** 分隔线 / 卡片描边。**用描边代替阴影** */
    @Composable
    fun separator(): Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

    /** 主色 */
    @Composable
    fun accent(): Color = MaterialTheme.colorScheme.primary

    /** 主色的极浅填充（选中背景、标签底） */
    @Composable
    fun accentSubtle(): Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)

    /** 强调色上的文字 */
    @Composable
    fun onAccent(): Color = MaterialTheme.colorScheme.onPrimary

    /** 危险 */
    @Composable
    fun danger(): Color = MaterialTheme.colorScheme.error

    /** 需要注意（停课、冲突） */
    @Composable
    fun warning(): Color = MaterialTheme.colorScheme.tertiary

    /** 成功 */
    @Composable
    fun success(): Color = Color(0xFF12805C)

    /** 遮罩 */
    @Composable
    fun scrim(): Color = Color.Black.copy(alpha = 0.40f)
}

/**
 * 课程色板。
 *
 * 8 个色相，**低饱和**：8 个高饱和色块并排就是视觉噪音。
 * 课程块只取"底色 + 左侧竖条 + 文字色"三处，不做整块高饱和填充。
 *
 * 浅色模式：6% 底色 + 70% 竖条 + 压暗到可读的文字
 * 深色模式：14% 底色 + 80% 竖条 + 提亮到可读的文字
 */
object CoursePalette {

    private data class Hue(
        val light: Color,
        val dark: Color,
    )

    private val hues = listOf(
        Hue(Color(0xFF3D6FE0), Color(0xFF8FB0FF)), // 靛蓝
        Hue(Color(0xFF0E8C7F), Color(0xFF5FD3C4)), // 青碧
        Hue(Color(0xFFC2700C), Color(0xFFF5B45C)), // 蜜橙
        Hue(Color(0xFF9B4BC4), Color(0xFFD0A0EE)), // 玫紫
        Hue(Color(0xFF4C8A3A), Color(0xFF9ED08A)), // 苔绿
        Hue(Color(0xFFC0503F), Color(0xFFF09B8C)), // 砖红
        Hue(Color(0xFF2C7BA8), Color(0xFF7FC0E0)), // 深青
        Hue(Color(0xFF8A6A3C), Color(0xFFD3B183)), // 砂褐
    )

    /**
     * 按课程名取色。同名课程永远同色 ——
     * 用户是靠颜色认课的，每次刷新换颜色等于把记忆抹掉。
     */
    fun hueOf(courseName: String, dark: Boolean): Color {
        if (hues.isEmpty()) return Color.Gray
        // 用绝对值而不是取模：hashCode 可能为负
        val idx = kotlin.math.abs(courseName.hashCode()) % hues.size
        return if (dark) hues[idx].dark else hues[idx].light
    }

    /** 课程块底色 */
    fun background(accent: Color, dark: Boolean): Color =
        accent.copy(alpha = if (dark) 0.16f else 0.08f)

    /** 左侧竖条 */
    fun bar(accent: Color, dark: Boolean): Color =
        accent.copy(alpha = if (dark) 0.85f else 0.75f)

    /**
     * 课程块上的文字色。
     *
     * ## 必须先把底色混合出来再算对比度
     *
     * 课程块底色是"8% 课程色叠在页面底色上"，它是一个**半透明**值。
     * 如果直接把它当背景传进 [Contrast.ratio]，alpha 会被忽略，
     * 等于拿"满饱和的课程色"当背景算 —— 算出来的文字会比实际需要的更亮/更暗，
     * 在浅色主题下容易偏深、深色主题下容易偏浅。
     *
     * 所以这里先用 [Contrast.blend] 把半透明色压到 [page] 上，
     * 得到屏幕上真正显示的颜色，再据此挑文字色。
     */
    fun text(accent: Color, page: Color, dark: Boolean): Color {
        val bg = Contrast.blend(accent, page, if (dark) 0.16f else 0.08f)
        return Contrast.readableOn(accent, bg, lighten = dark)
    }
}
