package cn.campuslink.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.ui.QuizViewModel
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.AppCallout
import cn.campuslink.app.ui.theme.AppCard
import cn.campuslink.app.ui.theme.AppChip
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.CalloutKind
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick

/**
 * 从学习通作业/考试自动生成题库。
 *
 * 全程在本机完成：用本机保存的学习通登录态读取详情页、解析题目与答案，
 * 写入 Room 的本地题库（不依赖 App 账号或自有云端）。
 *
 * - 列表来自本机已缓存的作业/考试（待办页刷新学习通后就有），按课程分组展示，
 *   可按课程筛选、按课程整组勾选，避免几十门课的作业混成一长条；
 * - 抓取与写入过程有确定/不确定进度条，可取消；
 * - 重复生成同一条作业时按唯一标识增量更新（见 ChaoxingBankGenerator）；
 * - 没有正确答案的题留空，界面统一显示「暂无标准答案」。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ChaoxingGenerateScreen(
    vm: QuizViewModel,
    onBack: () -> Unit,
    onOpenBank: (String) -> Unit,
    onNeedLogin: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val gen = state.generate
    val candidates = state.generateCandidates
    val courseFilter = state.generateCourseFilter
    // 按课程顺序分组（openChaoxingGenerate 已按课程名排序）
    val courseGroups = remember(candidates) {
        candidates.groupBy { it.courseName.ifBlank { "未分类课程" } }.toList()
    }
    val visibleGroups = remember(courseGroups, courseFilter) {
        if (courseFilter.isBlank()) courseGroups else courseGroups.filter { it.first == courseFilter }
    }
    // 记录折叠状态：默认全部展开；切换筛选后仍可记住各课程展开状态
    val collapsed = remember { mutableStateOf(setOf<String>()) }

    LaunchedEffect(Unit) {
        vm.openChaoxingGenerate()
    }
    // 系统返回/手势与顶栏返回走同一套逻辑：正在生成时取消任务再退出
    androidx.activity.compose.BackHandler { onBack() }
    // 从待办页详情点「生成题库」进来：等候选列表加载完，自动选中该任务并开始
    LaunchedEffect(candidates) {
        if (!gen.running && candidates.isNotEmpty()) {
            vm.consumePendingGenerate()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColor.page())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AppTopBar(title = "从学习通生成题库", onBack = onBack)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tok.Space.page)
                .padding(bottom = Tok.Space.xl),
        ) {
            AppCallout(
                title = "本地生成 · 不依赖云端",
                text = "读取学习通作业/考试页面里的题目和平台公布的答案，写入本机题库；" +
                    "没有正确答案的题会留空并显示「暂无标准答案」。再次生成同一条作业/考试时会按唯一标识增量更新，不会重复加题。",
                kind = CalloutKind.Info,
            )

            if (gen.running || gen.finished || gen.results.isNotEmpty() || gen.errors.isNotEmpty()) {
                Spacer(Modifier.height(Tok.Space.md))
                GenerationProgressCard(
                    gen = gen,
                    onCancel = vm::cancelGenerate,
                    onOpenBank = onOpenBank,
                )
            }

            if (!gen.running) {
                Spacer(Modifier.height(Tok.Space.md))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "选择作业 / 考试（${candidates.size}）",
                        style = Tok.TypeScale.callout,
                        color = AppText.primary(),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (candidates.isNotEmpty()) {
                        val visibleAllSelected = visibleGroups.all { (_, list) ->
                            list.all { it.taskId in state.generateSelected }
                        }
                        AppButton(
                            text = if (visibleAllSelected) "本页不选" else "全选本页",
                            onClick = {
                                if (visibleAllSelected) {
                                    visibleGroups.forEach { (course, _) ->
                                        vm.toggleGenerateCourseSelection(course, false)
                                    }
                                } else {
                                    visibleGroups.forEach { (course, _) ->
                                        vm.toggleGenerateCourseSelection(course, true)
                                    }
                                }
                            },
                            kind = AppButtonKind.Text,
                        )
                    }
                }
                Spacer(Modifier.height(Tok.Space.xs))

                if (candidates.isEmpty()) {
                    AppCallout(
                        title = "还没有可用的作业/考试",
                        text = "请先到「待办」页登录学习通并刷新，抓取到带详情链接的作业/考试后，再回来生成题库。",
                        kind = CalloutKind.Warning,
                        action = {
                            AppButton("去待办页", onClick = onNeedLogin, kind = AppButtonKind.Secondary)
                        },
                    )
                } else {
                    // 课程筛选：先选课，再在该课程下勾选作业/考试
                    Spacer(Modifier.height(Tok.Space.xs))
                    Text(
                        "按课程筛选（${courseGroups.size} 门）",
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                    )
                    Spacer(Modifier.height(Tok.Space.xs))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                        verticalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                    ) {
                        AppChip(
                            text = "全部课程（${candidates.size}）",
                            selected = courseFilter.isBlank(),
                            onClick = { vm.setGenerateCourseFilter("") },
                        )
                        courseGroups.forEach { (course, list) ->
                            AppChip(
                                text = "$course（${list.size}）",
                                selected = courseFilter == course,
                                onClick = { vm.setGenerateCourseFilter(course) },
                            )
                        }
                    }
                    Spacer(Modifier.height(Tok.Space.sm))

                    visibleGroups.forEach { (course, tasks) ->
                        val isCollapsed = course in collapsed.value
                        val selectedInCourse = tasks.count { it.taskId in state.generateSelected }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = Tok.Space.sm),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .background(AppColor.surface(), Tok.Radii.mdShape)
                                    .pressableClick(
                                        onClick = {
                                            collapsed.value = if (isCollapsed) collapsed.value - course else collapsed.value + course
                                        },
                                        pressedScale = 0.99f,
                                    )
                                    .padding(horizontal = Tok.Space.sm, vertical = Tok.Space.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    (if (isCollapsed) "▸ " else "▾ ") + course,
                                    style = Tok.TypeScale.callout,
                                    color = AppText.primary(),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "$selectedInCourse/${tasks.size} 已选",
                                    style = Tok.TypeScale.micro,
                                    color = if (selectedInCourse > 0) AppColor.accent() else AppText.tertiary(),
                                )
                                Spacer(Modifier.width(Tok.Space.xs))
                                AppButton(
                                    text = if (selectedInCourse == tasks.size) "不选" else "全选",
                                    onClick = { vm.toggleGenerateCourseSelection(course, selectedInCourse != tasks.size) },
                                    kind = AppButtonKind.Text,
                                )
                            }
                            if (!isCollapsed) {
                                Spacer(Modifier.height(Tok.Space.xxs))
                                tasks.forEach { task ->
                                    androidx.compose.runtime.key(task.taskId) {
                                        CandidateRow(
                                            task = task,
                                            selected = task.taskId in state.generateSelected,
                                            onClick = { vm.toggleGenerateCandidate(task.taskId) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(Tok.Space.md))
                    AppButton(
                        text = "生成题库（已选 ${state.generateSelected.size} 项）",
                        onClick = vm::startGenerate,
                        enabled = state.generateSelected.isNotEmpty() && !gen.running,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Spacer(Modifier.height(Tok.Space.md))
                AppButton(
                    text = "取消生成",
                    onClick = vm::cancelGenerate,
                    kind = AppButtonKind.Secondary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (gen.needLogin) {
                Spacer(Modifier.height(Tok.Space.sm))
                AppCallout(
                    title = "学习通登录已过期",
                    text = "请到「待办」页重新登录学习通后再生成。",
                    kind = CalloutKind.Warning,
                    action = {
                        AppButton("去待办页", onClick = onNeedLogin, kind = AppButtonKind.Secondary)
                    },
                )
            }
        }
    }
}

@Composable
private fun CandidateRow(
    task: ChaoxingTask,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val kindLabel = if (task.kind == ChaoxingTask.KIND_EXAM) "考试" else "作业"
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .background(
                if (selected) AppColor.accentSubtle() else AppColor.surface(),
                Tok.Radii.mdShape,
            )
            .pressableClick(onClick = onClick, pressedScale = 0.99f)
            .padding(horizontal = Tok.Space.sm, vertical = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(20.dp)
                .background(
                    if (selected) AppColor.accent() else AppColor.separator(),
                    Tok.Radii.pillShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = AppColor.onAccent(),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Spacer(Modifier.width(Tok.Space.sm))
        Column(Modifier.weight(1f)) {
            Text(
                task.title,
                style = Tok.TypeScale.callout,
                color = AppText.primary(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "$kindLabel · ${task.statusRaw.ifBlank { "—" }}",
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (task.deadline != null) {
            Text(
                task.deadline.replace("T", " ").take(16),
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
            )
        }
    }
}

@Composable
private fun GenerationProgressCard(
    gen: cn.campuslink.app.ui.ChaoxingGenerateUiState,
    onCancel: () -> Unit,
    onOpenBank: (String) -> Unit,
) {
    AppCard(contentPadding = Tok.Space.md) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (gen.running) "正在生成…" else "生成结果",
                    style = Tok.TypeScale.callout,
                    color = AppText.primary(),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (gen.taskTotal > 1) {
                    Text(
                        "任务 ${gen.taskIndex}/${gen.taskTotal}",
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                    )
                }
            }
            Spacer(Modifier.height(Tok.Space.xs))
            if (gen.taskTitle.isNotBlank()) {
                Text(
                    gen.taskTitle,
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Tok.Space.xs))
            }
            // 总进度：多任务按任务序号 + 当前任务内进度折算
            val overall = gen.overallFraction
            if (gen.running && (gen.total <= 0 || gen.taskTotal > 1)) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp),
                    color = AppColor.accent(),
                    trackColor = AppColor.separator(),
                )
            } else {
                LinearProgressIndicator(
                    progress = { overall },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = AppColor.accent(),
                    trackColor = AppColor.separator(),
                )
            }
            Spacer(Modifier.height(Tok.Space.xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    gen.message.ifBlank { if (gen.running) "处理中…" else "—" },
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                    modifier = Modifier.weight(1f),
                )
                if (gen.total > 0) {
                    Text(
                        "${(overall * 100).toInt()}%",
                        style = Tok.TypeScale.caption,
                        color = AppColor.accent(),
                    )
                }
            }
            if (gen.running && gen.stage == cn.campuslink.app.data.quiz.GenerateStage.COMMIT) {
                Spacer(Modifier.height(Tok.Space.xs))
                AppButton(
                    "取消",
                    onClick = onCancel,
                    kind = AppButtonKind.Text,
                )
            }
            if (gen.results.isNotEmpty()) {
                Spacer(Modifier.height(Tok.Space.sm))
                gen.results.forEach { r ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .background(AppColor.inset(), Tok.Radii.mdShape)
                            .pressableClick(onClick = { onOpenBank(r.bankId) })
                            .padding(Tok.Space.sm),
                    ) {
                        Text(
                            r.bankName,
                            style = Tok.TypeScale.callout,
                            color = AppText.primary(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            (if (r.isNewBank) "新建题库" else "增量更新") +
                                " · 共 ${r.total} 题 · 新增 ${r.inserted} · 更新 ${r.updated} · 未变 ${r.unchanged}" +
                                if (r.removed > 0) " · 移除 ${r.removed}" else "",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                        )
                        if (r.noAnswerCount > 0) {
                            Text(
                                "${r.noAnswerCount} 题暂无标准答案（已留空）",
                                style = Tok.TypeScale.caption,
                                color = AppColor.warning(),
                            )
                        }
                        if (r.imagesFailed > 0) {
                            Text(
                                "有 ${r.imagesFailed} 张配图未能下载，题目文字仍已保留",
                                style = Tok.TypeScale.caption,
                                color = AppText.tertiary(),
                            )
                        }
                        Spacer(Modifier.height(Tok.Space.xxs))
                        Text(
                            "点击查看题库 ›",
                            style = Tok.TypeScale.caption,
                            color = AppColor.accent(),
                        )
                    }
                }
            }
            if (gen.errors.isNotEmpty()) {
                Spacer(Modifier.height(Tok.Space.sm))
                AppCallout(
                    title = "部分未成功（${gen.errors.size}）",
                    text = gen.errors.take(8).joinToString("\n") +
                        if (gen.errors.size > 8) "\n……还有 ${gen.errors.size - 8} 条" else "",
                    kind = CalloutKind.Warning,
                )
            }
            if (!gen.running && gen.finished && gen.results.isEmpty() && gen.errors.isEmpty()) {
                Spacer(Modifier.height(Tok.Space.xs))
                Text("尚未开始生成", style = Tok.TypeScale.caption, color = AppText.secondary())
            }
        }
    }
}
