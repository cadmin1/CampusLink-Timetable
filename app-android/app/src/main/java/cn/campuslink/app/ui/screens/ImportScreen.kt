package cn.campuslink.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import cn.campuslink.app.data.import.ConflictPolicy
import cn.campuslink.app.data.import.ImportField
import cn.campuslink.app.data.import.ImportPlan
import cn.campuslink.app.data.import.ImportRowResult
import cn.campuslink.app.data.import.IssueLevel
import cn.campuslink.app.ui.AppViewModel
import cn.campuslink.app.ui.ImportStage
import cn.campuslink.app.ui.ImportUiState
import cn.campuslink.app.ui.theme.AppButton
import cn.campuslink.app.ui.theme.AppButtonKind
import cn.campuslink.app.ui.theme.AppCallout
import cn.campuslink.app.ui.theme.AppCard
import cn.campuslink.app.ui.theme.AppChip
import cn.campuslink.app.ui.theme.AppColor
import cn.campuslink.app.ui.theme.AppDivider
import cn.campuslink.app.ui.theme.AppSwitchRow
import cn.campuslink.app.ui.theme.AppText
import cn.campuslink.app.ui.theme.AppTopBar
import cn.campuslink.app.ui.theme.CalloutKind
import cn.campuslink.app.ui.theme.Tok
import cn.campuslink.app.ui.theme.pressableClick

/**
 * 课表导入向导（**全本地**）。
 *
 * 三步：选择文件 → 预览并确认列映射 → 写入本机。
 *
 * 为什么不需要登录/联网：课表是本地优先的数据，导入是本地写操作。
 * 之前要求"已认证 + 联网"的结果是游客点导入毫无反应 —— 那是把最常用的
 * 录入路径锁在门外。
 *
 * 校验问题分两档：`ERROR` 一律不导入；`WARNING`（重复、冲突）默认跳过，
 * 用户可显式保留。
 */
@Composable
fun ImportScreen(vm: AppViewModel, state: ImportUiState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 读文件要几百毫秒，不能在 Activity 回调（主线程）里直接做
        scope.launch {
            val (name, bytes) = readPickedFile(context, uri, "课表.csv")
            if (bytes != null) vm.startImport(name, bytes) else vm.reportImportFileError(name)
        }
    }

    val launchPicker = {
        picker.launch(
            arrayOf(
                "text/csv",
                "text/comma-separated-values",
                "text/plain",
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "*/*",
            ),
        )
    }

    // ## 顶栏与步骤指示
    //
    // 第一版这一页**没有顶栏、没有返回**：整屏内容垂直居中，
    // 想退出只能找页面中间那行「取消」小字。
    // 现在和其它二级页一样有返回栏，并加了三步指示 ——
    // 导入是个多步流程，用户需要知道"还有几步"。
    val step = when (state.stage) {
        ImportStage.SELECT -> 0
        ImportStage.PARSING, ImportStage.COMMITTING -> 1
        ImportStage.PREVIEW, ImportStage.DONE -> 2
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(AppColor.page())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        AppTopBar(title = "导入课表", onBack = onClose)
        ImportSteps(current = step)

        Box(Modifier.weight(1f)) {
            when (state.stage) {
                ImportStage.SELECT -> SelectPane(state.error, launchPicker, onClose)
                ImportStage.PARSING -> BusyPane("正在解析…")
                ImportStage.COMMITTING -> BusyPane("正在写入本机课表…")
                ImportStage.PREVIEW -> state.plan?.let { plan ->
                    PreviewPane(
                        filename = state.filename,
                        plan = plan,
                        state = state,
                        onRemap = vm::updateImportMapping,
                        onKeepDuplicates = vm::setImportKeepDuplicates,
                        onConflictPolicy = vm::setConflictPolicy,
                        onReplaceExisting = vm::setReplaceExisting,
                        onCommit = { vm.commitImport() },
                        onReselect = vm::resetImport,
                        onCancel = onClose,
                    )
                } ?: BusyPane("正在解析…")

                ImportStage.DONE -> ResultPane(state, onClose = onClose, onRetry = vm::resetImport)
            }
        }
    }
}

/**
 * 三步指示器：选文件 → 解析 → 预览。
 *
 * 用"圆点 + 连接线"而不是数字，是为了表达"这是一条路"，而不是"这是第几题"。
 */
@Composable
private fun ImportSteps(current: Int) {
    val labels = listOf("选择文件", "解析", "确认导入")
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Tok.Space.xl, vertical = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { i, label ->
            val done = i < current
            val active = i == current
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(if (active) Tok.Space.md else Tok.Space.sm)
                        .background(
                            when {
                                done -> AppColor.accent()
                                active -> AppColor.accent()
                                else -> AppColor.separator()
                            },
                            Tok.Radii.pillShape,
                        ),
                )
                Spacer(Modifier.height(Tok.Space.xs))
                Text(
                    label,
                    style = Tok.TypeScale.micro,
                    color = when {
                        active -> AppColor.accent()
                        done -> AppText.secondary()
                        else -> AppText.tertiary()
                    },
                )
            }
            if (i < labels.lastIndex) {
                Box(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = Tok.Space.xs)
                        .padding(bottom = Tok.Space.lg)
                        .height(Tok.Size.hairline)
                        .background(
                            if (i < current) AppColor.accent() else AppColor.separator(),
                        ),
                )
            }
        }
    }
}

@Composable
private fun SelectPane(error: String?, onPick: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = Tok.Space.xl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 文件类型徽标：一眼知道"能导什么"，比读一段说明快
        Row(horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
            listOf("PDF", "Excel", "CSV").forEach {
                AppChip(text = it)
            }
        }
        Spacer(Modifier.height(Tok.Space.lg))
        Text("导入课表", style = Tok.TypeScale.title, color = AppText.primary())
        Spacer(Modifier.height(Tok.Space.sm))
        Text(
            "解析在本机完成，文件不会上传，也不需要登录。",
            style = Tok.TypeScale.body,
            color = AppText.secondary(),
        )

        error?.let {
            Spacer(Modifier.height(Tok.Space.lg))
            AppCallout(
                text = it,
                kind = CalloutKind.Error,
                title = "这个文件读不了",
            )
        }

        Spacer(Modifier.height(Tok.Space.xl))
        AppButton(
            text = "选择文件",
            onClick = onPick,
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(Tok.Space.xs))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            AppButton(
                text = "取消",
                onClick = onClose,
                kind = AppButtonKind.Text,
            )
        }

        Spacer(Modifier.height(Tok.Space.lg))
        AppCallout(
            text = "PDF 请选「学生课表」那类按周排课的页面，成绩单、考试安排识别不了。" +
                "CSV 乱码会自动识别 GBK。",
            kind = CalloutKind.Info,
        )
    }
}

@Composable
private fun BusyPane(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(color = AppColor.accent())
            Spacer(Modifier.height(Tok.Space.md))
            Text(text, style = Tok.TypeScale.body, color = AppText.secondary())
        }
    }
}

@Composable
private fun PreviewPane(
    filename: String,
    plan: ImportPlan,
    state: ImportUiState,
    onRemap: (ImportField, Int?) -> Unit,
    onKeepDuplicates: (Boolean) -> Unit,
    onConflictPolicy: (ConflictPolicy) -> Unit,
    onReplaceExisting: (Boolean) -> Unit,
    onCommit: () -> Unit,
    onReselect: () -> Unit,
    onCancel: () -> Unit,
) {
    val tableErrors = plan.tableIssues.filter { it.level == IssueLevel.ERROR }
    val canImport = tableErrors.isEmpty()

    // 底部按钮上的数字必须和解析结果里的"可直接导入"是同一个数 ——
    // 两处各算一遍，用户看到"可直接导入 12 行 / 导入 9 门课"会以为哪里坏了。
    val importable = plan.rows.count {
        !it.hasError &&
            (it.duplicateOf == null || state.keepDuplicates) &&
            (
                state.replaceExisting ||
                    it.conflictWith == null ||
                    state.conflictPolicy != ConflictPolicy.SKIP
                )
    }

    Column(Modifier.fillMaxSize()) {
        // 文件概况
        Row(
            Modifier
                .fillMaxWidth()
                .background(AppColor.surface())
                .padding(horizontal = Tok.Space.lg, vertical = Tok.Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    filename,
                    style = Tok.TypeScale.body,
                    color = AppText.primary(),
                    fontWeight = FontWeight.Medium,
                )
                // distinct()：编码字段里有时已经带了文件类型，
                // 直接拼会出现"PDF · UTF-16BE(推断)/PDF · 共 15 行数据"这种重复
                Text(
                    listOf(
                        plan.sheet.fileType,
                        plan.sheet.encoding,
                        "${plan.rows.size} 行",
                    ).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                )
            }
            AppButton(text = "换一个", onClick = onReselect, kind = AppButtonKind.Text)
        }

        AppDivider()

        LazyColumn(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(Tok.Space.md),
            verticalArrangement = Arrangement.spacedBy(Tok.Space.sm),
        ) {
            if (tableErrors.isNotEmpty()) {
                item {
                    AppCallout(
                        text = tableErrors.joinToString("\n") { "· ${it.message}" },
                        kind = CalloutKind.Error,
                        title = "还不能导入",
                    )
                }
            }

            item { SummaryCard(plan = plan, importable = importable) }

            // 列对应关系默认收起：识别对了它就是噪音，用户真正要决定的是
            // "导不导、导几门"。有必需字段没认出来时才自动展开 —— 那是必须处理的。
            item {
                CollapsibleCard(
                    title = "列对应关系",
                    summary = plan.mapping.size.toString() +
                        "/" + ImportField.entries.size + " 列已识别",
                    initiallyExpanded = hasUnmappedRequiredField(plan.mapping),
                ) {
                    MappingCard(
                        headers = plan.sheet.headers,
                        mapping = plan.mapping,
                        onRemap = onRemap,
                    )
                }
            }

            val problemRows = plan.rows.filter { it.issues.isNotEmpty() }
            if (problemRows.isNotEmpty()) {
                // 同样默认收起。大多数情况用户看到"2 行有问题"就够了 ——
                // 展开是为了"到底哪两行"这个追问，不是默认需求。
                item {
                    CollapsibleCard(
                        title = "需要留意的行",
                        summary = problemRows.size.toString() + " 行",
                        initiallyExpanded = false,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(Tok.Space.sm)) {
                            problemRows.take(50).forEach { row ->
                                ProblemRow(row)
                            }
                            if (problemRows.size > 50) {
                                Text(
                                    "（仅显示前 50 行）",
                                    style = Tok.TypeScale.caption,
                                    color = AppText.tertiary(),
                                )
                            }
                        }
                    }
                }
            }
        }

        AppDivider()

        // 底部操作
        Column(Modifier.padding(Tok.Space.md)) {
            if (plan.duplicateCount > 0) {
                ToggleRow(
                    checked = state.keepDuplicates,
                    label = "保留文件内重复的 ${plan.duplicateCount} 行",
                    hint = "同一天、同一时段、同一门课出现多次",
                    onChange = onKeepDuplicates,
                )
            }
            // 替换导入放在最前面：它决定了下面那个"保留冲突行"还有没有意义
            // （替换模式下旧课表被清掉，根本不存在冲突）。
            if (state.entriesInTerm > 0) {
                ToggleRow(
                    checked = state.replaceExisting,
                    label = "替换当前课表（" + state.entriesInTerm + " 门）",
                    hint = "导入前先清空本学期的课 —— 重复导同一份时用它",
                    onChange = onReplaceExisting,
                    highlight = true,
                )
            }
            if (plan.conflictCount > 0 && !state.replaceExisting) {
                Column(Modifier.fillMaxWidth().padding(vertical = Tok.Space.xs)) {
                    Text(
                        "与已有课表时间冲突的 ${plan.conflictCount} 行",
                        style = Tok.TypeScale.callout,
                        color = AppText.primary(),
                        fontWeight = FontWeight.Medium,
                    )
                    ConflictPolicy.entries.forEach { policy ->
                        PolicyRow(
                            selected = state.conflictPolicy == policy,
                            policy = policy,
                            onSelect = { onConflictPolicy(policy) },
                        )
                    }
                }
            }

            Spacer(Modifier.height(Tok.Space.sm))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppButton(text = "取消", onClick = onCancel, kind = AppButtonKind.Text)
                Spacer(Modifier.weight(1f))
                AppButton(
                    text = "导入 $importable 门课",
                    onClick = onCommit,
                    enabled = canImport && importable > 0,
                )
            }
        }
    }
}

/**
 * 有必需字段没被认出来吗？
 *
 * `mapping` 是 `Map<ImportField, Int>` —— 认出来的字段在 map 里，
 * 没认出来的字段**根本不在**（`updateImportMapping` 用 `remove` 表达"不导入"）。
 * 所以 `it.value != null` 恒真、`any { it.value == null }` 恒假：
 * 旧代码里"有字段没认出来就自动展开"那段从来不会触发。
 */
private fun hasUnmappedRequiredField(mapping: Map<ImportField, Int>): Boolean =
    ImportField.entries.any { it.required && !mapping.containsKey(it) }

/**
 * 该行在**原文件**里是第几行（从 1 数，表头行也算）。
 *
 * `rowIndex` 是丢掉表头之后的下标（见 `TimetableImport.plan`：
 * `rows = grid.drop(headerIndex + 1)`），直接 `+1` 得到的是"第几条数据"，
 * 和用户在文件里数的行号对不上。
 */
private fun fileRowNumber(row: ImportRowResult): Int = row.rowIndex + 2

@Composable
private fun SummaryCard(plan: ImportPlan, importable: Int) {
    AppCard(Modifier.fillMaxWidth()) {
        Text("解析结果", style = Tok.TypeScale.headline, color = AppText.primary())
        Spacer(Modifier.height(Tok.Space.sm))
        StatRow("可直接导入", importable, AppColor.accent())
        if (plan.errorCount > 0) {
            StatRow("有错误（不会导入）", plan.errorCount, AppColor.danger())
        }
        if (plan.duplicateCount > 0) {
            StatRow("文件内重复", plan.duplicateCount, AppColor.warning())
        }
        if (plan.conflictCount > 0) {
            StatRow("与已有课表冲突", plan.conflictCount, AppColor.warning())
        }
    }
}

@Composable
private fun StatRow(label: String, value: Int, color: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = Tok.Space.xxs)) {
        Text(
            label,
            style = Tok.TypeScale.callout,
            color = AppText.secondary(),
            modifier = Modifier.weight(1f),
        )
        Text(
            "$value 行",
            style = Tok.TypeScale.callout,
            color = color,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 列映射。
 *
 * 只列出"认出来的字段 + 用户已指定的字段"？不 —— 全列出来。
 * 教务系统的表头千奇百怪，藏起没认出来的字段，用户就没办法把
 * "课程名称"指到一列叫 `KCMC` 的表头上。
 */
@Composable
private fun MappingCard(
    headers: List<String>,
    mapping: Map<ImportField, Int>,
    onRemap: (ImportField, Int?) -> Unit,
) {
    AppCard(Modifier.fillMaxWidth()) {
        Text("列对应关系", style = Tok.TypeScale.headline, color = AppText.primary())
        Spacer(Modifier.height(Tok.Space.xs))
        Text(
            "自动识别的结果，不对就手动改。带 * 的是必需的。",
            style = Tok.TypeScale.caption,
            color = AppText.secondary(),
        )
        Spacer(Modifier.height(Tok.Space.sm))

        ImportField.entries.forEach { field ->
            FieldRow(
                field = field,
                headers = headers,
                selected = mapping[field],
                onSelect = { onRemap(field, it) },
            )
        }
    }
}

@Composable
private fun FieldRow(
    field: ImportField,
    headers: List<String>,
    selected: Int?,
    onSelect: (Int?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Tok.Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            field.label + if (field.required) " *" else "",
            style = Tok.TypeScale.callout,
            color = if (field.required && selected == null) {
                AppColor.danger()
            } else {
                AppText.primary()
            },
            modifier = Modifier.width(104.dp),
        )
        Box {
            Text(
                selected?.let { headers.getOrNull(it) }?.takeIf { it.isNotBlank() }
                    ?: "不导入",
                style = Tok.TypeScale.callout,
                color = if (selected == null) {
                    AppText.tertiary()
                } else {
                    AppColor.accent()
                },
                modifier = Modifier
                    .pressableClick(onClick = { expanded = true }, pressedScale = 1f)
                    .padding(vertical = Tok.Space.sm, horizontal = Tok.Space.xs),
            )
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text("不导入", style = Tok.TypeScale.callout) },
                    onClick = { onSelect(null); expanded = false },
                )
                headers.forEachIndexed { index, header ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (header.isBlank()) "（第 ${index + 1} 列，无表头）" else header,
                                style = Tok.TypeScale.callout,
                            )
                        },
                        onClick = { onSelect(index); expanded = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun ProblemRow(row: ImportRowResult) {
    val isError = row.hasError
    val tint = if (isError) AppColor.danger() else AppColor.warning()
    // 整行按严重程度着色，不只靠角落那个 11sp 的标签：
    // 导入一次可能有几十行问题行，用户要一眼扫出哪些是必须处理的错误。
    AppCard(
        Modifier
            .fillMaxWidth()
            .background(tint.copy(alpha = 0.06f), Tok.Radii.lgShape),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "第 ${fileRowNumber(row)} 行",
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            AppChip(
                text = if (isError) "错误" else "警告",
                color = tint,
                selected = true,
            )
        }
        Spacer(Modifier.height(Tok.Space.xxs))
        Text(
            row.courseName.ifBlank { row.raw.firstOrNull { it.isNotBlank() } ?: "（空行）" },
            style = Tok.TypeScale.body,
            color = AppText.primary(),
        )
        row.issues.forEach {
            Text(
                "· ${it.message}",
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
            )
        }
    }
}

@Composable
/**
 * 可折叠卡片：标题 + 摘要常驻，内容点开才出现。
 *
 * 导入预览页的「列对应关系」和「需要留意的行」都走它 ——
 * 这两种信息在顺利的情况下用户不需要看（各 8 行/若干行的细节），
 * 默认摊开会把"到底导几门"这个问题埋掉。
 */
private fun CollapsibleCard(
    title: String,
    summary: String,
    initiallyExpanded: Boolean,
    content: @Composable () -> Unit,
) {
    var expanded by remember { mutableStateOf(initiallyExpanded) }
    AppCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressableClick(onClick = { expanded = !expanded }, pressedScale = 1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = Tok.TypeScale.headline,
                color = AppText.primary(),
                modifier = Modifier.weight(1f),
            )
            Text(summary, style = Tok.TypeScale.caption, color = AppText.tertiary())
            Spacer(Modifier.width(Tok.Space.xs))
            Text(
                if (expanded) "▴" else "▾",
                style = Tok.TypeScale.caption,
                color = AppText.secondary(),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(Tok.Space.sm))
            content()
        }
    }
}

/**
 * 开关行。
 *
 * [highlight] = 破坏性开关（"替换当前课表"）：整块淡红底 + 危险色背景，
 * 和普通开关一眼可分。旧代码接了这个参数却从来没用 ——
 * 清空课表和"保留重复行"长得一模一样。
 */
@Composable
private fun ToggleRow(
    checked: Boolean,
    label: String,
    hint: String,
    onChange: (Boolean) -> Unit,
    highlight: Boolean = false,
) {
    val danger = AppColor.danger()
    AppSwitchRow(
        title = label,
        checked = checked,
        onCheckedChange = onChange,
        subtitle = hint,
        modifier = if (highlight) {
            Modifier
                .background(
                    if (checked) danger.copy(alpha = 0.12f) else danger.copy(alpha = 0.06f),
                    Tok.Radii.mdShape,
                )
                .padding(horizontal = Tok.Space.xs)
        } else {
            Modifier
        },
    )
}

@Composable
private fun PolicyRow(
    selected: Boolean,
    policy: ConflictPolicy,
    onSelect: () -> Unit,
) {
    val accent = AppColor.accent()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Tok.Size.rowSingle)
            .pressableClick(onClick = onSelect, pressedScale = 1f)
            .padding(horizontal = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 选中态自绘：Material 的 RadioButton 配色不跟设计令牌走
        Box(
            Modifier
                .size(Tok.Space.xl)
                .background(
                    if (selected) accent else Color.Transparent,
                    Tok.Radii.pillShape,
                )
                .padding(Tok.Space.xs)
                .background(
                    if (selected) AppColor.onAccent() else AppColor.separator(),
                    Tok.Radii.pillShape,
                ),
        )
        Spacer(Modifier.width(Tok.Space.md))
        Column(Modifier.weight(1f)) {
            Text(
                policy.label,
                style = Tok.TypeScale.body,
                color = if (selected) AppText.primary() else AppText.secondary(),
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            )
            Text(policy.hint, style = Tok.TypeScale.caption, color = AppText.tertiary())
        }
    }
}

@Composable
private fun ResultPane(
    state: ImportUiState,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    val r = state.result
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = Tok.Space.xl),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 成功徽标：一屏一个强调色，给"完成了"一个明确的落点
        Box(
            Modifier
                .size(Tok.Space.xxxl)
                .background(AppColor.success().copy(alpha = 0.12f), Tok.Radii.pillShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("✓", style = Tok.TypeScale.title, color = AppColor.success())
        }
        Spacer(Modifier.height(Tok.Space.lg))
        Text("导入完成", style = Tok.TypeScale.title, color = AppText.primary())
        Spacer(Modifier.height(Tok.Space.sm))
        Text(
            "已导入 ${r?.imported ?: 0} 门课程",
            style = Tok.TypeScale.body,
            color = AppText.secondary(),
        )

        val skipped = r?.skipped ?: 0
        if (skipped > 0) {
            Spacer(Modifier.height(Tok.Space.lg))
            AppCallout(
                text = buildString {
                    append("跳过 $skipped 行")
                    val parts = mutableListOf<String>()
                    if ((r?.duplicates ?: 0) > 0) parts += "重复 ${r?.duplicates}"
                    if ((r?.conflicts ?: 0) > 0) parts += "冲突 ${r?.conflicts}"
                    if (parts.isNotEmpty()) append("（${parts.joinToString("、")}）")
                },
                kind = CalloutKind.Warning,
            )
        }
        if ((r?.replaced ?: 0) > 0) {
            Spacer(Modifier.height(Tok.Space.sm))
            AppCallout(
                text = "已替换 ${r?.replaced} 门时间冲突的旧课",
                kind = CalloutKind.Info,
            )
        }
        Spacer(Modifier.height(Tok.Space.xl))
        AppButton(
            text = "查看课表",
            onClick = onClose,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Tok.Space.sm))
        AppButton(
            text = "再导入一个文件",
            onClick = onRetry,
            modifier = Modifier.fillMaxWidth(),
            kind = AppButtonKind.Secondary,
        )
    }
}
