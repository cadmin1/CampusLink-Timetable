package cn.campuslink.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppCard
import cn.campuslink.app.ui.theme.Tok
import java.time.LocalDateTime

/**
 * 没有原始链接时的详情：把已经解析出来的字段摊开。
 *
 * 这里不重复"打不开"这种交代，而是把用户真正关心的三件事写清楚：
 * 哪门课、什么状态、什么时候截止。点进来的目的往往就是确认这三点。
 */
@Composable
internal fun TaskInfoPane(task: ChaoxingTask) {
    val now = LocalDateTime.now()
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Tok.Space.page, vertical = Tok.Space.md),
    ) {
        AppCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Tok.Space.card)) {
                InfoRow("课程", task.courseName)
                InfoRow("类型", if (task.kind == ChaoxingTask.KIND_EXAM) "考试" else "作业")
                InfoRow(
                    "状态",
                    task.statusRaw,
                    valueColor = if (task.pending) AppColor.accent() else AppText.secondary(),
                )
                if (task.deadline != null) {
                    InfoRow("截止", humanizeDeadline(task.deadline, now))
                } else {
                    // deadline 解析不出来时，原始文案是唯一线索
                    task.deadlineRaw?.takeIf { it.isNotBlank() }?.let { InfoRow("截止", it) }
                }
            }
        }

        Spacer(Modifier.height(Tok.Space.md))

        Text(
            "学习通没有给这条作业/考试提供可跳转的地址，所以这里只能显示本机抓到的信息。" +
                "要提交或查看原文，请在学习通 App 或网页里打开。",
            style = Tok.TypeScale.caption,
            color = AppText.tertiary(),
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, valueColor: Color? = null) {
    Row(Modifier.padding(vertical = Tok.Space.xs)) {
        Text(
            label,
            style = Tok.TypeScale.caption,
            color = AppText.tertiary(),
            modifier = Modifier.width(Tok.Size.topBar),
        )
        Spacer(Modifier.width(Tok.Space.sm))
        // 课程名和状态都不截断：截了就等于没说
        Text(
            value,
            style = Tok.TypeScale.body,
            color = valueColor ?: AppText.primary(),
        )
    }
}
