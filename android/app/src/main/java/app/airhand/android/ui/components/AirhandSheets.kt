package app.airhand.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.airhandPressable

/**
 * 追踪当前打开的 BottomSheet 数量，用于底层页面微缩（0.97f）纵深联动。
 */
class AirhandSheetHostState {
    var openCount by mutableIntStateOf(0)
        private set

    val isAnyOpen: Boolean get() = openCount > 0

    internal fun acquire() {
        openCount++
    }

    internal fun release() {
        openCount = (openCount - 1).coerceAtLeast(0)
    }
}

val LocalAirhandSheetHost = compositionLocalOf<AirhandSheetHostState?> { null }

/**
 * 统一封装的精密底部抽屉：`18dp` 顶部圆角、极简拉手条、标题栏与可滚动内容区。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AirhandBottomSheet(
    onDismissRequest: () -> Unit,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetHost = LocalAirhandSheetHost.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var acquired by remember(sheetHost) { mutableStateOf(false) }

    fun acquireOnce() {
        if (!acquired) {
            acquired = true
            sheetHost?.acquire()
        }
    }

    fun releaseOnce() {
        if (acquired) {
            acquired = false
            sheetHost?.release()
        }
    }

    LaunchedEffect(sheetHost, sheetState) {
        var hasShown = false
        snapshotFlow { sheetState.targetValue }
            .collect { target ->
                if (target != SheetValue.Hidden) {
                    hasShown = true
                    acquireOnce()
                } else if (hasShown) {
                    releaseOnce()
                }
            }
    }

    DisposableEffect(sheetHost) {
        acquireOnce()
        onDispose { releaseOnce() }
    }

    val c = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = {
            releaseOnce()
            onDismissRequest()
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
        containerColor = c.surfaceContainer,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(c.outline),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            if (title != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                AirhandDivider(startIndent = 0.dp)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 6.dp),
                content = content,
            )
        }
    }
}

/**
 * 精密单选底部抽屉：点选任意项即刻触发 [onSelect] 并自动关闭抽屉。
 */
@Composable
fun <T> AirhandOptionSheet(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismissRequest: () -> Unit,
    description: @Composable (T) -> String? = { null },
) {
    val c = MaterialTheme.colorScheme
    AirhandBottomSheet(onDismissRequest = onDismissRequest, title = title) {
        options.forEachIndexed { index, option ->
            if (index > 0) AirhandDivider(startIndent = 20.dp)
            val isSelected = option == selected
            val desc = description(option)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isSelected) c.surfaceContainerHigh else Color.Transparent)
                    .airhandPressable(pressedScale = 0.985f) {
                        onSelect(option)
                        onDismissRequest()
                    }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = label(option),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = c.onSurface,
                    )
                    if (!desc.isNullOrBlank()) {
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                if (isSelected) {
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = Brand.emerald,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

data class AirhandSheetAction(
    val label: String,
    val icon: ImageVector,
    val danger: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * 精密操作菜单抽屉：普通操作与危险操作自动加细分割线，点击后自动关闭。
 */
@Composable
fun AirhandActionSheet(
    actions: List<AirhandSheetAction>,
    onDismissRequest: () -> Unit,
    title: String? = null,
) {
    val c = MaterialTheme.colorScheme
    AirhandBottomSheet(onDismissRequest = onDismissRequest, title = title) {
        actions.forEachIndexed { index, action ->
            if (index > 0) {
                val prevDanger = actions[index - 1].danger
                if (!prevDanger && action.danger) {
                    AirhandDivider(Modifier.padding(vertical = 4.dp), startIndent = 0.dp)
                } else {
                    AirhandDivider(startIndent = 52.dp)
                }
            }
            val fg = if (action.danger) c.error else c.onSurface
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .airhandPressable(pressedScale = 0.985f) {
                        action.onClick()
                        onDismissRequest()
                    }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(action.icon, null, tint = fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(14.dp))
                Text(
                    text = action.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = fg,
                )
            }
        }
    }
}
