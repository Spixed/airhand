package app.airhand.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.airhandPressable
import app.airhand.android.ui.theme.rememberReducedMotion

/**
 * 精密分段控制器：外框 10dp 圆角 + 1dp 细描边，选中滑块 8dp 圆角并以 `glide` 弹簧平滑滑动。
 */
@Composable
fun <T> AirhandSegmentedControl(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    icon: ((T) -> ImageVector)? = null,
) {
    if (options.isEmpty()) return
    val reduced = rememberReducedMotion()
    val c = MaterialTheme.colorScheme
    val isDark = c.surface.luminance() < 0.5f
    val outerShape = RoundedCornerShape(10.dp)
    val thumbShape = RoundedCornerShape(8.dp)
    val thumbColor = if (isDark) c.surfaceContainerHighest else c.surfaceContainerLowest
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(c.surfaceContainerHigh)
            .border(1.dp, c.outlineVariant, outerShape)
            .padding(3.dp),
    ) {
        val slotWidth = maxWidth / options.size
        val slotHeight = 38.dp
        val indicatorOffset by animateDpAsState(
            targetValue = slotWidth * selectedIndex,
            animationSpec = AirhandMotion.glide(
                reduced = reduced,
                visibilityThreshold = Dp.VisibilityThreshold,
            ),
            label = "segmentedOffset",
        )

        Box(
            Modifier
                .offset(x = indicatorOffset)
                .width(slotWidth)
                .height(slotHeight)
                .clip(thumbShape)
                .background(thumbColor)
                .border(1.dp, c.outlineVariant, thumbShape),
        )

        Row(Modifier.fillMaxWidth()) {
            options.forEach { option ->
                val isSelected = option == selected
                val fg by animateColorAsState(
                    targetValue = if (isSelected) c.onSurface else c.onSurfaceVariant,
                    animationSpec = tween(if (reduced) 90 else 160),
                    label = "segmentedFg",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(slotHeight)
                        .clip(thumbShape)
                        .airhandPressable(pressedScale = 0.96f, haptic = true) { onSelect(option) }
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
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
