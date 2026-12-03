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

/** 工程软件单蓝强调色 + 语义状态色（移除紫青渐变，对齐桌面端浅色 / 中性深灰色板） */
object Brand {
    val accent = Color(0xFF2563EB)
    val accentDark = Color(0xFF3B82F6)
    val good = Color(0xFF16A34A)
    val warn = Color(0xFFD97706)
    val bad = Color(0xFFDC2626)
}

private val Dark = darkColorScheme(
    primary = Brand.accentDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1E3252),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = Color(0xFF9CA3AF),
    onSecondary = Color(0xFF141619),
    secondaryContainer = Color(0xFF262B33),
    onSecondaryContainer = Color(0xFFF3F4F6),
    background = Color(0xFF141619),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF141619),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF262B33),
    onSurfaceVariant = Color(0xFF9CA3AF),
    surfaceContainerLowest = Color(0xFF141619),
    surfaceContainerLow = Color(0xFF1A1D21),
    surfaceContainer = Color(0xFF1E2228),
    surfaceContainerHigh = Color(0xFF262B33),
    surfaceContainerHighest = Color(0xFF2D333B),
    outline = Color(0xFF3B434E),
    outlineVariant = Color(0xFF2D333B),
    error = Brand.bad,
    onError = Color.White,
    errorContainer = Color(0xFF451B1E),
    onErrorContainer = Color(0xFFFECACA),
)

private val Light = lightColorScheme(
    primary = Brand.accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEFF6FF),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = Color(0xFF6B7280),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEEF2F6),
    onSecondaryContainer = Color(0xFF111827),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF111827),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEEF2F6),
    onSurfaceVariant = Color(0xFF6B7280),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF3F5F8),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEEF2F6),
    surfaceContainerHighest = Color(0xFFE5E7EB),
    outline = Color(0xFFD1D5DB),
    outlineVariant = Color(0xFFE5E7EB),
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
