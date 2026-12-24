package cn.campuslink.app.ui.navigation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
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
 * 底部导航（v5 · 悬浮书签坞 Floating Bookmark Dock）。
 *
 * 设计想法：
 * - 整条是一枚悬浮的圆角「坞」（[AppColor.raised] + 细描边 + 柔和投影），透出页面底色；
 * - 选中的 Tab 不是底下一块颜色，而是一枚**向上探出坞外的书签**（accent 实色，
 *   带一层同形阴影）：图标 + 文字变白，像书签夹在课表页面上，一眼可辨「我在哪一页」；
 * - 书签切换时用弹簧动画横向滑动（`indicatorFraction`），带一点果冻回弹；
 * - 待办 Tab 图标右上角带一个小圆点（有待办时出现，选中变白、未选中是琥珀色），
 *   不用数字徽章，保持安静；
 * - 每个 Tab 触控热区整列高度（≥ 48dp），带 `Role.Tab` + `selected` 语义。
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
    val margin = 14.dp
    // 坞高 64，书签高 74：书签向上探出 10dp，形成「夹在页面上」的层次
    val dockHeight = 64.dp
    val bookmarkHeight = 74.dp
    val indicatorFraction by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (reduceMotion) tween(0) else Motion.bouncy(),
        label = "bookmarkSlide",
    )
    val accent = AppColor.accent()
    val raised = AppColor.raised()
    val border = AppColor.separator().copy(alpha = 0.75f)
    val bookmarkShape = RoundedCornerShape(24.dp)

    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = margin)
            .padding(bottom = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .height(bookmarkHeight),
        ) {
            // ---------- 坞本体（下沉 10dp，给书签留出探出的空间）----------
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(dockHeight)
                    .align(Alignment.BottomCenter)
                    .padding(vertical = 1.dp)
                    .shadow(
                        elevation = 12.dp,
                        shape = RoundedCornerShape(Tok.Radii.xl),
                        ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.10f),
                        spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.16f),
                    )
                    .background(raised, RoundedCornerShape(Tok.Radii.xl)),
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(dockHeight)
                    .align(Alignment.BottomCenter)
                    .background(raised, RoundedCornerShape(Tok.Radii.xl))
                    .border(1.dp, border, RoundedCornerShape(Tok.Radii.xl)),
            )

            // ---------- 书签层 + Tab 层 ----------
            BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 6.dp)) {
                val itemWidth = maxWidth / items.size
                // 书签本体：跟 indicatorFraction 滑动，向上探出坞外 10dp
                Box(
                    Modifier
                        .offset(x = itemWidth * indicatorFraction)
                        .width(itemWidth)
                        .fillMaxHeight()
                        .shadow(
                            elevation = 10.dp,
                            shape = bookmarkShape,
                            ambientColor = accent.copy(alpha = 0.25f),
                            spotColor = accent.copy(alpha = 0.35f),
                        )
                        .background(accent, bookmarkShape),
                )
                Row(
                    Modifier
                        .fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEachIndexed { _, item ->
                        val selected = currentRoute == item.route
                        val fg = if (selected) AppColor.onAccent() else AppText.secondary()
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(bookmarkShape)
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
                                    modifier = Modifier.size(22.dp),
                                )
                                // 待办圆点：仅在有待办时出现
                                if (item == TabItem.TODOS && hasTodoDot) {
                                    Box(
                                        Modifier
                                            .offset(x = 3.dp, y = (-2).dp)
                                            .size(8.dp)
                                            .background(
                                                if (selected) AppColor.onAccent() else AppColor.warning(),
                                                RoundedCornerShape(999.dp),
                                            )
                                            .border(
                                                width = 1.5.dp,
                                                color = if (selected) accent else raised,
                                                shape = RoundedCornerShape(999.dp),
                                            ),
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(item.labelRes),
                                style = Tok.TypeScale.micro,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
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
