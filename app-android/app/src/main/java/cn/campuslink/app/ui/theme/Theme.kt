package cn.campuslink.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// 色彩心理学 · 雾蓝靛蓝（专注、理性、可信赖）60-30-10 配比
private val CampusBlue = Color(0xFF3157D5)
private val CampusBlueDark = Color(0xFF9BB8FF)
private val CampusTeal = Color(0xFF0F766E)
private val CampusTealDark = Color(0xFF5EEAD4)
private val WarnAmber = Color(0xFFB45309)

/**
 * 浅色主题。
 *
 * ## 为什么要把 surfaceContainer 系列都写上
 *
 * 之前只定义了 `surface`，没定义 `surfaceContainerLow` 等新色 ——
 * 而 Material3 的 `Card` 默认取 **`surfaceContainerHighest`**、
 * `NavigationBar` 的选中指示器取 **`secondaryContainer`**。
 * 没定义就落到 Material 的默认**紫色系**，于是整个 App 是蓝主题、
 * 卡片和导航却是淡紫的。
 *
 * 这类问题**在代码里完全看不出来**（都是 `MaterialTheme.colorScheme.xxx`），
 * 只有装到设备上才一眼发现 —— 这次就是靠模拟器截图找到的。
 */
internal val LightColors = lightColorScheme(
    primary = CampusBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4EBFF),
    onPrimaryContainer = Color(0xFF122A75),
    secondary = CampusTeal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6F2EE),
    onSecondaryContainer = Color(0xFF0A3B36),
    tertiary = WarnAmber,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFEDD5),
    onTertiaryContainer = Color(0xFF4A2506),
    background = Color(0xFFF4F6FB),
    onBackground = Color(0xFF162033),
    surface = Color.White,
    onSurface = Color(0xFF162033),
    surfaceVariant = Color(0xFFECEFF6),
    onSurfaceVariant = Color(0xFF424E64),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F9FD),
    surfaceContainer = Color(0xFFF1F3FA),
    surfaceContainerHigh = Color(0xFFE9ECF6),
    surfaceContainerHighest = Color(0xFFF4F6FC),
    // 抬高表面的色调叠加：留空会叠一层默认紫
    surfaceTint = CampusBlue,
    outline = Color(0xFF74777F),
    outlineVariant = Color(0xFFC4C6CF),
    inverseSurface = Color(0xFF2F3033),
    inverseOnSurface = Color(0xFFF1F0F4),
    inversePrimary = CampusBlueDark,
    scrim = Color(0xFF000000),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
)

internal val DarkColors = darkColorScheme(
    primary = CampusBlueDark,
    onPrimary = Color(0xFF00306A),
    primaryContainer = Color(0xFF1B3E7A),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = CampusTealDark,
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF2A3346),
    onSecondaryContainer = Color(0xFFDCE3F2),
    tertiary = Color(0xFFFFB95C),
    onTertiary = Color(0xFF4A2B00),
    tertiaryContainer = Color(0xFF5C3A00),
    onTertiaryContainer = Color(0xFFFFE9C7),
    background = Color(0xFF0E1220),
    onBackground = Color(0xFFE8ECF5),
    surface = Color(0xFF171C2E),
    onSurface = Color(0xFFE8ECF5),
    surfaceVariant = Color(0xFF252C42),
    onSurfaceVariant = Color(0xFFBEC8DC),
    surfaceContainerLowest = Color(0xFF0A0E1A),
    surfaceContainerLow = Color(0xFF141929),
    surfaceContainer = Color(0xFF1A2033),
    surfaceContainerHigh = Color(0xFF20273D),
    surfaceContainerHighest = Color(0xFF1E253A),
    surfaceTint = CampusBlueDark,
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF43474E),
    inverseSurface = Color(0xFFE3E2E6),
    inverseOnSurface = Color(0xFF2F3033),
    inversePrimary = CampusBlue,
    scrim = Color(0xFF000000),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
)

/**
 * 排版映射。
 *
 * ## 为什么在主题里改，而不是逐个改调用点
 *
 * 项目里还有 199 处 `MaterialTheme.typography.xxx`。逐个替换成 `Tok.TypeScale.xxx`
 * 是机械劳动，而且每改一处都有排错风险。
 *
 * 更稳的做法：**把 Material 的每个排版槽位映射到新阶梯**。
 * 这样 199 个调用点不用动，字号自动归到统一体系；
 * 以后新代码用 `Tok.TypeScale` 或 `MaterialTheme.typography` 都对得上。
 *
 * 只有 `titleSmall` 单独给了 15sp：Material 默认是 14sp/Medium，
 * 直接映射到 headline(17) 会明显变大，撑破按钮和列表行。
 */
private val AppTypography = Typography(
    displayLarge = Tok.TypeScale.display,
    displayMedium = Tok.TypeScale.display,
    displaySmall = Tok.TypeScale.title,
    headlineLarge = Tok.TypeScale.display,
    headlineMedium = Tok.TypeScale.title,
    headlineSmall = Tok.TypeScale.title,
    titleLarge = Tok.TypeScale.title,
    titleMedium = Tok.TypeScale.headline,
    titleSmall = Tok.TypeScale.headline.copy(fontSize = 15.sp, lineHeight = 20.sp),
    bodyLarge = Tok.TypeScale.body,
    bodyMedium = Tok.TypeScale.callout,
    bodySmall = Tok.TypeScale.caption,
    labelLarge = Tok.TypeScale.button,
    labelMedium = Tok.TypeScale.micro,
    labelSmall = Tok.TypeScale.micro,
)

@Composable
fun CampusLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
