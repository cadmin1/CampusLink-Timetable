package cn.campuslink.app.ui.theme

import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设计规范的守卫测试。
 *
 * ## 为什么对比度要写成测试
 *
 * 之前时间轴用 `onSurfaceVariant.copy(alpha = 0.45f)`，看着"轻盈"，
 * 实际对比度只有 **2.24:1** —— 不到 WCAG AA 要求的一半。
 * 课表上的时间是要读的信息，看不清就是没给。
 *
 * 这种问题**肉眼很难发现**：低对比度不会报错、不会崩，
 * 只是"有点看不清"，而每个人屏幕亮度还不一样。
 * 写成测试之后，谁再想加一行淡色文字，测试会直接拦下来。
 *
 * 色值直接引用 [LightColors] / [DarkColors]，不在这里重复硬编码 ——
 * 否则改了主题、测试还在校验旧颜色，等于白测。
 */
class DesignContrastTest {

    private val light = LightColors
    private val dark = DarkColors

    // ---------------------------------------------------------------- 浅色

    @Test
    fun `浅色主题的正文与次要文字达标`() {
        val bg = light.background
        assertAtLeast("正文", light.onSurface, bg, 1f)
        assertAtLeast("次要文字", light.onSurfaceVariant, bg, 1f)
        // 第三级：时间轴刻度这类辅助信息，仍然是 AA 达标
        assertAtLeast("辅助文字", light.onSurfaceVariant, bg, 0.80f)
    }

    @Test
    fun `浅色主题在 surface 上也达标`() {
        // 卡片底色是 surface（白），与 background 不是同一个值
        val bg = light.surface
        assertAtLeast("正文/surface", light.onSurface, bg, 1f)
        assertAtLeast("次要/surface", light.onSurfaceVariant, bg, 1f)
        assertAtLeast("辅助/surface", light.onSurfaceVariant, bg, 0.80f)
    }

    @Test
    fun `浅色主题的错误色达标`() {
        assertAtLeast("错误提示", light.error, light.background, 1f)
    }

    // ---------------------------------------------------------------- 深色

    @Test
    fun `深色主题的正文与次要文字达标`() {
        val bg = dark.background
        assertAtLeast("正文", dark.onSurface, bg, 1f)
        assertAtLeast("次要文字", dark.onSurfaceVariant, bg, 1f)
        assertAtLeast("辅助文字", dark.onSurfaceVariant, bg, 0.80f)
    }

    @Test
    fun `深色主题在 surface 上也达标`() {
        val bg = dark.surface
        assertAtLeast("正文/surface", dark.onSurface, bg, 1f)
        assertAtLeast("次要/surface", dark.onSurfaceVariant, bg, 1f)
    }

    // ---------------------------------------------------------------- 课程块

    @Test
    fun `八个课程配色在各自色块上都达标`() {
        // 课程块 = accent 的浅底 + accent 加深后的文字。
        // 八个色相都要过，不能只测一个 —— 黄色系和蓝色系的亮度差很多。
        val accents = listOf(
            Color(0xFF5B7CFA), Color(0xFF00B8A9), Color(0xFFFF6B6B), Color(0xFF9B5DE5),
            Color(0xFF43AA8B), Color(0xFFFF9F43), Color(0xFF00A8E8), Color(0xFFE84393),
        )
        accents.forEachIndexed { i, accent ->
            // 必须走和界面同一个函数（readableOn）——
            // 测试里自己再写一遍加深逻辑，就等于没测到真实代码
            val bgLight = Contrast.blend(accent, light.surface, 0.14f)
            val fgLight = Contrast.readableOn(accent, bgLight, lighten = false)
            val r = Contrast.ratio(fgLight, bgLight)
            assertTrue(
                "第 ${i + 1} 个课程色在浅色主题下对比度只有 ${"%.2f".format(r)}:1",
                r >= Contrast.AA_NORMAL,
            )

            val bgDark = Contrast.blend(accent, dark.surface, 0.26f)
            val fgDark = Contrast.readableOn(accent, bgDark, lighten = true)
            val rd = Contrast.ratio(fgDark, bgDark)
            assertTrue(
                "第 ${i + 1} 个课程色在深色主题下对比度只有 ${"%.2f".format(rd)}:1",
                rd >= Contrast.AA_NORMAL,
            )
        }
    }

    // ---------------------------------------------------------------- 反向守卫

    @Test
    fun `旧的淡色写法会被这套标准判为不合格`() {
        // 这条不是在测代码，是在**验证测试本身有效**：
        // 如果连 0.45 都能过，那上面那些断言就是摆设。
        val bad = Contrast.ratioOver(light.onSurfaceVariant, light.background, 0.45f)
        assertTrue(
            "0.45 的对比度算出来是 ${"%.2f".format(bad)}:1，本应低于 AA",
            bad < Contrast.AA_NORMAL,
        )
        val alsoBad = Contrast.ratioOver(light.onSurfaceVariant, light.background, 0.55f)
        assertTrue(alsoBad < Contrast.AA_NORMAL)
    }

    @Test
    fun `对比度计算符合 WCAG 基准值`() {
        // 黑白对比度是 21:1，同色是 1:1 —— 拿基准值校准公式，
        // 避免公式写错却"所有断言都通过"
        val white = Color(0xFFFFFFFF)
        val black = Color(0xFF000000)
        assertTrue(Math.abs(Contrast.ratio(white, black) - 21.0) < 0.1)
        assertTrue(Math.abs(Contrast.ratio(white, white) - 1.0) < 0.01)
    }

    // ---------------------------------------------------- 课程色板（v2）

    /**
     * 8 个课程色相 × 两个主题，文字都必须达到 AA。
     *
     * 课程名是**用户唯一能靠它认课的信息**，看不清等于没写。
     * 色相本身亮度差异很大（蜜橙比靛蓝亮得多），固定加深量必然有漏网的 ——
     * 所以这里逐个色相跑一遍，而不是抽查两个。
     */
    @Test
    fun `浅色主题下所有课程色相的文字达标`() {
        val page = light.surface
        COURSE_NAMES.forEach { name ->
            val accent = CoursePalette.hueOf(name, dark = false)
            val blockBg = Contrast.blend(accent, page, 0.08f)
            val text = CoursePalette.text(accent, page, dark = false)
            assertAtLeast("浅色课程块「$name」", text, blockBg, 1f)
        }
    }

    @Test
    fun `深色主题下所有课程色相的文字达标`() {
        val page = dark.surface
        COURSE_NAMES.forEach { name ->
            val accent = CoursePalette.hueOf(name, dark = true)
            val blockBg = Contrast.blend(accent, page, 0.16f)
            val text = CoursePalette.text(accent, page, dark = true)
            assertAtLeast("深色课程块「$name」", text, blockBg, 1f)
        }
    }

    /** 同名课程必须永远同色 —— 用户是靠颜色认课的 */
    @Test
    fun `同名课程取色稳定`() {
        val a = CoursePalette.hueOf("高等数学", dark = false)
        val b = CoursePalette.hueOf("高等数学", dark = false)
        assertTrue("同名课程两次取色不一致", a == b)
    }

    private val COURSE_NAMES = listOf(
        "人工智能应用导论", "Java 语言程序设计", "大学英语I", "高等数学",
        "操作系统", "数据结构", "平面设计", "体育", "线性代数", "编译原理",
    )

    @Test
    fun `全局伸缩与排版令牌符合新规范`() {
        // 账号/密码等所有单行输入框共用同一最小高度槽位，杜绝一侧按钮撑高
        assertTrue(Tok.Size.field >= 52.dp)
        // 主按钮高度不低于 48dp 触控下限
        assertTrue(Tok.Size.buttonPrimary >= Tok.Size.touch)
        // 圆角层级单调递增
        assertTrue(Tok.Radii.sm < Tok.Radii.md && Tok.Radii.md < Tok.Radii.lg)
        // 字阶单调递增且主标题加粗，靠字重而非低透明度拉层级
        assertTrue(
            Tok.TypeScale.micro.fontSize.value <
                Tok.TypeScale.caption.fontSize.value &&
                Tok.TypeScale.caption.fontSize.value <= Tok.TypeScale.body.fontSize.value &&
                Tok.TypeScale.body.fontSize.value < Tok.TypeScale.headline.fontSize.value &&
                Tok.TypeScale.headline.fontSize.value < Tok.TypeScale.title.fontSize.value &&
                Tok.TypeScale.title.fontSize.value < Tok.TypeScale.display.fontSize.value,
        )
        // 主色在白底/浅底上的对比度满足 AA（按钮文字为白字在 primary 上）
        assertAtLeast("浅色主色按钮白字", light.onPrimary, light.primary, 1f)
        assertAtLeast("深色主色容器文字", dark.onPrimary, dark.primary, 1f)
    }

    private fun assertAtLeast(label: String, fg: Color, bg: Color, alpha: Float) {
        val r = if (alpha >= 1f) Contrast.ratio(fg, bg) else Contrast.ratioOver(fg, bg, alpha)
        assertTrue(
            "$label 对比度只有 ${"%.2f".format(r)}:1，低于 AA 的 ${Contrast.AA_NORMAL}:1",
            r >= Contrast.AA_NORMAL,
        )
    }
}
