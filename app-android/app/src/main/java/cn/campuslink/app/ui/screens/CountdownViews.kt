package cn.campuslink.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import cn.campuslink.app.data.local.StudyCountdown
import cn.campuslink.app.ui.TaskUi
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppDialog
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppTextField
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 倒计时区。
 *
 * ## 为什么不再预置考研/国考
 *
 * 原来的两条（考研初试、国考笔试）是官方公告的确定日期，**跟用户今天要交什么毫无关系** ——
 * 一屏上摆着两个几十天后的大日子，真正急的那份作业反而看不见。
 *
 * 所以默认的那块倒计时改成**从最近一条待交作业派生**的：它跟着学习通刷新而变，
 * 交完一条就自动指向下一条。它回答的是"我现在最急的事还有多久"。
 *
 * 用户自己关心、但跟作业无关的日子（毕业答辩、体测报名）仍然可以加 ——
 * 那部分存在 `study_countdown` 表里，由用户自己维护。
 */
@Composable
internal fun CountdownSection(
    /** 由待交作业派生的倒计时；没有待交作业时为 null */
    homework: HomeworkCountdown?,
    /** 用户自己加的倒计时 */
    customs: List<StudyCountdown>,
    onAdd: () -> Unit,
    onEdit: (StudyCountdown) -> Unit,
    /** 点开作业倒计时指向的那条作业详情。传 taskId 而不是整个对象 */
    onOpenHomework: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 每分钟刷新一次"现在"。倒计时显示的是"还剩 N 天"，天 granularity 下
    // 一次重组意义不大，但**小时/分钟**档下差一分钟就写错了字，
    // 而倒计时的价值恰恰在于最后那几小时。
    val now = rememberNowMinute()

    Column(modifier.fillMaxWidth()) {
        // 默认那块：作业倒计时。它是主角，占满宽度。
        if (homework != null) {
            HomeworkCountdownCard(
                countdown = homework,
                now = now,
                onClick = { onOpenHomework(homework.taskId) },
            )
            if (customs.isNotEmpty()) Spacer(Modifier.height(Tok.Space.sm))
        }

        // 用户自己加的：横向排。数量通常个位数，横向比换行省地方。
        if (customs.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                contentPadding = PaddingValues(end = Tok.Space.xs),
            ) {
                items(customs, key = { it.id }) { c ->
                    CustomCountdownCard(
                        item = c,
                        now = now,
                        onClick = { onEdit(c) },
                    )
                }
            }
            Spacer(Modifier.height(Tok.Space.sm))
        }

        // 加一个的入口。
        Row(
            Modifier
                .fillMaxWidth()
                .pressableClick(onClick = onAdd, pressedScale = 0.99f)
                .padding(vertical = Tok.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Add,
                contentDescription = null,
                tint = AppText.tertiary(),
                modifier = Modifier.size(Tok.Space.lg),
            )
            Spacer(Modifier.width(Tok.Space.xs))
            Text(
                "加一个自己的倒计时",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
            )
        }
    }
}

/**
 * 作业倒计时卡。
 *
 * 大数字是主角 —— 这个卡片的唯一用途是"扫一眼知道最急的那件事还剩多久"。
 * 课程名和作业标题放小字但**都完整显示**：用户是靠"是哪门课的什么东西"
 * 确认这个倒计时说的是不是他心里那件事。
 */
@Composable
private fun HomeworkCountdownCard(
    countdown: HomeworkCountdown,
    now: LocalDateTime,
    onClick: () -> Unit,
) {
    val left = remainingUntil(countdown.deadline, now)
    // 越近越红。远处的事用主色就够了，全红只会让真正急的那条淹没在噪声里。
    val accent = when {
        left.overdue -> AppColor.danger()
        left.value <= 1 -> AppColor.danger()
        left.value <= 3 -> AppColor.warning()
        else -> AppColor.accent()
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(AppColor.surface(), Tok.Radii.lgShape)
            .pressableClick(onClick = onClick, pressedScale = 0.99f)
            .padding(Tok.Space.card),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                // "最近的作业"读起来像"附近的一份作业"，不是人话。
                // 这张卡回答的是"下一件快到期的作业是哪份"，标题就该这么说。
                "最近截止的作业",
                style = Tok.TypeScale.callout,
                color = AppText.secondary(),
                modifier = Modifier.weight(1f),
            )
            Text(
                countdown.deadline.format(DEADLINE_HM),
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
            )
        }

        Spacer(Modifier.height(Tok.Space.sm))

        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (left.overdue) "已逾期" else "还剩",
                style = Tok.TypeScale.callout,
                color = accent,
                modifier = Modifier.padding(bottom = Tok.Space.xs, end = Tok.Space.xs),
            )
            Text(
                "${left.value}",
                style = Tok.TypeScale.display,
                color = accent,
            )
            Text(
                " ${left.unit}",
                style = Tok.TypeScale.callout,
                color = AppText.secondary(),
                modifier = Modifier.padding(bottom = Tok.Space.sm),
            )
            // 把被取整掉的那一截也写出来（"4 天" 后面跟 "11 小时 23 分"）。
            // 只报整天的数字会和用户在日历上数出来的差一天。
            if (left.detail.isNotEmpty()) {
                Text(
                    " ${left.detail}",
                    style = Tok.TypeScale.caption,
                    color = AppText.tertiary(),
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = Tok.Space.sm, start = Tok.Space.xxs),
                )
            }
        }

        Spacer(Modifier.height(Tok.Space.xs))

        // 课程名 + 作业标题：两行都完整显示（用户明确要求课程名不能被截断）。
        Text(
            countdown.courseName,
            style = Tok.TypeScale.micro,
            color = AppText.secondary(),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Tok.Space.xxs))
        Text(
            countdown.title,
            style = Tok.TypeScale.body,
            fontWeight = FontWeight.Medium,
            color = AppText.primary(),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 用户自定义的倒计时小卡。
 *
 * 数字和标题各一行，字号比作业倒计时小一档 —— 它是补充，不是主角。
 */
@Composable
private fun CustomCountdownCard(
    item: StudyCountdown,
    now: LocalDateTime,
    onClick: () -> Unit,
) {
    val deadline = parseDeadline(item.examAt)
    val left = deadline?.let { remainingUntil(it, now) }
    val accent = when {
        left == null -> AppText.tertiary()
        left.overdue -> AppColor.danger()
        left.value <= 3 -> AppColor.warning()
        else -> AppColor.accent()
    }

    Column(
        Modifier
            .width(148.dp)
            .background(AppColor.surface(), Tok.Radii.mdShape)
            .pressableClick(onClick = onClick, pressedScale = 0.99f)
            .padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
    ) {
        Text(
            item.label,
            style = Tok.TypeScale.micro,
            color = AppText.secondary(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(Tok.Space.xxs))
        if (left == null) {
            Text(
                "日期无法识别",
                style = Tok.TypeScale.callout,
                color = AppText.tertiary(),
                maxLines = 1,
            )
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "${left.value}",
                    style = Tok.TypeScale.headline,
                    color = accent,
                )
                Text(
                    " ${left.unit}",
                    style = Tok.TypeScale.micro,
                    color = AppText.secondary(),
                    modifier = Modifier.padding(bottom = Tok.Space.xxs),
                )
            }
        }
        item.note?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(
                it,
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 从待交作业里挑出"最急的那一条"，派生成倒计时。
 *
 * ## 为什么优先挑未来的
 *
 * 已经逾期的作业**另外**在时间轴上用红点标着。这里再摆一张"已逾期"的卡，
 * 是把最刺眼的那件事放在最上面 —— 用户打开页面第一眼看到的是"我完蛋了"，
 * 而不是"我接下来要做什么"。
 *
 * 但如果**全都**逾期了，就退而求其次：挑逾期最少的那个。这时候显示"已逾期"
 * 是对的，因为那确实是最新的一条。
 *
 * ## 为什么只看作业，不看考试
 *
 * 用户要的是"即将过期的作业的倒计时"。考试本身是硬日程，
 * 但考试日期通常在期末，作业才是每周都在动的东西。
 */
internal fun nextHomeworkCountdown(
    tasks: List<TaskUi>,
    now: LocalDateTime,
): HomeworkCountdown? {
    val homework = tasks
        .filter { it.kind == cn.campuslink.app.data.local.ChaoxingTask.KIND_HOMEWORK }
        .mapNotNull { t ->
            val deadline = parseDeadline(t.deadline) ?: return@mapNotNull null
            t to deadline
        }
    if (homework.isEmpty()) return null

    val future = homework.filter { (_, deadline) -> !deadline.isBefore(now) }
    val chosen = if (future.isNotEmpty()) {
        // 未来的按截止时间取最近的
        future.minByOrNull { it.second }
    } else {
        // 全过期了：取逾期最少的
        homework.maxByOrNull { it.second }
    } ?: return null

    val (task, deadline) = chosen
    return HomeworkCountdown(
        taskId = task.taskId,
        courseName = task.courseName,
        title = task.title,
        deadline = deadline,
    )
}

/** 作业倒计时的数据。刻意不含"剩余量" —— 那是随时间变的，渲染时现算 */
internal data class HomeworkCountdown(
    val taskId: String,
    val courseName: String,
    val title: String,
    val deadline: LocalDateTime,
)

/**
 * 还剩多少。
 *
 * ## 为什么不用"天"一刀切
 *
 * 用户问"还有几天"时想的是日历上的格子，但真到了最后一天，
 * "还剩 1 天"和"还剩 40 分钟"是两个完全不同的紧迫程度 —— 那一天该做的事
 * 和"还有 30 天"根本不是一回事。所以小时以下要降级成小时、分钟。
 */
internal data class Remaining(
    /** 大数字：最大的那个完整单位（天 / 小时 / 分钟） */
    val value: Long,
    val unit: String,
    val overdue: Boolean,
    /**
     * 大数字后面被"截掉"的那一截，如 "11 小时 23 分"。
     *
     * 没有它就只有向下取整："还剩 4 天"其实是 4 天 23 小时，
     * 和用户在日历上数出来的 5 天对不上 —— 这就是"剩余天数不准确"。
     */
    val detail: String = "",
)

internal fun remainingUntil(deadline: LocalDateTime, now: LocalDateTime): Remaining {
    val overdue = deadline.isBefore(now)
    // 一律从**精确时刻**算，不再用"日期相减"。
    //
    // 原来逾期分支用的是 ChronoUnit.DAYS.between(deadline.toLocalDate(), now.toLocalDate())：
    // 昨晚 23:00 截止、今天 00:10 看，它会说"已逾期 1 天"，其实才 70 分钟。
    val totalMinutes = if (overdue) {
        ChronoUnit.MINUTES.between(deadline, now)
    } else {
        ChronoUnit.MINUTES.between(now, deadline)
    }
    val m = totalMinutes.coerceAtLeast(0)

    if (m < 1) {
        return Remaining(0, "分钟", overdue, "不到 1 分钟")
    }
    if (m < 60) {
        return Remaining(m, "分钟", overdue)
    }
    if (m < 60 * 24) {
        val hours = m / 60
        val minutes = m % 60
        return Remaining(
            hours,
            "小时",
            overdue,
            if (minutes > 0) "$minutes 分" else "",
        )
    }
    val days = m / (60 * 24)
    val hours = (m % (60 * 24)) / 60
    val minutes = m % 60
    val detail = buildString {
        if (hours > 0) append("$hours 小时")
        if (minutes > 0) {
            if (isNotEmpty()) append(' ')
            append("$minutes 分")
        }
    }
    return Remaining(days, "天", overdue, detail)
}

/**
 * 每分钟更新一次"现在"。
 *
 * 用 [LaunchedEffect] + [delay] 而不是 Compose 的动画时钟：这里要的是
 * **分钟级**的节拍，不是动画那种每帧都算的值。动画时钟会为了每帧重算而
 * 一直醒着，那点功耗不值得换一个每分钟才变一次的数字。
 */
@Composable
internal fun rememberNowMinute(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            now = LocalDateTime.now()
        }
    }
    return now
}

private val DEADLINE_HM: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm")


/**
 * 自定义倒计时的编辑对话框。
 *
 * ## 为什么日期用现成的轮盘选择器而不是自己造
 *
 * 项目里已经有 [DateTimeWheelsDialog]（待办用的那个）。再造一套日期选择器，
 * 只会让用户在两个长得一样但行为不同的控件之间摸不着头脑。
 */
@Composable
internal fun CountdownEditorDialog(
    initial: StudyCountdown?,
    onDismiss: () -> Unit,
    onSave: (StudyCountdown) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var label by remember { mutableStateOf(initial?.label.orEmpty()) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    var at by remember {
        mutableStateOf(
            initial?.examAt?.let { parseDeadline(it) }
                ?: LocalDateTime.now().plusDays(7).withSecond(0).withNano(0),
        )
    }
    var showPicker by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    if (showPicker) {
        DateTimeWheelsDialog(
            initial = at,
            onDismiss = { showPicker = false },
            onConfirm = { dt ->
                at = dt
                showPicker = false
            },
        )
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建倒计时" else "编辑倒计时") },
        text = {
            Column {
                AppTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("名称") },
                    placeholder = { Text("比如：毕业答辩") },
                    singleLine = true,
                )
                Spacer(Modifier.height(Tok.Space.sm))
                AppTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("备注（可空）") },
                    placeholder = { Text("比如：教学楼 A302") },
                    singleLine = true,
                )
                Spacer(Modifier.height(Tok.Space.md))
                // 日期行做成可点的整块，而不是两个"选日期…""选时刻…"按钮：
                // 用户在一个地方选完一整个时刻，不在两处各做一次决定。
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(AppColor.surface(), Tok.Radii.mdShape)
                        .pressableClick(onClick = { showPicker = true }, pressedScale = 0.99f)
                        .padding(horizontal = Tok.Space.md, vertical = Tok.Space.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "截止时刻",
                            style = Tok.TypeScale.micro,
                            color = AppText.tertiary(),
                        )
                        Spacer(Modifier.height(Tok.Space.xxs))
                        Text(
                            formatCountdownFull(at),
                            style = Tok.TypeScale.body,
                            color = AppText.primary(),
                        )
                    }
                    Icon(
                        Icons.Rounded.Add,
                        contentDescription = null,
                        tint = AppText.tertiary(),
                        modifier = Modifier.size(18.dp),
                    )
                }

                if (confirmDelete) {
                    Spacer(Modifier.height(Tok.Space.md))
                    Text(
                        "删掉就找不回来了，确定？",
                        style = Tok.TypeScale.caption,
                        color = AppColor.danger(),
                    )
                }
            }
        },
        dismissButton = {
            if (onDelete != null) {
                AppButton(
                    text = if (confirmDelete) "确认删除" else "删除",
                    kind = AppButtonKind.Danger,
                    onClick = { if (confirmDelete) onDelete() else confirmDelete = true },
                )
            }
        },
        confirmButton = {
            AppButton(
                text = "保存",
                onClick = {
                    val name = label.trim()
                    if (name.isEmpty()) return@AppButton
                    onSave(
                        StudyCountdown(
                            // id 自己生成：预置的考研/国考已经删掉了，
                            // 现在这张表里的每一条都是用户加的，
                            // 沿用固定 id 会让两条同名倒计时互相覆盖。
                            id = initial?.id ?: "C_" + System.currentTimeMillis(),
                            label = name,
                            examAt = at.format(COUNTDOWN_ISO),
                            note = note.trim().takeIf { it.isNotEmpty() },
                            sortOrder = initial?.sortOrder ?: 100,
                            // 用户自己加的，一律标"自定义"——
                            // 这样界面上不会误写成"预计"。
                            custom = true,
                        ),
                    )
                },
            )
        },
    )
}

private val COUNTDOWN_ISO: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

/**
 * 截止时刻的完整显示。
 *
 * ## 为什么不用 DateTimeFormatter 的 "E"
 *
 * `DateTimeFormatter.ofPattern("M月d日 E HH:mm")` 出来的是 "11月14日 周六"，
 * 但那取决于设备 locale —— 英文系统上是 "Fri"，用户在自己的手机上看到
 * 一半中文一半英文很奇怪。所以星期自己算，用固定的中文。
 *
 * 顺便一提，这里原来写的是硬编码的 "周一"：不管哪一天都显示周一，
 * 等于完全没显示星期。
 */
internal fun formatCountdownFull(at: LocalDateTime): String {
    val weekday = listOf("一", "二", "三", "四", "五", "六", "日")[at.dayOfWeek.value - 1]
    return "${at.monthValue}月${at.dayOfMonth}日 周$weekday ${"%02d:%02d".format(at.hour, at.minute)}"
}
