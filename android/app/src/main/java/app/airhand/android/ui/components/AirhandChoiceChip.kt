package app.airhand.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.airhandPressable
import app.airhand.android.ui.theme.rememberReducedMotion

/**
 * 自绘精密选择标签：`8dp` 圆角、`34dp` 高度，选中态高对比反色填充（浅色黑底白字 / 暗色白底黑字）。
 */
@Composable
fun AirhandChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val reduced = rememberReducedMotion()
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    val duration = if (reduced) 90 else 160

    val containerColor by animateColorAsState(
        targetValue = if (selected) c.primary else c.surfaceContainerHigh,
        animationSpec = tween(duration),
        label = "choiceChipBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) c.onPrimary else c.onSurface,
        animationSpec = tween(duration),
        label = "choiceChipFg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) c.primary else c.outlineVariant,
        animationSpec = tween(duration),
        label = "choiceChipBorder",
    )

    Surface(
        modifier = modifier
            .height(34.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .airhandPressable(enabled = enabled, pressedScale = 0.93f, haptic = true, onClick = onClick)
            .clip(shape),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color = contentColor,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
