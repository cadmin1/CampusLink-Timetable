package cn.campuslink.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.CoursePalette
import cn.campuslink.app.ui.theme.Motion
import cn.campuslink.app.ui.theme.pressableClick
import cn.campuslink.app.ui.theme.swipeWeeks
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.Contrast
import cn.campuslink.app.ui.theme.WeekGrid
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
import kotlin.math.sin
import kotlin.math.PI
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
// 周视图
// ======================================================================

@Composable
internal fun WeekView(
    blocks: Map<Int, List<CourseBlock>>,
    week: Int,
    dayCount: Int,
    firstMonday: LocalDate?,
    onOpen: (CourseBlock) -> Unit,
    schedule: PeriodSchedule?,
    modifier: Modifier = Modifier,
    /** 每次切到周视图时 +1；变化即触发一次"即将上课"高亮闪烁 */
    flashToken: Int = 0,
) {
    // 切到周视图的瞬间，把"马上要上的那节课"闪一下 ——
    // 周视图一屏十几门课，用户第一眼要回答的就是"接下来上什么"。
    val upcoming = remember(blocks, week, firstMonday, schedule) {
        upcomingBlockInWeek(blocks, week, firstMonday, schedule)
    }
    val flash = remember { Animatable(0f) }
    LaunchedEffect(flashToken, upcoming?.entry?.entryId) {
        if (flashToken <= 0 || upcoming == null) return@LaunchedEffect
        flash.snapTo(0f)
        flash.animateTo(1f, tween(durationMillis = 1800, easing = LinearEasing))
        flash.snapTo(0f)
    }
    val all = blocks.values.flatten()
    val maxPeriod = maxOf(DEFAULT_PERIODS, all.maxOfOrNull { it.periodEnd } ?: DEFAULT_PERIODS)
    // 时间列宽度是**从课程列嘴里省出来的**：360dp 的屏幕上排 7 天，
    // 每列本来就只有 45dp，时间列多占 6dp 就少半个汉字的位置。
    // 36dp 刚好放下 "10:00"（10sp）—— 但这只在 fontScale = 1.0 成立，
    // 字号一放大文字就变宽而 dp 不变，必然折行。所以按字号缩放并封顶，
    // 规则集中在 WeekGrid（见 ui/theme/Design.kt）。
    val fontScale = LocalDensity.current.fontScale
    val timeColWidth = WeekGrid.gutterWidth(
        baseDp = if (schedule != null) WeekGrid.gutterWithSchedule else WeekGrid.gutterNoSchedule,
        fontScale = fontScale,
    ).dp

    Column(modifier.fillMaxSize()) {
        // weight(1f) 是必须的：没有它，BoxWithConstraints 按内容高度测量，
        // 网格超出屏幕的部分会被直接裁掉，而且**整块没有滚动容器** ——
        // 表现就是"周视图看不到下面的课，也划不动"。
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val colWidth = (maxWidth - timeColWidth) / dayCount
            val todayDow = LocalDate.now().dayOfWeek.value

            // 行高自适应：课表应当**一屏看完**。
            //
            // 固定行高时，13 节的学校必须滚动才看得到下午的课 ——
            // 而"我下午有没有空"正是打开课表要回答的问题，
            // 需要滚动才能回答就等于没回答。
            //
            // 下限 32dp 是"还放得下两行 11sp 文字"的底线；
            // 上限 76dp 避免只有 5 节时行高被拉到荒谬的程度。
            val headerHeight = 34.dp
            // 下限 44dp：时间轴要在行内放下"开始 / 节次 / 结束"三行，
            // 低于这个值三行会挤在一起 —— 而挤正是"看得难受"的来源
            val rowHeight = ((maxHeight - headerHeight) / maxPeriod)
                .coerceIn(44.dp, 76.dp)
            // 放不下时（小屏 + 十几节）才允许滚动，此时行高取下限
            val fitsOnScreen = rowHeight * maxPeriod <= maxHeight - headerHeight

            Column(Modifier.fillMaxSize()) {
                // 星期表头固定，不跟着网格滚 —— 往下看下午的课时
                // 仍然要能知道哪一列是星期几
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.width(timeColWidth))
                    for (i in 1..dayCount) {
                        val isToday = i == todayDow
                        // 法定假日：表头标"休"，列底色压灰 —— 用户扫一眼就知道
                        // 这天不上课，不用去数第几列对应几号
                        val date = firstMonday?.let { TermCalendar.dateOf(it, week, i) }
                        val holiday = date?.let { Holidays.on(it) }
                        Box(
                            Modifier
                                .width(colWidth)
                                .padding(bottom = Tok.Space.sm),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(
                                    Modifier
                                        .background(
                                            when {
                                                isToday -> AppColor.accent()
                                                holiday != null ->
                                                    AppColor.danger().copy(alpha = 0.14f)
                                                else -> Color.Transparent
                                            },
                                            RoundedCornerShape(999.dp),
                                        )
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                ) {
                                    Text(
                                        DAY_SHORT[i - 1],
                                        style = Tok.TypeScale.micro,
                                        fontWeight = if (isToday || holiday != null) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Medium
                                        },
                                        color = when {
                                            isToday -> AppColor.onAccent()
                                            holiday != null -> AppColor.danger()
                                            else -> AppText.secondary()
                                        },
                                    )
                                }
                                holiday?.let {
                                    Text(
                                        "休",
                                        fontSize = 9.sp,
                                        lineHeight = 10.sp,
                                        color = AppColor.danger(),
                                    )
                                }
                            }
                        }
                    }
                }

                val scrollState = rememberScrollState()
                val rowHeightPx = with(LocalDensity.current) { rowHeight.toPx() }

                // 本周才自动定位到今天第一节有课的节次：一天十几节时
                // 每次都从第 1 节开始滑太烦。切到别的周就不该跳了。
                val isCurrentWeek = firstMonday
                    ?.let { TermCalendar.currentWeek(it) == week } == true
                LaunchedEffect(week, todayDow, isCurrentWeek, blocks, fitsOnScreen) {
                    // 一屏放得下就不滚：全都在眼前，滚动反而让人以为还有内容
                    if (fitsOnScreen || !isCurrentWeek) {
                        scrollState.scrollTo(0)
                        return@LaunchedEffect
                    }
                    val firstPeriod = blocks[todayDow]?.minOfOrNull { it.periodStart }
                    if (firstPeriod != null && firstPeriod > 1) {
                        scrollState.scrollTo(((firstPeriod - 1) * rowHeightPx).toInt())
                    }
                }

                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(scrollState),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(rowHeight * maxPeriod),
                    ) {
                        // 1) 底格：只有极淡的分隔线，不用色块填满 ——
                        //    满屏灰格子会显得很重，也压住课程的颜色
                        Column(Modifier.fillMaxSize()) {
                            for (p in 1..maxPeriod) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(rowHeight),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    // 时间轴。
                                    //
                                    // 之前这里是三个同色同重的数字（开始 / 节次 / 结束），
                                    // 13 行排下来就是 39 个数字挤在一起，读起来像一堵墙。
                                    //
                                    // 改法不是删信息，而是**建立主次**：
                                    //  - 节次号是主体（大一号、颜色最深、居中）——
                                    //    人找课是"第几节"找的
                                    //  - 两个时刻是注脚（小一号、很淡），贴在行边界上，
                                    //    上下相邻自然读成"这一节从几点到几点"
                                    // 分段首节的"开始时间"位置改显示时段名（上午/下午…）。
                                    // 之前是把标签叠在时间上方，结果盖住了时间本身 ——
                                    // 同一块地方不能放两行字，只能替换。
                                    val groupLabel = schedule?.labeledGroups()
                                        ?.firstOrNull { it.firstIndex == p }?.label
                                    Column(
                                        Modifier
                                            .width(timeColWidth)
                                            .height(rowHeight)
                                            .padding(end = Tok.Space.xs),
                                        horizontalAlignment = Alignment.End,
                                        verticalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        // 字号很大时连起止时刻也不画：列宽有上限保护，
                                        // 而字还在放大，硬塞必然折成 `10:0` / `0`。
                                        // 节次号保留 —— 它短，单字符不会挤。
                                        if (schedule != null && !WeekGrid.hideGutterTimes(fontScale)) {
                                            Text(
                                                groupLabel ?: schedule.startOf(p).orEmpty(),
                                                style = Tok.GridType.tick,
                                                color = if (groupLabel != null) {
                                                    AppColor.accent()
                                                } else {
                                                    AppText.tertiary()
                                                },
                                                fontWeight = if (groupLabel != null) {
                                                    FontWeight.Medium
                                                } else {
                                                    FontWeight.Normal
                                                },
                                            )
                                        }
                                        Text(
                                            "$p",
                                            style = Tok.GridType.tickStrong,
                                            color = AppText.primary(),
                                        )
                                        if (schedule != null && !WeekGrid.hideGutterTimes(fontScale)) {
                                            Text(
                                                schedule.timeOf(p)?.end.orEmpty(),
                                                style = Tok.GridType.tick,
                                                color = AppText.tertiary(),
                                            )
                                        }
                                    }
                                    for (d in 1..dayCount) {
                                        Box(
                                            Modifier
                                                .width(colWidth)
                                                .height(rowHeight)
                                                .padding(horizontal = 1.dp)
                                                .border(
                                                    width = 0.5.dp,
                                                    color = gridLine(),
                                                    shape = Tok.Radii.smShape,
                                                )
                                                // 今天那一列铺一层极淡的主色，
                                                // 扫视时能立刻定位到"我在哪一列"
                                                .background(
                                                    when {
                                                        // 放假日整列压灰：比只标表头更清楚，
                                                        // 而且和"今天"的主色底不会混淆
                                                        firstMonday?.let {
                                                            Holidays.on(
                                                                TermCalendar.dateOf(it, week, d),
                                                            )
                                                        } != null ->
                                                            AppColor.danger()
                                                                .copy(alpha = 0.035f)

                                                        d == todayDow ->
                                                            AppColor.accent()
                                                                .copy(alpha = 0.045f)

                                                        else -> Color.Transparent
                                                    },
                                                    Tok.Radii.smShape,
                                                ),
                                        )
                                    }
                                }
                            }
                        }

                        // 2) 分段线：午休与晚饭把课表切成上午 / 下午 / 晚上。
                        //    13 行连成一片时读起来没有喘气的地方，切三段之后就轻松多了 ——
                        //    而且"上午几节、下午几节"本来就是学生脑子里的分法。
                        // 分段线 + **时段名称**。
                        //
                        // 只画一条线的话，用户能感到"这里断开了"，但不知道断在
                        // 上午还是下午 —— 而"上午几节、下午几节"正是学生脑子里的分法。
                        // 把名字写在线旁边，一眼就知道自己在看哪一段。
                        schedule?.let { sc ->
                            sc.labeledGroups().forEach { g ->
                                val first = g.firstIndex
                                if (first in 1..maxPeriod) {
                                    val y = rowHeight * (first - 1)
                                    if (first > 1) {
                                        Box(
                                            Modifier
                                                .offset(y = y)
                                                .fillMaxWidth()
                                                .height(1.dp)
                                                .background(
                                                    AppText.primary().copy(alpha = 0.10f),
                                                ),
                                        )
                                    }
                                }
                            }
                        }

                        // 3) 课程块：浅底 + 左侧实心色条 + 深色字。
                        //    纯浅底没有"锚点"，一屏十几个块会糊在一起；
                        //    色条给了每条一个明确的视觉落点。
                        for (d in 1..dayCount) {
                            // 同一天内重叠的课要分栏并排，否则后画的会完全盖住
                            // 前一个 —— 被盖住的课看不见也点不到（真机复现过）。
                            val dayBlocks = blocks[d].orEmpty()
                            val lanes = assignLanes(dayBlocks.map { it.periodStart..it.periodEnd })
                            dayBlocks.forEachIndexed { bi, b ->
                                val span = (b.periodEnd - b.periodStart + 1).coerceAtLeast(1)
                                val (lane, laneCount) = lanes[bi]
                                val laneWidth = colWidth / laneCount
                                val accent = colorOf(b.entry.courseName)
                                val (bg, fg) = blockStyle(accent)
                                val isUpcoming = upcoming?.entry?.entryId == b.entry.entryId
                                Row(
                                    Modifier
                                        .offset(
                                            x = timeColWidth + colWidth * (d - 1) + laneWidth * lane,
                                            y = rowHeight * (b.periodStart - 1),
                                        )
                                        .width(laneWidth)
                                        .height(rowHeight * span)
                                        .padding(1.5.dp)
                                        // 放在 clip **之前**：描边要画在色块外那圈
                                        // 留白里，clip 之后再画会被裁掉
                                        .upcomingFlash(
                                            progress = { if (isUpcoming) flash.value else 0f },
                                            // 不用白色：课程块底色本来就浅，
                                            // 白线转过去的那半圈等于没画（实测过）
                                            // [尾色, 头色]：尾是课程色的淡光，头用主色，
                                            // 浅色课块上也看得清那道流过去的光
                                            colors = listOf(
                                                accent,
                                                AppColor.accent(),
                                            ),
                                        )
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(bg)
                                        .clickable { onOpen(b) },
                                ) {
                                    // 色条：调过课的用实心，正常的略淡，
                                    // 这样"这次被调整过"不用读文字就能看出来
                                    Box(
                                        Modifier
                                            .width(2.5.dp)
                                            .fillMaxHeight()
                                            .background(
                                                if (b.moved) accent else accent.copy(alpha = 0.75f),
                                            ),
                                    )
                                    Column(
                                        Modifier
                                            .fillMaxHeight()
                                            .padding(start = 3.dp, top = 3.dp, end = Tok.Space.xxs, bottom = Tok.Space.xxs),
                                    ) {
                                        // 色块内的层级**只用字号和字重区分，不再叠 alpha** ——
                                        // 叠 alpha 会直接砍掉对比度：0.7 的次要文字在浅色块上
                                        // 只有 2.7:1，等于把教室名变成了装饰花纹。
                                        // 课程名必须整名显示：放不下就缩字号，不截断。
                                        // 学生靠这几个字认出是哪门课（毛概、马原、形策
                                        // 都长得很像），截成"毛泽东思想和中…"等于没显示。
                                        val layout = WeekGrid.blockLayout(
                                            text = b.entry.courseName,
                                            // 扣色条 2.5dp + 内边距 3+2dp + 外圈 1.5*2dp
                                            blockWidthDp = laneWidth.value - 10.5f,
                                            blockHeightDp = rowHeight.value * span - 8f,
                                            fontScale = fontScale,
                                        )
                                        var metaLeft = layout.metaCount
                                        Text(
                                            b.entry.courseName,
                                            style = Tok.GridType.blockTitle.copy(
                                                fontSize = layout.titleSizeSp.sp,
                                                lineHeight = (layout.titleSizeSp * 1.25f).sp,
                                            ),
                                            color = fg,
                                            // **不设 maxLines**：WeekGrid.fitTitle 的承诺是
                                            // "整名显示、放不下就缩字号、绝不截字"。
                                            // 这里一旦限行，21 个字的课名会在窄块里被
                                            // 从半个字中间裁掉 —— 学生认不出是哪门课
                                            // （毛概/马原/形策都长得很像）。
                                            // fitTitle 已经算好了字号与行数，
                                            // 文字自然折行即可，不需要再约束。
                                        )
                                        // 信息按**块高**分级，而不是全都塞进去。
                                        // 单节的块只有 40 来 dp 高、45dp 宽，
                                        // 塞三行只会让课程名被挤成一个个字。
                                        // 字号放大后更要收起时间：它和时间轴列的
                                        // 时刻重复，而它正是把格子挤爆的直接原因。
                                        if (span >= 2 && metaLeft > 0 && !WeekGrid.hideBlockTime(fontScale)) {
                                            // 按**块宽**决定给区间还是只给开始时刻：
                                            // 7 列挤在 392dp 上每列约 56dp、分列后只剩 52dp，
                                            // "8:00-9:40" 会被尾切成 "8:00-9:4"、
                                            // "10:00-11:40" 切成 "10:00-11:"，
                                            // 看着像坏掉的字符串，不如只给开始时刻。
                                            val label = when (
                                                WeekGrid.timeLabel(laneWidth.value, fontScale)
                                            ) {
                                                WeekGrid.TimeLabel.RANGE ->
                                                    schedule?.rangeOf(b.periodStart, b.periodEnd).orEmpty()
                                                WeekGrid.TimeLabel.START ->
                                                    schedule?.startOf(b.periodStart).orEmpty()
                                                WeekGrid.TimeLabel.NONE -> ""
                                            }
                                            if (label.isNotBlank()) {
                                                metaLeft--
                                                Text(
                                                    label,
                                                    style = Tok.GridType.blockMeta,
                                                    color = fg,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                        if (span >= 3 && metaLeft > 0) {
                                            b.classroomRaw?.takeIf { it.isNotBlank() }?.let {
                                                metaLeft--
                                                Text(
                                                    it,
                                                    style = Tok.GridType.blockMeta,
                                                    color = fg,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (span >= 3 && metaLeft > 0) {
                                            val extra = if (b.moved) {
                                                "已调课"
                                            } else {
                                                WeekRules.label(
                                                    b.entry.weekPattern,
                                                    b.entry.weekNumbers,
                                                )
                                            }
                                            extra?.let {
                                                metaLeft--
                                                Text(
                                                    it,
                                                    style = Tok.GridType.blockMeta,
                                                    color = fg,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 给悬浮的"添加课程"按钮留出位置，否则最后两节课会被挡住
                    Spacer(Modifier.height(72.dp))
                }
            }
        }
    }
}


/**
 * 真实时间轴周视图。
 *
 * 与网格视图的区别只有一条：**纵向按真实分钟数排布**。
 * 于是课间 5 分钟和午休 70 分钟在视觉上的差别是真实的 ——
 * "这两节课之间能不能去趟食堂"一眼就能看出来，这是等行高网格
 * 永远表达不了的东西。
 *
 * 代价是节次号不再对齐网格线，所以左侧刻度改成真实时间。
 */
/**
 * 本周里"即将上课"的那一门。
 *
 * 规则：从今天开始按天往后找，第一门**还没下课**的课就是它。
 * 今天正在上的课也算（用户切到周视图时最想确认的就是"我现在这节是啥"）。
 *
 * 只在"正在看本周"时返回结果 —— 翻到第 3 周去看时，
 * 那里没有任何"马上要上"的课，高亮反而会误导。
 */
internal fun upcomingBlockInWeek(
    blocks: Map<Int, List<CourseBlock>>,
    week: Int,
    firstMonday: LocalDate?,
    schedule: PeriodSchedule?,
    now: LocalDateTime = LocalDateTime.now(),
): CourseBlock? {
    if (firstMonday == null) return null
    if (TermCalendar.currentWeek(firstMonday) != week) return null

    val todayDow = now.toLocalDate().dayOfWeek.value
    for (d in todayDow..7) {
        val list = blocks[d].orEmpty().sortedBy { it.periodStart }
        for (b in list) {
            if (d == todayDow) {
                val end = schedule?.endAt(b.periodEnd)
                // 已经下课的跳过；没有作息表就算不出时间，按节次当"还没上"处理
                if (end != null && !now.toLocalTime().isBefore(end)) continue
            }
            return b
        }
    }
    return null
}

/**
 * "即将上课"高亮：四条边跑一圈渐变光，随后淡出。
 *
 * 用 `drawWithContent` 自己画描边，而不是 `Modifier.border`：
 * 后者只接受纯色，画不出流动的渐变。
 *
 * [progress] 0→1 走完一次动画；透明度用 `sin(progress·π)` 做包络，
 * 起止都是 0，所以是"闪一下"而不是"亮着不灭"。
 */
private fun Modifier.upcomingFlash(
    /**
     * 用 lambda 而不是直接传 Float：动画值在**绘制阶段**读。
     *
     * 传 Float 时值在组合阶段读取，要靠整块周视图重组才能刷新 ——
     * 实测动画中途会出现"边框忽然没了"（那一帧没赶上重组）。
     * 绘制阶段读只让这一层重绘，既准又省。
     */
    progress: () -> Float,
    colors: List<Color>,
    /** 色块四周的留白（padding），描边就画在这圈留白里 */
    gap: Dp = 1.5.dp,
): Modifier = this.drawWithContent {
    drawContent()
    val p = progress()
    if (p <= 0.001f || p >= 0.999f) return@drawWithContent

    val envelope = sin(p * PI).toFloat().coerceIn(0f, 1f)
    // 2.5dp：1.5dp 实测太细，扫一眼看不出来；3dp 又显得笨重。
    // 描边**骑在色块轮廓上**（一半在内一半在外），这样既够粗，
    // 又不会像之前的光晕那样糊进色块内部。
    val stroke = 2.5.dp.toPx()
    val pad = gap.toPx()
    val radius = 10.dp.toPx()

    val tail = colors.first().copy(alpha = 0.30f)
    val head = colors.last()

    // 沿着环采样出一段"彗尾"：离光头越近越亮，其余是淡淡的底光。
    //
    // 关键：**不旋转画布**。之前是 rotate(p*360) 转整块画布，
    // 圆角矩形会跟着一起转 —— 长条形的课块看起来就是"整块在打转"，
    // 而不是"一道光沿着边走"（用户反馈的正是这个）。
    // 现在几何完全不动，只把颜色在环上的相位往前推，
    // 视觉上就是一道光顺时针流动。
    val samples = 90
    val ring = Brush.sweepGradient(
        colors = List(samples + 1) { i ->
            val t = i / samples.toFloat()
            // 环上的最短角距离（0..0.5）
            val d = abs(((t - p + 1.5f) % 1f) - 0.5f)
            val k = (1f - d / 0.30f).coerceIn(0f, 1f)
            // 平方让尾巴收得更快：头亮、尾淡，像水流
            lerp(tail, head, k * k).copy(alpha = envelope)
        },
        center = center,
    )

    // 描边沿色块轮廓居中：一半压在色块边缘、一半落在留白里。
    // 完全画在外面的话，2.5dp 会越过 1.5dp 的留白、蹭到隔壁课块上；
    // 居中画既不会蹭到邻居，看起来也正是"给这块描了一道边"。
    drawRoundRect(
        brush = ring,
        topLeft = Offset(pad - stroke / 2f, pad - stroke / 2f),
        size = Size(
            width = size.width - pad * 2 + stroke,
            height = size.height - pad * 2 + stroke,
        ),
        cornerRadius = CornerRadius(radius + stroke / 2f, radius + stroke / 2f),
        style = Stroke(width = stroke),
    )
}

@Composable
internal fun WeekTimelineView(
    blocks: Map<Int, List<CourseBlock>>,
    dayCount: Int,
    week: Int,
    firstMonday: LocalDate?,
    schedule: PeriodSchedule,
    todayDow: Int,
    onOpen: (CourseBlock) -> Unit,
    /** 每次切到周视图时 +1；变化即触发一次"即将上课"高亮闪烁 */
    flashToken: Int = 0,
) {
    val upcoming = remember(blocks, week, firstMonday, schedule) {
        upcomingBlockInWeek(blocks, week, firstMonday, schedule)
    }
    val flash = remember { Animatable(0f) }
    LaunchedEffect(flashToken, upcoming?.entry?.entryId) {
        if (flashToken <= 0 || upcoming == null) return@LaunchedEffect
        flash.snapTo(0f)
        flash.animateTo(1f, tween(durationMillis = 1800, easing = LinearEasing))
        flash.snapTo(0f)
    }
    val fontScale = LocalDensity.current.fontScale
    val timeColWidth = WeekGrid.gutterWidth(
        baseDp = WeekGrid.gutterTimeline,
        fontScale = fontScale,
    ).dp

    // 时间范围取整张作息表（早自习到晚上），而不是"这一天有课的范围"——
    // 否则每天的时间轴刻度都不一样，跨天对比就没有意义了
    val dayStart = remember(schedule) {
        schedule.periods.mapNotNull { minuteOfDay(it.start) }.minOrNull() ?: (8 * 60)
    }
    val dayEnd = remember(schedule) {
        schedule.periods.mapNotNull { minuteOfDay(it.end) }.maxOrNull() ?: (21 * 60)
    }
    val totalMinutes = (dayEnd - dayStart).coerceAtLeast(60)

    Column(Modifier.fillMaxSize()) {
        // 表头（与网格视图共用同一套规则）
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val colWidth = (maxWidth - timeColWidth) / dayCount
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(timeColWidth))
                for (i in 1..dayCount) {
                    val isToday = i == todayDow
                    val date = firstMonday?.let { TermCalendar.dateOf(it, week, i) }
                    val holiday = date?.let { Holidays.on(it) }
                    Box(
                        Modifier
                            .width(colWidth)
                            .padding(bottom = Tok.Space.sm),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                Modifier
                                    .background(
                                        when {
                                            isToday -> AppColor.accent()
                                            holiday != null ->
                                                AppColor.danger().copy(alpha = 0.14f)
                                            else -> Color.Transparent
                                        },
                                        Tok.Radii.pillShape,
                                    )
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    DAY_SHORT[i - 1],
                                    style = Tok.TypeScale.micro,
                                    fontWeight = if (isToday || holiday != null) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Medium
                                    },
                                    color = when {
                                        isToday -> AppColor.onAccent()
                                        holiday != null -> AppColor.danger()
                                        else -> AppText.secondary()
                                    },
                                )
                            }
                            holiday?.let {
                                Text("休", fontSize = 9.sp, lineHeight = 10.sp, color = AppColor.danger())
                            }
                        }
                    }
                }
            }
        }

        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            val colWidth = (maxWidth - timeColWidth) / dayCount
            val heightPerMinute = maxHeight / totalMinutes

            Box(
                Modifier
                    .fillMaxSize()
                    .padding(bottom = 72.dp),
            ) {
                // 整点刻度：每小时一条极淡的线 + 时间标签
                for (minute in dayStart..dayEnd step 60) {
                    val y = heightPerMinute * (minute - dayStart)
                    Box(
                        Modifier
                            .offset(y = y)
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(AppText.decorative(0.10f)),
                    )
                    Box(
                        Modifier
                            .offset(y = y - 6.dp)
                            .width(timeColWidth)
                            .padding(end = Tok.Space.xs),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Text(
                            "${minute / 60}:00",
                            style = Tok.GridType.tick,
                            color = AppText.tertiary(),
                        )
                    }
                }

                // 今天那一列铺一层极淡主色
                Box(
                    Modifier
                        .offset(x = timeColWidth + colWidth * (todayDow - 1))
                        .width(colWidth)
                        .fillMaxHeight()
                        .background(AppColor.accent().copy(alpha = 0.04f)),
                )

                // 课程块：y 与高度都按真实分钟算
                for (d in 1..dayCount) {
                    val date = firstMonday?.let { TermCalendar.dateOf(it, week, d) }
                    val isHoliday = date?.let { Holidays.on(it) } != null
                    if (isHoliday) continue

                    // 与网格样式同样要分栏：时间轴里的块也是按 x 叠在一起画的
                    val dayBlocks = blocks[d].orEmpty()
                    val lanes = assignLanes(dayBlocks.map { it.periodStart..it.periodEnd })
                    dayBlocks.forEachIndexed { bi, b ->
                        val startMin = schedule.startAt(b.periodStart)?.let {
                            it.hour * 60 + it.minute
                        } ?: return@forEachIndexed
                        val endMin = schedule.endAt(b.periodEnd)?.let {
                            it.hour * 60 + it.minute
                        } ?: return@forEachIndexed
                        val top = heightPerMinute * (startMin - dayStart)
                        val h = heightPerMinute * (endMin - startMin).coerceAtLeast(10)

                        val (lane, laneCount) = lanes[bi]
                        val laneWidth = colWidth / laneCount
                        val accent = colorOf(b.entry.courseName)
                        val (bg, fg) = blockStyle(accent)
                        Row(
                            Modifier
                                .offset(
                                    x = timeColWidth + colWidth * (d - 1) + laneWidth * lane,
                                    y = top,
                                )
                                .width(laneWidth)
                                .height(h)
                                .padding(horizontal = 1.5.dp, vertical = 1.dp)
                                .upcomingFlash(
                                    progress = {
                                        if (upcoming?.entry?.entryId == b.entry.entryId) {
                                            flash.value
                                        } else {
                                            0f
                                        }
                                    },
                                    // [尾色, 头色]：尾是课程色的淡光，头用主色，
                                    // 浅色课块上也看得清那道流过去的光
                                    colors = listOf(
                                        accent,
                                        AppColor.accent(),
                                    ),
                                    // 纵向留白只有 1dp，取小的那个
                                    gap = 1.dp,
                                )
                                .clip(Tok.Radii.mdShape)
                                .background(bg)
                                .clickable { onOpen(b) },
                        ) {
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(
                                        if (b.moved) accent else accent.copy(alpha = 0.75f),
                                    ),
                            )
                            // 按块高/块宽做完整预算：课名整名排下（放不下缩字号），
                            // 剩下的高度才分给时间 / 教室。
                            // 旧写法 `h/15` 只按标题行高估算，没算 12.5sp 的元信息行：
                            // 82dp 的块算出 5 行，实际塞 3 行课名 + 时间 + 教室后
                            // 教室那行被裁掉半行。
                            val layout = WeekGrid.blockLayout(
                                text = b.entry.courseName,
                                // 实际横向占用：padding(start=5,end=3) + 色条 3dp
                                // + 外圈 1.5*2dp = 14dp。原来只扣 8dp，
                                // 算出来的行数偏少，文字实际排版比预算多一行，
                                // 反而更容易超出块高被裁。
                                blockWidthDp = laneWidth.value - 14f,
                                blockHeightDp = h.value - 9f,
                                fontScale = fontScale,
                            )
                            var metaLeft = layout.metaCount
                            Column(
                                Modifier
                                    .fillMaxHeight()
                                    .padding(start = 5.dp, top = 3.dp, end = 3.dp),
                            ) {
                                Text(
                                    b.entry.courseName,
                                    style = Tok.GridType.blockTitle.copy(
                                        fontSize = layout.titleSizeSp.sp,
                                        lineHeight = (layout.titleSizeSp * 1.25f).sp,
                                    ),
                                    color = fg,
                                    // 同网格版：不设 maxLines，课名必须完整显示
                                )
                                if (metaLeft > 0) {
                                    // 按块宽决定给区间、只给开始时刻、还是不给。
                                    // 分列后块宽只有一半，`8:00-9:40` 会被切成 `8:00-9...`，
                                    // 再窄就剩 `8:` —— 不比不显示好，像坏掉的字符串。
                                    val timeLabel = when (
                                        WeekGrid.timeLabel(laneWidth.value, fontScale)
                                    ) {
                                        WeekGrid.TimeLabel.RANGE ->
                                            schedule.rangeOf(b.periodStart, b.periodEnd).orEmpty()
                                        WeekGrid.TimeLabel.START ->
                                            schedule.startOf(b.periodStart).orEmpty()
                                        WeekGrid.TimeLabel.NONE -> ""
                                    }
                                    if (timeLabel.isNotBlank() && !WeekGrid.hideBlockTime(fontScale)) {
                                        metaLeft--
                                        Text(
                                            timeLabel,
                                            style = Tok.GridType.blockMeta,
                                            color = fg,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                if (metaLeft > 0) {
                                    b.classroomRaw?.takeIf { it.isNotBlank() }?.let {
                                        metaLeft--
                                        Text(
                                            it,
                                            style = Tok.GridType.blockMeta,
                                            color = fg,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}


/** 同步状态点：只在"有事情需要用户知道"时出现，同步正常就不打扰 */
@Composable
internal fun SyncDot(entry: LocalEntry) {
    val color = when (entry.syncState) {
        "CONFLICT" -> AppColor.danger()
        "FAILED_RETRY" -> AppColor.danger()
        else -> null
    } ?: return
    Box(
        Modifier
            .size(Tok.Space.sm)
            .background(color, CircleShape),
    )
}


@Composable
internal fun Tag(text: String, color: Color) {
    Box(
        Modifier
            .background(color.copy(alpha = 0.14f), Tok.Radii.smShape)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(text, style = Tok.TypeScale.micro, color = color)
    }
}

/** 兼容旧名：与 minutesOfDay 相同（`8:25` → 505） */
internal fun minuteOfDay(hm: String?): Int? = minutesOfDay(hm)
