package cn.campuslink.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import cn.campuslink.app.R
import cn.campuslink.app.data.local.LocalEntry
import cn.campuslink.app.data.local.LocalTodo
import cn.campuslink.app.data.timetable.CourseBlock
import cn.campuslink.app.ui.theme.AppPageHeader
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.AppIconButton
import cn.campuslink.app.ui.theme.AppStepButton
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.CoursePalette
import cn.campuslink.app.ui.theme.Motion
import cn.campuslink.app.ui.theme.pressableClick
import cn.campuslink.app.ui.theme.swipeWeeks
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.Contrast
import cn.campuslink.app.data.timetable.ClassReminderPlanner
import cn.campuslink.app.data.timetable.UpcomingClass
import cn.campuslink.app.data.timetable.Holidays
import cn.campuslink.app.data.timetable.PeriodSchedule
import cn.campuslink.app.data.timetable.TermCalendar
import cn.campuslink.app.data.timetable.TimetableComposer
import cn.campuslink.app.data.timetable.WeekRules
import cn.campuslink.app.ui.AppViewModel
import cn.campuslink.app.ui.UiState
import cn.campuslink.app.ui.UserRole
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import androidx.compose.material.icons.rounded.FreeBreakfast
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.lifecycle.compose.collectAsStateWithLifecycle


internal val DAY_SHORT = listOf("一", "二", "三", "四", "五", "六", "日")

internal val MD_FMT = DateTimeFormatter.ofPattern("M月d日")
internal const val DEFAULT_PERIODS = 10


/**
 * 课程色相。
 *
 * ## 为什么统一走 [CoursePalette]
 *
 * 这里原本还有一套 8 色高饱和色板，与 [CoursePalette] 并存 ——
 * 结果是同一门课在"今天"页和"周视图"里颜色不一样（周视图用旧色板，
 * 今天页用 CoursePalette），用户靠颜色认课的记忆直接失效。
 * CoursePalette 还带了对比度校验（文字色按实际底色算，不是拍脑袋定），
 * 所以这里只做转发，不再自己维护色板。
 */
@Composable
internal fun colorOf(courseName: String): Color =
    CoursePalette.hueOf(courseName, isSystemInDarkTheme())

/**
 * 课程块的前景/背景色。统一走 [CoursePalette] 的对比度校验实现，
 * 不再各算各的 —— 两条路径算出来的文字色不一致时，深色主题下会糊。
 */
@Composable
internal fun blockStyle(accent: Color): Pair<Color, Color> {
    val dark = isSystemInDarkTheme()
    val page = AppColor.surface()
    return CoursePalette.background(accent, dark) to CoursePalette.text(accent, page, dark)
}


/** 网格线的颜色：比 surfaceVariant 再淡一点，避免整个网格看起来"很重" */
@Composable
internal fun gridLine(): Color = AppText.primary().copy(alpha = 0.055f)


/** 视图模式 */
private enum class ViewMode(val label: String) { TODAY("今天"), WEEK("周视图") }


/**
 * 周视图的两种画法。
 *
 * - [GRID] 等行高网格：每节一样高，好数格子
 * - [TIMELINE] 真实时间轴：块高按时长，**课间空隙看得见**
 *
 * 两者解决的是不同问题：网格擅长"我周三上午第几节有课"，
 * 时间轴擅长"我 9:05 到 9:50 之间有没有空档"。所以做成可切换，
 * 而不是选一个当唯一答案。
 */
private enum class WeekStyle { GRID, TIMELINE }


/**
 * 课程表。
 *
 * **游客与离线用户是首要用户**（docs/01 §4.1）：本页所有功能都不依赖账号与网络，
 * 包括导入、编辑、调课、学期管理。
 *
 * 为什么做成网格而不是列表：「课程表」在用户脑子里本来就是一张表 ——
 * 横向星期、纵向节次。列表只能回答"我有哪些课"，网格才能回答
 * "我周三上午有没有空"，后者才是每天真正要看的东西。
 *
 * 删除**不在列表上放按钮**：课表是高频浏览界面，每条旁边挂垃圾桶
 * 既难看也容易误触；删除收进课程详情并要求二次确认。
 */
@Composable
fun TimetableScreen(vm: AppViewModel, state: UiState, modifier: Modifier = Modifier) {
    // 自己收一份最新状态，不要只用传进来的快照。
    //
    // 登录后拉取落库时，NavHost 可能还没重组（登录页是浮层，路由没变），
    // 传进来的 state 会是"本地默认学期（无开学日）"的旧快照，
    // 界面于是停在"设置开学日"引导页，直到切页才恢复（实测踩过）。
    val liveState by vm.uiState.collectAsStateWithLifecycle()
    val state = liveState
    var mode by rememberSaveable { mutableStateOf(ViewMode.TODAY) }
    var detail by remember { mutableStateOf<LocalEntry?>(null) }
    var adjusting by remember { mutableStateOf<LocalEntry?>(null) }
    var termDialogOpen by remember { mutableStateOf(false) }
    var scheduleDialogOpen by remember { mutableStateOf(false) }
    var scheduleEditorOpen by remember { mutableStateOf(false) }
    var editingSchedule by remember { mutableStateOf<PeriodSchedule?>(null) }
    var showWeekend by rememberSaveable { mutableStateOf(true) }
    var weekStyle by rememberSaveable { mutableStateOf(WeekStyle.GRID) }
    // 每次进入周视图 +1，用来触发"即将上课"那节课的高亮闪烁。
    // 用计数而不是布尔：连续切两次也要能再闪，布尔值第二次就没有变化了。
    var weekFlashToken by remember { mutableIntStateOf(0) }

    val term = state.terms.firstOrNull { it.termId == state.termId }
    // dataVersion 也作为 key：登录后拉取落库时 uiState 会整体更新，
    // 但 term 可能先为空学期、后带开学日，只依赖 startDate 会在
    // "startDate 从 null 变成有值"时正常，却赶不上 entries 到达的时序。
    // 显式依赖 dataVersion 保证每次拉取后都重算（实测登录后卡在引导页）。
    val firstMonday = remember(term?.startDate, state.dataVersion) {
        TermCalendar.parseDate(term?.startDate)?.let { TermCalendar.firstMonday(it) }
    }
    val dayCount = if (showWeekend) 7 else 5

    // 被法定假日冲掉、但本来有课的日子。放假是好事，但课不会自己补上 ——
    // 用户得知道要去调课。只在真的有课被冲掉时才提示，没课的日子放假不算损失。
    val cancelledDays = remember(state.entries, state.week, firstMonday, dayCount) {
        TimetableComposer.cancelledDaysInWeek(
            entries = state.entries,
            week = state.week,
            firstMonday = firstMonday,
            dayCount = dayCount,
        )
    }

    val weekBlocks = remember(state.entries, state.overrides, state.week, firstMonday, dayCount) {
        TimetableComposer.blocksForWeek(
            entries = state.entries,
            overrides = state.overrides,
            week = state.week,
            firstMonday = firstMonday,
            dayCount = dayCount,
        )
    }

    // 今天的待办：直接铺在课表上，不用再切到另一个页面去看。
    // 课表回答"我什么时候有课"，待办回答"我今天还要交什么" ——
    // 这两件事本来就是同一件事的两面。
    val todayTodos = remember(state.todos) {
        val today = LocalDate.now().toString()
        state.todos.filter { !it.done && it.dueDate == today }
    }

    // 今天的课，供倒计时条用。用 7 天算，避免"只看工作日"时周末没数据
    val todayBlocks = remember(state.entries, state.overrides, firstMonday) {
        TimetableComposer.blocksForDate(
            entries = state.entries,
            overrides = state.overrides,
            date = LocalDate.now(),
            firstMonday = firstMonday,
        )
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // 副标题一行说清"现在在哪儿"：学期 · 周次 · 今天
            val headerSubtitle = remember(term?.name, state.week, firstMonday, state.entries.size) {
                buildString {
                    append(term?.name ?: state.termId)
                    if (firstMonday == null) {
                        append(" · 未设开学日")
                    } else {
                        append(" · 第 ")
                        append(state.week)
                        append(" 周 · 周")
                        append(TermCalendar.dayLabel(LocalDate.now().dayOfWeek.value))
                    }
                }
            }
            // 顶部统一紧凑栏：标题 + 学期/周次胶囊（点击切学期）+ 视图切换 + 周切换 + ⋯ 菜单
            TimetableTopBar(
                termName = term?.name ?: state.termId,
                subtitle = headerSubtitle,
                hasEntries = state.entries.isNotEmpty(),
                firstMonday = firstMonday,
                week = state.week,
                isCurrentWeek = firstMonday?.let { TermCalendar.currentWeek(it) == state.week } == true,
                mode = mode,
                onModeChange = { next ->
                    mode = next
                    if (next == ViewMode.WEEK) weekFlashToken++
                },
                onWeekChange = vm::setWeek,
                onGoCurrentWeek = vm::goCurrentWeek,
                rangeLabel = firstMonday?.let { TermCalendar.weekRangeLabel(it, state.week) },
                needsStartDate = state.entries.isNotEmpty() && firstMonday == null,
                onSetStartDate = { termDialogOpen = true },
                onTermClick = { termDialogOpen = true },
                onImport = vm::openImport,
                onAddCourse = { vm.openCourseEditor() },
                showWeekend = showWeekend,
                onToggleWeekend = { showWeekend = !showWeekend },
                scheduleLabel = state.schedule?.name,
                onScheduleClick = { scheduleDialogOpen = true },
                style = weekStyle,
                scheduleAvailable = state.schedule != null,
                onToggleStyle = {
                    weekStyle = if (weekStyle == WeekStyle.GRID) WeekStyle.TIMELINE else WeekStyle.GRID
                },
            )

            // Bento 概览模块：今天节数 / 本周节数 / 下节课（融合原来的下节课条，信息更有层次）
            if (state.entries.isNotEmpty()) {
                BentoOverview(
                    todayBlocks = todayBlocks,
                    weekBlocksCount = weekBlocks.values.sumOf { it.size },
                    entries = state.entries,
                    schedule = state.schedule,
                    firstMonday = firstMonday,
                    onClick = { entry -> detail = entry },
                )
            }

            // 放假调课提醒。只在"有课被冲掉"时出现，平时完全不占地方 ——
            // 它和常驻的说明性横幅不同：内容每周都在变，而且是**要用户做事**的。
            if (cancelledDays.isNotEmpty()) {
                HolidayNotice(
                    days = cancelledDays,
                    onOpenTodos = vm::openTodos,
                )
            }

            if (state.entries.isEmpty()) {
                EmptyTimetable(
                    onAdd = { vm.openCourseEditor() },
                    onImport = vm::openImport,
                )
            } else {
                when (mode) {
                    ViewMode.TODAY -> TodayView(
                        blocks = TimetableComposer.blocksForDate(
                            entries = state.entries,
                            overrides = state.overrides,
                            date = LocalDate.now(),
                            firstMonday = firstMonday,
                        ),
                        week = firstMonday?.let { TermCalendar.currentWeek(it) },
                        needsStartDate = firstMonday == null,
                        onSetStartDate = { termDialogOpen = true },
                        onOpen = { detail = it.entry },
                        onClickEmpty = { vm.openCourseEditor() },
                        schedule = state.schedule,
                        todayTodos = todayTodos,
                        onToggleTodo = { id, done -> vm.toggleTodo(id, done) },
                        onOpenTodos = vm::openTodos,
                    )

                    ViewMode.WEEK -> {
                        val sc = state.schedule
                        // 没有作息表就没有时间，时间轴画不出来 → 退回网格
                        if (weekStyle == WeekStyle.TIMELINE && sc != null) {
                            WeekTimelineView(
                                blocks = weekBlocks,
                                dayCount = dayCount,
                                week = state.week,
                                firstMonday = firstMonday,
                                schedule = sc,
                                todayDow = LocalDate.now().dayOfWeek.value,
                                onOpen = { detail = it.entry },
                                flashToken = weekFlashToken,
                            )
                        } else {
                            WeekView(
                                blocks = weekBlocks,
                                week = state.week,
                                dayCount = dayCount,
                                firstMonday = firstMonday,
                                onOpen = { detail = it.entry },
                                schedule = sc,
                                modifier = Modifier.swipeWeeks(
                                    enabled = true,
                                    onPrev = { vm.setWeek(state.week - 1) },
                                    onNext = { vm.setWeek(state.week + 1) },
                                ),
                                flashToken = weekFlashToken,
                            )
                        }
                    }
                }
            }
        }

    }

    // ---------------- 对话框 ----------------

    detail?.let { e ->
        CourseDetailDialog(
            entry = e,
            overrides = state.overrides.filter { it.entryId == e.entryId },
            onDismiss = { detail = null },
            onEdit = {
                detail = null
                vm.openCourseEditor(e)
            },
            onAdjust = {
                detail = null
                adjusting = e
            },
            onDelete = {
                detail = null
                vm.deleteCourse(e.entryId)
            },
            onRevokeOverride = vm::deleteOverride,
        )
    }


    adjusting?.let { e ->
        OverrideDialog(
            entry = e,
            termStart = TermCalendar.parseDate(term?.startDate),
            defaultWeek = state.week,
            existing = state.overrides.filter { it.entryId == e.entryId },
            onDismiss = { adjusting = null },
            onSave = {
                vm.saveOverride(it)
                adjusting = null
            },
        )
    }

    state.pendingConflict?.let { pending ->
        ConflictDialog(
            conflicts = pending.conflicts,
            onDismiss = vm::dismissConflict,
            onSaveAnyway = vm::saveCourseDespiteConflict,
        )
    }

    state.pendingOverrideConflict?.let { pending ->
        ConflictDialog(
            conflicts = pending.conflicts,
            onDismiss = vm::dismissOverrideConflict,
            onSaveAnyway = vm::saveOverrideDespiteConflict,
        )
    }

    if (termDialogOpen) {
        TermDialog(
            terms = state.terms,
            currentTermId = state.termId,
            onDismiss = { termDialogOpen = false },
            onSwitch = vm::switchTerm,
            onCreate = vm::createTerm,
            onUpdate = vm::updateTerm,
            onDelete = vm::deleteTerm,
        )
    }

    if (scheduleDialogOpen) {
        SchedulePickerDialog(
            allSchedules = state.allSchedules,
            currentId = state.schedule?.id,
            onDismiss = { scheduleDialogOpen = false },
            onPick = { id ->
                vm.setSchedule(id)
                scheduleDialogOpen = false
            },
            onCreate = {
                scheduleDialogOpen = false
                editingSchedule = null
                scheduleEditorOpen = true
            },
            onEdit = { sc ->
                scheduleDialogOpen = false
                editingSchedule = sc
                scheduleEditorOpen = true
            },
            onDelete = vm::deleteSchedule,
        )
    }

    if (scheduleEditorOpen) {
        ScheduleEditorDialog(
            initial = editingSchedule,
            onDismiss = { scheduleEditorOpen = false },
            onSave = { name, periods ->
                vm.saveSchedule(editingSchedule?.id, name, periods)
                scheduleEditorOpen = false
            },
        )
    }

    // 有课表却没开学日 → 引导设置一次。设完 ViewModel 会自动跳到本周。
    if (state.showStartDatePrompt) {
        StartDatePromptDialog(
            onDismiss = vm::dismissStartDatePrompt,
            onSave = { iso ->
                vm.dismissStartDatePrompt()
                state.terms.firstOrNull { it.termId == state.termId }?.let { term ->
                    vm.updateTerm(term.copy(startDate = iso))
                }
            },
        )
    }
}


// ======================================================================
// 顶栏与提示条
// ======================================================================

@Composable
private fun TimetableTopBar(
    termName: String,
    subtitle: String,
    hasEntries: Boolean,
    firstMonday: LocalDate?,
    week: Int,
    isCurrentWeek: Boolean,
    mode: ViewMode,
    onModeChange: (ViewMode) -> Unit,
    onWeekChange: (Int) -> Unit,
    onGoCurrentWeek: () -> Unit,
    rangeLabel: String?,
    needsStartDate: Boolean,
    onSetStartDate: () -> Unit,
    onTermClick: () -> Unit,
    onImport: () -> Unit,
    onAddCourse: () -> Unit,
    showWeekend: Boolean,
    onToggleWeekend: () -> Unit,
    scheduleLabel: String?,
    onScheduleClick: () -> Unit,
    style: WeekStyle,
    scheduleAvailable: Boolean,
    onToggleStyle: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().background(AppColor.page())) {
        // 第一行：标题 + 学期/周次胶囊 + ⋯ 菜单（合并原副标题，节省一行高度）
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = Tok.Space.page, end = Tok.Space.sm, top = Tok.Space.sm, bottom = Tok.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("课程表", style = Tok.TypeScale.display.copy(fontSize = 24.sp), color = AppText.primary())
            Spacer(Modifier.width(Tok.Space.sm))
            Box(
                Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(999.dp))
                    .background(AppColor.surface())
                    .pressableClick(onClick = onTermClick, pressedScale = 0.98f)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    subtitle,
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            if (hasEntries && !isCurrentWeek && !needsStartDate) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(AppColor.accentSubtle())
                        .pressableClick(onClick = onGoCurrentWeek, pressedScale = 0.96f)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text("回到本周", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Medium), color = AppColor.accent())
                }
                Spacer(Modifier.width(Tok.Space.xs))
            }
            Box {
                AppIconButton(
                    icon = Icons.Rounded.MoreVert,
                    contentDescription = "更多",
                    onClick = { menuOpen = true },
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("添加课程", style = Tok.TypeScale.body) },
                        leadingIcon = { Icon(Icons.Rounded.Add, null, modifier = Modifier.size(20.dp)) },
                        onClick = { menuOpen = false; onAddCourse() },
                    )
                    DropdownMenuItem(
                        text = { Text("导入课表", style = Tok.TypeScale.body) },
                        leadingIcon = { Icon(Icons.Rounded.UploadFile, null, modifier = Modifier.size(20.dp)) },
                        onClick = { menuOpen = false; onImport() },
                    )
                    DropdownMenuItem(
                        text = { Text("切换学期 · $termName", style = Tok.TypeScale.body) },
                        leadingIcon = { Icon(Icons.Rounded.CalendarMonth, null, modifier = Modifier.size(20.dp)) },
                        onClick = { menuOpen = false; onTermClick() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (showWeekend) "只显示工作日" else "显示周末", style = Tok.TypeScale.body) },
                        leadingIcon = { Icon(Icons.Rounded.EventBusy, null, modifier = Modifier.size(20.dp)) },
                        onClick = { menuOpen = false; onToggleWeekend() },
                    )
                    DropdownMenuItem(
                        text = { Text(scheduleLabel?.let { "上课时间 · $it" } ?: "设置上课时间", style = Tok.TypeScale.body) },
                        leadingIcon = { Icon(Icons.Rounded.Schedule, null, modifier = Modifier.size(20.dp)) },
                        onClick = { menuOpen = false; onScheduleClick() },
                    )
                    if (scheduleAvailable) {
                        DropdownMenuItem(
                            text = { Text(if (style == WeekStyle.GRID) "周视图：时间轴样式" else "周视图：网格样式", style = Tok.TypeScale.body) },
                            leadingIcon = { Icon(Icons.Rounded.ViewAgenda, null, modifier = Modifier.size(20.dp)) },
                            onClick = { menuOpen = false; onToggleStyle() },
                        )
                    }
                    if (needsStartDate) {
                        DropdownMenuItem(
                            text = { Text("设置开学日", style = Tok.TypeScale.body) },
                            leadingIcon = { Icon(Icons.Rounded.DateRange, null, modifier = Modifier.size(20.dp)) },
                            onClick = { menuOpen = false; onSetStartDate() },
                        )
                    }
                }
            }
        }

        // 第二行：视图切换分段 + 周切换（有课表时才显示）
        if (hasEntries) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tok.Space.page)
                    .padding(bottom = Tok.Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(AppColor.surface())
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ViewMode.entries.forEach { m ->
                        val active = m == mode
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) AppColor.accent() else Color.Transparent)
                                .pressableClick(onClick = { onModeChange(m) }, pressedScale = 0.96f)
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Text(
                                m.label,
                                style = Tok.TypeScale.caption.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
                                color = if (active) AppColor.onAccent() else AppText.secondary(),
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (mode == ViewMode.WEEK || needsStartDate) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(AppColor.surface())
                            .padding(horizontal = 2.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppStepButton("−", onClick = { onWeekChange(week - 1) }, contentDescription = "上一周")
                        Column(
                            Modifier.widthIn(min = 66.dp, max = 100.dp).padding(horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("第 $week 周", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = AppText.primary(), maxLines = 1)
                            Text(if (needsStartDate) "未设开学日" else (rangeLabel ?: ""), style = Tok.TypeScale.micro, fontSize = 9.sp, color = AppText.tertiary(), maxLines = 1)
                        }
                        AppStepButton("+", onClick = { onWeekChange(week + 1) }, contentDescription = "下一周")
                    }
                }
            }
        }
    }
}

