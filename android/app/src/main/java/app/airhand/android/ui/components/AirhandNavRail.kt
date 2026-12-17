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
import app.airhand.android.ui.theme.heavyRubberBand
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 宽屏 / 平板左侧竖向导航栏（`>= 600.dp` 自动启用），竖向对称同步荣耀 MagicOS 底栏物理模型：
 * - 外层轨道框无 `.clip()`，浮起液态气泡压在图标与外框上方自由溢出；
 * - 四层非裁切层级 + `liquidDragTrack` 水滴牵引 + 二维重阻尼越界 + 泊松比形变 + 外框 10% 微跟随。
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

    val bubbleAlpha by animateFloatAsState(
        targetValue = if (holding) 1f else 0f,
        animationSpec = AirhandMotion.liquidFade(reduced),
        label = "railBubbleAlpha",
    )
    val zoomScaleX by animateFloatAsState(
        targetValue = if (holding && !reduced) 1.16f else 1f,
        animationSpec = AirhandMotion.liquidZoomX(reduced),
        label = "railZoomX",
    )
    val zoomScaleY by animateFloatAsState(
        targetValue = if (holding && !reduced) 1.08f else 1f,
        animationSpec = AirhandMotion.liquidZoomY(reduced),
        label = "railZoomY",
    )

    val railBg = if (isDark) Color(0xFF141417) else Color(0xFFF5F5F4)
    val dividerColor = if (isDark) Color(0xFF2A2A2E) else Color(0xFFDEDCD8)

    val frameBg = if (isDark) {
        Color(0xFF1C1C21).copy(alpha = 0.94f)
    } else {
        Color(0xFFECEBE8).copy(alpha = 0.94f)
    }
    val frameBorder = if (isDark) Color(0xFF2E2E35) else Color(0xFFDEDCD8)
    val frameShape = RoundedCornerShape(18.dp)

    val restingPillBg = if (isDark) Color(0xFF2B2B32) else Color(0xFFFFFFFF)
    val restingPillBorder = if (isDark) Color(0xFF3A3A44) else Color(0xFFDCDAD5)
    val pillShape = RoundedCornerShape(14.dp)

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

    val slotHeight = 64.dp
    val slotHeightPx = with(density) { slotHeight.toPx() }.coerceAtLeast(1f)
    val maxOffsetPx = (slotHeightPx * (items.size - 1)).coerceAtLeast(0f)

    val maxOverY = with(density) { 5.5.dp.toPx() }.coerceAtLeast(1f)
    val maxOverX = with(density) { 4.5.dp.toPx() }.coerceAtLeast(1f)
    val refPx = with(density) { 64.dp.toPx() }
    val maxOuterTy = with(density) { 1.8.dp.toPx() }.coerceAtLeast(1f)
    val maxOuterTx = with(density) { 1.5.dp.toPx() }.coerceAtLeast(1f)
    val outerRefPx = with(density) { 24.dp.toPx() }

    val outerTx = remember { Animatable(0f) }
    val outerTy = remember { Animatable(0f) }
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    var initialized by remember { mutableStateOf(false) }

    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentItems by rememberUpdatedState(items)
    val currentOnSelect by rememberUpdatedState(onSelect)

    LaunchedEffect(selectedIndex, slotHeightPx, reduced) {
        val target = selectedIndex * slotHeightPx
        if (!holding) {
            previewIndex = selectedIndex
            if (!initialized) {
                offsetY.snapTo(target)
                initialized = true
            } else if (abs(offsetY.targetValue - target) >= 0.5f || !offsetY.isRunning) {
                offsetY.animateTo(
                    targetValue = target,
                    animationSpec = AirhandMotion.liquidSettle(reduced),
                    initialVelocity = offsetY.velocity,
                )
            }
        }
    }

    val currentOverY = offsetY.value - offsetY.value.coerceIn(0f, maxOffsetPx)
    val yStretch = if (reduced) 0f else {
        (abs(dragVelocityY) / 2400f).coerceIn(0f, 1f) * 0.11f +
            (abs(currentOverY) / maxOverY).coerceIn(0f, 1f) * 0.06f
    }
    val xStretch = if (reduced) 0f else {
        (abs(offsetX.value) / maxOverX).coerceIn(0f, 1f) * 0.06f
    }
    val bubbleScaleX = zoomScaleX * (1f + xStretch - yStretch * 0.5f)
    val bubbleScaleY = zoomScaleY * (1f + yStretch - xStretch * 0.5f)

    val outerOverXRatio = (abs(outerTx.value) / maxOuterTx).coerceIn(0f, 1f)
    val outerOverYRatio = (abs(outerTy.value) / maxOuterTy).coerceIn(0f, 1f)
    val outerScaleX = if (reduced) 1f else 1f + outerOverXRatio * 0.01f - outerOverYRatio * 0.005f
    val outerScaleY = if (reduced) 1f else 1f + outerOverYRatio * 0.01f - outerOverXRatio * 0.005f

    val railInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)

    Row(
        modifier = modifier
            .fillMaxHeight()
            .background(railBg),
    ) {
        Column(
            modifier = Modifier
                .windowInsetsPadding(railInsets)
                .width(84.dp)
                .fillMaxHeight()
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Logo(size = 32.dp)
            Spacer(Modifier.height(24.dp))

            Box(
                modifier = Modifier
                    .width(72.dp)
                    .height(slotHeight * items.size + 8.dp)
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
                                    val r = 18.dp.toPx()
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
                            shape = frameShape,
                            clip = false,
                            ambientColor = if (isDark) Color.Black else Color.Black.copy(alpha = 0.05f),
                            spotColor = if (isDark) Color.Black else Color.Black.copy(alpha = 0.12f),
                        )
                        .background(frameBg, frameShape)
                        .border(1.dp, frameBorder, frameShape),
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(4.dp)
                        .pointerInput(slotHeightPx, maxOffsetPx, maxOverX, maxOverY, reduced) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(down.uptimeMillis, down.position)
                                holding = true
                                dragVelocityY = 0f

                                val downSlot = (down.position.y / slotHeightPx).toInt().coerceIn(0, currentItems.lastIndex)
                                previewIndex = downSlot
                                val startedOnSelected = downSlot == currentSelectedIndex
                                val grabOffset = if (startedOnSelected) down.position.y - offsetY.value else slotHeightPx / 2f

                                var dragged = false
                                var lastTargetY = offsetY.value.coerceIn(0f, maxOffsetPx)
                                var completedNormally = false

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            completedNormally = true
                                            holding = false
                                            dragVelocityY = 0f
                                            scope.launch { outerTx.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                            scope.launch { outerTy.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                            scope.launch { offsetX.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                            if (dragged) {
                                                val velY = velocityTracker.calculateVelocity().y.coerceIn(-4500f, 4500f)
                                                val projected = (lastTargetY.coerceIn(0f, maxOffsetPx) + velY * 0.08f).coerceIn(0f, maxOffsetPx)
                                                val finalIndex = (projected / slotHeightPx).roundToInt().coerceIn(0, currentItems.lastIndex)
                                                previewIndex = finalIndex
                                                val targetOffset = finalIndex * slotHeightPx
                                                if (finalIndex != currentSelectedIndex) {
                                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                    currentOnSelect(currentItems[finalIndex].id)
                                                }
                                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                    offsetY.animateTo(
                                                        targetValue = targetOffset,
                                                        animationSpec = AirhandMotion.liquidSettle(reduced),
                                                        initialVelocity = velY,
                                                    )
                                                }
                                            } else {
                                                val finalIndex = downSlot
                                                previewIndex = finalIndex
                                                val targetOffset = finalIndex * slotHeightPx
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                                if (finalIndex != currentSelectedIndex) {
                                                    currentOnSelect(currentItems[finalIndex].id)
                                                }
                                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                    offsetY.animateTo(
                                                        targetValue = targetOffset,
                                                        animationSpec = AirhandMotion.liquidSettle(reduced),
                                                        initialVelocity = offsetY.velocity,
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
                                            val rawY = change.position.y - grabOffset
                                            val clampedY = rawY.coerceIn(0f, maxOffsetPx)
                                            val overflowY = rawY - clampedY
                                            val dampedOverY = if (reduced || overflowY == 0f) {
                                                0f
                                            } else {
                                                heavyRubberBand(overflowY, maxOverY, refPx)
                                            }
                                            val targetBubbleY = clampedY + dampedOverY
                                            lastTargetY = targetBubbleY

                                            val targetBubbleX = if (reduced) 0f else heavyRubberBand(totalDx, maxOverX, refPx)
                                            val targetOuterTy = if (reduced || overflowY == 0f) {
                                                0f
                                            } else {
                                                heavyRubberBand(overflowY * 0.1f, maxOuterTy, outerRefPx)
                                            }
                                            val targetOuterTx = if (reduced) {
                                                0f
                                            } else {
                                                heavyRubberBand(totalDx * 0.1f, maxOuterTx, outerRefPx)
                                            }

                                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                                            dragVelocityY = velocityTracker.calculateVelocity().y

                                            val centerY = offsetY.value.coerceIn(0f, maxOffsetPx) + slotHeightPx / 2f
                                            val newSlot = (centerY / slotHeightPx).toInt().coerceIn(0, currentItems.lastIndex)
                                            if (newSlot != previewIndex) {
                                                previewIndex = newSlot
                                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                            }

                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                offsetY.animateTo(targetBubbleY, AirhandMotion.liquidDragTrack(reduced))
                                            }
                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                offsetX.animateTo(targetBubbleX, AirhandMotion.liquidDragTrack(reduced))
                                            }
                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                outerTy.animateTo(targetOuterTy, AirhandMotion.liquidDragTrack(reduced))
                                            }
                                            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                                outerTx.animateTo(targetOuterTx, AirhandMotion.liquidDragTrack(reduced))
                                            }
                                        }
                                    }
                                } finally {
                                    if (!completedNormally) {
                                        holding = false
                                        dragVelocityY = 0f
                                        previewIndex = currentSelectedIndex
                                        scope.launch { outerTx.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                        scope.launch { outerTy.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                        scope.launch { offsetX.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                                        scope.launch {
                                            offsetY.animateTo(
                                                targetValue = currentSelectedIndex * slotHeightPx,
                                                animationSpec = AirhandMotion.liquidSettle(reduced),
                                                initialVelocity = offsetY.velocity,
                                            )
                                        }
                                    }
                                }
                            }
                        },
                ) {
                    // 第二层：常态选中胶囊（图标下方）
                    val restingAlpha = (1f - bubbleAlpha).coerceIn(0f, 1f)
                    if (restingAlpha > 0.01f) {
                        Box(
                            Modifier
                                .offset { IntOffset(0, offsetY.value.coerceIn(0f, maxOffsetPx).roundToInt()) }
                                .fillMaxWidth()
                                .height(slotHeight)
                                .graphicsLayer { alpha = restingAlpha }
                                .background(restingPillBg, pillShape)
                                .border(1.dp, restingPillBorder, pillShape),
                        )
                    }

                    // 第三层：图标与文字层
                    val activeIndex = if (holding) previewIndex else selectedIndex
                    val bubbleCenterY = offsetY.value.coerceIn(0f, maxOffsetPx) + slotHeightPx / 2f
                    Column(Modifier.fillMaxSize()) {
                        items.forEachIndexed { index, item ->
                            val isSelected = item.id == selectedId
                            val isActive = index == activeIndex
                            val slotCenterY = (index + 0.5f) * slotHeightPx
                            val distRatio = (abs(bubbleCenterY - slotCenterY) / slotHeightPx).coerceIn(0f, 1f)
                            val breathScale = if (reduced) 1f else 1f - 0.06f * distRatio * bubbleAlpha

                            val fg by animateColorAsState(
                                targetValue = if (isActive) c.onSurface else c.onSurfaceVariant,
                                animationSpec = tween(if (reduced) 90 else 160),
                                label = "railItemFg",
                            )
                            val badgeRing by animateColorAsState(
                                targetValue = if (isActive) lerp(restingPillBg, frameBg, bubbleAlpha) else frameBg,
                                animationSpec = tween(if (reduced) 90 else 160),
                                label = "railBadgeRing",
                            )

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(slotHeight)
                                    .graphicsLayer {
                                        scaleX = breathScale
                                        scaleY = breathScale
                                    }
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

                    // 第四层：最顶层浮起液态气泡（压在图标与外框上方、不受外框裁切）
                    if (bubbleAlpha > 0.01f) {
                        Box(
                            Modifier
                                .offset { IntOffset(offsetX.value.roundToInt(), offsetY.value.roundToInt()) }
                                .fillMaxWidth()
                                .height(slotHeight)
                                .graphicsLayer {
                                    alpha = bubbleAlpha
                                    scaleX = bubbleScaleX
                                    scaleY = bubbleScaleY
                                }
                                .drawBehind {
                                    val r = 14.dp.toPx()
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
                                .background(bubbleBg, pillShape)
                                .border(1.25.dp, bubbleBorder, pillShape),
                        )
                    }
                }
            }
        }
        Box(
            Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(dividerColor),
        )
    }
}
