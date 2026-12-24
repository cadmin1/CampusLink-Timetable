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
                    items(blocks, key = { it.entry.entryId + "-" + it.periodStart }) { b ->
                        TodayCard(b, schedule = schedule, onOpen = { onOpen(b) })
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
    // 课程色只用在左侧竖条和极淡的底上，文字一律用主/次文字色 ——
    // 原来整块"蓝底 + 蓝字"，课程名和元信息都是同一个色相，
    // 看久了分不清主次，也和新做的主卡风格不统一。
    val dark = isSystemInDarkTheme()
    val bg = CoursePalette.background(accent, dark)
    val fg = AppText.primary()
    val fgMeta = AppText.secondary()
    val time = schedule?.rangeOf(b.periodStart, b.periodEnd)

    // 正在上课：当前时刻落在这一节之内。
    // 有进度条才能一眼看出"这节课上了一半"，该不该开始收拾东西 ——
    // 只有时间数字的话，得自己算现在离下课还有多久。
    val ongoing = run {
        val start = schedule?.startAt(b.periodStart)
        val end = schedule?.endAt(b.periodEnd)
        val now = LocalTime.now()
        start != null && end != null && !now.isBefore(start) && now.isBefore(end)
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(Tok.Radii.lgShape)
            .background(bg)
            .pressableClick(onClick = onOpen, pressedScale = 0.99f),
    ) {
        // 左侧色条 + 时间：时间是这一页最该被看到的信息
        Column(
            Modifier
                .width(if (time != null) 82.dp else 56.dp)
                .padding(start = Tok.Space.md, top = Tok.Space.md, bottom = Tok.Space.md, end = 6.dp),
        ) {
            if (time != null) {
                // 起止时间同字号同色：只把开始时间加粗，会让"几点下课"
                // 看起来像次要信息，而下课时间恰恰决定你什么时候能走
                Text(
                    time.substringBefore('-'),
                    style = Tok.TypeScale.headline,
                    color = fg,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    Modifier
                        .padding(start = 3.dp, top = 1.dp, bottom = 1.dp)
                        .width(1.dp)
                        .height(9.dp)
                        .background(fg.copy(alpha = 0.3f)),
                )
                Text(
                    time.substringAfter('-'),
                    style = Tok.TypeScale.headline,
                    color = fg,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(3.dp))
            }
            // 没有作息表时这一列只有 56dp，「第 1-2 节」会折成「第 1-2」/「节」两行。
            // 有具体时间时不需要"第X节"这种编号，用短格式单行显示。
            Text(
                if (time == null) {
                    "${b.periodStart}-${b.periodEnd}节"
                } else {
                    "第 ${b.periodStart}-${b.periodEnd} 节"
                },
                style = Tok.TypeScale.caption,
                color = fgMeta,
                maxLines = 1,
                softWrap = false,
            )
        }

        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .padding(vertical = 10.dp)
                .background(if (b.moved) accent else accent, Tok.Radii.smShape),
        )

        Row(
            Modifier
                .weight(1f)
                .padding(horizontal = Tok.Space.md, vertical = Tok.Space.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        b.entry.courseName,
                        style = Tok.TypeScale.headline,
                        color = fg,
                        fontWeight = FontWeight.SemiBold,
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
                    Spacer(Modifier.height(Tok.Space.xxs))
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
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = {
                                    (elapsed.toFloat() / total).coerceIn(0f, 1f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(Tok.Space.xs)
                                    .clip(Tok.Radii.pillShape),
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
    AppCard(Modifier.fillMaxWidth()) {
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
                    .padding(vertical = Tok.Space.md, horizontal = Tok.Space.xs),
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

    // 首屏唯一焦点：打开 App 最想知道的就是"接下来上什么、还有多久"。
    // 第一版把它做成了两行小字，和周围的胶囊一个量级；
    // 现在给它卡片的体量、更大的课名、明确的倒计时。
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tok.Space.page, vertical = Tok.Space.xs)
            .clip(Tok.Radii.lgShape)
            .background(CoursePalette.background(accent, isSystemInDarkTheme()))
            .pressableClick(
                onClick = {
                    entries.firstOrNull { it.entryId == next.entryId }
                        ?.let(onClick)
                },
                pressedScale = 0.99f,
            )
            .padding(horizontal = Tok.Space.card, vertical = Tok.Space.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = Tok.TypeScale.micro,
                color = CoursePalette.text(
                    accent,
                    AppColor.surface(),
                    isSystemInDarkTheme(),
                ),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            right?.let {
                // 倒计时数字变化时做一次轻微的上下滑动 + 淡入淡出。
                //
                // 倒计时 30 秒才变一次，如果只是"字突然换了"，用户会觉得
                // 屏幕闪了一下；有了这 180ms 的过渡，变化是"滚进来的"，
                // 更容易被注意到，也不会打断阅读。
                AnimatedContent(
                    targetState = it,
                    transitionSpec = {
                        (slideInVertically(
                            animationSpec = tween(Motion.fast, easing = Motion.enter),
                            initialOffsetY = { -it / 2 },
                        ) + fadeIn(tween(Motion.fast))) togetherWith
                            (slideOutVertically(
                                animationSpec = tween(Motion.fast, easing = Motion.exit),
                                targetOffsetY = { it / 2 },
                            ) + fadeOut(tween(Motion.fast)))
                    },
                    label = "countdown",
                ) { text ->
                    Text(
                        text,
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }

        Spacer(Modifier.height(Tok.Space.xxs))
        Text(
            next.courseName,
            // 19sp：22sp 的体量在首屏显得头重脚轻，但也不能掉到正文大小 ——
            // 它仍然是"打开 App 第一眼要看的东西"
            style = Tok.TypeScale.headline.copy(fontSize = 19.sp, lineHeight = 25.sp),
            color = CoursePalette.text(
                accent,
                AppColor.surface(),
                isSystemInDarkTheme(),
            ),
        )

        Spacer(Modifier.height(Tok.Space.xxs))
        Text(
            buildString {
                // 有作息表就给准确时刻；没有就退回节次 —— 没有时间不等于没有课
                if (next.startTime != null && next.endTime != null) {
                    append(next.startTime).append("–").append(next.endTime)
                } else {
                    append("第 ").append(next.periodStart)
                    if (next.periodEnd > next.periodStart) {
                        append("-").append(next.periodEnd)
                    }
                    append(" 节")
                }
                next.classroom?.takeIf { it.isNotBlank() }?.let {
                    append(" · ").append(it)
                }
            },
            style = Tok.TypeScale.caption,
            color = AppText.secondary(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        // 正在上课时画一条进度条。
        //
        // 常驻通知里也有一条，但那要下拉通知栏才看得见 ——
        // 这张卡片是打开 App 第一眼看到的地方，"这节课上了一半"
        // 比"还剩 26 分钟"更直观：一眼就知道该不该收拾东西。
        if (next.inClass) {
            val startMin = minutesOfDay(next.startTime)
            val endMin = minutesOfDay(next.endTime)
            val total = if (startMin != null && endMin != null) endMin - startMin else null
            if (total != null && total > 0 && next.minutesLeft != null) {
                Spacer(Modifier.height(Tok.Space.xs))
                val target = ((total - next.minutesLeft).toFloat() / total).coerceIn(0f, 1f)
                val animated by animateFloatAsState(
                    targetValue = target,
                    animationSpec = Motion.enterTween(),
                    label = "classProgress",
                )
                LinearProgressIndicator(
                    progress = { animated },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Tok.Space.xs)
                        .clip(Tok.Radii.pillShape),
                    color = accent,
                    trackColor = accent.copy(alpha = 0.18f),
                    strokeCap = StrokeCap.Round,
                )
            }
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
