package app.airhand.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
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

/** 晴湾配色基准 + 语义状态色（全端统一） */
object Brand {
    /** 严格仅用于在线/活跃状态点、运行徽标 */
    val emerald = Color(0xFF10B981)
    val good = Color(0xFF10B981)
    val warn = Color(0xFFF59E0B)
    val bad = Color(0xFFEF4444)
    val sun = Color(0xFFFFDFA7)
    val bayMid = Color(0xFF376D88)
    val bayBright = Color(0xFF82B7C4)
    val bayDeep = Color(0xFF203E58)
    val bayPaper = Color(0xFFD5E8EF)
}

private val Dark = darkColorScheme(
    primary = Color(0xFF82B7C4),
    onPrimary = Color(0xFF141D26),
    primaryContainer = Color(0xFF283746),
    onPrimaryContainer = Color(0xFFEEF4F8),
    secondary = Color(0xFF376D88),
    onSecondary = Color(0xFFEEF4F8),
    secondaryContainer = Color(0xFFFFDFA7),
    onSecondaryContainer = Color(0xFF141D26),
    background = Color(0xFF141D26),
    onBackground = Color(0xFFEEF4F8),
    surface = Color(0xFF141D26),
    onSurface = Color(0xFFEEF4F8),
    surfaceVariant = Color(0xFF283746),
    onSurfaceVariant = Color(0xFF9BB3C4),
    surfaceContainerLowest = Color(0xFF141D26),
    surfaceContainerLow = Color(0xFF1A2530),
    surfaceContainer = Color(0xFF202C38),
    surfaceContainerHigh = Color(0xFF283746),
    surfaceContainerHighest = Color(0xFF314254),
    outline = Color(0xFF3D5163),
    outlineVariant = Color(0xFF2C3B4A),
    error = Brand.bad,
    onError = Color.White,
    errorContainer = Color(0xFF3B1A1E),
    onErrorContainer = Color(0xFFFECACA),
)

private val Light = lightColorScheme(
    primary = Color(0xFF376D88),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD5E8EF),
    onPrimaryContainer = Color(0xFF203E58),
    secondary = Color(0xFF82B7C4),
    onSecondary = Color(0xFF141D26),
    secondaryContainer = Color(0xFFFFDFA7),
    onSecondaryContainer = Color(0xFF203E58),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF1C2D3B),
    surface = Color(0xFFF8FAFC),
    onSurface = Color(0xFF1C2D3B),
    surfaceVariant = Color(0xFFD5E8EF),
    onSurfaceVariant = Color(0xFF4E687B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFD5E8EF),
    surfaceContainerHighest = Color(0xFFE9F2F6),
    outline = Color(0xFFB5CDD7),
    outlineVariant = Color(0xFFDCE8EE),
    error = Brand.bad,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF991B1B),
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
