package cn.campuslink.app.ui.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 项目自有的基础组件。
 *
 * ## 为什么不用 Material3 的原生外观
 *
 * `AlertDialog` 和 `OutlinedTextField` 的默认样式一眼就能认出是"某个 Material 应用"：
 * 描边输入框、浮动标签、固定的按钮排布。它们不难看，但放在一起会让整个 App
 * 显得像没做过设计。
 *
 * 这里保留 Material3 的**行为**（输入法、光标、选区、无障碍、对话框的返回键处理），
 * 只换掉外观 —— 自己从 BasicTextField 重写输入框要处理光标和 IME，
 * 那部分重造的价值不大，风险却不小。
 */

/** 对话框圆角。比 Material 默认的 28dp 稍大，配合浅色背景更柔和 */
private val DialogShape = Tok.Radii.xlShape

/** 输入框圆角：与卡片同一套语言 */
private val FieldShape = Tok.Radii.mdShape

/**
 * 对话框外壳。
 *
 * 签名与 `AlertDialog` 保持一致（title / text / confirmButton / dismissButton），
 * 这样替换只需改函数名 —— 四十多处调用点挨个改结构，出错概率远大于收益。
 *
 * 与原生 AlertDialog 的区别：
 * - 宽度用屏幕的 92% 而不是平台的固定宽度（窄屏上更舒展）
 * - 标题用 titleLarge、内容用 bodyMedium，间距按 [Tok.Space] 走
 * - 按钮靠右，取消在左、确认在右（符合"从左到右读"的确认顺序）
 */
@Composable
fun AppDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable (() -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        // 内容区限高 + 滚动，按钮固定底部。
        //
        // 之前 Column 没有高度上限：内容一长（比如新建作息表预填 13 节），
        // 整个 Surface 被撑到屏幕外，**"保存/取消"被挤到看不见的位置**，
        // 用户根本没法保存（实测复现）。
        val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.8f
        Surface(
            shape = DialogShape,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = maxHeight)
                .padding(vertical = Tok.Space.xl),
        ) {
            Column(Modifier.padding(Tok.Space.lg)) {
                ProvideTextStyle(MaterialTheme.typography.titleLarge) { title() }
                Spacer(Modifier.height(Tok.Space.md))
                Box(Modifier.weight(1f, fill = false)) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) { text() }
                }
                Spacer(Modifier.height(Tok.Space.md))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    dismissButton?.invoke()
                    if (dismissButton != null) Spacer(Modifier.width(Tok.Space.xs))
                    confirmButton()
                }
            }
        }
    }
}

/**
 * 输入框。
 *
 * 填充式 + 圆角 + 无描边。聚焦时底色加深一档，而不是画一条线 ——
 * 课表和待办页都是"很多圆角卡片"的语言，一条直直的底线在里面很突兀。
 *
 * 参数与 `OutlinedTextField` 的常用部分对齐，便于批量替换。
 */
@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    singleLine: Boolean = false,
    isError: Boolean = false,
    supportingText: @Composable (() -> Unit)? = null,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    textStyle: TextStyle = Tok.TypeScale.body,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        singleLine = singleLine,
        isError = isError,
        supportingText = supportingText,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        textStyle = textStyle,
        shape = FieldShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = AppColor.accentSubtle(),
            unfocusedContainerColor = AppColor.inset(),
            errorContainerColor = AppColor.danger().copy(alpha = 0.14f),
            disabledContainerColor = AppColor.inset().copy(alpha = 0.5f),
            // 去掉描边：底色已经划出了输入区，再加线就重复了
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            focusedLabelColor = AppColor.accent(),
            unfocusedLabelColor = AppText.secondary(),
            cursorColor = AppColor.accent(),
        ),
    )
}
