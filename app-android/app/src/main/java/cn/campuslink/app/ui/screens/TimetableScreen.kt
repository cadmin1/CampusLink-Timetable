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
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ChevronRight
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
import cn.campuslink.app.ui.theme.AppSheet
import cn.campuslink.app.ui.theme.AppSheetTitle
import cn.campuslink.app.ui.theme.AppSegmentedControl
import cn.campuslink.app.ui.theme.AppDivider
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
    var detail by remember { mutableStateOf<LocalEntry?>(null) }
    var adjusting by remember { mutableStateOf<LocalEntry?>(null) }
    var termDialogOpen by remember { mutableStateOf(false) }
    var scheduleDialogOpen by remember { mutableStateOf(false) }
    var scheduleEditorOpen by remember { mutableStateOf(false) }
    var editingSchedule by remember { mutableStateOf<PeriodSchedule?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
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
            // WakeUp 式顶部栏：左侧周次 + 今天/非本周 + 学期，右侧主题周次 pill + 打开「课表菜单」底部面板
            TimetableTopBar(
                termName = term?.name ?: state.termId,
                week = state.week,
                isCurrentWeek = firstMonday?.let { TermCalendar.currentWeek(it) == state.week } == true,
                hasEntries = state.entries.isNotEmpty(),
                rangeLabel = firstMonday?.let { TermCalendar.weekRangeLabel(it, state.week) },
                needsStartDate = state.entries.isNotEmpty() && firstMonday == null,
                onGoCurrentWeek = vm::goCurrentWeek,
                onOpenMenu = { menuOpen = true },
            )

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

    // ---------------- 课表菜单（底部功能面板） ----------------

    if (menuOpen) {
        TimetableMenuSheet(
            termName = term?.name ?: state.termId,
            week = state.week,
            hasEntries = state.entries.isNotEmpty(),
            needsStartDate = state.entries.isNotEmpty() && firstMonday == null,
            showWeekend = showWeekend,
            onToggleWeekend = { showWeekend = !showWeekend },
            onShowWeekend = { showWeekend = true },
            onOnlyWeekdays = { showWeekend = false },
            scheduleLabel = state.schedule?.name,
            style = weekStyle,
            scheduleAvailable = state.schedule != null,
            onSelectStyle = { weekStyle = if (it == 0) WeekStyle.GRID else WeekStyle.TIMELINE },
            onDismiss = { menuOpen = false },
            onAddCourse = {
                menuOpen = false
                vm.openCourseEditor()
            },
            onImport = {
                menuOpen = false
                vm.openImport()
            },
            onTermClick = {
                menuOpen = false
                termDialogOpen = true
            },
            onScheduleClick = {
                menuOpen = false
                scheduleDialogOpen = true
            },
            onSetStartDate = {
                menuOpen = false
                termDialogOpen = true
            },
        )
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
    week: Int,
    isCurrentWeek: Boolean,
    hasEntries: Boolean,
    rangeLabel: String?,
    needsStartDate: Boolean,
    onGoCurrentWeek: () -> Unit,
    onOpenMenu: () -> Unit,
) {
    val todayDow = LocalDate.now().dayOfWeek.value

    Row(
        Modifier
            .fillMaxWidth()
            .background(AppColor.page())
            .padding(start = Tok.Space.page, end = Tok.Space.xs, top = Tok.Space.sm, bottom = Tok.Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 左侧：当前周次大标题 + 状态胶囊（今天/非本周/未设开学日），下方是日期范围与学期
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (hasEntries && !needsStartDate) "第 $week 周" else termName,
                    style = Tok.TypeScale.title.copy(fontSize = 21.sp, lineHeight = 27.sp),
                    color = AppText.primary(),
                    maxLines = 1,
                )
                if (hasEntries) {
                    Spacer(Modifier.width(Tok.Space.sm))
                    val statusText = when {
                        needsStartDate -> "未设开学日"
                        isCurrentWeek -> "今天 周" + TermCalendar.dayLabel(todayDow)
                        else -> "非本周"
                    }
                    val highlight = !isCurrentWeek && !needsStartDate
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (highlight) AppColor.accentSubtle() else AppColor.inset(),
                                RoundedCornerShape(999.dp),
                            )
                            .then(
                                if (highlight) Modifier.pressableClick(onClick = onGoCurrentWeek, pressedScale = 0.96f) else Modifier,
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            statusText,
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Medium),
                            color = if (highlight) AppColor.accent() else AppText.secondary(),
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            val sub = buildString {
                if (hasEntries && !needsStartDate) {
                    rangeLabel?.let { append(it) }
                    append(" · ")
                }
                append(termName)
            }
            Text(
                sub,
                style = Tok.TypeScale.caption,
                color = AppText.tertiary(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // 右侧：只有一个「课表菜单」入口 —— 所有操作收进底部功能面板，顶栏保持安静
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(AppColor.surface(), RoundedCornerShape(14.dp))
                .border(1.dp, AppColor.separator(), RoundedCornerShape(14.dp))
                .pressableClick(onClick = onOpenMenu, pressedScale = 0.93f),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Tune,
                contentDescription = "课表菜单",
                tint = AppText.secondary(),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * 课表菜单 · 底部功能面板（v4 重建）。
 *
 * 原来右上角 ⋯ 弹出的 Material DropdownMenu 是一列纯文字菜单：
 * 信息密度低、看不出当前生效的选项、也放不下图标。这里改成底部弹层
 * （复用 [AppSheet]），按「课表操作 / 视图偏好」两块组织：
 *
 * - 课表操作：添加课程、导入课表、切换学期、设置开学日；
 * - 视图偏好：周末显示（分段）、上课时间、课表样式（分段，仅在有作息表时出现）。
 *
 * 每项都是「图标色块 + 标题 + 当前值」的整行可点卡片，当前值直接显示在右侧
 * （如「只显示工作日」「全部课程表 · 网格」），点一下即生效，不再需要猜。
 */
@Composable
private fun TimetableMenuSheet(
    termName: String,
    week: Int,
    hasEntries: Boolean,
    needsStartDate: Boolean,
    showWeekend: Boolean,
    onToggleWeekend: () -> Unit,
    onShowWeekend: () -> Unit,
    onOnlyWeekdays: () -> Unit,
    scheduleLabel: String?,
    style: WeekStyle,
    scheduleAvailable: Boolean,
    onSelectStyle: (Int) -> Unit,
    onDismiss: () -> Unit,
    onAddCourse: () -> Unit,
    onImport: () -> Unit,
    onTermClick: () -> Unit,
    onScheduleClick: () -> Unit,
    onSetStartDate: () -> Unit,
) {
    AppSheet(onDismiss = onDismiss) {
        AppSheetTitle(
            text = "课表菜单",
            subtitle = if (hasEntries && !needsStartDate) "第 $week 周 · $termName" else termName,
        )
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = Tok.Space.xs),
            verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
        ) {
            // ---------- 课表操作 ----------
            Text("课表操作", style = Tok.TypeScale.micro, color = AppText.tertiary())
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Tok.Radii.lgShape)
                    .background(AppColor.surface())
                    .border(1.dp, AppColor.separator(), Tok.Radii.lgShape),
            ) {
                MenuRow(
                    icon = Icons.Rounded.Add,
                    title = "添加课程",
                    trailing = "手动录入",
                    onClick = onAddCourse,
                )
                AppDivider()
                MenuRow(
                    icon = Icons.Rounded.UploadFile,
                    title = "导入课表",
                    trailing = "PDF / Excel / CSV",
                    onClick = onImport,
                )
                AppDivider()
                MenuRow(
                    icon = Icons.Rounded.CalendarMonth,
                    title = "切换学期",
                    trailing = termName,
                    onClick = onTermClick,
                )
                if (needsStartDate || !hasEntries) {
                    AppDivider()
                    MenuRow(
                        icon = Icons.Rounded.DateRange,
                        title = "设置开学日",
                        trailing = if (needsStartDate) "未设置" else "可选",
                        onClick = onSetStartDate,
                    )
                }
            }

            // ---------- 视图偏好 ----------
            Spacer(Modifier.height(Tok.Space.xs))
            Text("视图偏好", style = Tok.TypeScale.micro, color = AppText.tertiary())
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Tok.Radii.lgShape)
                    .background(AppColor.surface())
                    .border(1.dp, AppColor.separator(), Tok.Radii.lgShape),
            ) {
                Column(Modifier.padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .background(AppColor.accentSubtle(), RoundedCornerShape(11.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.EventBusy,
                                contentDescription = null,
                                tint = AppColor.accent(),
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        Spacer(Modifier.width(Tok.Space.md))
                        Text(
                            "周末显示",
                            style = Tok.TypeScale.body,
                            color = AppText.primary(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(Tok.Space.sm))
                    AppSegmentedControl(
                        options = listOf("显示周末", "只看工作日"),
                        selectedIndex = if (showWeekend) 0 else 1,
                        onSelect = { idx ->
                            if (idx == 0) {
                                if (!showWeekend) onShowWeekend()
                            } else {
                                if (showWeekend) onOnlyWeekdays()
                            }
                        },
                    )
                }
                AppDivider()
                MenuRow(
                    icon = Icons.Rounded.Schedule,
                    title = "上课时间",
                    trailing = scheduleLabel ?: "设置作息",
                    onClick = onScheduleClick,
                )
                if (hasEntries && scheduleAvailable) {
                    AppDivider()
                    Column(Modifier.padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .background(AppColor.accentSubtle(), RoundedCornerShape(11.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.ViewAgenda,
                                    contentDescription = null,
                                    tint = AppColor.accent(),
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            Spacer(Modifier.width(Tok.Space.md))
                            Text(
                                "课表样式",
                                style = Tok.TypeScale.body,
                                color = AppText.primary(),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(Tok.Space.sm))
                        AppSegmentedControl(
                            options = listOf("网格", "时间轴"),
                            selectedIndex = if (style == WeekStyle.GRID) 0 else 1,
                            onSelect = onSelectStyle,
                        )
                    }
                }
            }
        }
    }
}

/** 课表菜单里的一行：色块图标 + 标题 + 右侧当前值 */
@Composable
private fun MenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    trailing: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .pressableClick(onClick = onClick, pressedScale = 0.99f)
            .padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .background(AppColor.accentSubtle(), RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = AppColor.accent(),
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(Tok.Space.md))
        Text(
            title,
            style = Tok.TypeScale.body,
            color = AppText.primary(),
            modifier = Modifier.weight(1f),
        )
        if (!trailing.isNullOrBlank()) {
            Text(
                trailing,
                style = Tok.TypeScale.caption,
                color = AppText.tertiary(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 140.dp),
            )
        }
        Spacer(Modifier.width(Tok.Space.xs))
        Icon(
            Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = AppText.tertiary(),
            modifier = Modifier.size(18.dp),
        )
    }
}


