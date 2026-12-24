package cn.campuslink.app.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.campuslink.app.R
import cn.campuslink.app.data.timetable.PeriodSchedule
import cn.campuslink.app.notify.AudioHelper
import cn.campuslink.app.notify.NotificationHelper
import cn.campuslink.app.data.timetable.PeriodSchedules
import cn.campuslink.app.ui.theme.AppPageHeader
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.AppListRow
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.AppCard
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.data.timetable.PeriodTime
import cn.campuslink.app.ui.AppViewModel
import cn.campuslink.app.ui.accountDisplayName
import cn.campuslink.app.ui.AuthScreenMode
import cn.campuslink.app.ui.UiState
import cn.campuslink.app.ui.UserRole
import cn.campuslink.app.ui.theme.AppTextField
import cn.campuslink.app.ui.theme.AppDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.foundation.BorderStroke
import cn.campuslink.app.ui.theme.AppSectionTitle
import cn.campuslink.app.ui.theme.AppDivider
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OfflineBolt
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import cn.campuslink.app.ui.theme.PsyIconBadge
import cn.campuslink.app.ui.theme.AppCollapsingHeader
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.pressableClick
import cn.campuslink.app.ui.theme.AppSheet
import cn.campuslink.app.ui.theme.AppSheetTitle

/**
 * Android 13+ 的通知运行时权限。
 *
 * 故意用字符串而不是 `Manifest.permission.POST_NOTIFICATIONS`：
 * 后者是 API 33 才有的字段，minSdk 26 直接引用会触发 InlinedApi 警告。
 * 旧系统上请求一个不存在的权限名，系统会直接忽略，行为安全。
 */
private const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"


/**
 * 我的页。
 *
 * 承载三类设置：
 *  1. 在线/离线模式（**用户显式离线优先于网络恢复**）
 *  2. 上课提醒与自动静音
 *  3. 账号与认证状态
 */
@Composable
fun MineScreen(
    vm: AppViewModel,
    state: UiState,
    modifier: Modifier = Modifier,
    onOpenReminder: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
) {
    var scheduleDialogOpen by remember { mutableStateOf(false) }
    var scheduleEditorOpen by remember { mutableStateOf(false) }
    var editingSchedule by remember { mutableStateOf<PeriodSchedule?>(null) }

    Column(
        modifier
            .fillMaxSize()
            .background(AppColor.page()),
    ) {
        val scroll = rememberScrollState()
        AppCollapsingHeader(
            title = "我的",
            subtitle = when {
                state.role == UserRole.GUEST -> "离线可用 · 数据在本机"
                else -> accountDisplayName(state.account) ?: "已登录"
            },
            collapseFraction = (scroll.value / 140f).coerceIn(0f, 1f),
            actions = {
                if (!state.offlineManual && !state.busy && state.role != UserRole.GUEST) {
                    AppButton(text = "同步", onClick = { vm.syncNow() }, kind = AppButtonKind.Text)
                }
            },
        )

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = Tok.Space.page)
                .padding(bottom = Tok.Space.xxl),
        ) {
            // ---------- 身份 Hero 卡 ----------
            HeroIdentityCard(vm, state, onOpenAccount = onOpenAccount)

            Spacer(Modifier.height(Tok.Space.lg))

            // ---------- 快捷状态双卡：同步状态 + 本地模式 ----------
            Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.md)) {
                QuickStatTile(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.CloudSync,
                    tint = AppColor.accent(),
                    title = if (state.role == UserRole.GUEST) "未登录" else "${state.entries.count { it.syncState != "SYNCED" }} 项待同步",
                    subtitle = if (state.role == UserRole.GUEST) "登录后云端备份" else "共 ${state.entries.size} 门课程",
                    onClick = { if (state.role == UserRole.GUEST) vm.openAuth(AuthScreenMode.LOGIN) else vm.syncNow() },
                )
                QuickStatTile(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.NotificationsActive,
                    tint = if (state.reminderEnabled) AppColor.success() else AppText.tertiary(),
                    title = if (state.reminderEnabled) "提醒已开启" else "提醒未开启",
                    subtitle = if (state.reminderEnabled) "提前 ${state.reminderMinutes} 分钟" else "点这里去开启",
                    onClick = onOpenReminder,
                )
            }

            Spacer(Modifier.height(Tok.Space.xl))

            // ---------- 设置分组 ----------
            Text("学习设置", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = AppText.tertiary())
            Spacer(Modifier.height(Tok.Space.sm))
            Surface(
                Modifier.fillMaxWidth(),
                shape = Tok.Radii.lgShape,
                color = AppColor.surface(),
                border = BorderStroke(Tok.Size.hairline, AppColor.separator().copy(alpha = 0.4f)),
            ) {
                Column {
                    IconSettingsRow(
                        icon = Icons.Rounded.Schedule,
                        tint = AppColor.accent(),
                        title = "上课时间",
                        subtitle = state.schedule?.let { "${it.name} · 共 ${it.periods.size} 节" } ?: "未设置作息方案",
                        onClick = { scheduleDialogOpen = true },
                    )
                    Box(Modifier.fillMaxWidth().padding(start = 68.dp).height(1.dp).background(AppColor.separator().copy(alpha = 0.35f)))
                    IconSettingsRow(
                        icon = Icons.Rounded.Notifications,
                        tint = AppColor.success(),
                        title = "上课与作业提醒",
                        subtitle = when {
                            state.schedule == null -> "需先设置上课时间"
                            !state.reminderEnabled -> "当前关闭"
                            else -> "已开启 · 提前 ${state.reminderMinutes} 分钟"
                        },
                        onClick = onOpenReminder,
                    )
                }
            }

            Spacer(Modifier.height(Tok.Space.xl))

            Text("数据与隐私", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = AppText.tertiary())
            Spacer(Modifier.height(Tok.Space.sm))
            Surface(
                Modifier.fillMaxWidth(),
                shape = Tok.Radii.lgShape,
                color = AppColor.surface(),
                border = BorderStroke(Tok.Size.hairline, AppColor.separator().copy(alpha = 0.4f)),
            ) {
                Column {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(Tok.Space.lg),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PsyIconBadge(icon = Icons.Rounded.OfflineBolt, tint = AppColor.warning(), size = 40.dp)
                        Spacer(Modifier.width(Tok.Space.md))
                        Column(Modifier.weight(1f)) {
                            Text("本地离线模式", style = Tok.TypeScale.body.copy(fontWeight = FontWeight.SemiBold), color = AppText.primary())
                            Spacer(Modifier.height(Tok.Space.xxs))
                            Text("开启后完全停止联网，课表与刷题照常使用", style = Tok.TypeScale.caption, color = AppText.secondary())
                        }
                        Switch(checked = state.offlineManual, onCheckedChange = vm::setOfflineManual)
                    }
                }
            }

            Spacer(Modifier.height(Tok.Space.md))
            Text(
                "冲突条目不会自动覆盖，会单独标记由你决定保留哪一份。",
                style = Tok.TypeScale.caption,
                color = AppText.tertiary(),
                modifier = Modifier.padding(horizontal = Tok.Space.xs),
            )
        }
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
}

@Composable
private fun HeroIdentityCard(vm: AppViewModel, state: UiState, onOpenAccount: () -> Unit) {
    val isGuest = state.role == UserRole.GUEST
    val name = accountDisplayName(state.account)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(Tok.Radii.lgShape)
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    colors = listOf(AppColor.accent(), AppColor.accent().copy(alpha = 0.78f)),
                ),
            )
            .pressableClick(enabled = !isGuest, onClick = onOpenAccount, pressedScale = 0.98f)
            .padding(Tok.Space.xl),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(54.dp)
                    .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.2f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    (name ?: "校").take(1).uppercase(),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColor.onAccent(),
                )
            }
            Spacer(Modifier.width(Tok.Space.lg))
            Column(Modifier.weight(1f)) {
                Text(
                    name ?: "未登录",
                    style = Tok.TypeScale.title,
                    color = AppColor.onAccent(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Tok.Space.xs))
                Text(
                    if (isGuest) "登录账号可跨设备同步课表与题库" else "账号已同步 · 点击管理账号",
                    style = Tok.TypeScale.caption,
                    color = AppColor.onAccent().copy(alpha = 0.88f),
                )
                if (isGuest) {
                    Spacer(Modifier.height(Tok.Space.md))
                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                        Box(
                            Modifier
                                .heightIn(min = 36.dp)
                                .background(androidx.compose.ui.graphics.Color.White, Tok.Radii.mdShape)
                                .pressableClick(onClick = { vm.openAuth(AuthScreenMode.LOGIN) })
                                .padding(horizontal = 18.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("登录", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Bold), color = AppColor.accent())
                        }
                        Box(
                            Modifier
                                .heightIn(min = 36.dp)
                                .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f), Tok.Radii.mdShape)
                                .pressableClick(onClick = { vm.openAuth(AuthScreenMode.REGISTER) })
                                .padding(horizontal = 18.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("注册", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Bold), color = AppColor.onAccent())
                        }
                    }
                }
            }
            if (!isGuest) {
                Text("›", fontSize = 24.sp, color = AppColor.onAccent().copy(alpha = 0.8f))
            }
        }
    }
}

@Composable
private fun QuickStatTile(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.then(
            if (onClick != null) Modifier.pressableClick(onClick = onClick, pressedScale = 0.98f) else Modifier,
        ),
        shape = Tok.Radii.lgShape,
        color = AppColor.surface(),
        border = BorderStroke(Tok.Size.hairline, AppColor.separator().copy(alpha = 0.4f)),
    ) {
        Column(Modifier.padding(Tok.Space.lg)) {
            PsyIconBadge(icon = icon, tint = tint, size = 36.dp)
            Spacer(Modifier.height(Tok.Space.md))
            Text(title, style = Tok.TypeScale.headline.copy(fontSize = 15.sp), color = AppText.primary(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(subtitle, style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun IconSettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .pressableClick(onClick = onClick, pressedScale = 1f)
            .padding(Tok.Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PsyIconBadge(icon = icon, tint = tint, size = 40.dp)
        Spacer(Modifier.width(Tok.Space.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = Tok.TypeScale.body.copy(fontWeight = FontWeight.SemiBold), color = AppText.primary())
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(subtitle, style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = AppText.tertiary(),
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * 账号详情页（从「我的」身份卡 push 进来）。
 *
 * 三块内容：
 *  1. 头部：头像占位 + 账号名（`@` 前的用户名）+ 登录状态
 *  2. 账号组：登录账号（只读 —— 由注册时填的用户名生成，不支持修改）
 *  3. 底部：退出登录（全宽错误色 + 二次确认）
 *
 * **没有"修改昵称"**：显示名就是账号本身，改昵称的入口和存储
 * 一并去掉了。界面只显示用户名，注册时自动补全的邮箱域名不展示。
 *
 * 退出放最底下是刻意的：前面有整屏内容隔着，不可能误触；
 * 真要退出也会先弹确认，说明"课表仍保留在本机"。
 */
@Composable
fun AccountScreen(vm: AppViewModel, state: UiState, onBack: () -> Unit) {
    var confirmLogout by remember { mutableStateOf(false) }
    val displayName = accountDisplayName(state.account)

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColor.page()),
    ) {
        AppTopBar(title = "账号详情", onBack = onBack)

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tok.Space.page)
                .padding(bottom = Tok.Space.xl),
        ) {
            HeroIdentityCard(vm, state, onOpenAccount = {})

            Spacer(Modifier.height(Tok.Space.xl))
            Text("账号信息", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = AppText.tertiary())
            Spacer(Modifier.height(Tok.Space.sm))
            Surface(
                Modifier.fillMaxWidth(),
                shape = Tok.Radii.lgShape,
                color = AppColor.surface(),
                border = BorderStroke(Tok.Size.hairline, AppColor.separator().copy(alpha = 0.4f)),
            ) {
                Column {
                    IconSettingsRow(
                        icon = Icons.Rounded.CheckCircle,
                        tint = AppColor.accent(),
                        title = "用户名",
                        subtitle = displayName ?: "—",
                        onClick = {},
                    )
                }
            }
            Spacer(Modifier.height(Tok.Space.sm))
            Text(
                "用户名在注册时确定，不支持修改；退出登录不会清除本机已保存的课表与题库。",
                style = Tok.TypeScale.caption,
                color = AppText.tertiary(),
                modifier = Modifier.padding(horizontal = Tok.Space.xs),
            )

            Spacer(Modifier.height(Tok.Space.xxxl))
            AppButton(
                text = "退出登录",
                onClick = { confirmLogout = true },
                modifier = Modifier.fillMaxWidth(),
                kind = AppButtonKind.Danger,
            )
        }
    }

    // ---- 退出确认 ----
    if (confirmLogout) {
        AppDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录？") },
            text = { Text("退出后课表仍保留在本机，重新登录即可继续同步。") },
            confirmButton = {
                AppButton(
                    text = "退出登录",
                    kind = AppButtonKind.Danger,
                    onClick = {
                        confirmLogout = false
                        vm.logout()
                        onBack()
                    },
                )
            },
            dismissButton = {
                AppButton(text = "取消", onClick = { confirmLogout = false }, kind = AppButtonKind.Text)
            },
        )
    }
}

/**
 * 上课提醒。
 *
 * 这是课表 App 最该做的事 —— 课表本身不会叫人起床，
 * 提醒才会。所以默认开着，而不是藏起来等用户去发现。
 */
/**
 * 设置分组：一个标题 + 一块容器，组内是若干行。
 *
 * 这是「我的」页的骨架 —— 组把"同一类设置"框在一起，
 * 组与组之间靠留白分隔。比"六张卡片各描一圈边"清楚得多。
 */
@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        AppSectionTitle(title)
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Tok.Space.page),
            shape = Tok.Radii.lgShape,
            color = AppColor.surface(),
            border = androidx.compose.foundation.BorderStroke(
                Tok.Size.hairline,
                AppColor.separator(),
            ),
        ) {
            Column(content = content)
        }
    }
}

/** 设置行：标题 + 右侧当前值 + 箭头 */
@Composable
private fun SettingsRow(
    title: String,
    value: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    AppListRow(
        title = title,
        subtitle = value,
        trailing = {
            if (trailing != null) {
                trailing()
            } else if (onClick != null) {
                Text(
                    "›",
                    style = Tok.TypeScale.headline,
                    color = AppText.tertiary(),
                )
            }
        },
        onClick = onClick,
    )
}

/** 开关行：标题 + 说明 + 右侧开关 */
@Composable
private fun SwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tok.Space.row, vertical = Tok.Space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Tok.TypeScale.body, color = AppText.primary())
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(
                description,
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
            )
        }
        Spacer(Modifier.width(Tok.Space.md))
        Switch(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
    }
}
/**
 * 上课提醒二级页。
 *
 * 内容仍是原来的 [ReminderCard]（开关 / 提前量 / 静音 / 自检 / 测试通知），
 * 只是换了个容器 —— 加返回栏，从「我的」push 进来。
 */
@Composable
fun ReminderScreen(vm: AppViewModel, state: UiState, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        AppTopBar(title = "上课提醒", onBack = onBack)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tok.Space.page)
                .padding(bottom = Tok.Space.xl),
        ) {
            ReminderCard(vm, state)
        }
    }
}

@Composable
private fun ReminderCard(vm: AppViewModel, state: UiState) {
    val context = LocalContext.current
    // 通知权限要**在用户想开提醒时**才要，而不是一进 App 就弹 ——
    // 那时用户还不知道这个权限是干什么的，多半会点拒绝
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // 没给权限就不打开开关：开了也不会响，只会让用户以为已经设好了
        if (granted) vm.setReminderEnabled(true)
    }
    fun hasNotifyPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    AppCard(Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "上课提醒",
                        style = Tok.TypeScale.headline,
                        color = AppText.primary(),
                    )
                    Spacer(Modifier.height(Tok.Space.xxs))
                    Text(
                        if (state.schedule == null) {
                            "需要先设置上课时间才能算出几点提醒"
                        } else {
                            "每节课前提醒你该出发了"
                        },
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                    )
                }
                Switch(
                    checked = state.reminderEnabled,
                    enabled = state.schedule != null,
                    onCheckedChange = { want ->
                        when {
                            !want -> vm.setReminderEnabled(false)
                            hasNotifyPermission() -> vm.setReminderEnabled(true)
                            else -> permissionLauncher.launch(POST_NOTIFICATIONS)
                        }
                    },
                )
            }

            if (state.reminderEnabled && state.schedule != null) {
                Spacer(Modifier.height(Tok.Space.md))
                Text(
                    "提前多久提醒",
                    style = Tok.TypeScale.micro,
                    color = AppText.secondary(),
                )
                Spacer(Modifier.height(Tok.Space.xs))
                ChipRow(
                    options = listOf(5 to "5 分钟", 10 to "10 分钟", 15 to "15 分钟", 30 to "30 分钟"),
                    selected = state.reminderMinutes,
                    onSelect = vm::setReminderMinutes,
                )
                Spacer(Modifier.height(Tok.Space.md))

                // 上课前自动静音（移植自 WakeUp 课程表）。
                //
                // 课堂上响铃的手机是所有人的灾难，而"记得手动静音"这件事
                // 本身就会忘。**下课不自动恢复**：下课时间未必准（拖堂、
                // 提前走都常见），自动恢复会在不该响的时候响 ——
                // 所以由通知提示用户自己恢复。
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "上课前自动静音",
                            style = Tok.TypeScale.micro,
                            color = AppText.secondary(),
                        )
                        Text(
                            "上课前把手机调成振动；下课不自动恢复，提醒里会告诉你",
                            style = Tok.TypeScale.micro,
                            color = AppText.tertiary(),
                        )
                    }
                    Switch(
                        checked = state.muteOnClass,
                        onCheckedChange = { want ->
                            // 没给免打扰权限就先别打开：开关打开了但功能是哑的，
                            // 比不打开更让人困惑。直接把人送到系统设置页 ——
                            // 这个权限没法用运行时对话框要。
                            if (want && !AudioHelper.hasPolicyAccess(context)) {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.provider.Settings
                                                .ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS,
                                        ),
                                    )
                                }
                            } else {
                                vm.setMuteOnClass(want)
                            }
                        },
                    )
                }
                if (state.muteOnClass && !AudioHelper.hasPolicyAccess(context)) {
                    Spacer(Modifier.height(Tok.Space.xs))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "需要「免打扰」权限才能改铃声模式",
                            style = Tok.TypeScale.micro,
                            color = AppColor.danger(),
                            modifier = Modifier.weight(1f),
                        )
                        AppButton(
                            text = "去允许",
                            kind = AppButtonKind.Text,
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.provider.Settings
                                                .ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS,
                                        ),
                                    )
                                }
                            },
                        )
                    }
                }

                Spacer(Modifier.height(Tok.Space.sm))
                Text(
                    "提醒会在上课前弹出，即使 App 没打开也能收到。" +
                        "上课期间通知栏会显示当前课程和剩余时间。",
                    style = Tok.TypeScale.micro,
                    color = AppText.tertiary(),
                )
            }

            // 自检区。
            //
            // "没收到提醒"可能卡在好几个环节：系统没给通知权限、用户把通知总开关
            // 关了、渠道被单独关掉、精确闹钟没允许、App 被限制后台。
            // 让用户挨个去设置里翻太费劲 —— 直接摆出来，哪一步不对一目了然。
            Spacer(Modifier.height(Tok.Space.md))
            ReminderDiagnosis(context = context, reminderOn = state.reminderEnabled)

            Spacer(Modifier.height(Tok.Space.sm))
            AppButton(
                text = "发送测试通知",
                onClick = {
                    val ok = NotificationHelper.sendTestNotification(context)
                    android.widget.Toast.makeText(
                        context,
                        if (ok) "通知已投递；小米手机上还要看「悬浮通知/允许发声/通知过滤规则」" else "发送失败：通知权限没给",
                        android.widget.Toast.LENGTH_SHORT,
                    ).show()
                },
                modifier = Modifier.fillMaxWidth(),
                kind = AppButtonKind.Secondary,
            )

            // 静音开关打开了但实际没生效，是用户最难自己查出来的问题：
            // 界面上写着"已开启"，上课前照样响铃。这里让用户当场验证一次。
            if (state.muteOnClass) {
                Spacer(Modifier.height(Tok.Space.sm))
                AppButton(
                    text = "立即试一次静音",
                    kind = AppButtonKind.Secondary,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val before = AudioHelper.currentRingerMode(context)
                        val ok = AudioHelper.muteForClass(context)
                        val after = AudioHelper.currentRingerMode(context)
                        val msg = when {
                            !ok -> "没切成振动：请确认已授予「免打扰」权限"
                            before == after && after != android.media.AudioManager.RINGER_MODE_NORMAL ->
                                "手机本来就是静音/振动，不需要切换"
                            else -> "已切到振动（下课后记得手动恢复）"
                        }
                        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG)
                            .show()
                    },
                )
            }
        }
    }
}

/**
 * 提醒链路自检。
 *
 * 每一条都对应一个真实会拦住提醒的环节，不是装饰性状态展示。
 */
@Composable
private fun ReminderDiagnosis(context: android.content.Context, reminderOn: Boolean) {
    var tick by remember { mutableIntStateOf(0) }

    // 从系统设置回来后刷新一次：用户刚去开了权限，界面得跟上
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val diag = remember(tick, reminderOn) { NotificationHelper.diagnose(context) }

    Column {
        DiagRow("通知权限", diag.permissionGranted)
        DiagRow("通知总开关", diag.notificationsEnabled)
        DiagRow("提醒渠道", diag.channelEnabled)
        // 渠道存在但重要性不够时，"通知不会弹窗"就是这么来的 ——
        // 这一项和"渠道被关掉"是两回事，必须分开报
        DiagRow("弹窗（渠道重要性）", diag.channelImportanceHigh)
        // 手机整机静音时，任何 App 的通知都不会响。
        // 不单独列出来，用户会一直以为是本 App 的问题。
        val phoneSilent = AudioHelper.isPhoneSilent(context)
        DiagRow("手机未静音", !phoneSilent)
        if (phoneSilent) {
            Text(
                "手机现在是静音/振动模式，所有通知都不会响。按一下音量键调回铃声即可。",
                style = Tok.TypeScale.micro,
                color = AppColor.danger(),
            )
        }

        // MIUI / 澎湃 OS 有两个原生 Android 没有的应用级开关：
        // 「悬浮通知」（弹不弹横幅）和「允许发声」（响不响），**默认都关着**。
        // 渠道 importance 再高、权限再全，这两个不开就依然没声音、不弹窗 ——
        // 而且系统不给任何错误提示，用户根本查不出来。
        if (NotificationHelper.isMiui()) {
            Spacer(Modifier.height(Tok.Space.sm))
            Text(
                "小米/红米手机还有两个独立开关，默认是关的：",
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
            )
            Text(
                "「悬浮通知」决定弹不弹横幅，「允许发声」决定响不响；" +
                    "「通知过滤规则」要选「全部设为重要」，选「系统推荐」会把提醒折叠掉。",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
            )
            Spacer(Modifier.height(Tok.Space.xs))
            AppButton(
                text = "去设置：打开悬浮通知与发声",
                onClick = { NotificationHelper.openMiuiNotificationSettings(context) },
                modifier = Modifier.fillMaxWidth(),
                kind = AppButtonKind.Secondary,
            )
        }
        if (diag.channelEnabled && !diag.channelImportanceHigh) {
            Spacer(Modifier.height(Tok.Space.xs))
            AppButton(
                text = "去设置：把「上课提醒」调成重要",
                onClick = { NotificationHelper.openChannelSettings(context) },
                modifier = Modifier.fillMaxWidth(),
                kind = AppButtonKind.Secondary,
            )
            Text(
                "渠道重要性被调低后，通知只会进通知栏，不弹窗、不出声。",
                style = Tok.TypeScale.micro,
                color = AppColor.danger(),
            )
        }
        DiagRow("监控服务", diag.serviceRunning)
        if (diag.backgroundRestricted) DiagRow("后台限制", false)
        // 电池优化白名单单独列一项：被省电策略清理时服务会**无声无息**地死掉，
        // 用户完全看不出原因，所以必须显式告诉他
        DiagRow("后台运行（忽略电池优化）", diag.batteryOptimizedOk)
        DiagRow("App 内提醒开关", reminderOn)

        if (!diag.batteryOptimizedOk) {
            Spacer(Modifier.height(Tok.Space.xs))
            AppButton(
                text = "去设置：允许后台运行",
                onClick = { requestIgnoreBatteryOptimizations(context) },
                modifier = Modifier.fillMaxWidth(),
                kind = AppButtonKind.Secondary,
            )
            Text(
                "系统还没给本应用「忽略电池优化」。不放行的话，" +
                    "省电策略会在息屏后回收后台进程，提醒可能不再按时弹出。",
                style = Tok.TypeScale.micro,
                color = AppColor.danger(),
            )
        }

        // MIUI 系的「自启动管理」是另一套独立的开关：即使加了电池优化白名单，
        // MIUI 也会单独问一次自启动权限。系统里没有可靠的 Activity 能跳到它
        // 那一页（各版本路径不同，隐式 intent 会解析不到），所以只给文字提示。
        if (isXiaomiLike()) {
            Spacer(Modifier.height(Tok.Space.xs))
            Text(
                "小米 / 红米 / POCO 手机还需在系统设置的「应用设置 → 权限管理 → " +
                    "自启动管理」里把本应用设为允许，否则息屏后进程仍会被清掉。",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
            )
        }

        if (!diag.serviceRunning && reminderOn) {
            Spacer(Modifier.height(Tok.Space.xs))
            Text(
                "监控服务没在跑 —— 回到这个页面或重启应用会自动拉起它。" +
                    "若系统把它杀了，通常是电池策略限制（见下方提示）。",
                style = Tok.TypeScale.micro,
                color = AppText.tertiary(),
            )
        }

        if (diag.backgroundRestricted) {
            Spacer(Modifier.height(Tok.Space.xs))
            Text(
                "系统限制了本应用的后台运行，提醒可能不会按时弹出。" +
                    "在系统设置的「电池」里把本应用设为「不受限制」。",
                style = Tok.TypeScale.micro,
                color = AppColor.danger(),
            )
        }
    }
}

/**
 * 是否是小米系设备。
 *
 * MIUI / HyperOS 的后台限制比原生 Android 严得多：不光看电池优化白名单，
 * 还有一套独立的「自启动管理」。这里只用来决定要不要显示那行提示。
 */
private fun isXiaomiLike(): Boolean {
    val maker = Build.MANUFACTURER.lowercase()
    return maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco")
}

/**
 * 跳到「忽略电池优化」的授权页。
 *
 * ## 为什么要有回退
 *
 * `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 在部分系统上会抛
 * ActivityNotFoundException（有的 ROM 不给第三方 App 直跳这个页面）。
 * 这时退到 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`（那个列表页）
 * 至少让用户能自己找到入口。
 *
 * 两次都失败就什么都不做 —— 弹一个 Toast 告诉用户"打不开设置"，
 * 比让按钮点了没反应要好。
 */
private fun requestIgnoreBatteryOptimizations(context: android.content.Context) {
    val pkg = context.packageName
    val direct = android.content.Intent(
        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        android.net.Uri.parse("package:$pkg"),
    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    val fallback = android.content.Intent(
        android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)

    val ok = runCatching { context.startActivity(direct) }.isSuccess ||
        runCatching { context.startActivity(fallback) }.isSuccess
    if (!ok) {
        android.widget.Toast.makeText(
            context,
            "打不开系统设置，请手动到「设置 → 应用 → 本应用 → 省电策略」设为无限制",
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }
}

@Composable
private fun DiagRow(label: String, ok: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Tok.Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Cancel,
            contentDescription = null,
            tint = if (ok) AppColor.accent() else AppColor.danger(),
            modifier = Modifier.size(Tok.Space.lg),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = Tok.TypeScale.caption,
            color = AppText.secondary(),
            modifier = Modifier.weight(1f),
        )
        Text(
            if (ok) "正常" else "有问题",
            style = Tok.TypeScale.caption,
            color = if (ok) AppText.tertiary() else AppColor.danger(),
        )
    }
}
/**
 * 作息表选择。
 *
 * 内置方案之外还能**自己建一份**：各校区作息差十几分钟是常事，
 * 内置的覆盖不了所有人。自建的那份可以改、可以删，内置的不行 ——
 * 内置的是"逐条核对过的权威数据"，允许改反而会让同校的人看到不同时间。
 *
 * 后面接上同步之后，自建的还能分享给同校的人（[PeriodSchedule.authorName]
 * 就是为这个留的）。
 */
@Composable
fun SchedulePickerDialog(
    allSchedules: List<PeriodSchedule>,
    currentId: String?,
    onDismiss: () -> Unit,
    onPick: (String?) -> Unit,
    onCreate: () -> Unit,
    onEdit: (PeriodSchedule) -> Unit,
    onDelete: (String) -> Unit,
) {
    var confirmDelete by remember { mutableStateOf<PeriodSchedule?>(null) }

    // 底部弹层：这是一个"从列表里挑一个"的动作，弹层比居中弹窗更自然，
    // 而且列表可以长，弹层能拖、能滚。
    AppSheet(onDismiss = onDismiss) {
        AppSheetTitle(
            text = "上课时间",
            subtitle = "选一个和学校一致的，课表就会显示每节课的具体时间",
        )
        Column(Modifier.verticalScroll(rememberScrollState())) {

                ScheduleOption(
                    title = "不显示时间",
                    subtitle = "只显示第几节",
                    selected = currentId == null,
                    onClick = { onPick(null) },
                )

                allSchedules.forEach { sc ->
                    Spacer(Modifier.height(Tok.Space.sm))
                    ScheduleOption(
                        title = sc.name,
                        subtitle = sc.periods.take(5).joinToString(" · ") { it.start } + " …",
                        selected = sc.id == currentId,
                        badge = when {
                            sc.builtIn -> "内置"
                            sc.authorName != null -> "来自 ${sc.authorName}"
                            else -> "自建"
                        },
                        onClick = { onPick(sc.id) },
                        onEdit = if (sc.builtIn) null else { { onEdit(sc) } },
                        onDelete = if (sc.builtIn) null else { { confirmDelete = sc } },
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(Tok.Radii.mdShape)
                        .background(AppColor.accent().copy(alpha = 0.08f))
                        .clickable(onClick = onCreate)
                        .padding(horizontal = Tok.Space.md, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "＋ 新建作息表",
                        style = Tok.TypeScale.callout,
                        color = AppColor.accent(),
                        fontWeight = FontWeight.Medium,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "作息时间会用来显示每节课的上课与下课时间、算上课倒计时。" +
                        "填错了会让人迟到，所以内置方案是逐条核对录入的。",
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
        }
    }

    confirmDelete?.let { target ->
        AppDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("删除「${target.name}」？") },
            text = { Text("删除后如果它正被使用，课表会回到只显示第几节。") },
            confirmButton = {
                AppButton(
                    text = "删除",
                    kind = AppButtonKind.Danger,
                    onClick = {
                        onDelete(target.id)
                        confirmDelete = null
                    },
                )
            },
            dismissButton = {
                AppButton(text = "取消", onClick = { confirmDelete = null }, kind = AppButtonKind.Text)
            },
        )
    }
}

@Composable
private fun ScheduleOption(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    badge: String? = null,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(Tok.Radii.mdShape)
            .background(
                if (selected) {
                    AppColor.accent().copy(alpha = 0.1f)
                } else {
                    AppColor.inset().copy(alpha = 0.45f)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = Tok.Space.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = Tok.TypeScale.callout,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) {
                        AppColor.accent()
                    } else {
                        AppText.primary()
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                badge?.let {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .background(
                                AppText.secondary().copy(alpha = 0.1f),
                                Tok.Radii.smShape,
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            it,
                            style = Tok.TypeScale.micro,
                            color = AppText.secondary(),
                        )
                    }
                }
            }
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(
                subtitle,
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
            )
        }
        if (selected) {
            Icon(
                Icons.Rounded.Check,
                contentDescription = null,
                tint = AppColor.accent(),
                modifier = Modifier.size(20.dp),
            )
        }
        onEdit?.let {
            Text(
                "编辑",
                style = Tok.TypeScale.caption,
                color = AppColor.accent(),
                modifier = Modifier
                    .clickable(onClick = it)
                    .padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
            )
        }
        onDelete?.let {
            Text(
                "删除",
                style = Tok.TypeScale.caption,
                color = AppColor.danger(),
                modifier = Modifier
                    .clickable(onClick = it)
                    .padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
            )
        }
    }
}

/**
 * 新建 / 编辑作息表。
 *
 * 新建时**预填一份现成的**（默认之江学院的 13 节）而不是空白表格：
 * 各校作息大同小异，从一份接近的开始改，比让人敲 26 个时间点现实得多。
 */
@Composable
fun ScheduleEditorDialog(
    initial: PeriodSchedule?,
    onDismiss: () -> Unit,
    onSave: (name: String, periods: List<PeriodTime>) -> Unit,
) {
    val seed = remember(initial) {
        initial?.periods ?: PeriodSchedules.ZHIJIANG.periods
    }
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    // 用可变副本，逐行改时间
    var rows by remember(initial) {
        mutableStateOf(seed.map { it.index to (it.start to it.end) })
    }

    val badRows = rows.filterNot { (_, t) ->
        TimeFormat.isValid(t.first) && TimeFormat.isValid(t.second)
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建作息表" else "编辑作息表") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    placeholder = { Text("如：之江学院 2 号楼") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "已预填一份常见作息，按你们学校的改就行。时间写 8:25 或 08:25 都可以。",
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
                Spacer(Modifier.height(Tok.Space.md))

                rows.forEachIndexed { i, (index, times) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "第 $index 节",
                            style = Tok.TypeScale.caption,
                            modifier = Modifier.width(56.dp),
                        )
                        TimeField(
                            value = times.first,
                            onChange = { v ->
                                rows = rows.toMutableList().also {
                                    it[i] = index to (v to times.second)
                                }
                            },
                            invalid = !TimeFormat.isValid(times.first),
                        )
                        Text(
                            "—",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                        TimeField(
                            value = times.second,
                            onChange = { v ->
                                rows = rows.toMutableList().also {
                                    it[i] = index to (times.first to v)
                                }
                            },
                            invalid = !TimeFormat.isValid(times.second),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row {
                    Text(
                        "＋ 增加一节",
                        style = Tok.TypeScale.micro,
                        color = AppColor.accent(),
                        modifier = Modifier
                            .clickable {
                                val next = (rows.lastOrNull()?.first ?: 0) + 1
                                rows = rows + (next to ("8:00" to "8:45"))
                            }
                            .padding(Tok.Space.sm),
                    )
                    if (rows.size > 1) {
                        Text(
                            "− 删掉最后一节",
                            style = Tok.TypeScale.micro,
                            color = AppColor.danger(),
                            modifier = Modifier
                                .clickable { rows = rows.dropLast(1) }
                                .padding(Tok.Space.sm),
                        )
                    }
                }

                if (badRows.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "有 ${badRows.size} 个时间格式不对，需要写成 8:25 这样",
                        style = Tok.TypeScale.caption,
                        color = AppColor.danger(),
                    )
                }
            }
        },
        confirmButton = {
            AppButton(
                text = "保存",
                onClick = {
                    onSave(
                        name.trim(),
                        rows.map { (index, t) ->
                            PeriodTime(index, TimeFormat.normalize(t.first), TimeFormat.normalize(t.second))
                        },
                    )
                },
                enabled = name.isNotBlank() && badRows.isEmpty(),
            )
        },
        dismissButton = {
            AppButton(text = "取消", onClick = onDismiss, kind = AppButtonKind.Text)
        },
    )
}

@Composable
private fun TimeField(value: String, onChange: (String) -> Unit, invalid: Boolean) {
    AppTextField(
        value = value,
        onValueChange = { raw -> onChange(raw.filter { it.isDigit() || it == ':' }.take(5)) },
        singleLine = true,
        isError = invalid,
        textStyle = Tok.TypeScale.caption,
        modifier = Modifier.width(76.dp),
    )
}

/** 时间输入的校验与归一 */
object TimeFormat {
    /** 接受 `8:25` 与 `08:25` */
    fun isValid(raw: String): Boolean = parse(raw) != null

    /** 归一成 `8:25`（不补零，和内置作息表的写法一致） */
    fun normalize(raw: String): String = parse(raw)?.let { "${it.first}:${it.second.toString().padStart(2, '0')}" }
        ?: raw.trim()

    /** 解析 `8:25` / `08:25`。待办编辑器也用它校验时间输入 */
    fun parse(raw: String): Pair<Int, Int>? {
        val parts = raw.trim().split(':')
        if (parts.size != 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h to m
    }
}
