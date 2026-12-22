package app.airhand.android.ui.session

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Choreographer
import android.view.View
import app.airhand.android.R
import app.airhand.android.core.OsKind
import app.airhand.android.core.SystemAction
import app.airhand.android.data.RadialAction
import app.airhand.android.data.StatsMode
import app.airhand.android.ui.phone.NativeUi
import dev.spixed.motion.MotionSpec
import kotlin.math.abs

/**
 * 与 `dev.spixed.motion.MotionSpec(omega, zeta)` 同源的阻尼谐振子弹簧驱动器。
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
        private const val EPS = 0.001f
        private const val VEL_EPS = 0.005f
    }
}

/** 远控会话专用纯矢量绘制图标（零 Blur、零位图缩放糊边、支持任意 tint）。 */
internal object SessionIcons {
    enum class Glyph {
        EXIT,
        KEYBOARD,
        PC_KEYBOARD,
        PRIVACY,
        MOUSE,
        TOUCH,
        AUDIO_ON,
        AUDIO_OFF,
        ZOOM_RESET,
        ROTATE,
        REFRESH,
        MEDIA,
        CONTROLS,
        SHORTCUTS,
        MACRO,
        HELP,
        CLOSE,
        LOCK,
        BACK,
        HOME,
        RECENTS,
        WARNING,
        GRIP,
        QUICK,
        CHECK,
        CLOUD_OFF,
    }

    fun get(ctx: Context, glyph: Glyph, color: Int, dpSize: Float = 20f): Drawable {
        val px = NativeUi.dp(ctx, dpSize)
        return GlyphDrawable(glyph, color, px)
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
        }
        return get(ctx, g, color, dpSize)
    }

    private class GlyphDrawable(
        private val glyph: Glyph,
        color: Int,
        private val sizePx: Int,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        private val path = Path()
        private val rect = RectF()

        init {
            setBounds(0, 0, sizePx, sizePx)
        }

        override fun getIntrinsicWidth(): Int = sizePx
        override fun getIntrinsicHeight(): Int = sizePx

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            fillPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
        }

        override fun setTint(tintColor: Int) {
            paint.color = tintColor
            fillPaint.color = tintColor
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val s = minOf(w, h) / 24f
            canvas.save()
            canvas.translate(b.left + (w - 24f * s) * 0.5f, b.top + (h - 24f * s) * 0.5f)
            canvas.scale(s, s)
            paint.strokeWidth = 2f
            path.reset()
            when (glyph) {
                Glyph.EXIT -> {
                    rect.set(5f, 5f, 19f, 19f)
                    canvas.drawArc(rect, -55f, 290f, false, paint)
                    canvas.drawLine(12f, 3f, 12f, 11f, paint)
                }
                Glyph.KEYBOARD -> {
                    rect.set(2.5f, 6f, 21.5f, 18f)
                    canvas.drawRoundRect(rect, 2.5f, 2.5f, paint)
                    val xs = floatArrayOf(6.5f, 10f, 13.5f, 17f)
                    for (x in xs) {
                        canvas.drawCircle(x, 10f, 0.9f, fillPaint)
                        if (x < 16f) canvas.drawCircle(x + 1.5f, 13f, 0.9f, fillPaint)
                    }
                    canvas.drawLine(8f, 15.5f, 16f, 15.5f, paint)
                }
                Glyph.PC_KEYBOARD -> {
                    rect.set(2f, 5f, 22f, 19f)
                    canvas.drawRoundRect(rect, 2.5f, 2.5f, paint)
                    canvas.drawLine(5.5f, 9f, 8.5f, 9f, paint)
                    canvas.drawLine(10.5f, 9f, 13.5f, 9f, paint)
                    canvas.drawLine(15.5f, 9f, 18.5f, 9f, paint)
                    canvas.drawLine(5.5f, 12.5f, 9.5f, 12.5f, paint)
                    canvas.drawLine(12f, 12.5f, 18.5f, 12.5f, paint)
                    canvas.drawLine(7f, 16f, 17f, 16f, paint)
                }
                Glyph.PRIVACY -> {
                    path.moveTo(2.5f, 12f)
                    path.quadTo(12f, 4.5f, 21.5f, 12f)
                    path.quadTo(12f, 19.5f, 2.5f, 12f)
                    canvas.drawPath(path, paint)
                    canvas.drawCircle(12f, 12f, 2.6f, paint)
                    canvas.drawLine(4.5f, 4.5f, 19.5f, 19.5f, paint)
                }
                Glyph.MOUSE -> {
                    rect.set(6.5f, 3f, 17.5f, 21f)
                    canvas.drawRoundRect(rect, 5.5f, 5.5f, paint)
                    canvas.drawLine(12f, 7f, 12f, 10.5f, paint)
                    canvas.drawLine(6.5f, 11.5f, 17.5f, 11.5f, paint)
                }
                Glyph.TOUCH -> {
                    canvas.drawCircle(12f, 10f, 3.2f, paint)
                    path.moveTo(12f, 10f)
                    path.lineTo(12f, 20f)
                    canvas.drawPath(path, paint)
                    rect.set(6f, 4f, 18f, 16f)
                    canvas.drawArc(rect, 195f, 150f, false, paint)
                }
                Glyph.AUDIO_ON -> {
                    path.moveTo(4f, 9.5f); path.lineTo(8.5f, 9.5f); path.lineTo(13.5f, 5.5f)
                    path.lineTo(13.5f, 18.5f); path.lineTo(8.5f, 14.5f); path.lineTo(4f, 14.5f); path.close()
                    canvas.drawPath(path, paint)
                    rect.set(14.5f, 8.5f, 18.5f, 15.5f)
                    canvas.drawArc(rect, -55f, 110f, false, paint)
                    rect.set(14.5f, 5.5f, 21.5f, 18.5f)
                    canvas.drawArc(rect, -55f, 110f, false, paint)
                }
                Glyph.AUDIO_OFF -> {
                    path.moveTo(4f, 9.5f); path.lineTo(8.5f, 9.5f); path.lineTo(13.5f, 5.5f)
                    path.lineTo(13.5f, 18.5f); path.lineTo(8.5f, 14.5f); path.lineTo(4f, 14.5f); path.close()
                    canvas.drawPath(path, paint)
                    canvas.drawLine(16.5f, 9.5f, 21f, 14.5f, paint)
                    canvas.drawLine(21f, 9.5f, 16.5f, 14.5f, paint)
                }
                Glyph.ZOOM_RESET -> {
                    canvas.drawCircle(11f, 11f, 6f, paint)
                    canvas.drawLine(15.5f, 15.5f, 20.5f, 20.5f, paint)
                    canvas.drawLine(8.5f, 11f, 13.5f, 11f, paint)
                }
                Glyph.ROTATE -> {
                    rect.set(4.5f, 4.5f, 19.5f, 19.5f)
                    canvas.drawArc(rect, -110f, 280f, false, paint)
                    path.moveTo(11f, 2.2f); path.lineTo(14.5f, 5f); path.lineTo(10.8f, 7.6f)
                    canvas.drawPath(path, paint)
                }
                Glyph.REFRESH -> {
                    rect.set(4.5f, 4.5f, 19.5f, 19.5f)
                    canvas.drawArc(rect, 35f, 290f, false, paint)
                    path.moveTo(16.5f, 4.5f); path.lineTo(20f, 8f); path.lineTo(15.2f, 9.2f)
                    canvas.drawPath(path, paint)
                }
                Glyph.MEDIA -> {
                    rect.set(3f, 5f, 21f, 17f)
                    canvas.drawRoundRect(rect, 2.2f, 2.2f, paint)
                    canvas.drawLine(9f, 20f, 15f, 20f, paint)
                    canvas.drawLine(12f, 17f, 12f, 20f, paint)
                }
                Glyph.CONTROLS -> {
                    canvas.drawLine(4f, 7f, 20f, 7f, paint)
                    canvas.drawCircle(9f, 7f, 2.2f, fillPaint)
                    canvas.drawLine(4f, 12f, 20f, 12f, paint)
                    canvas.drawCircle(15f, 12f, 2.2f, fillPaint)
                    canvas.drawLine(4f, 17f, 20f, 17f, paint)
                    canvas.drawCircle(10f, 17f, 2.2f, fillPaint)
                }
                Glyph.SHORTCUTS -> {
                    path.moveTo(13f, 3f); path.lineTo(5f, 13.5f); path.lineTo(11.5f, 13.5f)
                    path.lineTo(10.5f, 21f); path.lineTo(19f, 10.5f); path.lineTo(12.5f, 10.5f); path.close()
                    canvas.drawPath(path, paint)
                }
                Glyph.MACRO -> {
                    rect.set(3f, 6.5f, 21f, 17.5f)
                    canvas.drawRoundRect(rect, 5f, 5f, paint)
                    canvas.drawLine(7f, 12f, 11f, 12f, paint)
                    canvas.drawLine(9f, 10f, 9f, 14f, paint)
                    canvas.drawCircle(15.5f, 11f, 1.1f, fillPaint)
                    canvas.drawCircle(17.5f, 13f, 1.1f, fillPaint)
                }
                Glyph.HELP -> {
                    canvas.drawCircle(12f, 12f, 9f, paint)
                    rect.set(9.2f, 7.2f, 14.8f, 11.6f)
                    canvas.drawArc(rect, 195f, 205f, false, paint)
                    canvas.drawLine(12f, 11.6f, 12f, 13.6f, paint)
                    canvas.drawCircle(12f, 16.6f, 1f, fillPaint)
                }
                Glyph.CLOSE -> {
                    canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, paint)
                    canvas.drawLine(17.5f, 6.5f, 6.5f, 17.5f, paint)
                }
                Glyph.LOCK -> {
                    rect.set(5.5f, 10.5f, 18.5f, 20f)
                    canvas.drawRoundRect(rect, 2f, 2f, paint)
                    rect.set(8f, 4.5f, 16f, 13.5f)
                    canvas.drawArc(rect, 180f, 180f, false, paint)
                }
                Glyph.BACK -> {
                    path.moveTo(15.5f, 5.5f); path.lineTo(8.5f, 12f); path.lineTo(15.5f, 18.5f)
                    canvas.drawPath(path, paint)
                }
                Glyph.HOME -> {
                    canvas.drawCircle(12f, 12f, 6.5f, paint)
                }
                Glyph.RECENTS -> {
                    rect.set(6f, 6f, 18f, 18f)
                    canvas.drawRoundRect(rect, 2.2f, 2.2f, paint)
                }
                Glyph.WARNING -> {
                    path.moveTo(12f, 4f); path.lineTo(21f, 19.5f); path.lineTo(3f, 19.5f); path.close()
                    canvas.drawPath(path, paint)
                    canvas.drawLine(12f, 10f, 12f, 14f, paint)
                    canvas.drawCircle(12f, 16.8f, 0.9f, fillPaint)
                }
                Glyph.GRIP -> {
                    val ys = floatArrayOf(7.5f, 12f, 16.5f)
                    for (y in ys) {
                        canvas.drawCircle(9.5f, y, 1.3f, fillPaint)
                        canvas.drawCircle(14.5f, y, 1.3f, fillPaint)
                    }
                }
                Glyph.QUICK -> {
                    rect.set(4f, 4f, 10.5f, 10.5f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                    rect.set(13.5f, 4f, 20f, 10.5f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                    rect.set(4f, 13.5f, 10.5f, 20f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                    rect.set(13.5f, 13.5f, 20f, 20f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                }
                Glyph.CHECK -> {
                    path.moveTo(5f, 12.5f); path.lineTo(10f, 17.5f); path.lineTo(19f, 7f)
                    canvas.drawPath(path, paint)
                }
                Glyph.CLOUD_OFF -> {
                    canvas.drawLine(4f, 4f, 20f, 20f, paint)
                    rect.set(4f, 10f, 18.5f, 18f)
                    canvas.drawArc(rect, -20f, 210f, false, paint)
                }
            }
            canvas.restore()
        }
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
