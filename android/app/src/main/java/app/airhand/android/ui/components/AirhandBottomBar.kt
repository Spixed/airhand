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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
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
import app.airhand.android.ui.theme.heavyRubberBand
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

data class AirhandNavItem(
    val id: Int,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
    val badgeActive: Boolean = false,
)

/**
 * 荣耀 MagicOS 物理模型悬浮胶囊底栏（去玻璃折射版）：
 * - 外层容器无 `.clip()`，浮起气泡可自由探出外框边缘；
 * - 四层结构：外框（浅色克制影 / 深色可见外扩散底影）→ 常态选中胶囊 → 图标文字呼吸层 → 顶层通透浮起气泡；
 * - 拖动期采用高刚度 `liquidDragTrack` 水滴牵引 + 二维重阻尼越界 + 泊松比形变 + 外框 10% 极轻跟随。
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

    val bubbleAlpha by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = AirhandMotion.liquidFade(reduced),
        label = "bottomBarBubbleAlpha",
    )
    val zoomScaleX by animateFloatAsState(
        targetValue = if (holding && !reduced) 1.08f else 1f,
        animationSpec = AirhandMotion.liquidZoomX(reduced),
        label = "bottomBarZoomX",
    )
    val zoomScaleY by animateFloatAsState(
        targetValue = if (holding && !reduced) 1.20f else 1f,
        animationSpec = AirhandMotion.liquidZoomY(reduced),
        label = "bottomBarZoomY",
    )

    val barColor = if (isDark) {
        Color(0xFF1C1C21).copy(alpha = 0.94f)
    } else {
        Color(0xFFECEBE8).copy(alpha = 0.94f)
    }
    val barBorderColor = if (isDark) Color(0xFF2E2E35) else Color(0xFFDEDCD8)

    val restingPillBg = if (isDark) Color(0xFF2B2B32) else Color(0xFFFFFFFF)
    val restingPillBorder = if (isDark) Color(0xFF3A3A44) else Color(0xFFDCDAD5)

    val bubbleBg = if (isDark) Color(0xFF525260).copy(alpha = 0.36f) else Color.White.copy(alpha = 0.34f)
    val bubbleBorder = if (isDark) Color.White.copy(alpha = 0.34f) else Color.White.copy(alpha = 0.88f)

    val darkOuterShadowPaint = remember(density) {
        Paint().apply {
            color = Color.Black.copy(alpha = 0.45f)
            asFrameworkPaint().maskFilter = BlurMaskFilter(
                with(density) { 14.dp.toPx() },
                BlurMaskFilter.Blur.NORMAL,
            )
        }
    }
    val bubbleShadowPaint = remember(density, isDark) {
        Paint().apply {
            color = Color.Black.copy(alpha = if (isDark) 0.42f else 0.16f)
            asFrameworkPaint().maskFilter = BlurMaskFilter(
                with(density) { (if (isDark) 10.dp else 7.dp).toPx() },
                BlurMaskFilter.Blur.NORMAL,
            )
        }
    }
    val bubbleShadowPath = remember { Path() }

    val maxOverX = with(density) { 5.5.dp.toPx() }.coerceAtLeast(1f)
    val maxOverY = with(density) { 4.5.dp.toPx() }.coerceAtLeast(1f)
    val refPx = with(density) { 64.dp.toPx() }
    val maxOuterTx = with(density) { 1.8.dp.toPx() }.coerceAtLeast(1f)
    val maxOuterTy = with(density) { 1.5.dp.toPx() }.coerceAtLeast(1f)
    val outerRefPx = with(density) { 24.dp.toPx() }

    val outerTx = remember { Animatable(0f) }
    val outerTy = remember { Animatable(0f) }

    val outerOverXRatio = (abs(outerTx.value) / maxOuterTx).coerceIn(0f, 1f)
    val outerOverYRatio = (abs(outerTy.value) / maxOuterTy).coerceIn(0f, 1f)
    val outerScaleX = if (reduced) 1f else 1f + outerOverXRatio * 0.01f - outerOverYRatio * 0.005f
    val outerScaleY = if (reduced) 1f else 1f + outerOverYRatio * 0.01f - outerOverXRatio * 0.005f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 340.dp)
                .fillMaxWidth()
                .height(56.dp)
                .graphicsLayer {
                    translationX = outerTx.value
                    translationY = outerTy.value
                    scaleX = outerScaleX
                    scaleY = outerScaleY
                },
        ) {
            // 第一层：外框背景 + 均匀描边 + 浅/深色平衡阴影
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .then(
                        if (isDark) {
                            Modifier.drawBehind {
                                val r = size.height / 2f
                                val yOff = 4.dp.toPx()
                                val spreadX = 2.dp.toPx()
                                drawIntoCanvas { canvas ->
                                    canvas.drawRoundRect(
                                        left = -spreadX,
                                        top = yOff - 1.dp.toPx(),
                                        right = size.width + spreadX,
                                        bottom = size.height + yOff + 2.dp.toPx(),
                                        radiusX = r,
                                        radiusY = r,
                                        paint = darkOuterShadowPaint,
                                    )
                                }
                            }
                        } else {
                            Modifier
                        },
                    )
                    .shadow(
                        elevation = if (isDark) 14.dp else 3.dp,
                        shape = CircleShape,
                        clip = false,
                        ambientColor = if (isDark) Color.Black else Color.Black.copy(alpha = 0.05f),
                        spotColor = if (isDark) Color.Black else Color.Black.copy(alpha = 0.12f),
                    )
                    .background(barColor, CircleShape)
                    .border(1.dp, barBorderColor, CircleShape),
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp),
            ) {
                val slotWidth = maxWidth / items.size
                val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
                val maxOffsetPx = (slotWidthPx * (items.size - 1)).coerceAtLeast(0f)

                val offsetX = remember { Animatable(0f) }
                val offsetY = remember { Animatable(0f) }
                var initialized by remember { mutableStateOf(false) }

                val currentSelectedIndex by rememberUpdatedState(selectedIndex)
                val currentItems by rememberUpdatedState(items)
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
                    (abs(dragVelocityX) / 2400f).coerceIn(0f, 1f) * 0.11f +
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

                                val downSlot = (down.position.x / slotWidthPx).toInt().coerceIn(0, currentItems.lastIndex)
                                previewIndex = downSlot
                                val startedOnSelected = downSlot == currentSelectedIndex
                                val grabOffset = if (startedOnSelected) down.position.x - offsetX.value else slotWidthPx / 2f

                                var dragged = false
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
                                            scope.launch {
                                                outerTx.animateTo(0f, AirhandMotion.microRestore(reduced))
                                            }
                                            scope.launch {
                                                outerTy.animateTo(0f, AirhandMotion.microRestore(reduced))
                                            }
                                            scope.launch {
                                                offsetY.animateTo(0f, AirhandMotion.microRestore(reduced))
                                            }
                                            if (dragged) {
                                                val velX = velocityTracker.calculateVelocity().x.coerceIn(-4500f, 4500f)
                                                val projected = (lastTargetX.coerceIn(0f, maxOffsetPx) + velX * 0.08f).coerceIn(0f, maxOffsetPx)
                                                val finalIndex = (projected / slotWidthPx).roundToInt().coerceIn(0, currentItems.lastIndex)
                                                previewIndex = finalIndex
                                                val targetOffset = finalIndex * slotWidthPx
                                                if (finalIndex != currentSelectedIndex) {
                                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                    currentOnSelect(currentItems[finalIndex].id)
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
                                                    currentOnSelect(currentItems[finalIndex].id)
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
                                        if (!dragged && hypot(totalDx, totalDy) > touchSlop) {
                                            dragged = true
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
                                            val newSlot = (centerX / slotWidthPx).toInt().coerceIn(0, currentItems.lastIndex)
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
                                    if (!completedNormally) {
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
                    // 第二层：常态选中胶囊（图标下方，随气泡出现平滑淡出）
                    val restingAlpha = (1f - bubbleAlpha).coerceIn(0f, 1f)
                    if (restingAlpha > 0.01f) {
                        Box(
                            Modifier
                                .offset { IntOffset(offsetX.value.coerceIn(0f, maxOffsetPx).roundToInt(), 0) }
                                .width(slotWidth)
                                .fillMaxHeight()
                                .graphicsLayer { alpha = restingAlpha }
                                .background(restingPillBg, CircleShape)
                                .border(1.dp, restingPillBorder, CircleShape),
                        )
                    }

                    // 第三层：图标与文字层（拖动经过时按气泡中心距离轻微呼吸 0.94f..1.0f）
                    val activeIndex = if (holding) previewIndex else selectedIndex
                    val bubbleCenterX = offsetX.value.coerceIn(0f, maxOffsetPx) + slotWidthPx / 2f
                    Row(Modifier.fillMaxSize()) {
                        items.forEachIndexed { index, item ->
                            val isSelected = item.id == selectedId
                            val isActive = index == activeIndex
                            val slotCenterX = (index + 0.5f) * slotWidthPx
                            val distRatio = (abs(bubbleCenterX - slotCenterX) / slotWidthPx).coerceIn(0f, 1f)
                            val breathScale = if (reduced) 1f else 1f - 0.06f * distRatio * bubbleAlpha

                            val fg by animateColorAsState(
                                targetValue = if (isActive) c.onSurface else c.onSurfaceVariant,
                                animationSpec = tween(if (reduced) 90 else 160),
                                label = "navItemFg",
                            )
                            val badgeRing by animateColorAsState(
                                targetValue = if (isActive) lerp(restingPillBg, barColor, bubbleAlpha) else barColor,
                                animationSpec = tween(if (reduced) 90 else 160),
                                label = "navBadgeRing",
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .graphicsLayer {
                                        scaleX = breathScale
                                        scaleY = breathScale
                                    }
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
                                        modifier = Modifier.size(20.dp),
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

                    // 第四层：最顶层浮起液态气泡（压在图标与外框上方、不受外框裁切）
                    if (bubbleAlpha > 0.01f) {
                        Box(
                            Modifier
                                .offset { IntOffset(offsetX.value.roundToInt(), offsetY.value.roundToInt()) }
                                .width(slotWidth)
                                .fillMaxHeight()
                                .graphicsLayer {
                                    alpha = bubbleAlpha
                                    scaleX = bubbleScaleX
                                    scaleY = bubbleScaleY
                                }
                                .drawBehind {
                                    val r = size.height / 2f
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
                                .background(bubbleBg, CircleShape)
                                .border(1.25.dp, bubbleBorder, CircleShape),
                        )
                    }
                }
            }
        }
    }
}
