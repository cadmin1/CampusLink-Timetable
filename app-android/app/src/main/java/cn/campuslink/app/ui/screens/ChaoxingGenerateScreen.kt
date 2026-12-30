package cn.campuslink.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.data.quiz.ChaoxingBankMapper
import cn.campuslink.app.ui.QuizViewModel
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.AppCallout
import cn.campuslink.app.ui.theme.AppCard
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppField
import cn.campuslink.app.ui.theme.AppIconButton
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.CalloutKind
import cn.campuslink.app.ui.theme.PsyIconBadge
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick

/**
 * 从学习通作业/考试自动生成题库（v3 彻底重构）。
 *
 * 信息架构：
 * - 主页面不再平铺几十门课程：只保留简洁的「已选来源卡片」列表 + 主按钮「按课程挑选作业/考试」；
 * - 挑选走多级菜单卡片弹层（BottomSheet）：
 *   L1 课程列表（可搜索、按课程整组勾选、显示已选/总数）→
 *   L2 进入某门课后展示该课的作业/考试卡片（支持单条勾选、全选本课程）；
 * - 底部固定悬浮操作栏：显示「已选 N 项」与主按钮「生成题库」，**永远固定在屏幕底部**，
 *   无论课程有多少个都不会被挤到最底下。
 */
@OptIn(ExperimentalMaterial3Api::class)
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

    var pickerOpen by remember { mutableStateOf(false) }
    var pickerCourse by rememberSaveable { mutableStateOf<String?>(null) }
    var courseSearch by remember { mutableStateOf("") }
    var blacklistOpen by remember { mutableStateOf(false) }

    val selectedTasks = remember(candidates, state.generateSelected) {
        candidates.filter { it.taskId in state.generateSelected }
    }
    val selectedCoursesCount = remember(selectedTasks) { selectedTasks.map { it.courseName }.distinct().count() }
    val totalCourses = remember(candidates) { candidates.map { it.courseName.ifBlank { "未分类课程" } }.distinct().count() }
    val blacklistTotal = state.blacklistByCourse.values.sumOf { it.size }

    LaunchedEffect(Unit) {
        vm.openChaoxingGenerate()
    }
    BackHandler {
        if (blacklistOpen) blacklistOpen = false else onBack()
    }

    // 从待办页详情点「生成题库」进来：等候选加载完自动开始该任务
    LaunchedEffect(candidates) {
        if (!gen.running && candidates.isNotEmpty()) {
            vm.consumePendingGenerate()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColor.page())
            .statusBarsPadding(),
    ) {
        AppTopBar(
            title = "从学习通生成题库",
            onBack = onBack,
            actions = {
                if (candidates.isNotEmpty() && !gen.running) {
                    Text(
                        "全选",
                        style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.Medium),
                        color = AppColor.accent(),
                        modifier = Modifier
                            .pressableClick(onClick = {
                                vm.selectAllGenerateCandidates(selectedTasks.size != candidates.size)
                            })
                            .padding(horizontal = Tok.Space.sm, vertical = Tok.Space.sm),
                    )
                    Spacer(Modifier.width(Tok.Space.xs))
                }
            },
        )

        // 中部内容区：可滚动，但底部主操作永远固定在屏幕最下面
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            // 顶部进度或状态横幅（运行中始终吸顶展示，不会被结果挤掉）
            if (gen.running || gen.finished || gen.results.isNotEmpty() || gen.errors.isNotEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Tok.Space.page)
                        .padding(top = Tok.Space.xs, bottom = Tok.Space.sm),
                ) {
                    GenerationProgressCard(
                        gen = gen,
                        onCancel = vm::cancelGenerate,
                        onOpenBank = onOpenBank,
                    )
                }
            }

            if (candidates.isEmpty()) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = Tok.Space.page)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .size(72.dp)
                            .background(AppColor.accentSubtle(), Tok.Radii.lgShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null, tint = AppColor.accent(), modifier = Modifier.size(34.dp))
                    }
                    Spacer(Modifier.height(Tok.Space.lg))
                    Text("还没有可生成的作业 / 考试", style = Tok.TypeScale.title.copy(fontSize = 18.sp), color = AppText.primary())
                    Spacer(Modifier.height(Tok.Space.sm))
                    Text(
                        "学习通尚未登录或作业缓存为空。\n请先在「待办」页登录并刷新学习通作业列表，再回来一键生成。",
                        style = Tok.TypeScale.callout,
                        color = AppText.secondary(),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        lineHeight = 22.sp,
                    )
                    Spacer(Modifier.height(Tok.Space.xl))
                    AppButton(
                        text = "去待办页登录 / 刷新学习通",
                        onClick = onNeedLogin,
                        modifier = Modifier.fillMaxWidth(),
                        kind = AppButtonKind.Primary,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = Tok.Space.page,
                        end = Tok.Space.page,
                        top = Tok.Space.sm,
                        bottom = Tok.Space.xl,
                    ),
                    verticalArrangement = Arrangement.spacedBy(Tok.Space.md),
                ) {
                    item {
                        // 概览卡：数字层级清晰 + 主选择入口
                        Surface(
                            shape = Tok.Radii.lgShape,
                            color = AppColor.accent(),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(Tok.Space.xl)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("已选作业 / 考试", style = Tok.TypeScale.caption, color = AppColor.onAccent().copy(alpha = 0.85f))
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        "共 $totalCourses 门课程 · ${candidates.size} 项",
                                        style = Tok.TypeScale.caption,
                                        color = AppColor.onAccent().copy(alpha = 0.85f),
                                    )
                                }
                                Spacer(Modifier.height(Tok.Space.sm))
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        "${selectedTasks.size}",
                                        color = AppColor.onAccent(),
                                        style = Tok.TypeScale.display.copy(fontSize = 28.sp, lineHeight = 32.sp),
                                    )
                                    Spacer(Modifier.width(Tok.Space.sm))
                                    Text(
                                        "项已选 · 覆盖 $selectedCoursesCount 门课程",
                                        style = Tok.TypeScale.callout,
                                        color = AppColor.onAccent().copy(alpha = 0.9f),
                                        modifier = Modifier.padding(bottom = 4.dp),
                                    )
                                }
                                Spacer(Modifier.height(Tok.Space.lg))
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .background(Color.White.copy(alpha = 0.2f), Tok.Radii.mdShape)
                                        .pressableClick(onClick = {
                                            pickerCourse = null
                                            courseSearch = ""
                                            pickerOpen = true
                                        })
                                        .padding(horizontal = Tok.Space.lg, vertical = Tok.Space.md),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                                        Icon(Icons.Rounded.Layers, contentDescription = null, tint = AppColor.onAccent(), modifier = Modifier.size(20.dp))
                                        Text(
                                            "按课程挑选作业 / 考试",
                                            style = Tok.TypeScale.button,
                                            color = AppColor.onAccent(),
                                        )
                                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = AppColor.onAccent(), modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }

                    if (gen.needLogin) {
                        item {
                            AppCallout(
                                title = "学习通登录已过期",
                                text = "请重新登录学习通后再生成。",
                                kind = CalloutKind.Warning,
                                action = { AppButton("去待办页登录", onClick = onNeedLogin, kind = AppButtonKind.Secondary) },
                            )
                        }
                    }

                    // 课程黑名单入口：按课程管理「无用、不加入题库」的作业 / 考试
                    item {
                        Surface(
                            shape = Tok.Radii.mdShape,
                            color = AppColor.surface(),
                            border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressableClick(onClick = {
                                    vm.ensureGenerateCandidates()
                                    blacklistOpen = true
                                }, pressedScale = 0.99f),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = Tok.Space.lg, vertical = Tok.Space.md),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PsyIconBadge(
                                    icon = Icons.Rounded.Block,
                                    tint = AppColor.warning(),
                                    size = 36.dp,
                                )
                                Spacer(Modifier.width(Tok.Space.md))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "课程黑名单",
                                        style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.SemiBold),
                                        color = AppText.primary(),
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        if (blacklistTotal == 0) "按课程标记无用的作业 / 考试，生成和同步时不再加入"
                                        else "已屏蔽 $blacklistTotal 项作业 / 考试 · 生成和同步时不再加入",
                                        style = Tok.TypeScale.caption,
                                        color = if (blacklistTotal > 0) AppColor.warning() else AppText.secondary(),
                                    )
                                }
                                Icon(
                                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = "打开课程黑名单",
                                    tint = AppText.tertiary(),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // 已选来源摘要（只列已选项，紧凑展示，没选时引导）
                    if (selectedTasks.isEmpty()) {
                        item {
                            AppCallout(
                                title = "还没有勾选内容",
                                text = "点上方「按课程挑选作业 / 考试」，在卡片弹层里按课程勾选。",
                                kind = CalloutKind.Info,
                            )
                        }
                    } else {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("已选来源（${selectedTasks.size}）", style = Tok.TypeScale.headline, color = AppText.primary())
                                Spacer(Modifier.weight(1f))
                                if (!gen.running) {
                                    Text(
                                        "清空",
                                        style = Tok.TypeScale.caption,
                                        color = AppColor.danger(),
                                        modifier = Modifier
                                            .pressableClick(onClick = { vm.selectAllGenerateCandidates(false) })
                                            .padding(Tok.Space.xs),
                                    )
                                }
                            }
                        }
                        items(selectedTasks.take(30), key = { it.taskId }) { task ->
                            SelectedTaskRow(task = task, enabled = !gen.running, onRemove = { vm.toggleGenerateCandidate(task.taskId) })
                        }
                        if (selectedTasks.size > 30) {
                            item {
                                Text(
                                    "其余 ${selectedTasks.size - 30} 项已折叠，可在「按课程挑选」弹层中查看和修改。",
                                    style = Tok.TypeScale.caption,
                                    color = AppText.tertiary(),
                                    modifier = Modifier.padding(horizontal = Tok.Space.xs),
                                )
                            }
                        }
                    }
                }
            }
        }

        // 底部固定操作栏（固定钉在屏幕底部；仅在已有候选任务或正在生成时出现，空态不显示多余的禁用条）
        if (candidates.isNotEmpty() || gen.running) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = AppColor.raised(),
                shadowElevation = 8.dp,
            ) {
                Column(
                    Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = Tok.Space.page, vertical = Tok.Space.md),
                ) {
                    if (gen.running) {
                        AppButton(
                            text = "取消生成（已完成项保留）",
                            onClick = vm::cancelGenerate,
                            modifier = Modifier.fillMaxWidth(),
                            kind = AppButtonKind.Danger,
                        )
                    } else {
                        AppButton(
                            text = if (selectedTasks.isEmpty()) "请先选择作业或考试"
                            else if (selectedCoursesCount == 1) "生成课程题库（已选 ${selectedTasks.size} 项）"
                            else "生成课程题库（${selectedCoursesCount} 门课 · ${selectedTasks.size} 项）",
                            onClick = vm::startGenerate,
                            enabled = selectedTasks.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    // ---------- 多级菜单卡片弹层 ----------
    if (blacklistOpen) {
        BlacklistManagerSheet(vm = vm, onDismiss = { blacklistOpen = false })
    }

    if (pickerOpen) {
        ModalBottomSheet(
            onDismissRequest = { pickerOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = AppColor.page(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.86f).dp)
                    .padding(horizontal = Tok.Space.lg),
            ) {
                // 弹层顶栏
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pickerCourse != null) {
                        AppIconButton(
                            icon = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回课程列表",
                            onClick = { pickerCourse = null },
                        )
                        Spacer(Modifier.width(Tok.Space.xs))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (pickerCourse == null) "选择课程" else (pickerCourse?.ifBlank { "未分类课程" } ?: ""),
                            style = Tok.TypeScale.title.copy(fontSize = 18.sp),
                            color = AppText.primary(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (pickerCourse == null) "共 $totalCourses 门课程 · 点课程卡片查看作业/考试" else "勾选该课程下的作业或考试",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                        )
                    }
                    AppIconButton(
                        icon = Icons.Rounded.Close,
                        contentDescription = "关闭",
                        onClick = { pickerOpen = false },
                    )
                }

                Spacer(Modifier.height(Tok.Space.sm))

                if (pickerCourse == null) {
                    // L1：课程搜索 + 课程卡片网格/列表
                    AppField(
                        value = courseSearch,
                        onValueChange = { courseSearch = it },
                        label = "",
                        placeholder = "搜索课程名称…",
                        leading = {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = AppText.tertiary(), modifier = Modifier.size(18.dp))
                        },
                        trailing = if (courseSearch.isNotEmpty()) ({
                            Box(
                                Modifier.size(32.dp).pressableClick(onClick = { courseSearch = "" }),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "清除", tint = AppText.tertiary(), modifier = Modifier.size(16.dp))
                            }
                        }) else null,
                    )
                    Spacer(Modifier.height(Tok.Space.sm))

                    val groups = remember(candidates, courseSearch) {
                        candidates
                            .groupBy { it.courseName.ifBlank { "未分类课程" } }
                            .toList()
                            .filter { (c, _) -> courseSearch.isBlank() || c.contains(courseSearch.trim(), ignoreCase = true) }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                    ) {
                        if (groups.isEmpty()) {
                            item {
                                Text(
                                    "没有匹配「$courseSearch」的课程",
                                    style = Tok.TypeScale.body,
                                    color = AppText.tertiary(),
                                    modifier = Modifier.padding(Tok.Space.lg),
                                )
                            }
                        }
                        items(groups, key = { it.first }) { (course, list) ->
                            val selectedIn = list.count { it.taskId in state.generateSelected }
                            val allSelected = selectedIn == list.size
                            val partial = selectedIn > 0 && !allSelected
                            Surface(
                                shape = Tok.Radii.mdShape,
                                color = if (allSelected) AppColor.accentSubtle() else AppColor.surface(),
                                border = if (allSelected) androidx.compose.foundation.BorderStroke(1.dp, AppColor.accent().copy(alpha = 0.4f)) else null,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .pressableClick(onClick = { pickerCourse = course }, pressedScale = 0.99f)
                                        .padding(Tok.Space.md),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PsyIconBadge(
                                        icon = Icons.Rounded.School,
                                        tint = if (allSelected) AppColor.accent() else cn.campuslink.app.ui.theme.CoursePalette.hueOf(course, dark = false),
                                        size = 42.dp,
                                    )
                                    Spacer(Modifier.width(Tok.Space.md))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            course,
                                            style = Tok.TypeScale.headline.copy(fontSize = 15.sp),
                                            color = AppText.primary(),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.height(Tok.Space.xxs))
                                        Text(
                                            "共 ${list.size} 项 · 已选 $selectedIn 项",
                                            style = Tok.TypeScale.caption,
                                            color = if (selectedIn > 0) AppColor.accent() else AppText.secondary(),
                                        )
                                    }
                                    // 整组勾选按钮
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (allSelected) AppColor.accent() else AppColor.inset(),
                                        modifier = Modifier
                                            .pressableClick(onClick = {
                                                vm.toggleGenerateCourseSelection(course, !allSelected)
                                            }),
                                    ) {
                                        Row(
                                            Modifier.padding(horizontal = Tok.Space.sm, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            if (allSelected || partial) {
                                                Icon(
                                                    Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = if (allSelected) AppColor.onAccent() else AppColor.accent(),
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
                                            Text(
                                                if (allSelected) "已全选" else "全选",
                                                style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (allSelected) AppColor.onAccent() else AppText.secondary(),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(Tok.Space.xs))
                                    Icon(
                                        Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = "进入课程",
                                        tint = AppText.tertiary(),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // L2：该门课下的作业/考试卡片
                    val courseTasks = remember(candidates, pickerCourse) {
                        candidates.filter { it.courseName.ifBlank { "未分类课程" } == pickerCourse }
                    }
                    val selectedInCourse = courseTasks.count { it.taskId in state.generateSelected }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = Tok.Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "本课程已选 $selectedInCourse / ${courseTasks.size}",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                            modifier = Modifier.weight(1f),
                        )
                        AppButton(
                            text = if (selectedInCourse == courseTasks.size) "取消全选" else "全选本课程",
                            onClick = { vm.toggleGenerateCourseSelection(courseTasks.first().courseName.ifBlank { "未分类课程" }, selectedInCourse != courseTasks.size) },
                            kind = AppButtonKind.Text,
                        )
                    }
                    LazyColumn(
                        modifier = Modifier.weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                    ) {
                        items(courseTasks, key = { it.taskId }) { task ->
                            val selected = task.taskId in state.generateSelected
                            val isExam = task.kind == ChaoxingTask.KIND_EXAM
                            Surface(
                                shape = Tok.Radii.mdShape,
                                color = if (selected) AppColor.accentSubtle() else AppColor.surface(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .pressableClick(onClick = { vm.toggleGenerateCandidate(task.taskId) })
                                        .padding(Tok.Space.md),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier
                                            .size(22.dp)
                                            .background(
                                                if (selected) AppColor.accent() else Color.Transparent,
                                                RoundedCornerShape(7.dp),
                                            )
                                            .padding(1.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (selected) {
                                            Icon(Icons.Rounded.Check, contentDescription = null, tint = AppColor.onAccent(), modifier = Modifier.size(16.dp))
                                        } else {
                                            Box(Modifier.fillMaxSize().background(AppColor.inset(), RoundedCornerShape(6.dp)))
                                        }
                                    }
                                    Spacer(Modifier.width(Tok.Space.md))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            task.title,
                                            style = Tok.TypeScale.body.copy(fontWeight = FontWeight.Medium),
                                            color = AppText.primary(),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.height(Tok.Space.xxs))
                                        Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                                            Text(
                                                if (isExam) "考试" else "作业",
                                                style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (isExam) AppColor.warning() else AppColor.accent(),
                                            )
                                            if (task.statusRaw.isNotBlank()) {
                                                Text(task.statusRaw, style = Tok.TypeScale.caption, color = AppText.secondary())
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(Tok.Space.sm))
                // 弹层底部也带「完成选择」确认按钮，方便单手操作
                Box(Modifier.navigationBarsPadding().padding(bottom = Tok.Space.sm)) {
                    AppButton(
                        text = "完成（已选 ${selectedTasks.size} 项）",
                        onClick = { pickerOpen = false },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * 课程黑名单管理弹层：
 * - L1 课程列表：每门课显示「已屏蔽 N 项」，点进去管理；
 * - L2 课程内任务：已屏蔽的标「黑名单」可移出；未屏蔽的可点「不加入」加入黑名单。
 * 加入后生成/同步更新都会跳过，候选列表也不再出现。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlacklistManagerSheet(
    vm: QuizViewModel,
    onDismiss: () -> Unit,
    initialCourseId: String? = null,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var courseId by rememberSaveable { mutableStateOf(initialCourseId) }
    val allTasks = state.generateCandidates

    LaunchedEffect(initialCourseId) {
        vm.ensureGenerateCandidates()
    }

    // 课程聚合：从候选任务（黑名单已从候选剔除）+ 黑名单条目里取并集
    val courseGroups = remember(allTasks, state.blacklistByCourse) {
        val map = LinkedHashMap<String, Triple<String, List<ChaoxingTask>, List<cn.campuslink.app.data.local.ChaoxingTaskBlacklist>>>()
        allTasks.groupBy { it.courseId.ifBlank { it.courseName } }.forEach { (cid, list) ->
            val name = list.first().courseName.ifBlank { "未分类课程" }
            map[cid] = Triple(name, list, state.blacklistByCourse[cid].orEmpty())
        }
        state.blacklistByCourse.forEach { (cid, bl) ->
            if (!map.containsKey(cid)) {
                map[cid] = Triple(bl.firstOrNull()?.courseName?.ifBlank { "未分类课程" } ?: "未分类课程", emptyList(), bl)
            }
        }
        map.toList()
    }
    val blacklistTotal = state.blacklistByCourse.values.sumOf { it.size }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = AppColor.page(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.86f).dp)
                .padding(horizontal = Tok.Space.lg),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (courseId != null) {
                    AppIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回课程列表",
                        onClick = { courseId = null },
                    )
                    Spacer(Modifier.width(Tok.Space.xs))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (courseId == null) "课程黑名单" else (courseGroups.firstOrNull { it.first == courseId }?.second?.first ?: "课程黑名单"),
                        style = Tok.TypeScale.title.copy(fontSize = 18.sp),
                        color = AppText.primary(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (courseId == null) "共 ${courseGroups.size} 门课程 · 已屏蔽 $blacklistTotal 项" else "点「不加入」把无用的作业 / 考试加入黑名单",
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                    )
                }
                AppIconButton(
                    icon = Icons.Rounded.Close,
                    contentDescription = "关闭",
                    onClick = onDismiss,
                )
            }
            Spacer(Modifier.height(Tok.Space.sm))

            val currentCourse = courseId
            if (currentCourse == null) {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                ) {
                    if (courseGroups.isEmpty()) {
                        item {
                            AppCallout(
                                title = "还没有课程",
                                text = "请先在「待办」页登录并刷新学习通作业列表，再来设置黑名单。",
                                kind = CalloutKind.Info,
                            )
                        }
                    }
                    items(courseGroups, key = { it.first }) { (cid, triple) ->
                        val (name, tasks, bl) = triple
                        Surface(
                            shape = Tok.Radii.mdShape,
                            color = AppColor.surface(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .pressableClick(onClick = { courseId = cid }, pressedScale = 0.99f)
                                    .padding(Tok.Space.md),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PsyIconBadge(
                                    icon = Icons.Rounded.School,
                                    tint = if (bl.isNotEmpty()) AppColor.warning() else cn.campuslink.app.ui.theme.CoursePalette.hueOf(name, dark = false),
                                    size = 42.dp,
                                )
                                Spacer(Modifier.width(Tok.Space.md))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        name,
                                        style = Tok.TypeScale.headline.copy(fontSize = 15.sp),
                                        color = AppText.primary(),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(Tok.Space.xxs))
                                    Text(
                                        "共 ${tasks.size + bl.size} 项 · 已屏蔽 ${bl.size} 项",
                                        style = Tok.TypeScale.caption,
                                        color = if (bl.isNotEmpty()) AppColor.warning() else AppText.secondary(),
                                    )
                                }
                                Icon(
                                    Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = "进入课程",
                                    tint = AppText.tertiary(),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                val triple = courseGroups.firstOrNull { it.first == currentCourse }?.second
                val tasks = triple?.second.orEmpty()
                val bl = triple?.third.orEmpty()
                val blKeys = remember(bl) { bl.map { it.taskKey }.toSet() }
                // 已屏蔽的条目 + 未屏蔽的任务（黑名单里但已不在本机缓存里的也保留，便于移出）。
                // 第三元是真实 taskKey：已屏蔽条目不能从显示用的 task 反推（无 detailUrl 时 bankSourceKey 会变成标题哈希，与黑名单键对不上）。
                data class BlacklistRow(val task: ChaoxingTask, val blocked: Boolean, val taskKey: String)
                val rows = remember(tasks, bl) {
                    val out = mutableListOf<BlacklistRow>()
                    bl.forEach { b ->
                        val cached = tasks.firstOrNull { ChaoxingBankMapper.bankSourceKey(it) == b.taskKey }
                        val display = cached ?: ChaoxingTask(
                            taskId = b.taskKey,
                            courseId = b.courseId,
                            courseName = b.courseName,
                            kind = b.kind,
                            title = b.title,
                            statusRaw = "",
                            pending = false,
                            deadline = null,
                            deadlineRaw = null,
                            detailUrl = null,
                            fetchedAt = b.createdAt,
                        )
                        out += BlacklistRow(display, true, b.taskKey)
                    }
                    tasks.filter { ChaoxingBankMapper.bankSourceKey(it) !in blKeys }.forEach { t ->
                        out += BlacklistRow(t, false, ChaoxingBankMapper.bankSourceKey(t))
                    }
                    out
                }
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                ) {
                    if (rows.isEmpty()) {
                        item {
                            AppCallout(
                                title = "没有可管理的作业 / 考试",
                                text = "该课程暂无缓存的作业 / 考试。",
                                kind = CalloutKind.Info,
                            )
                        }
                    }
                    items(rows, key = { it.task.taskId }) { row ->
                        val task = row.task
                        val blocked = row.blocked
                        val isExam = task.kind == ChaoxingTask.KIND_EXAM
                        Surface(
                            shape = Tok.Radii.mdShape,
                            color = AppColor.surface(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        task.title,
                                        style = Tok.TypeScale.body.copy(fontWeight = FontWeight.Medium),
                                        color = if (blocked) AppText.secondary() else AppText.primary(),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(Tok.Space.xxs))
                                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                                        Text(
                                            if (isExam) "考试" else "作业",
                                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (isExam) AppColor.warning() else AppColor.accent(),
                                        )
                                        if (blocked) {
                                            Text("已屏蔽 · 生成/同步不加入", style = Tok.TypeScale.caption, color = AppColor.warning())
                                        } else if (task.statusRaw.isNotBlank()) {
                                            Text(task.statusRaw, style = Tok.TypeScale.caption, color = AppText.secondary())
                                        }
                                    }
                                }
                                Spacer(Modifier.width(Tok.Space.sm))
                                if (blocked) {
                                    AppButton(
                                        text = "移出",
                                        onClick = { vm.removeTaskFromBlacklist(row.taskKey, task.title) },
                                        kind = AppButtonKind.Text,
                                    )
                                } else {
                                    AppButton(
                                        text = "不加入",
                                        onClick = { vm.addTaskToBlacklist(task) },
                                        kind = AppButtonKind.Text,
                                    )
                                }
                            }
                        }
                    }
                    if (bl.isNotEmpty()) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(top = Tok.Space.xs)) {
                                AppButton(
                                    text = "清空本课程黑名单（${bl.size} 项）",
                                    onClick = { vm.clearCourseBlacklist(currentCourse, triple?.first.orEmpty()) },
                                    modifier = Modifier.fillMaxWidth(),
                                    kind = AppButtonKind.Secondary,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Tok.Space.sm))
            Box(Modifier.navigationBarsPadding().padding(bottom = Tok.Space.sm)) {
                AppButton(
                    text = "完成",
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun SelectedTaskRow(task: ChaoxingTask, enabled: Boolean, onRemove: () -> Unit) {
    Surface(
        shape = Tok.Radii.mdShape,
        color = AppColor.surface(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tok.Space.lg, vertical = Tok.Space.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(task.title, style = Tok.TypeScale.body.copy(fontWeight = FontWeight.Medium), color = AppText.primary(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(Tok.Space.xxs))
                Text(
                    "${task.courseName.ifBlank { "未分类" }} · ${task.statusRaw.ifBlank { if (task.kind == ChaoxingTask.KIND_EXAM) "考试" else "作业" }}",
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (enabled) {
                Box(
                    Modifier
                        .size(32.dp)
                        .pressableClick(onClick = onRemove),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "移除", tint = AppText.tertiary(), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun GenerationProgressCard(
    gen: cn.campuslink.app.ui.ChaoxingGenerateUiState,
    onCancel: () -> Unit,
    onOpenBank: (String) -> Unit,
) {
    var showResults by remember { mutableStateOf(false) }
    AppCard(contentPadding = Tok.Space.lg) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PsyIconBadge(
                    icon = if (gen.running) Icons.Rounded.Description else Icons.Rounded.CheckCircle,
                    tint = if (gen.running) AppColor.accent() else AppColor.success(),
                    size = 36.dp,
                )
                Spacer(Modifier.width(Tok.Space.md))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (gen.running) "正在生成题库…" else gen.message.ifBlank { "生成结果" },
                        style = Tok.TypeScale.headline.copy(fontSize = 15.sp),
                        color = AppText.primary(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (gen.taskTotal > 1) {
                        Text("任务 ${gen.taskIndex}/${gen.taskTotal}", style = Tok.TypeScale.caption, color = AppText.secondary())
                    }
                }
                if (gen.results.isNotEmpty() && !gen.running) {
                    AppButton(
                        text = if (showResults) "收起" else "详情",
                        onClick = { showResults = !showResults },
                        kind = AppButtonKind.Text,
                    )
                }
            }
            Spacer(Modifier.height(Tok.Space.md))
            LinearProgressIndicator(
                progress = { gen.overallFraction },
                modifier = Modifier.fillMaxWidth().height(5.dp),
                color = if (gen.running) AppColor.accent() else AppColor.success(),
                trackColor = AppColor.inset(),
            )
            if (gen.message.isNotBlank() && gen.running) {
                Spacer(Modifier.height(Tok.Space.sm))
                Text(gen.message, style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (showResults || gen.running) {
                if (gen.results.isNotEmpty()) {
                    Spacer(Modifier.height(Tok.Space.sm))
                    gen.results.forEach { r ->
                        Surface(
                            shape = Tok.Radii.smShape,
                            color = AppColor.inset(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .pressableClick(onClick = { onOpenBank(r.bankId) }),
                        ) {
                            Column(Modifier.padding(Tok.Space.sm)) {
                                Text(r.bankName, style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.SemiBold), color = AppText.primary(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    (if (r.isNewBank) "新建" else "更新") + " · 共 ${r.total} 题 · 新增 ${r.inserted} · 更新 ${r.updated} · 未变 ${r.unchanged}" +
                                        (if (r.skippedBlacklisted > 0) " · 黑名单跳过 ${r.skippedBlacklisted} 项" else "") +
                                        if (r.noAnswerCount > 0) " · ${r.noAnswerCount} 题暂无答案" else "",
                                    style = Tok.TypeScale.caption,
                                    color = AppText.secondary(),
                                )
                            }
                        }
                    }
                }
                if (gen.errors.isNotEmpty()) {
                    Spacer(Modifier.height(Tok.Space.sm))
                    AppCallout(
                        text = gen.errors.take(4).joinToString("\n") + if (gen.errors.size > 4) "\n……" else "",
                        kind = CalloutKind.Warning,
                    )
                }
            }
        }
    }
}
