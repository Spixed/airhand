package app.airhand.android.ui.phone

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.airhand.android.R
import app.airhand.android.core.Preset
import app.airhand.android.core.ThemeMode
import app.airhand.android.core.UpdateChannel
import app.airhand.android.data.OrientationMode
import app.airhand.android.data.TouchMode
import app.airhand.android.data.WheelMode

/** `host:port`，端口 1–65535（IPv6 写成 `[::1]:4433`） */
fun validServer(v: String): Boolean {
    val s = v.trim()
    val i = s.lastIndexOf(':')
    if (i <= 0 || i == s.length - 1) return false
    val host = s.substring(0, i)
    val port = s.substring(i + 1).toIntOrNull() ?: return false
    if (port !in 1..65535) return false
    if (host.any { it.isWhitespace() }) return false
    return host.startsWith("[") == host.endsWith("]") && (host.startsWith("[") || !host.contains(':'))
}

fun themeNameRes(m: ThemeMode): Int = when (m) {
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
    ThemeMode.SYSTEM -> R.string.theme_system
}

fun presetNameRes(p: Preset): Int = when (p) {
    Preset.SAVER -> R.string.preset_saver
    Preset.BALANCED -> R.string.preset_balanced
    Preset.SMOOTH -> R.string.preset_smooth
    Preset.HD -> R.string.preset_hd
    Preset.NATIVE -> R.string.preset_native
    Preset.ULTRA -> R.string.preset_ultra
}

fun presetDescRes(p: Preset): Int = when (p) {
    Preset.SAVER -> R.string.preset_saver_desc
    Preset.BALANCED -> R.string.preset_balanced_desc
    Preset.SMOOTH -> R.string.preset_smooth_desc
    Preset.HD -> R.string.preset_hd_desc
    Preset.NATIVE -> R.string.preset_native_desc
    Preset.ULTRA -> R.string.preset_ultra_desc
}

fun touchModeNameRes(m: TouchMode): Int = when (m) {
    TouchMode.AUTO -> R.string.mode_auto
    TouchMode.TRACKPAD -> R.string.mode_trackpad
    TouchMode.TOUCH -> R.string.mode_touch
}

fun touchModeDescRes(m: TouchMode): Int = when (m) {
    TouchMode.AUTO -> R.string.mode_auto_desc
    TouchMode.TRACKPAD -> R.string.mode_trackpad_desc
    TouchMode.TOUCH -> R.string.mode_touch_desc
}

fun wheelModeNameRes(m: WheelMode): Int = when (m) {
    WheelMode.ADAPTIVE -> R.string.wheel_mode_adaptive
    WheelMode.LINEAR -> R.string.wheel_mode_linear
}

fun wheelModeDescRes(m: WheelMode): Int = when (m) {
    WheelMode.ADAPTIVE -> R.string.wheel_mode_adaptive_desc
    WheelMode.LINEAR -> R.string.wheel_mode_linear_desc
}

fun orientationModeNameRes(m: OrientationMode): Int = when (m) {
    OrientationMode.AUTO -> R.string.orientation_auto
    OrientationMode.FOLLOW_REMOTE -> R.string.orientation_follow_remote
    OrientationMode.LOCK_LANDSCAPE -> R.string.orientation_lock_landscape
    OrientationMode.LOCK_PORTRAIT -> R.string.orientation_lock_portrait
}

fun orientationModeDescRes(m: OrientationMode): Int = when (m) {
    OrientationMode.AUTO -> R.string.orientation_auto_desc
    OrientationMode.FOLLOW_REMOTE -> R.string.orientation_follow_remote_desc
    OrientationMode.LOCK_LANDSCAPE -> R.string.orientation_lock_landscape_desc
    OrientationMode.LOCK_PORTRAIT -> R.string.orientation_lock_portrait_desc
}

fun updateChannelNameRes(c: UpdateChannel): Int = when (c) {
    UpdateChannel.STABLE -> R.string.update_channel_stable
    UpdateChannel.PRERELEASE -> R.string.update_channel_prerelease
}

fun presetName(ctx: Context, p: Preset): String = ctx.getString(presetNameRes(p))
fun touchModeName(ctx: Context, m: TouchMode): String = ctx.getString(touchModeNameRes(m))
fun wheelModeName(ctx: Context, m: WheelMode): String = ctx.getString(wheelModeNameRes(m))
fun orientationModeName(ctx: Context, m: OrientationMode): String = ctx.getString(orientationModeNameRes(m))
fun themeName(ctx: Context, m: ThemeMode): String = ctx.getString(themeNameRes(m))
fun updateChannelName(ctx: Context, c: UpdateChannel): String = ctx.getString(updateChannelNameRes(c))

// 供仍使用 Compose 的会话页 / 电视端 / QualityControls 复用
@Composable
fun themeName(m: ThemeMode): String = stringResource(themeNameRes(m))

@Composable
fun presetName(p: Preset): String = stringResource(presetNameRes(p))

@Composable
fun presetDesc(p: Preset): String = stringResource(presetDescRes(p))

@Composable
fun touchModeName(m: TouchMode): String = stringResource(touchModeNameRes(m))

@Composable
fun touchModeDesc(m: TouchMode): String = stringResource(touchModeDescRes(m))

@Composable
fun wheelModeName(m: WheelMode): String = stringResource(wheelModeNameRes(m))

@Composable
fun wheelModeDesc(m: WheelMode): String = stringResource(wheelModeDescRes(m))

@Composable
fun orientationModeName(m: OrientationMode): String = stringResource(orientationModeNameRes(m))

@Composable
fun orientationModeDesc(m: OrientationMode): String = stringResource(orientationModeDescRes(m))

@Composable
fun updateChannelName(c: UpdateChannel): String = stringResource(updateChannelNameRes(c))
