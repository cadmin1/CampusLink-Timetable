package cn.campuslink.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.campuslink.app.CampusLinkApp
import cn.campuslink.app.data.local.QuizAnswer
import cn.campuslink.app.data.local.QuizBank
import cn.campuslink.app.data.local.QuizQuestion
import cn.campuslink.app.data.local.QuizSession
import cn.campuslink.app.data.local.QuizShare
import cn.campuslink.app.data.quiz.JudgeResult
import cn.campuslink.app.data.quiz.PublicBankInfo
import cn.campuslink.app.data.quiz.QuizCodec
import cn.campuslink.app.data.quiz.QuizImport
import cn.campuslink.app.data.quiz.QuizOption
import cn.campuslink.app.data.quiz.QuizQuestionModel
import cn.campuslink.app.data.quiz.QuizRepository
import cn.campuslink.app.data.quiz.QuizSampleTemplates
import cn.campuslink.app.data.quiz.quizTypeLabel
import cn.campuslink.app.data.quiz.toModel
import cn.campuslink.app.ui.QuizImportStage
import cn.campuslink.app.ui.PublicBankPreview
import cn.campuslink.app.ui.QuizViewModel
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.AppCallout
import cn.campuslink.app.ui.theme.AppCard
import cn.campuslink.app.ui.theme.AppChip
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppField
import cn.campuslink.app.ui.theme.AppIconButton
import cn.campuslink.app.ui.theme.AppPageHeader
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.CalloutKind
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick
import kotlinx.coroutines.launch
import java.util.UUID

/** 刷题首页：紧凑布局 — 统计条 + 错题本/公共题库/格式示例 + 我的题库 + 分享码导入 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuizHomeScreen(
    vm: QuizViewModel,
    modifier: Modifier = Modifier,
    onOpenBank: (String) -> Unit,
    onOpenImport: (String) -> Unit,
    onOpenWrongBook: () -> Unit,
    onOpenPublicBanks: () -> Unit,
    onOpenStudy: (String) -> Unit,
    onResumePractice: () -> Unit,
    onStartPractice: (String, String) -> Unit,
    onOpenChaoxingGenerate: () -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var createDialog by remember { mutableStateOf(false) }
    var shareDialog by remember { mutableStateOf(false) }
    var renameBank by remember { mutableStateOf<QuizBank?>(null) }
    var deleteBank by remember { mutableStateOf<QuizBank?>(null) }
    var resetBank by remember { mutableStateOf<QuizBank?>(null) }
    var showFormatDialog by remember { mutableStateOf(false) }
    var bankCourseFilter by remember { mutableStateOf("") }
    // 我的题库按绑定课程分组（学习通生成的题库已自动绑定来源课程）
    val bankCourseGroups = remember(state.banks) {
        state.banks
            .groupBy { it.boundCourseName?.takeIf { c -> c.isNotBlank() } ?: "未绑定课程" }
            .toList()
    }
    val visibleBankGroups = remember(bankCourseGroups, bankCourseFilter) {
        if (bankCourseFilter.isBlank()) bankCourseGroups else bankCourseGroups.filter { it.first == bankCourseFilter }
    }

    Column(modifier.fillMaxSize().background(AppColor.page())) {
        AppPageHeader(
            title = "刷题",
            subtitle = if (state.loggedIn) "已登录 · 云端同步" else "未登录 · 数据仅在本机",
            actions = {
                if (state.loggedIn) {
                    AppButton(
                        text = if (state.busy) "同步中…" else "同步",
                        onClick = { vm.syncNow() },
                        kind = AppButtonKind.Text,
                        enabled = !state.busy,
                    )
                }
            },
        )

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tok.Space.page)
                .padding(bottom = Tok.Space.xxl),
        ) {
            // 今日统计：一条紧凑卡片，三列均分
            AppCard(contentPadding = Tok.Space.sm) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    CompactStat(Modifier.weight(1f), "今日已刷", "${state.todayAnswered}", AppColor.accent())
                    CompactStat(
                        Modifier.weight(1f),
                        "今日正确率",
                        if (state.todayAnswered == 0) "—" else "${state.todayCorrect * 100 / state.todayAnswered}%",
                        AppColor.success(),
                    )
                    CompactStat(Modifier.weight(1f), "待复习错题", "${state.wrongItems.size}", AppColor.warning())
                }
            }

            Spacer(Modifier.height(Tok.Space.sm))

            if (state.resumablePractice) {
                AppCard(
                    Modifier.fillMaxWidth().pressableClick(onClick = onResumePractice),
                    contentPadding = Tok.Space.sm,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = AppColor.accent(),
                            modifier = Modifier.width(16.dp),
                        )
                        Spacer(Modifier.width(Tok.Space.xs))
                        Column(Modifier.weight(1f)) {
                            Text("继续上次练习", style = Tok.TypeScale.caption, color = AppText.primary(), fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("中途退出的刷题会保留进度", style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 1)
                        }
                        Text("继续 ›", style = Tok.TypeScale.caption, color = AppColor.accent())
                    }
                }
                Spacer(Modifier.height(Tok.Space.sm))
            }

            // 快捷入口：错题本 + 公共题库 + 格式示例（三列紧凑行，整卡可点）
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
            ) {
                AppCard(
                    Modifier.weight(1f).pressableClick(onClick = onOpenWrongBook),
                    contentPadding = Tok.Space.sm,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Cancel,
                            contentDescription = null,
                            tint = AppColor.warning(),
                            modifier = Modifier.width(16.dp),
                        )
                        Spacer(Modifier.width(Tok.Space.xs))
                        Column(Modifier.weight(1f)) {
                            Text("错题本", style = Tok.TypeScale.caption, color = AppText.primary(), fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(
                                if (state.wrongItems.isEmpty()) "暂无" else "${state.wrongItems.size} 题",
                                style = Tok.TypeScale.caption,
                                color = AppText.secondary(),
                                maxLines = 1,
                            )
                        }
                    }
                }
                AppCard(
                    Modifier.weight(1f).pressableClick(onClick = onOpenPublicBanks),
                    contentPadding = Tok.Space.sm,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Star,
                            contentDescription = null,
                            tint = AppColor.success(),
                            modifier = Modifier.width(16.dp),
                        )
                        Spacer(Modifier.width(Tok.Space.xs))
                        Column(Modifier.weight(1f)) {
                            Text("公共题库", style = Tok.TypeScale.caption, color = AppText.primary(), fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("云端搜索", style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 1)
                        }
                    }
                }
                AppCard(
                    Modifier.weight(1f).pressableClick(onClick = { onOpenStudy("") }),
                    contentPadding = Tok.Space.sm,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = AppColor.success(),
                            modifier = Modifier.width(16.dp),
                        )
                        Spacer(Modifier.width(Tok.Space.xs))
                        Column(Modifier.weight(1f)) {
                            Text("学习模式", style = Tok.TypeScale.caption, color = AppText.primary(), fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("答案速览", style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 1)
                        }
                    }
                }
                AppCard(
                    Modifier.weight(1f).pressableClick(onClick = { showFormatDialog = true }),
                    contentPadding = Tok.Space.sm,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = AppColor.accent(),
                            modifier = Modifier.width(16.dp),
                        )
                        Spacer(Modifier.width(Tok.Space.xs))
                        Column(Modifier.weight(1f)) {
                            Text("格式示例", style = Tok.TypeScale.caption, color = AppText.primary(), fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("模板", style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 1)
                        }
                    }
                }
            }

            // 学习通自动生成：从作业/考试抓题，本地生成题库，支持增量同步
            Spacer(Modifier.height(Tok.Space.sm))
            AppCard(
                Modifier.fillMaxWidth().pressableClick(onClick = onOpenChaoxingGenerate),
                contentPadding = Tok.Space.sm,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Edit,
                        contentDescription = null,
                        tint = AppColor.accent(),
                        modifier = Modifier.width(16.dp),
                    )
                    Spacer(Modifier.width(Tok.Space.xs))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "从学习通作业/考试生成题库",
                            style = Tok.TypeScale.caption,
                            color = AppText.primary(),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        Text(
                            "本地抓取 · 不依赖云端 · 重复同步不重复加题",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                            maxLines = 1,
                        )
                    }
                    Text("去生成 ›", style = Tok.TypeScale.caption, color = AppColor.accent())
                }
            }

            // 我的题库
            SectionHeader(
                title = "我的题库",
                action = {
                    AppChip("+ 新建题库", onClick = { createDialog = true })
                },
            )

            if (state.banks.isEmpty()) {
                AppCallout(
                    title = "还没有题库",
                    text = "点「新建题库」手动建题，或新建后导入 CSV / XLSX / PDF / DOCX 题库文件。",
                    kind = CalloutKind.Info,
                )
            } else {
                // 按绑定课程筛选：学习通自动生成题库按课程归档，便于查找
                if (bankCourseGroups.size > 1) {
                    Spacer(Modifier.height(Tok.Space.xs))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                        verticalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                    ) {
                        AppChip(
                            text = "全部课程（${state.banks.size}）",
                            selected = bankCourseFilter.isBlank(),
                            onClick = { bankCourseFilter = "" },
                        )
                        bankCourseGroups.forEach { (course, list) ->
                            AppChip(
                                text = "$course（${list.size}）",
                                selected = bankCourseFilter == course,
                                onClick = { bankCourseFilter = course },
                            )
                        }
                    }
                    Spacer(Modifier.height(Tok.Space.sm))
                }
                visibleBankGroups.forEach { (course, banks) ->
                    if (bankCourseGroups.size > 1) {
                        Text(
                            course,
                            style = Tok.TypeScale.callout,
                            color = AppText.primary(),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(Tok.Space.xs))
                    }
                    banks.forEach { bank ->
                        MyBankCard(
                            bank = bank,
                            count = state.questionCounts[bank.bankId] ?: 0,
                            progress = state.practiceProgress[bank.bankId],
                            onStart = { onStartPractice(bank.bankId, QuizSession.MODE_SEQUENTIAL) },
                            onStudy = { onOpenStudy(bank.bankId) },
                            onRandom = { onStartPractice(bank.bankId, QuizSession.MODE_RANDOM) },
                            onImport = { onOpenImport(bank.bankId) },
                            onShare = {
                                vm.shareBank(bank.bankId)
                                shareDialog = true
                            },
                            onPublish = { vm.publishBank(bank.bankId) },
                            onUnpublish = { vm.unpublishBank(bank.bankId) },
                            onResetProgress = { resetBank = bank },
                            onDelete = { deleteBank = bank },
                            onView = { onOpenBank(bank.bankId) },
                            onRename = { renameBank = bank },
                            onRegenerate = {
                                // 同步更新也在生成页展示进度与结果，避免点完没有任何反馈
                                vm.regenerateBank(bank)
                                onOpenChaoxingGenerate()
                            },
                            onBindCourse = { newCourse ->
                                vm.bindBankCourse(bank, newCourse)
                                if (bankCourseFilter.isNotBlank() && bankCourseFilter != (newCourse ?: "未绑定课程")) {
                                    bankCourseFilter = ""
                                }
                            },
                            courseOptions = state.courseOptions,
                        )
                    }
                    Spacer(Modifier.height(Tok.Space.sm))
                }
            }

            // 分享码导入：一行输入 + 按钮
            SectionHeader("导入别人分享的题库")
            AppCard(contentPadding = Tok.Space.sm) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                ) {
                    AppField(
                        value = state.shareCode,
                        onValueChange = vm::setShareCode,
                        label = "分享码",
                        placeholder = "8 位分享码",
                        modifier = Modifier.weight(1f),
                    )
                    AppButton(
                        text = "导入副本",
                        onClick = { vm.importByShareCode() },
                        enabled = !state.busy && state.shareCode.isNotBlank(),
                        kind = AppButtonKind.Secondary,
                    )
                }
                state.shareSuccess?.let {
                    Spacer(Modifier.height(Tok.Space.xs))
                    AppCallout(text = it, kind = CalloutKind.Success)
                }
                state.shareError?.let {
                    Spacer(Modifier.height(Tok.Space.xs))
                    AppCallout(text = it, kind = CalloutKind.Error)
                }
            }

            // 通过分享码导入的题库已并入「我的题库」，不再单独分区
        }
    }

    if (createDialog) {
        CreateBankDialog(
            courseOptions = state.courseOptions,
            onDismiss = { createDialog = false },
            onConfirm = { name, desc, course ->
                vm.createBank(name, desc, course)
                createDialog = false
            },
        )
    }
    renameBank?.let { bank ->
        CreateBankDialog(
            initialName = bank.name,
            initialDesc = bank.description.orEmpty(),
            initialCourse = bank.boundCourseName.orEmpty(),
            courseOptions = state.courseOptions,
            onDismiss = { renameBank = null },
            onConfirm = { name, desc, course ->
                vm.renameBank(bank, name, desc, course)
                renameBank = null
            },
        )
    }
    if (shareDialog) {
        val share = state.exportShare
        ShareDialog(
            share = share,
            error = state.shareError,
            onDismiss = {
                shareDialog = false
                vm.clearExportShare()
            },
            onRevoke = {
                share?.let { vm.revokeShare(it.shareId) }
                vm.clearExportShare()
                shareDialog = false
            },
        )
    }
    resetBank?.let { bank ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { resetBank = null }) {
            AppCard {
                Column {
                    Text("重置刷题进度", style = Tok.TypeScale.title, color = AppText.primary())
                    Spacer(Modifier.height(Tok.Space.sm))
                    Text(
                        "确定清除「${bank.name}」的全部刷题进度吗？本题库的题目、错题与作答记录不会删除。",
                        style = Tok.TypeScale.callout,
                        color = AppText.secondary(),
                    )
                    Spacer(Modifier.height(Tok.Space.lg))
                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm), modifier = Modifier.fillMaxWidth()) {
                        AppButton("取消", onClick = { resetBank = null }, kind = AppButtonKind.Text, modifier = Modifier.weight(1f))
                        AppButton(
                            "重置",
                            onClick = {
                                vm.resetBankProgress(bank.bankId)
                                resetBank = null
                            },
                            kind = AppButtonKind.Danger,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
    deleteBank?.let { bank ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { deleteBank = null }) {
            AppCard {
                Column {
                    Text("删除题库", style = Tok.TypeScale.title, color = AppText.primary())
                    Spacer(Modifier.height(Tok.Space.sm))
                    Text(
                        "确定删除「${bank.name}」吗？题库内的题目、错题记录将一并删除，无法恢复。",
                        style = Tok.TypeScale.callout,
                        color = AppText.secondary(),
                    )
                    Spacer(Modifier.height(Tok.Space.lg))
                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm), modifier = Modifier.fillMaxWidth()) {
                        AppButton("取消", onClick = { deleteBank = null }, kind = AppButtonKind.Text, modifier = Modifier.weight(1f))
                        AppButton(
                            "删除",
                            onClick = {
                                vm.deleteBank(bank)
                                deleteBank = null
                            },
                            kind = AppButtonKind.Danger,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
    if (showFormatDialog) {
        FormatSampleDialog(onDismiss = { showFormatDialog = false })
    }
}

@Composable
private fun CompactStat(modifier: Modifier, label: String, value: String, accent: Color) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = Tok.TypeScale.headline, color = accent)
        Text(label, style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 1)
    }
}

@Composable
private fun SectionHeader(
    title: String,
    hint: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = Tok.Space.lg, bottom = Tok.Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = Tok.TypeScale.headline,
            color = AppText.primary(),
            modifier = Modifier.weight(1f),
        )
        if (!hint.isNullOrBlank()) {
            Text(hint, style = Tok.TypeScale.caption, color = AppText.tertiary())
        }
        action?.invoke()
    }
}

/** 独立入口：云端公共题库浏览 + 搜索 + 加入我的题库 */
@Composable
fun QuizPublicBanksScreen(
    vm: QuizViewModel,
    onBack: () -> Unit,
    onImported: (String) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadPublicBanks() }

    Column(Modifier.fillMaxSize().background(AppColor.page()).statusBarsPadding().navigationBarsPadding()) {
        AppTopBar(title = "公共题库", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Tok.Space.page)) {
            Spacer(Modifier.height(Tok.Space.sm))
            // 搜索栏（带清除按钮，清除按钮保留足够点击区域）
            AppField(
                value = state.publicQuery,
                onValueChange = { vm.setPublicQuery(it) },
                label = "",
                placeholder = "搜索题库名称 / 标签 / 简介",
                trailing = {
                    if (state.publicQuery.isNotEmpty()) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .pressableClick(onClick = { vm.setPublicQuery("") }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Cancel,
                                contentDescription = "清除",
                                tint = AppText.tertiary(),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                },
            )
            Spacer(Modifier.height(Tok.Space.sm))
            // 搜索/刷新时保留已有列表，只在顶部显示细进度条
            if (state.publicLoading && state.publicBanks.isNotEmpty()) {
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = AppColor.accent(),
                    trackColor = AppColor.separator(),
                )
                Spacer(Modifier.height(Tok.Space.xs))
            }
            when {
                state.publicError != null && state.publicBanks.isEmpty() -> {
                    AppCallout(
                        title = "加载失败",
                        text = state.publicError ?: "",
                        kind = CalloutKind.Error,
                        action = {
                            AppButton(
                                "重试",
                                onClick = { vm.loadPublicBanks() },
                                kind = AppButtonKind.Secondary,
                            )
                        },
                    )
                }
                state.publicLoading && state.publicBanks.isEmpty() -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = Modifier.width(16.dp),
                            strokeWidth = 2.dp,
                            color = AppColor.accent(),
                        )
                        Spacer(Modifier.width(Tok.Space.sm))
                        Text("正在加载公共题库…", style = Tok.TypeScale.caption, color = AppText.secondary())
                    }
                }
                state.publicBanks.isEmpty() -> {
                    AppCallout(
                        title = if (state.publicQuery.isBlank()) "公共题库还是空的" else "没有找到匹配的题库",
                        text = if (state.publicQuery.isBlank()) {
                            "公共题库由云端提供：在「我的题库」里把题库发布到公共题库后，其他人就能在这里搜到并加入自己的题库。"
                        } else {
                            "换个关键词试试，或清空搜索查看全部。"
                        },
                        kind = CalloutKind.Info,
                    )
                }
                else -> {
                    state.publicError?.let {
                        AppCallout(text = "刷新失败：$it", kind = CalloutKind.Warning)
                        Spacer(Modifier.height(Tok.Space.xs))
                    }
                    val importedIds = vm.importedPublicBankIds()
                    state.publicBanks.forEach { bank ->
                        PublicBankCard(
                            bank = bank,
                            imported = bank.bankId in importedIds,
                            busy = state.importingPublicId != null,
                            onPreview = { vm.previewPublicBank(bank.bankId) },
                            onImport = {
                                vm.importPublicBank(bank.bankId) { newId ->
                                    if (newId != null) onImported(newId)
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(Tok.Space.xl))
                }
            }
        }
    }

    // 题库预览弹窗：导入前可查看题干、选项、答案与解析
    state.publicPreview?.let { preview ->
        PublicBankPreviewDialog(
            preview = preview,
            importing = state.importingPublicId == preview.bankId,
            onDismiss = { vm.dismissPublicPreview() },
            onImport = {
                vm.importPublicBank(preview.bankId) { newId ->
                    if (newId != null) onImported(newId)
                }
            },
        )
    }
}

@Composable
private fun PublicBankPreviewDialog(
    preview: PublicBankPreview,
    importing: Boolean,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        AppCard {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(preview.name.ifBlank { "题库预览" }, style = Tok.TypeScale.title, color = AppText.primary())
                if (!preview.description.isNullOrBlank()) {
                    Spacer(Modifier.height(Tok.Space.xxs))
                    Text(preview.description, style = Tok.TypeScale.caption, color = AppText.secondary())
                }
                Spacer(Modifier.height(Tok.Space.sm))
                when {
                    preview.loading -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = AppColor.accent(),
                            )
                            Spacer(Modifier.width(Tok.Space.sm))
                            Text("正在加载题目…", style = Tok.TypeScale.caption, color = AppText.secondary())
                        }
                    }
                    preview.error != null -> {
                        AppCallout(text = preview.error, kind = CalloutKind.Error)
                    }
                    preview.questions.isEmpty() -> {
                        AppCallout(text = "这个题库里还没有题目", kind = CalloutKind.Info)
                    }
                    else -> {
                        Text(
                            "共 ${preview.questions.size} 题 · 预览前 ${preview.questions.size.coerceAtMost(5)} 题",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                        )
                        preview.questions.take(5).forEachIndexed { i, q ->
                            Spacer(Modifier.height(Tok.Space.xs))
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .background(AppColor.inset().copy(alpha = 0.6f), Tok.Radii.smShape)
                                    .padding(Tok.Space.sm),
                            ) {
                                Text(
                                    "${i + 1}. [${quizTypeLabel(q.type)}] ${q.stem}",
                                    style = Tok.TypeScale.callout,
                                    color = AppText.primary(),
                                )
                                QuizQuestionImages(q.images)
                                QuizQuestionImages(q.answerImages)
                                if (q.options.isNotEmpty()) {
                                    Text(
                                        q.options.joinToString("\n") { "${it.id}. ${it.text}" },
                                        style = Tok.TypeScale.caption,
                                        color = AppText.secondary(),
                                    )
                                }
                                Text(
                                    "答案：${q.answers.joinToString(" / ").ifBlank { "暂无标准答案" }}",
                                    style = Tok.TypeScale.caption,
                                    color = if (q.answers.none { it.isNotBlank() }) AppColor.warning() else AppText.secondary(),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(Tok.Space.md))
                if (preview.alreadyImported) {
                    AppCallout(text = "该题库已在你的题库中，无需重复导入。", kind = CalloutKind.Info)
                    Spacer(Modifier.height(Tok.Space.sm))
                    AppButton("关闭", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm), modifier = Modifier.fillMaxWidth()) {
                        AppButton("关闭", onClick = onDismiss, kind = AppButtonKind.Text, modifier = Modifier.weight(1f))
                        AppButton(
                            "加入我的题库",
                            onClick = onImport,
                            enabled = !preview.loading && !importing && preview.questions.isNotEmpty(),
                            loading = importing,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PublicBankCard(
    bank: PublicBankInfo,
    imported: Boolean,
    busy: Boolean,
    onPreview: () -> Unit,
    onImport: () -> Unit,
) {
    Column(Modifier.padding(bottom = Tok.Space.xs)) {
        AppCard(contentPadding = Tok.Space.md) {
            Column(Modifier.fillMaxWidth().pressableClick(onClick = onPreview)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            bank.name,
                            style = Tok.TypeScale.body,
                            color = AppText.primary(),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${bank.questionCount} 题" +
                                (bank.description?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(Tok.Space.sm))
                    if (imported) {
                        AppChip("已加入", color = AppColor.success())
                    } else {
                        AppButton(
                            "加入题库",
                            onClick = onImport,
                            enabled = !busy,
                            kind = AppButtonKind.Secondary,
                        )
                    }
                }
                if (bank.tags.isNotEmpty()) {
                    Spacer(Modifier.height(Tok.Space.xs))
                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.xs)) {
                        bank.tags.take(4).forEach { tag ->
                            AppChip(tag)
                        }
                    }
                }
                Spacer(Modifier.height(Tok.Space.xxs))
                Text("点击查看题目预览 ›", style = Tok.TypeScale.caption, color = AppColor.accent())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MyBankCard(
    bank: QuizBank,
    count: Int,
    progress: String?,
    onStart: () -> Unit,
    onStudy: () -> Unit,
    onRandom: () -> Unit,
    onImport: () -> Unit,
    onShare: () -> Unit,
    onPublish: () -> Unit,
    onUnpublish: () -> Unit,
    onResetProgress: () -> Unit,
    onDelete: () -> Unit,
    onView: () -> Unit,
    onRename: () -> Unit,
    onRegenerate: () -> Unit = {},
    onBindCourse: (String?) -> Unit = {},
    courseOptions: List<String> = emptyList(),
) {
    var bindDialog by remember { mutableStateOf(false) }
    Column(Modifier.padding(bottom = Tok.Space.xs)) {
        AppCard(contentPadding = Tok.Space.md) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        bank.name,
                        style = Tok.TypeScale.body,
                        color = AppText.primary(),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "$count 题 · ${bankVisibilityLabel(bank.visibility)}" +
                            if (progress.isNullOrBlank()) "" else " · 进度 $progress",
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                    )
                    bank.boundCourseName?.takeIf { it.isNotBlank() }?.let { course ->
                        Text(
                            "绑定课程：$course",
                            style = Tok.TypeScale.caption,
                            color = AppColor.accent(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box(Modifier.pressableClick(onClick = onView)) {
                    Text("查看 ›", style = Tok.TypeScale.caption, color = AppColor.accent())
                }
            }
            Spacer(Modifier.height(Tok.Space.xs))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                verticalArrangement = Arrangement.spacedBy(Tok.Space.xs),
            ) {
                AppChip(if (progress.isNullOrBlank()) "开始刷题" else "继续答题", onClick = onStart)
                AppChip("学习模式", onClick = onStudy)
                AppChip("随机", onClick = onRandom)
                if (!progress.isNullOrBlank()) {
                    AppChip("重置进度", color = AppColor.danger(), onClick = onResetProgress)
                }
                AppChip("导入", onClick = onImport)
                AppChip("分享", onClick = onShare)
                if (!bank.sourceKey.isNullOrBlank()) {
                    AppChip("同步更新", onClick = onRegenerate)
                }
                AppChip("绑定课程", onClick = { bindDialog = true })
                if (bank.ownerUserId != QuizBank.LOCAL_OWNER) {
                    if (bank.visibility == QuizBank.PUBLIC) {
                        AppChip("下架", onClick = onUnpublish)
                    } else {
                        AppChip("发布", onClick = onPublish)
                    }
                }
                AppChip("编辑", onClick = onRename)
                AppChip("删除", color = AppColor.danger(), onClick = onDelete)
            }
        }
    }
    if (bindDialog) {
        CourseBindDialog(
            current = bank.boundCourseName,
            options = courseOptions,
            onDismiss = { bindDialog = false },
            onConfirm = { course ->
                onBindCourse(course)
                bindDialog = false
            },
        )
    }
}

/** 绑定/解绑课程：从已有课程里选，也可以手动输入课程名 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CourseBindDialog(
    current: String?,
    options: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    var custom by remember { mutableStateOf(current.orEmpty()) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        AppCard {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("绑定课程", style = Tok.TypeScale.title, color = AppText.primary())
                Spacer(Modifier.height(Tok.Space.xs))
                Text(
                    "绑定后题库会显示所属课程；学习通自动生成的题库会自动绑定来源课程。",
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
                Spacer(Modifier.height(Tok.Space.sm))
                if (options.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                        verticalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                    ) {
                        options.forEach { course ->
                            AppChip(
                                text = course,
                                selected = custom.trim() == course,
                                onClick = { custom = course },
                            )
                        }
                    }
                    Spacer(Modifier.height(Tok.Space.sm))
                }
                AppField(
                    value = custom,
                    onValueChange = { custom = it },
                    label = "课程名称",
                    placeholder = "例如：数据结构",
                )
                Spacer(Modifier.height(Tok.Space.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm), modifier = Modifier.fillMaxWidth()) {
                    if (!current.isNullOrBlank()) {
                        AppButton(
                            "取消绑定",
                            onClick = { onConfirm(null) },
                            kind = AppButtonKind.Text,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    AppButton("取消", onClick = onDismiss, kind = AppButtonKind.Text, modifier = Modifier.weight(1f))
                    AppButton(
                        "保存",
                        onClick = { onConfirm(custom.trim().takeIf { it.isNotEmpty() }) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** 题库格式示例：直接查看模板，并可导出 CSV / TXT 到本机 */
@Composable
private fun FormatSampleDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportMsg by remember { mutableStateOf<String?>(null) }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(QuizSampleTemplates.CSV.toByteArray(Charsets.UTF_8))
                    } ?: error("无法打开输出流")
                }.isSuccess
                exportMsg = if (ok) "已导出 ${QuizSampleTemplates.FILE_NAME_CSV}" else "导出失败，请换个位置重试"
            }
        }
    }
    val saveTxt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(QuizSampleTemplates.TEXT.toByteArray(Charsets.UTF_8))
                    } ?: error("无法打开输出流")
                }.isSuccess
                exportMsg = if (ok) "已导出 ${QuizSampleTemplates.FILE_NAME_TXT}" else "导出失败，请换个位置重试"
            }
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        AppCard {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("题库格式示例", style = Tok.TypeScale.title, color = AppText.primary())
                Spacer(Modifier.height(Tok.Space.xs))
                Text(
                    "照着下面的格式改几行，就能生成自己的题库文件，在「导入」里选择即可。",
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
                Spacer(Modifier.height(Tok.Space.sm))
                Text("① CSV / XLSX 结构化（推荐）", style = Tok.TypeScale.callout, color = AppColor.accent())
                Spacer(Modifier.height(Tok.Space.xxs))
                Text(
                    QuizSampleTemplates.CSV,
                    style = Tok.TypeScale.caption,
                    color = AppText.primary(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AppColor.inset(), Tok.Radii.smShape)
                        .padding(Tok.Space.sm),
                )
                Spacer(Modifier.height(Tok.Space.sm))
                Text("② TXT / DOCX / PDF 纯文本（按题号排版）", style = Tok.TypeScale.callout, color = AppColor.accent())
                Spacer(Modifier.height(Tok.Space.xxs))
                Text(
                    QuizSampleTemplates.TEXT,
                    style = Tok.TypeScale.caption,
                    color = AppText.primary(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AppColor.inset(), Tok.Radii.smShape)
                        .padding(Tok.Space.sm),
                )
                Spacer(Modifier.height(Tok.Space.sm))
                Text(
                    "规则：单选答案写字母；多选写 AB；判断写 对/错；填空多空用 ; 或 || 分隔，同空多个可接受答案用 | 分隔；简答提交后自评。",
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
                exportMsg?.let {
                    Spacer(Modifier.height(Tok.Space.xs))
                    Text(it, style = Tok.TypeScale.caption, color = AppColor.success())
                }
                Spacer(Modifier.height(Tok.Space.md))
                Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                    AppButton(
                        "导出 CSV",
                        onClick = { saveCsv.launch(QuizSampleTemplates.FILE_NAME_CSV) },
                        kind = AppButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton(
                        "导出 TXT",
                        onClick = { saveTxt.launch(QuizSampleTemplates.FILE_NAME_TXT) },
                        kind = AppButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(Tok.Space.xs))
                AppButton("关闭", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private fun bankVisibilityLabel(v: String): String = when (v) {
    QuizBank.PUBLIC -> "已公开分享"
    else -> "私有"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateBankDialog(
    initialName: String = "",
    initialDesc: String = "",
    initialCourse: String = "",
    courseOptions: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onConfirm: (String, String?, String?) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var desc by remember { mutableStateOf(initialDesc) }
    var course by remember { mutableStateOf(initialCourse) }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        AppCard {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    if (initialName.isBlank()) "新建题库" else "编辑题库",
                    style = Tok.TypeScale.title,
                    color = AppText.primary(),
                )
                Spacer(Modifier.height(Tok.Space.md))
                AppField(value = name, onValueChange = { name = it }, label = "题库名称", placeholder = "例如：数据结构期末")
                Spacer(Modifier.height(Tok.Space.md))
                AppField(value = desc, onValueChange = { desc = it }, label = "说明（可选）", singleLine = false)
                Spacer(Modifier.height(Tok.Space.md))
                AppField(
                    value = course,
                    onValueChange = { course = it },
                    label = "绑定课程（可选）",
                    placeholder = "例如：数据结构",
                )
                if (courseOptions.isNotEmpty()) {
                    Spacer(Modifier.height(Tok.Space.xs))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                        verticalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                    ) {
                        courseOptions.take(12).forEach { option ->
                            AppChip(
                                text = option,
                                selected = course.trim() == option,
                                onClick = { course = if (course.trim() == option) "" else option },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(Tok.Space.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm), modifier = Modifier.fillMaxWidth()) {
                    AppButton("取消", onClick = onDismiss, kind = AppButtonKind.Text, modifier = Modifier.weight(1f))
                    AppButton(
                        "保存",
                        onClick = {
                            onConfirm(
                                name,
                                desc.ifBlank { null },
                                course.trim().takeIf { it.isNotEmpty() },
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ShareDialog(share: QuizShare?, error: String?, onDismiss: () -> Unit, onRevoke: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        AppCard {
            Column {
                Text("分享题库", style = Tok.TypeScale.title, color = AppText.primary())
                Spacer(Modifier.height(Tok.Space.sm))
                if (error != null) {
                    AppCallout(text = "生成分享码失败：$error", kind = CalloutKind.Error)
                } else if (share == null) {
                    Text("正在生成分享码…", style = Tok.TypeScale.body, color = AppText.secondary())
                } else {
                    Text(
                        "把下面的分享码发给同学，对方在「导入别人分享的题库」里输入即可获得一份副本：",
                        style = Tok.TypeScale.callout,
                        color = AppText.secondary(),
                    )
                    Spacer(Modifier.height(Tok.Space.md))
                    Text(share.shareCode, style = Tok.TypeScale.display, color = AppColor.accent())
                    Spacer(Modifier.height(Tok.Space.sm))
                    AppCallout(
                        text = "公开分享后，他人可以按分享码导入副本；修改副本不会影响你的原题。撤销分享后，已经导入的副本仍保留，但新用户不能再获取。",
                        kind = CalloutKind.Info,
                    )
                }
                Spacer(Modifier.height(Tok.Space.lg))
                Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm), modifier = Modifier.fillMaxWidth()) {
                    if (share != null) {
                        AppButton("撤销分享", onClick = onRevoke, kind = AppButtonKind.Danger, modifier = Modifier.weight(1f))
                    }
                    AppButton("关闭", onClick = onDismiss, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** 学习模式：直接展示所有题目和答案，支持题型筛选与搜索 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuizStudyScreen(
    vm: QuizViewModel,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val filters = listOf(
        "" to "全部",
        QuizQuestion.SINGLE to "单选",
        QuizQuestion.MULTIPLE to "多选",
        QuizQuestion.TRUE_FALSE to "判断",
        QuizQuestion.BLANK to "填空",
        QuizQuestion.SHORT_ANSWER to "简答",
    )
    Column(Modifier.fillMaxSize().background(AppColor.page()).statusBarsPadding().navigationBarsPadding()) {
        AppTopBar(
            title = state.banks.firstOrNull { it.bankId == state.studyBankId }?.name ?: "学习模式",
            onBack = onBack,
        )
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Tok.Space.page)) {
            AppField(
                value = state.studyQuery,
                onValueChange = vm::setStudyQuery,
                label = "",
                placeholder = "搜索题干 / 选项 / 答案 / 解析",
                trailing = {
                    if (state.studyQuery.isNotEmpty()) {
                        Box(
                            Modifier.size(36.dp).pressableClick(onClick = { vm.setStudyQuery("") }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Cancel,
                                contentDescription = "清除",
                                tint = AppText.tertiary(),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                },
            )
            Spacer(Modifier.height(Tok.Space.sm))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                verticalArrangement = Arrangement.spacedBy(Tok.Space.xs),
            ) {
                filters.forEach { (type, label) ->
                    AppChip(
                        text = label,
                        selected = state.studyTypeFilter == type,
                        onClick = { vm.setStudyTypeFilter(type) },
                    )
                }
                if (state.studyQuery.isNotEmpty() || state.studyTypeFilter.isNotEmpty()) {
                    AppChip(text = "清除筛选", color = AppColor.danger(), onClick = vm::clearStudyFilters)
                }
            }
            Spacer(Modifier.height(Tok.Space.md))
            Text(
                "共 ${state.studyQuestions.size} 题 · 答案已展开",
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
            )
            Spacer(Modifier.height(Tok.Space.xs))
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = Tok.Space.xl),
            ) {
                itemsIndexed(state.studyQuestions, key = { _, q -> q.questionId }) { i, q ->
                    AppCard(
                        Modifier.padding(vertical = Tok.Space.xs),
                        contentPadding = Tok.Space.sm,
                    ) {
                        Text("${i + 1}. ${quizTypeLabel(q.type)}", style = Tok.TypeScale.caption, color = AppColor.accent())
                        Spacer(Modifier.height(Tok.Space.xxs))
                        Text(q.stem, style = Tok.TypeScale.callout, color = AppText.primary())
                        QuizQuestionImages(q.images)
                        QuizQuestionImages(q.answerImages)
                        if (q.options.isNotEmpty()) {
                            Spacer(Modifier.height(Tok.Space.xs))
                            q.options.forEach { opt ->
                                Text(
                                    "${opt.id}. ${opt.text}",
                                    style = Tok.TypeScale.caption,
                                    color = AppText.secondary(),
                                )
                            }
                        }
                        Spacer(Modifier.height(Tok.Space.xs))
                        Text(
                            "答案：${studyAnswerText(q)}",
                            style = Tok.TypeScale.caption,
                            color = AppColor.success(),
                        )
                        if (!q.analysis.isNullOrBlank()) {
                            Spacer(Modifier.height(Tok.Space.xxs))
                            Text("解析：${q.analysis}", style = Tok.TypeScale.caption, color = AppText.secondary())
                        }
                    }
                }
            }
        }
    }
}

private fun studyAnswerText(q: QuizQuestionModel): String {
    if (q.answers.none { it.isNotBlank() }) return "暂无标准答案"
    if (q.type == QuizQuestion.TRUE_FALSE) {
        return q.answers.joinToString("、") { if (it.equals("T", true)) "正确" else if (it.equals("F", true)) "错误" else it }
    }
    if (q.type == QuizQuestion.SINGLE || q.type == QuizQuestion.MULTIPLE) {
        return q.answers.joinToString("、") { id ->
            val text = q.options.firstOrNull { it.id.equals(id, true) }?.text.orEmpty()
            if (text.isBlank()) id else "$id. $text"
        }
    }
    if (q.type == QuizQuestion.BLANK) {
        return q.answers.joinToString(" / ") { it.replace("||", " / ") }
    }
    return q.answers.joinToString(" / ")
}

/** 题库详情：题目列表、开始练习、导入、手动加题 */
@Composable
fun QuizBankDetailScreen(
    vm: QuizViewModel,
    bankId: String,
    onBack: () -> Unit,
    onOpenImport: () -> Unit,
    onStartPractice: (String) -> Unit,
    onStartStudy: () -> Unit,
    onEditQuestion: (String) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val bank = state.banks.firstOrNull { it.bankId == bankId }
    var list by remember { mutableStateOf(listOf<QuizQuestion>()) }

    LaunchedEffect(bankId, state.owner, bank?.ownerUserId) {
        val questionOwner = bank?.ownerUserId ?: state.owner
        CampusLinkApp.instance.database.quizQuestionDao()
            .observeByBank(bankId, questionOwner)
            .collect { rows -> list = rows }
    }

    Column(Modifier.fillMaxSize().background(AppColor.page()).statusBarsPadding()) {
        AppTopBar(title = bank?.name ?: "题库", onBack = onBack)
        // 用 LazyColumn 按需渲染题目卡片：500+ 题的题库一次性组合全部卡片会明显卡顿
        androidx.compose.foundation.lazy.LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = Tok.Space.page,
                end = Tok.Space.page,
                bottom = Tok.Space.xl,
            ),
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                    AppButton(
                        "顺序练习",
                        onClick = { onStartPractice(QuizSession.MODE_SEQUENTIAL) },
                        modifier = Modifier.weight(1f),
                    )
                    AppButton(
                        "随机练习",
                        onClick = { onStartPractice(QuizSession.MODE_RANDOM) },
                        kind = AppButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(Tok.Space.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                    AppButton(
                        "导入题目",
                        onClick = onOpenImport,
                        kind = AppButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton(
                        "学习模式",
                        onClick = onStartStudy,
                        kind = AppButtonKind.Secondary,
                        modifier = Modifier.weight(1f),
                    )
                    AppButton("手动加题", onClick = { onEditQuestion("") }, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(Tok.Space.md))
                Text("题目列表（${list.size}）", style = Tok.TypeScale.headline, color = AppText.primary())
                Spacer(Modifier.height(Tok.Space.xs))
                if (list.isEmpty()) {
                    AppCallout(
                        title = "还没有题目",
                        text = "可以手动添加，或从 CSV / XLSX / PDF / DOCX 文件导入。",
                        kind = CalloutKind.Info,
                    )
                }
            }
            itemsIndexed(list, key = { _, q -> q.questionId }) { i, q ->
                Column(Modifier.padding(vertical = 3.dp)) {
                    AppCard(contentPadding = Tok.Space.sm) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${i + 1}. ${quizTypeLabel(q.type)}",
                                    style = Tok.TypeScale.caption,
                                    color = AppColor.accent(),
                                    modifier = Modifier.weight(1f),
                                )
                                AppIconButton(Icons.Rounded.Edit, "编辑", onClick = { onEditQuestion(q.questionId) })
                                AppIconButton(
                                    Icons.Rounded.Delete,
                                    "删除",
                                    onClick = { vm.deleteQuestion(q.questionId) },
                                    tint = AppColor.danger(),
                                )
                            }
                            Text(q.stem, style = Tok.TypeScale.body, color = AppText.primary())
                            QuizQuestionImages(QuizCodec.decodeImages(q.imagesJson))
                            Spacer(Modifier.height(Tok.Space.xxs))
                            Text(
                                "答案：${QuizCodec.decodeStrings(q.answerJson).joinToString(" / ").ifBlank { "暂无标准答案" }}",
                                style = Tok.TypeScale.caption,
                                color = if (QuizCodec.decodeStrings(q.answerJson).none { it.isNotBlank() }) AppColor.warning() else AppText.secondary(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 练习页：选完提交即显示正误 */
@Composable
fun QuizPracticeScreen(
    vm: QuizViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val p = state.practice
    if (p == null) {
        Column(
            Modifier
                .fillMaxSize()
                .background(AppColor.page())
                .statusBarsPadding()
                .padding(Tok.Space.page),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("还没有开始练习", style = Tok.TypeScale.headline, color = AppText.primary())
            Spacer(Modifier.height(Tok.Space.md))
            AppButton("返回", onClick = onBack)
        }
        return
    }

    if (p.finished) {
        val answered = p.answeredCount.coerceAtLeast(0)
        val correct = p.resultCount.coerceAtLeast(0)
        val accuracy = if (answered == 0) "—" else "${correct * 100 / answered}%"
        val skipped = (p.questions.size - answered).coerceAtLeast(0)
        Column(
            Modifier
                .fillMaxSize()
                .background(AppColor.page())
                .statusBarsPadding()
                .padding(Tok.Space.page),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("练习完成", style = Tok.TypeScale.display, color = AppText.primary())
            Spacer(Modifier.height(Tok.Space.md))
            Text("题库：${p.bankName}", style = Tok.TypeScale.body, color = AppText.secondary())
            Spacer(Modifier.height(Tok.Space.sm))
            Text("答对 $correct / 已作答 $answered", style = Tok.TypeScale.headline, color = AppColor.accent())
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(
                "正确率 $accuracy" + if (skipped > 0) " · 跳过 $skipped 题" else "",
                style = Tok.TypeScale.body,
                color = AppText.secondary(),
            )
            Spacer(Modifier.height(Tok.Space.xl))
            AppButton("返回", onClick = onDone)
        }
        return
    }

    val q = p.current ?: return
    val isObjective = q.isObjective

    Column(
        Modifier.fillMaxSize().background(AppColor.page()).statusBarsPadding().navigationBarsPadding(),
    ) {
        AppTopBar(
            title = p.bankName,
            onBack = onBack,
            actions = {
                Text(
                    p.progressText,
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                    modifier = Modifier.padding(end = Tok.Space.md),
                )
            },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Tok.Space.page)) {
            Text(quizTypeLabel(q.type), style = Tok.TypeScale.caption, color = AppColor.accent())
            if (q.hasNoStandardAnswer) {
                Spacer(Modifier.height(Tok.Space.xs))
                AppCallout(
                    title = "暂无标准答案",
                    text = "这道题没有标准答案（学习通页面未公布），作答后不会判对错，也不会计入错题本。",
                    kind = CalloutKind.Warning,
                )
            }
            Spacer(Modifier.height(Tok.Space.xs))
            Text(q.stem, style = Tok.TypeScale.headline, color = AppText.primary())
            QuizQuestionImages(q.images)
            Spacer(Modifier.height(Tok.Space.lg))

            when (q.type) {
                QuizQuestion.SINGLE, QuizQuestion.MULTIPLE, QuizQuestion.TRUE_FALSE -> {
                    val options = if (q.type == QuizQuestion.TRUE_FALSE) {
                        listOf(QuizOption("T", "正确"), QuizOption("F", "错误"))
                    } else {
                        q.options
                    }
                    options.forEach { opt ->
                        val selected = opt.id in p.selected
                        val judged = p.judged
                        // 暂无标准答案的题不标对错（不能把用户选项标成红色判错）
                        val hasAnswerKey = q.answers.any { it.isNotBlank() }
                        val isCorrectAnswer = q.answers.any { it.equals(opt.id, true) }
                        val bg = when {
                            judged != null && hasAnswerKey && isCorrectAnswer -> AppColor.success().copy(alpha = 0.18f)
                            judged != null && hasAnswerKey && selected && !isCorrectAnswer -> AppColor.danger().copy(alpha = 0.18f)
                            selected -> AppColor.accentSubtle()
                            else -> AppColor.surface()
                        }
                        val fg = when {
                            judged != null && hasAnswerKey && isCorrectAnswer -> AppColor.success()
                            judged != null && hasAnswerKey && selected && !isCorrectAnswer -> AppColor.danger()
                            selected -> AppColor.accent()
                            else -> AppText.primary()
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = Tok.Space.xs)
                                .background(bg, Tok.Radii.mdShape)
                                .pressableClick(enabled = p.judged == null, onClick = { vm.selectOption(opt.id) })
                                .padding(Tok.Space.md),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                opt.id,
                                style = Tok.TypeScale.headline,
                                color = fg,
                                modifier = Modifier.width(28.dp),
                            )
                            Text(opt.text, style = Tok.TypeScale.body, color = fg, modifier = Modifier.weight(1f))
                            if (judged != null && hasAnswerKey && isCorrectAnswer) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = AppColor.success())
                            }
                            if (judged != null && hasAnswerKey && selected && !isCorrectAnswer) {
                                Icon(Icons.Rounded.Cancel, contentDescription = null, tint = AppColor.danger())
                            }
                        }
                    }
                }
                QuizQuestion.BLANK -> {
                    AppField(
                        value = p.textAnswer,
                        onValueChange = vm::setTextAnswer,
                        label = if (q.answers.size > 1 || q.answers.any { it.contains("||") }) "填空（多个空用 || 分隔）" else "填写答案",
                        enabled = p.judged == null,
                        singleLine = true,
                    )
                }
                QuizQuestion.SHORT_ANSWER -> {
                    AppField(
                        value = p.textAnswer,
                        onValueChange = vm::setTextAnswer,
                        label = "你的作答",
                        placeholder = if (q.hasNoStandardAnswer) "写下你的思路（暂无标准答案，提交后不会判对错）" else "写下你的思路，提交后对照参考答案自评",
                        enabled = p.judged == null,
                        singleLine = false,
                        minHeight = 120,
                    )
                }
            }

            Spacer(Modifier.height(Tok.Space.lg))

            // 判题结果与解析
            p.judged?.let { judge ->
                JudgeResultCard(judge, q, skipped = p.skipped)
                if (judge.needsSelfRating && p.selfRating == null && !p.skipped) {
                    Spacer(Modifier.height(Tok.Space.md))
                    Text("自评这道简答题：", style = Tok.TypeScale.body, color = AppText.primary())
                    Spacer(Modifier.height(Tok.Space.sm))
                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                        AppButton(
                            "掌握",
                            onClick = { vm.selfRate(QuizAnswer.SELF_CORRECT) },
                            enabled = !p.submitting,
                            modifier = Modifier.weight(1f),
                        )
                        AppButton(
                            "半掌握",
                            onClick = { vm.selfRate(QuizAnswer.SELF_HALF) },
                            kind = AppButtonKind.Secondary,
                            enabled = !p.submitting,
                            modifier = Modifier.weight(1f),
                        )
                        AppButton(
                            "未掌握",
                            onClick = { vm.selfRate(QuizAnswer.SELF_WRONG) },
                            kind = AppButtonKind.Danger,
                            enabled = !p.submitting,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (p.selfRating != null) {
                    Spacer(Modifier.height(Tok.Space.sm))
                    val ratingText = when (p.selfRating) {
                        QuizAnswer.SELF_CORRECT -> "已自评：掌握"
                        QuizAnswer.SELF_HALF -> "已自评：半掌握（已记入错题本）"
                        else -> "已自评：未掌握（已记入错题本）"
                    }
                    AppCallout(
                        text = ratingText,
                        kind = if (p.selfRating == QuizAnswer.SELF_CORRECT) CalloutKind.Success else CalloutKind.Warning,
                    )
                }
            }

            Spacer(Modifier.height(Tok.Space.xl))
            if (p.judged == null) {
                val instantJudge = (q.type == QuizQuestion.SINGLE || q.type == QuizQuestion.TRUE_FALSE) && !q.hasNoStandardAnswer
                if (instantJudge) {
                    // 单选 / 判断题：点选项立即判题，只需保留「跳过」
                    Text(
                        "点选选项后立即判题",
                        style = Tok.TypeScale.caption,
                        color = AppText.secondary(),
                    )
                    Spacer(Modifier.height(Tok.Space.xs))
                    AppButton(
                        "跳过",
                        onClick = { vm.skipQuestion() },
                        kind = AppButtonKind.Secondary,
                        enabled = !p.submitting,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                        AppButton(
                            "跳过",
                            onClick = { vm.skipQuestion() },
                            kind = AppButtonKind.Secondary,
                            enabled = !p.submitting,
                            modifier = Modifier.weight(1f),
                        )
                        AppButton(
                            "提交答案",
                            onClick = { vm.submitAnswer() },
                            enabled = !p.submitting &&
                                ((isObjective && p.selected.isNotEmpty()) ||
                                    (!isObjective && p.textAnswer.isNotBlank())),
                            loading = p.submitting,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            } else {
                // 简答题提交后必须先自评才能下一题（可跳过）；其它题型提交后直接可下一题
                val waitingSelfRating = p.judged.needsSelfRating && !p.judged.noStandardAnswer && p.selfRating == null && !p.skipped
                AppButton(
                    text = if (p.index >= p.questions.lastIndex) "完成练习" else "下一题",
                    onClick = { vm.nextQuestion() },
                    enabled = !waitingSelfRating && !p.submitting,
                    loading = p.submitting,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun JudgeResultCard(judge: JudgeResult, q: QuizQuestionModel, skipped: Boolean = false) {
    val noAnswer = judge.noStandardAnswer
    val isCorrect = judge.correct == true
    val isWrong = judge.correct == false
    val color = when {
        skipped -> AppText.secondary()
        noAnswer -> AppColor.warning()
        isCorrect -> AppColor.success()
        isWrong -> AppColor.danger()
        else -> AppColor.accent()
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.10f), Tok.Radii.mdShape)
            .padding(Tok.Space.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when {
                    skipped -> Icons.Rounded.Cancel
                    noAnswer -> Icons.Rounded.Star
                    isCorrect -> Icons.Rounded.CheckCircle
                    isWrong -> Icons.Rounded.Cancel
                    else -> Icons.Rounded.Star
                },
                contentDescription = null,
                tint = color,
            )
            Spacer(Modifier.width(Tok.Space.sm))
            Text(
                when {
                    skipped -> "已跳过"
                    noAnswer -> "暂无标准答案"
                    isCorrect -> "回答正确"
                    isWrong -> "回答错误"
                    else -> "待自评"
                },
                style = Tok.TypeScale.headline,
                color = color,
            )
        }
        if (noAnswer) {
            Spacer(Modifier.height(Tok.Space.xs))
            Text(
                "这道题没有标准答案（学习通页面未公布），已保留空白；本次作答不判对错、不计入错题本。",
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
            )
        }
        if (skipped) {
            Spacer(Modifier.height(Tok.Space.xs))
            Text(
                "正确答案：${judge.normalizedCorrect.joinToString(" / ").ifBlank { "暂无标准答案" }}",
                style = Tok.TypeScale.body,
                color = AppText.primary(),
            )
        }
        if (!skipped && !noAnswer && !isCorrect && judge.normalizedCorrect.isNotEmpty()) {
            Spacer(Modifier.height(Tok.Space.xs))
            Text(
                "正确答案：${judge.normalizedCorrect.joinToString(" / ")}",
                style = Tok.TypeScale.body,
                color = AppText.primary(),
            )
        }
        if (!skipped && isWrong) {
            Spacer(Modifier.height(Tok.Space.xxs))
            Text("已自动加入错题本", style = Tok.TypeScale.caption, color = AppText.secondary())
        }
        QuizQuestionImages(q.answerImages)
        if (!q.analysis.isNullOrBlank()) {
            Spacer(Modifier.height(Tok.Space.sm))
            Text("解析", style = Tok.TypeScale.caption, color = AppColor.accent())
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(q.analysis, style = Tok.TypeScale.callout, color = AppText.primary())
        }
    }
}

/** 错题本 */
@Composable
fun QuizWrongBookScreen(
    vm: QuizViewModel,
    onBack: () -> Unit,
    onStartPractice: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(AppColor.page()).statusBarsPadding()) {
        AppTopBar(title = "错题本", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Tok.Space.page)) {
            if (state.wrongItems.isEmpty()) {
                AppCallout(
                    title = "暂无错题",
                    text = "刷题时答错的题会自动进入这里；连续答对 ${QuizRepository.MASTER_STREAK} 次自动标记掌握。",
                    kind = CalloutKind.Info,
                )
            } else {
                AppButton(
                    "开始复习错题（${state.wrongItems.size}）",
                    onClick = onStartPractice,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Tok.Space.md))
                state.wrongItems.forEach { item ->
                    val q = state.wrongQuestionMap[item.questionId]
                    Column(Modifier.padding(vertical = Tok.Space.xs)) {
                        AppCard {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (q != null) quizTypeLabel(q.type) else "题目已删除",
                                        style = Tok.TypeScale.caption,
                                        color = AppColor.accent(),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        "错 ${item.wrongCount} 次",
                                        style = Tok.TypeScale.caption,
                                        color = AppColor.danger(),
                                    )
                                }
                                Spacer(Modifier.height(Tok.Space.xs))
                                Text(
                                    q?.stem ?: "（题目已从题库删除）",
                                    style = Tok.TypeScale.body,
                                    color = AppText.primary(),
                                )
                                if (q != null) {
                                    Spacer(Modifier.height(Tok.Space.xs))
                                    Text(
                                        "参考答案：${q.answers.joinToString(" / ").ifBlank { "暂无标准答案" }}",
                                        style = Tok.TypeScale.caption,
                                        color = if (q.answers.none { it.isNotBlank() }) AppColor.warning() else AppText.secondary(),
                                    )
                                }
                                Spacer(Modifier.height(Tok.Space.sm))
                                Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                                    AppChip("标记已掌握", onClick = { vm.setWrongMastered(item.wrongId, true) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 导入页：选择文件 → 解析预览 → 写入题库 */
@Composable
fun QuizImportScreen(
    vm: QuizViewModel,
    bankId: String,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val (name, bytes) = readPickedFile(context, uri, "题库.csv", maxBytes = QuizImport.MAX_BYTES.toLong())
            if (bytes != null) {
                vm.startImport(bankId, name, bytes)
            } else {
                // 读失败/超过 10MB：明确报文件错误，不要传空数组变成误导性的「文件是空的」
                vm.reportImportFileError(bankId, name)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColor.page())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AppTopBar(title = "导入题目", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Tok.Space.page)) {
            when (state.importStage) {
                QuizImportStage.IDLE -> {
                    AppCallout(
                        title = "支持格式",
                        text = "CSV / XLSX（表头：题型,题干,选项A..H,答案,解析,标签,难度）；PDF / DOCX（题目以「1. 题干」开头，选项「A. ...」，答案「答案：...」）；简答题可没有答案，提交后自评。",
                        kind = CalloutKind.Info,
                    )
                    Spacer(Modifier.height(Tok.Space.lg))
                    AppButton(
                        text = "选择文件",
                        onClick = {
                            picker.launch(
                                arrayOf(
                                    "text/csv",
                                    "text/plain",
                                    "application/pdf",
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                    "*/*",
                                ),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.importError?.let {
                        Spacer(Modifier.height(Tok.Space.md))
                        AppCallout(title = "解析失败", text = it, kind = CalloutKind.Error)
                    }
                }
                QuizImportStage.PREVIEW -> {
                    val result = state.importResult
                    Text(
                        "解析完成：${result?.questions?.size ?: 0} 道题，${result?.errors?.size ?: 0} 行有误",
                        style = Tok.TypeScale.headline,
                        color = AppText.primary(),
                    )
                    Spacer(Modifier.height(Tok.Space.sm))
                    if (result?.errors?.isNotEmpty() == true) {
                        AppCallout(
                            title = "部分行被跳过",
                            text = result.errors.take(10).joinToString("\n") { "第 ${it.row} 行：${it.message}" } +
                                if (result.errors.size > 10) "\n……还有 ${result.errors.size - 10} 行" else "",
                            kind = CalloutKind.Warning,
                        )
                        Spacer(Modifier.height(Tok.Space.md))
                    }
                    Text("预览（前 5 题）", style = Tok.TypeScale.caption, color = AppText.secondary())
                    result?.questions?.take(5)?.forEachIndexed { i, q ->
                        Spacer(Modifier.height(Tok.Space.sm))
                        AppCard {
                            Column {
                                Text(
                                    "${i + 1}. [${quizTypeLabel(q.type)}] ${q.stem}",
                                    style = Tok.TypeScale.body,
                                    color = AppText.primary(),
                                )
                                if (q.options.isNotEmpty()) {
                                    Text(
                                        q.options.joinToString("  ") { "${it.id}. ${it.text}" },
                                        style = Tok.TypeScale.caption,
                                        color = AppText.secondary(),
                                    )
                                }
                                Text(
                                    "答案：${q.answers.joinToString(" / ").ifBlank { "暂无标准答案" }}",
                                    style = Tok.TypeScale.caption,
                                    color = AppText.secondary(),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(Tok.Space.lg))
                    Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                        AppButton(
                            "重新选择",
                            onClick = { vm.resetImport() },
                            kind = AppButtonKind.Secondary,
                            modifier = Modifier.weight(1f),
                        )
                        AppButton("写入题库", onClick = { vm.commitImport() }, modifier = Modifier.weight(1f))
                    }
                }
                QuizImportStage.DONE -> {
                    val s = state.importSummary
                    AppCallout(
                        title = "导入完成",
                        text = "新增 ${s?.inserted ?: 0} 题，跳过重复 ${s?.duplicates ?: 0} 题，跳过错误行 ${s?.failed ?: 0} 行。",
                        kind = CalloutKind.Success,
                    )
                    Spacer(Modifier.height(Tok.Space.lg))
                    AppButton("完成", onClick = onBack, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** 手动建题 / 编辑题目 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuizEditorScreen(
    vm: QuizViewModel,
    bankId: String,
    questionId: String?,
    onBack: () -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    var loaded by remember { mutableStateOf(questionId == null) }
    var existing by remember { mutableStateOf<QuizQuestionModel?>(null) }

    LaunchedEffect(questionId, state.owner) {
        if (questionId != null) {
            existing = CampusLinkApp.instance.database.quizQuestionDao().findById(questionId)?.let { it.toModel() }
        }
        loaded = true
    }

    var type by remember { mutableStateOf(QuizQuestion.SINGLE) }
    var stem by remember { mutableStateOf("") }
    var options by remember {
        mutableStateOf(
            listOf(QuizOption("A", ""), QuizOption("B", ""), QuizOption("C", ""), QuizOption("D", "")),
        )
    }
    var answer by remember { mutableStateOf("") }
    var analysis by remember { mutableStateOf("") }
    var tags by remember { mutableStateOf("") }
    var difficulty by remember { mutableStateOf(2) }

    LaunchedEffect(existing) {
        existing?.let { q ->
            type = q.type
            stem = q.stem
            options = when {
                q.type == QuizQuestion.TRUE_FALSE -> listOf(QuizOption("T", "正确"), QuizOption("F", "错误"))
                q.options.isNotEmpty() -> q.options
                else -> listOf(
                    QuizOption("A", ""), QuizOption("B", ""), QuizOption("C", ""), QuizOption("D", ""),
                )
            }
            answer = q.answers.joinToString(" / ")
            analysis = q.analysis.orEmpty()
            tags = q.tags.joinToString(",")
            difficulty = q.difficulty
        }
    }

    if (!loaded) return

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColor.page())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AppTopBar(title = if (questionId == null) "手动加题" else "编辑题目", onBack = onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(Tok.Space.page)) {
            Text("题型", style = Tok.TypeScale.caption, color = AppText.secondary())
            Spacer(Modifier.height(Tok.Space.xs))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Tok.Space.xs),
                verticalArrangement = Arrangement.spacedBy(Tok.Space.xs),
            ) {
                listOf(
                    QuizQuestion.SINGLE,
                    QuizQuestion.MULTIPLE,
                    QuizQuestion.TRUE_FALSE,
                    QuizQuestion.BLANK,
                    QuizQuestion.SHORT_ANSWER,
                ).forEach { t ->
                    AppChip(
                        text = quizTypeLabel(t),
                        selected = type == t,
                        onClick = {
                            type = t
                            if (t == QuizQuestion.TRUE_FALSE) {
                                options = listOf(QuizOption("T", "正确"), QuizOption("F", "错误"))
                            } else if (options.size == 2 && options.first().id == "T") {
                                options = listOf(QuizOption("A", ""), QuizOption("B", ""), QuizOption("C", ""), QuizOption("D", ""))
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.height(Tok.Space.md))
            AppField(value = stem, onValueChange = { stem = it }, label = "题干", singleLine = false, minHeight = 96)

            if (type == QuizQuestion.SINGLE || type == QuizQuestion.MULTIPLE) {
                Spacer(Modifier.height(Tok.Space.md))
                options.forEachIndexed { i, opt ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            opt.id,
                            style = Tok.TypeScale.body,
                            color = AppText.secondary(),
                            modifier = Modifier.width(28.dp),
                        )
                        AppField(
                            value = opt.text,
                            onValueChange = { text ->
                                options = options.mapIndexed { idx, o -> if (idx == i) o.copy(text = text) else o }
                            },
                            label = "选项 ${opt.id}",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(Tok.Space.xs))
                }
            }

            Spacer(Modifier.height(Tok.Space.md))
            AppField(
                value = answer,
                onValueChange = { answer = it },
                label = when (type) {
                    QuizQuestion.SINGLE -> "正确答案（如 A）"
                    QuizQuestion.MULTIPLE -> "正确答案（如 A / C）"
                    QuizQuestion.TRUE_FALSE -> "正确答案（T 或 F）"
                    QuizQuestion.BLANK -> "标准答案（多个空用 || 分隔，同空多个可接受答案用 | 分隔）"
                    else -> "参考答案"
                },
                placeholder = when (type) {
                    QuizQuestion.SHORT_ANSWER -> "简答题可留空，提交后由自评判定"
                    else -> null
                },
            )
            Spacer(Modifier.height(Tok.Space.md))
            AppField(value = analysis, onValueChange = { analysis = it }, label = "解析（可选）", singleLine = false)
            Spacer(Modifier.height(Tok.Space.md))
            AppField(value = tags, onValueChange = { tags = it }, label = "标签（逗号分隔，可选）")
            Spacer(Modifier.height(Tok.Space.md))
            Text("难度", style = Tok.TypeScale.caption, color = AppText.secondary())
            Spacer(Modifier.height(Tok.Space.xs))
            Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                listOf(1 to "简单", 2 to "中等", 3 to "困难").forEach { (d, label) ->
                    AppChip(text = label, selected = difficulty == d, onClick = { difficulty = d })
                }
            }
            Spacer(Modifier.height(Tok.Space.xl))
            AppButton(
                text = "保存题目",
                onClick = {
                    // 校验放屏幕层：不通过时留在编辑页保留输入，避免异步 toast 后仍关闭页面丢内容
                    val stemTrim = stem.trim()
                    if (stemTrim.isEmpty()) {
                        vm.notifyEmptyStem()
                        return@AppButton
                    }
                    val parsedAnswers = when (type) {
                        QuizQuestion.SHORT_ANSWER -> if (answer.isBlank()) emptyList() else listOf(answer.trim())
                        QuizQuestion.BLANK -> if (answer.isBlank()) emptyList() else listOf(answer.trim())
                        QuizQuestion.TRUE_FALSE -> listOf(answer.trim().uppercase())
                        else -> answer.filter { it in 'A'..'H' || it in 'a'..'h' }
                            .uppercase().map { it.toString() }.distinct()
                    }
                    val model = QuizQuestionModel(
                        questionId = existing?.questionId ?: "QQ-${UUID.randomUUID()}",
                        bankId = bankId,
                        type = type,
                        stem = stemTrim,
                        options = if (type == QuizQuestion.SINGLE || type == QuizQuestion.MULTIPLE) {
                            options.filter { it.text.isNotBlank() }
                        } else {
                            emptyList()
                        },
                        answers = parsedAnswers,
                        analysis = analysis.trim().takeIf { it.isNotBlank() },
                        tags = tags.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() },
                        difficulty = difficulty,
                        source = "MANUAL",
                        sourceHash = existing?.sourceHash,
                        images = existing?.images.orEmpty(),
                        answerImages = existing?.answerImages.orEmpty(),
                    )
                    vm.saveQuestion(state.owner, bankId, model)
                    onBack()
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
