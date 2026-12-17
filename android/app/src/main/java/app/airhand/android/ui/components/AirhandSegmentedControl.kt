package app.airhand.android.ui.components

import android.graphics.BlurMaskFilter
import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected as semSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.heavyRubberBand
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 同源 MagicOS 物理模型的极简分段控制器：
 * - 外框无 `.clip()`，仅凹槽背景绘制圆角，顶层浮起液态气泡自由溢出；
 * - 水平 `touchSlop` 接管门控，绝不抢占 `SettingsTab` 等外层页面的垂直滚动；
 * - 水平接管后支持 `liquidDragTrack` 弹簧牵引 + 二维越界（4dp × 3.5dp）+ 错位果冻浮起（1.05f × 1.15f）+ 外框 ≤1.2dp 微跟。
 */
@Composable
fun <T> AirhandSegmentedControl(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    icon: ((T) -> ImageVector)? = null,
) {
    if (options.isEmpty()) return
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    val isDark = c.surface.luminance() < 0.5f
    val outerShape = RoundedCornerShape(10.dp)
    val thumbShape = RoundedCornerShape(8.dp)
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)

    var holding by remember { mutableStateOf(false) }
    var previewIndex by remember { mutableIntStateOf(selectedIndex) }
    var dragVelocityX by remember { mutableFloatStateOf(0f) }

    val bubbleAlpha by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = AirhandMotion.liquidFade(reduced),
        label = "segmentedBubbleAlpha",
    )
    val zoomScaleX by animateFloatAsState(
        targetValue = if (holding && !reduced) 1.05f else 1f,
        animationSpec = AirhandMotion.liquidZoomX(reduced),
        label = "segmentedZoomX",
    )
    val zoomScaleY by animateFloatAsState(
        targetValue = if (holding && !reduced) 1.15f else 1f,
        animationSpec = AirhandMotion.liquidZoomY(reduced),
        label = "segmentedZoomY",
    )

    val trackBg = if (isDark) Color(0xFF111113) else Color(0xFFEEEDEA)
    val trackBorderColor = if (isDark) Color(0xFF27272B) else Color(0xFFE2E0DC)

    val restingThumbBg = if (isDark) Color(0xFF2A2A30) else Color(0xFFFFFFFF)
    val restingThumbBorder = if (isDark) Color(0xFF3A3A42) else Color(0xFFD5D3CE)

    val bubbleBg = if (isDark) Color(0xFF525260).copy(alpha = 0.36f) else Color.White.copy(alpha = 0.34f)
    val bubbleBorder = if (isDark) Color.White.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.88f)

    val bubbleShadowPaint = remember(density, isDark) {
        Paint().apply {
            color = Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f)
            asFrameworkPaint().maskFilter = BlurMaskFilter(
                with(density) { (if (isDark) 9.dp else 6.dp).toPx() },
                BlurMaskFilter.Blur.NORMAL,
            )
        }
    }
    val bubbleShadowPath = remember { Path() }

    val maxOverX = with(density) { 4.dp.toPx() }.coerceAtLeast(1f)
    val maxOverY = with(density) { 3.5.dp.toPx() }.coerceAtLeast(1f)
    val refPx = with(density) { 56.dp.toPx() }
    val maxOuterTx = with(density) { 1.2.dp.toPx() }.coerceAtLeast(1f)
    val maxOuterTy = with(density) { 1.0.dp.toPx() }.coerceAtLeast(1f)
    val outerRefPx = with(density) { 24.dp.toPx() }

    val outerTx = remember { Animatable(0f) }
    val outerTy = remember { Animatable(0f) }

    val outerOverXRatio = (abs(outerTx.value) / maxOuterTx).coerceIn(0f, 1f)
    val outerOverYRatio = (abs(outerTy.value) / maxOuterTy).coerceIn(0f, 1f)
    val outerScaleX = if (reduced) 1f else 1f + outerOverXRatio * 0.008f - outerOverYRatio * 0.004f
    val outerScaleY = if (reduced) 1f else 1f + outerOverYRatio * 0.008f - outerOverXRatio * 0.004f

    val slotHeight = 38.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(slotHeight + 6.dp)
            .graphicsLayer {
                translationX = outerTx.value
                translationY = outerTy.value
                scaleX = outerScaleX
                scaleY = outerScaleY
            },
    ) {
        // 第一层：凹槽背景（仅背景层画圆角，外框不裁切顶层浮起气泡）
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(trackBg, outerShape)
                .border(1.dp, trackBorderColor, outerShape),
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp),
        ) {
            val slotWidth = maxWidth / options.size
            val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
            val maxOffsetPx = (slotWidthPx * (options.size - 1)).coerceAtLeast(0f)

            val offsetX = remember { Animatable(0f) }
            val offsetY = remember { Animatable(0f) }
            var initialized by remember { mutableStateOf(false) }

            val currentSelectedIndex by rememberUpdatedState(selectedIndex)
            val currentOptions by rememberUpdatedState(options)
            val currentOnSelect by rememberUpdatedState(onSelect)

            LaunchedEffect(selectedIndex, slotWidthPx, reduced) {
                val target = selectedIndex * slotWidthPx
                if (!holding) {
                    previewIndex = selectedIndex
                    if (!initialized) {
                        offsetX.snapTo(target)
                        initialized = true
                    } else if (abs(offsetX.targetValue - target) >= 0.5f || !offsetX.isRunning) {
                        offsetX.animateTo(
                            targetValue = target,
                            animationSpec = AirhandMotion.liquidSettle(reduced),
                            initialVelocity = offsetX.velocity,
                        )
                    }
                }
            }

            val currentOverX = offsetX.value - offsetX.value.coerceIn(0f, maxOffsetPx)
            val xStretch = if (reduced) 0f else {
                (abs(dragVelocityX) / 2400f).coerceIn(0f, 1f) * 0.10f +
                    (abs(currentOverX) / maxOverX).coerceIn(0f, 1f) * 0.06f
            }
            val yStretch = if (reduced) 0f else {
                (abs(offsetY.value) / maxOverY).coerceIn(0f, 1f) * 0.06f
            }
            val bubbleScaleX = zoomScaleX * (1f + xStretch - yStretch * 0.5f)
            val bubbleScaleY = zoomScaleY * (1f + yStretch - xStretch * 0.5f)

            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(slotWidthPx, maxOffsetPx, maxOverX, maxOverY, reduced) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val velocityTracker = VelocityTracker()
                            velocityTracker.addPosition(down.uptimeMillis, down.position)
                            holding = true
                            dragVelocityX = 0f

                            val downSlot = (down.position.x / slotWidthPx).toInt().coerceIn(0, currentOptions.lastIndex)
                            previewIndex = downSlot
                            val startedOnSelected = downSlot == currentSelectedIndex
                            val grabOffset = if (startedOnSelected) down.position.x - offsetX.value else slotWidthPx / 2f

                            var dragged = false
                            var abortedForScroll = false
                            var lastTargetX = offsetX.value.coerceIn(0f, maxOffsetPx)
                            var completedNormally = false

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        completedNormally = true
                                        holding = false
                                        dragVelocityX = 0f
                                        scope.launch { outerTx.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                        scope.launch { outerTy.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                        scope.launch { offsetY.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                        if (dragged) {
                                            val velX = velocityTracker.calculateVelocity().x.coerceIn(-4500f, 4500f)
                                            val projected = (lastTargetX.coerceIn(0f, maxOffsetPx) + velX * 0.08f).coerceIn(0f, maxOffsetPx)
                                            val finalIndex = (projected / slotWidthPx).roundToInt().coerceIn(0, currentOptions.lastIndex)
                                            previewIndex = finalIndex
                                            val targetOffset = finalIndex * slotWidthPx
                                            if (finalIndex != currentSelectedIndex) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                currentOnSelect(currentOptions[finalIndex])
                                            }
                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                offsetX.animateTo(
                                                    targetValue = targetOffset,
                                                    animationSpec = AirhandMotion.liquidSettle(reduced),
                                                    initialVelocity = velX,
                                                )
                                            }
                                        } else {
                                            val finalIndex = downSlot
                                            previewIndex = finalIndex
                                            val targetOffset = finalIndex * slotWidthPx
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            if (finalIndex != currentSelectedIndex) {
                                                currentOnSelect(currentOptions[finalIndex])
                                            }
                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                offsetX.animateTo(
                                                    targetValue = targetOffset,
                                                    animationSpec = AirhandMotion.liquidSettle(reduced),
                                                    initialVelocity = offsetX.velocity,
                                                )
                                            }
                                        }
                                        break
                                    }

                                    val totalDx = change.position.x - down.position.x
                                    val totalDy = change.position.y - down.position.y
                                    if (!dragged) {
                                        if (change.isConsumed || (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx))) {
                                            abortedForScroll = true
                                            break
                                        }
                                        if (abs(totalDx) > touchSlop) {
                                            dragged = true
                                        }
                                    }
                                    if (dragged) {
                                        change.consume()
                                        val rawX = change.position.x - grabOffset
                                        val clampedX = rawX.coerceIn(0f, maxOffsetPx)
                                        val overflowX = rawX - clampedX
                                        val dampedOverX = if (reduced || overflowX == 0f) {
                                            0f
                                        } else {
                                            heavyRubberBand(overflowX, maxOverX, refPx)
                                        }
                                        val targetBubbleX = clampedX + dampedOverX
                                        lastTargetX = targetBubbleX

                                        val targetBubbleY = if (reduced) 0f else heavyRubberBand(totalDy, maxOverY, refPx)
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

                                        val centerX = offsetX.value.coerceIn(0f, maxOffsetPx) + slotWidthPx / 2f
                                        val newSlot = (centerX / slotWidthPx).toInt().coerceIn(0, currentOptions.lastIndex)
                                        if (newSlot != previewIndex) {
                                            previewIndex = newSlot
                                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        }

                                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            offsetX.animateTo(targetBubbleX, AirhandMotion.liquidDragTrack(reduced))
                                        }
                                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                            offsetY.animateTo(targetBubbleY, AirhandMotion.liquidDragTrack(reduced))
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
                                    previewIndex = currentSelectedIndex
                                    scope.launch { outerTx.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                    scope.launch { outerTy.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                    scope.launch { offsetY.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                    scope.launch {
                                        offsetX.animateTo(
                                            targetValue = currentSelectedIndex * slotWidthPx,
                                            animationSpec = AirhandMotion.liquidSettle(reduced),
                                            initialVelocity = offsetX.velocity,
                                        )
                                    }
                                }
                            }
                        }
                    },
            ) {
                // 第二层：常态选中胶囊（文字下方）
                val restingAlpha = (1f - bubbleAlpha).coerceIn(0f, 1f)
                if (restingAlpha > 0.01f) {
                    Box(
                        Modifier
                            .offset { IntOffset(offsetX.value.coerceIn(0f, maxOffsetPx).roundToInt(), 0) }
                            .width(slotWidth)
                            .height(slotHeight)
                            .graphicsLayer { alpha = restingAlpha }
                            .background(restingThumbBg, thumbShape)
                            .border(1.dp, restingThumbBorder, thumbShape),
                    )
                }

                // 第三层：图标与文字层
                val activeIndex = if (holding) previewIndex else selectedIndex
                val bubbleCenterX = offsetX.value.coerceIn(0f, maxOffsetPx) + slotWidthPx / 2f
                Row(Modifier.fillMaxWidth()) {
                    options.forEachIndexed { index, option ->
                        val isSelected = index == selectedIndex
                        val isActive = index == activeIndex
                        val slotCenterX = (index + 0.5f) * slotWidthPx
                        val distRatio = (abs(bubbleCenterX - slotCenterX) / slotWidthPx).coerceIn(0f, 1f)
                        val breathScale = if (reduced) 1f else 1f - 0.05f * distRatio * bubbleAlpha

                        val fg by animateColorAsState(
                            targetValue = if (isActive) c.onSurface else c.onSurfaceVariant,
                            animationSpec = tween(if (reduced) 90 else 160),
                            label = "segmentedFg",
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(slotHeight)
                                .graphicsLayer {
                                    scaleX = breathScale
                                    scaleY = breathScale
                                }
                                .semantics {
                                    role = Role.Tab
                                    semSelected = isSelected
                                }
                                .padding(horizontal = 8.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (icon != null) {
                                Icon(icon(option), null, tint = fg, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(
                                text = label(option),
                                color = fg,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // 第四层：最顶层浮起液态气泡（不受外框裁切）
                if (bubbleAlpha > 0.01f) {
                    Box(
                        Modifier
                            .offset { IntOffset(offsetX.value.roundToInt(), offsetY.value.roundToInt()) }
                            .width(slotWidth)
                            .height(slotHeight)
                            .graphicsLayer {
                                alpha = bubbleAlpha
                                scaleX = bubbleScaleX
                                scaleY = bubbleScaleY
                            }
                            .drawBehind {
                                val r = 8.dp.toPx()
                                bubbleShadowPath.reset()
                                bubbleShadowPath.addRoundRect(RoundRect(0f, 0f, size.width, size.height, r, r))
                                drawIntoCanvas { canvas ->
                                    canvas.save()
                                    canvas.clipPath(bubbleShadowPath, ClipOp.Difference)
                                    canvas.drawRoundRect(
                                        left = 0f,
                                        top = 2.dp.toPx(),
                                        right = size.width,
                                        bottom = size.height + 2.dp.toPx(),
                                        radiusX = r,
                                        radiusY = r,
                                        paint = bubbleShadowPaint,
                                    )
                                    canvas.restore()
                                }
                            }
                            .background(bubbleBg, thumbShape)
                            .border(1.25.dp, bubbleBorder, thumbShape),
                    )
                }
            }
        }
    }
}
