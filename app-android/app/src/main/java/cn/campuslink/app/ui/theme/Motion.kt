package cn.campuslink.app.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp

/**
 * 动效规范。
 *
 * ## 为什么要集中定义
 *
 * 动效最容易失控的地方是"每个页面自己定 200ms / 250ms / 300ms"——
 * 单看每个都合理，放在一起就是**节奏不统一**：用户感觉不到哪里错，
 * 只觉得"不太顺"。
 *
 * 所以时长和曲线只在这里定义，页面里不许写字面量。
 *
 * ## 时长档位
 *
 * | 档位 | 值 | 用在哪 |
 * |---|---|---|
 * | [instant] | 100ms | 按压、勾选这类即时反馈 |
 * | [fast] | 160ms | 颜色、透明度变化 |
 * | [base] | 240ms | 展开收起、列表增删、弹层 |
 * | [slow] | 340ms | 页面转场 |
 */
object Motion {
    const val instant = 100
    const val fast = 160
    const val base = 240
    const val slow = 340

    /** 进场：先快后慢，符合"东西减速停下"的直觉 */
    val enter: Easing = FastOutSlowInEasing

    /** 退场：线性起步，避免"拖一下才走" */
    val exit: Easing = LinearOutSlowInEasing

    /** 强调：起止都缓，中段快 */
    val emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 按钮、开关这类需要"脆"的手感 */
    fun <T> snappy() = spring<T>(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessHigh,
    )

    /** 弹层、卡片展开：有弹性但不夸张 */
    fun <T> gentle() = spring<T>(
        dampingRatio = 0.82f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /** 正反馈（添加成功）。**克制使用**，一个界面最多一处 */
    fun <T> bouncy() = spring<T>(
        dampingRatio = 0.70f,
        stiffness = Spring.StiffnessMedium,
    )

    fun enterTween(durationMillis: Int = slow) = tween<Float>(durationMillis, easing = enter)
    fun exitTween(durationMillis: Int = fast) = tween<Float>(durationMillis, easing = exit)
}

/**
 * 系统是否要求减少动效。
 *
 * 用户在开发者选项/无障碍里把动画时长设为 0 时，这里返回 true。
 * 此时所有过渡降为瞬变，**功能不受影响** —— 关键操作不能依赖动画播完。
 */
val LocalReduceMotion = compositionLocalOf { false }

@Composable
fun ProvideMotionPreferences(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val reduced = remember(context, view) {
        val scale = runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        scale == 0f
    }
    CompositionLocalProvider(LocalReduceMotion provides reduced, content = content)
}

/**
 * 页面转场集合。
 *
 * 三条规则：
 * 1. **二级页**用水平位移表达层级（进入从右来、返回往右走）
 * 2. **Tab 切换**用 fade-through（同层，没有方向）
 * 3. 减少动效时全部降为瞬时
 */
object AppTransitions {

    /**
     * 二级页进入。
     *
     * 参数 [reduce] 由调用方在 Composable 上下文里读 [LocalReduceMotion] 后传入 ——
     * NavHost 的转场 lambda 不是 Composable 上下文，不能在里面读 CompositionLocal。
     */
    fun pushEnter(reduce: Boolean): EnterTransition {
        if (reduce) return EnterTransition.None
        return slideInHorizontally(
            animationSpec = tween(Motion.slow, easing = Motion.enter),
            initialOffsetX = { it / 4 },
        ) + fadeIn(tween(Motion.fast, easing = Motion.enter))
    }

    /** 二级页进入时，旧页轻微左移 —— 让"叠了一层"有空间感 */
    fun pushExit(reduce: Boolean): ExitTransition {
        if (reduce) return ExitTransition.None
        return slideOutHorizontally(
            animationSpec = tween(Motion.slow, easing = Motion.exit),
            targetOffsetX = { -it / 12 },
        ) + fadeOut(tween(Motion.fast))
    }

    /** 返回时，上一页从左侧轻微滑回 */
    fun popEnter(reduce: Boolean): EnterTransition {
        if (reduce) return EnterTransition.None
        return slideInHorizontally(
            animationSpec = tween(Motion.slow, easing = Motion.enter),
            initialOffsetX = { -it / 12 },
        ) + fadeIn(tween(Motion.fast))
    }

    /** 返回时，当前页向右滑出 */
    fun popExit(reduce: Boolean): ExitTransition {
        if (reduce) return ExitTransition.None
        return slideOutHorizontally(
            animationSpec = tween(Motion.slow, easing = Motion.exit),
            targetOffsetX = { it / 4 },
        ) + fadeOut(tween(Motion.fast))
    }

    /** Tab 切换：fade-through，新页淡入时轻微放大，避免"死板交叉淡入" */
    fun tabEnter(reduce: Boolean): EnterTransition {
        if (reduce) return EnterTransition.None
        return fadeIn(tween(Motion.base, delayMillis = Motion.instant, easing = Motion.enter)) +
            scaleIn(
                animationSpec = tween(Motion.base, delayMillis = Motion.instant, easing = Motion.enter),
                initialScale = 0.98f,
            )
    }

    fun tabExit(reduce: Boolean): ExitTransition {
        if (reduce) return ExitTransition.None
        return fadeOut(tween(Motion.instant, easing = Motion.exit)) +
            scaleOut(tween(Motion.instant, easing = Motion.exit), targetScale = 0.99f)
    }
}

/**
 * 带按压缩放的点击。
 *
 * 用 `graphicsLayer` 做缩放而不是改尺寸 —— 改尺寸会触发重新布局，
 * 在长列表里每按一次都重新测量一遍，掉帧就是这么来的。
 */
fun Modifier.pressableClick(
    onClick: () -> Unit,
    enabled: Boolean = true,
    pressedScale: Float = 0.97f,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = Motion.snappy(),
        label = "pressScale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = LocalIndication.current,
            enabled = enabled,
            onClick = onClick,
        )
}

/** 只做按压反馈、不处理点击（用于外层已有 clickable 的场景） */
fun Modifier.pressFeedback(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.97f,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = Motion.snappy(),
        label = "pressFeedback",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * 左右滑动切周。
 *
 * ## 为什么要"跟手"
 *
 * 原来切周只有工具栏上的两个小箭头。滑动手势是人在看表格时的本能动作 ——
 * 手指划过去，内容应该跟着动，松手时按**位移**决定翻页还是回弹。
 * 只在松手后突然换一页，会显得"没接住"。
 *
 * 阻尼：位移乘 0.35 —— 手指划过整屏，内容只走三分之一。
 * 这是 iOS 分页手势的常见做法，既表达了方向，又不会让内容飞出屏幕。
 *
 * 纵向滚动不受影响：`detectHorizontalDragGestures` 只接管横向，
 * 竖向手势仍然交给内容的滚动容器。
 */
fun Modifier.swipeWeeks(
    enabled: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { 72.dp.toPx() }

    this
        .offset { androidx.compose.ui.unit.IntOffset((offset.value * 0.35f).toInt(), 0) }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectHorizontalDragGestures(
                onDragEnd = {
                    when {
                        offset.value > threshold -> onPrev()
                        offset.value < -threshold -> onNext()
                    }
                    scope.launch { offset.animateTo(0f, Motion.gentle()) }
                },
                onDragCancel = {
                    scope.launch { offset.animateTo(0f, Motion.gentle()) }
                },
                onHorizontalDrag = { change, dragAmount ->
                    change.consume()
                    scope.launch {
                        val next = (offset.value + dragAmount)
                            .coerceIn(-threshold * 1.8f, threshold * 1.8f)
                        offset.snapTo(next)
                    }
                },
            )
        }
}
