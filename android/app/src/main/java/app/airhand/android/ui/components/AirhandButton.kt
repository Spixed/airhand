package app.airhand.android.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.airhandPressable
import app.airhand.android.ui.theme.heavyRubberBand
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class AirhandButtonVariant { Primary, Secondary, Danger }

/**
 * 精密极简按钮：10dp 圆角、46dp 最小高度，按「滚动页 vs 固定控件」区分交互：
 * - [draggable] 为 `false`（默认，用于可滚动页面内按钮）：仅保留干脆按压弹簧缩放（`0.96f → 1.0f`，`snappy`）与 `CLOCK_TICK` 触觉反馈；
 * - [draggable] 为 `true`（仅用于固定不随页面滚动的按钮）：额外提供重阻尼微位移（`maxPx = 2.5dp, refPx = 64dp`）+ 轻微泊松比形变（`≤ 2.5%`），松手以 `microRestore` 归位。
 */
@Composable
fun AirhandButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: AirhandButtonVariant = AirhandButtonVariant.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    draggable: Boolean = false,
    leadingIcon: ImageVector? = null,
    leadingIconTint: Color? = null,
    leadingContent: (@Composable (Color) -> Unit)? = null,
    alternateText: String? = null,
) {
    val c = MaterialTheme.colorScheme
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val shape = RoundedCornerShape(10.dp)
    val bg = when (variant) {
        AirhandButtonVariant.Primary -> c.primary
        AirhandButtonVariant.Secondary -> c.surfaceContainerHigh
        AirhandButtonVariant.Danger -> c.errorContainer
    }
    val fg = when (variant) {
        AirhandButtonVariant.Primary -> c.onPrimary
        AirhandButtonVariant.Secondary -> c.onSurface
        AirhandButtonVariant.Danger -> c.error
    }
    val border = when (variant) {
        AirhandButtonVariant.Primary -> null
        AirhandButtonVariant.Secondary -> BorderStroke(1.dp, c.outline)
        AirhandButtonVariant.Danger -> BorderStroke(1.dp, c.error.copy(alpha = 0.28f))
    }

    val dragModifier = if (draggable) {
        val maxDragPx = with(density) { 2.5.dp.toPx() }.coerceAtLeast(1f)
        val refPx = with(density) { 64.dp.toPx() }
        val offsetX = remember { Animatable(0f) }
        val offsetY = remember { Animatable(0f) }
        var holding by remember { mutableStateOf(false) }

        val pressBase by animateFloatAsState(
            targetValue = if (holding && enabled && !loading) 0.96f else 1f,
            animationSpec = AirhandMotion.snappy(reduced),
            label = "airhandButtonDragPress",
        )

        val pointerMod = if (enabled && !loading) {
            Modifier.pointerInput(maxDragPx, refPx, reduced) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = down.position
                    holding = true
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            if (!reduced) {
                                val dx = heavyRubberBand(change.position.x - start.x, maxDragPx, refPx)
                                val dy = heavyRubberBand(change.position.y - start.y, maxDragPx, refPx)
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    offsetX.snapTo(dx)
                                    offsetY.snapTo(dy)
                                }
                            }
                        }
                    } finally {
                        holding = false
                        scope.launch { offsetX.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                        scope.launch { offsetY.animateTo(0f, AirhandMotion.microRestore(reduced)) }
                    }
                }
            }
        } else {
            Modifier
        }

        Modifier
            .graphicsLayer {
                val dx = offsetX.value
                val dy = offsetY.value
                translationX = dx
                translationY = dy
                if (reduced) {
                    scaleX = pressBase
                    scaleY = pressBase
                } else {
                    val rx = (abs(dx) / maxDragPx).coerceIn(0f, 1f)
                    val ry = (abs(dy) / maxDragPx).coerceIn(0f, 1f)
                    scaleX = pressBase * (1f + rx * 0.025f - ry * 0.0125f)
                    scaleY = pressBase * (1f + ry * 0.025f - rx * 0.0125f)
                }
            }
            .then(pointerMod)
    } else {
        Modifier
    }

    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 46.dp)
            .alpha(if (enabled || loading) 1f else 0.45f)
            .then(dragModifier)
            .airhandPressable(
                enabled = enabled && !loading,
                pressedScale = if (draggable) 1f else 0.96f,
                onClick = onClick,
            )
            .clip(shape),
        shape = shape,
        color = bg,
        border = border,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = loading,
                transitionSpec = {
                    (fadeIn(tween(140)) togetherWith fadeOut(tween(100)))
                        .using(SizeTransform(clip = false))
                },
                label = "airhandButtonLoading",
            ) { isLoading ->
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = fg,
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        if (leadingContent != null) {
                            leadingContent(fg)
                            Spacer(Modifier.width(8.dp))
                        } else if (leadingIcon != null) {
                            AnimatedContent(
                                targetState = leadingIcon to (leadingIconTint ?: fg),
                                transitionSpec = {
                                    if (reduced) {
                                        fadeIn(tween(90)) togetherWith fadeOut(tween(90))
                                    } else {
                                        (scaleIn(initialScale = 0.68f, animationSpec = AirhandMotion.snappy(false)) + fadeIn(tween(120))) togetherWith
                                            (scaleOut(targetScale = 0.72f, animationSpec = tween(90)) + fadeOut(tween(90)))
                                    }
                                },
                                label = "airhandButtonLeadingIcon",
                            ) { (icon, tint) ->
                                Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        if (alternateText != null) {
                            Box(contentAlignment = Alignment.CenterStart) {
                                Text(
                                    text = alternateText,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.alpha(0f),
                                )
                                Text(
                                    text = text,
                                    color = fg,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(
                                text = text,
                                color = fg,
                                style = MaterialTheme.typography.labelLarge,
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
