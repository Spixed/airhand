package app.airhand.android.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import app.airhand.android.R
import app.airhand.android.data.RadialAction
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.atelier.EdgeHandle
import dev.spixed.atelier.RadialMenu
import kotlin.math.roundToInt

/**
 * 贴边细线把手 + 3 扇区扇形选择盘（组合 `dev.spixed.atelier.EdgeHandle` 与 `RadialMenu`）。
 *
 * - `EdgeHandle` 负责 `6×54dp` 细线、`24×72dp` 热区、系统手势排除、单击开抽屉、内滑无缝展开扇形盘、
 *   长按震动上下拖动与跨中线换边持久化；
 * - `RadialMenu` 负责 145° 镜像 3 扇区手势盘，通过图标 tint 区分危险红与防窥开启态；
 * - 业务层保留首次一次性指向引导气泡（`edge_handle_tip_bubble`）。
 */
@SuppressLint("ViewConstructor")
internal class EdgeRadialMenuView(
    context: Context,
    private val rootHost: FrameLayout,
    private val onOpenDrawer: () -> Unit,
    private val onAction: (RadialAction) -> Unit,
    private val onPositionChanged: (atEnd: Boolean, yFraction: Float) -> Unit,
    private val isActionEnabled: (RadialAction) -> Boolean,
    private val onUnavailableAction: (RadialAction) -> Unit,
    private val isActionActive: (RadialAction) -> Boolean = { false },
) : FrameLayout(context) {

    private var dark = true
    private var scheme = QingwanPalette.Dark
    private var theme = MotionPresets.darkComponentTheme
    private val handler = Handler(Looper.getMainLooper())

    private var atEnd = true
    private var yFraction = 0.35f
    private var actions: List<RadialAction> = listOf(
        RadialAction.EXIT_REMOTE,
        RadialAction.KEYBOARD,
        RadialAction.PRIVACY_MODE,
    )
    private var safeLeft = 0
    private var safeTop = 0
    private var safeRight = 0
    private var safeBottom = 0
    private var bottomExtraInset = 0
    private var handleVisible = true

    private val edgeHandle = EdgeHandle(context)
    private val tipBubble = TipBubbleView(context)
    private var activeRadial: RadialMenu? = null

    private var tipVisible = false
    private var onTipDismissed: (() -> Unit)? = null
    private val tipAutoHideRunnable = Runnable { dismissEdgeTip() }

    init {
        clipChildren = false
        clipToPadding = false
        isClickable = false
        isFocusable = false

        edgeHandle.apply {
            contentDescription = context.getString(R.string.drawer_help_edge_title)
            applyTheme(theme)
            dock(atEnd, yFraction)
            setOnClickListener {
                dismissEdgeTip()
                onOpenDrawer()
            }
            onSwipeIn {
                dismissEdgeTip()
                openRadialMenu()
            }
            onDock { right, fraction ->
                dismissEdgeTip()
                val clamped = fraction.coerceIn(MIN_Y_FRAC, MAX_Y_FRAC)
                atEnd = right
                yFraction = clamped
                onPositionChanged(right, clamped)
            }
        }
        addView(edgeHandle, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        tipBubble.visibility = GONE
        addView(tipBubble, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun applyTheme(dark: Boolean) {
        this.dark = dark
        scheme = QingwanPalette.resolve(dark)
        theme = MotionPresets.componentThemeFor(dark)
        edgeHandle.applyTheme(theme)
        tipBubble.invalidate()
    }

    fun configure(
        atEnd: Boolean,
        yFraction: Float,
        up: RadialAction,
        mid: RadialAction,
        down: RadialAction,
    ) {
        val nextY = yFraction.coerceIn(MIN_Y_FRAC, MAX_Y_FRAC)
        if (this.atEnd != atEnd || this.yFraction != nextY) {
            this.atEnd = atEnd
            this.yFraction = nextY
            edgeHandle.dock(atEnd, nextY)
        }
        actions = listOf(up, mid, down)
    }

    fun setSafeArea(left: Int, top: Int, right: Int, bottom: Int, extraBottom: Int = 0) {
        if (safeLeft == left && safeTop == top && safeRight == right && safeBottom == bottom && bottomExtraInset == extraBottom) return
        safeLeft = left
        safeTop = top
        safeRight = right
        safeBottom = bottom
        bottomExtraInset = extraBottom
        val targetBottomMargin = (extraBottom - bottom).coerceAtLeast(0)
        (layoutParams as? MarginLayoutParams)?.let { lp ->
            if (lp.bottomMargin != targetBottomMargin) {
                lp.bottomMargin = targetBottomMargin
                layoutParams = lp
            }
        }
        tipBubble.invalidate()
    }

    fun setHandleVisible(visible: Boolean) {
        if (handleVisible == visible) return
        handleVisible = visible
        edgeHandle.visibility = if (visible) VISIBLE else GONE
        edgeHandle.isEnabled = visible
        if (!visible) {
            dismissEdgeTip()
            closeRadialIfOpen()
        }
    }

    /** 在贴边细线内侧展示一次性引导气泡，4 秒自动淡出或触碰立即消失 */
    fun showEdgeTip(onDismissed: () -> Unit) {
        if (tipVisible || !handleVisible) return
        tipVisible = true
        onTipDismissed = onDismissed
        handler.removeCallbacks(tipAutoHideRunnable)
        tipBubble.show()
        handler.postDelayed(tipAutoHideRunnable, EDGE_TIP_DURATION_MS)
    }

    fun dismissEdgeTip() {
        if (!tipVisible && tipBubble.visibility != VISIBLE) return
        handler.removeCallbacks(tipAutoHideRunnable)
        val wasVisible = tipVisible
        tipVisible = false
        tipBubble.hide()
        if (wasVisible) {
            val cb = onTipDismissed
            onTipDismissed = null
            cb?.invoke()
        }
    }

    fun isRadialOpen(): Boolean = activeRadial?.parent != null

    fun closeRadialIfOpen() {
        activeRadial?.dismiss()
    }

    private fun openRadialMenu() {
        if (activeRadial?.parent != null) return
        val radial = RadialMenu(rootHost, theme)
        for (act in actions) {
            val enabled = isActionEnabled(act)
            val active = isActionActive(act)
            val fg = when {
                !enabled -> QingwanPalette.withAlpha(scheme.textSecondary, 0.45f)
                act == RadialAction.EXIT_REMOTE -> if (scheme.dark) 0xFFFCA5A5.toInt() else scheme.danger
                active -> scheme.accent
                else -> scheme.textPrimary
            }
            val icon = SessionIcons.forRadial(context, act, fg, 20f).mutate()
            if (!enabled) icon.alpha = 135
            radial.item(shortRadialLabel(act), icon) {
                if (isActionEnabled(act)) {
                    onAction(act)
                } else {
                    onUnavailableAction(act)
                }
            }
        }
        radial.onClosed {
            if (activeRadial === radial) activeRadial = null
        }
        activeRadial = radial
        radial.show(edgeHandle)
    }

    private fun shortRadialLabel(action: RadialAction): String {
        val full = SessionLabels.radialLabel(context, action)
        return if (full.length > 8) full.take(7) + "…" else full
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && tipVisible) {
            dismissEdgeTip()
        }
        return false
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(tipAutoHideRunnable)
        closeRadialIfOpen()
        super.onDetachedFromWindow()
    }

    /** 一次性贴边指向引导气泡（纯实色 + 强调色描边，零模糊） */
    private inner class TipBubbleView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val tipPath = Path()
        private val tipRect = RectF()
        private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.LEFT
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                11.5f,
                resources.displayMetrics,
            )
        }
        private var tipAlpha = 0f
        private val tipSpring = MotionSpring(this, MotionPresets.REVEAL_SPEC, 0f) { v ->
            tipAlpha = v.coerceIn(0f, 1f)
            if (!tipVisible && tipAlpha <= 0.01f) {
                tipAlpha = 0f
                visibility = GONE
            }
            invalidate()
        }

        init {
            isClickable = false
            isFocusable = false
        }

        fun show() {
            visibility = VISIBLE
            tipSpring.animateTo(1f)
        }

        fun hide() {
            tipSpring.animateTo(0f)
        }

        override fun onDraw(canvas: Canvas) {
            if (tipAlpha <= 0.005f || edgeHandle.width == 0) return
            val label = context.getString(R.string.edge_handle_tip_bubble)
            val padH = 11f * density
            val padV = 7f * density
            val textW = tipPaint.measureText(label)
            val fm = tipPaint.fontMetrics
            val textH = fm.descent - fm.ascent
            val bubbleW = textW + padH * 2f
            val bubbleH = textH + padV * 2f
            val arrowLen = 6f * density
            val arrowHalf = 5f * density
            val gap = 8f * density
            val minCy = safeTop + bubbleH * 0.5f + 8f * density
            val maxCy = (height - bubbleH * 0.5f - 8f * density).coerceAtLeast(minCy)
            val cy = (edgeHandle.y + edgeHandle.height * 0.5f).coerceIn(minCy, maxCy)
            val top = cy - bubbleH * 0.5f
            val bottom = cy + bubbleH * 0.5f
            val left: Float
            val right: Float
            if (edgeHandle.isRight) {
                right = edgeHandle.x - gap - arrowLen
                left = (right - bubbleW).coerceAtLeast(safeLeft + 8f * density)
            } else {
                left = edgeHandle.x + edgeHandle.width + gap + arrowLen
                right = (left + bubbleW).coerceAtMost(width - safeRight - 8f * density)
            }
            tipRect.set(left, top, right, bottom)
            val cr = 10f * density

            paint.style = Paint.Style.FILL
            paint.color = QingwanPalette.withAlpha(scheme.surface, tipAlpha * 0.96f)
            canvas.drawRoundRect(tipRect, cr, cr, paint)
            strokePaint.color = QingwanPalette.withAlpha(scheme.accent, tipAlpha * 0.9f)
            strokePaint.strokeWidth = NativeUi.dpf(context, 1.2f)
            canvas.drawRoundRect(tipRect, cr, cr, strokePaint)

            tipPath.reset()
            if (edgeHandle.isRight) {
                tipPath.moveTo(right, cy - arrowHalf)
                tipPath.lineTo(right + arrowLen, cy)
                tipPath.lineTo(right, cy + arrowHalf)
            } else {
                tipPath.moveTo(left, cy - arrowHalf)
                tipPath.lineTo(left - arrowLen, cy)
                tipPath.lineTo(left, cy + arrowHalf)
            }
            tipPath.close()
            paint.color = QingwanPalette.withAlpha(scheme.accent, tipAlpha * 0.95f)
            canvas.drawPath(tipPath, paint)

            tipPaint.color = scheme.textPrimary
            tipPaint.alpha = (tipAlpha * 255f).roundToInt().coerceIn(0, 255)
            canvas.drawText(label, left + padH, cy - (fm.ascent + fm.descent) * 0.5f, tipPaint)
        }
    }

    companion object {
        private const val EDGE_TIP_DURATION_MS = 4000L
        private const val MIN_Y_FRAC = 0.08f
        private const val MAX_Y_FRAC = 0.92f
    }
}
