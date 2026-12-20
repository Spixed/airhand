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
    onPrimary = Color(0xFF0E0F11),
    primaryContainer = Color(0xFF24272B),
    onPrimaryContainer = Color(0xFFF2F4F7),
    secondary = Color(0xFF376D88),
    onSecondary = Color(0xFFF2F4F7),
    secondaryContainer = Color(0xFFFFDFA7),
    onSecondaryContainer = Color(0xFF0E0F11),
    background = Color(0xFF0E0F11),
    onBackground = Color(0xFFF2F4F7),
    surface = Color(0xFF0E0F11),
    onSurface = Color(0xFFF2F4F7),
    surfaceVariant = Color(0xFF24272B),
    onSurfaceVariant = Color(0xFF9AA1AA),
    surfaceContainerLowest = Color(0xFF0E0F11),
    surfaceContainerLow = Color(0xFF15171A),
    surfaceContainer = Color(0xFF1A1C1F),
    surfaceContainerHigh = Color(0xFF24272B),
    surfaceContainerHighest = Color(0xFF2E3238),
    outline = Color(0xFF3E434B),
    outlineVariant = Color(0xFF2E3238),
    error = Brand.bad,
    onError = Color.White,
    errorContainer = Color(0xFF33181B),
    onErrorContainer = Color(0xFFFECACA),
)

private val Light = lightColorScheme(
    primary = Color(0xFF376D88),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD5E8EF),
    onPrimaryContainer = Color(0xFF203E58),
    secondary = Color(0xFF82B7C4),
    onSecondary = Color(0xFF141C25),
    secondaryContainer = Color(0xFFFFDFA7),
    onSecondaryContainer = Color(0xFF203E58),
    background = Color(0xFFF3F6F8),
    onBackground = Color(0xFF1C2D3B),
    surface = Color(0xFFF3F6F8),
    onSurface = Color(0xFF1C2D3B),
    surfaceVariant = Color(0xFFE3EAEE),
    onSurfaceVariant = Color(0xFF526575),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE3EAEE),
    surfaceContainerHighest = Color(0xFFDCE4EB),
    outline = Color(0xFFB5CDD7),
    outlineVariant = Color(0xFFDCE4EB),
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
