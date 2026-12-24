package app.airhand.android.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.TextView
import app.airhand.android.R
import app.airhand.android.controller.Input
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.theme.QingwanPalette
import kotlin.math.hypot

/**
 * 可选底部虚拟鼠标胶囊（默认关闭，纯实色、零模糊、支持自由拖动定位）。
 *
 * 包含：`拖动手柄 | 左键 | 拖拽锁 | 右键 | 滚轮微调条`。
 * 按住左键/右键或开启拖拽锁时，会同步通知 [RemoteView.setVirtualButtonHeld]（配合上游 #351），
 * 确保另一根手指在画布上滑动仅移动光标，不会误触单击、长按或右键。
 */
@SuppressLint("ViewConstructor")
internal class VirtualMouseBarView(
    context: Context,
    private val remoteView: RemoteView,
    private val onButton: (button: String, down: Boolean) -> Unit,
) : LinearLayout(context) {

    private var scheme = QingwanPalette.Dark
    private val density = resources.displayMetrics.density

    private var leftHeld = false
    private var rightHeld = false
    private var dragLocked = false

    private val gripView: View
    private val leftBtn: TextView
    private val lockBtn: TextView
    private val rightBtn: TextView
    private val scrollStrip: TextView

    private var wheelAcc = 0f

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val hp = NativeUi.dp(context, 6f)
        val vp = NativeUi.dp(context, 5f)
        setPadding(hp, vp, hp, vp)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 999f)
            setColor(0xF51A1C1F.toInt())
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }

        // 拖动手柄
        gripView = View(context).apply {
            background = SessionIcons.get(context, SessionIcons.Glyph.GRIP, scheme.textSecondary, 18f)
            contentDescription = context.getString(R.string.virtual_mouse_bar)
        }
        setupDragGrip(gripView)
        addView(gripView, LayoutParams(NativeUi.dp(context, 28f), NativeUi.dp(context, 36f)).apply {
            marginEnd = NativeUi.dp(context, 4f)
        })

        // 左键（支持按住配合另一根手指拖拽）
        leftBtn = makeActionChip(context.getString(R.string.vmouse_left), minW = 58f)
        setupMomentaryButton(leftBtn, Input.LEFT, isRight = false)
        addView(leftBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 36f)).apply {
            marginEnd = NativeUi.dp(context, 5f)
        })

        // 拖拽锁（切换持续按住左键）
        lockBtn = makeActionChip(context.getString(R.string.vmouse_drag_lock), minW = 60f)
        lockBtn.setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            dragLocked = !dragLocked
            if (dragLocked) {
                onButton(Input.LEFT, true)
                remoteView.triggerVirtualClickRipple(rightButton = false)
            } else {
                onButton(Input.LEFT, false)
            }
            updateButtonVisuals()
            syncVirtualHeld()
        }
        addView(lockBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 36f)).apply {
            marginEnd = NativeUi.dp(context, 5f)
        })

        // 右键
        rightBtn = makeActionChip(context.getString(R.string.vmouse_right), minW = 58f)
        setupMomentaryButton(rightBtn, Input.RIGHT, isRight = true)
        addView(rightBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 36f)).apply {
            marginEnd = NativeUi.dp(context, 5f)
        })

        // 滚轮微调条（上下拖动触发远端滚轮）
        scrollStrip = makeActionChip("↕ " + context.getString(R.string.vmouse_scroll), minW = 64f)
        setupScrollStrip(scrollStrip)
        addView(scrollStrip, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 36f)))

        updateButtonVisuals()
        applyBarBackground()
        visibility = GONE
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        applyBarBackground()
        gripView.background = SessionIcons.get(context, SessionIcons.Glyph.GRIP, scheme.textSecondary, 18f)
        updateButtonVisuals()
    }

    private fun applyBarBackground() {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 999f)
            setColor(QingwanPalette.withAlpha(scheme.surface, 0.96f))
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
    }

    fun releaseAll() {
        var changed = false
        if (leftHeld) {
            leftHeld = false
            onButton(Input.LEFT, false)
            changed = true
        }
        if (dragLocked) {
            dragLocked = false
            onButton(Input.LEFT, false)
            changed = true
        }
        if (rightHeld) {
            rightHeld = false
            onButton(Input.RIGHT, false)
            changed = true
        }
        if (changed) {
            updateButtonVisuals()
            syncVirtualHeld()
        }
    }

    override fun onDetachedFromWindow() {
        releaseAll()
        super.onDetachedFromWindow()
    }

    private fun syncVirtualHeld() {
        remoteView.setVirtualButtonHeld(leftHeld || dragLocked || rightHeld)
    }

    private fun makeActionChip(label: String, minW: Float): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        minWidth = NativeUi.dp(context, minW)
        setPadding(NativeUi.dp(context, 10f), 0, NativeUi.dp(context, 10f), 0)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        maxLines = 1
    }

    private fun updateButtonVisuals() {
        styleChip(leftBtn, leftHeld || dragLocked)
        styleChip(lockBtn, dragLocked)
        styleChip(rightBtn, rightHeld, amber = true)
        styleChip(scrollStrip, false)
    }

    private fun styleChip(tv: TextView, active: Boolean, amber: Boolean = false) {
        val activeFill = if (amber) {
            if (scheme.dark) 0xFF3A2D0B.toInt() else QingwanPalette.withAlpha(scheme.warn, 0.20f)
        } else {
            scheme.accent
        }
        val activeStroke = if (amber) {
            if (scheme.dark) 0xFFFBBF24.toInt() else scheme.warn
        } else {
            scheme.accent
        }
        val activeText = if (amber) {
            if (scheme.dark) 0xFFFBBF24.toInt() else 0xFF92400E.toInt()
        } else {
            scheme.onAccent
        }
        tv.setTextColor(if (active) activeText else scheme.textPrimary)
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 999f)
            setColor(if (active) activeFill else scheme.surfaceTrack)
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), if (active) activeStroke else scheme.border)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupMomentaryButton(btn: TextView, remoteBtn: String, isRight: Boolean) {
        btn.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (!isRight && dragLocked) {
                        // 拖拽锁开启时点按左键先解除锁定
                        dragLocked = false
                        onButton(Input.LEFT, false)
                    } else {
                        if (isRight) rightHeld = true else leftHeld = true
                        onButton(remoteBtn, true)
                        remoteView.triggerVirtualClickRipple(rightButton = isRight)
                    }
                    updateButtonVisuals()
                    syncVirtualHeld()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isRight) {
                        if (rightHeld) {
                            rightHeld = false
                            onButton(Input.RIGHT, false)
                        }
                    } else {
                        if (leftHeld) {
                            leftHeld = false
                            onButton(Input.LEFT, false)
                        }
                    }
                    updateButtonVisuals()
                    syncVirtualHeld()
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupScrollStrip(strip: TextView) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        var startX = 0f
        var startY = 0f
        var lastY = 0f
        var moved = false
        strip.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.rawX
                    startY = e.rawY
                    lastY = e.rawY
                    moved = false
                    wheelAcc = 0f
                    styleChip(strip, true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && hypot(e.rawX - startX, e.rawY - startY) >= touchSlop) {
                        moved = true
                    }
                    val dy = e.rawY - lastY
                    lastY = e.rawY
                    if (moved) {
                        wheelAcc += dy / density.coerceAtLeast(1f) * 2.2f
                        val step = (wheelAcc / Gestures.WHEEL_STEP).toInt() * Gestures.WHEEL_STEP
                        if (step != 0) {
                            wheelAcc -= step
                            remoteView.emitWheel(0, step)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    styleChip(strip, false)
                    wheelAcc = 0f
                    if (!moved) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        remoteView.triggerVirtualMiddleClickRipple()
                        onButton(Input.MIDDLE, true)
                        onButton(Input.MIDDLE, false)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    styleChip(strip, false)
                    wheelAcc = 0f
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragGrip(grip: View) {
        var startX = 0f
        var startY = 0f
        var startTx = 0f
        var startTy = 0f
        grip.setOnTouchListener { _, e ->
            val p = parent as? View ?: return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = e.rawX
                    startY = e.rawY
                    startTx = translationX
                    startTy = translationY
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - startX
                    val dy = e.rawY - startY
                    val maxTx = ((p.width - width) * 0.5f).coerceAtLeast(0f)
                    val maxTy = (p.height - height - NativeUi.dp(context, 32f)).toFloat().coerceAtLeast(0f)
                    translationX = (startTx + dx).coerceIn(-maxTx, maxTx)
                    translationY = (startTy + dy).coerceIn(-maxTy, 0f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }
}
