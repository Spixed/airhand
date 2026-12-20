package app.airhand.android.ui.phone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.airhand.android.R
import app.airhand.android.core.OsKind
import app.airhand.android.core.ServerState
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.motion.ChoiceRail
import dev.spixed.motion.ComponentTheme
import dev.spixed.motion.FormSheet
import dev.spixed.motion.InputPrompt
import dev.spixed.motion.LensButton
import dev.spixed.motion.Notice
import dev.spixed.motion.OptionRow
import dev.spixed.motion.Pane
import kotlin.math.roundToInt

/** 原生 View 共享工具：度量、色板应用、控件构建、矢量线框图标与浮层封装。 */
internal object NativeUi {
    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density).roundToInt()
    fun dpf(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density

    fun serverColor(scheme: QingwanPalette.Scheme, state: ServerState): Int = when (state) {
        ServerState.Connected -> scheme.good
        ServerState.Connecting -> scheme.warn
        is ServerState.Disconnected -> scheme.danger
    }

    fun showNotice(rootHost: FrameLayout, message: CharSequence, dark: Boolean, bottomSpacePx: Int = 0) {
        val scheme = QingwanPalette.resolve(dark)
        val theme = MotionPresets.componentThemeFor(dark)
        val notice = Notice(rootHost.context)
        notice.applyTheme(theme)
        notice.palette(scheme.noticeSurface, scheme.noticeText)
        val fallbackBottom = if (bottomSpacePx > 0) bottomSpacePx else dp(rootHost.context, 92f)
        notice.show(rootHost, message, fallbackBottom)
    }

    fun applyCardStyle(pane: Pane, scheme: QingwanPalette.Scheme, theme: ComponentTheme, elevated: Boolean = false) {
        pane.applyTheme(theme)
        pane.corners(16f)
        val bg = if (elevated) scheme.activeSurface else scheme.surface
        val pressed = QingwanPalette.mix(bg, scheme.accent, if (scheme.dark) 0.14f else 0.08f)
        pane.colors(bg, pressed, scheme.border)
    }

    fun makeCard(
        ctx: Context,
        scheme: QingwanPalette.Scheme,
        theme: ComponentTheme,
        paddingH: Float = 16f,
        paddingV: Float = 14f,
        elevated: Boolean = false,
    ): Pane {
        val pane = Pane(ctx)
        applyCardStyle(pane, scheme, theme, elevated)
        val hp = dp(ctx, paddingH)
        val vp = dp(ctx, paddingV)
        pane.setPadding(hp, vp, hp, vp)
        return pane
    }

    fun makeButton(
        ctx: Context,
        label: String,
        scheme: QingwanPalette.Scheme,
        theme: ComponentTheme,
        style: ButtonStyle = ButtonStyle.SECONDARY,
        icon: Drawable? = null,
        onClick: () -> Unit,
    ): LensButton {
        val btn = LensButton(ctx)
        btn.applyTheme(theme)
        btn.setMotionTheme(MotionPresets.briskMotionTheme)
        btn.corners(12f)
        btn.isClickable = true
        btn.isFocusable = true
        btn.minimumHeight = dp(ctx, 44f)
        val hp = dp(ctx, 16f)
        btn.setPadding(hp, dp(ctx, 10f), hp, dp(ctx, 10f))

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val tv = TextView(ctx).apply {
            text = label
            tag = TAG_BUTTON_LABEL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        if (icon != null) {
            val iconView = View(ctx).apply {
                background = icon
                tag = TAG_BUTTON_ICON
            }
            val size = dp(ctx, 18f)
            row.addView(iconView, LinearLayout.LayoutParams(size, size).apply {
                marginEnd = dp(ctx, 6f)
            })
        }
        row.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        btn.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        styleButton(btn, style, scheme, theme, enabled = true)
        btn.setOnClickListener { if (btn.isEnabled) onClick() }
        return btn
    }

    enum class ButtonStyle { PRIMARY, SECONDARY, DANGER, GHOST }

    fun styleButton(
        btn: LensButton,
        style: ButtonStyle,
        scheme: QingwanPalette.Scheme,
        theme: ComponentTheme,
        enabled: Boolean = btn.isEnabled,
    ) {
        btn.isEnabled = enabled
        btn.applyTheme(theme)
        val (bg, active, border, fg) = when (style) {
            ButtonStyle.PRIMARY -> Quad(
                scheme.accent,
                QingwanPalette.mix(scheme.accent, if (scheme.dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), 0.14f),
                scheme.accent,
                scheme.onAccent,
            )
            ButtonStyle.SECONDARY -> Quad(
                scheme.surfaceTrack,
                QingwanPalette.mix(scheme.surfaceTrack, scheme.accent, 0.16f),
                scheme.border,
                scheme.textPrimary,
            )
            ButtonStyle.DANGER -> Quad(
                scheme.dangerSurface,
                QingwanPalette.mix(scheme.dangerSurface, scheme.danger, 0.18f),
                QingwanPalette.withAlpha(scheme.danger, 0.35f),
                scheme.danger,
            )
            ButtonStyle.GHOST -> Quad(
                0x00000000,
                QingwanPalette.withAlpha(scheme.accent, 0.12f),
                0x00000000,
                scheme.accent,
            )
        }
        btn.colors(bg, active, border)
        btn.alpha = if (enabled) 1f else 0.45f
        btn.findViewWithTag<TextView>(TAG_BUTTON_LABEL)?.setTextColor(fg)
        btn.findViewWithTag<View>(TAG_BUTTON_ICON)?.background?.mutate()?.setTint(fg)
    }

    fun setButtonLabel(btn: LensButton, text: String) {
        btn.findViewWithTag<TextView>(TAG_BUTTON_LABEL)?.text = text
    }

    fun styleRail(rail: ChoiceRail, scheme: QingwanPalette.Scheme, theme: ComponentTheme) {
        rail.applyTheme(theme)
        rail.setMotionTheme(MotionPresets.briskMotionTheme)
        val capsule = scheme.surfaceTrack
        val raised = scheme.railLens
        rail.colors(capsule, capsule, scheme.border)
        rail.palette(scheme.textSecondary, scheme.textPrimary, capsule, raised)
    }

    fun makeSectionHeader(ctx: Context, title: String, scheme: QingwanPalette.Scheme): TextView =
        TextView(ctx).apply {
            text = title
            setTextColor(scheme.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(ctx, 20f), dp(ctx, 20f), dp(ctx, 20f), dp(ctx, 8f))
        }

    fun makeDivider(ctx: Context, scheme: QingwanPalette.Scheme, startInsetDp: Float = 16f): View =
        View(ctx).apply {
            setBackgroundColor(scheme.border)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1f).coerceAtLeast(1)).apply {
                marginStart = dp(ctx, startInsetDp)
                marginEnd = dp(ctx, 12f)
            }
        }

    fun makeText(
        ctx: Context,
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        mono: Boolean = false,
        maxLines: Int = Int.MAX_VALUE,
    ): TextView = TextView(ctx).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = when {
            mono && bold -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            mono -> Typeface.MONOSPACE
            bold -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            else -> Typeface.DEFAULT
        }
        if (maxLines < Int.MAX_VALUE) {
            this.maxLines = maxLines
            ellipsize = TextUtils.TruncateAt.END
        }
    }

    fun makeOptionRow(
        ctx: Context,
        label: String,
        kind: OptionRow.Kind,
        scheme: QingwanPalette.Scheme,
        theme: ComponentTheme,
        icon: Drawable? = null,
        checked: Boolean = false,
        onAction: (() -> Unit)? = null,
        onToggle: ((Boolean) -> Unit)? = null,
    ): OptionRow {
        val row = OptionRow(ctx, label, kind)
        row.applyTheme(theme)
        row.palette(scheme.textPrimary, scheme.accent)
        if (icon != null) {
            icon.mutate().setTint(scheme.textSecondary)
            row.icon(icon)
        }
        if (kind != OptionRow.Kind.ACTION) {
            row.isChecked = checked
        }
        row.setOnClickListener {
            if (kind == OptionRow.Kind.ACTION) {
                onAction?.invoke()
            } else {
                onToggle?.invoke(row.isChecked)
            }
        }
        return row
    }

    fun makeBadge(ctx: Context, label: String, bg: Int, fg: Int): TextView = TextView(ctx).apply {
        text = label
        setTextColor(fg)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(dp(ctx, 8f), dp(ctx, 3f), dp(ctx, 8f), dp(ctx, 3f))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(ctx, 99f)
            setColor(bg)
        }
    }

    fun showConfirmSheet(
        rootHost: FrameLayout,
        dark: Boolean,
        title: String,
        body: String,
        confirmLabel: String,
        destructive: Boolean = false,
        onConfirm: () -> Unit,
    ): FormSheet {
        val ctx = rootHost.context
        val scheme = QingwanPalette.resolve(dark)
        val theme = MotionPresets.componentThemeFor(dark)
        val sheet = FormSheet(rootHost, theme, title, scheme.surface, scheme.textPrimary, scheme.accent)
        sheet.fitContent(true)

        val content = sheet.content()
        val bodyView = makeText(ctx, body, 14f, scheme.textSecondary)
        bodyView.setPadding(0, dp(ctx, 8f), 0, dp(ctx, 20f))
        content.addView(bodyView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val buttons = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelBtn = makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, ButtonStyle.SECONDARY) {
            sheet.dismiss()
        }
        val confirmBtn = makeButton(
            ctx,
            confirmLabel,
            scheme,
            theme,
            if (destructive) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
        ) {
            sheet.dismiss()
            onConfirm()
        }
        buttons.addView(cancelBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(ctx, 10f)
        })
        buttons.addView(confirmBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        sheet.show()
        return sheet
    }

    fun showInputPrompt(
        rootHost: FrameLayout,
        dark: Boolean,
        title: String,
        initial: String,
        hint: String? = null,
        supporting: String? = null,
        inputType: Int = android.text.InputType.TYPE_CLASS_TEXT,
        singleLine: Boolean = true,
        validate: (String) -> String? = { null },
        onSave: (String) -> Unit,
    ): InputPrompt {
        val ctx = rootHost.context
        val scheme = QingwanPalette.resolve(dark)
        val theme = MotionPresets.componentThemeFor(dark)
        val prompt = InputPrompt(rootHost, theme, title, scheme.surface, scheme.textPrimary, scheme.accent)
        val field = prompt.field()
        field.applyTheme(theme)
        field.palette(scheme.surfaceRaised, scheme.textPrimary, scheme.accent)
        val edit = prompt.input()
        edit.setText(initial)
        edit.setSelection(initial.length)
        if (!hint.isNullOrBlank()) edit.hint = hint
        edit.setHintTextColor(QingwanPalette.withAlpha(scheme.textSecondary, 0.72f))
        edit.inputType = inputType
        edit.isSingleLine = singleLine

        // 附加支持/错误提示在 EntryField 的父容器下方
        val errView = makeText(ctx, supporting.orEmpty(), 12f, scheme.textSecondary)
        errView.setPadding(dp(ctx, 4f), dp(ctx, 6f), dp(ctx, 4f), 0)
        errView.visibility = if (supporting.isNullOrBlank()) View.GONE else View.VISIBLE
        val parent = field.parent as? ViewGroup
        if (parent != null) {
            val idx = parent.indexOfChild(field)
            parent.addView(errView, idx + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        prompt.onConfirm { raw, _ ->
            val err = validate(raw)
            if (err != null) {
                errView.text = err
                errView.setTextColor(scheme.danger)
                errView.visibility = View.VISIBLE
                showNotice(rootHost, err, dark)
                return@onConfirm
            }
            onSave(raw)
        }
        prompt.show()
        return prompt
    }

    /** 呼吸小圆点（在线 / 连接中 / 断开状态） */
    class StatusDotView(ctx: Context) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var pulse: ValueAnimator? = null
        private var dotColor: Int = QingwanPalette.GOOD
        private var pulsing: Boolean = false

        fun setState(color: Int, pulsing: Boolean) {
            dotColor = color
            paint.color = color
            if (this.pulsing != pulsing) {
                this.pulsing = pulsing
                updatePulse()
            }
            invalidate()
        }

        private fun updatePulse() {
            pulse?.cancel()
            pulse = null
            alpha = 1f
            if (pulsing && isAttachedToWindow) {
                pulse = ValueAnimator.ofFloat(1f, 0.42f).apply {
                    duration = 850L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    addUpdateListener { alpha = it.animatedValue as Float }
                    start()
                }
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            updatePulse()
        }

        override fun onDetachedFromWindow() {
            pulse?.cancel()
            pulse = null
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            val r = minOf(width, height) * 0.5f
            canvas.drawCircle(width * 0.5f, height * 0.5f, r, paint)
        }
    }

    /** 极简 24×24 线框矢量图标 Drawable（零外部资源依赖） */
    class LineIcon(
        private val sizePx: Int,
        color: Int,
        private val strokeWidthRatio: Float = 1.8f,
        private val drawBlock: (Path) -> Unit,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }
        private val path = Path()
        private var alphaVal = 255

        override fun getIntrinsicWidth(): Int = sizePx
        override fun getIntrinsicHeight(): Int = sizePx

        override fun setTint(tintColor: Int) {
            paint.color = tintColor
            invalidateSelf()
        }

        override fun setAlpha(alpha: Int) {
            alphaVal = alpha
            paint.alpha = alpha
            invalidateSelf()
        }

        override fun getAlpha(): Int = alphaVal

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val s = minOf(b.width(), b.height()) / 24f
            path.reset()
            drawBlock(path)
            paint.strokeWidth = strokeWidthRatio * s
            canvas.save()
            canvas.translate(b.left + (b.width() - 24f * s) * 0.5f, b.top + (b.height() - 24f * s) * 0.5f)
            canvas.scale(s, s)
            canvas.drawPath(path, paint)
            canvas.restore()
        }
    }

    object Icons {
        private fun icon(ctx: Context, color: Int, dpSize: Float = 20f, build: (Path) -> Unit): Drawable =
            LineIcon(dp(ctx, dpSize), color, 1.85f, build)

        fun devices(ctx: Context, color: Int, dpSize: Float = 20f): Drawable = icon(ctx, color, dpSize) { p ->
            p.addRoundRect(RectF(3f, 5f, 17f, 15f), 1.8f, 1.8f, Path.Direction.CW)
            p.moveTo(2f, 18f); p.lineTo(14f, 18f)
            p.addRoundRect(RectF(15f, 9f, 21f, 19f), 1.5f, 1.5f, Path.Direction.CW)
        }

        fun shareScreen(ctx: Context, color: Int, dpSize: Float = 20f): Drawable = icon(ctx, color, dpSize) { p ->
            p.addRoundRect(RectF(3f, 4f, 21f, 16f), 2f, 2f, Path.Direction.CW)
            p.moveTo(8f, 20f); p.lineTo(16f, 20f)
            p.moveTo(12f, 16f); p.lineTo(12f, 20f)
            p.moveTo(12f, 13f); p.lineTo(12f, 7f)
            p.moveTo(9f, 10f); p.lineTo(12f, 7f); p.lineTo(15f, 10f)
        }

        fun settings(ctx: Context, color: Int, dpSize: Float = 20f): Drawable = icon(ctx, color, dpSize) { p ->
            p.addCircle(12f, 12f, 3.2f, Path.Direction.CW)
            p.addCircle(12f, 12f, 7.2f, Path.Direction.CW)
            p.moveTo(12f, 2.5f); p.lineTo(12f, 4.8f)
            p.moveTo(12f, 19.2f); p.lineTo(12f, 21.5f)
            p.moveTo(2.5f, 12f); p.lineTo(4.8f, 12f)
            p.moveTo(19.2f, 12f); p.lineTo(21.5f, 12f)
        }

        fun paste(ctx: Context, color: Int): Drawable = icon(ctx, color, 18f) { p ->
            p.addRoundRect(RectF(5f, 5f, 19f, 21f), 2f, 2f, Path.Direction.CW)
            p.addRoundRect(RectF(9f, 3f, 15f, 6.5f), 1f, 1f, Path.Direction.CW)
            p.moveTo(9f, 12f); p.lineTo(15f, 12f)
            p.moveTo(9f, 16f); p.lineTo(13f, 16f)
        }

        fun copy(ctx: Context, color: Int): Drawable = icon(ctx, color, 18f) { p ->
            p.addRoundRect(RectF(9f, 8f, 20f, 21f), 2f, 2f, Path.Direction.CW)
            p.moveTo(15f, 8f); p.lineTo(15f, 5f); p.lineTo(5f, 5f); p.lineTo(5f, 17f); p.lineTo(9f, 17f)
        }

        fun share(ctx: Context, color: Int): Drawable = icon(ctx, color, 18f) { p ->
            p.addCircle(18f, 5f, 2.5f, Path.Direction.CW)
            p.addCircle(6f, 12f, 2.5f, Path.Direction.CW)
            p.addCircle(18f, 19f, 2.5f, Path.Direction.CW)
            p.moveTo(8.3f, 10.7f); p.lineTo(15.7f, 6.3f)
            p.moveTo(8.3f, 13.3f); p.lineTo(15.7f, 17.7f)
        }

        fun refresh(ctx: Context, color: Int): Drawable = icon(ctx, color, 18f) { p ->
            p.addArc(RectF(5f, 5f, 19f, 19f), -45f, 285f)
            p.moveTo(16f, 4f); p.lineTo(19f, 7f); p.lineTo(15f, 8.5f)
        }

        fun moreVert(ctx: Context, color: Int): Drawable = icon(ctx, color, 20f) { p ->
            p.addCircle(12f, 6f, 1.1f, Path.Direction.CW)
            p.addCircle(12f, 12f, 1.1f, Path.Direction.CW)
            p.addCircle(12f, 18f, 1.1f, Path.Direction.CW)
        }

        fun eye(ctx: Context, color: Int): Drawable = icon(ctx, color, 18f) { p ->
            p.moveTo(2.5f, 12f)
            p.quadTo(12f, 4.5f, 21.5f, 12f)
            p.quadTo(12f, 19.5f, 2.5f, 12f)
            p.addCircle(12f, 12f, 2.8f, Path.Direction.CW)
        }

        fun edit(ctx: Context, color: Int): Drawable = icon(ctx, color, 18f) { p ->
            p.moveTo(4f, 20f); p.lineTo(8.5f, 19f); p.lineTo(19f, 8.5f); p.lineTo(15.5f, 5f); p.lineTo(5f, 15.5f); p.close()
        }

        fun trash(ctx: Context, color: Int): Drawable = icon(ctx, color, 18f) { p ->
            p.moveTo(4f, 7f); p.lineTo(20f, 7f)
            p.moveTo(9f, 4f); p.lineTo(15f, 4f)
            p.addRoundRect(RectF(6f, 7f, 18f, 20f), 1.5f, 1.5f, Path.Direction.CW)
            p.moveTo(10f, 11f); p.lineTo(10f, 16f)
            p.moveTo(14f, 11f); p.lineTo(14f, 16f)
        }

        fun check(ctx: Context, color: Int): Drawable = icon(ctx, color, 18f) { p ->
            p.moveTo(5f, 12.5f); p.lineTo(10f, 17.5f); p.lineTo(19.5f, 7f)
        }

        fun os(ctx: Context, os: String?, color: Int): Drawable = when (OsKind.of(os)) {
            OsKind.ANDROID, OsKind.IOS -> icon(ctx, color, 20f) { p ->
                p.addRoundRect(RectF(7f, 3f, 17f, 21f), 2f, 2f, Path.Direction.CW)
                p.moveTo(10.5f, 18f); p.lineTo(13.5f, 18f)
            }
            OsKind.LINUX -> icon(ctx, color, 20f) { p ->
                p.addRoundRect(RectF(3f, 5f, 21f, 19f), 2f, 2f, Path.Direction.CW)
                p.moveTo(7f, 10f); p.lineTo(10f, 12f); p.lineTo(7f, 14f)
                p.moveTo(12f, 14f); p.lineTo(16f, 14f)
            }
            else -> icon(ctx, color, 20f) { p ->
                p.addRoundRect(RectF(3f, 4.5f, 21f, 16f), 2f, 2f, Path.Direction.CW)
                p.moveTo(8f, 19.5f); p.lineTo(16f, 19.5f)
                p.moveTo(12f, 16f); p.lineTo(12f, 19.5f)
            }
        }
    }

    private data class Quad(val a: Int, val b: Int, val c: Int, val d: Int)

    private const val TAG_BUTTON_LABEL = "airhand_btn_label"
    private const val TAG_BUTTON_ICON = "airhand_btn_icon"
}
