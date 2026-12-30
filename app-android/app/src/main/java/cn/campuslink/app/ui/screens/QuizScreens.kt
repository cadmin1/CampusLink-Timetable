package cn.campuslink.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlin.math.roundToInt
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import cn.campuslink.app.ui.theme.Motion
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Sync
import cn.campuslink.app.ui.theme.AppDialog
import cn.campuslink.app.ui.theme.AppDivider
import cn.campuslink.app.ui.theme.AppListRow
import cn.campuslink.app.ui.theme.AppSheet
import cn.campuslink.app.ui.theme.AppSheetTitle
import cn.campuslink.app.ui.theme.PsyIconBadge
import androidx.compose.ui.unit.sp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import cn.campuslink.app.data.quiz.ChaoxingBankMapper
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
import cn.campuslink.app.ui.theme.AppCollapsingHeader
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

/** 刷题首页（v4 重设计）：固定概览区 + 一体化浅卡片题库区，取消「两层相互遮挡」 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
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
    var actionsBank by remember { mutableStateOf<QuizBank?>(null) }

    val bankCourseGroups = remember(state.banks) {
        state.banks.groupBy { it.boundCourseName?.takeIf { c -> c.isNotBlank() } ?: "未绑定课程" }.toList()
    }
    val visibleBanks = remember(state.banks, bankCourseFilter) {
        if (bankCourseFilter.isBlank()) state.banks
        else state.banks.filter { (it.boundCourseName?.takeIf { c -> c.isNotBlank() } ?: "未绑定课程") == bankCourseFilter }
    }
    val bankListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val accent = AppColor.accent()
    var shareSheetOpen by remember { mutableStateOf(false) }

    // ===================== 一体化分层：静止时面板只占底部 25%，上滑才渐渐分层直到覆盖 =====================
    // - 静止态：面板顶边在屏高 75% 处（露出约 25%），无圆角、无阴影、与页面同底色 ——
    //   看起来和上半部分是一整页，没有「浮层 / 卡片」的接缝；
    // - 上半层内容（标题 + 数据横幅 + 入口 + 学习通生成 + 分享码 + 最近练习）按真实高度铺满到面板顶，
    //   不依赖固定占位，也就不会出现「上半层很空」的留白；
    // - 上滑：面板跟手上升，圆角 0→28dp、阴影 0→18dp、上半部分逐渐退后变淡，直到完全覆盖（cover=1）；
    // - 下拉松手吸附回静止态（25%）；完全覆盖后题库列表才允许自身滚动。
    val density = androidx.compose.ui.platform.LocalDensity.current
    var actualHpx by remember { mutableStateOf(0f) }
    var draggingSheet by remember { mutableStateOf(false) }
    // 是否处于「完全覆盖」档：只在手势结束吸附时更新（拖动过程中不变），
    // 用来决定 Surface 上的 draggable 是否让位给列表滚动 —— 否则拖到一半 draggable 被临时启用会抢走手势
    var sheetFullCover by remember { mutableStateOf(false) }
    var sheetOffset by remember { mutableStateOf(0f) } // 面板顶边 translationY：0 = 完全覆盖，restPx = 静止
    var restPx by remember { mutableStateOf(0f) }
    LaunchedEffect(actualHpx) {
        if (actualHpx > 0f) {
            // 静止浅层：面板顶边在 75% 处（露出 25%），标题行刚好浮在底部悬浮胶囊上方
            restPx = actualHpx * 0.75f
            if (sheetOffset == 0f) sheetOffset = restPx
        }
    }
    val sheetOffsetAnim by animateFloatAsState(
        targetValue = sheetOffset,
        animationSpec = if (draggingSheet) androidx.compose.animation.core.snap() else Motion.gentle(),
        label = "quizSheetOffset",
    )
    // 覆盖进度：0 = 静止一体化，1 = 完全覆盖
    val cover = if (restPx > 0f) (1f - (sheetOffsetAnim / restPx).coerceIn(0f, 1f)) else 0f
    val sheetCorner = (cover * 28f).dp
    val sheetShadow = (cover * 18f).dp
    val bgScale = 1f - cover * 0.04f

    // 松手吸附：速度优先（轻甩直接切档），慢拖则「从当前档往另一档拖过 35% 行程」就切档。
    // 用吸附后的稳定标志 sheetFullCover 做滞回：上滑与下滑各只需 35% 行程，之前要拖满 60%+，手感迟钝。
    val settleSheet: (Float) -> Unit = { velocityY ->
        if (draggingSheet || (sheetOffset != 0f && sheetOffset != restPx)) {
            draggingSheet = false
            val covered = when {
                velocityY < -350f -> true
                velocityY > 350f -> false
                sheetFullCover -> sheetOffset <= restPx * 0.35f
                else -> sheetOffset < restPx * 0.65f
            }
            sheetOffset = if (covered) 0f else restPx
            sheetFullCover = covered
        }
    }

    // 列表滚到顶后继续下拉 → 面板顺势回落（不需要先找把手）
    val sheetNested = remember {
        object : NestedScrollConnection {
            // 列表滚到顶后继续下拉：LazyColumn 无法消费的位移在这里被面板接管
            // （列表已关闭边缘回弹效果，所以 available 能完整传到这里）
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (available.y > 0f && restPx > 0f && sheetOffset < restPx) {
                    val delta = available.y.coerceAtMost(restPx - sheetOffset)
                    if (delta > 0f) {
                        draggingSheet = true
                        sheetOffset += delta
                        return Offset(0f, delta)
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                settleSheet(available.y)
                return Velocity.Zero
            }
        }
    }

    // 拖动面板：跟手移动 + 松手吸附（见 settleSheet）
    val onSheetDrag: (Float) -> Unit = { delta ->
        draggingSheet = true
        val next = (sheetOffset + delta).coerceIn(0f, restPx)
        if (next != sheetOffset) sheetOffset = next
    }

    Box(
        modifier
            .fillMaxSize()
            .background(AppColor.page())
            .onGloballyPositioned { actualHpx = it.size.height.toFloat() },
    ) {
        // ---------------- 上半层：刷题概览与入口（填满到面板顶，不留大片空白）----------------
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = bgScale
                    scaleY = bgScale
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.25f)
                    alpha = 1f - cover * 0.55f
                },
        ) {
            LazyColumn(
                state = rememberLazyListState(),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 96.dp),
            ) {
                item(key = "header") {
                    AppCollapsingHeader(
                        title = "刷题",
                        subtitle = if (state.loggedIn) "已登录 · 云端题库已同步" else "离线可用 · 数据保存在本机",
                        collapseFraction = 0f,
                        actions = {
                            if (state.loggedIn) {
                                AppButton(
                                    text = if (state.busy) "同步中" else "同步",
                                    onClick = { vm.syncNow() },
                                    kind = AppButtonKind.Text,
                                    enabled = !state.busy,
                                )
                            }
                            Spacer(Modifier.width(Tok.Space.xs))
                        },
                    )
                }
                item(key = "hero") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = Tok.Space.page)) {
                        // 数据横幅：今日已刷 / 正确率 / 待复习错题
                        Surface(shape = Tok.Radii.lgShape, color = AppColor.accent()) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = Tok.Space.lg, vertical = Tok.Space.md),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                QuizHeroStat(Modifier.weight(1f), "今日已刷", "${state.todayAnswered}", "题")
                                QuizHeroDivider()
                                QuizHeroStat(Modifier.weight(1f), "今日正确率", if (state.todayAnswered == 0) "—" else "${state.todayCorrect * 100 / state.todayAnswered}%", "")
                                QuizHeroDivider()
                                QuizHeroStat(Modifier.weight(1f), "待复习错题", "${state.wrongItems.size}", "题")
                            }
                        }
                        Spacer(Modifier.height(Tok.Space.sm))
                        // 四个轻入口
                        Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                            CompactActionChip(Modifier.weight(1f), Icons.Rounded.Cancel, AppColor.warning(), "错题本", "${state.wrongItems.size} 题", onOpenWrongBook)
                            CompactActionChip(Modifier.weight(1f), Icons.Rounded.CloudDownload, AppColor.accent(), "公共题库", "云端题库", onOpenPublicBanks)
                            CompactActionChip(Modifier.weight(1f), Icons.AutoMirrored.Rounded.MenuBook, AppColor.success(), "学习模式", "全部题库", { onOpenStudy("") })
                            CompactActionChip(Modifier.weight(1f), Icons.Rounded.Description, AppColor.warning(), "格式示例", "导入模板", { showFormatDialog = true })
                        }
                        Spacer(Modifier.height(Tok.Space.sm))
                        // 学习通生成入口（唯一强 CTA）
                        Surface(
                            shape = Tok.Radii.mdShape,
                            color = AppColor.accentSubtle(),
                            border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.accent().copy(alpha = 0.22f)),
                            modifier = Modifier.fillMaxWidth().pressableClick(onClick = onOpenChaoxingGenerate),
                        ) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = Tok.Space.lg, vertical = Tok.Space.md), verticalAlignment = Alignment.CenterVertically) {
                                PsyIconBadge(icon = Icons.Rounded.AutoAwesome, tint = accent, size = 40.dp)
                                Spacer(Modifier.width(Tok.Space.md))
                                Column(Modifier.weight(1f)) {
                                    Text("从学习通作业 / 考试生成题库", style = Tok.TypeScale.headline.copy(fontSize = 15.sp), color = AppText.primary(), maxLines = 1)
                                    Text("自动抓题与答案 · 增量更新", style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 1)
                                }
                                Box(
                                    Modifier
                                        .heightIn(min = 32.dp)
                                        .background(accent, Tok.Radii.mdShape)
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("去生成", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = AppColor.onAccent(), maxLines = 1)
                                }
                            }
                        }
                        // 分享码导入：页面上只留一行轻入口，点开二级底部弹窗再输入（保持首页清爽）
                        Spacer(Modifier.height(Tok.Space.sm))
                        Surface(
                            shape = Tok.Radii.mdShape,
                            color = AppColor.surface(),
                            border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth().pressableClick(onClick = { shareSheetOpen = true }),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = Tok.Space.lg, vertical = Tok.Space.sm + 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PsyIconBadge(icon = Icons.Rounded.QrCode2, tint = accent, size = 32.dp)
                                Spacer(Modifier.width(Tok.Space.md))
                                Column(Modifier.weight(1f)) {
                                    Text("通过分享码导入题库", style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.Medium), color = AppText.primary(), maxLines = 1)
                                    Text("输入同学给的 8 位分享码", style = Tok.TypeScale.caption, color = AppText.tertiary(), maxLines = 1)
                                }
                                Text("输入 ›", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = accent)
                            }
                        }
                        if (state.resumablePractice) {
                            Spacer(Modifier.height(Tok.Space.sm))
                            Surface(
                                shape = Tok.Radii.mdShape,
                                color = AppColor.success().copy(alpha = 0.12f),
                                modifier = Modifier.fillMaxWidth().pressableClick(onClick = onResumePractice),
                            ) {
                                Row(Modifier.fillMaxWidth().padding(Tok.Space.lg), verticalAlignment = Alignment.CenterVertically) {
                                    Text("▶ 继续上次练习", style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.SemiBold), color = AppColor.success(), modifier = Modifier.weight(1f))
                                    Text("继续 ›", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = AppColor.success())
                                }
                            }
                        }
                        Spacer(Modifier.height(Tok.Space.sm))
                    }
                }
                // 最近练习记录：让上半层有真实内容可填，而不是留白
                val recent = state.recentSessions.filter { it.finishedAt != null }.take(3)
                if (recent.isNotEmpty()) {
                    item(key = "recent") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = Tok.Space.page)) {
                            Row(Modifier.fillMaxWidth().padding(bottom = Tok.Space.xs), verticalAlignment = Alignment.CenterVertically) {
                                Text("最近练习", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = AppText.secondary(), modifier = Modifier.weight(1f))
                                Text("共 ${state.recentSessions.size} 次", style = Tok.TypeScale.micro, color = AppText.tertiary())
                            }
                            recent.forEach { s ->
                                val bankName = state.banks.firstOrNull { it.bankId == s.bankId }?.name ?: "题库"
                                val modeLabel = when (s.mode) {
                                    QuizSession.MODE_RANDOM -> "随机练习"
                                    QuizSession.MODE_WRONG_BOOK -> "错题重练"
                                    else -> "顺序练习"
                                }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(bankName, style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Medium), color = AppText.primary(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("$modeLabel · 共 ${s.totalCount} 题", style = Tok.TypeScale.micro, color = AppText.tertiary(), maxLines = 1)
                                    }
                                    Text(
                                        "${s.correctCount}/${s.totalCount}",
                                        style = Tok.TypeScale.caption.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold),
                                        color = if (s.totalCount > 0 && s.correctCount * 2 >= s.totalCount) AppColor.success() else AppColor.warning(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---------------- 下半层：静止时与页面一体，上滑时长出圆角与阴影 ----------------
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { translationY = sheetOffsetAnim }
                .nestedScroll(sheetNested)
                // 用 draggable 接管纵向拖动：手指在面板任意位置上下滑都能跟手，
                // 展开后列表已滚到顶时继续下拉也由它把面板拉回浅层（不依赖把手）
                .draggable(
                    state = rememberDraggableState(onSheetDrag),
                    orientation = Orientation.Vertical,
                    // 完全覆盖档下把手势让给 LazyColumn（滚到顶后由嵌套滚动桥接管下拉回落）；
                    // 用吸附后的稳定标志而不是实时 cover，避免拖到一半被重新启用的 draggable 抢走手势
                    enabled = !sheetFullCover,
                    onDragStopped = { velocityY -> settleSheet(velocityY) },
                ),
            shape = RoundedCornerShape(topStart = sheetCorner, topEnd = sheetCorner),
            color = AppColor.page(),
            shadowElevation = sheetShadow,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(AppColor.page(), RoundedCornerShape(topStart = sheetCorner, topEnd = sheetCorner)),
            ) {
                // 顶部可拖拽区（把手 + 标题行）：展开后从这个区域下滑也能直接收回浅层
                Column(
                    Modifier
                        .fillMaxWidth()
                        .draggable(
                            state = rememberDraggableState(onSheetDrag),
                            orientation = Orientation.Vertical,
                            onDragStopped = { velocityY -> settleSheet(velocityY) },
                        ),
                ) {
                // 把手：随分层进度淡入（静止时没有浮层接缝，只留一句轻提示）
                Box(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = cover }
                        .padding(top = Tok.Space.xs, bottom = 2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.width(40.dp).height(4.dp)
                            .background(AppText.tertiary().copy(alpha = 0.35f), RoundedCornerShape(999.dp)),
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Tok.Space.page)
                        .padding(top = 2.dp, bottom = Tok.Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("我的题库", style = Tok.TypeScale.headline.copy(fontSize = 17.sp), color = AppText.primary())
                        Text(
                            if (state.banks.isEmpty()) "上滑查看全部 · 从学习通生成或手动新建"
                            else "${state.banks.size} 个题库 · ${state.banks.sumOf { state.questionCounts[it.bankId] ?: 0 }} 题 · 上滑展开",
                            style = Tok.TypeScale.caption,
                            color = AppText.tertiary(),
                        )
                    }
                    // 展开后给一个「收起」按钮：一键回到一级页面，不用费力找把手
                    if (cover > 0.05f) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(AppColor.inset())
                                .pressableClick(onClick = { sheetOffset = restPx; sheetFullCover = false }, pressedScale = 0.94f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "收起我的题库",
                                tint = AppText.secondary(),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.width(Tok.Space.sm))
                    }
                    Box(
                        Modifier
                            .heightIn(min = 36.dp)
                            .background(accent, Tok.Radii.mdShape)
                            .pressableClick(onClick = { createDialog = true })
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+ 新建题库", style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Bold), color = AppColor.onAccent())
                    }
                }
                }
                // 课程筛选只在展开到一定高度后出现：静止浅层只露标题行，不把筛选条挤到胶囊下面
                if (bankCourseGroups.size > 1 && cover > 0.35f) {
                    androidx.compose.foundation.lazy.LazyRow(
                        contentPadding = PaddingValues(horizontal = Tok.Space.page, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                    ) {
                        item { FilterPill("全部 (${state.banks.size})", bankCourseFilter.isBlank()) { bankCourseFilter = "" } }
                        items(bankCourseGroups.size, key = { idx -> bankCourseGroups[idx].first }) { idx ->
                            val (course, list) = bankCourseGroups[idx]
                            FilterPill("$course (${list.size})", bankCourseFilter == course) { bankCourseFilter = course }
                        }
                    }
                    Spacer(Modifier.height(Tok.Space.xs))
                }

                if (state.banks.isEmpty()) {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            // 与题库列表一致：静止浅层只露标题行，上滑后才渐显空态卡片
                            .graphicsLayer { alpha = ((cover - 0.12f) / 0.25f).coerceIn(0f, 1f) }
                            .verticalScroll(rememberScrollState())
                            .padding(Tok.Space.page),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(shape = Tok.Radii.lgShape, color = AppColor.surface(), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth().padding(Tok.Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
                                PsyIconBadge(icon = Icons.AutoMirrored.Rounded.MenuBook, tint = accent, size = 48.dp)
                                Spacer(Modifier.height(Tok.Space.md))
                                Text("还没有题库", style = Tok.TypeScale.title.copy(fontSize = 18.sp), color = AppText.primary())
                                Spacer(Modifier.height(Tok.Space.xs))
                                Text("从学习通生成或手动新建你的第一个题库", style = Tok.TypeScale.callout, color = AppText.secondary())
                                Spacer(Modifier.height(Tok.Space.lg))
                                AppButton("从学习通生成", onClick = onOpenChaoxingGenerate, modifier = Modifier.fillMaxWidth())
                                Spacer(Modifier.height(Tok.Space.sm))
                                AppButton("+ 新建空题库", onClick = { createDialog = true }, modifier = Modifier.fillMaxWidth(), kind = AppButtonKind.Secondary)
                            }
                        }
                    }
                } else {
                    // 关闭列表的边缘回弹效果：滚到顶后继续下拉的位移留给「把面板拉回浅层」
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.foundation.LocalOverscrollConfiguration provides null,
                    ) {
                    androidx.compose.foundation.lazy.LazyColumn(
                        state = bankListState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            // 静止浅层只露标题行；开始上滑后列表才渐显，避免半个卡片卡在胶囊下面
                            .graphicsLayer { alpha = ((cover - 0.12f) / 0.25f).coerceIn(0f, 1f) },
                        // 用吸附后的稳定标志：拖动拉回过程中不能中途翻转，否则滚动会把手势打断
                        userScrollEnabled = sheetFullCover,
                        contentPadding = PaddingValues(
                            start = Tok.Space.page,
                            end = Tok.Space.page,
                            top = Tok.Space.xs,
                            bottom = 96.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                    ) {
                        items(visibleBanks, key = { it.bankId }) { bank ->
                            BankCardV3(
                                bank = bank,
                                count = state.questionCounts[bank.bankId] ?: 0,
                                progress = state.practiceProgress[bank.bankId],
                                onStart = { onStartPractice(bank.bankId, QuizSession.MODE_SEQUENTIAL) },
                                onStudy = { onOpenStudy(bank.bankId) },
                                onOpenBank = { onOpenBank(bank.bankId) },
                                onMore = { actionsBank = bank },
                                onRegenerate = {
                                    vm.regenerateBank(bank)
                                    onOpenChaoxingGenerate()
                                },
                                onBindCourse = { newCourse ->
                                    vm.bindBankCourse(bank, newCourse)
                                    if (bankCourseFilter.isNotBlank() && bankCourseFilter != (newCourse ?: "未绑定课程")) bankCourseFilter = ""
                                },
                            )
                        }
                    }
                    }
                }
            }
        }
    }

    // 分享码导入二级弹窗：输入 8 位分享码 → 导入副本（首页只留一行入口，弹窗里专心输入）
    if (shareSheetOpen) {
        AppSheet(onDismiss = { shareSheetOpen = false }) {
            AppSheetTitle(
                text = "通过分享码导入题库",
                subtitle = "输入同学分享给你的 8 位分享码，导入一份题库副本",
            )
            AppField(
                value = state.shareCode,
                onValueChange = vm::setShareCode,
                label = "",
                placeholder = "输入 8 位分享码",
                modifier = Modifier.fillMaxWidth(),
            )
            state.shareSuccess?.let {
                Spacer(Modifier.height(Tok.Space.sm))
                AppCallout(text = it, kind = CalloutKind.Success)
            }
            state.shareError?.let {
                Spacer(Modifier.height(Tok.Space.sm))
                AppCallout(text = it, kind = CalloutKind.Error)
            }
            Spacer(Modifier.height(Tok.Space.lg))
            AppButton(
                text = if (state.busy) "导入中" else "导入题库",
                onClick = { vm.importByShareCode() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.busy && state.shareCode.isNotBlank(),
                loading = state.busy,
                kind = AppButtonKind.Primary,
            )
            Spacer(Modifier.height(Tok.Space.sm))
        }
    }

    // 题库「更多」底部弹层：把原来一排 11 个胶囊全部收进这里
    val currentActionsBank = actionsBank
    if (currentActionsBank != null) {
        val bank = state.banks.firstOrNull { it.bankId == currentActionsBank.bankId } ?: currentActionsBank
        AppSheet(onDismiss = { actionsBank = null }) {
            Text(bank.name, style = Tok.TypeScale.title, color = AppText.primary(), maxLines = 2)
            Text("${state.questionCounts[bank.bankId] ?: 0} 题 · ${bankVisibilityLabel(bank.visibility)}" + (bank.boundCourseName?.let { " · 绑定：$it" } ?: ""), style = Tok.TypeScale.caption, color = AppText.secondary())
            Spacer(Modifier.height(Tok.Space.lg))
            AppButton("开始顺序刷题", onClick = { actionsBank = null; onStartPractice(bank.bankId, QuizSession.MODE_SEQUENTIAL) }, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(Tok.Space.sm))
            AppButton("随机练习", onClick = { actionsBank = null; onStartPractice(bank.bankId, QuizSession.MODE_RANDOM) }, modifier = Modifier.fillMaxWidth(), kind = AppButtonKind.Secondary)
            Spacer(Modifier.height(Tok.Space.md))
            AppDivider()
            AppListRow("导入题目文件", subtitle = "CSV / XLSX / PDF / DOCX", onClick = { actionsBank = null; onOpenImport(bank.bankId) })
            AppListRow("编辑信息 / 绑定课程", subtitle = bank.boundCourseName ?: "未绑定课程", onClick = { actionsBank = null; renameBank = bank })
            AppListRow("分享题库", subtitle = "生成 8 位分享码给同学", onClick = {
                actionsBank = null
                vm.shareBank(bank.bankId)
                shareDialog = true
            })
            if (bank.ownerUserId != QuizBank.LOCAL_OWNER) {
                AppListRow(if (bank.visibility == QuizBank.PUBLIC) "从公共题库下架" else "发布到公共题库", onClick = {
                    actionsBank = null
                    if (bank.visibility == QuizBank.PUBLIC) vm.unpublishBank(bank.bankId) else vm.publishBank(bank.bankId)
                })
            }
            if (!state.practiceProgress[bank.bankId].isNullOrBlank()) {
                AppListRow("重置刷题进度", onClick = { actionsBank = null; resetBank = bank })
            }
            AppListRow("删除题库", onClick = { actionsBank = null; deleteBank = bank })
            Spacer(Modifier.height(Tok.Space.sm))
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
        ShareDialog(
            share = state.exportShare,
            error = state.shareError,
            onDismiss = {
                shareDialog = false
                vm.clearExportShare()
            },
            onRevoke = {
                state.exportShare?.let { vm.revokeShare(it.shareId) }
                vm.clearExportShare()
                shareDialog = false
            },
        )
    }
    resetBank?.let { bank ->
        AppDialog(
            onDismissRequest = { resetBank = null },
            title = { Text("重置刷题进度") },
            text = { Text("确定清除「${bank.name}」的全部刷题进度吗？题目、错题与作答记录不会删除。") },
            confirmButton = {
                AppButton("重置", onClick = { vm.resetBankProgress(bank.bankId); resetBank = null }, kind = AppButtonKind.Danger)
            },
            dismissButton = {
                AppButton("取消", onClick = { resetBank = null }, kind = AppButtonKind.Text)
            },
        )
    }
    deleteBank?.let { bank ->
        AppDialog(
            onDismissRequest = { deleteBank = null },
            title = { Text("删除题库") },
            text = { Text("确定删除「${bank.name}」吗？题库内题目与错题会一并删除。") },
            confirmButton = {
                AppButton("删除", onClick = { vm.deleteBank(bank); deleteBank = null }, kind = AppButtonKind.Danger)
            },
            dismissButton = {
                AppButton("取消", onClick = { deleteBank = null }, kind = AppButtonKind.Text)
            },
        )
    }
    if (showFormatDialog) {
        FormatSampleDialog(onDismiss = { showFormatDialog = false })
    }
}

@Composable
private fun QuizHeroStat(modifier: Modifier, label: String, value: String, suffix: String) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Tok.TypeScale.title.copy(fontSize = 22.sp, lineHeight = 26.sp, fontFeatureSettings = "tnum"), color = AppColor.onAccent())
            if (suffix.isNotEmpty()) {
                Text(" $suffix", style = Tok.TypeScale.caption, color = AppColor.onAccent().copy(alpha = 0.85f), modifier = Modifier.padding(bottom = 2.dp))
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(label, style = Tok.TypeScale.caption, color = AppColor.onAccent().copy(alpha = 0.88f), maxLines = 1)
    }
}

@Composable
private fun QuizHeroDivider() {
    Box(Modifier.width(1.dp).height(32.dp).background(AppColor.onAccent().copy(alpha = 0.25f)))
}

@Composable
private fun CompactActionChip(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier.heightIn(min = 76.dp).pressableClick(onClick = onClick, pressedScale = 0.98f),
        shape = Tok.Radii.mdShape,
        color = AppColor.surface(),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Tok.Space.sm, vertical = Tok.Space.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(Tok.Space.xs))
            Text(title, style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold), color = AppText.primary(), maxLines = 1)
            Text(subtitle, style = Tok.TypeScale.micro, color = AppText.tertiary(), maxLines = 1)
        }
    }
}

@Composable
private fun FilterPill(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .heightIn(min = 34.dp)
            .background(if (selected) AppColor.accent() else AppColor.inset(), Tok.Radii.mdShape)
            .pressableClick(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Tok.TypeScale.caption.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal), color = if (selected) AppColor.onAccent() else AppText.secondary(), maxLines = 1)
    }
}

/**
 * 题库卡片（克制、纸质卡片质感，去 AI 化）：
 * - 不再使用左侧彩色色条 + 强调胶囊 + 渐变，改为干净的白色卡片 + 细描边 + 左侧 3dp 低饱和课程色竖线（细线更克制）；
 * - 信息层级：标题 15sp SemiBold / 元信息 12sp 次要色 / 主按钮一个实心主色 + 次按钮轻描边；
 * - 「同步更新学习通来源」改为与正文同一字阶体系（12sp Normal，不使用 Medium/SemiBold 混排），
 *   图标 14dp 与文字垂直居中对齐，颜色为次要色+主色文字，不再与卡片按钮争抢字重。
 */
@Composable
private fun BankCardV3(
    bank: QuizBank,
    count: Int,
    progress: String?,
    onStart: () -> Unit,
    onStudy: () -> Unit,
    onOpenBank: () -> Unit,
    onMore: () -> Unit,
    onRegenerate: () -> Unit,
    onBindCourse: (String?) -> Unit,
) {
    val accent = cn.campuslink.app.ui.theme.CoursePalette.hueOf(bank.boundCourseName ?: bank.name, dark = false)
    Surface(
        shape = Tok.Radii.lgShape,
        color = AppColor.surface(),
        border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            // 左侧细色条：低饱和课程色竖线，克制不抢眼
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(accent.copy(alpha = 0.55f)),
            )
            Column(Modifier.weight(1f).padding(horizontal = Tok.Space.lg, vertical = Tok.Space.md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f).pressableClick(onClick = onOpenBank, pressedScale = 0.99f),
                    ) {
                        Text(
                            bank.name,
                            style = Tok.TypeScale.headline.copy(fontSize = 15.sp),
                            color = AppText.primary(),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "$count 题",
                                style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                color = AppText.secondary(),
                            )
                            if (!progress.isNullOrBlank()) {
                                Text(
                                    "已刷 $progress",
                                    style = Tok.TypeScale.caption.copy(fontFeatureSettings = "tnum"),
                                    color = AppColor.success(),
                                )
                            }
                            if (bank.visibility == QuizBank.PUBLIC) {
                                Text("已公开", style = Tok.TypeScale.caption, color = AppColor.warning())
                            }
                        }
                        bank.boundCourseName?.takeIf { it.isNotBlank() }?.let { course ->
                            Spacer(Modifier.height(2.dp))
                            Text(course, style = Tok.TypeScale.caption, color = AppText.tertiary(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    // 「更多」图标按钮：48dp 触控区 + 语义描述
                    AppIconButton(
                        icon = Icons.Rounded.MoreHoriz,
                        contentDescription = "题库更多操作",
                        onClick = onMore,
                        tint = AppText.tertiary(),
                    )
                }

                if (!bank.sourceKey.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    // 同步更新来源：与卡片次要信息同一字阶，避免字体/字重冲突
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .pressableClick(onClick = onRegenerate, pressedScale = 0.98f)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Sync,
                            contentDescription = null,
                            tint = AppText.tertiary(),
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            "同步更新学习通来源",
                            style = Tok.TypeScale.caption,
                            color = AppText.secondary(),
                            maxLines = 1,
                        )
                    }
                }

                Spacer(Modifier.height(Tok.Space.sm))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactCardButton(
                        text = if (progress.isNullOrBlank()) "开始刷题" else "继续答题",
                        onClick = onStart,
                        primary = true,
                    )
                    CompactCardButton(
                        text = "学习模式",
                        onClick = onStudy,
                        primary = false,
                    )
                }
            }
        }
    }
}


/**
 * 卡片内紧凑按钮（40dp 高、14sp、12dp 圆角），避免「开始刷题」在卡片里过大笨重。
 */
@Composable
private fun CompactCardButton(
    text: String,
    onClick: () -> Unit,
    primary: Boolean,
) {
    val bg = if (primary) AppColor.accent() else AppColor.accentSubtle()
    val fg = if (primary) AppColor.onAccent() else AppColor.accent()
    Surface(shape = RoundedCornerShape(12.dp), color = bg) {
        Box(
            Modifier
                .heightIn(min = 40.dp)
                .pressableClick(onClick = onClick, pressedScale = 0.97f)
                .padding(horizontal = 18.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1)
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    hint: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = Tok.Space.lg, bottom = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = Tok.TypeScale.headline, color = AppText.primary(), modifier = Modifier.weight(1f))
        if (!hint.isNullOrBlank()) {
            Text(hint, style = Tok.TypeScale.caption, color = AppText.tertiary(), modifier = Modifier.padding(end = Tok.Space.sm))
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
        androidx.compose.foundation.lazy.LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = Tok.Space.page, end = Tok.Space.page, top = Tok.Space.sm, bottom = Tok.Space.xxl),
        ) {
            item(key = "search") {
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
            }
            // 搜索/刷新时保留已有列表，只在顶部显示细进度条
            if (state.publicLoading && state.publicBanks.isNotEmpty()) {
                item(key = "progress") {
                    androidx.compose.material3.LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = AppColor.accent(),
                        trackColor = AppColor.separator(),
                    )
                    Spacer(Modifier.height(Tok.Space.xs))
                }
            }
            when {
                state.publicError != null && state.publicBanks.isEmpty() -> {
                    item(key = "error") {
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
                }
                state.publicLoading && state.publicBanks.isEmpty() -> {
                    item(key = "loading") {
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
                }
                state.publicBanks.isEmpty() -> {
                    item(key = "empty") {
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
                }
                else -> {
                    state.publicError?.let {
                        item(key = "warn") {
                            AppCallout(text = "刷新失败：$it", kind = CalloutKind.Warning)
                            Spacer(Modifier.height(Tok.Space.xs))
                        }
                    }
                    item(key = "count-header") {
                        Text(
                            "共 ${state.publicBanks.size} 个公共题库",
                            style = Tok.TypeScale.caption,
                            color = AppText.tertiary(),
                            modifier = Modifier.padding(bottom = Tok.Space.sm, start = 2.dp),
                        )
                    }
                    items(state.publicBanks, key = { it.bankId }) { bank ->
                        val importedIds = vm.importedPublicBankIds()
                        PublicBankCard(
                            bank = bank,
                            imported = bank.bankId in importedIds,
                            busy = state.importingPublicId == bank.bankId,
                            onPreview = { vm.previewPublicBank(bank.bankId) },
                            onImport = {
                                vm.importPublicBank(bank.bankId) { newId ->
                                    if (newId != null) onImported(newId)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    // 题库预览：新版底部弹层（搜索 / 题型筛选 / 答案显隐 / 导出 / 底部固定操作栏）
    state.publicPreview?.let { preview ->
        PublicBankPreviewSheet(
            preview = preview,
            importing = state.importingPublicId == preview.bankId,
            onDismiss = { vm.dismissPublicPreview() },
            onImport = {
                vm.importPublicBank(preview.bankId) { newId ->
                    if (newId != null) onImported(newId)
                }
            },
            onExport = { format -> vm.exportPublicPreviewContent(format) },
            suggestedFileName = preview.name.ifBlank { "公共题库预览" },
        )
    }
}

/**
 * 新版题库预览底部弹层。
 *
 * 相比原来的白卡小 Dialog：
 * - 大圆角底部弹层（80% 屏高），看得清题目；底部操作栏固定在屏幕最下方，不被题目列表推走；
 * - 顶部元信息行显示题数与加载状态；支持按题型筛选、关键词搜索题干/选项/答案；
 * - 「显示答案」开关：默认展示答案（预览题库时用户就是要看内容），想自测可一键隐藏；
 * - 每张题卡：题号 + 题型胶囊标签 + 题干 + 选项（正确选项浅绿高亮，隐藏答案时不标）+ 答案与解析区块；
 * - 支持直接导出 CSV / TXT（不用先加入我的题库）。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun PublicBankPreviewSheet(
    preview: PublicBankPreview,
    importing: Boolean,
    onDismiss: () -> Unit,
    onImport: () -> Unit,
    onExport: (String) -> String,
    suggestedFileName: String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var typeFilter by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var showAnswers by remember { mutableStateOf(true) }
    var exportMsg by remember { mutableStateOf<String?>(null) }
    var pendingExport by remember { mutableStateOf<Pair<String, String>?>(null) } // Pair(格式, 文件名)

    fun writeExport(format: String, content: String, name: String, uri: android.net.Uri?) {
        if (uri == null) return
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: error("无法打开输出流")
            }.isSuccess
            exportMsg = if (ok) "已导出「$name」" else "导出失败，请换个位置重试"
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        pendingExport?.let { (fmt, name) ->
            writeExport(fmt, onExport(fmt), name, uri)
        }
        pendingExport = null
    }
    val txtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        pendingExport?.let { (fmt, name) ->
            writeExport(fmt, onExport(fmt), name, uri)
        }
        pendingExport = null
    }

    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = AppColor.raised(),
    ) {
        Column(
            Modifier
                .fillMaxHeight(0.88f)
                .fillMaxWidth(),
        ) {
            // ---------- 顶部标题与元信息 ----------
            Column(Modifier.fillMaxWidth().padding(horizontal = Tok.Space.page)) {
                Text(
                    preview.name.ifBlank { "题库预览" },
                    style = Tok.TypeScale.title.copy(fontSize = 19.sp),
                    color = AppText.primary(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                preview.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Spacer(Modifier.height(4.dp))
                    Text(desc, style = Tok.TypeScale.caption, color = AppText.secondary(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(Tok.Space.sm))
                // 统计行 + 显示答案开关
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            preview.loading -> "正在读取题目…"
                            preview.error != null -> "加载失败"
                            else -> "共 ${preview.questions.size} 题"
                        },
                        style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                        color = AppText.secondary(),
                        modifier = Modifier.weight(1f),
                    )
                    // 显示/隐藏答案切换胶囊
                    Box(
                        Modifier
                            .heightIn(min = 32.dp)
                            .background(
                                if (showAnswers) AppColor.accentSubtle() else AppColor.inset(),
                                RoundedCornerShape(999.dp),
                            )
                            .pressableClick(onClick = { showAnswers = !showAnswers }, pressedScale = 0.95f)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (showAnswers) "隐藏答案" else "显示答案",
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Medium),
                            color = if (showAnswers) AppColor.accent() else AppText.secondary(),
                        )
                    }
                }
                Spacer(Modifier.height(Tok.Space.sm))

                // 搜索框（紧凑） + 题型筛选胶囊
                AppField(
                    value = query,
                    onValueChange = { query = it },
                    label = "",
                    placeholder = "搜索题干 / 选项 / 答案",
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Tok.Space.xs))
                val typeOptions = listOf(
                    "" to "全部",
                    QuizQuestion.SINGLE to "单选",
                    QuizQuestion.MULTIPLE to "多选",
                    QuizQuestion.TRUE_FALSE to "判断",
                    QuizQuestion.BLANK to "填空",
                    QuizQuestion.SHORT_ANSWER to "简答",
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                ) {
                    typeOptions.forEach { (t, label) ->
                        FilterPill(label, typeFilter == t) { typeFilter = t }
                    }
                }
            }

            // ---------- 中间可滚动题目列表 ----------
            val filtered = preview.questions.filter { q ->
                (typeFilter.isBlank() || q.type == typeFilter) &&
                    (query.isBlank() || q.stem.contains(query, ignoreCase = true) ||
                        q.answers.joinToString("").contains(query, ignoreCase = true) ||
                        q.options.any { it.text.contains(query, ignoreCase = true) })
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    preview.loading -> {
                        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            androidx.compose.material3.CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.5.dp,
                                color = AppColor.accent(),
                            )
                            Spacer(Modifier.height(Tok.Space.sm))
                            Text("正在加载题目内容…", style = Tok.TypeScale.caption, color = AppText.secondary())
                        }
                    }
                    preview.error != null -> {
                        Column(Modifier.fillMaxSize().padding(Tok.Space.page), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            AppCallout(text = preview.error, kind = CalloutKind.Error)
                        }
                    }
                    filtered.isEmpty() -> {
                        Column(Modifier.fillMaxSize().padding(Tok.Space.page), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text(
                                if (preview.questions.isEmpty()) "这个题库里还没有题目" else "没有匹配筛选条件的题目",
                                style = Tok.TypeScale.callout,
                                color = AppText.secondary(),
                            )
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = Tok.Space.page, vertical = Tok.Space.xs),
                            verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                        ) {
                            itemsIndexed(filtered, key = { _, q -> q.questionId }) { i, q ->
                                val realNo = preview.questions.indexOfFirst { it.questionId == q.questionId }.let { idx -> if (idx >= 0) idx + 1 else i + 1 }
                                PreviewQuestionCard(index = realNo, q = q, showAnswers = showAnswers)
                            }
                        }
                    }
                }
            }

            // ---------- 底部固定操作栏 ----------
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(AppColor.raised())
                    .padding(horizontal = Tok.Space.page, vertical = Tok.Space.sm)
                    .navigationBarsPadding(),
            ) {
                exportMsg?.let {
                    Text(it, style = Tok.TypeScale.caption, color = AppColor.success(), modifier = Modifier.padding(bottom = 4.dp))
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 导出 CSV / TXT（紧凑胶囊按钮，固定宽度）
                    Box(
                        Modifier
                            .heightIn(min = 44.dp)
                            .widthIn(min = 86.dp)
                            .background(AppColor.inset(), Tok.Radii.mdShape)
                            .pressableClick(
                                onClick = {
                                    if (preview.questions.isNotEmpty()) {
                                        val fn = cn.campuslink.app.data.quiz.QuizExport.safeFileName(suggestedFileName, "csv")
                                        pendingExport = "CSV" to fn
                                        csvLauncher.launch(fn)
                                    }
                                },
                                enabled = preview.questions.isNotEmpty(),
                                pressedScale = 0.96f,
                            )
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "导出 CSV",
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = if (preview.questions.isNotEmpty()) AppText.secondary() else AppText.tertiary(),
                        )
                    }
                    Box(
                        Modifier
                            .heightIn(min = 44.dp)
                            .widthIn(min = 82.dp)
                            .background(AppColor.inset(), Tok.Radii.mdShape)
                            .pressableClick(
                                onClick = {
                                    if (preview.questions.isNotEmpty()) {
                                        val fn = cn.campuslink.app.data.quiz.QuizExport.safeFileName(suggestedFileName, "txt")
                                        pendingExport = "TXT" to fn
                                        txtLauncher.launch(fn)
                                    }
                                },
                                enabled = preview.questions.isNotEmpty(),
                                pressedScale = 0.96f,
                            )
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "导出 TXT",
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = if (preview.questions.isNotEmpty()) AppText.secondary() else AppText.tertiary(),
                        )
                    }
                    if (preview.alreadyImported) {
                        AppButton(
                            text = "已在题库中",
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                            kind = AppButtonKind.Secondary,
                        )
                    } else {
                        AppButton(
                            text = "加入我的题库",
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

/** 预览列表里的单道题卡片：排版清爽，正确选项高亮，答案与解析独立区块 */
@Composable
private fun PreviewQuestionCard(index: Int, q: QuizQuestionModel, showAnswers: Boolean) {
    val answerSet = q.answers.map { it.trim().uppercase() }.toSet()
    Surface(
        shape = Tok.Radii.mdShape,
        color = AppColor.surface(),
        border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(Tok.Space.md)) {
            // 题号 + 题型胶囊
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$index",
                    style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Bold),
                    color = AppColor.accent(),
                )
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .background(AppColor.accentSubtle(), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(quizTypeLabel(q.type), style = Tok.TypeScale.micro, color = AppColor.accent())
                }
                Spacer(Modifier.weight(1f))
                if (q.answers.none { it.isNotBlank() }) {
                    Text("暂无标准答案", style = Tok.TypeScale.micro, color = AppColor.warning())
                }
            }
            Spacer(Modifier.height(Tok.Space.xs))
            Text(q.stem, style = Tok.TypeScale.body, color = AppText.primary())
            QuizQuestionImages(q.images)

            if (q.options.isNotEmpty()) {
                Spacer(Modifier.height(Tok.Space.sm))
                q.options.forEach { opt ->
                    val isCorrect = showAnswers && answerSet.contains(opt.id.trim().uppercase())
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .background(
                                if (isCorrect) AppColor.success().copy(alpha = 0.09f) else Color.Transparent,
                                RoundedCornerShape(8.dp),
                            )
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            opt.id,
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isCorrect) AppColor.success() else AppText.secondary(),
                            modifier = Modifier.width(22.dp),
                        )
                        Text(
                            opt.text,
                            style = Tok.TypeScale.callout,
                            color = if (isCorrect) AppText.primary() else AppText.secondary(),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (showAnswers && q.answers.any { it.isNotBlank() } || (showAnswers && q.answerImages.isNotEmpty())) {
                Spacer(Modifier.height(Tok.Space.sm))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(AppColor.success().copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                        .padding(horizontal = Tok.Space.sm, vertical = Tok.Space.sm - 2.dp),
                ) {
                    if (q.answers.any { it.isNotBlank() }) {
                        Text(
                            "答案：${studyAnswerText(q)}",
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.Medium),
                            color = AppColor.success(),
                        )
                    }
                    if (!q.analysis.isNullOrBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text("解析：${q.analysis}", style = Tok.TypeScale.caption, color = AppText.secondary())
                    }
                    QuizQuestionImages(q.answerImages)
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
    // 为什么重排：
    // 1. 原卡片右侧放 AppButton("加入题库", kind = Secondary)，AppButton 内部 fillMaxWidth()
    //    把 Row 宽度吃光，把左边 weight(1f) 的题库名称挤成 0 宽 —— 标题直接看不见（实测）。
    // 2. 「加入题库」改用固定宽度紧凑小胶囊按钮（82dp × 36dp，14sp SemiBold），
    //    点击区域独立、触控舒适，标题在剩余宽度完整显示。
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Tok.Space.sm),
        shape = Tok.Radii.lgShape,
        color = AppColor.surface(),
        border = androidx.compose.foundation.BorderStroke(1.dp, AppColor.separator().copy(alpha = 0.6f)),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .pressableClick(onClick = onPreview, pressedScale = 0.99f)
                .padding(horizontal = Tok.Space.lg, vertical = Tok.Space.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        bank.name,
                        style = Tok.TypeScale.headline.copy(fontSize = 16.sp, lineHeight = 22.sp),
                        color = AppText.primary(),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${bank.questionCount} 题",
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = AppColor.accent(),
                        )
                        bank.updatedAt?.let { u ->
                            val datePart = u.take(10)
                            if (datePart.length == 10) {
                                Text(
                                    "  ·  更新 $datePart",
                                    style = Tok.TypeScale.caption,
                                    color = AppText.tertiary(),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(Tok.Space.md))
                if (imported) {
                    Box(
                        Modifier
                            .heightIn(min = 32.dp)
                            .widthIn(min = 68.dp)
                            .background(AppColor.success().copy(alpha = 0.12f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "已加入",
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = AppColor.success(),
                            maxLines = 1,
                        )
                    }
                } else {
                    Box(
                        Modifier
                            .heightIn(min = 36.dp)
                            .widthIn(min = 86.dp)
                            .background(
                                if (busy) AppColor.inset() else AppColor.accentSubtle(),
                                RoundedCornerShape(999.dp),
                            )
                            .pressableClick(
                                onClick = onImport,
                                enabled = !busy,
                                pressedScale = 0.95f,
                            )
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "加入题库",
                            style = Tok.TypeScale.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = if (busy) AppText.tertiary() else AppColor.accent(),
                            maxLines = 1,
                        )
                    }
                }
            }

            bank.description?.takeIf { it.isNotBlank() }?.let { desc ->
                Spacer(Modifier.height(Tok.Space.xs))
                Text(
                    desc,
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // 过滤掉长得像内部 ID 的标签（如 ID-406237273），最多展示 3 个，避免一排标签拥挤
            val cleanTags = bank.tags.filter { !it.startsWith("ID-", ignoreCase = true) && it.isNotBlank() }.take(3)
            if (cleanTags.isNotEmpty()) {
                Spacer(Modifier.height(Tok.Space.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    cleanTags.forEach { tag ->
                        Box(
                            Modifier
                                .background(AppColor.inset(), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                tag,
                                style = Tok.TypeScale.micro.copy(fontSize = 10.sp),
                                color = AppText.secondary(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 92.dp),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(Tok.Space.xs))
            Text(
                "点击卡片预览题目 ›",
                style = Tok.TypeScale.caption.copy(fontSize = 11.sp),
                color = AppText.tertiary(),
            )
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
                    FilterPill(
                        text = label,
                        selected = state.studyTypeFilter == type,
                        onClick = { vm.setStudyTypeFilter(type) },
                    )
                }
                if (state.studyQuery.isNotEmpty() || state.studyTypeFilter.isNotEmpty()) {
                    Box(
                        Modifier
                            .heightIn(min = 34.dp)
                            .background(AppColor.danger().copy(alpha = 0.10f), Tok.Radii.mdShape)
                            .pressableClick(onClick = vm::clearStudyFilters)
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("清除筛选", style = Tok.TypeScale.caption, color = AppColor.danger(), maxLines = 1)
                    }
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
    var exportDialogOpen by remember { mutableStateOf(false) }
    var blacklistOpen by remember { mutableStateOf(false) }
    val sourceCourseId = remember(bank?.sourceKey) { ChaoxingBankMapper.courseIdOf(bank?.sourceKey) }
    val courseBlacklistCount = if (sourceCourseId != null) state.blacklistByCourse[sourceCourseId]?.size ?: 0 else 0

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
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompactCardButton("顺序练习", onClick = { onStartPractice(QuizSession.MODE_SEQUENTIAL) }, primary = true)
                    CompactCardButton("随机练习", onClick = { onStartPractice(QuizSession.MODE_RANDOM) }, primary = false)
                    Spacer(Modifier.weight(1f))
                    AppIconButton(Icons.Rounded.Edit, "手动加题", onClick = { onEditQuestion("") })
                }
                Spacer(Modifier.height(Tok.Space.sm))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppButton("导入题目", onClick = onOpenImport, kind = AppButtonKind.Text)
                    AppButton("学习模式", onClick = onStartStudy, kind = AppButtonKind.Text)
                    AppButton("导出题库", onClick = { exportDialogOpen = true }, kind = AppButtonKind.Text, enabled = list.isNotEmpty())
                }
                if (sourceCourseId != null) {
                    Spacer(Modifier.height(Tok.Space.xs))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppButton(
                            text = if (courseBlacklistCount > 0) "课程黑名单（已屏蔽 $courseBlacklistCount 项）" else "课程黑名单（同步时跳过无用的作业/考试）",
                            onClick = { blacklistOpen = true },
                            kind = AppButtonKind.Text,
                        )
                    }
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

    if (exportDialogOpen && bank != null) {
        LocalBankExportDialog(
            bankName = bank.name,
            loadContent = { fmt -> vm.exportBankContent(bankId, fmt) ?: "" },
            onDismiss = { exportDialogOpen = false },
        )
    }
    if (blacklistOpen && sourceCourseId != null) {
        cn.campuslink.app.ui.screens.BlacklistManagerSheet(
            vm = vm,
            onDismiss = { blacklistOpen = false },
            initialCourseId = sourceCourseId,
        )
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


/** 本地题库导出弹窗：选 CSV 或 TXT 保存到本机（通过系统文件选择器） */
@Composable
private fun LocalBankExportDialog(
    bankName: String,
    loadContent: suspend (String) -> String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }

    fun saveWith(fmt: String, uri: android.net.Uri?) {
        if (uri == null) return
        busy = true
        scope.launch {
            val content = loadContent(fmt)
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(content.toByteArray(Charsets.UTF_8))
                    } ?: error("无法打开输出流")
                }.isSuccess
            }
            busy = false
            msg = if (ok) "导出成功，可在文件管理 / 下载目录查看" else "导出失败，请换个位置重试"
        }
    }

    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        saveWith("CSV", uri)
    }
    val txtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        saveWith("TXT", uri)
    }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出题库") },
        text = {
            Column {
                Text("导出「$bankName」，导出的文件可以直接重新导入本应用。", style = Tok.TypeScale.body, color = AppText.secondary())
                msg?.let {
                    Spacer(Modifier.height(Tok.Space.sm))
                    Text(it, style = Tok.TypeScale.caption, color = if (it.startsWith("导出成功")) AppColor.success() else AppColor.danger())
                }
                Spacer(Modifier.height(Tok.Space.md))
                AppButton(
                    text = "导出 CSV（Excel 可打开）",
                    onClick = {
                        if (!busy) csvLauncher.launch(cn.campuslink.app.data.quiz.QuizExport.safeFileName(bankName, "csv"))
                    },
                    kind = AppButtonKind.Primary,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Tok.Space.xs))
                AppButton(
                    text = "导出 TXT（纯文本题目）",
                    onClick = {
                        if (!busy) txtLauncher.launch(cn.campuslink.app.data.quiz.QuizExport.safeFileName(bankName, "txt"))
                    },
                    kind = AppButtonKind.Secondary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            AppButton("关闭", onClick = onDismiss, kind = AppButtonKind.Text)
        },
    )
}
