package app.airhand.android.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.airhandPressable
import app.airhand.android.ui.theme.rememberReducedMotion

enum class AirhandButtonVariant { Primary, Secondary, Danger }

/** 精密极简按钮：10dp 圆角、46dp 最小高度、弹性按压缩放与平滑 loading 态 */
@Composable
fun AirhandButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: AirhandButtonVariant = AirhandButtonVariant.Primary,
    enabled: Boolean = true,
    loading: Boolean = false,
    leadingIcon: ImageVector? = null,
    leadingIconTint: Color? = null,
) {
    val c = MaterialTheme.colorScheme
    val reduced = rememberReducedMotion()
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

    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = 46.dp)
            .alpha(if (enabled || loading) 1f else 0.45f)
            .airhandPressable(enabled = enabled && !loading, pressedScale = 0.96f, onClick = onClick)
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
                        if (leadingIcon != null) {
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
