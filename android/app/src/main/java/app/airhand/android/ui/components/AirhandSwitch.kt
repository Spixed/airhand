package app.airhand.android.ui.components

import android.graphics.BlurMaskFilter
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.heavyRubberBand
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 同源 MagicOS 物理模型的精密开关：
 * - 外层 `46×26dp` 轨道无 `.clip()`，轨道仅保留 `≤ 1dp` 极轻耦合微动；
 * - 按住/水平拖动时，纯白滑块以 `liquidZoomX/Y` 浮起膨大至约 `25×22dp` 并可自由探出轨道边界；
 * - 拖过 `0f / 1f` 端点时滑块以 `heavyRubberBand` 探出并叠加二维微移与泊松比形变；
 * - 水平 `touchSlop` 门控确保不抢占外层垂直滚动，过中线触发 `CLOCK_TICK`。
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
    val insetPx = with(density) { inset.toPx() }
    val travelPx = with(density) { (trackW - inset * 2 - baseThumb).toPx() }.coerceAtLeast(1f)
    val maxOverX = with(density) { 4.5.dp.toPx() }.coerceAtLeast(1f)
    val maxOverY = with(density) { 3.5.dp.toPx() }.coerceAtLeast(1f)
    val refPx = with(density) { 56.dp.toPx() }
    val maxOuterTx = with(density) { 1.0.dp.toPx() }.coerceAtLeast(1f)
    val maxOuterTy = with(density) { 0.8.dp.toPx() }.coerceAtLeast(1f)
    val outerRefPx = with(density) { 24.dp.toPx() }

    val progress = remember { Animatable(if (checked) 1f else 0f) }
    val thumbOverX = remember { Animatable(0f) }
    val thumbOverY = remember { Animatable(0f) }
    val outerTx = remember { Animatable(0f) }
    val outerTy = remember { Animatable(0f) }

    var holding by remember { mutableStateOf(false) }
    var dragVelocityX by remember { mutableFloatStateOf(0f) }

    val currentChecked by rememberUpdatedState(checked)
    val currentOnChange by rememberUpdatedState(onCheckedChange)

    LaunchedEffect(checked, reduced) {
        val target = if (checked) 1f else 0f
        if (!holding && (abs(progress.targetValue - target) >= 0.01f || !progress.isRunning)) {
            progress.animateTo(target, AirhandMotion.liquidSettle(reduced))
        }
    }

    val p = progress.value.coerceIn(0f, 1f)
    val trackColor = lerp(c.surfaceContainerHighest, Brand.emerald, p)
    val borderColor = lerp(c.outline, Brand.emerald, p)

    val zoomScaleX by animateFloatAsState(
        targetValue = if (holding && enabled && !reduced) 1.25f else 1f,
        animationSpec = AirhandMotion.liquidZoomX(reduced),
        label = "switchZoomX",
    )
    val zoomScaleY by animateFloatAsState(
        targetValue = if (holding && enabled && !reduced) 1.10f else 1f,
        animationSpec = AirhandMotion.liquidZoomY(reduced),
        label = "switchZoomY",
    )

    val xStretch = if (reduced) 0f else {
        (abs(dragVelocityX) / 2000f).coerceIn(0f, 1f) * 0.10f +
            (abs(thumbOverX.value) / maxOverX).coerceIn(0f, 1f) * 0.06f
    }
    val yStretch = if (reduced) 0f else {
        (abs(thumbOverY.value) / maxOverY).coerceIn(0f, 1f) * 0.06f
    }
    val thumbScaleX = zoomScaleX * (1f + xStretch - yStretch * 0.5f)
    val thumbScaleY = zoomScaleY * (1f + yStretch - xStretch * 0.5f)

    val thumbShadowPaint = remember(density) {
        Paint().apply {
            color = Color.Black.copy(alpha = 0.22f)
            asFrameworkPaint().maskFilter = BlurMaskFilter(
                with(density) { 4.dp.toPx() },
                BlurMaskFilter.Blur.NORMAL,
            )
        }
    }
    val thumbShadowPath = remember { Path() }

    val gestureMod = if (enabled) {
        Modifier.pointerInput(travelPx, maxOverX, maxOverY, reduced) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val velocityTracker = VelocityTracker()
                velocityTracker.addPosition(down.uptimeMillis, down.position)
                holding = true
                dragVelocityX = 0f

                var dragged = false
                var abortedForScroll = false
                var rawProgress = progress.value.coerceIn(0f, 1f)
                var crossedMid = rawProgress >= 0.5f
                var completedNormally = false

                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            completedNormally = true
                            holding = false
                            dragVelocityX = 0f
                            val next = if (dragged) {
                                val velPx = velocityTracker.calculateVelocity().x.coerceIn(-3000f, 3000f)
                                val velProg = velPx / travelPx
                                (progress.value + velProg * 0.08f) >= 0.5f
                            } else {
                                change.consume()
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                !currentChecked
                            }
                            if (next != currentChecked) {
                                currentOnChange(next)
                            }
                            val velProg = if (dragged) {
                                velocityTracker.calculateVelocity().x.coerceIn(-3000f, 3000f) / travelPx
                            } else {
                                0f
                            }
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                progress.animateTo(
                                    targetValue = if (next) 1f else 0f,
                                    animationSpec = AirhandMotion.liquidSettle(reduced),
                                    initialVelocity = velProg,
                                )
                            }
                            scope.launch { thumbOverX.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                            scope.launch { thumbOverY.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                            scope.launch { outerTx.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                            scope.launch { outerTy.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                            break
                        }

                        val delta = change.position - change.previousPosition
                        val totalDx = change.position.x - down.position.x
                        val totalDy = change.position.y - down.position.y
                        if (!dragged) {
                            if (change.isConsumed || (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx))) {
                                abortedForScroll = true
                                break
                            }
                            if (abs(totalDx) > touchSlop) {
                                dragged = true
                                rawProgress = progress.value.coerceIn(0f, 1f)
                            }
                        }
                        if (dragged) {
                            change.consume()
                            rawProgress += delta.x / travelPx
                            val clamped = rawProgress.coerceIn(0f, 1f)
                            val overflowX = (rawProgress - clamped) * travelPx

                            val targetThumbOverX = if (reduced || overflowX == 0f) {
                                0f
                            } else {
                                heavyRubberBand(overflowX, maxOverX, refPx)
                            }
                            val targetThumbOverY = if (reduced) 0f else heavyRubberBand(totalDy, maxOverY, refPx)
                            val targetOuterTx = if (reduced || overflowX == 0f) {
                                0f
                            } else {
                                heavyRubberBand(overflowX * 0.1f, maxOuterTx, outerRefPx)
                            }
                            val targetOuterTy = if (reduced) {
                                0f
                            } else {
                                heavyRubberBand(totalDy * 0.1f, maxOuterTy, outerRefPx)
                            }

                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            dragVelocityX = velocityTracker.calculateVelocity().x

                            val nowPastMid = clamped >= 0.5f
                            if (nowPastMid != crossedMid) {
                                crossedMid = nowPastMid
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }

                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                progress.animateTo(clamped, AirhandMotion.liquidDragTrack(reduced))
                            }
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                thumbOverX.animateTo(targetThumbOverX, AirhandMotion.liquidDragTrack(reduced))
                            }
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                thumbOverY.animateTo(targetThumbOverY, AirhandMotion.liquidDragTrack(reduced))
                            }
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                outerTx.animateTo(targetOuterTx, AirhandMotion.liquidDragTrack(reduced))
                            }
                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                outerTy.animateTo(targetOuterTy, AirhandMotion.liquidDragTrack(reduced))
                            }
                        }
                    }
                } finally {
                    if (!completedNormally || abortedForScroll) {
                        holding = false
                        dragVelocityX = 0f
                        val target = if (currentChecked) 1f else 0f
                        scope.launch { progress.animateTo(target, AirhandMotion.liquidSettle(reduced)) }
                        scope.launch { thumbOverX.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                        scope.launch { thumbOverY.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                        scope.launch { outerTx.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                        scope.launch { outerTy.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                translationX = outerTx.value
                translationY = outerTy.value
            }
            .size(width = trackW, height = trackH)
            .alpha(if (enabled) 1f else 0.45f)
            .semantics {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
            }
            .then(gestureMod),
        contentAlignment = Alignment.CenterStart,
    ) {
        // 轨道背景（仅背景层画圆角，不裁切浮起滑块）
        Box(
            Modifier
                .matchParentSize()
                .background(trackColor, CircleShape)
                .border(1.dp, borderColor, CircleShape),
        )

        // 纯白浮起滑块（可自由膨大并探出轨道端点）
        Box(
            modifier = Modifier
                .offset {
                    IntOffset(
                        (insetPx + progress.value * travelPx + thumbOverX.value).roundToInt(),
                        thumbOverY.value.roundToInt(),
                    )
                }
                .size(baseThumb)
                .graphicsLayer {
                    scaleX = thumbScaleX
                    scaleY = thumbScaleY
                }
                .drawBehind {
                    val r = size.height / 2f
                    thumbShadowPath.reset()
                    thumbShadowPath.addRoundRect(RoundRect(0f, 0f, size.width, size.height, r, r))
                    drawIntoCanvas { canvas ->
                        canvas.save()
                        canvas.clipPath(thumbShadowPath, ClipOp.Difference)
                        canvas.drawRoundRect(
                            left = 0f,
                            top = 1.5.dp.toPx(),
                            right = size.width,
                            bottom = size.height + 1.5.dp.toPx(),
                            radiusX = r,
                            radiusY = r,
                            paint = thumbShadowPaint,
                        )
                        canvas.restore()
                    }
                }
                .background(Color.White, CircleShape),
        )
    }
}
