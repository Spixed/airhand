package app.airhand.android.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.rememberReducedMotion
import app.airhand.android.ui.theme.rubberBand
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 自绘精密开关：`46×26dp` 胶囊轨道 + 按住横向微拉至 `23.5dp` 的纯白滑块，
 * 支持单击与 1:1 水平左右拖拽，轨道底色与边框随进度实时插值渐变，越过中线触发 `CLOCK_TICK`。
 */
@Composable
fun AirhandSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val trackW = 46.dp
    val trackH = 26.dp
    val inset = 3.dp
    val baseThumb = 20.dp
    val pressedThumb = 23.5.dp
    val travelPx = with(density) { (trackW - inset * 2 - pressedThumb).toPx() }.coerceAtLeast(1f)

    val progress = remember { Animatable(if (checked) 1f else 0f) }
    var holding by remember { mutableStateOf(false) }

    val currentChecked by rememberUpdatedState(checked)
    val currentOnChange by rememberUpdatedState(onCheckedChange)

    LaunchedEffect(checked, reduced) {
        val target = if (checked) 1f else 0f
        if (!holding && (abs(progress.targetValue - target) >= 0.01f || !progress.isRunning)) {
            progress.animateTo(target, AirhandMotion.snappy(reduced))
        }
    }

    val p = progress.value.coerceIn(0f, 1f)
    val trackColor = lerp(c.surfaceContainerHighest, Brand.emerald, p)
    val borderColor = lerp(c.outline, Brand.emerald, p)

    val thumbWidth by animateDpAsState(
        targetValue = if (holding && enabled) pressedThumb else baseThumb,
        animationSpec = AirhandMotion.snappy(reduced = reduced, visibilityThreshold = Dp.VisibilityThreshold),
        label = "switchThumbWidth",
    )
    val thumbOffset = inset + (trackW - inset * 2 - thumbWidth) * progress.value

    val gestureMod = if (enabled) {
        Modifier.pointerInput(travelPx, reduced) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val velocityTracker = VelocityTracker()
                velocityTracker.addPosition(down.uptimeMillis, down.position)
                holding = true

                var dragged = false
                var rawProgress = progress.value.coerceIn(0f, 1f)
                var crossedMid = rawProgress >= 0.5f
                var totalDx = 0f
                var completedNormally = false

                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            completedNormally = true
                            holding = false
                            val next = if (dragged) {
                                val velPx = velocityTracker.calculateVelocity().x.coerceIn(-3000f, 3000f)
                                val velProg = velPx / travelPx
                                (progress.value + velProg * 0.08f) >= 0.5f
                            } else {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                !currentChecked
                            }
                            if (next != currentChecked) {
                                currentOnChange(next)
                            }
                            val velProg = if (dragged) velocityTracker.calculateVelocity().x.coerceIn(-3000f, 3000f) / travelPx else 0f
                            scope.launch {
                                progress.animateTo(
                                    targetValue = if (next) 1f else 0f,
                                    animationSpec = AirhandMotion.snappy(reduced),
                                    initialVelocity = velProg,
                                )
                            }
                            break
                        }

                        val delta = change.position - change.previousPosition
                        totalDx += delta.x
                        if (!dragged && abs(totalDx) > touchSlop) {
                            dragged = true
                            rawProgress = progress.value.coerceIn(0f, 1f)
                            scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.stop() }
                        }
                        if (dragged) {
                            change.consume()
                            rawProgress += delta.x / travelPx
                            val damped = rubberBand(rawProgress, 1f, factor = 0.06f)
                            velocityTracker.addPosition(change.uptimeMillis, change.position)

                            val nowPastMid = damped >= 0.5f
                            if (nowPastMid != crossedMid) {
                                crossedMid = nowPastMid
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                progress.snapTo(damped)
                            }
                        }
                    }
                } finally {
                    if (!completedNormally) {
                        holding = false
                        val target = if (currentChecked) 1f else 0f
                        scope.launch { progress.animateTo(target, AirhandMotion.snappy(reduced)) }
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(width = trackW, height = trackH)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .background(trackColor)
            .border(1.dp, borderColor, CircleShape)
            .semantics {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
            }
            .then(gestureMod),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(width = thumbWidth, height = baseThumb)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}
