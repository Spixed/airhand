package app.airhand.android.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 自绘精密滑块：静止 `4dp` 轨道，按住/拖动时轨道微膨至 `5.5dp`、圆钮缩放至 `1.14f`，
 * 支持点击定位、1:1 水平拖动、边界橡皮筋微拉与初次触边 `CLOCK_TICK` 触觉反馈。
 */
@Composable
fun AirhandSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current
    val view = LocalView.current
    val c = MaterialTheme.colorScheme
    val isDark = c.surface.luminance() < 0.5f
    val thumbBg = if (isDark) Color(0xFFFAFAFA) else c.surfaceContainerLowest

    var dragging by remember { mutableStateOf(false) }
    var rawOverflowFraction by remember { mutableFloatStateOf(0f) }

    val thumbScale by animateFloatAsState(
        targetValue = if (dragging && enabled) 1.14f else 1f,
        animationSpec = AirhandMotion.snappy(reduced = reduced),
        label = "sliderThumbScale",
    )
    val trackHeight by animateDpAsState(
        targetValue = if (dragging && enabled) 5.5.dp else 4.dp,
        animationSpec = AirhandMotion.snappy(reduced = reduced, visibilityThreshold = Dp.VisibilityThreshold),
        label = "sliderTrackHeight",
    )
    val animatedOverflow by animateFloatAsState(
        targetValue = if (dragging && enabled) rawOverflowFraction else 0f,
        animationSpec = AirhandMotion.snappy(reduced = reduced),
        label = "sliderEdgeOverflow",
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
        val maxLeanPx = with(density) { 3.dp.toPx() }

        fun valueFromFraction(f: Float): Float {
            val clamped = f.coerceIn(0f, 1f)
            val r = currentRange
            return r.start + clamped * (r.endInclusive - r.start)
        }

        val gestureMod = if (enabled) {
            Modifier.pointerInput(totalPx, trackPx, maxLeanPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    rawOverflowFraction = 0f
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
                                val dampedPx = overflowPx / (1f + abs(overflowPx) / maxLeanPx.coerceAtLeast(1f))
                                rawOverflowFraction = dampedPx / trackPx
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
                        rawOverflowFraction = 0f
                    }
                }
            }
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .matchParentSize()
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
                    .offset { IntOffset(((fraction + animatedOverflow) * trackPx).roundToInt(), 0) }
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
        }
    }
}