package app.airhand.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.airhand.android.core.ThemeMode

/** 极简黑白 + 翡翠绿语义状态色（对齐桌面端 Phase 1C 设计系统） */
object Brand {
    /** 严格仅用于在线/活跃状态点、运行徽标、Switch ON 轨道 */
    val emerald = Color(0xFF10B981)
    val good = Color(0xFF10B981)
    val warn = Color(0xFFF59E0B)
    val bad = Color(0xFFEF4444)
}

private val Dark = darkColorScheme(
    primary = Color(0xFFFAFAFA),
    onPrimary = Color(0xFF111113),
    primaryContainer = Color(0xFF26262A),
    onPrimaryContainer = Color(0xFFF4F4F5),
    secondary = Color(0xFFA1A1AA),
    onSecondary = Color(0xFF111113),
    secondaryContainer = Color(0xFF26262A),
    onSecondaryContainer = Color(0xFFF4F4F5),
    background = Color(0xFF111113),
    onBackground = Color(0xFFF4F4F5),
    surface = Color(0xFF111113),
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = Color(0xFF26262A),
    onSurfaceVariant = Color(0xFFA1A1AA),
    surfaceContainerLowest = Color(0xFF111113),
    surfaceContainerLow = Color(0xFF161618),
    surfaceContainer = Color(0xFF1D1D20),
    surfaceContainerHigh = Color(0xFF26262A),
    surfaceContainerHighest = Color(0xFF2E2E33),
    outline = Color(0xFF3F3F46),
    outlineVariant = Color(0xFF2A2A2E),
    error = Brand.bad,
    onError = Color.White,
    errorContainer = Color(0xFF3B1518),
    onErrorContainer = Color(0xFFFECACA),
)

private val Light = lightColorScheme(
    primary = Color(0xFF18181B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF0EFED),
    onPrimaryContainer = Color(0xFF18181B),
    secondary = Color(0xFF52525B),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF0EFED),
    onSecondaryContainer = Color(0xFF18181B),
    background = Color(0xFFF5F5F4),
    onBackground = Color(0xFF18181B),
    surface = Color(0xFFF5F5F4),
    onSurface = Color(0xFF18181B),
    surfaceVariant = Color(0xFFF0EFED),
    onSurfaceVariant = Color(0xFF52525B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFA),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFF0EFED),
    surfaceContainerHighest = Color(0xFFE7E5E4),
    outline = Color(0xFFD6D3D1),
    outlineVariant = Color(0xFFE7E5E4),
    error = Brand.bad,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF991B1B),
)

@Composable
fun airhandSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedTrackColor = Brand.emerald,
    checkedThumbColor = Color.White,
    checkedBorderColor = Brand.emerald,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline,
)

val Mono = FontFamily.Monospace

@Composable
fun AirhandTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dark: Boolean = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    },
    content: @Composable () -> Unit,
) {
    val base = Typography()
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = base.copy(
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        ),
        content = content,
    )
}

/** 大号的控制码数字 */
val CodeStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 40.sp, letterSpacing = 2.sp)
