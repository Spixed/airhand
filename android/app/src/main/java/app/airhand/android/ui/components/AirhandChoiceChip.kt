package app.airhand.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
 * 晴湾风格选择胶囊：`12dp` 圆角、`36dp` 高度，选中态实色 `primary` + `onPrimary`，未选中态 `surfaceVariant` + `onSurface`。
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
    val shape = RoundedCornerShape(12.dp)
    val duration = if (reduced) 90 else 160

    val containerColor by animateColorAsState(
        targetValue = if (selected) c.primary else c.surfaceVariant,
        animationSpec = tween(duration),
        label = "choiceChipBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) c.onPrimary else c.onSurface,
        animationSpec = tween(duration),
        label = "choiceChipFg",
    )

    Surface(
        modifier = modifier
            .height(36.dp)
            .alpha(if (enabled) 1f else 0.42f)
            .airhandPressable(enabled = enabled, pressedScale = 0.94f, haptic = true, onClick = onClick)
            .clip(shape),
        shape = shape,
        color = containerColor,
        border = null,
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp),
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
