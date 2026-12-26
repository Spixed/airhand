package app.airhand.android.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import app.airhand.android.core.ThemeMode
import dev.spixed.atelier.ComponentTheme
import dev.spixed.atelier.MotionSpec
import dev.spixed.atelier.MotionTheme
import kotlin.math.roundToInt

/**
 * 「晴湾」配色锚点与「明快」动效基准。
 *
 * 亮/暗语义色板驱动 `dev.spixed.atelier` 原生 Views 与全部远程会话原生组件，
 * 确保主界面与远控会话保持完全一致的色温与节奏。
 */
object QingwanPalette {
    // 核心锚点色（来自 atelier/Ink.java「晴湾」）
    const val PAPER = 0xFFD5E8EF.toInt()
    const val SUN = 0xFFFFDFA7.toInt()
    const val BRIGHT = 0xFF82B7C4.toInt()
    const val MID = 0xFF376D88.toInt()
    const val DEEP = 0xFF203E58.toInt()

    // 语义状态色
    const val GOOD = 0xFF10B981.toInt()
    const val WARN = 0xFFF59E0B.toInt()
    const val BAD = 0xFFEF4444.toInt()

    data class Scheme(
        val dark: Boolean,
        val background: Int,
        val surface: Int,
        val surfaceRaised: Int,
        val surfaceTrack: Int,
        val border: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val accent: Int,
        val onAccent: Int,
        val highlight: Int,
        val onHighlight: Int,
        val danger: Int,
        val dangerSurface: Int,
        val onDangerSurface: Int,
        val good: Int,
        val warn: Int,
        val noticeSurface: Int,
        val noticeText: Int,
        val activeSurface: Int,
        val railLens: Int,
    )

    val Light = Scheme(
        dark = false,
        background = 0xFFF3F6F8.toInt(),
        surface = 0xFFFFFFFF.toInt(),
        surfaceRaised = mix(0xFFFFFFFF.toInt(), BRIGHT, 0.14f),
        surfaceTrack = 0xFFE3EAEE.toInt(),
        border = 0xFFDCE4EB.toInt(),
        textPrimary = 0xFF1C2D3B.toInt(),
        textSecondary = 0xFF526575.toInt(),
        accent = MID,
        onAccent = 0xFFFFFFFF.toInt(),
        highlight = SUN,
        onHighlight = DEEP,
        danger = BAD,
        dangerSurface = 0xFFFEE2E2.toInt(),
        onDangerSurface = 0xFF991B1B.toInt(),
        good = GOOD,
        warn = WARN,
        noticeSurface = DEEP,
        noticeText = 0xFFF3F6F8.toInt(),
        activeSurface = mix(0xFFFFFFFF.toInt(), BRIGHT, 0.14f),
        railLens = 0xFFFFFFFF.toInt(),
    )

    val Dark = Scheme(
        dark = true,
        background = 0xFF0E0F11.toInt(),
        surface = 0xFF1A1C1F.toInt(),
        surfaceRaised = 0xFF24272B.toInt(),
        surfaceTrack = 0xFF26292E.toInt(),
        border = 0xFF343942.toInt(),
        textPrimary = 0xFFF2F4F7.toInt(),
        textSecondary = 0xFF9AA1AA.toInt(),
        accent = 0xFF3B82F6.toInt(),
        onAccent = 0xFFFFFFFF.toInt(),
        highlight = SUN,
        onHighlight = 0xFF0E0F11.toInt(),
        danger = BAD,
        dangerSurface = 0xFF33181B.toInt(),
        onDangerSurface = 0xFFFECACA.toInt(),
        good = GOOD,
        warn = WARN,
        noticeSurface = 0xFF24272B.toInt(),
        noticeText = 0xFFF2F4F7.toInt(),
        activeSurface = 0xFF1E293B.toInt(),
        railLens = 0xFF233247.toInt(),
    )

    fun resolve(dark: Boolean): Scheme = if (dark) Dark else Light

    fun isDark(context: Context, mode: ThemeMode): Boolean = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    fun mix(from: Int, to: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        val a = (AndroidColor.alpha(from) + (AndroidColor.alpha(to) - AndroidColor.alpha(from)) * t).roundToInt()
        val r = (AndroidColor.red(from) + (AndroidColor.red(to) - AndroidColor.red(from)) * t).roundToInt()
        val g = (AndroidColor.green(from) + (AndroidColor.green(to) - AndroidColor.green(from)) * t).roundToInt()
        val b = (AndroidColor.blue(from) + (AndroidColor.blue(to) - AndroidColor.blue(from)) * t).roundToInt()
        return AndroidColor.argb(a, r, g, b)
    }

    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f).roundToInt()
        return AndroidColor.argb(a, AndroidColor.red(color), AndroidColor.green(color), AndroidColor.blue(color))
    }
}

/**
 * 「明快」动效与几何预设（来自 atelier/AtelierLab.java）。
 */
object MotionPresets {
    // 弹簧参数基准（Compose 侧使用 k = ω², dampingRatio = ζ，对应阻尼系数 c = 2ζω）
    val PRESS_SPEC = MotionSpec(28.0, 0.85)
    val DIRECT_SPEC = MotionSpec(32.0, 0.91)
    val EXPAND_SPEC = MotionSpec(21.0, 0.96)
    val REVEAL_SPEC = MotionSpec(24.0, 1.0)
    val DEFAULT_SPEC = MotionSpec(24.0, 0.91)

    val briskMotionTheme: MotionTheme by lazy {
        val builder = MotionTheme.builder()
        for (role in MotionTheme.Role.values()) {
            val spec = when (role) {
                MotionTheme.Role.PRESS, MotionTheme.Role.DROP -> PRESS_SPEC
                MotionTheme.Role.DIRECT, MotionTheme.Role.DRAG, MotionTheme.Role.NAV_DRAG -> DIRECT_SPEC
                MotionTheme.Role.EXPAND, MotionTheme.Role.COLLAPSE -> EXPAND_SPEC
                MotionTheme.Role.REVEAL -> REVEAL_SPEC
                else -> DEFAULT_SPEC
            }
            builder.override(role, spec)
        }
        builder.build()
    }

    private fun buildComponentTheme(scheme: QingwanPalette.Scheme): ComponentTheme =
        ComponentTheme.builder()
            .motion(briskMotionTheme)
            .set(ComponentTheme.Key.RAIL_HEIGHT, 52f)
            .set(ComponentTheme.Key.OUTER_CORNER, 16f)
            .set(ComponentTheme.Key.LENS_CORNER, 12f)
            .set(ComponentTheme.Key.SWELL, 8f)
            .set(ComponentTheme.Key.PRESS_GROWTH, 7f)
            .set(ComponentTheme.Key.EDGE_LIFT, 1f)
            .set(ComponentTheme.Key.NAV_ZOOM, 0.08f)
            .set(ComponentTheme.Key.LABEL_ZOOM, 0.04f)
            .set(ComponentTheme.Key.FOLLOW, 0.14f)
            .set(ComponentTheme.Key.STRETCH, 0.15f)
            .set(ComponentTheme.Key.ICON_SIZE, 20f)
            .set(ComponentTheme.Key.TRACK_WIDTH, 6f)
            .set(ComponentTheme.Key.PRESSED_WIDTH, 10f)
            .set(ComponentTheme.Key.OPTION_TEXT, 15f)
            .set(ComponentTheme.Key.OPTION_PADDING, 4f)
            .color(ComponentTheme.Color.THUMB, scheme.accent)
            .color(ComponentTheme.Color.THUMB_EDGE, scheme.surface)
            .color(ComponentTheme.Color.FIELD_SURFACE, scheme.surfaceRaised)
            .color(ComponentTheme.Color.FIELD_TEXT_COLOR, scheme.textPrimary)
            .color(ComponentTheme.Color.FIELD_ACCENT, scheme.accent)
            .color(ComponentTheme.Color.NOTICE_SURFACE, scheme.noticeSurface)
            .color(ComponentTheme.Color.NOTICE_TEXT_COLOR, scheme.noticeText)
            .color(ComponentTheme.Color.DESTRUCTIVE, scheme.danger)
            .color(ComponentTheme.Color.FLYOUT_VEIL, QingwanPalette.withAlpha(0xFF000000.toInt(), if (scheme.dark) 0.50f else 0.18f))
            .build()

    val lightComponentTheme: ComponentTheme by lazy { buildComponentTheme(QingwanPalette.Light) }
    val darkComponentTheme: ComponentTheme by lazy { buildComponentTheme(QingwanPalette.Dark) }

    fun componentThemeFor(dark: Boolean): ComponentTheme = if (dark) darkComponentTheme else lightComponentTheme
}
