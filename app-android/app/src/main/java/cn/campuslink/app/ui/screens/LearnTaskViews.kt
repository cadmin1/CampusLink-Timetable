package cn.campuslink.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.Tok
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val WEEKDAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日")
private val DEADLINE_FORMATS = listOf(
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"),
    DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"),
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
)

internal fun weekdayName(day: DayOfWeek): String = WEEKDAY_NAMES[day.value - 1]

/**
 * 解析学习通接口给的时间。
 *
 * 解析器自己产出的是 `yyyy-MM-ddTHH:mm`，但同一张表里混着历史数据
 * 和手工改过的值，带秒、带时区偏移甚至只用空格的都出现过 ——
 * 认不出就返回 null，由调用方降级成"无截止时间"，不要抛异常把整页打挂。
 */
internal fun parseDeadline(raw: String?): LocalDateTime? {
    val s = raw?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
    // 带偏移的时间只取它字面上的钟点，不往本机时区换算：
    // 学习通给的是"考试在当地几点开始"，换了时区反而对不上考场时间
    runCatching { OffsetDateTime.parse(s).toLocalDateTime() }.getOrNull()?.let { return it }
    DEADLINE_FORMATS.forEach { f ->
        runCatching { LocalDateTime.parse(s, f) }.getOrNull()?.let { return it }
    }
    return null
}

/**
 * 把截止时刻说成人话。
 *
 * 和 [humanizeUntil] 的分工：那个回答"还有多久上课"（分钟级），
 * 这个回答"哪天几点前要交"（天级）。作业的截止几乎总在某个整点，
 * 说"周X 23:59"比说"还有 47 小时"更容易对上心里的日历。
 */
internal fun humanizeDeadline(deadlineIso: String?, now: LocalDateTime): String {
    val deadline = parseDeadline(deadlineIso) ?: return "无截止时间"
    val hm = deadline.format(TIME_FORMAT)
    if (deadline.isBefore(now)) {
        val days = ChronoUnit.DAYS.between(deadline.toLocalDate(), now.toLocalDate())
        // 同一天内已过点：说"逾期 1 天"会把今天 8 点的作业说成昨天的事
        return if (days >= 1) {
            "已逾期 $days 天"
        } else {
            val hours = ChronoUnit.HOURS.between(deadline, now).coerceAtLeast(1)
            "已逾期 $hours 小时"
        }
    }
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), deadline.toLocalDate())
    return when {
        days == 0L -> "今天 $hm 截止"
        days == 1L -> "明天 $hm"
        days <= 7L -> "${weekdayName(deadline.dayOfWeek)} $hm"
        else -> "${deadline.format(DATE_FORMAT)} $hm"
    }
}

/**
 * 读取失败时的行内提示。
 *
 * 不占整屏：刷新失败时旧列表通常还在，整屏错误页会把还能用的数据一起藏掉。
 */
@Composable
internal fun LearnErrorBar(message: String, onRetry: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(AppColor.surface(), Tok.Radii.pillShape)
            .padding(start = Tok.Space.md, end = Tok.Space.xs, top = Tok.Space.xs, bottom = Tok.Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = AppColor.danger(),
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(Tok.Space.sm))
        Text(
            message,
            style = Tok.TypeScale.caption,
            color = AppColor.danger(),
            modifier = Modifier.weight(1f),
        )
        AppButton(text = "重试", onClick = onRetry, kind = AppButtonKind.Text)
    }
}


// ======================================================================
// 考试倒计时
// ======================================================================

/**
 * 距开考还有几天。
 *
 * 按**日期**相减而不是按小时：用户问"还有几天"时想的是日历上的格子，
 * 今晚 23:00 和明早 08:00 都算"明天开考"，说成 0 天会让人以为今天就考。
 */
internal fun daysUntil(examAtIso: String, now: LocalDateTime): Long {
    val exam = parseDeadline(examAtIso) ?: return Long.MIN_VALUE
    return ChronoUnit.DAYS.between(now.toLocalDate(), exam.toLocalDate())
}


