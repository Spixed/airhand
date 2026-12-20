package app.airhand.android.ui.phone

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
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

/** 原生 View 共享工具：度量、色板应用、控件构建、Vector Drawable 图标与浮层封装。 */
internal object NativeUi {
    /** 卡片内选项标题与说明文字的统一左对齐基线（与 `ComponentTheme.Key.OPTION_PADDING` 一致）。 */
    const val OPTION_START_DP = 4f
    const val OPTION_TITLE_SP = 15f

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
        attachDragElevation(btn)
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
        disabledAlpha: Float = 0.45f,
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
            // Pane.colors() 会执行 normal | Color.BLACK，禁止传 0x00000000 避免出现黑块
            ButtonStyle.GHOST -> Quad(
                scheme.surface,
                QingwanPalette.mix(scheme.surface, scheme.accent, if (scheme.dark) 0.16f else 0.10f),
                0,
                scheme.accent,
            )
        }
        btn.colors(bg, active, border)
        btn.alpha = if (enabled) 1f else disabledAlpha
        btn.findViewWithTag<TextView>(TAG_BUTTON_LABEL)?.setTextColor(fg)
        btn.findViewWithTag<View>(TAG_BUTTON_ICON)?.background?.mutate()?.setTint(fg)
    }

    fun setButtonLabel(btn: LensButton, text: String) {
        btn.findViewWithTag<TextView>(TAG_BUTTON_LABEL)?.text = text
    }

    /** 弹性流式胶囊按钮（圆角 12dp、高度 36dp、水平内边距 14dp、13sp 半粗体） */
    fun makeChipButton(
        ctx: Context,
        label: String,
        scheme: QingwanPalette.Scheme,
        theme: ComponentTheme,
        selected: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ): LensButton {
        val btn = LensButton(ctx)
        btn.applyTheme(theme)
        btn.setMotionTheme(MotionPresets.briskMotionTheme)
        btn.corners(12f)
        btn.isClickable = true
        btn.isFocusable = true
        btn.minimumHeight = dp(ctx, 36f)
        val hp = dp(ctx, 14f)
        btn.setPadding(hp, dp(ctx, 7f), hp, dp(ctx, 7f))
        val tv = TextView(ctx).apply {
            text = label
            tag = TAG_BUTTON_LABEL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }
        btn.addView(tv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        attachDragElevation(btn)
        styleChipButton(btn, selected, scheme, theme, enabled)
        btn.setOnClickListener { if (btn.isEnabled) onClick() }
        return btn
    }

    fun styleChipButton(
        btn: LensButton,
        selected: Boolean,
        scheme: QingwanPalette.Scheme,
        theme: ComponentTheme,
        enabled: Boolean = btn.isEnabled,
    ) {
        btn.isEnabled = enabled
        btn.applyTheme(theme)
        val bg = if (selected) scheme.accent else scheme.surfaceTrack
        val pressed = if (selected) {
            QingwanPalette.mix(scheme.accent, scheme.textPrimary, 0.12f)
        } else {
            QingwanPalette.mix(scheme.surfaceTrack, scheme.accent, 0.14f)
        }
        val fg = if (selected) scheme.onAccent else scheme.textPrimary
        btn.colors(bg, pressed, 0)
        btn.alpha = if (enabled) 1f else 0.42f
        btn.findViewWithTag<TextView>(TAG_BUTTON_LABEL)?.setTextColor(fg)
    }

    /** 按「晴湾」配色为 `OptionRow` 启用分组卡片背景 */
    fun styleOptionCard(row: OptionRow, scheme: QingwanPalette.Scheme, theme: ComponentTheme) {
        val normal = scheme.surfaceTrack
        val selected = QingwanPalette.mix(scheme.surface, scheme.accent, if (scheme.dark) 0.22f else 0.14f)
        val pressed = QingwanPalette.mix(normal, scheme.accent, if (scheme.dark) 0.24f else 0.16f)
        row.applyTheme(theme)
        row.palette(scheme.textPrimary, scheme.accent)
        row.card(normal, selected, pressed, 14f)
    }

    /** 为 `FormSheet` 后续添加的选项开启「晴湾」卡片背景样式 */
    fun applyOptionCardToSheet(sheet: FormSheet, scheme: QingwanPalette.Scheme, theme: ComponentTheme) {
        sheet.optionCards(true)
    }

    /** 轻量自动换行流式布局（横/纵向间距默认 8dp，`clipChildren = false` 保留弹簧溢出） */
    class ChipFlowLayout(
        context: Context,
        private val hGapDp: Float = 8f,
        private val vGapDp: Float = 8f,
    ) : ViewGroup(context) {
        private val hGap = dp(context, hGapDp)
        private val vGap = dp(context, vGapDp)

        init {
            clipChildren = false
            clipToPadding = false
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxW = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                Int.MAX_VALUE
            } else {
                MeasureSpec.getSize(widthMeasureSpec)
            }
            val availW = (maxW - paddingLeft - paddingRight).coerceAtLeast(0)
            var x = 0
            var y = 0
            var rowH = 0
            var maxLineW = 0

            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == View.GONE) continue
                measureChild(child, widthMeasureSpec, heightMeasureSpec)
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                if (x > 0 && x + cw > availW) {
                    maxLineW = maxOf(maxLineW, x - hGap)
                    x = 0
                    y += rowH + vGap
                    rowH = 0
                }
                x += cw + hGap
                rowH = maxOf(rowH, ch)
            }
            if (x > 0) maxLineW = maxOf(maxLineW, x - hGap)
            val totalW = resolveSize(maxLineW + paddingLeft + paddingRight, widthMeasureSpec)
            val totalH = resolveSize(y + rowH + paddingTop + paddingBottom, heightMeasureSpec)
            setMeasuredDimension(totalW, totalH)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val availW = (r - l - paddingLeft - paddingRight).coerceAtLeast(0)
            var x = paddingLeft
            var y = paddingTop
            var rowH = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == View.GONE) continue
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                if (x > paddingLeft && x - paddingLeft + cw > availW) {
                    x = paddingLeft
                    y += rowH + vGap
                    rowH = 0
                }
                child.layout(x, y, x + cw, y + ch)
                x += cw + hGap
                rowH = maxOf(rowH, ch)
            }
        }
    }

    /** 主导航栏专用（对照 `AtelierUi.navigationDefaults(Ink.BAY)`）：底色 surface，选中浅雾蓝胶囊。 */
    fun styleNavRail(rail: ChoiceRail, scheme: QingwanPalette.Scheme, theme: ComponentTheme) {
        rail.applyTheme(theme)
        rail.setMotionTheme(MotionPresets.briskMotionTheme)
        val capsule = QingwanPalette.mix(scheme.surface, scheme.accent, if (scheme.dark) 0.20f else 0.14f)
        val raised = QingwanPalette.mix(scheme.surface, scheme.accent, if (scheme.dark) 0.34f else 0.30f)
        rail.colors(scheme.surface, scheme.surface, scheme.border)
        rail.palette(scheme.textSecondary, scheme.accent, capsule, raised)
    }

    /** 卡片内分段选择器专用（对照 `AtelierUi.styleChoices`）：无外边框灰蓝轨道，实色海湾蓝选中胶囊。 */
    fun styleSegmentedRail(rail: ChoiceRail, scheme: QingwanPalette.Scheme, theme: ComponentTheme) {
        rail.applyTheme(theme)
        rail.setMotionTheme(MotionPresets.briskMotionTheme)
        val raised = QingwanPalette.mix(scheme.accent, scheme.textPrimary, 0.12f)
        rail.colors(scheme.surfaceTrack, scheme.surfaceTrack, 0)
        rail.palette(scheme.textPrimary, scheme.onAccent, scheme.accent, raised)
    }

    fun makeSectionHeader(ctx: Context, title: String, scheme: QingwanPalette.Scheme): TextView =
        TextView(ctx).apply {
            text = title
            setTextColor(scheme.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(ctx, 20f), dp(ctx, 20f), dp(ctx, 20f), dp(ctx, 8f))
        }

    fun makeDivider(ctx: Context, scheme: QingwanPalette.Scheme, startInsetDp: Float = OPTION_START_DP): View =
        View(ctx).apply {
            setBackgroundColor(scheme.border)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1f).coerceAtLeast(1)).apply {
                marginStart = dp(ctx, startInsetDp)
                marginEnd = dp(ctx, OPTION_START_DP)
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
        private var pulsing: Boolean = false

        fun setState(color: Int, pulsing: Boolean) {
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

    /** 标准 24×24dp Vector Drawable XML 图标加载器 */
    object Icons {
        private fun load(ctx: Context, @DrawableRes resId: Int, tint: Int? = null, dpSize: Float = 20f): Drawable {
            val d = checkNotNull(ContextCompat.getDrawable(ctx, resId)).mutate()
            val px = dp(ctx, dpSize)
            d.setBounds(0, 0, px, px)
            if (tint != null) d.setTint(tint)
            return d
        }

        fun devices(ctx: Context, tint: Int? = null, dpSize: Float = 20f): Drawable =
            load(ctx, R.drawable.ic_nav_devices, tint, dpSize)

        fun shareScreen(ctx: Context, tint: Int? = null, dpSize: Float = 20f): Drawable =
            load(ctx, R.drawable.ic_nav_share_screen, tint, dpSize)

        fun settings(ctx: Context, tint: Int? = null, dpSize: Float = 20f): Drawable =
            load(ctx, R.drawable.ic_nav_settings, tint, dpSize)

        fun paste(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_paste, color, 18f)
        fun copy(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_copy, color, 18f)
        fun share(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_share, color, 18f)
        fun refresh(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_refresh, color, 18f)
        fun moreVert(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_more_vert, color, 20f)
        fun eye(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_eye, color, 18f)
        fun edit(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_edit, color, 18f)
        fun trash(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_trash, color, 18f)
        fun check(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_check, color, 18f)
        fun chevronDown(ctx: Context, color: Int): Drawable = load(ctx, R.drawable.ic_chevron_down, color, 18f)

        fun os(ctx: Context, os: String?, color: Int): Drawable = when (OsKind.of(os)) {
            OsKind.ANDROID, OsKind.IOS -> load(ctx, R.drawable.ic_os_mobile, color, 20f)
            OsKind.LINUX -> load(ctx, R.drawable.ic_os_linux, color, 20f)
            else -> load(ctx, R.drawable.ic_os_desktop, color, 20f)
        }
    }

    private val pendingElevResets = java.util.WeakHashMap<View, Runnable>()

    /**
     * 按下/拖拽 `LensButton` 时临时抬高自身与直接行容器的 `translationZ`，防止被同级或下一行兄弟遮挡；
     * 松手/取消后延迟 220ms（待弹簧归位）再复位，期间再次按下会取消旧的归零回调。
     * 回调始终返回 `false`，不拦截 `LensButton` 自身触摸逻辑。
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun attachDragElevation(btn: LensButton) {
        val elevPx = dpf(btn.context, 12f)
        btn.setOnTouchListener { v, event ->
            val rowParent = (v.parent as? LinearLayout)?.takeIf { it.orientation == LinearLayout.HORIZONTAL }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pendingElevResets.remove(v)?.let { v.removeCallbacks(it) }
                    v.translationZ = elevPx
                    rowParent?.let { row ->
                        pendingElevResets.remove(row)?.let { row.removeCallbacks(it) }
                        row.translationZ = elevPx
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pendingElevResets.remove(v)?.let { v.removeCallbacks(it) }
                    val resetBtn = Runnable {
                        v.translationZ = 0f
                        pendingElevResets.remove(v)
                    }
                    pendingElevResets[v] = resetBtn
                    v.postDelayed(resetBtn, 220L)
                    rowParent?.let { row ->
                        pendingElevResets.remove(row)?.let { row.removeCallbacks(it) }
                        val resetRow = Runnable {
                            row.translationZ = 0f
                            pendingElevResets.remove(row)
                        }
                        pendingElevResets[row] = resetRow
                        row.postDelayed(resetRow, 220L)
                    }
                }
            }
            false
        }
    }

    private data class Quad(val a: Int, val b: Int, val c: Int, val d: Int)

    private const val TAG_BUTTON_LABEL = "airhand_btn_label"
    private const val TAG_BUTTON_ICON = "airhand_btn_icon"
}
