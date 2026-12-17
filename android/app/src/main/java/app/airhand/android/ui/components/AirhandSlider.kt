package app.airhand.android.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 自绘精密滑块：静止 `4dp` 轨道，按住/拖动时轨道膨胀至 `6dp`、圆钮放大至 `1.20f`，
 * 触达 `0f`/`1f` 边界继续拉动时整条轨道产生 `±6dp` 整体橡皮筋位移并在松手时弹簧回位；
 * 提供可选 [valueLabel] 时，拖动期间在指尖正上方 `32dp` 处弹簧弹出反色数值胶囊。
 */
@Composable
fun AirhandSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    valueLabel: ((Float) -> String)? = null,
) {
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    val isDark = c.surface.luminance() < 0.5f
    val thumbBg = if (isDark) Color(0xFFFAFAFA) else c.surfaceContainerLowest

    var dragging by remember { mutableStateOf(false) }
    val rubberBandOverflow = remember { Animatable(0f) }

    val thumbScale by animateFloatAsState(
        targetValue = if (dragging && enabled) 1.20f else 1f,
        animationSpec = AirhandMotion.snappy(reduced = reduced),
        label = "sliderThumbScale",
    )
    val trackHeight by animateDpAsState(
        targetValue = if (dragging && enabled) 6.dp else 4.dp,
        animationSpec = AirhandMotion.snappy(reduced = reduced, visibilityThreshold = Dp.VisibilityThreshold),
        label = "sliderTrackHeight",
    )
    val bubbleProgress by animateFloatAsState(
        targetValue = if (dragging && enabled && valueLabel != null) 1f else 0f,
        animationSpec = AirhandMotion.snappy(reduced = reduced),
        label = "sliderValueBubble",
    )

    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val currentRange by rememberUpdatedState(valueRange)

    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val thumbSize = 18.dp
    val thumbRadius = 9.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.CenterStart,
    ) {
        val totalPx = with(density) { maxWidth.toPx() }
        val padPx = with(density) { thumbRadius.toPx() }
        val trackPx = (totalPx - padPx * 2f).coerceAtLeast(1f)
        val maxEdgePullPx = with(density) { 6.dp.toPx() }
        val bubbleYOffsetPx = -with(density) { 32.dp.roundToPx() }
        var bubbleWidthPx by remember { mutableIntStateOf(0) }

        fun valueFromFraction(f: Float): Float {
            val clamped = f.coerceIn(0f, 1f)
            val r = currentRange
            return r.start + clamped * (r.endInclusive - r.start)
        }

        val gestureMod = if (enabled) {
            Modifier.pointerInput(totalPx, trackPx, maxEdgePullPx, reduced) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    var dragX = down.position.x
                    var hitEdge = false
                    try {
                        val slop = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                            change.consume()
                        }
                        if (slop != null) {
                            dragX = slop.position.x
                            val startF = (dragX - padPx) / trackPx
                            hitEdge = startF <= 0f || startF >= 1f
                            currentOnChange(valueFromFraction(startF))

                            horizontalDrag(slop.id) { change ->
                                val dx = change.positionChange().x
                                change.consume()
                                dragX += dx
                                val rawF = (dragX - padPx) / trackPx
                                val atEdge = rawF <= 0f || rawF >= 1f
                                if (atEdge && !hitEdge) {
                                    hitEdge = true
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                } else if (!atEdge) {
                                    hitEdge = false
                                }
                                val overflowPx = (rawF - rawF.coerceIn(0f, 1f)) * trackPx
                                val dampedPx = if (reduced) 0f else {
                                    overflowPx / (1f + abs(overflowPx) / maxEdgePullPx.coerceAtLeast(1f))
                                }
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    rubberBandOverflow.snapTo(dampedPx)
                                }
                                currentOnChange(valueFromFraction(rawF))
                            }
                            currentOnFinished?.invoke()
                        } else {
                            val up = currentEvent.changes.firstOrNull { it.id == down.id }
                            if (up != null && !up.pressed && !up.isConsumed) {
                                val f = (up.position.x - padPx) / trackPx
                                currentOnChange(valueFromFraction(f))
                                currentOnFinished?.invoke()
                            }
                        }
                    } finally {
                        dragging = false
                        scope.launch {
                            rubberBandOverflow.animateTo(0f, AirhandMotion.snappy(reduced))
                        }
                    }
                }
            }
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer { translationX = rubberBandOverflow.value }
                .then(gestureMod),
            contentAlignment = Alignment.CenterStart,
        ) {
            // 未激活底层轨道
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = thumbRadius)
                    .height(trackHeight)
                    .clip(CircleShape)
                    .background(c.surfaceContainerHighest),
            )
            // 已激活轨道
            Box(
                modifier = Modifier
                    .padding(horizontal = thumbRadius)
                    .fillMaxWidth(fraction)
                    .height(trackHeight)
                    .clip(CircleShape)
                    .background(c.primary),
            )
            // 圆钮
            Box(
                modifier = Modifier
                    .offset { IntOffset((fraction * trackPx).roundToInt(), 0) }
                    .size(thumbSize)
                    .graphicsLayer {
                        scaleX = thumbScale
                        scaleY = thumbScale
                    }
                    .shadow(if (dragging) 3.dp else 2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(thumbBg)
                    .border(2.dp, c.primary, CircleShape),
            )

            // 指尖正上方悬浮数值胶囊
            if (valueLabel != null && bubbleProgress > 0.01f) {
                val thumbCenterX = padPx + fraction * trackPx
                val maxBubbleX = (totalPx.roundToInt() - bubbleWidthPx).coerceAtLeast(0)
                val bubbleX = (thumbCenterX - bubbleWidthPx / 2f).roundToInt().coerceIn(0, maxBubbleX)
                Surface(
                    modifier = Modifier
                        .offset { IntOffset(bubbleX, bubbleYOffsetPx) }
                        .onSizeChanged { bubbleWidthPx = it.width }
                        .graphicsLayer {
                            val s = 0.78f + 0.22f * bubbleProgress
                            scaleX = s
                            scaleY = s
                            alpha = bubbleProgress.coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        },
                    shape = CircleShape,
                    color = c.primary,
                    border = if (isDark) BorderStroke(1.dp, c.outlineVariant) else null,
                    shadowElevation = 4.dp,
                    tonalElevation = 0.dp,
                ) {
                    Text(
                        text = valueLabel(value),
                        color = c.onPrimary,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}