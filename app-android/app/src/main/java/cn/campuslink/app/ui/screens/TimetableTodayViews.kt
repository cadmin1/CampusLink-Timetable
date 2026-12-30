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
internal fun EmptyTimetable(onAdd: () -> Unit, onImport: () -> Unit) {
    val paletteNames = listOf("高等数学", "线性代数", "数据结构", "大学英语", "操作系统", "计算机网络")
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // 底部留出悬浮胶囊导航的高度，空态卡片里的按钮可以完整滚到胶囊上方
            .padding(start = Tok.Space.lg, end = Tok.Space.lg, top = Tok.Space.lg, bottom = 116.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        androidx.compose.material3.Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Tok.Space.md),
            shape = Tok.Radii.lgShape,
            color = AppColor.surface(),
            border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.55f)),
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
