package cn.campuslink.app.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import cn.campuslink.app.data.local.ChaoxingTask
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.CoursePalette
import cn.campuslink.app.ui.theme.LocalReduceMotion
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick
import kotlin.math.roundToInt
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val HH_MM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/**
 * 时间轴一格占屏宽的比例。
 *
 * 从 196dp 固定宽度改成按比例：1080px 的手机上一屏能站住三格。
 * 早先 196dp 约等于 1.8 格 —— 用户滑一下只能看到"周三有东西，周四不知道"，
 * 这正是"没有大局观"的来源。三格是下限：再窄课程名就要折成三行，
 * 卡片高度失控，反而更难扫。
 */
/** 每格宽度占屏宽的比例：34% 让长课程名少折行，仍能一屏看到两格半到三格 */
private const val SLOT_FRACTION = 0.34f

/** 卡片之间的缝。轨道不在这里断开，所以它是"卡片之间的缝"，不是"轴断了一截" */
private val SLOT_GAP = Tok.Space.sm

/**
 * 标记涟漪扩散一圈的周期（毫秒）。
 *
 * 2.6 秒。
 *
 * 1.4 秒一圈扩散得太快，像闪一下就没了；水圈荡开应该有
 * 「推出去」的过程，而不是一闪而过。2.6 秒一圈，两圈相位差
 * 半个周期，间隔 1.3 秒 —— 前一圈还没淡完，后一圈刚起步。
 *
 * 原来用的是 `tween(2000) + Reverse`：一圈放大 2 秒、再缩回 2 秒，
 * 完整一轮 4 秒，而且 `LinearEasing` 让大小匀速变化 —— 看起来
 * 像被人拖着走，不像水圈自己荡开。用户的原话是"环速度很慢"。
 *
 * 涟漪和呼吸是两回事：呼吸可以有回程，涟漪**没有** —— 它扩散、
 * 淡出、再从中心重新来一次。所以这里配 Restart + 缓出曲线。
 */
private const val RIPPLE_DURATION_MS = 2600

/**
 * 胶囊标签的呼吸周期（毫秒，单程）。
 *
 * 涟漪已经很快了，胶囊再快就变成闪烁。给它一个更慢、更轻的缩放，
 * 两者叠加起来才像"这个标记是活的"，而不是"有人在戳它"。
 */
private const val BREATH_DURATION_MS = 1800

/** 动画刷新间隔（毫秒）。16ms ≈ 60fps */
private const val ANIM_FRAME_MS = 16L

/**
 * 一段动画最长跑多久（毫秒）。
 *
 * 15 秒：够用户"看见它在动"，又不会让页面永远以 60fps 重绘。
 *
 * ## 为什么必须有这个上限
 *
 * 待办页是用户会停留很久的页面。无限动画意味着只要停在这一页，
 * 手机就一直在满帧重绘 —— 实测静置三分钟后掉帧率从 0.3% 涨到 10%，
 * 用户感受到的就是"待久了特别卡"。装饰性动画不值得这个代价：
 * 滚动/进入页面时跑一段，之后自动静止，页面回到零帧。
 */
private const val MARKER_ACTIVE_MS = 15_000L

/**
 * 轨道上那道流动高光走一个来回的周期（毫秒）。
 *
 * 8 秒。现在游标是**在可见轨道上**来回扫的（不是按内容坐标跑完整个轴，
 * 那会让它大部分时间待在屏幕外），所以 8 秒一个来回刚好是"能看见它在动，
 * 但不会盯着看也觉得闹"。
 *
 * 原来的 6 秒是配"跑完整个内容轴"设计的，轴比屏宽好几倍时，
 * 游标绝大部分时间在屏幕外 —— 用户盯着看也看不到东西在动，
 * 这就是"动画不清晰"的真正来源。
 */
private const val FLOW_DURATION_MS = 8000

/**
 * "现在"专用通道的高度。
 *
 * ## 为什么要在日期行和轨道之间**空出一条带子**
 *
 * 原来「现在」两个字就画在日期行里，而日期行是每格左对齐的日期文字 ——
 * 标记落在哪一格，哪一格的日期就被压住，用户看到的
 * "11月11日" 会变成 "1现在1日"。
 *
 * 空出一条带子，标记就再也不会碰到任何文字：
 *
 * ```
 *  [日期行]   11月10日      11月11日      11月13日
 *  [通道  ]       ┌──┐
 *  [轨道  ] ──●───▽──●─────────●───────────●──
 * ```
 *
 * 标签在通道里，三角指针指向轨道上的那个点，指针和点同一列。
 */
private val NOW_LANE_HEIGHT = 18.dp

/** "现在"胶囊标签的宽高 */
private val NOW_PILL_WIDTH = 38.dp
private val NOW_PILL_HEIGHT = 17.dp

/**
 * 轴左端的位置（内容坐标）。
 *
 * 第一格画轨道时从半个缝开始收边，所以轴的真正起点不是 0，
 * 而是这半格 —— "现在"贴在轴左端时也得贴在这儿，否则会浮在空白里。
 */
private val AXIS_START_X = SLOT_GAP / 2

/** 日期行的高度。固定高，否则换天那格会把它上下的轨道顶歪 */
private val DATE_ROW_HEIGHT = 20.dp

/** 轨道本身的高度 */
private val RAIL_HEIGHT = Tok.Space.lg

/**
 * 待办页专用：竖向、可滚动的任务行列表（替代横向时间轴）。
 * 横向时间轴在 360dp 屏上会被截断且难以比较，竖向列表每行完整显示标题、课程与截止时间。
 */
@Composable
internal fun LearnTaskList(
    tasks: List<ChaoxingTask>,
    onOpen: (ChaoxingTask) -> Unit,
    modifier: Modifier = Modifier,
) {
    val now = remember { LocalDateTime.now() }
    val pending = remember(tasks) { tasks.filter { it.pending } }
    val ordered = remember(pending) {
        pending
            .map { it to parseDeadline(it.deadline) }
            .sortedWith(compareBy({ (_, d) -> d == null }, { (_, d) -> d }))
    }
    if (ordered.isEmpty()) return

    Column(modifier.fillMaxWidth()) {
        ordered.forEachIndexed { index, (task, deadline) ->
            val accent = slotAccent(task, deadline, now)
            val urgent = deadline != null && !deadline.isAfter(now.plusHours(24))
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressableClick(onClick = { onOpen(task) }, pressedScale = 0.99f),
                shape = Tok.Radii.mdShape,
                color = AppColor.surface(),
                border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.55f)),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(4.dp)
                            .height(36.dp)
                            .background(accent.copy(alpha = 0.85f), RoundedCornerShape(999.dp)),
                    )
                    Spacer(Modifier.width(Tok.Space.md))
                    Column(Modifier.weight(1f)) {
                        Text(
                            task.title.ifBlank { "未命名作业" },
                            style = Tok.TypeScale.body.copy(fontWeight = FontWeight.Medium),
                            color = AppText.primary(),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                task.courseName.ifBlank { "未知课程" },
                                style = Tok.TypeScale.caption,
                                color = AppText.secondary(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (deadline != null) {
                                Text(" · ", style = Tok.TypeScale.caption, color = AppText.tertiary())
                                Text(
                                    "%d月%d日 %02d:%02d".format(deadline.monthValue, deadline.dayOfMonth, deadline.hour, deadline.minute),
                                    style = Tok.TypeScale.caption.copy(fontFeatureSettings = "tnum"),
                                    color = if (urgent) accent else AppText.secondary(),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(Tok.Space.sm))
                    if (urgent) {
                        Box(
                            Modifier
                                .background(accent.copy(alpha = 0.12f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text("紧急", style = Tok.TypeScale.micro, color = accent)
                        }
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = AppText.tertiary(),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (index != ordered.lastIndex) Spacer(Modifier.height(Tok.Space.xs))
        }
    }
}

/**
 * 学习通的作业/考试，排成一条**横向**时间轴。
 *
 * ## 为什么先有概况条
 *
 * 时间轴只能回答"接下来几天"的问题。要回答"这两周到底忙不忙"，
 * 得先有个不分条的汇总 —— 所以最上面一行是总数、今天几件、逾期几件。
 * 它不占位置（一行 20dp），但换来了"一眼看清局面"。
 *
 * ## 一屏三格
 *
 * 每格占屏宽 30%，一屏看到三条。比起"每条都摊开"，这是有意的取舍：
 * 时间轴的价值在于**比较**，能同时看到三个截止日期才谈得上安排先后。
 * 卡片里的课程名允许折成两行 —— 完整优先，其次才是整齐。
 *
 * ## 轨道怎么连成一根
 *
 * 轨道画在每一格的 [Canvas] 里、横跨整格宽度（含 [SLOT_GAP] 那段空隙），
 * 相邻两格的线段首尾相接，视觉上就是一根连续的轴。卡片自己左右各缩进
 * 半个空隙，于是卡片之间有缝、轴没有断。
 *
 * ## 过期和未定日期
 *
 * 过期的不单拎出来，就放在轴的最左端（时间最早的就在最前），用红点标出。
 * 没有截止时间的排在最右 —— 它们不是"最紧急"，是"最后再看"。
 */
@Composable
internal fun LearnTimelineStrip(
    tasks: List<ChaoxingTask>,
    onOpen: (ChaoxingTask) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * 左右留白。
     *
     * 单独拎出来是因为宿主给的留白不一样：这一段现在嵌在待办页的
     * LazyColumn 里，而 LazyColumn 自己已经有 16dp 的 contentPadding ——
     * 里面再留 16dp，文字就比同页的其他行缩进了一倍，列表看着是歪的。
     * 嵌进去时传 0，让它跟列表其他行对齐。
     */
    horizontalPadding: Dp = Tok.Space.page,
) {
    // 每帧都取"现在"会让相对时间文案在滚动时跳变，取一次即可
    val now = remember { LocalDateTime.now() }

    val pending = remember(tasks) { tasks.filter { it.pending } }

    // 没截止时间的排最后：没 deadline 不等于最紧急
    val ordered = remember(pending) {
        pending
            .map { it to parseDeadline(it.deadline) }
            .sortedWith(compareBy({ (_, d) -> d == null }, { (_, d) -> d }))
    }

    // 换天的标题只在该天第一条上出现；其余格留空但保留高度，
    // 否则轨道会因为标题行高度不同而上下错位
    val isDayStart = remember(ordered) {
        ordered.mapIndexed { i, (_, d) ->
            val prev = ordered.getOrNull(i - 1)?.second
            d == null || prev == null || prev.toLocalDate() != d.toLocalDate()
        }
    }

    val railState = rememberLazyListState()

    if (ordered.isEmpty()) return

    // 每一格的颜色只算一次，卡片、轨道、游标共用同一份
    val accents = ordered.map { (task, deadline) -> slotAccent(task, deadline, now) }

    Column(modifier) {
        OverviewBar(ordered.map { it.second }, now, horizontalPadding)

        SlotWidth { slotWidth ->
            // "现在"标记是 LazyRow 的**兄弟节点**，叠在它上面。
            // 画在 LazyRow 内部拿不到滚动后的偏移，画在视口上又会跟内容错位，
            // 只有叠着画、并且自己换算滚动位移，两边才对得上。
            Box(Modifier.fillMaxWidth()) {
                LazyRow(
                    state = railState,
                    // 一次滑动停在一条上，避免停在两张卡中间只看到半个标题
                    flingBehavior = rememberSnapFlingBehavior(lazyListState = railState),
                    contentPadding = PaddingValues(
                        start = horizontalPadding,
                        end = horizontalPadding,
                        // 顶部留出「现在」通道，标记才有地方待着
                        top = Tok.Space.xs + NOW_LANE_HEIGHT,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    itemsIndexed(ordered, key = { _, item -> item.first.taskId }) { index, item ->
                        val (task, deadline) = item
                        TimelineSlot(
                            task = task,
                            deadline = deadline,
                            now = now,
                            isDayStart = isDayStart.getOrElse(index) { true },
                            isFirst = index == 0,
                            isLast = index == ordered.lastIndex,
                            slotWidth = slotWidth,
                            onOpen = { onOpen(task) },
                        )
                    }
                }

                NowMarkerOverlay(
                    deadlines = ordered.map { it.second },
                    // 每一格的颜色：逾期红 / 考试橙 / 普通主色。
                    // 轨道和游标都按它做渐变，整条轴不再是一根灰线。
                    accents = accents,
                    now = now,
                    slotWidth = slotWidth,
                    listState = railState,
                    horizontalPadding = horizontalPadding,
                    modifier = Modifier
                        .fillMaxWidth()
                        // 覆盖区只包住"日期行 + 现在通道 + 轨道"这一段：
                        // 标记和文字都在这一带，往下的卡片区域不需要，
                        // 也不能盖住（会挡住卡片点击）
                        .height(DATE_ROW_HEIGHT + NOW_LANE_HEIGHT + RAIL_HEIGHT)
                        // LazyRow 的 contentPadding.top 让内容整体下移了
                        // 「一格内边距 + 整个通道」，标记层必须下移**完全相同**的量，
                        // 两者的 y 才对得上。
                        //
                        // 以前只下移了内边距、漏了通道那一格，
                        // 结果「现在」正好压回日期行上 —— 就是用户看到的
                        // "11月10日" 被压成 "1现在0日"。
                        .offset {
                            IntOffset(
                                0,
                                Tok.Space.xs.roundToPx() + NOW_LANE_HEIGHT.roundToPx(),
                            )
                        },
                )
            }
        }

        // 轨道下面是空白，用户可能会以为列表结束了 —— 给一句提示，
        // 并且它本身不占位置：滑动时提示比任何说明都直接
        if (ordered.size > 1) {
            Text(
                "左右滑动看后面的截止日期",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
                modifier = Modifier.padding(start = horizontalPadding, top = Tok.Space.xs),
            )
        }
    }
}

/**
 * "现在"在时间轴上的落点。
 *
 * 只有三种可能：还在第一个截止之前（轴还没开始）、夹在某两个截止之间、
 * 或者已经在最后一个截止之后（整条轴都过去了）。
 * 把这三种显式建模出来，是为了在渲染时给出**不同的视觉** ——
 * "还没开始"和"都过去了"是完全相反的处境，用户必须一眼分得清。
 */
private sealed interface NowMark {

    /** 现在早于第一个截止时间：整条轴上的东西都还在前面 */
    object Ahead : NowMark

    /** 现在晚于最后一个截止时间：整条轴上的东西都已经过去 */
    object Behind : NowMark

    /**
     * 现在夹在第 [index] 和第 [index+1] 个截止时间之间。
     *
     * [fraction] 是这两者之间的时间占比（0~1）：离上一个截止越久，
     * 标记在两格之间就越靠右。
     */
    data class Between(val index: Int, val fraction: Float) : NowMark
}

/**
 * 算出"现在"落在哪。
 *
 * ## 为什么不能按索引取整
 *
 * 轨道是**按任务**排的，不是按时间均匀排的 —— 三条作业可能分别落在
 * 明天、后天和下个月。若把"现在"直接钉在"今天那一格"上，用户看到的
 * 是"我在第三格"，而不是"我还剩 36 小时"。时间轴的价值恰恰在于
 * 把距离换算成位置，所以必须**按时间比例**在两个截止之间插值。
 *
 * 无截止时间的任务排在最后，它们不参与插值 —— 没有时间就没有位置。
 */
private fun nowMark(deadlines: List<LocalDateTime?>, now: LocalDateTime): NowMark? {
    val dated = deadlines.filterNotNull()
    if (dated.isEmpty()) return null

    if (now.isBefore(dated.first())) return NowMark.Ahead
    if (now.isAfter(dated.last())) return NowMark.Behind

    // 找到 now 所在的时间段：最后一个 <= now 的截止时间
    var i = 0
    while (i < dated.size - 1 && !now.isBefore(dated[i + 1])) i++
    if (i >= dated.size - 1) return NowMark.Between(dated.size - 1, 0f)

    val span = Duration.between(dated[i], dated[i + 1])
    val elapsed = Duration.between(dated[i], now)
    val spanMs = span.toMillis()
    // 用毫秒比而不是 Duration 的 isZero：后者是 Java 9 API，
    // Android 端未必被 desugar 覆盖到，编译能过但运行时会炸
    val fraction = if (spanMs <= 0L) {
        0f
    } else {
        (elapsed.toMillis().toFloat() / spanMs.toFloat()).coerceIn(0f, 1f)
    }
    return NowMark.Between(i, fraction)
}

/**
 * 标记的几何信息。
 *
 * [x] 是标记在**视口**里的横坐标（像素），[axisStart] 是轴左端在视口里的
 * 横坐标 —— 后者用来画"已经过去"那一段高光。
 */
private data class MarkerGeometry(
    val x: Float,
    val axisStart: Float,
    /**
     * 标记被夹在了视口的哪一侧：-1 左、0 没被夹、1 右。
     * 箭头要朝真正的时间所在的方向指，所以得记住是哪一侧。
     */
    val pinned: Int,
)

/**
 * 叠在时间轴上的"现在"标记层。
 *
 * ## 为什么是 LazyRow 的兄弟节点，而不是它的一部分
 *
 * 标记要画在轨道上，轨道在 LazyRow 里面；但 LazyRow 的 item 只会拿到
 * "自己的那一格"，拿不到整条轴的位置。唯一能同时知道
 * "内容坐标"和"当前滚动位置"的地方，是 LazyRow **外面**那一层 ——
 * 它和 LazyRow 共用同一个原点，所以只要自己减掉滚动量，
 * 两边就对得上。
 *
 * 反过来，如果把标记放进 LazyRow 里当 item，它就变成了"一格"，
 * 宽度是固定的格宽，"分数位置"（半格、三分之一格）根本表达不出来。
 *
 * ## 滚动怎么跟着走
 *
 * 视口 x = 内容 x - 已滚动距离。已滚动距离 =
 * `firstVisibleItemIndex * 格宽 + firstVisibleItemScrollOffset`。
 * 每格等宽（[SLOT_FRACTION] × 屏宽），所以下标乘格宽是精确的，
 * 不需要去测量真实像素。滚一格，标记就整整左移一格宽。
 *
 * ## 边界
 *
 * 轴的两端如果已经滚出视口，标记会被夹到视口边缘上 ——
 * "随时能看到现在"比"严格停在轴端点"更重要。
 */
@Composable
private fun NowMarkerOverlay(
    deadlines: List<LocalDateTime?>,
    /** 与 [deadlines] 一一对应的节点颜色 */
    accents: List<Color>,
    now: LocalDateTime,
    slotWidth: Dp,
    listState: LazyListState,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val mark = remember(deadlines, now) { nowMark(deadlines, now) } ?: return

    // 主色要在绘制之前取出来：绘制 lambda 里不是 Composable 上下文，
    // 在里面调 @Composable 的 AppColor.accent() 编译不过
    val accent = AppColor.accent()
    val onAccent = AppColor.onAccent()
    val density = LocalDensity.current
    val slotPx = with(density) { slotWidth.toPx() }
    val padPx = with(density) { horizontalPadding.toPx() }
    val gapPx = with(density) { AXIS_START_X.toPx() }
    // 无截止时间的任务不算在时间轴上，轴的右端按"有日期的那几格"算
    val datedCount = remember(deadlines) { deadlines.count { it != null } }

    // 系统把动画关掉时，就给一个静止的中间态 —— 不影响功能，也不空转
    val reduceMotion = LocalReduceMotion.current

    // 时间轴有没有落在屏幕上。
    //
    // ## 为什么必须判断这个
    //
    // 无限动画会让 Compose 每帧都请求重绘，**哪怕这块内容已经滚出屏幕**。
    // 实测：待办页滚到下面（时间轴看不见）静置 20 秒，仍然渲染了 1237 帧，
    // 其中 22% 掉帧。手机一直在满帧重绘 → 发热 → 降频，
    // 用户感受到的就是"在这一页待久了会越来越卡"。
    //
    // 所以动画只在**真的看得见**的时候跑；看不见时一帧都不画。
    val view = LocalView.current
    val onScreen = remember { mutableStateOf(true) }
    val running = !reduceMotion && onScreen.value

    // 用户一滑动时间轴就把动画"续命"一段：静止时页面零帧，
    // 但每次操作都还能看到它在动
    var restartKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) restartKey++
    }

    // 从后台切回来时重新起一段动画。
    //
    // 动画的 15 秒预算是按墙钟算的：退到后台再回来时它早就用完了，
    // 而 `running` / `restartKey` 都没变，LaunchedEffect 不会重启 ——
    // 用户会看到一帧静止的标记，以为卡了。
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            restartKey++
            kotlinx.coroutines.awaitCancellation()
        }
    }

    val anim = rememberMarkerAnim(running, restartKey)

    BoxWithConstraints(
        modifier.onGloballyPositioned { coords ->
            val bounds = coords.boundsInWindow()
            val viewport = view.height.toFloat()
            // viewport 还没测出来时按"可见"处理，免得首帧不画
            val visible = viewport <= 0f || (bounds.bottom > 0f && bounds.top < viewport)
            if (onScreen.value != visible) onScreen.value = visible
        },
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val pillW = with(density) { NOW_PILL_WIDTH.toPx() }
        val pillH = with(density) { NOW_PILL_HEIGHT.toPx() }

        // derivedStateOf：滚动过程中每像素都变，但只有真正影响绘制时才通知
        val geometry: State<MarkerGeometry> = remember(listState, slotPx, padPx, gapPx, datedCount, mark, widthPx) {
            derivedStateOf {
                val scrolled = listState.firstVisibleItemIndex * slotPx +
                    listState.firstVisibleItemScrollOffset
                val axisStart = padPx + gapPx - scrolled
                val raw = when (mark) {
                    NowMark.Ahead -> axisStart
                    NowMark.Behind -> padPx + datedCount * slotPx - gapPx - scrolled
                    is NowMark.Between ->
                        padPx + mark.index * slotPx + slotPx / 2f + mark.fraction * slotPx - scrolled
                }
                // 无论落在哪，都夹进视口：标记是"现在在哪"的唯一指示，
                // 滚过头就消失等于这个功能不存在。
                //
                // 夹的边界不是 0 和屏宽，而是"胶囊标签的一半" ——
                // 标签在标记正上方，夹得太靠边标签就被裁掉一半。
                val half = pillW / 2f
                val x = raw.coerceIn(half, (widthPx - half).coerceAtLeast(half))
                // -1 表示夹在左边（真正的时间在更左侧），1 表示夹在右边，0 表示没被夹
                val pinned = when {
                    raw < half -> -1
                    raw > widthPx - half -> 1
                    else -> 0
                }
                MarkerGeometry(x, axisStart, pinned)
            }
        }

        // 轨道上的"已过去"段、流动的游标、以及"现在"标记本体，
        // 全部画在**同一块 Canvas** 里。
        //
        // 原来是两块：一块 drawBehind 画游标，一块 Canvas 画标记，各自
        // 每帧重绘一次。合成一块之后每帧只重绘一个图层。
        Canvas(Modifier.fillMaxSize()) {
                    val g = geometry.value
                    val railY = DATE_ROW_HEIGHT.toPx() + NOW_LANE_HEIGHT.toPx() + RAIL_HEIGHT.toPx() / 2f
                    val a = anim.value

                    // 轴的右端（按"有日期的那几格"算）
                    val axisEnd = g.axisStart + datedCount * slotPx - gapPx

                    // ---- 已经走过的部分：主色铺在轴上，暗示"过去了" ----
                    if (g.x > g.axisStart) {
                        drawLine(
                            color = accent.copy(alpha = 0.30f),
                            start = Offset(g.axisStart, railY),
                            end = Offset(g.x, railY),
                            strokeWidth = 3.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }

                    // ---- 流动的游标 ----
                    //
                    // 只在**看得见的那一段轨道**里来回扫。轴是按内容坐标算的，
                    // 可能比屏幕宽好几倍；按内容坐标跑完整个轴的话，游标
                    // 绝大多数时间都在屏幕外，用户盯着看也看不到东西在动。
                    val visibleStart = g.axisStart.coerceAtLeast(0f)
                    val visibleEnd = axisEnd.coerceAtMost(size.width)
                    // 动画停下后不再画游标：留一截静止的光带像卡住了
                    if (!a.idle && visibleEnd - visibleStart >= Tok.Space.lg.toPx()) {
                        val comet = (visibleEnd - visibleStart) * 0.35f
                        // 走一个来回 = 一个周期，所以用三角波而不是线性递增
                        val phase = if (a.flow < 0.5f) a.flow * 2f else (1f - a.flow) * 2f
                        val head = visibleStart - comet + phase * (visibleEnd - visibleStart + comet)
                        val tail = head + comet
                        // 游标的颜色跟着它**当前经过的那一段**走：
                        // 越过一个节点，颜色就渐变到下一个节点的颜色。
                        // 整条轴因此是"活的" —— 用户能看到时间流过的方向。
                        val cometColor = colorAlongAxis(
                            x = head + comet / 2f,
                            axisStart = g.axisStart,
                            gapPx = gapPx,
                            slotPx = slotPx,
                            colors = accents,
                            fallback = accent,
                        )
                        // 用十段短线段拼出"中间亮、两头淡"的光带，
                        // 而不是每帧 new 一个线性渐变。
                        //
                        // 渐变画笔每次绘制都会让 Skia 重新生成一个 shader；
                        // 60fps 下就是每秒 60 个，长时间停留时这些分配和
                        // GPU 状态切换会把帧时间越拖越长 —— 这正是
                        // "待办页待久了变卡"的来源之一。
                        val segments = 10
                        val segLen = (tail - head) / segments
                        for (i in 0 until segments) {
                            val segStart = head + i * segLen
                            val segEnd = segStart + segLen
                            if (segEnd <= visibleStart || segStart >= visibleEnd) continue
                            // 中间最亮、两端归零
                            val t = i / (segments - 1f)
                            val alpha = (1f - kotlin.math.abs(t - 0.5f) * 2f) * 0.95f
                            if (alpha <= 0.03f) continue
                            drawLine(
                                color = cometColor.copy(alpha = alpha),
                                start = Offset(segStart.coerceAtLeast(visibleStart), railY),
                                end = Offset(segEnd.coerceAtMost(visibleEnd), railY),
                                strokeWidth = 3.dp.toPx(),
                                cap = StrokeCap.Butt,
                            )
                        }
                    }

                    // ---- 标记本体 ----
                    val cx = g.x
                    val laneTop = DATE_ROW_HEIGHT.toPx()
                    val laneCy = laneTop + NOW_LANE_HEIGHT.toPx() / 2f
                    val cy = (laneTop + NOW_LANE_HEIGHT.toPx() + RAIL_HEIGHT.toPx() / 2f)

                    // 指针：从胶囊标签底部指向轨道上的节点
                    drawLine(
                        color = accent.copy(alpha = 0.75f),
                        start = Offset(cx, laneCy + pillH / 2f),
                        end = Offset(cx, cy - 5.dp.toPx()),
                        strokeWidth = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )

                    // 扩散的涟漪：两圈、相位差半个周期 —— 单圈在末尾会有一小段
                    // "什么都没有"的空档，看上去像卡了一下。
                    // 动画停下后整组撤掉，免得在节点上留下一个静止的圆环。
                    if (!a.idle) {
                        drawRipple(progress = a.ripple, centerX = cx, centerY = cy, accent = accent)
                        drawRipple(
                            progress = (a.ripple + 0.5f) % 1f,
                            centerX = cx,
                            centerY = cy,
                            accent = accent,
                        )
                    }

                    // 节点圆点：实心主色 + 一圈白边，免得和作业节点混成一样的东西
                    drawCircle(color = Color.White, radius = 6.dp.toPx(), center = Offset(cx, cy))
                    drawCircle(color = accent, radius = Tok.Space.xs.toPx(), center = Offset(cx, cy))

                    // 夹到边缘时的小尖角：指向真正的时间在哪一侧
                    if (g.pinned != 0) {
                        val k = 6.dp.toPx()
                        val path = Path().apply {
                            if (g.pinned > 0) {
                                // 时间在右边：尖角朝右
                                moveTo(cx + k, laneCy - k)
                                lineTo(cx + k * 2f, laneCy)
                                lineTo(cx + k, laneCy + k)
                            } else {
                                // 时间在左边：尖角朝左
                                moveTo(cx - k, laneCy - k)
                                lineTo(cx - k * 2f, laneCy)
                                lineTo(cx - k, laneCy + k)
                            }
                            close()
                        }
                        drawPath(path, color = accent)
                    }
        }

        // "现在"胶囊标签：填色胶囊 + 反色文字。
        //
        // 它**不参与动画**，只在标记位置变化（滚动）时才重排，
        // 所以放在 Canvas 之外，用 offset 里的 lambda 读 geometry，
        // 更新只发生在布局阶段。
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset {
                    IntOffset(
                        geometry.value.x.roundToInt() - (NOW_PILL_WIDTH / 2).roundToPx(),
                        DATE_ROW_HEIGHT.roundToPx(),
                    )
                }
                .size(NOW_PILL_WIDTH, NOW_PILL_HEIGHT)
                // 极轻微的呼吸（1.00 → 1.05）。涟漪负责"在扩散"，
                // 胶囊负责"它是活的"，两者幅度都不大才不会互相打架。
                .graphicsLayer {
                    val s = 1f + 0.05f * anim.value.breath
                    scaleX = s
                    scaleY = s
                }
                .background(accent, RoundedCornerShape(50)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "现在",
                style = Tok.TypeScale.micro,
                color = onAccent,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * 把"屏宽 -> 每格宽度"算出来交给内容。
 *
 * 用 BoxWithConstraints 而不用固定 dp：小屏（720px）和大屏（1440px）
 * 上"一屏三格"都应该成立，写死 196dp 在小屏只能看到一格半。
 */
@Composable
private fun SlotWidth(content: @Composable (Dp) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        content(maxWidth * SLOT_FRACTION)
    }
}

/**
 * 顶部概况：总数、今天到期、逾期。
 *
 * 这是"大局观"的那一部分 —— 时间轴只看得到未来几天，
 * 而这一行回答的是"我这周一共要交多少、有几件已经在拖"。
 * 逾期数只有在真有逾期时才出现，避免每次打开都是"逾期 0"。
 */
@Composable
private fun OverviewBar(
    deadlines: List<LocalDateTime?>,
    now: LocalDateTime,
    horizontalPadding: Dp,
) {
    val today = now.toLocalDate()
    val overdue = deadlines.count { it != null && it.isBefore(now) }
    val dueToday = deadlines.count { it != null && it.toLocalDate() == today && !it.isBefore(now) }
    val nextDay = deadlines.firstOrNull { it != null && it.toLocalDate() > today }?.toLocalDate()

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = Tok.Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${deadlines.size} 件待办",
            style = Tok.TypeScale.headline,
            color = AppText.primary(),
        )
        Spacer(Modifier.width(Tok.Space.sm))
        if (overdue > 0) Metric("逾期 $overdue", AppColor.danger())
        if (dueToday > 0) Metric("今天 $dueToday", AppColor.warning())
        Spacer(Modifier.weight(1f))
        if (nextDay != null) {
            Text(
                "最近 ${nextDay.monthValue}月${nextDay.dayOfMonth}日",
                style = Tok.TypeScale.caption,
                color = AppText.tertiary(),
            )
        }
    }
}

@Composable
private fun Metric(text: String, color: Color) {
    Box(
        Modifier
            .padding(start = Tok.Space.xs)
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = Tok.Space.xxs),
    ) {
        Text(text, style = Tok.TypeScale.micro, color = color, maxLines = 1, softWrap = false)
    }
}

/**
 * 一格的强调色：逾期红、考试橙、普通主色。
 *
 * 抽成函数是因为卡片、轨道渐变、游标三处必须**完全一致** ——
 * 各自写一遍很容易在改一处时忘了另外两处，轴上的颜色和卡片对不上。
 */
@Composable
private fun slotAccent(task: ChaoxingTask, deadline: LocalDateTime?, now: LocalDateTime): Color {
    val overdue = deadline != null && deadline.isBefore(now)
    return when {
        overdue -> AppColor.danger()
        task.kind == ChaoxingTask.KIND_EXAM -> AppColor.warning()
        else -> AppColor.accent()
    }
}

/**
 * 时间轴上的一格：日期行 + 轨道行 + 卡片。
 *
 * 三行共用 [slotWidth]，所以相邻格之间轨道天然对齐。
 */
@Composable
private fun TimelineSlot(
    task: ChaoxingTask,
    deadline: LocalDateTime?,
    now: LocalDateTime,
    isDayStart: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    slotWidth: Dp,
    onOpen: () -> Unit,
) {
    val overdue = deadline != null && deadline.isBefore(now)
    val isExam = task.kind == ChaoxingTask.KIND_EXAM
    val accent = slotAccent(task, deadline, now)

    Column(Modifier.width(slotWidth)) {
        // 日期行：固定高度，只有换天才写字
        Box(Modifier.height(20.dp).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            if (isDayStart) {
                Text(
                    dayLabel(deadline, now),
                    style = Tok.TypeScale.micro,
                    fontWeight = FontWeight.SemiBold,
                    color = if (overdue) AppColor.danger() else AppText.primary(),
                    maxLines = 1,
                )
            }
        }

        // 「现在」通道：这一格本身不画任何东西，
        // 留白是给标记的（见 [NOW_LANE_HEIGHT] 的说明）
        Spacer(Modifier.height(NOW_LANE_HEIGHT))

        RailSegment(
            accent = accent,
            filled = !isExam,
            isFirst = isFirst,
            isLast = isLast,
            slotWidth = slotWidth,
            modifier = Modifier.fillMaxWidth().height(Tok.Space.lg),
        )

        Spacer(Modifier.height(Tok.Space.xs))

        TaskCard(
            task = task,
            deadline = deadline,
            now = now,
            overdue = overdue,
            accent = accent,
            onClick = onOpen,
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = SLOT_GAP),
        )
    }
}

/**
 * 轨道的一段。
 *
 * 横跨整格（含卡片之间的空隙），首尾两格各收一次边 ——
 * 一根有起点和终点的轴，而不是无限延伸的横条。
 */
@Composable
private fun RailSegment(
    accent: Color,
    filled: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    slotWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val axisColor = AppColor.separator()
    // 节点在整格中点。卡片是居中放进格子的，所以这也就是卡片的中点
    val nodeX = slotWidth / 2

    Canvas(modifier) {
        val cy = size.height / 2
        val stroke = Tok.Space.xxs.toPx()
        val nx = nodeX.toPx()
        val gapHalf = SLOT_GAP.toPx() / 2f

        // 每一格画满整格宽度，相邻格的线段首尾相接 —— 这才是一根连续的轴。
        // 首尾两格各自从卡片边缘收住，轴才有起点和终点。
        //
        // 轴保持中性的分隔色：它是一把"尺"，不该抢卡片的颜色。
        // 颜色只出现在节点和流动的游标上 —— 那两处才是在说话的地方。
        drawLine(
            color = axisColor,
            start = Offset(if (isFirst) gapHalf else 0f, cy),
            end = Offset(if (isLast) size.width - gapHalf else size.width, cy),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        // 节点：作业实心，考试空心
        if (filled) {
            drawCircle(color = accent, radius = 5.dp.toPx(), center = Offset(nx, cy))
        } else {
            drawCircle(
                color = accent,
                radius = 5.dp.toPx(),
                center = Offset(nx, cy),
                style = Stroke(width = Tok.Space.xxs.toPx()),
            )
        }
    }
}

/**
 * 一格上的任务卡片。
 *
 * 从 116dp 的最小高度压回自然高度：三格并排以后每格只有 ~120dp 宽，
 * 再强行拉高只会让下方留一大片空白。改成"标题最多两行"，高度由内容决定，
 * 相邻卡片高度不同也没关系 —— 轨道在卡片上方，本来就是对齐的。
 *
 * 用户要求"课程名完整显示"，所以课程名不设 maxLines；标题给两行是为了
 * 不让一条超长作业名把整条轴撑成一张图。
 */
@Composable
private fun TaskCard(
    task: ChaoxingTask,
    deadline: LocalDateTime?,
    now: LocalDateTime,
    overdue: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = AppColor.page().luminance() < 0.5f
    // 课程名取课程色板，和课表里同一门课同色 —— 用户是靠颜色认课的
    val courseColor = CoursePalette.hueOf(task.courseName, isDark)

    Column(
        modifier
            .background(AppColor.surface(), Tok.Radii.mdShape)
            .pressableClick(onClick = onClick, pressedScale = 0.99f)
            .padding(horizontal = Tok.Space.sm, vertical = Tok.Space.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                deadline?.format(HH_MM) ?: "—",
                style = Tok.TypeScale.headline,
                fontWeight = FontWeight.SemiBold,
                color = if (overdue) AppColor.danger() else AppText.primary(),
            )
            Spacer(Modifier.width(Tok.Space.xs))
            KindChip(isExam = task.kind == ChaoxingTask.KIND_EXAM, overdue = overdue, accent = accent)
        }

        Spacer(Modifier.height(Tok.Space.xs))
        Row(verticalAlignment = Alignment.Top) {
            // 课程色点：和课表里的课程色对应，扫视时能快速认出是哪门课。
            // 和第一行文字对齐，不跟多行课程名的第一行错开
            Box(Modifier.padding(top = Tok.Space.xs).size(5.dp).background(courseColor, CircleShape))
            Spacer(Modifier.width(Tok.Space.xs))
            Text(
                task.courseName,
                style = Tok.TypeScale.micro,
                color = AppText.secondary(),
                // 用户要求课程名尽量完整：长到 3 行还没完才省略，避免把卡片撑得过高
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.height(Tok.Space.xxs))
        Text(
            task.title,
            style = Tok.TypeScale.callout,
            color = AppText.primary(),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(Tok.Space.xxs))
        Text(
            relativeToNow(deadline, now),
            style = Tok.TypeScale.micro,
            color = if (overdue) AppColor.danger() else AppText.tertiary(),
            // 精确到小时/分以后会比"还剩 3 天"长，窄卡上允许折两行
            maxLines = 2,
        )
    }
}

/** 类型标记。过期时不再强调类型，直接把"逾期"顶上去 —— 那一刻它更急 */
@Composable
private fun KindChip(isExam: Boolean, overdue: Boolean, accent: Color) {
    val text = when {
        overdue -> "逾期"
        isExam -> "考试"
        else -> "作业"
    }
    val color = if (overdue) AppColor.danger() else accent
    Box(
        Modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text,
            style = Tok.TypeScale.micro,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 已完成的一条。
 *
 * 不进时间轴：轴回答的是"接下来先做什么"，已交掉的东西放进去只会占位。
 * 只保留"哪门课、什么、什么状态"这三样，够用户回忆就够了。
 */
@Composable
internal fun LearnDoneRow(task: ChaoxingTask, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .pressableClick(onClick = onClick, pressedScale = 0.99f)
            .padding(vertical = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                task.courseName,
                style = Tok.TypeScale.caption,
                color = AppText.tertiary(),
            )
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(
                task.title,
                style = Tok.TypeScale.callout,
                color = AppText.secondary(),
            )
        }
        Spacer(Modifier.width(Tok.Space.sm))
        // 有分数就显示分数，没有才退回状态文案 ——
        // "已完成"人人都一样，分数才是用户点开这一栏想看的东西。
        if (task.score != null) {
            Text(
                "${task.score} 分",
                style = Tok.TypeScale.callout,
                fontWeight = FontWeight.SemiBold,
                color = if (task.score >= 60) AppColor.accent() else AppColor.danger(),
            )
        } else {
            Text(
                task.statusRaw,
                style = Tok.TypeScale.caption,
                color = AppText.tertiary(),
            )
        }
    }
}

/** 日期行文案。今天/明天用相对说法，其余给"几月几日 周几" */
private fun dayLabel(deadline: LocalDateTime?, now: LocalDateTime): String {
    if (deadline == null) return "无截止日期"
    val date = deadline.toLocalDate()
    val today = now.toLocalDate()
    return when (date) {
        today -> "今天"
        today.plusDays(1) -> "明天"
        else -> {
            // 三格并排以后日期行只有 ~110dp 宽，"11月13日 周五"刚好吃紧，
            // 再远的日子把星期省掉，宁可少一条信息也别折行
            val gap = ChronoUnit.DAYS.between(today, date)
            if (gap <= 3) "${date.monthValue}月${date.dayOfMonth}日 ${weekdayName(date.dayOfWeek)}"
            else "${date.monthValue}月${date.dayOfMonth}日"
        }
    }
}

/**
 * 轴上已经有精确时刻了，这里只补"还有多久"。
 *
 * 时刻是卡片的主数字，重复一遍"今天 08:00"是噪音；真正要的是相对量 ——
 * 还剩两天还是两小时，决定了现在要不要动手。
 */
private fun relativeToNow(deadline: LocalDateTime?, now: LocalDateTime): String {
    if (deadline == null) return "没有截止时间"
    val overdue = deadline.isBefore(now)
    val prefix = if (overdue) "已逾期" else "还剩"
    // 和倒计时卡用同一口径：按精确时刻算，并且把被取整掉的那一截写出来。
    // 只写"还剩 4 天"时，其实是 4 天 23 小时 —— 用户按日历数出来是 5 天。
    val total = if (overdue) {
        ChronoUnit.MINUTES.between(deadline, now)
    } else {
        ChronoUnit.MINUTES.between(now, deadline)
    }
    val m = total.coerceAtLeast(0)
    return when {
        m < 1 -> "$prefix 不到 1 分钟"
        m < 60 -> "$prefix $m 分钟"
        m < 60 * 24 -> {
            val h = m / 60
            val mm = m % 60
            if (mm > 0) "$prefix $h 小时 $mm 分" else "$prefix $h 小时"
        }
        else -> {
            val d = m / (60 * 24)
            val h = (m % (60 * 24)) / 60
            val mm = m % 60
            buildString {
                append(prefix).append(' ').append(d).append(" 天")
                if (h > 0) append(" $h 小时")
                if (mm > 0) append(" $mm 分")
            }
        }
    }
}

/**
 * 画一圈"现在"的涟漪。
 *
 * [progress] 0 → 1：半径从紧贴节点扩散到外圈，同时透明度归零。
 *
 * ## 为什么不用 linear 的半径
 *
 * 线性扩张的水波会像"被拉开"，不像"荡开"。半径用平方根曲线
 * （扩散面积随时间线性增长，这正是真实波纹的样子），
 * 透明度用三次曲线收尾 —— 中途保持住、末尾平滑归零，不会拖一条灰边。
 */
private fun DrawScope.drawRipple(
    progress: Float,
    centerX: Float,
    centerY: Float,
    accent: Color,
) {
    val p = progress.coerceIn(0f, 1f)
    // 半径只增不减：从节点边缘一路荡到外圈，绝不往回缩。
    // 用 sqrt 而不是线性 —— 真实波纹的面积随时间线性增长，
    // 线性半径会像"被谁拉开"，不像水圈自己荡开。
    val radius = 5.dp.toPx() + Tok.Space.md.toPx() * kotlin.math.sqrt(p)
    // 透明度前段保持、尾段平滑归零：真实水波是整圈一起淡下去，
    // 若一开始就线性减弱，涟漪看上去像没力气推开
    val alpha = 0.55f * (1f - p) * (1f - p) * (1f - p)
    if (alpha <= 0.01f) return
    drawCircle(
        color = accent.copy(alpha = alpha),
        radius = radius,
        center = Offset(centerX, centerY),
        // 扩散越远圆环越薄：水面张力会把波峰一点点拉平
        style = Stroke(width = Tok.Space.xxs.toPx() - 0.8.dp.toPx() * p),
    )
}

/**
 * 沿色相环插值，而不是把 RGB 三个通道各自拉向对方。
 *
 * 蓝和琥珀的 RGB 中间点是一团灰褐色：色相差被拉平，饱和度也跟着塌下去，
 * 轨道中段看起来就像没上色。色相走最短弧、饱和度和明度线性过渡，
 * 中间色始终饱和，两端才像同一条色谱上的邻居。
 */
private fun hueLerp(from: Color, to: Color, t: Float): Color {
    if (t <= 0f || from == to) return from
    if (t >= 1f) return to
    val a = FloatArray(3)
    val b = FloatArray(3)
    android.graphics.Color.colorToHSV(from.toArgb(), a)
    android.graphics.Color.colorToHSV(to.toArgb(), b)
    var dh = b[0] - a[0]
    // 色相是环形量：350° 到 10° 只该走 20°，不能倒着绕 340°
    if (dh > 180f) dh -= 360f
    if (dh < -180f) dh += 360f
    return Color.hsv(
        hue = (a[0] + dh * t + 360f) % 360f,
        saturation = a[1] + (b[1] - a[1]) * t,
        value = a[2] + (b[2] - a[2]) * t,
        alpha = from.alpha + (to.alpha - from.alpha) * t,
    )
}

/**
 * 轴上某个横坐标处的颜色。
 *
 * 相邻两个节点之间线性插值：游标走到两点正中间时，颜色也正好在两者之间。
 * 这样它越过一个节点，颜色是"过渡"过去的，不是"跳"过去的。
 */
private fun colorAlongAxis(
    x: Float,
    axisStart: Float,
    gapPx: Float,
    slotPx: Float,
    colors: List<Color>,
    fallback: Color,
): Color {
    if (colors.isEmpty()) return fallback
    if (colors.size == 1) return colors[0]
    // 节点 i 的横坐标 = axisStart - gapPx + i * slotPx + slotPx / 2
    val firstNode = axisStart - gapPx + slotPx / 2f
    val f = (x - firstNode) / slotPx
    val idx = kotlin.math.floor(f).toInt()
    val t = (f - idx).coerceIn(0f, 1f)
    val from = colors[idx.coerceIn(0, colors.lastIndex)]
    val to = colors[(idx + 1).coerceIn(0, colors.lastIndex)]
    return hueLerp(from, to, t)
}

/** "现在"标记的三个相位：涟漪、胶囊呼吸、轨道游标 */
private data class MarkerAnim(
    val ripple: Float = 0f,
    val breath: Float = 0f,
    val flow: Float = 0f,
    /**
     * 动画已经停下。
     *
     * 停机时要把涟漪和游标**从画面上撤掉**：否则页面静止后，
     * "现在"节点上会留着一圈半透明的圆环、轨道上留着一截光带，
     * 看起来像动画卡死在半路。节点和胶囊标签始终保留。
     */
    val idle: Boolean = false,
)

/**
 * 用一个帧循环驱动全部标记动画。
 *
 * ## 为什么不用 rememberInfiniteTransition
 *
 * 它一旦组合就永远在跑，**即使内容已经滚出屏幕**。三个动画各自持有
 * 一条无限时间线，也意味着三份无效化来源。这里合成一个循环：
 *
 * - `running == false` 时直接返回，一帧都不请求 —— 页面回到静止，
 *   和没有动画的页面一样省电；
 * - 三个相位都由同一个经过时间算出来，节奏天然对齐。
 */
@Composable
private fun rememberMarkerAnim(running: Boolean, restartKey: Int): State<MarkerAnim> {
    val state = remember { mutableStateOf(MarkerAnim()) }
    LaunchedEffect(running, restartKey) {
        if (!running) return@LaunchedEffect
        val start = android.os.SystemClock.elapsedRealtime()
        val breathPeriod = BREATH_DURATION_MS * 2
        while (true) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - start
            // 跑满一段就停：页面静止后不再请求任何帧
            if (elapsed > MARKER_ACTIVE_MS) {
                state.value = state.value.copy(idle = true)
                break
            }
            val ms = elapsed
            val breathPhase = (ms % breathPeriod).toFloat() / breathPeriod
            state.value = MarkerAnim(
                ripple = (ms % RIPPLE_DURATION_MS).toFloat() / RIPPLE_DURATION_MS,
                // 三角波：往返而不是跳回起点
                breath = if (breathPhase < 0.5f) breathPhase * 2f else (1f - breathPhase) * 2f,
                flow = (ms % FLOW_DURATION_MS).toFloat() / FLOW_DURATION_MS,
            )
            // 早期版本用 withFrameNanos 逐帧驱动、且没有上限：只要这个页面
            // 开着，手机就永远以 60fps 重绘 —— 发热、耗电，系统忙起来之后
            // 开始掉帧，用户感受到的就是"待久了特别卡"。
            //
            // 现在只跑 [MARKER_ACTIVE_MS] 一段，之后彻底静止；用户滑动时间轴
            // 或回到前台时会重新开始。
            kotlinx.coroutines.delay(ANIM_FRAME_MS)
        }
    }
    return state
}
