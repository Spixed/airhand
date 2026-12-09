package app.airhand.android.ui.components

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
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
import app.airhand.android.ui.theme.rememberReducedMotion
import app.airhand.android.ui.theme.rubberBand
import app.airhand.android.ui.theme.velocityStretch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 精密分段控制器：同源硬件微压感（按住滑块微下压 `0.97f` + 顶部 `2dp` 内暗影），
 * 支持点击与 1:1 水平拖选、克制速度形变（`0.035f`）、边缘橡皮筋（`0.14f`）及跨格触觉刻度。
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
    val baseThumbColor = if (isDark) c.surfaceContainerHighest else c.surfaceContainerLowest
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)

    var holding by remember { mutableStateOf(false) }
    var previewIndex by remember { mutableIntStateOf(selectedIndex) }
    var dragVelocityX by remember { mutableFloatStateOf(0f) }

    val pressProgress by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = AirhandMotion.snappy(reduced),
        label = "segmentedPress",
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (holding) 0.97f else 1f,
        animationSpec = AirhandMotion.snappy(reduced),
        label = "segmentedScale",
    )
    val thumbColor = lerp(
        baseThumbColor,
        Color.Black,
        pressProgress * if (isDark) 0.16f else 0.05f,
    )
    val thumbBorderColor = lerp(c.outlineVariant, c.outline, pressProgress * 0.7f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(c.surfaceContainerHigh)
            .border(1.dp, c.outlineVariant, outerShape)
            .padding(3.dp),
    ) {
        val slotWidth = maxWidth / options.size
        val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
        val maxOffsetPx = (slotWidthPx * (options.size - 1)).coerceAtLeast(0f)
        val slotHeight = 38.dp

        val offsetAnim = remember { Animatable(0f) }
        var initialized by remember { mutableStateOf(false) }

        val currentSelectedIndex by rememberUpdatedState(selectedIndex)
        val currentOptions by rememberUpdatedState(options)
        val currentOnSelect by rememberUpdatedState(onSelect)

        LaunchedEffect(selectedIndex, slotWidthPx, reduced) {
            val target = selectedIndex * slotWidthPx
            if (!holding) {
                previewIndex = selectedIndex
                if (!initialized) {
                    offsetAnim.snapTo(target)
                    initialized = true
                } else if (abs(offsetAnim.targetValue - target) >= 0.5f || !offsetAnim.isRunning) {
                    offsetAnim.animateTo(target, AirhandMotion.glide(reduced))
                }
            }
        }

        val (vxStretch, vyStretch) = if (holding && !reduced) {
            velocityStretch(dragVelocityX, maxStretch = 0.035f)
        } else {
            1f to 1f
        }

        Box(
            Modifier
                .fillMaxWidth()
                .pointerInput(slotWidthPx, maxOffsetPx, reduced) {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)
                        holding = true
                        dragVelocityX = 0f

                        val downSlot = (down.position.x / slotWidthPx).toInt().coerceIn(0, currentOptions.lastIndex)
                        previewIndex = downSlot
                        if (downSlot != currentSelectedIndex) {
                            scope.launch {
                                offsetAnim.animateTo(downSlot * slotWidthPx, AirhandMotion.snappy(reduced))
                            }
                        }

                        var dragged = false
                        var rawOffset = if (downSlot != currentSelectedIndex) downSlot * slotWidthPx else offsetAnim.value
                        var totalDx = 0f
                        var completedNormally = false

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    completedNormally = true
                                    holding = false
                                    dragVelocityX = 0f
                                    val vel = if (dragged) velocityTracker.calculateVelocity().x.coerceIn(-4500f, 4500f) else 0f
                                    val finalIndex = if (dragged) {
                                        val projected = rawOffset + vel * 0.06f
                                        (projected / slotWidthPx).roundToInt().coerceIn(0, currentOptions.lastIndex)
                                    } else {
                                        downSlot
                                    }
                                    previewIndex = finalIndex
                                    val targetOffset = finalIndex * slotWidthPx
                                    if (finalIndex != currentSelectedIndex || !dragged) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    if (finalIndex != currentSelectedIndex) {
                                        currentOnSelect(currentOptions[finalIndex])
                                    }
                                    scope.launch {
                                        offsetAnim.animateTo(
                                            targetValue = targetOffset,
                                            animationSpec = AirhandMotion.glide(reduced),
                                            initialVelocity = vel,
                                        )
                                    }
                                    break
                                }

                                val delta = change.position - change.previousPosition
                                totalDx += delta.x
                                if (!dragged && abs(totalDx) > touchSlop) {
                                    dragged = true
                                    rawOffset = offsetAnim.value
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetAnim.stop() }
                                }
                                if (dragged) {
                                    change.consume()
                                    rawOffset += delta.x
                                    val damped = rubberBand(rawOffset, maxOffsetPx, factor = 0.14f)
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    dragVelocityX = velocityTracker.calculateVelocity().x

                                    val centerX = damped + slotWidthPx / 2f
                                    val newSlot = (centerX / slotWidthPx).toInt().coerceIn(0, currentOptions.lastIndex)
                                    if (newSlot != previewIndex) {
                                        previewIndex = newSlot
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        offsetAnim.snapTo(damped)
                                    }
                                }
                            }
                        } finally {
                            if (!completedNormally) {
                                holding = false
                                dragVelocityX = 0f
                                previewIndex = currentSelectedIndex
                                scope.launch {
                                    offsetAnim.animateTo(currentSelectedIndex * slotWidthPx, AirhandMotion.glide(reduced))
                                }
                            }
                        }
                    }
                },
        ) {
            Box(
                Modifier
                    .offset { IntOffset(offsetAnim.value.roundToInt(), 0) }
                    .width(slotWidth)
                    .height(slotHeight)
                    .graphicsLayer {
                        scaleX = thumbScale * vxStretch
                        scaleY = thumbScale * vyStretch
                    }
                    .clip(thumbShape)
                    .background(thumbColor)
                    .drawWithContent {
                        drawContent()
                        if (pressProgress > 0.01f) {
                            val shadowH = 2.dp.toPx()
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.Black.copy(alpha = 0.10f * pressProgress), Color.Transparent),
                                    startY = 0f,
                                    endY = shadowH,
                                ),
                                size = Size(size.width, shadowH),
                            )
                        }
                    }
                    .border(1.dp, thumbBorderColor, thumbShape),
            )

            val activeIndex = if (holding) previewIndex else selectedIndex
            Row(Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, option ->
                    val isSelected = index == selectedIndex
                    val isActive = index == activeIndex
                    val fg by animateColorAsState(
                        targetValue = if (isActive) c.onSurface else c.onSurfaceVariant,
                        animationSpec = tween(if (reduced) 90 else 160),
                        label = "segmentedFg",
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(slotHeight)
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
        }
    }
}