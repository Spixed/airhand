package app.airhand.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.airhand.android.ui.theme.airhandPressable

/** 精密极简卡片容器：12dp 圆角 + 1dp 细描边，无默认大阴影 */
@Composable
fun AirhandCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val interactive = if (onClick != null) {
        modifier
            .airhandPressable(pressedScale = 0.985f, onClick = onClick)
            .clip(shape)
    } else {
        modifier
    }
    Surface(
        modifier = interactive.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

/** 分组列表容器卡片（0dp 内边距，配套 [AirhandDivider] 使用） */
@Composable
fun AirhandSectionCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    content: @Composable ColumnScope.() -> Unit,
) {
    AirhandCard(
        modifier = modifier,
        onClick = null,
        contentPadding = PaddingValues(0.dp),
        containerColor = containerColor,
        borderColor = borderColor,
        content = content,
    )
}

/** 列表组内 1dp 缩进细分割线 */
@Composable
fun AirhandDivider(
    modifier: Modifier = Modifier,
    startIndent: Dp = 16.dp,
) {
    HorizontalDivider(
        modifier = modifier.padding(start = startIndent),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}
