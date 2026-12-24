package cn.campuslink.app.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.campuslink.app.R
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.LocalReduceMotion
import cn.campuslink.app.ui.theme.Motion
import cn.campuslink.app.ui.theme.Tok

/**
 * 路由表。
 *
 * ## 为什么要引入真实路由
 *
 * 第一版没有导航层：整屏流程靠 `uiState.xxx?.let { ...; return }` 抢占屏幕。
 * 后果是**没有返回栈**（在导入预览页按返回直接退出整个流程）、
 * **没有转场**（Tab 和流程进出都是硬切）、**状态一清就丢**。
 *
 * 现在每个界面都是一个真实路由，返回、转场、状态恢复交给 NavHost。
 * 业务状态仍由 [cn.campuslink.app.ui.AppViewModel] 持有 —— 路由只回答
 * 「当前显示哪一屏」，不碰业务。
 */
object Routes {
    // ---- 一级（底部 Tab）----
    const val TIMETABLE = "timetable"
    const val TODOS = "todos"
    const val QUIZ = "quiz"
    const val MINE = "mine"

    // ---- 二级（整屏流程）----
    const val IMPORT = "import"
    const val AUTH = "auth"

    /** 上课提醒设置（从「我的」push 进来的二级页） */
    const val REMINDER = "reminder"

    /** 账号详情（从「我的」身份卡 push 进来：改昵称 / 退出登录） */
    const val ACCOUNT = "account"

    /** 新增 / 编辑课程（整屏表单） */
    const val COURSE_EDITOR = "course-editor"

    /** 刷题二级页：题库详情 / 练习 / 错题本 / 导入 / 公共题库 */
    const val QUIZ_BANK = "quiz-bank"
    const val QUIZ_PRACTICE = "quiz-practice"
    const val QUIZ_WRONG = "quiz-wrong"
    const val QUIZ_IMPORT = "quiz-import"
    const val QUIZ_EDITOR = "quiz-editor"
    const val QUIZ_PUBLIC = "quiz-public"
    const val QUIZ_STUDY = "quiz-study"
    const val QUIZ_CHAOXING_GENERATE = "quiz-chaoxing-generate"

    /** 底部导航可见的路由 */
    val tabs = listOf(TIMETABLE, TODOS, QUIZ, MINE)

    /** 整屏流程：这些路由上没有底部导航 */
    val flows = listOf(
        IMPORT, AUTH, REMINDER, COURSE_EDITOR, ACCOUNT,
        QUIZ_BANK, QUIZ_PRACTICE, QUIZ_WRONG, QUIZ_IMPORT, QUIZ_EDITOR, QUIZ_PUBLIC, QUIZ_STUDY,
        QUIZ_CHAOXING_GENERATE,
    )

    fun isTab(route: String?): Boolean = route != null && route in tabs

    fun isFlow(route: String?): Boolean = route != null && route in flows
}

/**
 * 底部导航项。
 *
 * 四个 Tab：课表、待办、刷题、我的。
 * 原来还有第四个「学习」，装着学习通作业与 AI 学习规划 ——
 * 学习通的作业已经并进待办页，AI 规划整套去掉，这个 Tab 就空了。
 * 现在由「刷题」补上。
 */
private enum class TabItem(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
) {
    TIMETABLE(Routes.TIMETABLE, R.string.tab_timetable, Icons.Rounded.CalendarMonth),
    TODOS(Routes.TODOS, R.string.tab_todos, Icons.Rounded.Checklist),
    QUIZ(Routes.QUIZ, R.string.tab_quiz, Icons.Rounded.EditNote),
    MINE(Routes.MINE, R.string.tab_mine, Icons.Rounded.PersonOutline),
}

/**
 * 底部导航（v10 · 悬浮磨砂胶囊）。
 *
 * 一枚左右留白 14dp、距底 10dp 的圆角胶囊，浮在四个页面之上（不是通栏占位）：
 * - 磨砂材质：半透明乳白 / 深蓝灰（随主题）+ 顶部一道高光 + 1dp 亮边 +
 *   柔和投影，透出下方页面底色；用竖向渐变近似光学磨砂，避免 Compose 1.7
 *   缺少 backdrop 采样时的生硬实色；
 * - 选中项是一枚主色实底圆角书签块（横滑弹簧），图标与文字变白；
 * - 待办 Tab 图标右上角保留未完成圆点；
 * - 每项整列可点（热区 66dp ≥ 48dp），带 `Role.Tab` + `selected` 语义。
 */
@Composable
fun AppBottomBar(
    currentRoute: String?,
    onSelect: (String) -> Unit,
    hasTodoDot: Boolean = false,
) {
    val items = TabItem.entries
    val selectedIndex = items.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0)
    val reduceMotion = LocalReduceMotion.current
    val accent = AppColor.accent()
    val cardShape = RoundedCornerShape(15.dp)
    val dockShape = RoundedCornerShape(28.dp)
    val indicatorFraction by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (reduceMotion) tween(0) else Motion.gentle(),
        label = "floatingDockSlide",
    )
    val darkTheme = isSystemInDarkTheme()
    val glassTop = if (darkTheme) Color(0xFF27314D).copy(alpha = 0.86f) else Color.White.copy(alpha = 0.86f)
    val glassBottom = if (darkTheme) Color(0xFF1A2238).copy(alpha = 0.78f) else Color(0xFFF7F9FF).copy(alpha = 0.74f)
    val glassEdge = if (darkTheme) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.90f)
    val glassBrush = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(glassTop, glassBottom))

    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp)
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .height(66.dp)
                .selectableGroup(),
        ) {
            // 磨砂胶囊：阴影 + 半透明渐层 + 顶部高光 + 1dp 亮边
            Box(
                Modifier
                    .fillMaxSize()
                    .shadow(
                        elevation = 16.dp,
                        shape = dockShape,
                        ambientColor = Color.Black.copy(alpha = 0.10f),
                        spotColor = Color.Black.copy(alpha = 0.18f),
                    )
                    .background(glassBrush, dockShape)
                    .border(1.dp, glassEdge, dockShape),
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .padding(horizontal = 24.dp)
                    .background(glassEdge.copy(alpha = 0.8f)),
            )

            // 内层：选中书签 + 四个 Tab
            BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp)) {
                val itemWidth = maxWidth / items.size
                Box(
                    Modifier
                        .offset(x = itemWidth * indicatorFraction)
                        .width(itemWidth)
                        .fillMaxHeight()
                        .shadow(
                            elevation = 8.dp,
                            shape = cardShape,
                            ambientColor = accent.copy(alpha = 0.30f),
                            spotColor = accent.copy(alpha = 0.38f),
                        )
                        .background(accent, cardShape),
                )
                Row(
                    Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEach { item ->
                        val selected = currentRoute == item.route
                        val fg = if (selected) AppColor.onAccent() else AppText.primary()
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(cardShape)
                                .selectable(
                                    selected = selected,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { onSelect(item.route) },
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Icon(
                                    item.icon,
                                    contentDescription = null,
                                    tint = fg,
                                    modifier = Modifier.size(21.dp),
                                )
                                if (item == TabItem.TODOS && hasTodoDot) {
                                    Box(
                                        Modifier
                                            .offset(x = 2.dp, y = (-1).dp)
                                            .size(7.dp)
                                            .background(
                                                if (selected) AppColor.onAccent() else AppColor.warning(),
                                                RoundedCornerShape(999.dp),
                                            ),
                                    )
                                }
                            }
                            Spacer(Modifier.height(1.dp))
                            Text(
                                stringResource(item.labelRes),
                                style = Tok.TypeScale.micro,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = fg,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
