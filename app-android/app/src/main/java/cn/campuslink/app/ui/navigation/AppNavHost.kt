package cn.campuslink.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.campuslink.app.R
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick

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
 * 底部导航。
 *
 * 不用 Material 的 `NavigationBar`：它的选中指示器是一个很宽的胶囊，
 * 五个 Tab 并排时视觉上"整条都在亮"。这里用**图标底色 + 文字变色**表达选中，
 * 更安静，也更符合本项目的设计方向。
 */
@Composable
fun AppBottomBar(
    currentRoute: String?,
    onSelect: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(AppColor.raised())) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(AppColor.separator().copy(alpha = 0.45f)))
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(62.dp)
                .padding(horizontal = Tok.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        TabItem.entries.forEach { item ->
            val selected = currentRoute == item.route
            Box(
                Modifier
                    .weight(1f)
                    .pressableClick(onClick = { onSelect(item.route) }, pressedScale = 0.94f),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.layout.Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .size(width = 44.dp, height = 26.dp)
                            .background(
                                if (selected) AppColor.accentSubtle() else androidx.compose.ui.graphics.Color.Transparent,
                                RoundedCornerShape(Tok.Radii.pill),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            item.icon,
                            contentDescription = null,
                            tint = if (selected) AppColor.accent() else AppText.tertiary(),
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(item.labelRes),
                        style = Tok.TypeScale.micro,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) AppColor.accent() else AppText.tertiary(),
                    )
                }
            }
        }
        }
    }
}
