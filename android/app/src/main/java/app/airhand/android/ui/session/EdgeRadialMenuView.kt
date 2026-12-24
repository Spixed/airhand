package app.airhand.android.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Insets
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.view.ViewCompat
import app.airhand.android.R
import app.airhand.android.data.RadialAction
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 纯原生贴边细线把手 + 可自定义 3 扇区扇形选择盘（零模糊、全实色、`MotionSpring` 弹簧动效）。
 *
 * 三种互不冲突的手势：
 * 1. 单击细线 → 打开完整侧滑控制抽屉；
 * 2. 向内滑动超过 ~12dp 且未松手 → 弹簧弹出单侧半圆 3 扇区选择盘（扇面约 145°，左右边自动镜像）；
 *    滑入不同扇区轻震（CLOCK_TICK）+ 高亮放大；滑回原点 < 24dp 松手取消；
 * 3. 长按细线（~280ms 轻震后）→ 上下拖动调节纵向高度、拖过中线自动切换左右边，松手持久化保存。
 */
internal class EdgeRadialMenuView(
    context: Context,
    private val onOpenDrawer: () -> Unit,
    private val onAction: (RadialAction) -> Unit,
    private val onPositionChanged: (atEnd: Boolean, yFraction: Float) -> Unit,
    private val isActionEnabled: (RadialAction) -> Boolean,
    private val onUnavailableAction: (RadialAction) -> Unit,
) : View(context) {

    private var scheme = QingwanPalette.Dark
    private val density = resources.displayMetrics.density
    private val handler = Handler(Looper.getMainLooper())

    // 状态配置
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

    // 手势状态
    private enum class GestureState { IDLE, PENDING, RADIAL, REPOSITION }
    private var state = GestureState.IDLE
    private var downX = 0f
    private var downY = 0f
    private var originX = 0f
    private var originY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var selectedSector = -1 // 0 上, 1 中, 2 下, -1 取消
    private var lastTouchInArc = false

    // 尺寸度量（像素）
    private val handleW = 6f * density
    private val handleH = 54f * density
    private val handleEdgeGap = 4f * density
    private val hitW = 24f * density
    private val hitH = 72f * density
    private val inwardThreshold = 12f * density
    private val cancelRadius = 24f * density
    private val innerArcR = 38f * density
    private val outerArcR = 116f * density

    private val hitRect = Rect()
    private val handleRect = RectF()
    private val arcOuterRect = RectF()
    private val arcInnerRect = RectF()
    private val sectorPath = Path()

    // 弹簧动画值
    private var radialProgress = 0f
    private var handleActiveProgress = 0f
    private val sectorBoost = FloatArray(3)
    private var tipVisible = false
    private var tipAlpha = 0f
    private var onTipDismissed: (() -> Unit)? = null
    private val tipPath = Path()
    private val tipRect = RectF()
    private val tipSpring = MotionSpring(this, MotionPresets.REVEAL_SPEC, 0f) { v ->
        tipAlpha = v.coerceIn(0f, 1f)
        if (!tipVisible && tipAlpha <= 0.01f) {
            tipAlpha = 0f
        }
        invalidate()
    }
    private val tipAutoHideRunnable = Runnable {
        dismissEdgeTip()
    }
    private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            11.5f,
            resources.displayMetrics,
        )
    }
    private val radialSpring = MotionSpring(this, MotionPresets.EXPAND_SPEC, 0f) { v ->
        radialProgress = v.coerceIn(0f, 1.15f)
        invalidate()
    }
    private val activeSpring = MotionSpring(this, MotionPresets.PRESS_SPEC, 0f) { v ->
        handleActiveProgress = v.coerceIn(0f, 1.1f)
        invalidate()
    }
    private val sectorSprings = Array(3) { i ->
        MotionSpring(this, MotionPresets.PRESS_SPEC, 0f) { v ->
            sectorBoost[i] = v.coerceIn(0f, 1.2f)
            invalidate()
        }
    }

    // 绘制画笔
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            11.5f,
            resources.displayMetrics,
        )
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            12f,
            resources.displayMetrics,
        )
    }

    private val longPressRunnable = Runnable {
        if (state == GestureState.PENDING) {
            state = GestureState.REPOSITION
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            activeSpring.animateTo(1f)
            invalidate()
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = context.getString(R.string.drawer_help_edge_title)
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        invalidate()
    }

    fun configure(
        atEnd: Boolean,
        yFraction: Float,
        up: RadialAction,
        mid: RadialAction,
        down: RadialAction,
    ) {
        val nextY = yFraction.coerceIn(MIN_Y_FRAC, MAX_Y_FRAC)
        val changedPos = this.atEnd != atEnd || this.yFraction != nextY
        if (state != GestureState.REPOSITION) {
            this.atEnd = atEnd
            this.yFraction = nextY
        }
        actions = listOf(up, mid, down)
        if (changedPos) updateHandleGeometry()
        invalidate()
    }

    fun setSafeArea(left: Int, top: Int, right: Int, bottom: Int, extraBottom: Int = 0) {
        if (safeLeft == left && safeTop == top && safeRight == right && safeBottom == bottom && bottomExtraInset == extraBottom) return
        safeLeft = left
        safeTop = top
        safeRight = right
        safeBottom = bottom
        bottomExtraInset = extraBottom
        updateHandleGeometry()
        invalidate()
    }

    fun setHandleVisible(visible: Boolean) {
        if (handleVisible == visible) return
        handleVisible = visible
        if (!visible) {
            cancelActiveGesture()
            dismissEdgeTip()
            ViewCompat.setSystemGestureExclusionRects(this, emptyList())
        } else {
            updateHandleGeometry()
        }
        invalidate()
    }

    /** 在贴边细线内侧展示一次性引导气泡，4 秒自动淡出或触碰立即消失 */
    fun showEdgeTip(onDismissed: () -> Unit) {
        if (tipVisible || !handleVisible) return
        tipVisible = true
        onTipDismissed = onDismissed
        handler.removeCallbacks(tipAutoHideRunnable)
        tipSpring.animateTo(1f)
        handler.postDelayed(tipAutoHideRunnable, EDGE_TIP_DURATION_MS)
        invalidate()
    }

    fun dismissEdgeTip() {
        if (!tipVisible && tipAlpha <= 0f) return
        handler.removeCallbacks(tipAutoHideRunnable)
        val wasVisible = tipVisible
        tipVisible = false
        tipSpring.animateTo(0f)
        if (wasVisible) {
            val cb = onTipDismissed
            onTipDismissed = null
            cb?.invoke()
        }
    }

    fun isRadialOpen(): Boolean = state == GestureState.RADIAL || radialProgress > 0.02f

    fun closeRadialIfOpen() {
        if (state == GestureState.RADIAL) {
            state = GestureState.IDLE
            selectedSector = -1
            radialSpring.animateTo(0f)
            activeSpring.animateTo(0f)
            sectorSprings.forEach { it.animateTo(0f) }
        }
    }

    private fun updateHandleGeometry() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val topBound = safeTop + NativeUi.dp(context, 16f)
        val bottomBound = (h - safeBottom - bottomExtraInset - NativeUi.dp(context, 16f)).coerceAtLeast(topBound + hitH.toInt())
        val usableH = (bottomBound - topBound).toFloat()
        val cy = topBound + (yFraction.coerceIn(MIN_Y_FRAC, MAX_Y_FRAC) * usableH)

        val hLeft: Float
        val hitLeft: Int
        if (atEnd) {
            val edgeRight = (w - safeRight).toFloat()
            hLeft = edgeRight - handleEdgeGap - handleW
            hitLeft = (edgeRight - hitW).roundToInt()
        } else {
            val edgeLeft = safeLeft.toFloat()
            hLeft = edgeLeft + handleEdgeGap
            hitLeft = edgeLeft.roundToInt()
        }
        handleRect.set(hLeft, cy - handleH * 0.5f, hLeft + handleW, cy + handleH * 0.5f)
        hitRect.set(
            hitLeft.coerceIn(0, w),
            (cy - hitH * 0.5f).roundToInt().coerceIn(0, h),
            (hitLeft + hitW.roundToInt()).coerceIn(0, w),
            (cy + hitH * 0.5f).roundToInt().coerceIn(0, h),
        )

        if (handleVisible) {
            ViewCompat.setSystemGestureExclusionRects(this, listOf(Rect(hitRect)))
        } else {
            ViewCompat.setSystemGestureExclusionRects(this, emptyList())
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateHandleGeometry()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(tipAutoHideRunnable)
        super.onDetachedFromWindow()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!handleVisible) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN && tipVisible) {
            dismissEdgeTip()
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!hitRect.contains(e.x.roundToInt(), e.y.roundToInt())) {
                    return false
                }
                activePointerId = e.getPointerId(0)
                downX = e.x
                downY = e.y
                originX = if (atEnd) handleRect.left - NativeUi.dpf(context, 4f) else handleRect.right + NativeUi.dpf(context, 4f)
                originY = handleRect.centerY()
                state = GestureState.PENDING
                selectedSector = -1
                lastTouchInArc = false
                activeSpring.animateTo(1f)
                handler.removeCallbacks(longPressRunnable)
                handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) return false
                val idx = e.findPointerIndex(activePointerId)
                if (idx < 0) return false
                val x = e.getX(idx)
                val y = e.getY(idx)
                val dx = x - downX
                val dy = y - downY
                val inwardDx = if (atEnd) -dx else dx

                when (state) {
                    GestureState.PENDING -> {
                        if (inwardDx >= inwardThreshold) {
                            handler.removeCallbacks(longPressRunnable)
                            state = GestureState.RADIAL
                            // 圆心锁定在靠近把手的屏幕内侧，保证扇形完整可见
                            val maxEdgeX = width - safeRight - outerArcR - NativeUi.dpf(context, 8f)
                            val minEdgeX = safeLeft + outerArcR + NativeUi.dpf(context, 8f)
                            originX = if (atEnd) {
                                (handleRect.left - NativeUi.dpf(context, 6f)).coerceAtLeast(minEdgeX)
                            } else {
                                (handleRect.right + NativeUi.dpf(context, 6f)).coerceAtMost(maxEdgeX)
                            }
                            val minY = safeTop + outerArcR + NativeUi.dpf(context, 12f)
                            val maxY = (height - safeBottom - bottomExtraInset - outerArcR - NativeUi.dpf(context, 12f)).coerceAtLeast(minY)
                            originY = handleRect.centerY().coerceIn(minY, maxY)
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            radialSpring.animateTo(1f)
                            updateRadialSelection(x, y)
                        } else if (hypot(dx, dy) >= inwardThreshold * 1.4f && inwardDx < inwardThreshold) {
                            // 垂直滑动明显超过阈值则提前取消等待（但不自动开扇形）
                            handler.removeCallbacks(longPressRunnable)
                        }
                    }

                    GestureState.RADIAL -> {
                        updateRadialSelection(x, y)
                    }

                    GestureState.REPOSITION -> {
                        val topBound = safeTop + NativeUi.dp(context, 16f)
                        val bottomBound = (height - safeBottom - bottomExtraInset - NativeUi.dp(context, 16f)).coerceAtLeast(topBound + hitH.toInt())
                        val usableH = (bottomBound - topBound).toFloat().coerceAtLeast(1f)
                        yFraction = ((y - topBound) / usableH).coerceIn(MIN_Y_FRAC, MAX_Y_FRAC)
                        val nextAtEnd = x >= width * 0.5f
                        if (nextAtEnd != atEnd) {
                            atEnd = nextAtEnd
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        updateHandleGeometry()
                        invalidate()
                    }

                    GestureState.IDLE -> return false
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                val prev = state
                val picked = selectedSector
                state = GestureState.IDLE
                activePointerId = MotionEvent.INVALID_POINTER_ID
                selectedSector = -1
                activeSpring.animateTo(0f)
                radialSpring.animateTo(0f)
                sectorSprings.forEach { it.animateTo(0f) }

                when (prev) {
                    GestureState.PENDING -> {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        onOpenDrawer()
                    }
                    GestureState.RADIAL -> {
                        if (picked in actions.indices) {
                            val act = actions[picked]
                            if (isActionEnabled(act)) {
                                onAction(act)
                            } else {
                                onUnavailableAction(act)
                            }
                        }
                    }
                    GestureState.REPOSITION -> {
                        onPositionChanged(atEnd, yFraction)
                    }
                    GestureState.IDLE -> return false
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelActiveGesture()
                return true
            }
        }
        return false
    }

    private fun cancelActiveGesture() {
        handler.removeCallbacks(longPressRunnable)
        val wasReposition = state == GestureState.REPOSITION
        state = GestureState.IDLE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        selectedSector = -1
        activeSpring.animateTo(0f)
        radialSpring.animateTo(0f)
        sectorSprings.forEach { it.animateTo(0f) }
        if (wasReposition) onPositionChanged(atEnd, yFraction)
        invalidate()
    }

    private fun updateRadialSelection(x: Float, y: Float) {
        val dist = hypot(x - originX, y - originY)
        val next = if (dist < cancelRadius) {
            -1
        } else {
            val dir = if (atEnd) -1f else 1f
            val dxIn = (x - originX) * dir
            val dy = y - originY
            // 若手指明显滑向屏幕外侧则取消选中
            if (dxIn < -NativeUi.dpf(context, 16f)) {
                -1
            } else {
                val angleDeg = atan2(dy, dxIn.coerceAtLeast(0.01f)) * 180.0 / PI
                when {
                    angleDeg < -SECTOR_SPAN_DEG * 0.5 -> 0
                    angleDeg > SECTOR_SPAN_DEG * 0.5 -> 2
                    else -> 1
                }
            }
        }
        lastTouchInArc = dist >= cancelRadius
        if (next != selectedSector) {
            selectedSector = next
            if (next >= 0) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            for (i in 0..2) {
                sectorSprings[i].animateTo(if (i == next) 1f else 0f)
            }
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!handleVisible) return

        // 1. 若处于扇形菜单展开或收起动画中，绘制半透明纯暗遮罩（无模糊）
        if (radialProgress > 0.003f) {
            val maxAlpha = if (scheme.dark) 115f else 56f
            val alpha = (radialProgress.coerceIn(0f, 1f) * maxAlpha).roundToInt()
            canvas.drawColor(Color.argb(alpha, 0, 0, 0))
            drawRadialArc(canvas)
        }

        // 2. 贴边细线把手（6dp × 54dp 圆角实色条 + 细描边；调整位置时仅高亮变粗 + 震动反馈）
        val grow = handleActiveProgress * NativeUi.dpf(context, 1.5f)
        val drawRect = RectF(
            handleRect.left - grow * 0.6f,
            handleRect.top - grow * 2.2f,
            handleRect.right + grow * 0.6f,
            handleRect.bottom + grow * 2.2f,
        )
        val r = drawRect.width() * 0.5f
        paint.style = Paint.Style.FILL
        paint.color = when {
            state == GestureState.REPOSITION -> scheme.accent
            handleActiveProgress > 0.1f -> QingwanPalette.mix(
                if (scheme.dark) 0xE6F2F4F7.toInt() else 0xE6FFFFFF.toInt(),
                scheme.accent,
                handleActiveProgress.coerceIn(0f, 1f),
            )
            else -> if (scheme.dark) 0xCCE6EBF0.toInt() else 0xCCF2F4F7.toInt()
        }
        canvas.drawRoundRect(drawRect, r, r, paint)
        strokePaint.color = if (state == GestureState.REPOSITION || handleActiveProgress > 0.1f) {
            0xFFFFFFFF.toInt()
        } else {
            if (scheme.dark) 0x990E0F11.toInt() else 0x991C2D3B.toInt()
        }
        strokePaint.strokeWidth = NativeUi.dpf(context, 1f).coerceAtLeast(1f)
        canvas.drawRoundRect(drawRect, r, r, strokePaint)

        // 3. 一次性贴边指向引导气泡
        if (tipAlpha > 0.005f) {
            drawEdgeTipBubble(canvas, tipAlpha)
        }
    }

    private fun drawEdgeTipBubble(canvas: Canvas, alphaFrac: Float) {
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
        val cy = handleRect.centerY().coerceIn(
            safeTop + bubbleH * 0.5f + 8f * density,
            (height - safeBottom - bottomExtraInset - bubbleH * 0.5f - 8f * density).coerceAtLeast(safeTop + bubbleH * 0.5f + 8f * density),
        )
        val top = cy - bubbleH * 0.5f
        val bottom = cy + bubbleH * 0.5f
        val left: Float
        val right: Float
        if (atEnd) {
            right = handleRect.left - gap - arrowLen
            left = (right - bubbleW).coerceAtLeast(safeLeft + 8f * density)
        } else {
            left = handleRect.right + gap + arrowLen
            right = (left + bubbleW).coerceAtMost(width - safeRight - 8f * density)
        }
        tipRect.set(left, top, right, bottom)
        val cr = 10f * density

        // 实色气泡 + 强调色细描边 + 指向细线的小三角
        paint.style = Paint.Style.FILL
        paint.color = QingwanPalette.withAlpha(scheme.surface, alphaFrac * 0.96f)
        canvas.drawRoundRect(tipRect, cr, cr, paint)
        strokePaint.color = QingwanPalette.withAlpha(scheme.accent, alphaFrac * 0.9f)
        strokePaint.strokeWidth = NativeUi.dpf(context, 1.2f)
        canvas.drawRoundRect(tipRect, cr, cr, strokePaint)

        tipPath.reset()
        if (atEnd) {
            tipPath.moveTo(right, cy - arrowHalf)
            tipPath.lineTo(right + arrowLen, cy)
            tipPath.lineTo(right, cy + arrowHalf)
        } else {
            tipPath.moveTo(left, cy - arrowHalf)
            tipPath.lineTo(left - arrowLen, cy)
            tipPath.lineTo(left, cy + arrowHalf)
        }
        tipPath.close()
        paint.color = QingwanPalette.withAlpha(scheme.accent, alphaFrac * 0.95f)
        canvas.drawPath(tipPath, paint)

        tipPaint.color = scheme.textPrimary
        tipPaint.alpha = (alphaFrac * 255f).roundToInt().coerceIn(0, 255)
        canvas.drawText(label, left + padH, cy - (fm.ascent + fm.descent) * 0.5f, tipPaint)
    }

    private fun drawRadialArc(canvas: Canvas) {
        val p = radialProgress.coerceIn(0f, 1.15f)
        val vis = p.coerceIn(0f, 1f)
        if (vis <= 0.003f) return
        val cx = originX
        val cy = originY
        val gapDeg = 3.2f
        val baseStart = if (atEnd) 180f - TOTAL_ARC_DEG * 0.5f else -TOTAL_ARC_DEG * 0.5f

        for (i in 0..2) {
            // 右边时 180-72.5 = 107.5° 是偏下方向，需要映射回 0=上, 1=中, 2=下
            val logicalIdx = if (atEnd) 2 - i else i
            val action = actions[logicalIdx]
            val enabled = isActionEnabled(action)
            val isSelected = selectedSector == logicalIdx
            val boost = sectorBoost[logicalIdx]
            val rIn = (innerArcR + boost * 4f * density) * p
            val rOut = (outerArcR + boost * 10f * density) * p
            if (rOut < 1f) continue

            val startAngle = baseStart + i * SECTOR_SPAN_DEG + gapDeg * 0.5f
            val sweepAngle = SECTOR_SPAN_DEG - gapDeg

            arcOuterRect.set(cx - rOut, cy - rOut, cx + rOut, cy + rOut)
            arcInnerRect.set(cx - rIn, cy - rIn, cx + rIn, cy + rIn)
            sectorPath.reset()
            sectorPath.arcTo(arcOuterRect, startAngle, sweepAngle, true)
            sectorPath.arcTo(arcInnerRect, startAngle + sweepAngle, -sweepAngle, false)
            sectorPath.close()

            val fillColor = when {
                !enabled -> QingwanPalette.withAlpha(scheme.background, 0.90f)
                isSelected && action == RadialAction.EXIT_REMOTE -> scheme.danger
                isSelected -> scheme.accent
                else -> QingwanPalette.withAlpha(scheme.surface, 0.96f)
            }
            val borderColor = when {
                !enabled -> QingwanPalette.withAlpha(scheme.border, 0.55f)
                isSelected && action == RadialAction.EXIT_REMOTE -> QingwanPalette.mix(scheme.danger, 0xFFFFFFFF.toInt(), 0.45f)
                isSelected -> QingwanPalette.mix(scheme.accent, 0xFFFFFFFF.toInt(), 0.40f)
                else -> scheme.border
            }

            paint.style = Paint.Style.FILL
            paint.color = QingwanPalette.withAlpha(fillColor, (Color.alpha(fillColor) / 255f) * vis)
            canvas.drawPath(sectorPath, paint)
            strokePaint.color = QingwanPalette.withAlpha(borderColor, (Color.alpha(borderColor) / 255f) * vis)
            strokePaint.strokeWidth = NativeUi.dpf(context, if (isSelected) 1.5f else 1f)
            canvas.drawPath(sectorPath, strokePaint)

            // 绘制图标与文字标签（无下限硬截断，随 progress 连续缩放淡出）
            val midRad = Math.toRadians((startAngle + sweepAngle * 0.5f).toDouble())
            val labelR = (rIn + rOut) * 0.5f
            val lx = cx + (cos(midRad) * labelR).toFloat()
            val ly = cy + (sin(midRad) * labelR).toFloat()
            val fg = when {
                !enabled -> QingwanPalette.withAlpha(scheme.textSecondary, 0.45f)
                isSelected -> scheme.onAccent
                action == RadialAction.EXIT_REMOTE -> if (scheme.dark) 0xFFFCA5A5.toInt() else scheme.danger
                else -> scheme.textPrimary
            }
            val iconSize = (NativeUi.dp(context, 20f) * (1f + boost * 0.14f) * p).roundToInt()
            if (iconSize >= 2) {
                val icon = SessionIcons.forRadial(context, action, fg, 20f)
                icon.alpha = (vis * (if (enabled) 255 else 135)).roundToInt().coerceIn(0, 255)
                val half = iconSize / 2
                val iconCy = (ly - NativeUi.dpf(context, 8f) * p).roundToInt()
                icon.setBounds(lx.roundToInt() - half, iconCy - half, lx.roundToInt() + half, iconCy + half)
                icon.draw(canvas)
            }

            if (vis > 0.05f) {
                textPaint.color = fg
                textPaint.alpha = (vis * (if (enabled) 255 else 135)).roundToInt().coerceIn(0, 255)
                val shortLabel = shortRadialLabel(action)
                val fm = textPaint.fontMetrics
                canvas.drawText(
                    shortLabel,
                    lx,
                    ly + NativeUi.dpf(context, 14f) * p - (fm.ascent + fm.descent) * 0.5f,
                    textPaint,
                )
            }
        }

        // 原点取消环
        val cr = cancelRadius * p
        if (cr >= 1f) {
            paint.style = Paint.Style.FILL
            val cFill = if (selectedSector < 0) {
                QingwanPalette.withAlpha(scheme.surfaceRaised, 0.96f)
            } else {
                QingwanPalette.withAlpha(scheme.background, 0.90f)
            }
            val cStroke = if (selectedSector < 0) scheme.textPrimary else scheme.border
            paint.color = QingwanPalette.withAlpha(cFill, (Color.alpha(cFill) / 255f) * vis)
            canvas.drawCircle(cx, cy, cr, paint)
            strokePaint.color = QingwanPalette.withAlpha(cStroke, (Color.alpha(cStroke) / 255f) * vis)
            strokePaint.strokeWidth = NativeUi.dpf(context, 1.2f)
            canvas.drawCircle(cx, cy, cr, strokePaint)
            val ch = (NativeUi.dp(context, 14f) * 0.5f * p).roundToInt()
            if (ch >= 1) {
                val closeIcon = SessionIcons.get(
                    context,
                    SessionIcons.Glyph.CLOSE,
                    if (selectedSector < 0) scheme.textPrimary else scheme.textSecondary,
                    15f,
                )
                closeIcon.alpha = (vis * 255f).roundToInt().coerceIn(0, 255)
                closeIcon.setBounds(cx.roundToInt() - ch, cy.roundToInt() - ch, cx.roundToInt() + ch, cy.roundToInt() + ch)
                closeIcon.draw(canvas)
            }
        }

        if (selectedSector < 0 && lastTouchInArc && vis > 0.05f) {
            val cancelTxt = context.getString(R.string.radial_cancel_hint)
            hintPaint.color = if (scheme.dark) scheme.textSecondary else scheme.textPrimary
            hintPaint.alpha = (vis * 230f).roundToInt().coerceIn(0, 255)
            val fm = hintPaint.fontMetrics
            canvas.drawText(cancelTxt, cx, cy + cr + NativeUi.dpf(context, 16f) - (fm.ascent + fm.descent) * 0.5f, hintPaint)
        }
    }

    private fun shortRadialLabel(action: RadialAction): String {
        val full = SessionLabels.radialLabel(context, action)
        return if (full.length > 8) full.take(7) + "…" else full
    }

    companion object {
        private const val LONG_PRESS_MS = 280L
        private const val EDGE_TIP_DURATION_MS = 4000L
        private const val MIN_Y_FRAC = 0.08f
        private const val MAX_Y_FRAC = 0.92f
        private const val TOTAL_ARC_DEG = 145f
        private const val SECTOR_SPAN_DEG = TOTAL_ARC_DEG / 3f
    }
}
