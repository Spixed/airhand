package app.airhand.android.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.airhandPressable
import app.airhand.android.ui.theme.rememberReducedMotion

data class AirhandNavItem(
    val id: Int,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val badgeActive: Boolean = false,
)

/** 极简紧凑底栏：顶部 1dp 细线 + 滑移胶囊指示条 + 翡翠绿运行状态点 */
@Composable
fun AirhandBottomBar(
    items: List<AirhandNavItem>,
    selectedId: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val reduced = rememberReducedMotion()
    val c = MaterialTheme.colorScheme
    val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(c.surfaceContainerLow)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(thickness = 1.dp, color = c.outlineVariant)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp),
        ) {
            val slotWidth = maxWidth / items.size
            val indicatorWidth = 28.dp
            val indicatorOffset by animateDpAsState(
                targetValue = slotWidth * selectedIndex + (slotWidth - indicatorWidth) / 2f,
                animationSpec = AirhandMotion.glide(
                    reduced = reduced,
                    visibilityThreshold = Dp.VisibilityThreshold,
                ),
                label = "bottomBarIndicator",
            )

            Box(
                Modifier
                    .offset(x = indicatorOffset)
                    .width(indicatorWidth)
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(c.onSurface),
            )

            Row(Modifier.fillMaxSize()) {
                items.forEach { item ->
                    val isSelected = item.id == selectedId
                    val fg by animateColorAsState(
                        targetValue = if (isSelected) c.onSurface else c.onSurfaceVariant,
                        animationSpec = tween(if (reduced) 90 else 160),
                        label = "navItemFg",
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .airhandPressable(pressedScale = 0.94f) { onSelect(item.id) }
                            .padding(top = 6.dp, bottom = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isSelected) item.selectedIcon else item.icon,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(22.dp),
                            )
                            if (item.badgeActive) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 4.dp, y = (-2).dp)
                                        .size(10.dp)
                                        .background(c.surfaceContainerLow, CircleShape)
                                        .padding(1.5.dp)
                                        .background(Brand.emerald, CircleShape),
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = item.label,
                            color = fg,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
