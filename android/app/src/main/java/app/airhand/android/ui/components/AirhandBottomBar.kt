package app.airhand.android.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.rememberReducedMotion
import app.airhand.android.ui.theme.rubberBand
import app.airhand.android.ui.theme.velocityStretch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

data class AirhandNavItem(
    val id: Int,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
    val badgeActive: Boolean = false,
)

/**
 * 精密硬件微压感悬浮底栏：
 * 按住时选中胶囊向内微压并叠加顶部 `2dp` 极细内暗影；支持 1:1 槽内拖拽、克制速度形变（≤4%）、
 * 边缘橡皮筋及跨槽 `CLOCK_TICK` 触觉刻度。
 */
@Composable
fun AirhandBottomBar(
    items: List<AirhandNavItem>,
    selectedId: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current
    val c = MaterialTheme.colorScheme
    val isDark = c.surface.luminance() < 0.5f
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    var holding by remember { mutableStateOf(false) }
    var previewIndex by remember { mutableIntStateOf(selectedIndex) }
    var dragVelocityX by remember { mutableFloatStateOf(0f) }

    val pressProgress by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = AirhandMotion.snappy(reduced),
        label = "floatingPillPress",
    )
    val pillBaseScaleX by animateFloatAsState(
        targetValue = if (holding) 0.965f else 1f,
        animationSpec = AirhandMotion.snappy(reduced),
        label = "floatingPillScaleX",
    )
    val pillBaseScaleY by animateFloatAsState(
        targetValue = if (holding) 0.955f else 1f,
        animationSpec = AirhandMotion.snappy(reduced),
        label = "floatingPillScaleY",
    )
    val pillBg = lerp(
        c.surfaceContainerHigh,
        Color.Black,
        pressProgress * if (isDark) 0.18f else 0.06f,
    )
    val pillBorderColor = lerp(c.outlineVariant, c.outline, pressProgress * 0.7f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .fillMaxWidth()
                .height(56.dp),
            shape = CircleShape,
            color = c.surfaceContainer,
            border = BorderStroke(1.dp, c.outlineVariant),
            shadowElevation = 6.dp,
            tonalElevation = 0.dp,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            ) {
                val slotWidth = maxWidth / items.size
                val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
                val maxOffsetPx = (slotWidthPx * (items.size - 1)).coerceAtLeast(0f)

                val offsetAnim = remember { Animatable(0f) }
                var initialized by remember { mutableStateOf(false) }

                val currentSelectedIndex by rememberUpdatedState(selectedIndex)
                val currentItems by rememberUpdatedState(items)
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
                    velocityStretch(dragVelocityX, maxStretch = 0.04f)
                } else {
                    1f to 1f
                }

                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(slotWidthPx, maxOffsetPx, reduced) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(down.uptimeMillis, down.position)
                                holding = true
                                dragVelocityX = 0f

                                val downSlot = (down.position.x / slotWidthPx).toInt().coerceIn(0, currentItems.lastIndex)
                                previewIndex = downSlot
                                if (downSlot != currentSelectedIndex) {
                                    val snapTarget = downSlot * slotWidthPx
                                    scope.launch {
                                        offsetAnim.animateTo(snapTarget, AirhandMotion.snappy(reduced))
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
                                                (projected / slotWidthPx).roundToInt().coerceIn(0, currentItems.lastIndex)
                                            } else {
                                                downSlot
                                            }
                                            previewIndex = finalIndex
                                            val targetOffset = finalIndex * slotWidthPx
                                            if (finalIndex != currentSelectedIndex || !dragged) {
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            }
                                            if (finalIndex != currentSelectedIndex) {
                                                currentOnSelect(currentItems[finalIndex].id)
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
                                            val damped = rubberBand(rawOffset, maxOffsetPx, factor = 0.16f)
                                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                                            dragVelocityX = velocityTracker.calculateVelocity().x

                                            val centerX = damped + slotWidthPx / 2f
                                            val newSlot = (centerX / slotWidthPx).toInt().coerceIn(0, currentItems.lastIndex)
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
                            .fillMaxHeight()
                            .graphicsLayer {
                                scaleX = pillBaseScaleX * vxStretch
                                scaleY = pillBaseScaleY * vyStretch
                            }
                            .clip(CircleShape)
                            .background(pillBg)
                            .drawWithContent {
                                drawContent()
                                if (pressProgress > 0.01f) {
                                    val shadowH = 2.dp.toPx()
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(Color.Black.copy(alpha = 0.12f * pressProgress), Color.Transparent),
                                            startY = 0f,
                                            endY = shadowH,
                                        ),
                                        size = Size(size.width, shadowH),
                                    )
                                }
                            }
                            .border(1.dp, pillBorderColor, CircleShape),
                    )

                    val activeIndex = if (holding) previewIndex else selectedIndex
                    Row(Modifier.fillMaxSize()) {
                        items.forEachIndexed { index, item ->
                            val isSelected = item.id == selectedId
                            val isActive = index == activeIndex
                            val fg by animateColorAsState(
                                targetValue = if (isActive) c.onSurface else c.onSurfaceVariant,
                                animationSpec = tween(if (reduced) 90 else 160),
                                label = "navItemFg",
                            )
                            val iconScale by animateFloatAsState(
                                targetValue = when {
                                    holding && isActive -> 0.965f
                                    isActive -> 1.02f
                                    else -> 1f
                                },
                                animationSpec = AirhandMotion.snappy(reduced),
                                label = "navItemIconScale",
                            )
                            val badgeRing by animateColorAsState(
                                targetValue = if (isActive) pillBg else c.surfaceContainer,
                                animationSpec = tween(if (reduced) 90 else 160),
                                label = "navBadgeRing",
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .semantics {
                                        role = Role.Tab
                                        selected = isSelected
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isActive) item.selectedIcon else item.icon,
                                        contentDescription = null,
                                        tint = fg,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .graphicsLayer {
                                                scaleX = iconScale
                                                scaleY = iconScale
                                            },
                                    )
                                    if (item.badgeActive) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset(x = 4.dp, y = (-2).dp)
                                                .size(10.dp)
                                                .background(badgeRing, CircleShape)
                                                .padding(1.5.dp)
                                                .background(Brand.emerald, CircleShape),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = item.label,
                                    color = fg,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}