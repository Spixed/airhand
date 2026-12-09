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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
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
import app.airhand.android.ui.Logo
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.rememberReducedMotion
import app.airhand.android.ui.theme.rubberBand
import app.airhand.android.ui.theme.velocityStretch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 宽屏 / 平板左侧竖向导航栏（`>= 600.dp` 自动启用）：
 * `80dp` 宽 + `surfaceContainerLow` 底色 + 右侧 `1dp` `outlineVariant` 分割线 + 异形屏安全区留白，
 * 同款硬件微压感选中胶囊、1:1 竖向槽内拖选与翡翠绿共享圆点。
 */
@Composable
fun AirhandNavRail(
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
    var dragVelocityY by remember { mutableFloatStateOf(0f) }

    val pressProgress by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = AirhandMotion.snappy(reduced),
        label = "railPillPress",
    )
    val pillBaseScaleX by animateFloatAsState(
        targetValue = if (holding) 0.965f else 1f,
        animationSpec = AirhandMotion.snappy(reduced),
        label = "railPillScaleX",
    )
    val pillBaseScaleY by animateFloatAsState(
        targetValue = if (holding) 0.955f else 1f,
        animationSpec = AirhandMotion.snappy(reduced),
        label = "railPillScaleY",
    )
    val pillBg = lerp(
        c.surfaceContainerHigh,
        Color.Black,
        pressProgress * if (isDark) 0.18f else 0.06f,
    )
    val pillBorderColor = lerp(c.outlineVariant, c.outline, pressProgress * 0.7f)
    val pillShape = RoundedCornerShape(14.dp)

    val slotHeight = 64.dp
    val slotHeightPx = with(density) { slotHeight.toPx() }.coerceAtLeast(1f)
    val maxOffsetPx = (slotHeightPx * (items.size - 1)).coerceAtLeast(0f)

    val offsetAnim = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }

    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentItems by rememberUpdatedState(items)
    val currentOnSelect by rememberUpdatedState(onSelect)

    LaunchedEffect(selectedIndex, slotHeightPx, reduced) {
        val target = selectedIndex * slotHeightPx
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

    val (vyStretch, vxStretch) = if (holding && !reduced) {
        velocityStretch(dragVelocityY, maxStretch = 0.04f)
    } else {
        1f to 1f
    }

    val railInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)

    Row(
        modifier = modifier
            .fillMaxHeight()
            .background(c.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(railInsets)
                .width(80.dp)
                .fillMaxHeight()
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Logo(size = 32.dp)
            Spacer(Modifier.height(24.dp))

            Box(
                modifier = Modifier
                    .width(68.dp)
                    .height(slotHeight * items.size)
                    .pointerInput(slotHeightPx, maxOffsetPx, reduced) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val velocityTracker = VelocityTracker()
                            velocityTracker.addPosition(down.uptimeMillis, down.position)
                            holding = true
                            dragVelocityY = 0f

                            val downSlot = (down.position.y / slotHeightPx).toInt().coerceIn(0, currentItems.lastIndex)
                            previewIndex = downSlot
                            if (downSlot != currentSelectedIndex) {
                                scope.launch {
                                    offsetAnim.animateTo(downSlot * slotHeightPx, AirhandMotion.snappy(reduced))
                                }
                            }

                            var dragged = false
                            var rawOffset = if (downSlot != currentSelectedIndex) downSlot * slotHeightPx else offsetAnim.value
                            var totalDy = 0f
                            var completedNormally = false

                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        completedNormally = true
                                        holding = false
                                        dragVelocityY = 0f
                                        val vel = if (dragged) velocityTracker.calculateVelocity().y.coerceIn(-4500f, 4500f) else 0f
                                        val finalIndex = if (dragged) {
                                            val projected = rawOffset + vel * 0.06f
                                            (projected / slotHeightPx).roundToInt().coerceIn(0, currentItems.lastIndex)
                                        } else {
                                            downSlot
                                        }
                                        previewIndex = finalIndex
                                        val targetOffset = finalIndex * slotHeightPx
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
                                    totalDy += delta.y
                                    if (!dragged && abs(totalDy) > touchSlop) {
                                        dragged = true
                                        rawOffset = offsetAnim.value
                                        scope.launch(start = CoroutineStart.UNDISPATCHED) { offsetAnim.stop() }
                                    }
                                    if (dragged) {
                                        change.consume()
                                        rawOffset += delta.y
                                        val damped = rubberBand(rawOffset, maxOffsetPx, factor = 0.16f)
                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                        dragVelocityY = velocityTracker.calculateVelocity().y

                                        val centerY = damped + slotHeightPx / 2f
                                        val newSlot = (centerY / slotHeightPx).toInt().coerceIn(0, currentItems.lastIndex)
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
                                    dragVelocityY = 0f
                                    previewIndex = currentSelectedIndex
                                    scope.launch {
                                        offsetAnim.animateTo(currentSelectedIndex * slotHeightPx, AirhandMotion.glide(reduced))
                                    }
                                }
                            }
                        }
                    },
            ) {
                Box(
                    Modifier
                        .offset { IntOffset(0, offsetAnim.value.roundToInt()) }
                        .fillMaxWidth()
                        .height(slotHeight)
                        .graphicsLayer {
                            scaleX = pillBaseScaleX * vxStretch
                            scaleY = pillBaseScaleY * vyStretch
                        }
                        .clip(pillShape)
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
                        .border(1.dp, pillBorderColor, pillShape),
                )

                val activeIndex = if (holding) previewIndex else selectedIndex
                Column(Modifier.fillMaxSize()) {
                    items.forEachIndexed { index, item ->
                        val isSelected = item.id == selectedId
                        val isActive = index == activeIndex
                        val fg by animateColorAsState(
                            targetValue = if (isActive) c.onSurface else c.onSurfaceVariant,
                            animationSpec = tween(if (reduced) 90 else 160),
                            label = "railItemFg",
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = when {
                                holding && isActive -> 0.965f
                                isActive -> 1.02f
                                else -> 1f
                            },
                            animationSpec = AirhandMotion.snappy(reduced),
                            label = "railItemIconScale",
                        )
                        val badgeRing by animateColorAsState(
                            targetValue = if (isActive) pillBg else c.surfaceContainerLow,
                            animationSpec = tween(if (reduced) 90 else 160),
                            label = "railBadgeRing",
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(slotHeight)
                                .padding(horizontal = 4.dp)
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
                            Spacer(Modifier.height(4.dp))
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
        Box(
            Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(c.outlineVariant),
        )
    }
}