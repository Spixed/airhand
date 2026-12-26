package app.airhand.android.ui.session

import android.content.Context
import android.graphics.drawable.Drawable
import android.view.Choreographer
import android.view.View
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import app.airhand.android.R
import app.airhand.android.core.OsKind
import app.airhand.android.core.SystemAction
import app.airhand.android.data.RadialAction
import app.airhand.android.data.StatsMode
import app.airhand.android.ui.phone.NativeUi
import dev.spixed.atelier.MotionSpec
import kotlin.math.abs

/**
 * 与 `dev.spixed.atelier.MotionSpec(omega, zeta)` 同源的阻尼谐振子弹簧驱动器。
 * 供贴边扇形选择盘、侧滑抽屉、胶囊淡入等自绘原生 View 复用。
 */
internal class MotionSpring(
    private val host: View,
    private var spec: MotionSpec,
    initial: Float = 0f,
    private val onUpdate: (Float) -> Unit,
) : Choreographer.FrameCallback, View.OnAttachStateChangeListener {

    private var value = initial
    private var target = initial
    private var velocity = 0f
    private var lastNs = 0L
    private var running = false
    private val choreographer get() = Choreographer.getInstance()

    init {
        host.addOnAttachStateChangeListener(this)
    }

    fun get(): Float = value
    fun getTarget(): Float = target
    fun isRunning(): Boolean = running

    fun setSpec(next: MotionSpec) {
        spec = next
    }

    fun snap(v: Float) {
        stop()
        value = v
        target = v
        velocity = 0f
        onUpdate(v)
    }

    fun animateTo(nextTarget: Float, initialVelocity: Float? = null) {
        target = nextTarget
        if (initialVelocity != null) velocity = initialVelocity
        if (abs(target - value) < EPS && abs(velocity) < VEL_EPS) {
            snap(nextTarget)
            return
        }
        if (!host.isAttachedToWindow) {
            snap(nextTarget)
            return
        }
        if (!running) {
            running = true
            lastNs = 0L
            choreographer.postFrameCallback(this)
        }
    }

    fun stop() {
        if (running) {
            running = false
            choreographer.removeFrameCallback(this)
        }
        lastNs = 0L
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val rawDt = if (lastNs == 0L) 1f / 60f else (frameTimeNanos - lastNs) / 1_000_000_000f
        lastNs = frameTimeNanos
        // 半隐式欧拉积分 + 子步钳制，保证大掉帧下仍数值稳定
        val dtTotal = rawDt.coerceIn(0f, 0.05f)
        val steps = if (dtTotal > 0.016f) 2 else 1
        val dt = dtTotal / steps
        val w = spec.omega().toFloat()
        val k = w * w
        val c = 2f * spec.zeta().toFloat() * w

        repeat(steps) {
            val disp = value - target
            val acc = -k * disp - c * velocity
            velocity += acc * dt
            value += velocity * dt
        }

        if (abs(target - value) < EPS && abs(velocity) < VEL_EPS) {
            value = target
            velocity = 0f
            running = false
            onUpdate(value)
        } else {
            onUpdate(value)
            choreographer.postFrameCallback(this)
        }
    }

    override fun onViewAttachedToWindow(v: View) {}

    override fun onViewDetachedFromWindow(v: View) {
        stop()
    }

    companion object {
        private const val EPS = 0.002f
        private const val VEL_EPS = 0.01f
    }
}

/**
 * 远控会话图标加载器：统一复用官方 Material Symbols Rounded 24dp VectorDrawable XML，
 * 支持任意 `setTint` 动态着色，彻底移除手绘 Canvas 图标路径。
 */
internal object SessionIcons {
    enum class Glyph(@DrawableRes val resId: Int) {
        EXIT(R.drawable.ic_power_exit),
        KEYBOARD(R.drawable.ic_keyboard),
        PC_KEYBOARD(R.drawable.ic_keyboard_pc),
        PRIVACY(R.drawable.ic_privacy_shield),
        MOUSE(R.drawable.ic_mouse),
        TOUCH(R.drawable.ic_touch),
        AUDIO_ON(R.drawable.ic_volume_on),
        AUDIO_OFF(R.drawable.ic_volume_off),
        ZOOM_RESET(R.drawable.ic_zoom_reset),
        ROTATE(R.drawable.ic_rotate),
        REFRESH(R.drawable.ic_refresh),
        MEDIA(R.drawable.ic_tune_media),
        CONTROLS(R.drawable.ic_sliders_controls),
        SHORTCUTS(R.drawable.ic_bolt_shortcuts),
        MACRO(R.drawable.ic_gamepad_macro),
        HELP(R.drawable.ic_help_circle),
        CLOSE(R.drawable.ic_close),
        LOCK(R.drawable.ic_lock),
        BACK(R.drawable.ic_chevron_back),
        HOME(R.drawable.ic_nav_home),
        RECENTS(R.drawable.ic_nav_recents),
        WARNING(R.drawable.ic_warning),
        GRIP(R.drawable.ic_drag_handle),
        QUICK(R.drawable.ic_dashboard_quick),
        CHECK(R.drawable.ic_check),
        CLOUD_OFF(R.drawable.ic_cloud_off),
    }

    fun get(ctx: Context, glyph: Glyph, color: Int, dpSize: Float = 20f): Drawable {
        val d = checkNotNull(ContextCompat.getDrawable(ctx, glyph.resId)) {
            "Missing drawable for ${glyph.name}"
        }.mutate()
        val px = NativeUi.dp(ctx, dpSize)
        d.setBounds(0, 0, px, px)
        DrawableCompat.setTint(d, color)
        return d
    }

    fun forRadial(ctx: Context, action: RadialAction, color: Int, dpSize: Float = 20f): Drawable {
        val g = when (action) {
            RadialAction.EXIT_REMOTE -> Glyph.EXIT
            RadialAction.KEYBOARD -> Glyph.KEYBOARD
            RadialAction.PRIVACY_MODE -> Glyph.PRIVACY
            RadialAction.VIRTUAL_MOUSE -> Glyph.MOUSE
            RadialAction.TOGGLE_TOUCH_MODE -> Glyph.TOUCH
            RadialAction.PC_KEYBOARD -> Glyph.PC_KEYBOARD
            RadialAction.TOGGLE_AUDIO -> Glyph.AUDIO_ON
            RadialAction.RESET_ZOOM -> Glyph.ZOOM_RESET
            RadialAction.MIDDLE_CLICK -> Glyph.MOUSE
        }
        return get(ctx, g, color, dpSize)
    }
}

/** 会话层共享文案与快捷键定义（纯 Kotlin / Android Context，零 Compose 依赖）。 */
internal object SessionLabels {
    data class Combo(val labelRes: Int, val codes: List<String>)

    fun radialLabel(ctx: Context, action: RadialAction): String = ctx.getString(
        when (action) {
            RadialAction.EXIT_REMOTE -> R.string.radial_action_exit_remote
            RadialAction.KEYBOARD -> R.string.radial_action_keyboard
            RadialAction.PRIVACY_MODE -> R.string.radial_action_privacy_mode
            RadialAction.VIRTUAL_MOUSE -> R.string.radial_action_virtual_mouse
            RadialAction.TOGGLE_TOUCH_MODE -> R.string.radial_action_toggle_touch_mode
            RadialAction.PC_KEYBOARD -> R.string.radial_action_pc_keyboard
            RadialAction.TOGGLE_AUDIO -> R.string.radial_action_toggle_audio
            RadialAction.RESET_ZOOM -> R.string.radial_action_reset_zoom
            RadialAction.MIDDLE_CLICK -> R.string.radial_action_middle_click
        },
    )

    fun statsModeLabel(ctx: Context, mode: StatsMode): String = ctx.getString(
        when (mode) {
            StatsMode.OFF -> R.string.stats_mode_off
            StatsMode.COMPACT -> R.string.stats_mode_compact
            StatsMode.DETAILED -> R.string.stats_mode_detailed
        },
    )

    fun systemActionLabel(ctx: Context, a: SystemAction): String = ctx.getString(
        when (a) {
            SystemAction.BACK -> R.string.action_back
            SystemAction.HOME -> R.string.action_home
            SystemAction.RECENTS -> R.string.action_recents
            SystemAction.NOTIFICATIONS -> R.string.action_notifications
            SystemAction.QUICK_SETTINGS -> R.string.action_quick_settings
            SystemAction.SCREENSHOT -> R.string.action_screenshot
            SystemAction.LOCK_SCREEN -> R.string.action_lock_screen
            SystemAction.POWER_MENU -> R.string.action_power_menu
            SystemAction.VOLUME_UP -> R.string.action_volume_up
            SystemAction.VOLUME_DOWN -> R.string.action_volume_down
        },
    )

    fun combos(os: OsKind): List<Combo> = when (os) {
        OsKind.MAC -> listOf(
            Combo(R.string.combo_cmd_tab, listOf("MetaLeft", "Tab")),
            Combo(R.string.combo_spotlight, listOf("MetaLeft", "Space")),
            Combo(R.string.combo_mission_control, listOf("ControlLeft", "ArrowUp")),
            Combo(R.string.combo_cmd_w, listOf("MetaLeft", "KeyW")),
            Combo(R.string.combo_cmd_q, listOf("MetaLeft", "KeyQ")),
            Combo(R.string.combo_force_quit, listOf("MetaLeft", "AltLeft", "Escape")),
            Combo(R.string.combo_lock_mac, listOf("ControlLeft", "MetaLeft", "KeyQ")),
            Combo(R.string.combo_screenshot_mac, listOf("MetaLeft", "ShiftLeft", "Digit5")),
            Combo(R.string.combo_copy_mac, listOf("MetaLeft", "KeyC")),
            Combo(R.string.combo_paste_mac, listOf("MetaLeft", "KeyV")),
            Combo(R.string.combo_undo_mac, listOf("MetaLeft", "KeyZ")),
        )
        else -> listOf(
            Combo(R.string.combo_ctrl_alt_del, listOf("ControlLeft", "AltLeft", "Delete")),
            Combo(R.string.combo_alt_tab, listOf("AltLeft", "Tab")),
            Combo(R.string.combo_win, listOf("MetaLeft")),
            Combo(R.string.combo_win_d, listOf("MetaLeft", "KeyD")),
            Combo(R.string.combo_win_e, listOf("MetaLeft", "KeyE")),
            Combo(R.string.combo_win_l, listOf("MetaLeft", "KeyL")),
            Combo(R.string.combo_alt_f4, listOf("AltLeft", "F4")),
            Combo(R.string.combo_task_manager, listOf("ControlLeft", "ShiftLeft", "Escape")),
            Combo(R.string.combo_copy, listOf("ControlLeft", "KeyC")),
            Combo(R.string.combo_paste, listOf("ControlLeft", "KeyV")),
            Combo(R.string.combo_undo, listOf("ControlLeft", "KeyZ")),
            Combo(R.string.combo_print_screen, listOf("PrintScreen")),
        )
    }

    fun gestureList(mode: Gestures.Mode): List<Pair<Int, Int>> = when (mode) {
        Gestures.Mode.TRACKPAD -> listOf(
            R.string.g_slide to R.string.g_move_pointer,
            R.string.g_tap to R.string.g_left_click,
            R.string.g_long_press to R.string.g_drag,
            R.string.g_two_tap to R.string.g_right_click,
            R.string.g_two_long_press to R.string.g_middle_click,
            R.string.g_two_slide to R.string.g_scroll,
            R.string.g_pinch to R.string.g_zoom,
            R.string.g_three_tap to R.string.g_keyboard,
        )
        Gestures.Mode.TOUCH -> listOf(
            R.string.g_tap to R.string.g_click_there,
            R.string.g_slide to R.string.g_drag,
            R.string.g_two_slide to R.string.g_scroll,
            R.string.g_pinch to R.string.g_zoom_pan,
            R.string.g_two_tap to R.string.g_right_click,
            R.string.g_two_long_press to R.string.g_middle_click,
            R.string.g_three_tap to R.string.g_keyboard,
        )
        Gestures.Mode.PASSTHROUGH -> listOf(
            R.string.g_touch to R.string.g_same_as_phone,
            R.string.g_pinch to R.string.g_zoom_pan_local,
            R.string.g_nav_keys to R.string.g_nav_keys_desc,
            R.string.g_three_tap to R.string.g_keyboard,
        )
        Gestures.Mode.MULTITOUCH -> listOf(
            R.string.g_touch to R.string.g_same_as_phone,
            R.string.g_fingers to R.string.g_fingers_desc,
            R.string.g_nav_keys to R.string.g_nav_keys_desc,
            R.string.g_menu_keyboard to R.string.g_keyboard,
        )
    }
}
