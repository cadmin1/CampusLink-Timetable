package cn.campuslink.app.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight

// ======================================================================
// 顶栏
// ======================================================================

/**
 * 二级页顶栏：返回 + 标题 + 动作。
 *
 * 固定 56dp，标题居中。这是整个 App **唯一的二级页头部形态** ——
 * 第一版里有的页面有返回箭头、有的只有一行"取消"文字、有的什么都没有，
 * 用户每次都要重新找出口。
 */
@Composable
fun AppTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /**
     * 标题最多几行。
     *
     * 默认 1 行 + 省略号，适合"登录学习通"这类短标题。
     * 传课程名时**必须**给 2 —— 课名是用户要认的核心信息，
     * "毛泽东思想和中国特色社会主义理论体系概论"截成
     * "毛泽东思想和中国特色…"等于没显示。
     */
    titleMaxLines: Int = 1,
) {
    Row(
        Modifier
            .fillMaxWidth()
            // 标题要能折行就不能把高度钉死：两行 headline 需要约 48dp，
            // 加上下留白，min 高度取 topBar，超出就自然长高。
            .heightIn(min = Tok.Size.topBar)
            .padding(horizontal = Tok.Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(Tok.Size.touch)) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = AppText.primary(),
                )
            }
        } else {
            Spacer(Modifier.width(Tok.Space.xs))
        }
        Text(
            title,
            style = Tok.TypeScale.headline,
            color = AppText.primary(),
            // null = 不限行数：课名必须完整显示，这是产品的硬约束
            maxLines = titleMaxLines,
            overflow = if (titleMaxLines == 1) TextOverflow.Ellipsis else TextOverflow.Clip,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = Tok.Space.xs, vertical = Tok.Space.xs),
        )
        actions()
    }
}

/**
 * Tab 页大标题区。
 *
 * 它跟着内容一起滚走（不是固定栏），所以不需要折叠动画 ——
 * 滚动时标题自然离开，内容获得整屏高度。
 */
@Composable
fun AppPageHeader(
    title: String,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(
                start = Tok.Space.page,
                end = Tok.Space.sm,
                top = Tok.Space.sm,
                bottom = Tok.Space.md,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Tok.TypeScale.display, color = AppText.primary())
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(Tok.Space.xxs))
                Text(
                    subtitle,
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

/**
 * 会折叠的大标题。
 *
 * ## 为什么需要它
 *
 * 大标题跟着内容一起滚出屏幕之后，用户就不知道自己在哪一页了 ——
 * 尤其在"消息"和"我的"这种内容会长到两三屏的页面。
 *
 * 做法是 iOS 那套：标题区**固定在顶部**，随着滚动量收缩 ——
 * 高度 96 → 56，字号 28 → 17，副标题淡出。
 * 滚动到顶时是一个舒展的大标题，滚下去之后变成一条紧凑的标题栏。
 *
 * [collapseFraction] 由调用方根据滚动状态算好传进来（0 = 展开，1 = 收起），
 * 这样组件本身不依赖具体的滚动容器类型（LazyList / ScrollState 都能用）。
 */
@Composable
fun AppCollapsingHeader(
    title: String,
    subtitle: String? = null,
    collapseFraction: Float,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = collapseFraction.coerceIn(0f, 1f)
    val titleSize = lerp(28.sp, 17.sp, c)
    val verticalPadding = lerp(Tok.Space.md, Tok.Space.sm, c)

    Column(
        Modifier
            .fillMaxWidth()
            .background(AppColor.page())
            .padding(
                start = Tok.Space.page,
                end = Tok.Space.sm,
                top = verticalPadding,
                bottom = if (c > 0.5f) Tok.Space.sm else Tok.Space.md,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                fontSize = titleSize,
                lineHeight = titleSize * 1.25f,
                fontWeight = FontWeight.SemiBold,
                color = AppText.primary(),
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            actions()
        }
        // 副标题随折叠淡出；收起后不再占高度
        if (!subtitle.isNullOrBlank() && c < 0.95f) {
            Text(
                subtitle,
                style = Tok.TypeScale.caption,
                color = AppText.secondary().copy(alpha = (1f - c * 1.1f).coerceIn(0f, 1f)),
                maxLines = 1,
                modifier = Modifier.padding(top = Tok.Space.xxs),
            )
        }
    }
}

// ======================================================================
// 按钮
// ======================================================================

enum class AppButtonKind {
    /** 一屏一个：主操作 */
    Primary,

    /** 次操作 */
    Secondary,

    /** 行内文字操作 */
    Text,

    /** 破坏性操作 */
    Danger,
}

@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    kind: AppButtonKind = AppButtonKind.Primary,
    loading: Boolean = false,
) {
    val active = enabled && !loading
    val bg = when (kind) {
        AppButtonKind.Primary -> if (active) AppColor.accent() else AppColor.separator()
        AppButtonKind.Secondary -> if (active) AppColor.accentSubtle() else Color.Transparent
        AppButtonKind.Text, AppButtonKind.Danger -> Color.Transparent
    }
    val fg = when (kind) {
        AppButtonKind.Primary -> if (active) AppColor.onAccent() else AppText.tertiary()
        AppButtonKind.Secondary -> if (active) AppColor.accent() else AppText.tertiary()
        AppButtonKind.Text -> if (active) AppColor.accent() else AppText.tertiary()
        AppButtonKind.Danger -> if (active) AppColor.danger() else AppText.tertiary()
    }

    Box(
        modifier
            .heightIn(min = 38.dp)
            .background(bg, Tok.Radii.pillShape)
            .pressableClick(onClick = onClick, enabled = active, pressedScale = 0.97f)
            .padding(horizontal = Tok.Space.md, vertical = Tok.Space.sm),
        contentAlignment = Alignment.Center,
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = fg,
            )
        } else {
            Text(text, style = Tok.TypeScale.callout.copy(fontWeight = FontWeight.Medium), color = fg, maxLines = 1)
        }
    }
}

/** 图标按钮：视觉 24dp，可点区域 48dp */
@Composable
fun AppIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    tint: Color? = null,
    enabled: Boolean = true,
) {
    Box(
        Modifier
            .size(Tok.Size.touch)
            .pressableClick(onClick = onClick, enabled = enabled, pressedScale = 0.92f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = tint ?: AppText.secondary(),
            modifier = Modifier.size(24.dp),
        )
    }
}

// ======================================================================
// 输入框
// ======================================================================

/**
 * 输入框。
 *
 * 与第一版 [AppTextField] 的关键区别：**标签常驻**。
 * 用 placeholder 当标签的话，用户一开始输入标签就消失了 ——
 * 填到第三个框时已经忘了自己在填什么。
 */
@Composable
fun AppField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    isError: Boolean = false,
    errorText: String? = null,
    minHeight: Int = 0,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textStyle: TextStyle = Tok.TypeScale.callout,
    trailing: @Composable (() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        if (label.isNotEmpty()) {
            Text(
                label,
                style = Tok.TypeScale.caption,
                color = if (isError) AppColor.danger() else AppText.secondary(),
                modifier = Modifier.padding(bottom = 3.dp, start = Tok.Space.xs),
            )
        }
        val shape = if (singleLine) Tok.Radii.pillShape else Tok.Radii.mdShape
        val container = when {
            isError -> AppColor.danger().copy(alpha = 0.08f)
            !enabled -> AppColor.surface().copy(alpha = 0.5f)
            else -> AppColor.inset().copy(alpha = 0.6f)
        }
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (minHeight > 0) Modifier.heightIn(min = minHeight.dp)
                    else Modifier.heightIn(min = 40.dp),
                ),
            enabled = enabled,
            singleLine = singleLine,
            textStyle = textStyle.copy(color = if (enabled) AppText.primary() else AppText.tertiary()),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            visualTransformation = visualTransformation,
            cursorBrush = androidx.compose.ui.graphics.SolidColor(AppColor.accent()),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(container, shape)
                        .padding(horizontal = 12.dp, vertical = if (singleLine) 8.dp else 10.dp),
                    verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                placeholder,
                                style = textStyle,
                                color = AppText.tertiary(),
                                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                            )
                        }
                        innerTextField()
                    }
                    if (trailing != null) {
                        Box(
                            Modifier.heightIn(min = if (singleLine) 0.dp else 40.dp),
                            contentAlignment = Alignment.Center,
                        ) { trailing.invoke() }
                    }
                }
            },
        )
        if (isError && !errorText.isNullOrBlank()) {
            Text(
                errorText,
                style = Tok.TypeScale.caption,
                color = AppColor.danger(),
                modifier = Modifier.padding(top = Tok.Space.xs, start = Tok.Space.xs),
            )
        }
    }
}

// ======================================================================
// 容器
// ======================================================================

/** 卡片：浅灰底 + 1dp 描边，不用阴影 */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    contentPadding: androidx.compose.ui.unit.Dp = Tok.Space.card,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Tok.Radii.lgShape,
        color = AppColor.surface(),
        border = BorderStroke(Tok.Size.hairline, AppColor.separator()),
    ) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

/** 分组标题（列表上方的小字） */
@Composable
fun AppSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = Tok.TypeScale.micro,
        color = AppText.tertiary(),
        modifier = modifier.padding(
            start = Tok.Space.page,
            end = Tok.Space.page,
            top = Tok.Space.lg,
            bottom = Tok.Space.xs,
        ),
    )
}

/** 分隔线。列表里用，左缩进对齐文字 */
@Composable
fun AppDivider(indentStart: Int = 0) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = indentStart.dp)
            .height(Tok.Size.hairline)
            .background(AppColor.separator()),
    )
}

/**
 * 列表行。
 *
 * 单行 56dp / 双行 72dp，右侧可选箭头或自定义尾部。
 * 整行可点，按压有底色变化。
 */
@Composable
fun AppListRow(
    title: String,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle.isNullOrBlank()) Tok.Size.rowSingle else Tok.Size.rowDouble)
            .then(
                if (onClick != null) {
                    Modifier.pressableClick(onClick = onClick, pressedScale = 1f)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = Tok.Space.row, vertical = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tok.Space.md),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = Tok.TypeScale.body,
                color = AppText.primary(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(Tok.Space.xxs))
                Text(
                    subtitle,
                    style = Tok.TypeScale.caption,
                    color = AppText.secondary(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing?.invoke()
    }
}

// ======================================================================
// 底部弹层
// ======================================================================

/**
 * 底部弹层。
 *
 * 用于"从下往上补充信息/选择"的场景：课程详情、选作息、选时间、消息操作。
 * 破坏性确认仍然用居中对话框 —— 那需要强打断，弹层太轻。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(
            topStart = Tok.Radii.xl,
            topEnd = Tok.Radii.xl,
        ),
        containerColor = AppColor.raised(),
        dragHandle = {
            Box(Modifier.padding(vertical = Tok.Space.md)) {
                Box(
                    Modifier
                        .width(Tok.Size.handleWidth)
                        .height(Tok.Size.handleHeight)
                        .background(AppText.tertiary().copy(alpha = 0.4f), Tok.Radii.pillShape),
                )
            }
        },
    ) {
        Column(
            Modifier.padding(start = Tok.Space.page, end = Tok.Space.page, bottom = Tok.Space.xl),
            content = content,
        )
    }
}

/** 底部弹层里的标题 */
@Composable
fun AppSheetTitle(text: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = Tok.Space.md)) {
        Text(text, style = Tok.TypeScale.title, color = AppText.primary())
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(Tok.Space.xxs))
            Text(subtitle, style = Tok.TypeScale.callout, color = AppText.secondary())
        }
    }
}

/** 弹层/页面底部的操作条，主次分明 */
@Composable
fun AppActionBar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = Tok.Space.lg),
        horizontalArrangement = Arrangement.spacedBy(Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

// ======================================================================
// 开关行 / 提示块 / 标签
//
// 这三个是审查里被反复"各写一遍"的模式：设置页手搓开关行、四个页面各有
// 一版错误提示块、五个地方各自画胶囊标签。收成组件后调用点只剩一行，
// 也不会再出现"同一种元素三种内边距"。
// ======================================================================

/**
 * 带开关的设置行。
 *
 * 统一了高度（[Tok.Size.rowDouble]）与文案层级：主标题 + 可选说明。
 * 整个行可点，不用只点那个 20dp 的开关本体。
 */
@Composable
fun AppSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Tok.Size.rowDouble)
            .pressableClick(onClick = { onCheckedChange(!checked) }, enabled = enabled)
            .padding(horizontal = Tok.Space.lg, vertical = Tok.Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = Tok.TypeScale.body,
                color = if (enabled) AppText.primary() else AppText.tertiary(),
            )
            if (subtitle != null) {
                Spacer(Modifier.height(Tok.Space.xxs))
                Text(subtitle, style = Tok.TypeScale.caption, color = AppText.secondary())
            }
        }
        Spacer(Modifier.width(Tok.Space.md))
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = null, // 行本身已可点，避免两个点击区抢焦点
            enabled = enabled,
        )
    }
}

/** 提示块的语义 */
enum class CalloutKind { Info, Success, Warning, Error }

/**
 * 提示块：错误、警告、说明都走这里。
 *
 * 颜色、图标、圆角只有这一处定义，页面只管给文字 ——
 * 原来四个页面各有各的写法，连圆角都不一致（12dp / 20dp 混用）。
 */
@Composable
fun AppCallout(
    text: String,
    kind: CalloutKind = CalloutKind.Info,
    modifier: Modifier = Modifier,
    title: String? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val accent = when (kind) {
        CalloutKind.Info -> AppColor.accent()
        CalloutKind.Success -> AppColor.success()
        CalloutKind.Warning -> AppColor.warning()
        CalloutKind.Error -> AppColor.danger()
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(accent.copy(alpha = 0.10f), Tok.Radii.mdShape)
            .padding(Tok.Space.md),
    ) {
        if (title != null) {
            Text(title, style = Tok.TypeScale.caption, color = accent)
            Spacer(Modifier.height(Tok.Space.xxs))
        }
        Text(
            text,
            style = Tok.TypeScale.caption,
            // 正文用次要文字色而不是强调色：强调色只留给标题，
            // 否则整段话都是彩色，反而失去"哪里需要看"的提示作用。
            color = AppText.secondary(),
        )
        if (action != null) {
            Spacer(Modifier.height(Tok.Space.sm))
            action()
        }
    }
}

/**
 * 胶囊标签。
 *
 * 视觉保持紧凑（30dp 高）；破坏性操作（如「删除」）由调用方加二次确认，
 * 不靠放大触控区来防误触。
 */
@Composable
fun AppChip(
    text: String,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color? = null,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val tint = color ?: AppColor.accent()
    val base = modifier
        .heightIn(min = if (onClick != null) 30.dp else 0.dp)
        .background(
            if (selected) tint.copy(alpha = 0.18f) else tint.copy(alpha = 0.10f),
            Tok.Radii.pillShape,
        )
        .then(if (onClick != null) Modifier.pressableClick(onClick = onClick) else Modifier)
        .padding(horizontal = 10.dp, vertical = 4.dp)
    Box(base, contentAlignment = Alignment.Center) {
        Text(
            text,
            style = Tok.TypeScale.caption,
            color = if (selected) tint else AppText.secondary(),
            maxLines = 1,
        )
    }
}

/**
 * 圆形步进按钮（+ / − / 数字）。
 *
 * ## 为什么必须 48dp
 *
 * 课程编辑里的周次、节次步进是全页点得最频繁的控件，而它原来有 32dp
 * 和 36dp 两种尺寸 —— 都低于 48dp 的触控下限，手指经常点不中。
 * "点不中"是用户最容易放弃的地方，所以这里统一撑到 [Tok.Size.touch]。
 */
@Composable
fun AppStepButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .size(Tok.Size.touch)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(AppColor.accentSubtle())
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            )
            .pressableClick(onClick = onClick, enabled = enabled),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = Tok.TypeScale.headline,
            color = if (enabled) AppColor.accent() else AppText.tertiary(),
        )
    }
}

/** 便捷：横向内边距 */
@Composable
fun Modifier.pagePadding(): Modifier = this.padding(horizontal = Tok.Space.page)

/** 便捷：底部安全间距（配合 Scaffold 的 contentPadding 使用） */
val BottomContentPadding = PaddingValues(bottom = Tok.Space.xl)
