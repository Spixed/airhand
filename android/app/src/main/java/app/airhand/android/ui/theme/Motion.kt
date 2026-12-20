package app.airhand.android.ui.theme

import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 将 Apple `visualDuration + bounce` 弹簧参数换算为 Compose [SpringSpec]。
 * 异常入参会被安全钳制：`visualDuration >= 0.05f`，`dampingRatio in 0.15f..1f`。
 */
fun <T> appleSpring(
    visualDuration: Float,
    bounce: Float = 0f,
    visibilityThreshold: T? = null,
): SpringSpec<T> {
    val safeDuration = visualDuration.coerceAtLeast(0.05f)
    val omega = (2.0 * PI / safeDuration).toFloat()
    val stiffness = omega * omega
    val dampingRatio = (1f - bounce).coerceIn(0.15f, 1f)
    return spring(
        dampingRatio = dampingRatio,
        stiffness = stiffness,
        visibilityThreshold = visibilityThreshold,
    )
}

/**
 * 边缘橡皮筋阻尼：界内 `[0f, limit]` 原样返回，越界后按渐进双曲线阻尼衰减，避免撞死墙。
 */
fun rubberBand(offset: Float, limit: Float, factor: Float = 0.16f): Float {
    val safeLimit = limit.coerceAtLeast(0f)
    if (offset in 0f..safeLimit) return offset
    val safeFactor = factor.coerceAtLeast(0.001f)
    val range = max(safeLimit, 1f)
    return if (offset < 0f) {
        val overflow = offset
        val denom = 1f + abs(overflow) / range * (1f / safeFactor)
        overflow / denom
    } else {
        val overflow = offset - safeLimit
        val denom = 1f + abs(overflow) / range * (1f / safeFactor)
        safeLimit + overflow / denom
    }
}

/**
 * 重阻尼双曲线映射（初斜率低，杜绝轻拉就到头）：
 * 当 `|delta| == refPx` 时输出 `±0.5 * maxPx`，随 `|delta|` 增大渐近趋向 `±maxPx`。
 */
fun heavyRubberBand(delta: Float, maxPx: Float, refPx: Float): Float {
    if (maxPx <= 0f || refPx <= 0f) return 0f
    return maxPx * (delta / (abs(delta) + refPx))
}

/**
 * 基于水平速度的克制微拉伸：横拉微扁，默认参考满速 `1500 px/s`、上限 `8%`（正常手指划动呈 4%–7% 液态拉伸）。
 * `reduced == true` 时调用方应固定采用 `1f to 1f`。
 */
fun velocityStretch(velocityPxPerSec: Float, maxStretch: Float = 0.08f): Pair<Float, Float> {
    val safeMax = maxStretch.coerceIn(0f, 0.5f)
    val s = (abs(velocityPxPerSec) / 1500f).coerceIn(0f, 1f) * safeMax
    return (1f + s) to (1f - s * 0.45f)
}

/**
 * 与「明快」动效基准对齐的物理弹簧预设（k = ω², dampingRatio = ζ，对应阻尼系数 c = 2ζω）。
 * `reduced = true` 时退化为无过冲快速过渡（`dampingRatio = 1f, stiffness = 1200f`）。
 */
object AirhandMotion {
    private fun <T> reducedSpec(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = 1f, stiffness = 1200f, visibilityThreshold = visibilityThreshold)

    private fun <T> briskSpring(omega: Float, zeta: Float, visibilityThreshold: T? = null): SpringSpec<T> =
        spring(dampingRatio = zeta, stiffness = omega * omega, visibilityThreshold = visibilityThreshold)

    /** 按钮、开关、芯片按压回弹（对应 PRESS / DROP: ω = 28, ζ = 0.85） */
    fun <T> snappy(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else briskSpring(omega = 28f, zeta = 0.85f, visibilityThreshold = visibilityThreshold)

    /** 指示器、滑块、Tab 切换（对应 DIRECT / DRAG / NAV_DRAG: ω = 32, ζ = 0.91） */
    fun <T> glide(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else briskSpring(omega = 32f, zeta = 0.91f, visibilityThreshold = visibilityThreshold)

    /** 弹窗、Sheet、二级页推进（对应 EXPAND / COLLAPSE: ω = 21, ζ = 0.96） */
    fun <T> morph(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else briskSpring(omega = 21f, zeta = 0.96f, visibilityThreshold = visibilityThreshold)

    /** 大容器、悬浮球低回弹落位（对应 REVEAL: ω = 24, ζ = 1.0） */
    fun <T> settle(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else briskSpring(omega = 24f, zeta = 1.0f, visibilityThreshold = visibilityThreshold)

    /** 悬浮菜单 / 工具条吸附（对应默认角色: ω = 24, ζ = 0.91） */
    fun <T> toolbar(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else briskSpring(omega = 24f, zeta = 0.91f, visibilityThreshold = visibilityThreshold)

    /** 液态气泡拖动期高刚度水滴牵引 */
    fun <T> liquidDragTrack(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else spring(dampingRatio = 0.50f, stiffness = 986.96f, visibilityThreshold = visibilityThreshold)

    /** 液态气泡松手稳重落位 */
    fun <T> liquidSettle(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else spring(dampingRatio = 0.80f, stiffness = 194.96f, visibilityThreshold = visibilityThreshold)

    /** 液态气泡果冻浮起 / 收缩 X 轴 */
    fun <T> liquidZoomX(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else spring(dampingRatio = 0.48f, stiffness = 300f, visibilityThreshold = visibilityThreshold)

    /** 液态气泡果冻浮起 / 收缩 Y 轴（与 X 轴阻尼错开 0.06 产生相位差） */
    fun <T> liquidZoomY(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else spring(dampingRatio = 0.42f, stiffness = 300f, visibilityThreshold = visibilityThreshold)

    /** 常态指示器与浮起气泡显隐切换 */
    fun <T> liquidFade(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else spring(dampingRatio = 1.0f, stiffness = 438.65f, visibilityThreshold = visibilityThreshold)

    /** 外框微位移与二维微形变回弹 */
    fun <T> microRestore(reduced: Boolean = false, visibilityThreshold: T? = null): SpringSpec<T> =
        if (reduced) reducedSpec(visibilityThreshold)
        else spring(dampingRatio = 0.52f, stiffness = 300f, visibilityThreshold = visibilityThreshold)
}

/** 检测系统是否关闭动画 / 启用减弱动态效果 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * 统一触觉按压缩放 Modifier：仅操作 GPU `scaleX/scaleY`（零重排），移除默认灰色水波纹，
 * 并可选择在触发点击时给出 `CLOCK_TICK` 轻触觉反馈。
 */
fun Modifier.airhandPressable(
    enabled: Boolean = true,
    pressedScale: Float = 0.97f,
    haptic: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val reduced = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val view = LocalView.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedScale else 1f,
        animationSpec = AirhandMotion.snappy(reduced = reduced),
        label = "airhandPressableScale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = {
                if (haptic) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            },
        )
}

/** 标准页面与浮层转场 */
object AirhandTransitions {
    /** 底部主 Tab 方向感知微位移切换（可随时打断） */
    fun tabSwitch(forward: Boolean, reduced: Boolean): ContentTransform {
        if (reduced) {
            return ContentTransform(
                targetContentEnter = fadeIn(tween(90)),
                initialContentExit = fadeOut(tween(90)),
                sizeTransform = SizeTransform(clip = false),
            )
        }
        val enter = slideInHorizontally(
            animationSpec = AirhandMotion.glide(reduced = false),
        ) { width ->
            val delta = (width * 0.04f).roundToInt().coerceIn(24, 64)
            if (forward) delta else -delta
        } + fadeIn(tween(180))
        val exit = slideOutHorizontally(
            animationSpec = tween(120),
        ) { width ->
            val delta = (width * 0.04f).roundToInt().coerceIn(24, 64)
            if (forward) -delta else delta
        } + fadeOut(tween(120))
        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            sizeTransform = SizeTransform(clip = false),
        )
    }

    /** 设置二级页 / 会话子页水平推进转场（顶层整页滑入滑出 + 底层 22% 视差） */
    fun subpageSlide(forward: Boolean, reduced: Boolean): ContentTransform {
        if (reduced) {
            return ContentTransform(
                targetContentEnter = fadeIn(tween(90)),
                initialContentExit = fadeOut(tween(90)),
                sizeTransform = SizeTransform(clip = false),
            )
        }
        val spec = AirhandMotion.morph<androidx.compose.ui.unit.IntOffset>(reduced = false)
        val enter = if (forward) {
            slideInHorizontally(animationSpec = spec) { width -> width }
        } else {
            slideInHorizontally(animationSpec = spec) { width -> -(width * 0.22f).roundToInt() } +
                fadeIn(tween(200), initialAlpha = 0.85f)
        }
        val exit = if (forward) {
            slideOutHorizontally(animationSpec = spec) { width -> -(width * 0.22f).roundToInt() } +
                fadeOut(tween(200), targetAlpha = 0.85f)
        } else {
            slideOutHorizontally(animationSpec = spec) { width -> width }
        }
        return ContentTransform(
            targetContentEnter = enter,
            initialContentExit = exit,
            targetContentZIndex = if (forward) 1f else -1f,
            sizeTransform = SizeTransform(clip = false),
        )
    }

    fun popoverEnter(reduced: Boolean): EnterTransition =
        if (reduced) fadeIn(tween(90))
        else scaleIn(initialScale = 0.95f, animationSpec = AirhandMotion.morph(reduced = false)) + fadeIn(tween(160))

    fun popoverExit(reduced: Boolean): ExitTransition =
        if (reduced) fadeOut(tween(90))
        else scaleOut(targetScale = 0.96f, animationSpec = tween(140)) + fadeOut(tween(140))
}
