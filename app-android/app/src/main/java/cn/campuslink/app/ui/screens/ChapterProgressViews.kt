package cn.campuslink.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.campuslink.app.data.local.ChaoxingChapter
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick

/**
 * 学习通「章节任务点」进度。
 *
 * ## 为什么要单独一块
 *
 * 作业有截止时间，能排在时间轴上；任务点没有截止时间，但它才是
 * "这学期我还差多少没看"的主体 —— 视频、文档、章节测验都算。
 * 学习通把它们埋在每门课的章节页里，要一门一门点进去才看得到，
 * 所以这里按课汇总成一张表。
 *
 * ## 为什么默认收起
 *
 * 这些数据**常驻**在待办页上：实测一个学期 8 门课就有 29 章、
 * 一百多个任务点，展开后要占掉一屏多。它是"知道就行"的信息，
 * 不是每天要处理的事 —— 所以收起成一行摘要，用户想看再点开。
 *
 * 展开状态用 rememberSaveable 记住：用户点开了，切走再回来不该又收回去。
 */
@Composable
internal fun ChapterProgressSection(
    chapters: List<ChaoxingChapter>,
    modifier: Modifier = Modifier,
) {
    if (chapters.isEmpty()) return

    var expanded by rememberSaveable { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "chapterArrow",
    )

    // 按课程分组。同一门课的章连着出现，用户才能一眼看出
    // "是这门课欠得多，还是每门都欠一点"。
    val grouped = chapters.groupBy { it.courseName }
    val remainingTotal = chapters.sumOf { it.remaining }

    Column(
        modifier
            .fillMaxWidth()
            .background(AppColor.surface(), Tok.Radii.lgShape)
            .padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressableClick(onClick = { expanded = !expanded }, pressedScale = 0.995f)
                // 整行都可点，且留够高度：收起来时它是唯一可点的东西
                .padding(vertical = Tok.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "章节任务点",
                style = Tok.TypeScale.callout,
                fontWeight = FontWeight.SemiBold,
                color = AppText.primary(),
            )
            Spacer(Modifier.width(Tok.Space.sm))
            Text(
                "$remainingTotal 个未完成",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = AppText.tertiary(),
                modifier = Modifier.size(20.dp).rotate(arrowRotation),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                Modifier.fillMaxWidth().padding(top = Tok.Space.xs),
                verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
            ) {
                grouped.forEach { (course, rows) ->
                    CourseChapterGroup(courseName = course, chapters = rows)
                }
            }
        }
    }
}

@Composable
private fun CourseChapterGroup(
    courseName: String,
    chapters: List<ChaoxingChapter>,
) {
    Column {
        Text(
            // 用户明确要求课程名必须完整显示，所以不设 maxLines
            courseName,
            style = Tok.TypeScale.micro,
            color = AppText.secondary(),
        )
        Spacer(Modifier.height(Tok.Space.xxs))
        chapters.forEach { chapter ->
            ChapterRow(chapter)
        }
    }
}

@Composable
private fun ChapterRow(chapter: ChaoxingChapter) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            chapter.title,
            style = Tok.TypeScale.caption,
            color = AppText.primary(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(Tok.Space.sm))
        // 学习通只告诉我们"还剩几个任务点"，不给总数 ——
        // 所以这里不画进度条，只报剩余量。画一条不知道分母的进度条
        // 等于编一个数出来。
        Text(
            "还剩 ${chapter.remaining} 个",
            style = Tok.TypeScale.micro,
            color = AppColor.warning(),
        )
    }
}

/**
 * 课程成绩汇总。
 *
 * ## 为什么是"按已批作业汇总"而不是"课程总评"
 *
 * 学习通 web 端的课程总评页（`/mycourse/studentgrade`）已经 404，
 * 试过 `mooc-ans`、`mooc2-ans`、`mooc1-1` 几个变体，全部打不开；
 * 课程主页的菜单里也没有「成绩」入口。能拿到的只有「我的作业」
 * 表格视图里每次作业的分数。
 *
 * 所以这里如实写"已批 N 次 · 平均 X 分"—— 不叫"课程总评"。
 * 不知道分母的百分比、不是官方口径的加权分，一个都不能编。
 */
@Composable
internal fun CourseGradeSection(
    tasks: List<cn.campuslink.app.ui.TaskUi>,
    /** 点某门课 → 打开学习通的「综合成绩」页 */
    onOpenCourse: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val grouped = tasks
        .filter { it.score != null }
        .groupBy { it.courseName }
    if (grouped.isEmpty()) return

    var expanded by rememberSaveable { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "gradeArrow",
    )

    Column(
        modifier
            .fillMaxWidth()
            .background(AppColor.surface(), Tok.Radii.lgShape)
            .padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressableClick(onClick = { expanded = !expanded }, pressedScale = 0.995f)
                .padding(vertical = Tok.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "课程成绩",
                style = Tok.TypeScale.callout,
                fontWeight = FontWeight.SemiBold,
                color = AppText.primary(),
            )
            Spacer(Modifier.width(Tok.Space.sm))
            Text(
                "${grouped.size} 门课",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = AppText.tertiary(),
                modifier = Modifier.size(20.dp).rotate(arrowRotation),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                Modifier.fillMaxWidth().padding(top = Tok.Space.xs),
                verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
            ) {
                grouped.entries
                    .sortedBy { it.key }
                    .forEach { (course, items) ->
                        val scores = items.mapNotNull { it.score }
                        val avg = scores.average().toInt()
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .pressableClick(
                                    onClick = { onOpenCourse(course) },
                                    pressedScale = 0.995f,
                                )
                                .padding(vertical = Tok.Space.xxs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                course,
                                style = Tok.TypeScale.caption,
                                color = AppText.primary(),
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "已批 ${scores.size} 次",
                                style = Tok.TypeScale.micro,
                                color = AppText.tertiary(),
                            )
                            Spacer(Modifier.width(Tok.Space.sm))
                            Text(
                                "平均 $avg 分",
                                style = Tok.TypeScale.callout,
                                fontWeight = FontWeight.SemiBold,
                                color = if (avg >= 60) AppColor.accent() else AppColor.danger(),
                            )
                            // 右边这个箭头是"能点开看官方综合成绩"的入口 ——
                            // 平均分只能代表已批的那几次，总评还得看学习通
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = "查看综合成绩",
                                tint = AppText.tertiary(),
                                modifier = Modifier.size(Tok.Space.lg),
                            )
                        }
                    }
            }
        }
    }
}
