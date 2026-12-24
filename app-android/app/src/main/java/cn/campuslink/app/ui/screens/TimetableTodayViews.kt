package cn.campuslink.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Surface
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
import cn.campuslink.app.ui.theme.AppCard
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.CoursePalette
import cn.campuslink.app.ui.theme.Motion
import cn.campuslink.app.ui.theme.pressableClick
import cn.campuslink.app.ui.theme.swipeWeeks
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.Contrast
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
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


// ======================================================================
// 今日视图
// ======================================================================

@Composable
internal fun TodayView(
    blocks: List<CourseBlock>,
    week: Int?,
    needsStartDate: Boolean,
    onSetStartDate: () -> Unit,
    onOpen: (CourseBlock) -> Unit,
    onClickEmpty: () -> Unit,
    schedule: PeriodSchedule?,
    todayTodos: List<LocalTodo>,
    onToggleTodo: (String, Boolean) -> Unit,
    onOpenTodos: () -> Unit,
) {
    val today = LocalDate.now()
    val dow = today.dayOfWeek.value

    Column(Modifier.fillMaxSize()) {
        // 日期不再单独占一行：工具栏右侧已经在显示"今天 周四 · 10月15日"，
        // 这里再写一遍就是同一句话说两次，还白占一行高度
        if (needsStartDate) {
            // 从"四行灰卡"压成"一行提示条"。
            //
            // 原来这张卡占掉首屏四分之一，而它说的是同一件事：
            // "你没设开学日，去设一下"。提示的价值不等于它的体积 ——
            // 一行 + 一个按钮就够了，剩下的高度留给课表。
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tok.Space.page, vertical = Tok.Space.xs)
                    .clip(Tok.Radii.pillShape)
                    .background(AppColor.surface())
                    .pressableClick(onClick = onSetStartDate, pressedScale = 1f)
                    .padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(18.dp)
                        .background(AppColor.warning(), Tok.Radii.pillShape),
                )
                Spacer(Modifier.width(Tok.Space.sm))
                Text(
                    "还没设置开学日",
                    style = Tok.TypeScale.callout,
                    color = AppText.primary(),
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "去设置",
                    style = Tok.TypeScale.callout,
                    color = AppColor.accent(),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        when {
            // 既没课也没待办，才是真的空
            blocks.isEmpty() && todayTodos.isEmpty() -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(Tok.Space.xl),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(AppColor.accent().copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.FreeBreakfast,
                        contentDescription = null,
                        tint = AppColor.accent(),
                        modifier = Modifier.size(28.dp),
                    )
                }
                Spacer(Modifier.height(Tok.Space.lg))
                Text("今天没有课", style = Tok.TypeScale.headline)
                Spacer(Modifier.height(Tok.Space.xs))
                Text(
                    "好好休息，或者把课表补全",
                    style = Tok.TypeScale.caption,
                    color = AppText.tertiary(),
                )
                Spacer(Modifier.height(Tok.Space.md))
                AppButton(text = "添加课程", onClick = onClickEmpty, kind = AppButtonKind.Text)
            }

            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(Tok.Space.md),
                verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
            ) {
                if (blocks.isEmpty()) {
                    // 今天没课但有待办：仍然要给出"没课"这个信息，
                    // 否则用户会以为课表没加载出来
                    item(key = "no-class") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = Tok.Space.lg),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "今天没有课",
                                style = Tok.TypeScale.caption,
                                color = AppText.tertiary(),
                            )
                        }
                    }
                } else {
                    // 时间轴议程：贯穿左侧的时间竖线 + 每节课一个课程色圆点节点，正在上的课节点放大
                    val sorted = blocks.sortedBy { it.periodStart }
                    itemsIndexed(sorted, key = { _, b -> b.entry.entryId + "-" + b.periodStart }) { idx, b ->
                        val accent = colorOf(b.entry.courseName)
                        val ongoing = run {
                            val start = schedule?.startAt(b.periodStart)
                            val end = schedule?.endAt(b.periodEnd)
                            val now = LocalTime.now()
                            start != null && end != null && !now.isBefore(start) && now.isBefore(end)
                        }
                        val isFirst = idx == 0
                        val isLast = idx == sorted.lastIndex
                        val lineColor = AppColor.separator().copy(alpha = 0.55f)
                        Row(
                            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            verticalAlignment = Alignment.Top,
                        ) {
                            // 时间轴列：用 drawBehind 画贯穿竖线（首项不画上半段、末项不画下半段）+ 圆点节点
                            Box(
                                Modifier
                                    .width(26.dp)
                                    .fillMaxHeight()
                                    .drawBehind {
                                        val cx = size.width / 2f
                                        val dotY = 18.dp.toPx() + (if (ongoing) 12.dp.toPx() else 9.dp.toPx()) / 2f
                                        val stroke = 2.dp.toPx()
                                        if (!isFirst) drawLine(lineColor, androidx.compose.ui.geometry.Offset(cx, 0f), androidx.compose.ui.geometry.Offset(cx, dotY), stroke)
                                        if (!isLast) drawLine(lineColor, androidx.compose.ui.geometry.Offset(cx, dotY), androidx.compose.ui.geometry.Offset(cx, size.height), stroke)
                                    },
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                Box(
                                    Modifier
                                        .padding(top = 18.dp)
                                        .size(if (ongoing) 12.dp else 9.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                        .border(2.dp, AppColor.page(), CircleShape),
                                )
                            }
                            Box(Modifier.weight(1f)) {
                                TodayCard(b, schedule = schedule, onOpen = { onOpen(b) })
                            }
                        }
                    }
                }

                // 今天待办直接铺在课表下面 —— 课表回答"什么时候有课"，
                // 待办回答"今天还要交什么"，两件事本来就是一起看的
                if (todayTodos.isNotEmpty()) {
                    item(key = "todo-header") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = Tok.Space.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "今天待办",
                                style = Tok.TypeScale.micro,
                                fontWeight = FontWeight.SemiBold,
                                color = AppText.secondary(),
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                "全部",
                                style = Tok.TypeScale.micro,
                                color = AppColor.accent(),
                                modifier = Modifier
                                    .clickable(onClick = onOpenTodos)
                                    .padding(Tok.Space.xs),
                            )
                        }
                    }
                    items(todayTodos, key = { "todo-" + it.todoId }) { t ->
                        TodayTodoRow(
                            todo = t,
                            onToggle = { onToggleTodo(t.todoId, true) },
                            onOpen = onOpenTodos,
                        )
                    }
                }
            }
        }
    }
}


@Composable
internal fun TodayCard(b: CourseBlock, schedule: PeriodSchedule?, onOpen: () -> Unit) {
    val accent = colorOf(b.entry.courseName)
    val dark = isSystemInDarkTheme()
    val bg = CoursePalette.background(accent, dark)
    val fg = AppText.primary()
    val fgMeta = AppText.secondary()
    val time = schedule?.rangeOf(b.periodStart, b.periodEnd)
    val ongoing = run {
        val start = schedule?.startAt(b.periodStart)
        val end = schedule?.endAt(b.periodEnd)
        val now = LocalTime.now()
        start != null && end != null && !now.isBefore(start) && now.isBefore(end)
    }

    // 紧凑单行卡片：高约 60dp，比原先 90dp+ 的大色块节省 40% 垂直空间，
    // 一天 5-6 节课也能一屏看完；左侧窄时间列 + 3dp 色条 + 课名/地点一行。
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .pressableClick(onClick = onOpen, pressedScale = 0.99f)
            .height(IntrinsicSize.Min),
    ) {
        // 左侧时间列（窄）
        Column(
            Modifier
                .width(if (time != null) 66.dp else 46.dp)
                .padding(start = Tok.Space.sm, top = 8.dp, bottom = 8.dp, end = 4.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (time != null) {
                Text(
                    time.substringBefore('-'),
                    style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = fg,
                    maxLines = 1,
                )
                Text(
                    time.substringAfter('-'),
                    style = Tok.TypeScale.micro,
                    color = fgMeta,
                    maxLines = 1,
                )
            } else {
                Text(
                    "${b.periodStart}-${b.periodEnd}节",
                    style = Tok.TypeScale.micro,
                    color = fgMeta,
                    maxLines = 1,
                )
            }
        }

        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .padding(vertical = 8.dp)
                .background(accent, Tok.Radii.smShape),
        )

        Row(
            Modifier
                .weight(1f)
                .padding(horizontal = Tok.Space.md, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        b.entry.courseName,
                        style = Tok.TypeScale.body.copy(fontWeight = FontWeight.SemiBold),
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (b.moved) {
                        Spacer(Modifier.width(6.dp))
                        Tag("调课", AppColor.warning())
                    }
                }
                val sub = buildString {
                    b.classroomRaw?.takeIf { it.isNotBlank() }?.let { append(it) }
                    b.entry.teacherName?.takeIf { it.isNotBlank() }?.let {
                        if (isNotEmpty()) append(" · ")
                        append(it)
                    }
                    WeekRules.label(b.entry.weekPattern, b.entry.weekNumbers)?.let {
                        if (isNotEmpty()) append(" · ")
                        append(it)
                    }
                }
                if (sub.isNotEmpty()) {
                    Text(
                        sub,
                        style = Tok.TypeScale.caption,
                        color = fgMeta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (ongoing) {
                    val start = schedule?.startAt(b.periodStart)
                    val end = schedule?.endAt(b.periodEnd)
                    if (start != null && end != null) {
                        val total = Duration.between(start, end).toMinutes()
                        val elapsed = Duration.between(start, LocalTime.now()).toMinutes()
                        if (total > 0) {
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { (elapsed.toFloat() / total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(3.dp).clip(Tok.Radii.pillShape),
                                color = accent,
                                trackColor = accent.copy(alpha = 0.16f),
                                strokeCap = StrokeCap.Round,
                            )
                        }
                    }
                }
            }
            SyncDot(b.entry)
        }
    }
}


/** 课表上的待办：一行放下，勾选框撑到 44dp 好点 */
@Composable
internal fun TodayTodoRow(
    todo: LocalTodo,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    val accent = when (todo.priority) {
        LocalTodo.PRIORITY_URGENT -> AppColor.danger()
        LocalTodo.PRIORITY_IMPORTANT -> AppColor.warning()
        else -> AppColor.accent()
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = AppColor.surface(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(Tok.Size.touch)
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, accent, CircleShape),
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .clickable(onClick = onOpen)
                    .padding(vertical = 6.dp, horizontal = Tok.Space.xs),
            ) {
                Text(
                    todo.title,
                    style = Tok.TypeScale.callout,
                    color = AppText.primary(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(todo.dueTime, todo.courseName)
                if (meta.isNotEmpty()) {
                    Text(
                        meta.joinToString(" · "),
                        style = Tok.TypeScale.micro,
                        color = AppText.tertiary(),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}


/**
 * 放假调课提醒。
 *
 * 文案要说清"要做什么"，而不是只播报"放假了" ——
 * 用户知道放假，他不知道的是**这几节课怎么办**。
 */
@Composable
internal fun HolidayNotice(
    days: List<Pair<LocalDate, String>>,
    onOpenTodos: () -> Unit,
) {
    val names = days.map { it.second }.distinct().joinToString("、")
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tok.Space.md, vertical = Tok.Space.xxs)
            .clip(Tok.Radii.mdShape)
            .background(AppColor.danger().copy(alpha = 0.08f))
            .padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "本周 $names 放假",
                style = Tok.TypeScale.caption,
                fontWeight = FontWeight.Medium,
                color = AppColor.danger(),
            )
            Text(
                "${days.size} 天的课被冲掉了，记得找老师确认补课安排",
                style = Tok.TypeScale.micro,
                fontSize = 10.sp,
                color = AppText.secondary(),
            )
        }
        Text(
            "记个待办",
            style = Tok.TypeScale.micro,
            fontWeight = FontWeight.Medium,
            color = AppColor.accent(),
            modifier = Modifier
                .clip(Tok.Radii.pillShape)
                .clickable(onClick = onOpenTodos)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}


/**
 * 首页"下节课"卡片。
 *
 * 一直显示（有课就显示），不依赖用户自己去周视图里找。
 *
 * 三种状态共用一条卡片，因为它们是同一件事的不同时刻：
 * 「正在上课 · 还剩 26 分钟」/「下节课 · 8 小时后」/「明天 · 第 3-5 节」。
 * 颜色沿用课程色，和周视图的课程块是同一套语言 —— 一眼就能对上。
 */
/**
 * Bento 风格课程概览模块：3 个不等宽模块卡 —— 今天节数 / 本周节数 / 下节课信息。
 * 信息密度高但有层次（大数字 + 小标签 + 课程色块），替代原来单独一条下节课卡。
 */
@Composable
internal fun BentoOverview(
    todayBlocks: List<CourseBlock>,
    weekBlocksCount: Int,
    entries: List<LocalEntry>,
    schedule: PeriodSchedule?,
    firstMonday: LocalDate?,
    onClick: (LocalEntry) -> Unit,
) {
    var nowTick by remember { mutableStateOf(java.time.LocalDateTime.now()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                kotlinx.coroutines.delay(30_000)
                nowTick = java.time.LocalDateTime.now()
            }
        }
    }
    val next = remember(entries, schedule, firstMonday, nowTick) {
        ClassReminderPlanner.nextClassAfter(entries, schedule, firstMonday, nowTick)
    }
    val dark = isSystemInDarkTheme()
    val accent = next?.let { colorOf(it.courseName) } ?: AppColor.accent()
    val nextLabel = next?.let {
        when {
            it.inClass -> "正在上课"
            it.date == LocalDate.now() -> "下节课"
            it.date == LocalDate.now().plusDays(1) -> "明天"
            else -> "周" + TermCalendar.dayLabel(it.date.dayOfWeek.value)
        }
    }
    val nextRight = next?.let {
        when {
            it.inClass && it.minutesLeft != null -> "还剩 ${it.minutesLeft} 分钟"
            it.minutesUntil != null -> humanizeUntil(it.minutesUntil)
            else -> null
        }
    }
    val nextMeta = next?.let {
        buildString {
            if (it.startTime != null && it.endTime != null) append(it.startTime).append("–").append(it.endTime)
            else {
                append("第 ").append(it.periodStart)
                if (it.periodEnd > it.periodStart) append("-").append(it.periodEnd)
                append(" 节")
            }
            it.classroom?.takeIf { c -> c.isNotBlank() }?.let { append(" · ").append(it) }
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tok.Space.page, vertical = Tok.Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
    ) {
        // 今日节数模块
        Surface(
            modifier = Modifier.weight(0.9f),
            shape = RoundedCornerShape(18.dp),
            color = AppColor.surface(),
            border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.45f)),
        ) {
            Column(Modifier.padding(horizontal = Tok.Space.md, vertical = Tok.Space.md)) {
                Text(
                    "${todayBlocks.size}",
                    style = Tok.TypeScale.title.copy(fontSize = 24.sp, lineHeight = 28.sp, fontFeatureSettings = "tnum"),
                    color = AppText.primary(),
                )
                Spacer(Modifier.height(2.dp))
                Text("今天课程", style = Tok.TypeScale.micro, color = AppText.secondary(), maxLines = 1)
            }
        }
        // 本周节数模块
        Surface(
            modifier = Modifier.weight(0.9f),
            shape = RoundedCornerShape(18.dp),
            color = AppColor.surface(),
            border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.45f)),
        ) {
            Column(Modifier.padding(horizontal = Tok.Space.md, vertical = Tok.Space.md)) {
                Text(
                    "$weekBlocksCount",
                    style = Tok.TypeScale.title.copy(fontSize = 24.sp, lineHeight = 28.sp, fontFeatureSettings = "tnum"),
                    color = AppText.primary(),
                )
                Spacer(Modifier.height(2.dp))
                Text("本周课程", style = Tok.TypeScale.micro, color = AppText.secondary(), maxLines = 1)
            }
        }
        // 下节课模块（更宽、带课程色）
        Surface(
            modifier = Modifier
                .weight(1.9f)
                .then(
                    if (next != null) {
                        Modifier.pressableClick(
                            onClick = { entries.firstOrNull { it.entryId == next.entryId }?.let(onClick) },
                            pressedScale = 0.98f,
                        )
                    } else Modifier,
                ),
            shape = RoundedCornerShape(18.dp),
            color = if (next != null) CoursePalette.background(accent, dark) else AppColor.surface(),
            border = androidx.compose.foundation.BorderStroke(1.dp, if (next != null) accent.copy(alpha = 0.35f) else AppColor.separator().copy(alpha = 0.45f)),
        ) {
            Column(Modifier.padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        nextLabel ?: "暂无课程",
                        style = Tok.TypeScale.micro.copy(fontWeight = FontWeight.SemiBold),
                        color = if (next != null) CoursePalette.text(accent, AppColor.surface(), dark) else AppText.tertiary(),
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    nextRight?.let {
                        Text(it, style = Tok.TypeScale.micro, color = AppText.secondary(), maxLines = 1)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    next?.courseName ?: "今天没有更多课了",
                    style = Tok.TypeScale.body.copy(fontWeight = FontWeight.SemiBold),
                    color = if (next != null) CoursePalette.text(accent, AppColor.surface(), dark) else AppText.secondary(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (nextMeta != null) {
                    Text(nextMeta, style = Tok.TypeScale.micro, color = AppText.secondary(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}


@Composable
internal fun NextClassBar(
    entries: List<LocalEntry>,
    schedule: PeriodSchedule?,
    firstMonday: LocalDate?,
    onClick: (LocalEntry) -> Unit,
) {
    // 倒计时 tick 由这条卡片**自己**持有，不外泄到整屏。
    //
    // 之前 nowTick 声明在 TimetableScreen 顶层：每 30 秒变化一次，
    // 整块课表（含周视图网格、工具栏）都跟着重组 —— 从后台恢复时
    // 正好撞上 tick 过期，两个开销叠在一起，就是"回来点一下就卡"。
    //
    // 收进来之后，tick 只重组这一条卡片。
    var nowTick by remember { mutableStateOf(java.time.LocalDateTime.now()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        // repeatOnLifecycle：只在页面**可见**时刷新。
        // 挂在后台也会走的 while(true) 会在回前台时补刷好几次，
        // 而用户回到前台的那一下恰恰是最卡的时候。
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                kotlinx.coroutines.delay(30_000)
                nowTick = java.time.LocalDateTime.now()
            }
        }
    }

    val next = remember(entries, schedule, firstMonday, nowTick) {
        ClassReminderPlanner.nextClassAfter(
            entries = entries,
            schedule = schedule,
            firstMonday = firstMonday,
            now = nowTick,
        )
    }

    // 完全没课（或没设开学日）时不占地方 —— 没有内容可说的卡片只是噪音
    if (next == null) return

    val accent = colorOf(next.courseName)
    val today = LocalDate.now()

    val label = when {
        next.inClass -> "正在上课"
        next.date == today -> "下节课"
        next.date == today.plusDays(1) -> "明天"
        else -> "周" + TermCalendar.dayLabel(next.date.dayOfWeek.value)
    }
    val right = when {
        next.inClass && next.minutesLeft != null -> "还剩 ${next.minutesLeft} 分钟"
        next.minutesUntil != null -> humanizeUntil(next.minutesUntil)
        else -> null
    }

    // 轻量「下节课」信息条：左侧色条 + 标签/课名/时间地点 + 右侧倒计时，整体高度约 60dp
    val dark = isSystemInDarkTheme()
    val fg = CoursePalette.text(accent, AppColor.surface(), dark)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tok.Space.page, vertical = Tok.Space.xs)
            .clip(RoundedCornerShape(16.dp))
            .background(CoursePalette.background(accent, dark))
            .pressableClick(
                onClick = {
                    entries.firstOrNull { it.entryId == next.entryId }?.let(onClick)
                },
                pressedScale = 0.99f,
            )
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .padding(vertical = 10.dp)
                .background(accent, RoundedCornerShape(2.dp)),
        )
        Column(Modifier.weight(1f).padding(horizontal = Tok.Space.md, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = Tok.TypeScale.micro,
                    color = fg,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    next.courseName,
                    style = Tok.TypeScale.body.copy(fontWeight = FontWeight.SemiBold),
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Spacer(Modifier.height(1.dp))
            Text(
                buildString {
                    if (next.startTime != null && next.endTime != null) {
                        append(next.startTime).append("–").append(next.endTime)
                    } else {
                        append("第 ").append(next.periodStart)
                        if (next.periodEnd > next.periodStart) append("-").append(next.periodEnd)
                        append(" 节")
                    }
                    next.classroom?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                },
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
                maxLines = 1,
            )
        }
        right?.let {
            Text(
                it,
                style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Medium),
                color = AppText.secondary(),
                maxLines = 1,
                modifier = Modifier.padding(end = Tok.Space.md),
            )
        }
    }
}


@Composable
internal fun EmptyTimetable(onAdd: () -> Unit, onImport: () -> Unit) {
    val paletteNames = listOf("高等数学", "线性代数", "数据结构", "大学英语", "操作系统", "计算机网络")
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Tok.Space.lg, vertical = Tok.Space.lg),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.material3.Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Tok.Space.md),
            shape = RoundedCornerShape(28.dp),
            color = AppColor.surface(),
            shadowElevation = 2.dp,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tok.Space.xl, vertical = Tok.Space.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 迷你周课表插画 + 中央导入徽标（课程色板配色，避免 emoji 廉价感）
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(168.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(AppColor.inset().copy(alpha = 0.55f))
                        .padding(14.dp),
                ) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            repeat(5) { i ->
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(16.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(cn.campuslink.app.ui.theme.CoursePalette.hueOf(paletteNames[i], dark = false).copy(alpha = 0.4f)),
                                )
                            }
                        }
                        val activeMap = listOf(
                            listOf(true, false, true, false, true),
                            listOf(false, true, false, true, false),
                            listOf(true, true, false, false, true),
                        )
                        repeat(3) { row ->
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                for (col in 0 until 5) {
                                    val on = activeMap[row][col]
                                    val hue = cn.campuslink.app.ui.theme.CoursePalette.hueOf(paletteNames[(col + row * 2) % paletteNames.size], dark = false)
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(if (on) hue.copy(alpha = 0.38f) else AppColor.surface())
                                            .border(
                                                1.dp,
                                                if (on) hue.copy(alpha = 0.65f) else androidx.compose.ui.graphics.Color.Transparent,
                                                RoundedCornerShape(7.dp),
                                            ),
                                    )
                                }
                            }
                        }
                    }
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(62.dp)
                            .clip(CircleShape)
                            .background(AppColor.accent()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.UploadFile,
                            contentDescription = null,
                            tint = AppColor.onAccent(),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                Spacer(Modifier.height(Tok.Space.xl))
                Text(
                    "还没有课表",
                    style = Tok.TypeScale.display.copy(fontSize = 23.sp),
                    color = AppText.primary(),
                )
                Spacer(Modifier.height(Tok.Space.sm))
                Text(
                    "把学校导出的课表文件放进来，几秒钟就能排好一学期的课",
                    style = Tok.TypeScale.callout,
                    color = AppText.secondary(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(Tok.Space.md))
                Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                    listOf("PDF 课表", "Excel (.xlsx)", "CSV 文本").forEach { tag ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(AppColor.accentSubtle())
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(tag, style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Medium), color = AppColor.accent())
                        }
                    }
                }
                Spacer(Modifier.height(Tok.Space.xl))
                AppButton(
                    text = "导入课表文件",
                    onClick = onImport,
                    modifier = Modifier.fillMaxWidth(),
                    kind = AppButtonKind.Primary,
                )
                Spacer(Modifier.height(Tok.Space.sm))
                AppButton(
                    text = stringResource(R.string.guest_add_first_course),
                    onClick = onAdd,
                    modifier = Modifier.fillMaxWidth(),
                    kind = AppButtonKind.Secondary,
                )
                Spacer(Modifier.height(Tok.Space.md))
                Text(
                    "文件只在本机解析，不上传服务器 · 无需注册账号",
                    style = Tok.TypeScale.caption,
                    color = AppText.tertiary(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(Tok.Space.xl))
    }
}


/** `8:25` → 当天第 505 分钟。算课程进度用 */
internal fun minutesOfDay(hm: String?): Int? {
    val raw = hm?.trim() ?: return null
    val parts = raw.split(':')
    if (parts.size != 2) return null
    val h = parts[0].trim().toIntOrNull() ?: return null
    val m = parts[1].trim().toIntOrNull() ?: return null
    return h * 60 + m
}


/** 把"还有多少分钟"说成人话 */
internal fun humanizeUntil(minutes: Long): String = when {
    minutes < 1 -> "马上开始"
    minutes < 60 -> "$minutes 分钟后"
    minutes < 60 * 24 -> "${minutes / 60} 小时后"
    else -> "${minutes / (60 * 24)} 天后"
}
