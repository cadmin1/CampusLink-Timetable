package cn.campuslink.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.local.LocalOverride
import cn.campuslink.app.data.local.LocalTerm
import cn.campuslink.app.data.timetable.ConflictHit
import cn.campuslink.app.data.timetable.ConflictKind
import cn.campuslink.app.data.timetable.TermCalendar
import cn.campuslink.app.data.timetable.WeekRules
import java.time.LocalDate
import java.util.UUID
import cn.campuslink.app.ui.theme.AppTextField
import cn.campuslink.app.ui.theme.AppDialog
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick
import androidx.compose.foundation.layout.fillMaxSize
import cn.campuslink.app.ui.theme.AppText
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import cn.campuslink.app.ui.theme.AppSheet
import cn.campuslink.app.ui.theme.AppSheetTitle
import cn.campuslink.app.ui.theme.AppActionBar
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppStepButton
import cn.campuslink.app.ui.theme.AppButtonKind
import androidx.compose.ui.text.style.TextOverflow

private const val MAX_WEEK = 30

// ======================================================================
// 冲突提示（非阻断）
// ======================================================================

/**
 * 保存前的冲突提示。
 *
 * 关键在**「仍然保存」必须是一等按钮**，而不是藏在次要位置：
 * 排课本就有大量"看起来冲突但实际没问题"的情况，把提示做成阻断
 * 会逼用户去改一个本来正确的课表。
 */
@Composable
fun ConflictDialog(
    conflicts: List<ConflictHit>,
    onDismiss: () -> Unit,
    onSaveAnyway: () -> Unit,
) {
    val hard = conflicts.filter { it.kind == ConflictKind.TIME }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hard.isEmpty()) "时间上不冲突，但教室重复" else "时间冲突") },
        text = {
            Column {
                Text(
                    if (hard.isEmpty()) {
                        "同一天有别的课用了同一间教室，确认一下是不是写错了。"
                    } else {
                        "同一天同一时段已经有别的课了。如果确实是临时安排，可以继续保存。"
                    },
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
                Spacer(Modifier.height(10.dp))
                conflicts.take(5).forEach { c ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text(
                            if (c.kind == ConflictKind.TIME) "时间" else "教室",
                            style = Tok.TypeScale.micro,
                            color = if (c.kind == ConflictKind.TIME) {
                                AppColor.danger()
                            } else {
                                AppColor.warning()
                            },
                            modifier = Modifier.width(40.dp),
                        )
                        Text(c.message, style = Tok.TypeScale.caption)
                    }
                }
                if (conflicts.size > 5) {
                    Text(
                        "还有 ${conflicts.size - 5} 条…",
                        style = Tok.TypeScale.micro,
                        color = AppText.secondary(),
                    )
                }
            }
        },
        confirmButton = { AppButton(text = "仍然保存", onClick = onSaveAnyway, kind = AppButtonKind.Primary) },
        dismissButton = { AppButton(text = "返回修改", onClick = onDismiss, kind = AppButtonKind.Text) },
    )
}

// ======================================================================
// 课程详情
// ======================================================================

@Composable
fun CourseDetailDialog(
    entry: LocalEntry,
    overrides: List<LocalOverride>,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onAdjust: () -> Unit,
    onDelete: () -> Unit,
    onRevokeOverride: (String) -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }

    // 底部弹层而不是居中弹窗：看课表时点开一门课，是想"边看边确认"，
    // 弹层从下面推上来，上面的课表还露着，空间关系清楚；
    // 居中弹窗会把整个课表挡住，看完还得先关掉才能对照。
    AppSheet(onDismiss = onDismiss) {
        AppSheetTitle(
            text = entry.courseName,
            subtitle = "周${TermCalendar.dayLabel(entry.dayOfWeek)} " +
                "第 ${entry.periodStart}-${entry.periodEnd} 节",
        )
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
                DetailLine(
                    "时间",
                    "周${TermCalendar.dayLabel(entry.dayOfWeek)} " +
                        "第 ${entry.periodStart}-${entry.periodEnd} 节",
                )
                DetailLine("周次", WeekRules.label(entry.weekPattern, entry.weekNumbers) ?: "每周")
                entry.classroomRaw?.takeIf { it.isNotBlank() }?.let { DetailLine("教室", it) }
                entry.teacherName?.takeIf { it.isNotBlank() }?.let { DetailLine("教师", it) }
                // 旧版本导入时用课程名兜底过 courseCode，库里存着一批脏数据。
                // 新数据已经不再兜底，但旧数据不会自己变干净 ——
                // 值等于课程名时当作"没有代码"处理，比显示一行假代码强。
                entry.courseCode
                    .takeIf { it.isNotBlank() && it != entry.courseName }
                    ?.let { DetailLine("课程代码", it) }
                // 备注里常常是一整段教务系统导出的元数据（教学班/考核/学时/学分…），
                // 直接铺开会占掉大半屏。默认折叠到 3 行，想看的自己展开。
                entry.note?.takeIf { it.isNotBlank() }?.let { note ->
                    var noteExpanded by remember { mutableStateOf(false) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(
                            "备注",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                            modifier = Modifier.width(64.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                note,
                                style = Tok.TypeScale.callout,
                                color = AppText.primary(),
                                maxLines = if (noteExpanded) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (note.length > 40) {
                                Text(
                                    if (noteExpanded) "收起" else "展开",
                                    style = Tok.TypeScale.caption,
                                    color = AppColor.accent(),
                                    modifier = Modifier
                                        .padding(top = Tok.Space.xs)
                                        .pressableClick(
                                            onClick = { noteExpanded = !noteExpanded },
                                            pressedScale = 1f,
                                        ),
                                )
                            }
                        }
                    }
                }

                if (entry.syncState == "CONFLICT") {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "这条在其他设备被改过，尚未合并",
                        style = Tok.TypeScale.micro,
                        color = AppColor.danger(),
                    )
                }

                if (overrides.isNotEmpty()) {
                    Spacer(Modifier.height(Tok.Space.md))
                    Text("已调整的课次", style = Tok.TypeScale.micro)
                    overrides.forEach { ov ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = Tok.Space.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(ov.date, style = Tok.TypeScale.caption)
                                Text(
                                    if (ov.cancelled) {
                                        "停课"
                                    } else {
                                        "改到 周${TermCalendar.dayLabel(ov.dayOfWeek ?: 1)} " +
                                            "第 ${ov.periodStart}-${ov.periodEnd} 节"
                                    },
                                    style = Tok.TypeScale.micro,
                                    color = AppColor.warning(),
                                )
                            }
                            AppButton(
                                text = "撤销",
                                onClick = { onRevokeOverride(ov.overrideId) },
                                kind = AppButtonKind.Text,
                            )
                        }
                    }
                }
        }

        // 操作条：破坏性操作单独放左边，主动作在右边。
        // 原来四个按钮同权并排（删除/关闭/调课/编辑），用户没法一眼看出
        // 哪个是"改这门课"、哪个是"删掉它"。
        AppActionBar {
            Text(
                "删除",
                style = Tok.TypeScale.callout,
                color = AppColor.danger(),
                modifier = Modifier
                    .padding(horizontal = Tok.Space.sm)
                    .pressableClick(onClick = { confirmDelete = true }, pressedScale = 1f),
            )
            Spacer(Modifier.weight(1f))
            AppButton(
                text = "调课",
                onClick = onAdjust,
                kind = AppButtonKind.Secondary,
            )
            AppButton(
                text = "编辑",
                onClick = onEdit,
                kind = AppButtonKind.Primary,
            )
        }
    }

    if (confirmDelete) {
        AppDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除这门课？") },
            text = { Text("「${entry.courseName}」将从课表中移除，此操作不可撤销。") },
            confirmButton = {
                AppButton(
                    text = "删除",
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                    kind = AppButtonKind.Danger,
                )
            },
            dismissButton = {
                AppButton(text = "取消", onClick = { confirmDelete = false }, kind = AppButtonKind.Text)
            },
        )
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(
            label,
            style = Tok.TypeScale.caption,
            color = AppText.secondary(),
            modifier = Modifier.width(64.dp),
        )
        Text(value, style = Tok.TypeScale.callout)
    }
}

// ======================================================================
// 新增 / 编辑课程
// ======================================================================

@Composable
fun CourseEditorScreen(
    initial: LocalEntry?,
    termId: String,
    onClose: () -> Unit,
    onSave: (LocalEntry) -> Unit,
) {
    var name by remember { mutableStateOf(initial?.courseName ?: "") }
    var room by remember { mutableStateOf(initial?.classroomRaw ?: "") }
    var note by remember { mutableStateOf(initial?.note ?: "") }
    var teacher by remember { mutableStateOf(initial?.teacherName ?: "") }
    var day by remember { mutableIntStateOf(initial?.dayOfWeek ?: 1) }
    var start by remember { mutableIntStateOf(initial?.periodStart ?: 1) }
    var end by remember { mutableIntStateOf(initial?.periodEnd ?: 2) }
    var pattern by remember { mutableStateOf(initial?.weekPattern ?: WeekRules.ALL) }

    val existingWeeks = remember(initial) {
        WeekRules.parseNumbers(initial?.weekNumbers).orEmpty()
    }
    var weekFrom by remember { mutableIntStateOf(existingWeeks.firstOrNull() ?: 1) }
    var weekTo by remember { mutableIntStateOf(existingWeeks.lastOrNull() ?: 16) }

    // ## 为什么从弹窗改成整屏页
    //
    // 星期有 7 个选项，弹窗宽度根本装不下 —— 之前只能横向滚动，
    // 而用户看不出"这里能滑"，等于加不了周末的课。
    // 表单本身也有 5 个字段 + 3 组 chip，挤在弹窗里必须滚动才能看完。
    //
    // 整屏页一次解决两件事：宽度够放下 7 个 chip，高度够一屏看完表单。
    fun doSave() {
        onSave(
            buildEntry(
                initial = initial,
                termId = termId,
                name = name.trim(),
                room = room.trim(),
                teacher = teacher.trim(),
                note = note.trim(),
                day = day,
                start = start,
                end = end,
                pattern = pattern,
                weekFrom = weekFrom,
                weekTo = weekTo,
            ),
        )
    }

    // 整屏页面：顶部返回栏 + 可滚动表单。
    //
    // 不套 Dialog：Dialog 的窗口铺不满状态栏，顶部会留一条被压暗的灰边。
    // 用真实路由承载之后，它和别的二级页（登录、导入、提醒）是同一套行为 ——
    // 返回、转场、状态恢复都统一了。
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
                AppTopBar(
                    title = if (initial == null) "添加课程" else "编辑课程",
                    onBack = onClose,
                    actions = {
                        Text(
                            "保存",
                            style = Tok.TypeScale.button,
                            color = if (name.isNotBlank()) {
                                AppColor.accent()
                            } else {
                                AppText.tertiary()
                            },
                            modifier = Modifier
                                .padding(horizontal = Tok.Space.md)
                                .pressableClick(
                                    onClick = { if (name.isNotBlank()) doSave() },
                                    enabled = name.isNotBlank(),
                                    pressedScale = 1f,
                                ),
                        )
                    },
                )
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Tok.Space.page)
                        .padding(bottom = Tok.Space.xxl),
                ) {
                AppTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("课程名 *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Tok.Space.sm))
                AppTextField(
                    value = room,
                    onValueChange = { room = it },
                    label = { Text("教室") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Tok.Space.sm))
                AppTextField(
                    value = teacher,
                    onValueChange = { teacher = it },
                    label = { Text("教师") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(14.dp))
                FieldLabel("星期")
                ChipRow(
                    options = DAY_SHORT.mapIndexed { i, s -> (i + 1) to "周$s" },
                    selected = day,
                    onSelect = { day = it },
                )

                Spacer(Modifier.height(14.dp))
                FieldLabel("节次")
                // 同调课弹层：并排在 320dp 宽的屏上会溢出，改为上下各一行
                NumberStepper("开始", start) {
                    start = it.coerceIn(1, 20)
                    if (end < start) end = start
                }
                Spacer(Modifier.height(Tok.Space.sm))
                NumberStepper("结束", end) {
                    end = it.coerceIn(start, 20)
                }

                Spacer(Modifier.height(14.dp))
                FieldLabel("周次")
                ChipRow(
                    options = listOf(
                        WeekRules.ALL to "每周",
                        WeekRules.ODD to "单周",
                        WeekRules.EVEN to "双周",
                        WeekRules.CUSTOM to "自定义",
                    ),
                    selected = pattern,
                    onSelect = { pattern = it },
                )
                if (pattern == WeekRules.CUSTOM) {
                    Spacer(Modifier.height(Tok.Space.sm))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NumberStepper("从", weekFrom) {
                            weekFrom = it.coerceIn(1, MAX_WEEK)
                            if (weekTo < weekFrom) weekTo = weekFrom
                        }
                        Spacer(Modifier.width(Tok.Space.md))
                        NumberStepper("到", weekTo) {
                            weekTo = it.coerceIn(weekFrom, MAX_WEEK)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                AppTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（仅自己可见）") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
    }
}

// ======================================================================
// 调课 / 停课
// ======================================================================

/**
 * 调课 / 停课。
 *
 * 作用域是**某一次课次**（第 N 周 周X 那一节），不是整门课 ——
 * 这正是"调课"与"改课程"的区别，也是为什么这个入口在课程详情里
 * 而不是和"编辑"合并。
 *
 * 日期用「第几周 + 星期几」表达而不是日历选择器：学生脑子里的
 * 坐标就是周次，而且这样可以避免引入一个沉重的日历控件。
 */
@Composable
fun OverrideDialog(
    entry: LocalEntry,
    termStart: LocalDate?,
    defaultWeek: Int,
    existing: List<LocalOverride>,
    onDismiss: () -> Unit,
    onSave: (LocalOverride) -> Unit,
) {
    var week by remember { mutableIntStateOf(defaultWeek.coerceIn(1, MAX_WEEK)) }
    var cancelled by remember { mutableStateOf(false) }
    var newDay by remember { mutableIntStateOf(entry.dayOfWeek) }
    var newStart by remember { mutableIntStateOf(entry.periodStart) }
    var newEnd by remember { mutableIntStateOf(entry.periodEnd) }
    var newRoom by remember { mutableStateOf(entry.classroomRaw ?: "") }

    if (termStart == null) {
        AppDialog(
            onDismissRequest = onDismiss,
            title = { Text("先设置开学日") },
            text = {
                Text(
                    "调课和停课是针对**某一天的那一次课**的，所以需要知道" +
                        "第 N 周对应哪几天。请在学期设置里填一下开学日。",
                    style = Tok.TypeScale.callout,
                )
            },
            confirmButton = { AppButton(text = "知道了", onClick = onDismiss, kind = AppButtonKind.Primary) },
        )
        return
    }

    val firstMonday = TermCalendar.firstMonday(termStart)
    val originalDate = TermCalendar.dateOf(firstMonday, week, entry.dayOfWeek)
    val iso = TermCalendar.toIso(originalDate)
    val already = existing.firstOrNull { it.date == iso }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("调课 / 停课") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(entry.courseName, style = Tok.TypeScale.headline)
                Spacer(Modifier.height(10.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("第", style = Tok.TypeScale.caption)
                    Spacer(Modifier.width(6.dp))
                    NumberStepper("", week) { week = it.coerceIn(1, MAX_WEEK) }
                    Spacer(Modifier.width(Tok.Space.sm))
                    Text("周", style = Tok.TypeScale.caption)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "原课次：周${TermCalendar.dayLabel(entry.dayOfWeek)} " +
                        "第 ${entry.periodStart}-${entry.periodEnd} 节 · $iso",
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
                if (already != null) {
                    Spacer(Modifier.height(Tok.Space.xs))
                    Text(
                        "这一次已经调整过，保存会覆盖原来的调整。",
                        style = Tok.TypeScale.micro,
                        color = AppColor.warning(),
                    )
                }

                Spacer(Modifier.height(14.dp))
                ChipRow(
                    options = listOf(false to "改时间", true to "停课"),
                    selected = cancelled,
                    onSelect = { cancelled = it },
                )

                if (!cancelled) {
                    Spacer(Modifier.height(14.dp))
                    FieldLabel("改到星期")
                    ChipRow(
                        options = DAY_SHORT.mapIndexed { i, s -> (i + 1) to "周$s" },
                        selected = newDay,
                        onSelect = { newDay = it },
                    )
                    Spacer(Modifier.height(Tok.Space.md))
                    FieldLabel("节次")
                    // 开始/结束各占一行：两个带标签的步进器并排需要 324dp，
                    // 而弹层内容区在 360dp 屏上只有 299dp，右侧的"+"会被裁掉。
                    // 步进按钮要 48dp 触控区（点不中是最容易让人放弃的地方），
                    // 所以这里让出宽度而不是缩按钮。
                    NumberStepper("开始", newStart) {
                        newStart = it.coerceIn(1, 20)
                        if (newEnd < newStart) newEnd = newStart
                    }
                    Spacer(Modifier.height(Tok.Space.sm))
                    NumberStepper("结束", newEnd) {
                        newEnd = it.coerceIn(newStart, 20)
                    }
                    Spacer(Modifier.height(Tok.Space.md))
                    AppTextField(
                        value = newRoom,
                        onValueChange = { newRoom = it },
                        label = { Text("教室（留空则不变）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            AppButton(
                // 停课与调课是两种语义，按钮文案要跟着变
                text = if (cancelled) "标记停课" else "保存调整",
                kind = AppButtonKind.Primary,
                onClick = {
                    onSave(
                        LocalOverride(
                            // 同一次课次复用既有记录的 id，语义是"覆盖"而不是"新增"
                            overrideId = already?.overrideId ?: "OVR-${UUID.randomUUID()}",
                            entryId = entry.entryId,
                            date = iso,
                            cancelled = cancelled,
                            dayOfWeek = if (cancelled) null else newDay,
                            periodStart = if (cancelled) null else newStart,
                            periodEnd = if (cancelled) null else newEnd,
                            classroomRaw = if (cancelled) null else newRoom.ifBlank { null },
                            note = null,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                },
            )
        },
        dismissButton = { AppButton(text = "取消", onClick = onDismiss, kind = AppButtonKind.Text) },
    )
}

// ======================================================================
// 学期
// ======================================================================

@Composable
fun TermDialog(
    terms: List<LocalTerm>,
    currentTermId: String,
    onDismiss: () -> Unit,
    onSwitch: (String) -> Unit,
    onCreate: (String, String?) -> Unit,
    onUpdate: (LocalTerm) -> Unit,
    onDelete: (String) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newStart by remember { mutableStateOf("") }
    var editingStart by remember { mutableStateOf<String?>(null) }

    val current = terms.firstOrNull { it.termId == currentTermId }

    if (creating) {
        AppDialog(
            onDismissRequest = { creating = false },
            title = { Text("新建学期") },
            text = {
                Column {
                    AppTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("学期名称") },
                        placeholder = { Text("如：2026 秋季学期") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(Tok.Space.sm))
                    AppTextField(
                        value = newStart,
                        onValueChange = { newStart = it },
                        label = { Text("开学日（可选）") },
                        placeholder = { Text("例如 2026-09-07") },
                        supportingText = {
                            Text("填了才能用今日视图与调课功能")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                AppButton(
                    text = "创建",
                    onClick = {
                        onCreate(newName, newStart.trim().ifBlank { null })
                        creating = false
                    },
                    enabled = newName.isNotBlank(),
                )
            },
            dismissButton = {
                AppButton(text = "取消", onClick = { creating = false }, kind = AppButtonKind.Text)
            },
        )
        return
    }

    if (editingStart != null) {
        AppDialog(
            onDismissRequest = { editingStart = null },
            title = { Text("设置开学日") },
            text = {
                Column {
                    Text(
                        "第 1 周 = 包含开学日的那个自然周（周一到周日）。",
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                    )
                    Spacer(Modifier.height(10.dp))
                    AppTextField(
                        value = editingStart ?: "",
                        onValueChange = { editingStart = it },
                        label = { Text("开学日") },
                        placeholder = { Text("例如 2026-09-07") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(Tok.Space.sm))
                    AppButton(
                        text = "设为本周一",
                        kind = AppButtonKind.Text,
                        onClick = {
                            val monday = LocalDate.now()
                                .minusDays((LocalDate.now().dayOfWeek.value - 1).toLong())
                            editingStart = TermCalendar.toIso(monday)
                        },
                    )
                }
            },
            confirmButton = {
                AppButton(
                    text = "保存",
                    onClick = {
                        val iso = editingStart?.trim()?.ifBlank { null }
                        current?.let { onUpdate(it.copy(startDate = iso)) }
                        editingStart = null
                    },
                )
            },
            dismissButton = {
                AppButton(text = "取消", onClick = { editingStart = null }, kind = AppButtonKind.Text)
            },
        )
        return
    }

    // 底部弹层：学期是"从列表里挑一个"，和作息选择同一类动作。
    AppSheet(onDismiss = onDismiss) {
        AppSheetTitle(
            text = "学期",
            subtitle = "第 1 周 = 包含开学日的那个自然周",
        )
        Column(Modifier.verticalScroll(rememberScrollState())) {
                terms.forEach { t ->
                    val active = t.termId == currentTermId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onSwitch(t.termId) }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                t.name,
                                style = Tok.TypeScale.body,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) {
                                    AppColor.accent()
                                } else {
                                    AppText.primary()
                                },
                            )
                            Text(
                                t.startDate?.let { "开学日 $it" } ?: "未设置开学日",
                                style = Tok.TypeScale.micro,
                                color = AppText.secondary(),
                            )
                        }
                        if (active) {
                            Text(
                                "当前",
                                style = Tok.TypeScale.micro,
                                color = AppColor.accent(),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                AppButton(
                    text = "＋ 新建学期",
                    onClick = { creating = true },
                    kind = AppButtonKind.Text,
                )
                current?.let {
                    AppButton(
                        text = "设置开学日",
                        onClick = { editingStart = it.startDate ?: "" },
                        kind = AppButtonKind.Text,
                    )
                    Spacer(Modifier.height(Tok.Space.xs))
                    AppButton(
                        text = "删除当前学期（课程会保留）",
                        onClick = { onDelete(it.termId) },
                        enabled = terms.size > 1,
                        kind = AppButtonKind.Danger,
                    )
                }
        }
    }
}

// ======================================================================
// 复用控件
// ======================================================================

@Composable
fun FieldLabel(text: String) {
    if (text.isNotBlank()) {
        Text(
            text,
            style = Tok.TypeScale.micro,
            color = AppText.secondary(),
            modifier = Modifier.padding(bottom = Tok.Space.xs),
        )
    }
}

/**
 * 单选 chip 组。
 *
 * ## 为什么用 FlowRow 而不是横向滚动
 *
 * 星期有 7 个选项，横向排布在 360dp 屏幕上必然溢出。原来用 `horizontalScroll`，
 * 技术上能滚到周六周日 —— 但**用户看不出可以滚**：屏幕上只看到「周一…周五」
 * 加半个「周」字，绝大多数人不会想到去滑它，等于加不了周末的课。
 *
 * 换行之后 7 个 chip 分两行全部可见，代价是多占一行高度，值。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> ChipRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Box(
                Modifier
                    .background(
                        if (active) {
                            AppColor.accent()
                        } else {
                            AppColor.inset()
                        },
                        RoundedCornerShape(999.dp),
                    )
                    .clickable { onSelect(value) }
                    .padding(horizontal = Tok.Space.md, vertical = 6.dp),
            ) {
                Text(
                    label,
                    style = Tok.TypeScale.micro,
                    color = if (active) AppColor.onAccent() else AppText.secondary(),
                )
            }
        }
    }
}

@Composable
fun NumberStepper(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (label.isNotBlank()) {
            Text(
                label,
                style = Tok.TypeScale.micro,
                color = AppText.secondary(),
            )
            Spacer(Modifier.width(6.dp))
        }
        AppStepButton("−", onClick = { onChange(value - 1) }, contentDescription = "减少")
        Box(Modifier.width(Tok.Space.xxl), contentAlignment = Alignment.Center) {
            Text("$value", style = Tok.TypeScale.headline)
        }
        AppStepButton("+", onClick = { onChange(value + 1) }, contentDescription = "增加")
    }
}

// ======================================================================
// 工具
// ======================================================================

private fun buildEntry(
    initial: LocalEntry?,
    termId: String,
    name: String,
    room: String,
    teacher: String,
    note: String,
    day: Int,
    start: Int,
    end: Int,
    pattern: String,
    weekFrom: Int,
    weekTo: Int,
): LocalEntry {
    val base = initial ?: LocalEntry(
        entryId = "TTE-${UUID.randomUUID()}",
        termId = termId,
        courseCode = "",
        courseName = "",
        teachingClassCode = null,
        teacherName = null,
        dayOfWeek = 1,
        periodStart = 1,
        periodEnd = 1,
        startTime = null,
        endTime = null,
        weekPattern = WeekRules.ALL,
        weekNumbers = null,
        classroomRaw = null,
        note = null,
        color = null,
        source = "MANUAL",
        serverVersion = 0,
        syncState = "PENDING_UPLOAD",
        updatedAt = 0L,
        deletedAt = null,
    )
    return base.copy(
        courseName = name,
        courseCode = base.courseCode,
        classroomRaw = room.ifBlank { null },
        teacherName = teacher.ifBlank { null },
        note = note.ifBlank { null },
        dayOfWeek = day,
        periodStart = start,
        periodEnd = end,
        weekPattern = pattern,
        weekNumbers = if (pattern == WeekRules.CUSTOM) {
            WeekRules.toCsv((weekFrom..weekTo).toList())
        } else {
            null
        },
    )
}

/**
 * 开学日引导。
 *
 * 没有开学日就算不出"现在是第几周"，周视图只能停在第 1 周 ——
 * 用户得自己一周周点过去，很烦。
 *
 * 但**不能替他猜一个日期**：猜错会让"第 N 周"整体偏移，
 * 他看到的是别人的课表，而且不会意识到要核对。
 *
 * 所以这里问一个他一定答得上来的问题：**现在是第几周**。
 * 比"开学是哪天"容易回忆得多，答完直接反推开学日。
 */
@Composable
fun StartDatePromptDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var mode by remember { mutableIntStateOf(0) }   // 0=按周次反推，1=直接填日期
    var currentWeek by remember { mutableIntStateOf(1) }
    var manualDate by remember { mutableStateOf("") }

    val today = java.time.LocalDate.now()
    val derived = remember(currentWeek) {
        // 今天所在周的周一，往回推 (N-1) 周
        val thisMonday = cn.campuslink.app.data.timetable.TermCalendar.firstMonday(today)
        thisMonday.minusWeeks((currentWeek - 1).toLong())
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置开学日") },
        text = {
            Column {
                Text(
                    "设置后课表会自动定位到本周，也能按日期显示调课、停课。",
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
                Spacer(Modifier.height(14.dp))

                ChipRow(
                    options = listOf(0 to "我知道第几周", 1 to "我知道开学日"),
                    selected = mode,
                    onSelect = { mode = it },
                )
                Spacer(Modifier.height(10.dp))

                if (mode == 0) {
                    NumberStepper(
                        label = "现在是第几周",
                        value = currentWeek,
                        onChange = { currentWeek = it.coerceIn(1, 30) },
                    )
                    Spacer(Modifier.height(Tok.Space.sm))
                    Text(
                        "推算开学日：${derived}",
                        style = Tok.TypeScale.caption,
                        color = AppColor.accent(),
                    )
                } else {
                    AppTextField(
                        value = manualDate,
                        onValueChange = { manualDate = it },
                        label = { Text("开学日") },
                        placeholder = { Text("例如 2026-09-01") },
                        supportingText = { Text("填学期第一周的任意一天即可，会归到那周的周一") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            AppButton(
                text = "保存",
                onClick = {
                    val value = if (mode == 0) derived.toString() else manualDate.trim()
                    if (value.isNotBlank()) onSave(value)
                },
                enabled = mode == 0 || manualDate.trim().isNotBlank(),
            )
        },
        dismissButton = {
            AppButton(text = "暂不设置", onClick = onDismiss, kind = AppButtonKind.Text)
        },
    )
}
