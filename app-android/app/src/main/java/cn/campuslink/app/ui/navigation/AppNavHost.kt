package cn.campuslink.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.campuslink.app.R
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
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
 * 底部导航（v7 · 轻量贴底导航）。
 *
 * 上一版「悬浮白底胶囊 + 内层再套一个白色选中滑块」在真机上像两个白色盒子叠在一起。
 * 这一版去掉那层白色模块：整条导航直接贴在页面底色上，顶部一条 1dp 细分隔线；
 * 选中项不再铺满白底，而是：
 * - 图标置于 64×30dp 的主色浅底胶囊中 + 文字变主色加粗（安静、干净、没有嵌套）；
 * - 每项整列可点（热区高度 64dp ≥ 48dp），带 `Role.Tab` + `selected` 语义；
 * - 待办 Tab 图标右上角保留未完成圆点。
 */
@Composable
fun AppBottomBar(
    currentRoute: String?,
    onSelect: (String) -> Unit,
    hasTodoDot: Boolean = false,
) {
    val items = TabItem.entries
    val accent = AppColor.accent()
    val pillShape = RoundedCornerShape(999.dp)

    Column(
        Modifier
            .fillMaxWidth()
            .background(AppColor.raised())
            .navigationBarsPadding(),
    ) {
        // 顶部细分隔线（取代悬浮阴影，避免「白盒子叠白盒子」）
        Box(
            Modifier
                .fillMaxWidth()
                .height(Tok.Size.hairline)
                .background(AppColor.separator().copy(alpha = 0.8f)),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = Tok.Space.xs)
                .selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val selected = currentRoute == item.route
                val fg = if (selected) accent else AppText.secondary()
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(Tok.Radii.mdShape)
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
                    Box(
                        Modifier
                            .width(64.dp)
                            .height(30.dp)
                            .background(if (selected) accent.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent, pillShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                item.icon,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(22.dp),
                            )
                            if (item == TabItem.TODOS && hasTodoDot) {
                                Box(
                                    Modifier
                                        .offset(x = 2.dp, y = (-1).dp)
                                        .size(7.dp)
                                        .background(AppColor.warning(), RoundedCornerShape(999.dp)),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(item.labelRes),
                        style = Tok.TypeScale.micro.copy(fontSize = 11.sp, lineHeight = 14.sp),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = fg,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
