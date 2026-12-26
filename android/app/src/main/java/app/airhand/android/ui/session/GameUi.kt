package app.airhand.android.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.data.GameBind
import app.airhand.android.data.GameControl
import app.airhand.android.data.GameKey
import app.airhand.android.data.GameLayout
import app.airhand.android.data.GameStick
import app.airhand.android.data.GameTemplate
import app.airhand.android.data.KeyMode
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.atelier.ConfirmSheet
import dev.spixed.atelier.InputPrompt
import dev.spixed.atelier.LensButton
import dev.spixed.atelier.Level
import dev.spixed.atelier.OptionRow
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * 屏幕快捷宏按键（原游戏按键）纯原生 Android View 界面：
 * - [GameManagerOverlay]：方案管理弹窗（开关、选择/新建/复制/重命名/删除方案、进入布局编辑、恢复操作提示）
 * - [GameEditOverlayView]：布局编辑器浮层（可拖动工具栏 + 侧边/底部属性编辑条 + 选键面板 + 放弃修改确认）
 * - [GameTipsOverlay]：首次使用说明卡片（复用 Settings.tipsSeen 的 [GAME_TIPS] 键）
 * 按钮本身由 GameLayer 画，触摸与吸附逻辑由 GameControls / LayoutEditor 处理。
 */

/** 看过游戏按键说明的标记键（存储在 `Settings.tipsSeen`） */
internal const val GAME_TIPS = "game"

private const val TAG_GAME_ICON = "airhand_game_icon"

private data class LayoutActionItem(
    val label: String,
    @DrawableRes val iconRes: Int,
    val destructive: Boolean,
    val action: () -> Unit,
)

private fun loadGameIcon(ctx: Context, @DrawableRes resId: Int, color: Int, dpSize: Float = 18f): Drawable {
    val d = checkNotNull(ContextCompat.getDrawable(ctx, resId)).mutate()
    val px = NativeUi.dp(ctx, dpSize)
    d.setBounds(0, 0, px, px)
    d.setTint(color)
    return d
}

private fun makeIconButton(
    ctx: Context,
    @DrawableRes iconRes: Int,
    contentDesc: String,
    scheme: QingwanPalette.Scheme,
    theme: dev.spixed.atelier.ComponentTheme,
    enabled: Boolean = true,
    sizeDp: Float = 40f,
    iconDp: Float = 20f,
    onClick: () -> Unit,
): LensButton {
    val btn = LensButton(ctx).apply {
        applyTheme(theme)
        setMotionTheme(MotionPresets.briskMotionTheme)
        corners(sizeDp / 2f)
        isClickable = true
        isFocusable = true
        contentDescription = contentDesc
        val icon = View(ctx).apply {
            tag = TAG_GAME_ICON
            background = loadGameIcon(ctx, iconRes, if (enabled) scheme.textPrimary else scheme.textSecondary, iconDp)
        }
        val px = NativeUi.dp(ctx, iconDp)
        addView(icon, FrameLayout.LayoutParams(px, px, Gravity.CENTER))
        colors(Color.TRANSPARENT, QingwanPalette.withAlpha(scheme.accent, if (scheme.dark) 0.18f else 0.12f), 0)
        stroke(0, 0f)
        disabledColors(Color.TRANSPARENT, QingwanPalette.withAlpha(scheme.textSecondary, 0.45f), 0)
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.42f
        setOnClickListener { if (isEnabled) onClick() }
    }
    val sz = NativeUi.dp(ctx, sizeDp)
    btn.layoutParams = LinearLayout.LayoutParams(sz, sz)
    return btn
}

private fun makeSwitchRow(
    ctx: Context,
    title: String,
    desc: String?,
    checked: Boolean,
    scheme: QingwanPalette.Scheme,
    theme: dev.spixed.atelier.ComponentTheme,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
): LinearLayout {
    val row = NativeUi.makeOptionRow(ctx, title, OptionRow.Kind.SWITCH, scheme, theme, checked = checked, onToggle = onChange)
    row.isEnabled = enabled
    return LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        alpha = if (enabled) 1f else 0.48f
        addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (!desc.isNullOrBlank()) {
            addView(
                NativeUi.makeText(ctx, desc, 11.5f, scheme.textSecondary).apply {
                    setPadding(NativeUi.dp(ctx, 4f), 0, NativeUi.dp(ctx, 8f), NativeUi.dp(ctx, 6f))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
    }
}

private fun makeValueRow(
    ctx: Context,
    title: String,
    value: String,
    scheme: QingwanPalette.Scheme,
    onClick: () -> Unit,
): LinearLayout {
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(ctx, 12f)
            setColor(Color.TRANSPARENT)
        }
        setOnClickListener { onClick() }
    }
    val textCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    textCol.addView(NativeUi.makeText(ctx, title, 11.5f, scheme.textSecondary, bold = true))
    textCol.addView(
        NativeUi.makeText(ctx, value, 14.5f, scheme.textPrimary, maxLines = 1).apply {
            setPadding(0, NativeUi.dp(ctx, 2f), 0, 0)
        },
    )
    row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    val editIcon = View(ctx).apply {
        background = loadGameIcon(ctx, R.drawable.ic_edit, scheme.textSecondary, 18f)
    }
    val sz = NativeUi.dp(ctx, 18f)
    row.addView(editIcon, LinearLayout.LayoutParams(sz, sz).apply { marginStart = NativeUi.dp(ctx, 8f) })
    return row
}

private fun makeFieldHeader(ctx: Context, label: String, trailing: String?, scheme: QingwanPalette.Scheme): LinearLayout {
    return LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 4f))
        addView(
            NativeUi.makeText(ctx, label, 12f, scheme.textSecondary, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        if (!trailing.isNullOrBlank()) {
            addView(NativeUi.makeText(ctx, trailing, 12f, scheme.accent, bold = true, mono = true))
        }
    }
}

/** 轻量单选指示圆环（零模糊，纯 Canvas 实色） */
private class RadioDotView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var checked = false
    private var ringColor = Color.GRAY
    private var dotColor = Color.BLUE

    fun update(selected: Boolean, ring: Int, accent: Int) {
        checked = selected
        ringColor = ring
        dotColor = accent
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val d = resources.displayMetrics.density
        val r = (minOf(width, height) * 0.5f - 2f * d).coerceAtLeast(1f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * d
        paint.color = if (checked) dotColor else ringColor
        canvas.drawCircle(cx, cy, r, paint)
        if (checked) {
            paint.style = Paint.Style.FILL
            paint.color = dotColor
            canvas.drawCircle(cx, cy, r * 0.52f, paint)
        }
    }
}

/** 轻量弹簧模态菜单/选择器弹窗（复用 MotionSpring，支持浅/深实色表面与滚动） */
private class ModalCardSheet(
    private val host: FrameLayout,
    private val dark: Boolean,
    private val maxWidthDp: Float = 440f,
    private val bottomSheet: Boolean = false,
) {
    private val ctx = host.context
    private val scheme = QingwanPalette.resolve(dark)
    private val theme = MotionPresets.componentThemeFor(dark)
    private var closing = false
    private var removed = false
    private val closedCallbacks = ArrayList<() -> Unit>()

    val overlay: FrameLayout = FrameLayout(ctx).apply {
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        setOnClickListener { dismiss() }
    }
    private val scrim = View(ctx).apply {
        setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (dark) 0.58f else 0.34f))
        alpha = 0f
    }
    val card: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            val r = NativeUi.dpf(ctx, 20f)
            cornerRadii = if (bottomSheet) {
                floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            } else {
                floatArrayOf(r, r, r, r, r, r, r, r)
            }
            setColor(scheme.surface)
            setStroke(NativeUi.dp(ctx, 1f).coerceAtLeast(1), scheme.border)
        }
        alpha = 0f
        if (bottomSheet) {
            translationY = NativeUi.dpf(ctx, 64f)
        } else {
            scaleX = 0.94f
            scaleY = 0.94f
            translationY = NativeUi.dpf(ctx, 16f)
        }
    }
    private val spring = MotionSpring(overlay, MotionPresets.EXPAND_SPEC, 0f) { v ->
        val p = v.coerceIn(0f, 1.04f)
        val c = p.coerceIn(0f, 1f)
        scrim.alpha = c
        card.alpha = c
        if (bottomSheet) {
            card.translationY = NativeUi.dpf(ctx, 64f) * (1f - p)
        } else {
            val s = 0.94f + 0.06f * p
            card.scaleX = s
            card.scaleY = s
            card.translationY = NativeUi.dpf(ctx, 16f) * (1f - p)
        }
        if (closing && p <= 0.01f) finishRemove()
    }

    init {
        overlay.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val screenW = ctx.resources.displayMetrics.widthPixels
        val lp = if (bottomSheet) {
            FrameLayout.LayoutParams(
                minOf(screenW, NativeUi.dp(ctx, maxWidthDp)),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            )
        } else {
            val w = minOf(NativeUi.dp(ctx, maxWidthDp), (screenW - NativeUi.dp(ctx, 40f)).coerceAtLeast(NativeUi.dp(ctx, 260f)))
            FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                val m = NativeUi.dp(ctx, 20f)
                setMargins(m, m, m, m)
            }
        }
        overlay.addView(card, lp)
    }

    fun show() {
        if (overlay.parent == null) {
            host.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        overlay.post { spring.animateTo(1f) }
    }

    fun dismiss() {
        if (closing || removed) return
        closing = true
        spring.animateTo(0f)
    }

    fun onClosed(cb: () -> Unit) {
        if (removed) cb() else closedCallbacks += cb
    }

    private fun finishRemove() {
        if (removed) return
        removed = true
        spring.stop()
        (overlay.parent as? ViewGroup)?.removeView(overlay)
        val cbs = closedCallbacks.toList()
        closedCallbacks.clear()
        cbs.forEach { it() }
    }
}

// ───────────────────────────── 快捷宏方案管理面板（原 GamePage） ─────────────────────────────

@SuppressLint("ViewConstructor")
internal class GameManagerOverlay(
    context: Context,
    private val code: String,
    dark: Boolean,
    private val onEdit: (GameLayout) -> Unit,
    private val onResetTips: () -> Unit,
    private val onClose: () -> Unit,
) : FrameLayout(context) {
    private val games = AirhandApp.instance.games
    private val str: (Int) -> String = { context.getString(it) }
    private var currentDark = dark
    private var scheme = QingwanPalette.resolve(dark)
    private var theme = MotionPresets.componentThemeFor(dark)
    private var closing = false

    private val scrim = View(context)
    private val card = LinearLayout(context)
    private val headerRow = LinearLayout(context)
    private val titleTv = TextView(context)
    private var closeBtn: LensButton? = null
    private val scrollView = ScrollView(context)
    private val bodyCol = LinearLayout(context)

    private var activeSheet: ModalCardSheet? = null
    private var activeConfirm: ConfirmSheet? = null
    private var activePrompt: InputPrompt? = null

    private val spring = MotionSpring(this, MotionPresets.EXPAND_SPEC, 0f) { v ->
        val p = v.coerceIn(0f, 1.04f)
        val c = p.coerceIn(0f, 1f)
        scrim.alpha = c
        card.alpha = c
        val s = 0.94f + 0.06f * p
        card.scaleX = s
        card.scaleY = s
        card.translationY = NativeUi.dpf(context, 18f) * (1f - p)
        if (closing && p <= 0.01f) {
            onClose()
        }
    }

    init {
        isClickable = true
        isFocusable = true
        scrim.setOnClickListener { dismiss() }
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        card.orientation = LinearLayout.VERTICAL
        card.isClickable = true
        card.isFocusable = true
        card.alpha = 0f
        card.scaleX = 0.94f
        card.scaleY = 0.94f

        headerRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(NativeUi.dp(context, 20f), NativeUi.dp(context, 14f), NativeUi.dp(context, 10f), NativeUi.dp(context, 8f))
        }
        titleTv.apply {
            text = context.getString(R.string.game_tips_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        headerRow.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(headerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        bodyCol.orientation = LinearLayout.VERTICAL
        bodyCol.setPadding(NativeUi.dp(context, 18f), 0, NativeUi.dp(context, 18f), NativeUi.dp(context, 16f))
        scrollView.isFillViewport = false
        scrollView.addView(bodyCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        card.addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        addView(card, buildCardLayoutParams())
        applyTheme(dark)
        post { spring.animateTo(1f) }
    }

    private fun buildCardLayoutParams(): LayoutParams {
        val dm = resources.displayMetrics
        val maxW = minOf(NativeUi.dp(context, 520f), (dm.widthPixels - NativeUi.dp(context, 36f)).coerceAtLeast(NativeUi.dp(context, 260f)))
        val maxH = (dm.heightPixels * 0.84f).roundToInt()
        return LayoutParams(maxW, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            val m = NativeUi.dp(context, 18f)
            setMargins(m, m, m, m)
        }.also {
            scrollView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            card.post {
                if (card.height > maxH) {
                    val hlp = card.layoutParams as LayoutParams
                    hlp.height = maxH
                    card.layoutParams = hlp
                    scrollView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                }
            }
        }
    }

    fun applySafeArea(left: Int, top: Int, right: Int, bottom: Int) {
        val dm = resources.displayMetrics
        val availW = (dm.widthPixels - left - right - NativeUi.dp(context, 36f)).coerceAtLeast(NativeUi.dp(context, 260f))
        val maxW = minOf(NativeUi.dp(context, 520f), availW)
        val availH = (dm.heightPixels - top - bottom - NativeUi.dp(context, 36f)).coerceAtLeast(NativeUi.dp(context, 220f))
        val lp = card.layoutParams as LayoutParams
        lp.width = maxW
        lp.height = LayoutParams.WRAP_CONTENT
        lp.setMargins(left + NativeUi.dp(context, 18f), top + NativeUi.dp(context, 18f), right + NativeUi.dp(context, 18f), bottom + NativeUi.dp(context, 18f))
        card.layoutParams = lp
        scrollView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        card.measure(
            MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(availH, MeasureSpec.AT_MOST),
        )
        if (card.measuredHeight >= availH) {
            lp.height = availH
            card.layoutParams = lp
            scrollView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
    }

    fun applyTheme(dark: Boolean) {
        currentDark = dark
        scheme = QingwanPalette.resolve(dark)
        theme = MotionPresets.componentThemeFor(dark)
        scrim.setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (dark) 0.62f else 0.36f))
        card.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 20f)
            setColor(scheme.surface)
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        titleTv.setTextColor(scheme.textPrimary)
        closeBtn?.let { headerRow.removeView(it) }
        closeBtn = makeIconButton(context, R.drawable.ic_close, context.getString(R.string.close), scheme, theme) {
            dismiss()
        }.also { headerRow.addView(it) }
        refresh()
    }

    fun refresh() {
        val ctx = context
        val data = games.flow.value
        val current = data.layoutFor(code)
        val on = data.isOn(code)
        bodyCol.removeAllViews()

        // 启用/停用开关
        val toggleRow = makeSwitchRow(
            ctx,
            ctx.getString(R.string.game_show),
            ctx.getString(R.string.game_show_desc),
            checked = on && current != null,
            scheme = scheme,
            theme = theme,
            enabled = current != null,
        ) { checked ->
            games.setDevice(code, on = checked, layout = current?.id)
            refresh()
        }
        bodyCol.addView(toggleRow)

        bodyCol.addView(
            NativeUi.makeDivider(ctx, scheme, 0f).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, NativeUi.dp(ctx, 1f).coerceAtLeast(1)).apply {
                    topMargin = NativeUi.dp(ctx, 6f)
                    bottomMargin = NativeUi.dp(ctx, 8f)
                }
            },
        )

        // 方案列表标题
        bodyCol.addView(
            NativeUi.makeText(ctx, ctx.getString(R.string.game_layouts), 12.5f, scheme.accent, bold = true).apply {
                setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 6f))
            },
        )

        if (data.layouts.isEmpty()) {
            bodyCol.addView(
                NativeUi.makeText(ctx, ctx.getString(R.string.game_no_layouts), 13.5f, scheme.textSecondary).apply {
                    setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 8f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 12f))
                },
            )
        } else {
            data.layouts.forEach { layout ->
                bodyCol.addView(buildLayoutRow(layout, selected = layout.id == current?.id))
            }
        }

        // 操作按钮行：新建、编辑、恢复操作提示
        val actions = NativeUi.ChipFlowLayout(ctx, 8f, 8f).apply {
            setPadding(0, NativeUi.dp(ctx, 12f), 0, NativeUi.dp(ctx, 2f))
        }
        actions.addView(
            NativeUi.makeButton(
                ctx,
                ctx.getString(R.string.game_new),
                scheme,
                theme,
                NativeUi.ButtonStyle.SECONDARY,
                icon = loadGameIcon(ctx, R.drawable.ic_add, scheme.textPrimary, 18f),
            ) { showTemplatePicker() },
        )
        val editBtn = NativeUi.makeButton(
            ctx,
            ctx.getString(R.string.game_edit),
            scheme,
            theme,
            NativeUi.ButtonStyle.PRIMARY,
            icon = loadGameIcon(ctx, R.drawable.ic_edit, if (current != null) scheme.onAccent else scheme.textSecondary, 18f),
        ) {
            current?.let { l ->
                dismissImmediate()
                onEdit(l)
            }
        }
        NativeUi.styleButton(editBtn, NativeUi.ButtonStyle.PRIMARY, scheme, theme, enabled = current != null)
        actions.addView(editBtn)
        actions.addView(
            NativeUi.makeButton(
                ctx,
                ctx.getString(R.string.game_reset_tips),
                scheme,
                theme,
                NativeUi.ButtonStyle.GHOST,
                icon = loadGameIcon(ctx, R.drawable.ic_help_circle, scheme.accent, 18f),
            ) {
                onResetTips()
                NativeUi.showNotice(this, ctx.getString(R.string.game_reset_tips), currentDark, NativeUi.dp(ctx, 24f))
            },
        )
        bodyCol.addView(actions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun buildLayoutRow(l: GameLayout, selected: Boolean): LinearLayout {
        val ctx = context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 8f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(ctx, 12f)
                setColor(if (selected) scheme.activeSurface else Color.TRANSPARENT)
                if (selected) setStroke(NativeUi.dp(ctx, 1f).coerceAtLeast(1), QingwanPalette.withAlpha(scheme.accent, 0.45f))
            }
            setOnClickListener {
                games.setDevice(code, on = true, layout = l.id)
                dismiss()
            }
        }
        val dot = RadioDotView(ctx).apply {
            update(selected, scheme.border, scheme.accent)
        }
        val dotSize = NativeUi.dp(ctx, 20f)
        row.addView(dot, LinearLayout.LayoutParams(dotSize, dotSize).apply { marginEnd = NativeUi.dp(ctx, 12f) })

        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(NativeUi.makeText(ctx, l.name, 14.5f, scheme.textPrimary, bold = selected, maxLines = 1))
        val summary = GameKeys.summary(l, str).ifEmpty { ctx.getString(R.string.game_empty_layout) }
        col.addView(NativeUi.makeText(ctx, summary, 11.5f, scheme.textSecondary, maxLines = 1))
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        row.addView(
            makeIconButton(ctx, R.drawable.ic_more_vert, ctx.getString(R.string.more), scheme, theme, sizeDp = 36f, iconDp = 18f) {
                showLayoutActions(l)
            },
        )
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = NativeUi.dp(ctx, 4f)
            })
        }
    }

    private fun showLayoutActions(l: GameLayout) {
        val ctx = context
        val sheet = ModalCardSheet(this, currentDark, maxWidthDp = 340f)
        activeSheet = sheet
        sheet.onClosed { if (activeSheet === sheet) activeSheet = null }

        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NativeUi.dp(ctx, 18f), NativeUi.dp(ctx, 16f), NativeUi.dp(ctx, 18f), NativeUi.dp(ctx, 16f))
        }
        content.addView(
            NativeUi.makeText(ctx, l.name, 16f, scheme.textPrimary, bold = true, maxLines = 1).apply {
                setPadding(NativeUi.dp(ctx, 4f), 0, NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f))
            },
        )
        val actions = listOf(
            LayoutActionItem(ctx.getString(R.string.game_rename), R.drawable.ic_edit, false) {
                sheet.dismiss()
                showRenameDialog(l)
            },
            LayoutActionItem(ctx.getString(R.string.game_duplicate), R.drawable.ic_copy, false) {
                sheet.dismiss()
                games.duplicate(l)
                refresh()
            },
            LayoutActionItem(ctx.getString(R.string.delete), R.drawable.ic_trash, true) {
                sheet.dismiss()
                showDeleteDialog(l)
            },
        )
        actions.forEach { (label, iconRes, destructive, action) ->
            val fg = if (destructive) scheme.danger else scheme.textPrimary
            val btn = NativeUi.makeButton(
                ctx,
                label,
                scheme,
                theme,
                if (destructive) NativeUi.ButtonStyle.DANGER else NativeUi.ButtonStyle.SECONDARY,
                icon = loadGameIcon(ctx, iconRes, fg, 18f),
                onClick = action,
            )
            content.addView(
                btn,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = NativeUi.dp(ctx, 8f)
                },
            )
        }
        content.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.GHOST) {
                sheet.dismiss()
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        sheet.card.addView(content)
        sheet.show()
    }

    private fun showRenameDialog(l: GameLayout) {
        val ctx = context
        val prompt = NativeUi.showInputPrompt(
            rootHost = this,
            dark = currentDark,
            title = ctx.getString(R.string.game_rename),
            initial = l.name,
            hint = ctx.getString(R.string.game_layout_name),
            validate = { if (it.isBlank()) ctx.getString(R.string.game_layout_name) else null },
            onSave = { next ->
                games.rename(l.id, next.trim())
                refresh()
            },
        )
        activePrompt = prompt
        prompt.onClosed { if (activePrompt === prompt) activePrompt = null }
    }

    private fun showDeleteDialog(l: GameLayout) {
        val ctx = context
        val confirm = NativeUi.showConfirmSheet(
            rootHost = this,
            dark = currentDark,
            title = ctx.getString(R.string.game_delete_title, l.name),
            body = ctx.getString(R.string.game_delete_text),
            confirmLabel = ctx.getString(R.string.delete),
            destructive = true,
            onConfirm = {
                games.delete(l.id)
                refresh()
            },
        )
        activeConfirm = confirm
        confirm.onClosed { if (activeConfirm === confirm) activeConfirm = null }
    }

    private fun showTemplatePicker() {
        val ctx = context
        val sheet = ModalCardSheet(this, currentDark, maxWidthDp = 420f)
        activeSheet = sheet
        sheet.onClosed { if (activeSheet === sheet) activeSheet = null }

        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NativeUi.dp(ctx, 20f), NativeUi.dp(ctx, 18f), NativeUi.dp(ctx, 20f), NativeUi.dp(ctx, 14f))
        }
        wrap.addView(
            NativeUi.makeText(ctx, ctx.getString(R.string.game_new_title), 16.5f, scheme.textPrimary, bold = true).apply {
                setPadding(0, 0, 0, NativeUi.dp(ctx, 10f))
            },
        )
        val scroll = ScrollView(ctx)
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        GameTemplate.entries.forEach { t ->
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(NativeUi.dp(ctx, 12f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 12f), NativeUi.dp(ctx, 10f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = NativeUi.dpf(ctx, 12f)
                    setColor(scheme.surfaceTrack)
                }
                addView(NativeUi.makeText(ctx, ctx.getString(t.title), 14.5f, scheme.textPrimary, bold = true))
                addView(
                    NativeUi.makeText(ctx, ctx.getString(t.desc), 12f, scheme.textSecondary).apply {
                        setPadding(0, NativeUi.dp(ctx, 2f), 0, 0)
                    },
                )
                setOnClickListener {
                    sheet.dismiss()
                    val created = games.create(t)
                    games.setDevice(code, on = true, layout = created.id)
                    dismissImmediate()
                    onEdit(created)
                }
            }
            list.addView(
                item,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = NativeUi.dp(ctx, 8f)
                },
            )
        }
        scroll.addView(list)
        val maxH = (resources.displayMetrics.heightPixels * 0.56f).roundToInt()
        wrap.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            weight = 1f
        })
        scroll.post {
            if (scroll.height > maxH) {
                val slp = scroll.layoutParams as LinearLayout.LayoutParams
                slp.height = maxH
                slp.weight = 0f
                scroll.layoutParams = slp
            }
        }
        wrap.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.GHOST) {
                sheet.dismiss()
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END
                topMargin = NativeUi.dp(ctx, 8f)
            },
        )
        sheet.card.addView(wrap)
        sheet.show()
    }

    fun handleBack(): Boolean {
        activePrompt?.let {
            it.dismiss()
            return true
        }
        activeConfirm?.let {
            it.dismiss()
            return true
        }
        activeSheet?.let {
            it.dismiss()
            return true
        }
        dismiss()
        return true
    }

    fun dismiss() {
        if (closing) return
        closing = true
        spring.animateTo(0f)
    }

    private fun dismissImmediate() {
        closing = true
        spring.stop()
        onClose()
    }
}

// ───────────────────────────── 布局编辑器浮层（原 GameEditOverlay） ─────────────────────────────

private sealed interface KeyPickRequest {
    data object Add : KeyPickRequest
    data class Replace(val id: Int, val binds: List<String>) : KeyPickRequest
}

@SuppressLint("ViewConstructor")
internal class GameEditOverlayView(
    context: Context,
    private val ed: LayoutEditor,
    dark: Boolean,
    private val onCancel: () -> Unit,
    private val onDone: () -> Unit,
) : FrameLayout(context) {
    private val str: (Int) -> String = { context.getString(it) }
    private var currentDark = dark
    private var scheme = QingwanPalette.resolve(dark)
    private var theme = MotionPresets.componentThemeFor(dark)

    private var safeLeft = 0
    private var safeTop = 0
    private var safeRight = 0
    private var safeBottom = 0

    // 工具栏拖拽偏移（相对默认顶部居中位置）
    private var toolbarOffsetX = 0f
    private var toolbarOffsetY = 0f
    private var toolbarDragStartX = 0f
    private var toolbarDragStartY = 0f
    private var toolbarOriginOffsetX = 0f
    private var toolbarOriginOffsetY = 0f

    // 侧边栏位置锁定在选中那一刻（拖过中线不跳边）
    private var lastSelectedId: Int? = null
    private var panelOnLeft = false

    private var activePickSheet: ModalCardSheet? = null
    private var activeConfirm: ConfirmSheet? = null
    private var activePrompt: InputPrompt? = null

    private val toolbarColumn = LinearLayout(context)
    private val toolbarCard = FrameLayout(context)
    private val toolbarScroll = HorizontalScrollView(context)
    private val toolbarRow = LinearLayout(context)
    private var undoBtn: LensButton? = null
    private var settingsBtn: LensButton? = null
    private val hintPill = TextView(context)

    private val sidePanelCard = LinearLayout(context)
    private val sidePanelScroll = ScrollView(context)
    private val sidePanelContent = LinearLayout(context)

    private val editorListener: () -> Unit = {
        post { refresh() }
    }

    init {
        isClickable = false
        isFocusable = false
        clipChildren = false
        clipToPadding = false

        // 顶部居中可拖动工具栏 + 下方提示胶囊
        toolbarColumn.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = false
            isFocusable = false
        }
        toolbarCard.isClickable = true
        toolbarCard.isFocusable = true
        toolbarScroll.isHorizontalScrollBarEnabled = false
        toolbarRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(NativeUi.dp(context, 4f), NativeUi.dp(context, 4f), NativeUi.dp(context, 6f), NativeUi.dp(context, 4f))
        }
        toolbarScroll.addView(toolbarRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        toolbarCard.addView(toolbarScroll, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        toolbarColumn.addView(toolbarCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        hintPill.apply {
            isClickable = false
            isFocusable = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.WHITE)
            setPadding(NativeUi.dp(context, 14f), NativeUi.dp(context, 6f), NativeUi.dp(context, 14f), NativeUi.dp(context, 6f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(context, 16f)
                setColor(0xA6000000.toInt())
            }
        }
        toolbarColumn.addView(
            hintPill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = NativeUi.dp(context, 8f)
            },
        )
        addView(toolbarColumn, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // 侧边 / 底部属性编辑面板
        sidePanelCard.apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            visibility = GONE
        }
        sidePanelContent.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NativeUi.dp(context, 16f), NativeUi.dp(context, 8f), NativeUi.dp(context, 14f), NativeUi.dp(context, 14f))
        }
        sidePanelScroll.addView(sidePanelContent, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        sidePanelCard.addView(sidePanelScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(sidePanelCard, LayoutParams(NativeUi.dp(context, 300f), LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.END))

        ed.onStateChanged = editorListener
        applyTheme(dark)
        refresh()
    }

    override fun onDetachedFromWindow() {
        if (ed.onStateChanged === editorListener) {
            ed.onStateChanged = null
        }
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        post {
            clampToolbarPosition()
            positionSidePanel()
        }
    }

    fun applySafeArea(left: Int, top: Int, right: Int, bottom: Int) {
        safeLeft = left
        safeTop = top
        safeRight = right
        safeBottom = bottom
        val tlp = toolbarColumn.layoutParams as LayoutParams
        tlp.topMargin = safeTop + NativeUi.dp(context, 8f)
        tlp.leftMargin = safeLeft + NativeUi.dp(context, 8f)
        tlp.rightMargin = safeRight + NativeUi.dp(context, 8f)
        toolbarColumn.layoutParams = tlp
        clampToolbarPosition()
        positionSidePanel()
    }

    fun applyTheme(dark: Boolean) {
        currentDark = dark
        scheme = QingwanPalette.resolve(dark)
        theme = MotionPresets.componentThemeFor(dark)
        toolbarCard.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 28f)
            setColor(QingwanPalette.withAlpha(scheme.surface, 0.96f))
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        sidePanelCard.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 20f)
            setColor(QingwanPalette.withAlpha(scheme.surface, 0.97f))
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        buildToolbar()
        refresh()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildToolbar() {
        val ctx = context
        toolbarRow.removeAllViews()

        // 拖拽把手
        val handle = FrameLayout(ctx).apply {
            contentDescription = ctx.getString(R.string.game_move_toolbar)
            val icon = View(ctx).apply {
                background = loadGameIcon(ctx, R.drawable.ic_drag_handle, scheme.textSecondary, 20f)
            }
            addView(icon, LayoutParams(NativeUi.dp(ctx, 20f), NativeUi.dp(ctx, 20f), Gravity.CENTER))
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        toolbarDragStartX = ev.rawX
                        toolbarDragStartY = ev.rawY
                        toolbarOriginOffsetX = toolbarOffsetX
                        toolbarOriginOffsetY = toolbarOffsetY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        toolbarOffsetX = toolbarOriginOffsetX + (ev.rawX - toolbarDragStartX)
                        toolbarOffsetY = toolbarOriginOffsetY + (ev.rawY - toolbarDragStartY)
                        clampToolbarPosition()
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        true
                    }
                    else -> false
                }
            }
        }
        toolbarRow.addView(handle, LinearLayout.LayoutParams(NativeUi.dp(ctx, 32f), NativeUi.dp(ctx, 42f)))

        val uBtn = makeIconButton(ctx, R.drawable.ic_undo, ctx.getString(R.string.undo), scheme, theme, enabled = ed.canUndo) {
            ed.undo()
        }
        undoBtn = uBtn
        toolbarRow.addView(uBtn)

        toolbarRow.addView(
            NativeUi.makeButton(
                ctx,
                ctx.getString(R.string.game_add),
                scheme,
                theme,
                NativeUi.ButtonStyle.GHOST,
                icon = loadGameIcon(ctx, R.drawable.ic_add, scheme.accent, 18f),
            ) { openKeyPicker(KeyPickRequest.Add) }.apply {
                minimumHeight = NativeUi.dp(ctx, 38f)
                setPadding(NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 6f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 6f))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = NativeUi.dp(ctx, 2f)
            },
        )

        val sBtn = NativeUi.makeButton(
            ctx,
            ctx.getString(R.string.game_layout_settings),
            scheme,
            theme,
            if (ed.settings) NativeUi.ButtonStyle.PRIMARY else NativeUi.ButtonStyle.GHOST,
            icon = loadGameIcon(ctx, R.drawable.ic_tune_media, if (ed.settings) scheme.onAccent else scheme.accent, 18f),
        ) {
            ed.selected = null
            ed.settings = !ed.settings
            refresh()
        }.apply {
            minimumHeight = NativeUi.dp(ctx, 38f)
            setPadding(NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 6f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 6f))
        }
        settingsBtn = sBtn
        toolbarRow.addView(
            sBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = NativeUi.dp(ctx, 2f)
            },
        )

        // 细分隔竖线
        toolbarRow.addView(
            View(ctx).apply { setBackgroundColor(scheme.border) },
            LinearLayout.LayoutParams(NativeUi.dp(ctx, 1f).coerceAtLeast(1), NativeUi.dp(ctx, 22f)).apply {
                marginStart = NativeUi.dp(ctx, 6f)
                marginEnd = NativeUi.dp(ctx, 6f)
            },
        )

        toolbarRow.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.GHOST) {
                requestCancel()
            }.apply {
                minimumHeight = NativeUi.dp(ctx, 38f)
                setPadding(NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 6f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 6f))
            },
        )

        toolbarRow.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.game_done), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
                onDone()
            }.apply {
                minimumHeight = NativeUi.dp(ctx, 38f)
                setPadding(NativeUi.dp(ctx, 16f), NativeUi.dp(ctx, 6f), NativeUi.dp(ctx, 16f), NativeUi.dp(ctx, 6f))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = NativeUi.dp(ctx, 4f)
            },
        )
    }

    private fun clampToolbarPosition() {
        val parentW = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val parentH = height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val cardW = toolbarColumn.width.takeIf { it > 0 } ?: toolbarColumn.measuredWidth
        val cardH = toolbarColumn.height.takeIf { it > 0 } ?: toolbarColumn.measuredHeight
        val maxX = ((parentW - safeLeft - safeRight - cardW) * 0.5f).coerceAtLeast(0f)
        val minY = -NativeUi.dpf(context, 4f)
        val maxY = (parentH - safeTop - safeBottom - cardH - NativeUi.dp(context, 16f)).toFloat().coerceAtLeast(minY)
        toolbarOffsetX = toolbarOffsetX.coerceIn(-maxX, maxX)
        toolbarOffsetY = toolbarOffsetY.coerceIn(minY, maxY)
        toolbarColumn.translationX = toolbarOffsetX
        toolbarColumn.translationY = toolbarOffsetY
    }

    private fun positionSidePanel() {
        val dm = resources.displayMetrics
        val availW = (width.takeIf { it > 0 } ?: dm.widthPixels) - safeLeft - safeRight
        val availH = (height.takeIf { it > 0 } ?: dm.heightPixels) - safeTop - safeBottom
        val narrowPortrait = availW < NativeUi.dp(context, 520f)
        val lp = sidePanelCard.layoutParams as LayoutParams
        if (narrowPortrait) {
            lp.width = (availW - NativeUi.dp(context, 20f)).coerceAtLeast(NativeUi.dp(context, 260f))
            lp.height = LayoutParams.WRAP_CONTENT
            lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            lp.setMargins(safeLeft + NativeUi.dp(context, 10f), safeTop + NativeUi.dp(context, 68f), safeRight + NativeUi.dp(context, 10f), safeBottom + NativeUi.dp(context, 10f))
            sidePanelCard.layoutParams = lp
            val maxH = (availH * 0.48f).roundToInt().coerceAtLeast(NativeUi.dp(context, 160f))
            sidePanelScroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            sidePanelCard.post {
                if (sidePanelCard.height > maxH) {
                    val slp = sidePanelScroll.layoutParams as LinearLayout.LayoutParams
                    slp.height = maxH
                    sidePanelScroll.layoutParams = slp
                }
            }
        } else {
            lp.width = NativeUi.dp(context, 300f)
            lp.height = LayoutParams.WRAP_CONTENT
            lp.gravity = Gravity.CENTER_VERTICAL or (if (panelOnLeft) Gravity.START else Gravity.END)
            lp.setMargins(safeLeft + NativeUi.dp(context, 10f), safeTop + NativeUi.dp(context, 64f), safeRight + NativeUi.dp(context, 10f), safeBottom + NativeUi.dp(context, 10f))
            sidePanelCard.layoutParams = lp
            val maxH = (availH - NativeUi.dp(context, 84f)).coerceAtLeast(NativeUi.dp(context, 160f))
            sidePanelScroll.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            sidePanelCard.post {
                if (sidePanelCard.height > maxH) {
                    val slp = sidePanelScroll.layoutParams as LinearLayout.LayoutParams
                    slp.height = maxH
                    sidePanelScroll.layoutParams = slp
                }
            }
        }
    }

    fun refresh() {
        undoBtn?.let { btn ->
            btn.isEnabled = ed.canUndo
            btn.alpha = if (ed.canUndo) 1f else 0.40f
            btn.findViewWithTag<View>(TAG_GAME_ICON)?.background?.mutate()?.setTint(
                if (ed.canUndo) scheme.textPrimary else scheme.textSecondary,
            )
        }
        settingsBtn?.let { btn ->
            NativeUi.styleButton(
                btn,
                if (ed.settings) NativeUi.ButtonStyle.PRIMARY else NativeUi.ButtonStyle.GHOST,
                scheme,
                theme,
                enabled = true,
            )
        }

        val sel = ed.selected?.let { ed.layout.control(it) }
        if (ed.selected != lastSelectedId) {
            lastSelectedId = ed.selected
            panelOnLeft = sel != null && sel.x > 0.5f
        }

        hintPill.text = context.getString(R.string.game_edit_hint, ed.layout.name)
        hintPill.visibility = if (sel == null && !ed.settings) VISIBLE else GONE

        when {
            sel != null -> {
                sidePanelCard.visibility = VISIBLE
                positionSidePanel()
                buildControlPanel(sel)
            }
            ed.settings -> {
                panelOnLeft = false
                sidePanelCard.visibility = VISIBLE
                positionSidePanel()
                buildLayoutPanel()
            }
            else -> {
                sidePanelCard.visibility = GONE
            }
        }
    }

    private fun buildPanelHeader(title: String, onClose: () -> Unit): LinearLayout {
        val ctx = context
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(NativeUi.dp(ctx, 4f), 0, 0, NativeUi.dp(ctx, 4f))
            addView(
                NativeUi.makeText(ctx, title, 15.5f, scheme.textPrimary, bold = true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(makeIconButton(ctx, R.drawable.ic_close, ctx.getString(R.string.close), scheme, theme, sizeDp = 36f, iconDp = 18f, onClick = onClose))
        }
    }

    private fun buildSlider(
        min: Float,
        max: Float,
        value: Float,
        onValueChanged: (Float) -> Unit,
    ): Level {
        val steps = 100
        val norm = ((value - min) / (max - min)).coerceIn(0f, 1f)
        return Level(context).apply {
            applyTheme(theme)
            palette(scheme.accent, scheme.surfaceTrack)
            deferToScroll(true)
            this.max = steps
            progress = (norm * steps).roundToInt()
            var sliding = false
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    if (!sliding) {
                        ed.snapshot()
                        sliding = true
                    }
                    val v = min + (max - min) * (progress / steps.toFloat())
                    onValueChanged(v)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    if (!sliding) {
                        ed.snapshot()
                        sliding = true
                    }
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    sliding = false
                }
            })
        }
    }

    private fun buildControlPanel(c: GameControl) {
        val ctx = context
        sidePanelContent.removeAllViews()
        sidePanelContent.addView(
            buildPanelHeader(ctx.getString(if (c is GameStick) R.string.game_stick else R.string.game_key)) {
                ed.selected = null
            },
        )
        when (c) {
            is GameKey -> {
                sidePanelContent.addView(makeFieldHeader(ctx, ctx.getString(R.string.game_sends), null, scheme))
                val bindRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val flow = NativeUi.ChipFlowLayout(ctx, 4f, 4f)
                c.binds.forEachIndexed { idx, token ->
                    if (idx > 0) {
                        flow.addView(NativeUi.makeText(ctx, "+", 13f, scheme.textSecondary, bold = true))
                    }
                    flow.addView(
                        NativeUi.makeChipButton(ctx, GameKeys.label(token, str), scheme, theme, selected = true) {
                            openKeyPicker(KeyPickRequest.Replace(c.id, c.binds))
                        },
                    )
                }
                bindRow.addView(flow, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                bindRow.addView(
                    NativeUi.makeButton(ctx, ctx.getString(R.string.game_change), scheme, theme, NativeUi.ButtonStyle.GHOST) {
                        openKeyPicker(KeyPickRequest.Replace(c.id, c.binds))
                    },
                )
                sidePanelContent.addView(bindRow)

                val autoLabel = ctx.getString(R.string.game_label_auto, GameKeys.label(c.binds, str))
                sidePanelContent.addView(
                    makeValueRow(ctx, ctx.getString(R.string.game_label), c.label.ifBlank { autoLabel }, scheme) {
                        showLabelDialog(c)
                    },
                )

                sidePanelContent.addView(makeFieldHeader(ctx, ctx.getString(R.string.game_mode), null, scheme))
                val modeFlow = NativeUi.ChipFlowLayout(ctx, 8f, 6f)
                modeFlow.addView(
                    NativeUi.makeChipButton(ctx, ctx.getString(R.string.game_mode_hold), scheme, theme, selected = c.mode == KeyMode.HOLD) {
                        ed.update(c.id) { (it as GameKey).copy(mode = KeyMode.HOLD) }
                    },
                )
                modeFlow.addView(
                    NativeUi.makeChipButton(ctx, ctx.getString(R.string.game_mode_toggle), scheme, theme, selected = c.mode == KeyMode.TOGGLE) {
                        ed.update(c.id) { (it as GameKey).copy(mode = KeyMode.TOGGLE) }
                    },
                )
                sidePanelContent.addView(modeFlow)

                sidePanelContent.addView(
                    makeSwitchRow(ctx, ctx.getString(R.string.game_look), ctx.getString(R.string.game_look_desc), c.look, scheme, theme) { v ->
                        ed.update(c.id) { (it as GameKey).copy(look = v) }
                    },
                )

                sidePanelContent.addView(makeFieldHeader(ctx, ctx.getString(R.string.game_size), "${c.size.roundToInt()}", scheme))
                sidePanelContent.addView(
                    buildSlider(GameKey.MIN, GameKey.MAX, c.size) { v ->
                        ed.update(c.id, record = false) { it.sized(v) }
                    },
                )
            }
            is GameStick -> {
                sidePanelContent.addView(makeFieldHeader(ctx, ctx.getString(R.string.game_stick_keys), null, scheme))
                val dirFlow = NativeUi.ChipFlowLayout(ctx, 8f, 6f)
                dirFlow.addView(
                    NativeUi.makeChipButton(ctx, "W A S D", scheme, theme, selected = c.keys == GameBind.WASD) {
                        ed.update(c.id) { (it as GameStick).copy(keys = GameBind.WASD) }
                    },
                )
                dirFlow.addView(
                    NativeUi.makeChipButton(ctx, "↑ ← ↓ →", scheme, theme, selected = c.keys == GameBind.ARROWS) {
                        ed.update(c.id) { (it as GameStick).copy(keys = GameBind.ARROWS) }
                    },
                )
                sidePanelContent.addView(dirFlow)

                sidePanelContent.addView(makeFieldHeader(ctx, ctx.getString(R.string.game_sprint), null, scheme))
                val sprintFlow = NativeUi.ChipFlowLayout(ctx, 6f, 6f)
                sprintFlow.addView(
                    NativeUi.makeChipButton(ctx, ctx.getString(R.string.game_sprint_none), scheme, theme, selected = c.sprint == null) {
                        ed.update(c.id) { (it as GameStick).copy(sprint = null) }
                    },
                )
                GameStick.SPRINT_KEYS.forEach { k ->
                    sprintFlow.addView(
                        NativeUi.makeChipButton(ctx, GameKeys.label(k, str), scheme, theme, selected = c.sprint == k) {
                            ed.update(c.id) { (it as GameStick).copy(sprint = k) }
                        },
                    )
                }
                sidePanelContent.addView(sprintFlow)

                sidePanelContent.addView(
                    makeSwitchRow(ctx, ctx.getString(R.string.game_floating), ctx.getString(R.string.game_floating_desc), c.floating, scheme, theme) { v ->
                        ed.update(c.id) { (it as GameStick).copy(floating = v) }
                    },
                )

                sidePanelContent.addView(makeFieldHeader(ctx, ctx.getString(R.string.game_size), "${c.size.roundToInt()}", scheme))
                sidePanelContent.addView(
                    buildSlider(GameStick.MIN, GameStick.MAX, c.size) { v ->
                        ed.update(c.id, record = false) { it.sized(v) }
                    },
                )
            }
        }

        // 底部复制 / 删除
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, NativeUi.dp(ctx, 10f), 0, 0)
        }
        footer.addView(
            NativeUi.makeButton(
                ctx,
                ctx.getString(R.string.game_duplicate),
                scheme,
                theme,
                NativeUi.ButtonStyle.GHOST,
                icon = loadGameIcon(ctx, R.drawable.ic_copy, scheme.accent, 16f),
            ) { ed.duplicate(c.id) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        footer.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        footer.addView(
            NativeUi.makeButton(
                ctx,
                ctx.getString(R.string.delete),
                scheme,
                theme,
                NativeUi.ButtonStyle.DANGER,
                icon = loadGameIcon(ctx, R.drawable.ic_trash, scheme.danger, 16f),
            ) { ed.delete(c.id) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        sidePanelContent.addView(footer)
    }

    private fun buildLayoutPanel() {
        val ctx = context
        val l = ed.layout
        sidePanelContent.removeAllViews()
        sidePanelContent.addView(
            buildPanelHeader(ctx.getString(R.string.game_layout_settings)) {
                ed.settings = false
            },
        )
        sidePanelContent.addView(
            makeValueRow(ctx, ctx.getString(R.string.game_layout_name), l.name, scheme) {
                showRenameLayoutDialog()
            },
        )

        val opacityTv = NativeUi.makeText(ctx, "${(l.opacity * 100).roundToInt()}%", 12f, scheme.accent, bold = true, mono = true)
        val opacityHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 4f))
            addView(NativeUi.makeText(ctx, ctx.getString(R.string.game_opacity), 12f, scheme.textSecondary, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(opacityTv)
        }
        sidePanelContent.addView(opacityHeader)
        sidePanelContent.addView(
            buildSlider(GameLayout.MIN_OPACITY, 1f, l.opacity) { v ->
                opacityTv.text = "${(v * 100).roundToInt()}%"
                ed.change(record = false) { it.copy(opacity = v) }
            },
        )

        val lookTv = NativeUi.makeText(ctx, "%.2f×".format(l.look), 12f, scheme.accent, bold = true, mono = true)
        val lookHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 4f))
            addView(NativeUi.makeText(ctx, ctx.getString(R.string.game_look_speed), 12f, scheme.textSecondary, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(lookTv)
        }
        sidePanelContent.addView(lookHeader)
        sidePanelContent.addView(
            buildSlider(0f, 1f, lookToSlider(l.look)) { p ->
                val v = sliderToLook(p)
                lookTv.text = "%.2f×".format(v)
                ed.change(record = false) { it.copy(look = v) }
            },
        )
        sidePanelContent.addView(
            NativeUi.makeText(ctx, ctx.getString(R.string.game_look_speed_desc), 11.5f, scheme.textSecondary).apply {
                setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 2f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 6f))
            },
        )
        sidePanelContent.addView(
            makeSwitchRow(ctx, ctx.getString(R.string.game_haptics), null, l.haptics, scheme, theme) { v ->
                ed.change { it.copy(haptics = v) }
            },
        )
    }

    private fun showLabelDialog(c: GameKey) {
        val ctx = context
        val prompt = NativeUi.showInputPrompt(
            rootHost = this,
            dark = currentDark,
            title = ctx.getString(R.string.game_label),
            initial = c.label,
            hint = GameKeys.label(c.binds, str),
            supporting = ctx.getString(R.string.game_label_hint, GameKey.MAX_LABEL),
            validate = {
                if (it.trim().length > GameKey.MAX_LABEL) ctx.getString(R.string.game_label_hint, GameKey.MAX_LABEL) else null
            },
            onSave = { next ->
                ed.update(c.id) { (it as GameKey).copy(label = next.trim()) }
            },
        )
        activePrompt = prompt
        prompt.onClosed { if (activePrompt === prompt) activePrompt = null }
    }

    private fun showRenameLayoutDialog() {
        val ctx = context
        val prompt = NativeUi.showInputPrompt(
            rootHost = this,
            dark = currentDark,
            title = ctx.getString(R.string.game_rename),
            initial = ed.layout.name,
            hint = ctx.getString(R.string.game_layout_name),
            validate = { if (it.isBlank()) ctx.getString(R.string.game_layout_name) else null },
            onSave = { next ->
                ed.change { it.copy(name = next.trim()) }
            },
        )
        activePrompt = prompt
        prompt.onClosed { if (activePrompt === prompt) activePrompt = null }
    }

    private fun openKeyPicker(req: KeyPickRequest) {
        val ctx = context
        val initial = when (req) {
            KeyPickRequest.Add -> emptyList()
            is KeyPickRequest.Replace -> req.binds
        }
        val allowStick = req is KeyPickRequest.Add
        var combo = initial.size > 1
        val chosen = ArrayList<String>().apply { if (initial.size > 1) addAll(initial) }

        val sheet = ModalCardSheet(this, currentDark, maxWidthDp = 640f, bottomSheet = true)
        activePickSheet = sheet
        sheet.onClosed { if (activePickSheet === sheet) activePickSheet = null }

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(NativeUi.dp(ctx, 18f), NativeUi.dp(ctx, 16f), NativeUi.dp(ctx, 18f), safeBottom + NativeUi.dp(ctx, 16f))
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            NativeUi.makeText(
                ctx,
                ctx.getString(if (allowStick) R.string.game_add_title else R.string.game_pick_title),
                16.5f,
                scheme.textPrimary,
                bold = true,
            ),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val bodyCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply { addView(bodyCol) }

        lateinit var rebuildBody: () -> Unit
        val comboChip = NativeUi.makeChipButton(ctx, ctx.getString(R.string.game_pick_combo), scheme, theme, selected = combo) {}
        comboChip.setOnClickListener {
            combo = !combo
            if (!combo) chosen.clear()
            NativeUi.styleChipButton(comboChip, combo, scheme, theme, enabled = true)
            rebuildBody()
        }
        header.addView(comboChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = NativeUi.dp(ctx, 6f)
        })
        header.addView(makeIconButton(ctx, R.drawable.ic_close, ctx.getString(R.string.close), scheme, theme, sizeDp = 36f, iconDp = 18f) {
            sheet.dismiss()
        })
        container.addView(header)

        val applyPick: (List<String>) -> Unit = { binds ->
            sheet.dismiss()
            when (req) {
                KeyPickRequest.Add -> ed.add { id -> GameKey(id, 0.5f, 0.5f, binds = binds) }
                is KeyPickRequest.Replace -> ed.update(req.id) { (it as? GameKey)?.copy(binds = binds) ?: it }
            }
        }
        val applyStick: (List<String>) -> Unit = { keys ->
            sheet.dismiss()
            ed.add { id -> GameStick(id, 0.5f, 0.5f, keys = keys) }
        }

        rebuildBody = {
            bodyCol.removeAllViews()
            if (combo) {
                bodyCol.addView(
                    NativeUi.makeText(ctx, ctx.getString(R.string.game_pick_combo_desc, GameBind.MAX_BINDS), 12f, scheme.textSecondary).apply {
                        setPadding(0, NativeUi.dp(ctx, 6f), 0, NativeUi.dp(ctx, 6f))
                    },
                )
                val previewRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, NativeUi.dp(ctx, 6f))
                }
                previewRow.addView(
                    NativeUi.makeText(
                        ctx,
                        if (chosen.isEmpty()) "—" else GameKeys.label(chosen, str),
                        17f,
                        scheme.textPrimary,
                        bold = true,
                        maxLines = 1,
                    ),
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                val clearBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.clear), scheme, theme, NativeUi.ButtonStyle.GHOST) {
                    chosen.clear()
                    rebuildBody()
                }
                NativeUi.styleButton(clearBtn, NativeUi.ButtonStyle.GHOST, scheme, theme, enabled = chosen.isNotEmpty())
                previewRow.addView(clearBtn)
                val okBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.game_pick_ok), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
                    if (chosen.isNotEmpty()) applyPick(chosen.toList())
                }
                NativeUi.styleButton(okBtn, NativeUi.ButtonStyle.PRIMARY, scheme, theme, enabled = chosen.isNotEmpty())
                previewRow.addView(okBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = NativeUi.dp(ctx, 6f)
                })
                bodyCol.addView(previewRow)
            }

            if (allowStick && !combo) {
                bodyCol.addView(makeGroupTitle(ctx, ctx.getString(R.string.game_stick)))
                val stickRow = NativeUi.ChipFlowLayout(ctx, 8f, 6f)
                stickRow.addView(NativeUi.makeChipButton(ctx, "${ctx.getString(R.string.game_stick)} · WASD", scheme, theme) { applyStick(GameBind.WASD) })
                stickRow.addView(NativeUi.makeChipButton(ctx, "${ctx.getString(R.string.game_stick)} · ↑←↓→", scheme, theme) { applyStick(GameBind.ARROWS) })
                bodyCol.addView(stickRow)
            }

            GameKeys.groups.forEach { g ->
                bodyCol.addView(makeGroupTitle(ctx, ctx.getString(g.title)))
                val flow = NativeUi.ChipFlowLayout(ctx, 6f, 6f)
                g.tokens.forEach { token ->
                    val idx = chosen.indexOf(token)
                    val selected = if (combo) idx >= 0 else initial == listOf(token)
                    val label = if (combo && idx >= 0) "${idx + 1} · ${GameKeys.label(token, str)}" else GameKeys.label(token, str)
                    flow.addView(
                        NativeUi.makeChipButton(ctx, label, scheme, theme, selected = selected) {
                            when {
                                !combo -> applyPick(listOf(token))
                                idx >= 0 -> {
                                    chosen.removeAt(idx)
                                    rebuildBody()
                                }
                                chosen.size < GameBind.MAX_BINDS -> {
                                    chosen += token
                                    rebuildBody()
                                }
                            }
                        },
                    )
                }
                bodyCol.addView(flow)
            }
        }
        rebuildBody()

        val maxH = (resources.displayMetrics.heightPixels * 0.72f).roundToInt()
        container.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH))
        sheet.card.addView(container)
        sheet.show()
    }

    private fun makeGroupTitle(ctx: Context, title: String): TextView =
        NativeUi.makeText(ctx, title, 12.5f, scheme.accent, bold = true).apply {
            setPadding(NativeUi.dp(ctx, 2f), NativeUi.dp(ctx, 14f), 0, NativeUi.dp(ctx, 6f))
        }

    private fun requestCancel() {
        if (!ed.dirty) {
            onCancel()
            return
        }
        val confirm = NativeUi.showConfirmSheet(
            rootHost = this,
            dark = currentDark,
            title = context.getString(R.string.game_discard_title),
            body = context.getString(R.string.game_discard_text),
            confirmLabel = context.getString(R.string.game_discard),
            destructive = true,
            onConfirm = onCancel,
        )
        activeConfirm = confirm
        confirm.onClosed { if (activeConfirm === confirm) activeConfirm = null }
    }

    fun handleBack(): Boolean {
        activePrompt?.let {
            it.dismiss()
            return true
        }
        activeConfirm?.let {
            it.dismiss()
            return true
        }
        activePickSheet?.let {
            it.dismiss()
            return true
        }
        requestCancel()
        return true
    }

    companion object {
        /** 转视角灵敏度的滑块按对数走：0.25× … 1× … 4×，1× 在正中间 */
        private fun lookToSlider(v: Float): Float =
            ln(v / GameLayout.MIN_LOOK) / ln(GameLayout.MAX_LOOK / GameLayout.MIN_LOOK)

        private fun sliderToLook(p: Float): Float {
            val v = GameLayout.MIN_LOOK * (GameLayout.MAX_LOOK / GameLayout.MIN_LOOK).pow(p)
            return (v * 20).roundToInt() / 20f
        }
    }
}

// ───────────────────────────── 首次宏按键使用说明卡片（原 GameTips） ─────────────────────────────

@SuppressLint("ViewConstructor")
internal class GameTipsOverlay(
    context: Context,
    dark: Boolean = true,
    onDone: () -> Unit,
) : FrameLayout(context) {
    private var scheme = QingwanPalette.resolve(dark)
    private var theme = MotionPresets.componentThemeFor(dark)
    private val card = LinearLayout(context)
    private val titleTv: TextView
    private val primaryLabels = ArrayList<TextView>()
    private val secondaryLabels = ArrayList<TextView>()
    private val footerTv: TextView
    private val okBtn: LensButton

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener { onDone() }

        card.apply {
            orientation = LinearLayout.VERTICAL
            val padH = NativeUi.dp(context, 22f)
            val padV = NativeUi.dp(context, 20f)
            setPadding(padH, padV, padH, padV)
            isClickable = true
        }

        val scroll = ScrollView(context)
        val inner = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        titleTv = NativeUi.makeText(context, context.getString(R.string.game_tips_title), 16.5f, scheme.textPrimary, bold = true)
        inner.addView(titleTv)

        val rows = listOf(
            R.string.game_tip_hold to R.string.game_tip_hold_desc,
            R.string.game_tip_stick to R.string.game_tip_stick_desc,
            R.string.game_tip_look to R.string.game_tip_look_desc,
            R.string.game_tip_aim to R.string.game_tip_aim_desc,
        )
        val listWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, NativeUi.dp(context, 10f), 0, NativeUi.dp(context, 8f))
        }
        rows.forEach { (g, a) ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, NativeUi.dp(context, 5f), 0, NativeUi.dp(context, 5f))
            }
            val pTv = NativeUi.makeText(context, context.getString(g), 13f, scheme.textPrimary, bold = true)
            val sTv = NativeUi.makeText(context, context.getString(a), 13f, scheme.textSecondary)
            primaryLabels += pTv
            secondaryLabels += sTv
            row.addView(pTv, LinearLayout.LayoutParams(NativeUi.dp(context, 128f), ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(sTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            listWrap.addView(row)
        }
        inner.addView(listWrap)

        footerTv = NativeUi.makeText(context, context.getString(R.string.game_tip_edit), 12f, scheme.textSecondary).apply {
            setPadding(0, NativeUi.dp(context, 4f), 0, NativeUi.dp(context, 14f))
        }
        inner.addView(footerTv)

        okBtn = NativeUi.makeButton(context, context.getString(R.string.got_it), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
            onDone()
        }
        inner.addView(okBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.END
        })

        scroll.addView(inner)
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val maxW = minOf(
            NativeUi.dp(context, 480f),
            (resources.displayMetrics.widthPixels - NativeUi.dp(context, 48f)).coerceAtLeast(NativeUi.dp(context, 260f)),
        )
        addView(card, LayoutParams(maxW, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            val m = NativeUi.dp(context, 24f)
            setMargins(m, m, m, m)
        })
        applyTheme(dark)
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        theme = MotionPresets.componentThemeFor(dark)
        setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (dark) 0.68f else 0.36f))
        card.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 20f)
            setColor(scheme.surface)
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        titleTv.setTextColor(scheme.textPrimary)
        primaryLabels.forEach { it.setTextColor(scheme.textPrimary) }
        secondaryLabels.forEach { it.setTextColor(scheme.textSecondary) }
        footerTv.setTextColor(scheme.textSecondary)
        NativeUi.styleButton(okBtn, NativeUi.ButtonStyle.PRIMARY, scheme, theme)
    }
}
