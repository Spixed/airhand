package app.airhand.android.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import app.airhand.android.R
import app.airhand.android.core.OsKind
import app.airhand.android.core.ShortcutItem
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.atelier.SwipePager
import kotlin.math.roundToInt

/**
 * 纯原生手机 / 平板键盘面板（零模糊、纯实色/可选 80% alpha 轻透、`dev.spixed.atelier.SwipePager` 跟手翻页）。
 *
 * - IME 模式：紧贴系统软键盘上方显示横向可滚动悬浮快捷修饰键条 + 右侧固定 PC 键盘 / 收起按钮；
 * - PC 键盘模式：
 *   - 可用宽度 >= 680dp 且可用高度 >= 480dp 时自动切换为**单页 6 行标准 ANSI/75% 物理键盘**（隐藏翻页钮）；
 *   - 窄屏手机保持 **2 页水平跟手滑动**（由 `SwipePager` 驱动，零淡出、边界阻尼、松手不跳回起点）；
 *   - 顶栏提供轻透模式切换图标钮（默认 100% 实色，开启后约 80% alpha 纯色，零模糊）；
 *   - 全程阻断按键缝隙触摸透传底层远控画布。
 */
@SuppressLint("ViewConstructor")
internal class NativeKeyboardView(
    context: Context,
    private val kb: KeyboardController,
    private val onModeChange: (KeyboardPanelMode) -> Unit,
    private val onClose: () -> Unit,
    private val onInsetHeightChanged: (Int) -> Unit,
    private val onToggleTranslucent: (Boolean) -> Unit = {},
) : LinearLayout(context) {

    private var scheme = QingwanPalette.Dark
    private var theme = MotionPresets.darkComponentTheme
    private val handler = Handler(Looper.getMainLooper())

    private val composingPill = TextView(context)
    private val barContainer = LinearLayout(context)
    private val imeStripContainer = LinearLayout(context)
    private val imeStripScroll = HorizontalScrollView(context)
    private val imeStripRow = LinearLayout(context)
    private val imeFixedDivider = View(context)
    private val imePcBtn = FrameLayout(context)
    private val imePcIcon = View(context)
    private val imeHideBtn = FrameLayout(context)
    private val imeHideIcon = View(context)
    private val pcContainer = LinearLayout(context)
    private val pcShortcutsScroll = HorizontalScrollView(context)
    private val pcShortcutsRow = LinearLayout(context)
    private val pcModRow = LinearLayout(context)
    private val pcKeysHost = SwipePager(context)
    private val pcPage0 = LinearLayout(context)
    private val pcPage1 = LinearLayout(context)
    private val pcHeaderImeBtn = TextView(context)
    private val pcHeaderPageBtn = TextView(context)
    private val pcHeaderAlphaBtn = FrameLayout(context)
    private val pcHeaderAlphaIcon = View(context)
    private val pcHeaderCloseBtn = TextView(context)

    private val modButtons = HashMap<KeyboardController.Mod, TextView>()
    private val pcModButtons = HashMap<KeyboardController.Mod, TextView>()
    private val pcGridModButtons = ArrayList<Pair<View, KeyboardController.Mod>>()
    private val pcKeyViews = ArrayList<Pair<TextView, KeyDef>>()
    private var comboModeBtn: TextView? = null

    private var mode: KeyboardPanelMode = KeyboardPanelMode.CLOSED
    private var os: OsKind = OsKind.WINDOWS
    private var landscape = false
    private var fullKeyboard = false
    private var translucent = false
    private var shortcuts: List<ShortcutItem> = ShortcutItem.DEFAULTS
    private var imeBottomPx = 0
    private var navBottomPx = 0
    private var pcPage = 0
    private var comboMode = false
    private val comboMods = LinkedHashSet<KeyboardController.Mod>()

    init {
        orientation = VERTICAL
        gravity = Gravity.BOTTOM
        visibility = GONE

        // 组字中预览胶囊（拼音等）
        composingPill.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(NativeUi.dp(context, 14f), NativeUi.dp(context, 6f), NativeUi.dp(context, 14f), NativeUi.dp(context, 6f))
            visibility = GONE
        }
        addView(composingPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = NativeUi.dp(context, 6f)
        })

        barContainer.apply {
            orientation = VERTICAL
            isClickable = true
        }

        // 1. IME 模式悬浮快捷修饰键条：左侧可滚动修饰键+快捷芯片，右侧固定 PC 键盘 / 收起 图标按钮
        imeStripContainer.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        imeStripScroll.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            setPadding(NativeUi.dp(context, 6f), NativeUi.dp(context, 5f), NativeUi.dp(context, 4f), NativeUi.dp(context, 5f))
            clipToPadding = false
        }
        imeStripRow.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        imeStripScroll.addView(imeStripRow, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        imeStripContainer.addView(imeStripScroll, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        imeStripContainer.addView(imeFixedDivider, LayoutParams(NativeUi.dp(context, 1f).coerceAtLeast(1), NativeUi.dp(context, 20f)).apply {
            marginStart = NativeUi.dp(context, 2f)
            marginEnd = NativeUi.dp(context, 5f)
        })

        val imeFixedRight = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, NativeUi.dp(context, 5f), NativeUi.dp(context, 6f), NativeUi.dp(context, 5f))
        }
        imePcBtn.apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.kb_strip_pc)
            addView(imePcIcon, FrameLayout.LayoutParams(NativeUi.dp(context, 18f), NativeUi.dp(context, 18f), Gravity.CENTER))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onModeChange(KeyboardPanelMode.PC_KEYBOARD)
            }
        }
        imeHideBtn.apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.kb_strip_hide)
            addView(imeHideIcon, FrameLayout.LayoutParams(NativeUi.dp(context, 18f), NativeUi.dp(context, 18f), Gravity.CENTER))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClose()
            }
        }
        imeFixedRight.addView(imePcBtn, LayoutParams(NativeUi.dp(context, 36f), NativeUi.dp(context, 34f)).apply {
            marginEnd = NativeUi.dp(context, 5f)
        })
        imeFixedRight.addView(imeHideBtn, LayoutParams(NativeUi.dp(context, 36f), NativeUi.dp(context, 34f)))
        imeStripContainer.addView(imeFixedRight, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        barContainer.addView(imeStripContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // 2. 全尺寸 PC 虚拟键盘容器（设置 isClickable 彻底阻断按键缝隙/空白区透传到底层 RemoteView）
        pcContainer.apply {
            orientation = VERTICAL
            clipChildren = true
            clipToPadding = true
            isClickable = true
            setPadding(NativeUi.dp(context, 6f), NativeUi.dp(context, 4f), NativeUi.dp(context, 6f), NativeUi.dp(context, 6f))
            visibility = GONE
        }
        val pcHeader = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setPadding(NativeUi.dp(context, 2f), 0, NativeUi.dp(context, 2f), NativeUi.dp(context, 5f))
        }
        styleMiniHeaderBtn(pcHeaderImeBtn, context.getString(R.string.kb_strip_ime), highlighted = false) {
            onModeChange(KeyboardPanelMode.IME)
        }
        styleMiniHeaderBtn(pcHeaderPageBtn, context.getString(R.string.kb_page_fn_sym), highlighted = false) {
            switchPcPage(if (pcPage == 0) 1 else 0)
        }
        pcHeaderAlphaBtn.apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.kb_translucent_toggle)
            addView(pcHeaderAlphaIcon, FrameLayout.LayoutParams(NativeUi.dp(context, 16f), NativeUi.dp(context, 16f), Gravity.CENTER))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                val next = !translucent
                translucent = next
                applyBackgroundAlpha()
                updateAlphaButtonStyle()
                onToggleTranslucent(next)
            }
        }
        styleMiniHeaderBtn(pcHeaderCloseBtn, context.getString(R.string.kb_strip_hide), highlighted = false) {
            onClose()
        }
        pcHeader.addView(pcHeaderImeBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 30f)).apply { marginEnd = NativeUi.dp(context, 6f) })
        pcHeader.addView(pcHeaderPageBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 30f)).apply { marginEnd = NativeUi.dp(context, 6f) })
        pcHeader.addView(pcHeaderAlphaBtn, LayoutParams(NativeUi.dp(context, 34f), NativeUi.dp(context, 30f)).apply { marginEnd = NativeUi.dp(context, 6f) })
        pcHeader.addView(View(context), LayoutParams(0, 1, 1f))
        pcHeader.addView(pcHeaderCloseBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 30f)))
        pcContainer.addView(pcHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // PC 模式自定义快捷键横条（与 IME 横条共用 Settings.shortcuts）
        pcShortcutsScroll.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            clipToPadding = false
            visibility = GONE
        }
        pcShortcutsRow.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pcShortcutsScroll.addView(pcShortcutsRow, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        pcContainer.addView(pcShortcutsScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = NativeUi.dp(context, 4f)
        })

        // 顶部共享修饰键行固定在翻页容器上方，翻页时不跟随移动
        pcModRow.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
        }
        pcContainer.addView(pcModRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // 下方 SwipePager：窄屏 2 页水平跟手滑动，大屏单页 6 行标准 ANSI/75% 键盘（始终阻断缝隙透传）
        pcPage0.orientation = VERTICAL
        pcPage1.orientation = VERTICAL
        pcKeysHost.apply {
            applyTheme(theme)
            clipChildren = true
            clipToPadding = true
            onPageChange { idx ->
                if (pcPage != idx) {
                    pcPage = idx
                    pcHeaderPageBtn.text = context.getString(if (pcPage == 0) R.string.kb_page_fn_sym else R.string.kb_page_abc_123)
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }
        pcContainer.addView(pcKeysHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        barContainer.addView(pcContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(barContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        fullKeyboard = computeFullKeyboardMode()
        applyTheme(true)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val nextFull = computeFullKeyboardMode()
        if (nextFull != fullKeyboard) {
            fullKeyboard = nextFull
            if (mode == KeyboardPanelMode.PC_KEYBOARD || mode == KeyboardPanelMode.SHORTCUTS) {
                rebuildPcKeys()
                postReportInset()
            }
        }
    }

    private fun computeFullKeyboardMode(): Boolean {
        val cfg = resources.configuration
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val wDp = if (width > 0) width / density else cfg.screenWidthDp.toFloat()
        val hDp = cfg.screenHeightDp.toFloat()
        return wDp >= FULL_KB_MIN_WIDTH_DP && hDp >= FULL_KB_MIN_HEIGHT_DP
    }

    fun setTranslucent(enabled: Boolean) {
        if (translucent == enabled) return
        translucent = enabled
        applyBackgroundAlpha()
        updateAlphaButtonStyle()
        if (mode == KeyboardPanelMode.PC_KEYBOARD || mode == KeyboardPanelMode.SHORTCUTS) {
            rebuildPcKeys()
        }
    }

    private fun applyBackgroundAlpha() {
        val alpha = if (translucent && (mode == KeyboardPanelMode.PC_KEYBOARD || mode == KeyboardPanelMode.SHORTCUTS)) {
            TRANSLUCENT_BG_ALPHA
        } else {
            1f
        }
        barContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(QingwanPalette.withAlpha(scheme.background, alpha))
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
    }

    private fun updateAlphaButtonStyle() {
        val bg = if (translucent) scheme.activeSurface else keyFillColor(scheme.surfaceTrack)
        val stroke = if (translucent) scheme.accent else scheme.border
        val iconTint = if (translucent) scheme.accent else scheme.textSecondary
        pcHeaderAlphaBtn.background = makeKeyBg(bg, stroke)
        pcHeaderAlphaIcon.background = makeTintedIcon(R.drawable.ic_opacity, iconTint)
    }

    private fun keyFillColor(base: Int): Int =
        if (translucent && (mode == KeyboardPanelMode.PC_KEYBOARD || mode == KeyboardPanelMode.SHORTCUTS)) {
            QingwanPalette.withAlpha(base, TRANSLUCENT_KEY_ALPHA)
        } else {
            base
        }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        theme = MotionPresets.componentThemeFor(dark)
        pcKeysHost.applyTheme(theme)
        composingPill.setTextColor(scheme.textPrimary)
        composingPill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 10f)
            setColor(QingwanPalette.withAlpha(scheme.surface, 0.95f))
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        applyBackgroundAlpha()
        imeFixedDivider.setBackgroundColor(scheme.border)
        imePcBtn.background = makeKeyBg(scheme.activeSurface, scheme.accent)
        imePcIcon.background = makeTintedIcon(R.drawable.ic_keyboard, scheme.accent)
        imeHideBtn.background = makeKeyBg(scheme.surfaceTrack, scheme.border)
        imeHideIcon.background = makeTintedIcon(R.drawable.ic_keyboard_hide, scheme.textPrimary)

        styleMiniHeaderBtn(pcHeaderImeBtn, context.getString(R.string.kb_strip_ime), highlighted = false) {
            onModeChange(KeyboardPanelMode.IME)
        }
        styleMiniHeaderBtn(pcHeaderPageBtn, context.getString(if (pcPage == 0) R.string.kb_page_fn_sym else R.string.kb_page_abc_123), highlighted = false) {
            switchPcPage(if (pcPage == 0) 1 else 0)
        }
        updateAlphaButtonStyle()
        styleMiniHeaderBtn(pcHeaderCloseBtn, context.getString(R.string.kb_strip_hide), highlighted = false) {
            onClose()
        }
        rebuildImeStrip()
        rebuildPcShortcutsStrip()
        rebuildPcKeys()
        refreshKeyboardState()
    }

    private fun makeTintedIcon(@DrawableRes resId: Int, color: Int): android.graphics.drawable.Drawable {
        val d = checkNotNull(ContextCompat.getDrawable(context, resId)).mutate()
        DrawableCompat.setTint(d, color)
        return d
    }

    fun getMode(): KeyboardPanelMode = mode

    /** 同步更新输入法横条与 PC 键盘的快捷芯片（与抽屉共用 Settings.shortcuts 数据源）。 */
    fun setShortcuts(list: List<ShortcutItem>) {
        if (shortcuts == list) return
        shortcuts = list
        rebuildImeStrip()
        rebuildPcShortcutsStrip()
    }

    fun configure(nextMode: KeyboardPanelMode, nextOs: OsKind, isLandscape: Boolean) {
        val osChanged = os != nextOs
        val landChanged = landscape != isLandscape
        val modeChanged = mode != nextMode
        val nextFull = computeFullKeyboardMode()
        val fullChanged = fullKeyboard != nextFull
        os = nextOs
        landscape = isLandscape
        mode = nextMode
        fullKeyboard = nextFull

        applyBackgroundAlpha()
        updateAlphaButtonStyle()

        if (osChanged || fullChanged) {
            rebuildImeStrip()
            rebuildPcShortcutsStrip()
            rebuildPcKeys()
        } else if (landChanged && (mode == KeyboardPanelMode.PC_KEYBOARD || mode == KeyboardPanelMode.SHORTCUTS)) {
            rebuildPcKeys()
        }

        when (mode) {
            KeyboardPanelMode.CLOSED -> {
                visibility = GONE
                composingPill.visibility = GONE
                comboMods.clear()
                updateBottomPadding()
                onInsetHeightChanged(0)
            }
            KeyboardPanelMode.IME -> {
                visibility = VISIBLE
                imeStripContainer.visibility = VISIBLE
                pcContainer.visibility = GONE
                refreshKeyboardState()
                updateBottomPadding()
                postReportInset()
            }
            KeyboardPanelMode.PC_KEYBOARD, KeyboardPanelMode.SHORTCUTS -> {
                visibility = VISIBLE
                imeStripContainer.visibility = GONE
                pcContainer.visibility = VISIBLE
                composingPill.visibility = GONE
                if (modeChanged) rebuildPcKeys()
                updateBottomPadding()
                postReportInset()
            }
        }
    }

    fun updateInsets(imeBottom: Int, navBottom: Int) {
        if (imeBottomPx == imeBottom && navBottomPx == navBottom) return
        imeBottomPx = imeBottom
        navBottomPx = navBottom
        updateBottomPadding()
        postReportInset()
    }

    private fun updateBottomPadding() {
        val padBottom = when (mode) {
            KeyboardPanelMode.IME -> if (imeBottomPx > 0) imeBottomPx else navBottomPx
            KeyboardPanelMode.PC_KEYBOARD, KeyboardPanelMode.SHORTCUTS -> navBottomPx
            KeyboardPanelMode.CLOSED -> 0
        }
        setPadding(0, 0, 0, padBottom)
    }

    private fun postReportInset() {
        post {
            if (mode == KeyboardPanelMode.CLOSED) {
                onInsetHeightChanged(0)
            } else {
                val h = barContainer.height + paddingBottom
                onInsetHeightChanged(h)
            }
        }
    }

    /** 刷新修饰键粘滞状态与组字文本预览 */
    fun refreshKeyboardState() {
        val comp = kb.composing
        if (mode == KeyboardPanelMode.IME && comp.isNotEmpty()) {
            composingPill.text = comp
            composingPill.visibility = VISIBLE
        } else {
            composingPill.visibility = GONE
        }
        modButtons.forEach { (mod, tv) ->
            styleModifierKey(tv, kb.state(mod))
        }
        comboModeBtn?.let { stylePcModKey(it, comboMode) }
        pcModButtons.forEach { (mod, tv) ->
            val selected = comboMode && mod in comboMods
            stylePcModKey(tv, selected)
        }
        pcGridModButtons.forEach { (v, mod) ->
            val selected = (comboMode && mod in comboMods) || kb.state(mod) != KeyboardController.Sticky.OFF
            val tv = v as? TextView
            if (tv != null) {
                tv.setTextColor(if (selected) scheme.onAccent else scheme.textPrimary)
            }
            v.background = makeKeyBg(
                if (selected) scheme.accent else keyFillColor(scheme.surfaceTrack),
                if (selected) scheme.accent else scheme.border,
            )
        }
        val shifted = (comboMode && KeyboardController.Mod.SHIFT in comboMods) ||
            kb.state(KeyboardController.Mod.SHIFT) != KeyboardController.Sticky.OFF
        for ((tv, def) in pcKeyViews) {
            updatePcKeyText(tv, def, shifted)
        }
    }

    private fun updatePcKeyText(tv: TextView, def: KeyDef, shifted: Boolean) {
        val primary = if (shifted && def.shiftLabel != null) def.shiftLabel else def.label
        tv.text = if (def.sub.isNotEmpty()) {
            val secondary = if (shifted) def.label else def.sub
            "$secondary\n$primary"
        } else {
            primary
        }
    }

    private fun rebuildImeStrip() {
        imeStripRow.removeAllViews()
        modButtons.clear()
        val isMac = os == OsKind.MAC
        val metaLabel = if (isMac) "⌘" else "Win"

        fun addKey(label: String, accent: Boolean = false, onClick: () -> Unit): TextView {
            val tv = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (accent) scheme.accent else scheme.textPrimary)
                setPadding(NativeUi.dp(context, 10f), 0, NativeUi.dp(context, 10f), 0)
                minWidth = NativeUi.dp(context, 42f)
                background = makeKeyBg(if (accent) scheme.activeSurface else scheme.surfaceTrack, if (accent) scheme.accent else scheme.border)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onClick()
                }
            }
            imeStripRow.addView(tv, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 34f)).apply {
                marginEnd = NativeUi.dp(context, 5f)
            })
            return tv
        }

        fun addDivider() {
            val v = View(context).apply {
                setBackgroundColor(scheme.border)
            }
            imeStripRow.addView(v, LayoutParams(NativeUi.dp(context, 1f).coerceAtLeast(1), NativeUi.dp(context, 20f)).apply {
                marginStart = NativeUi.dp(context, 1f)
                marginEnd = NativeUi.dp(context, 6f)
            })
        }

        addKey("Esc") { kb.press("Escape") }
        addKey("Tab") { kb.press("Tab") }
        modButtons[KeyboardController.Mod.CTRL] = addKey("Ctrl") {
            kb.toggle(KeyboardController.Mod.CTRL)
            refreshKeyboardState()
        }
        modButtons[KeyboardController.Mod.ALT] = addKey("Alt") {
            kb.toggle(KeyboardController.Mod.ALT)
            refreshKeyboardState()
        }
        modButtons[KeyboardController.Mod.SHIFT] = addKey("Shift") {
            kb.toggle(KeyboardController.Mod.SHIFT)
            refreshKeyboardState()
        }
        modButtons[KeyboardController.Mod.META] = addKey(metaLabel) {
            kb.toggle(KeyboardController.Mod.META)
            refreshKeyboardState()
        }
        addKey("Del") { kb.press("Delete") }

        if (shortcuts.isNotEmpty()) {
            addDivider()
            for (item in shortcuts) {
                addKey(item.label) {
                    if (item.keys.size == 1) kb.press(item.keys[0]) else kb.chord(item.keys)
                }
            }
        }
        refreshKeyboardState()
    }

    private fun rebuildPcShortcutsStrip() {
        pcShortcutsRow.removeAllViews()
        if (shortcuts.isEmpty()) {
            pcShortcutsScroll.visibility = GONE
            return
        }
        pcShortcutsScroll.visibility = VISIBLE
        for (item in shortcuts) {
            val tv = TextView(context).apply {
                text = item.label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(scheme.textPrimary)
                setPadding(NativeUi.dp(context, 9f), 0, NativeUi.dp(context, 9f), 0)
                minWidth = NativeUi.dp(context, 38f)
                background = makeKeyBg(keyFillColor(scheme.surfaceTrack), scheme.border)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (item.keys.size == 1) kb.press(item.keys[0]) else kb.chord(item.keys)
                }
            }
            pcShortcutsRow.addView(tv, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 26f)).apply {
                marginEnd = NativeUi.dp(context, 4f)
            })
        }
    }

    private fun rebuildPcKeys() {
        pcModRow.removeAllViews()
        pcPage0.removeAllViews()
        pcPage1.removeAllViews()
        pcKeysHost.removeAllViews()
        pcModButtons.clear()
        pcGridModButtons.clear()
        pcKeyViews.clear()

        val isMac = os == OsKind.MAC
        val metaLabel = if (isMac) "⌘" else "Win"
        val gap = NativeUi.dp(context, if (fullKeyboard) 4f else if (landscape) 3f else 4f)
        val modH = NativeUi.dp(context, if (fullKeyboard) 30f else if (landscape) 28f else 34f)
        pcHeaderPageBtn.visibility = if (fullKeyboard) GONE else VISIBLE
        pcHeaderPageBtn.text = context.getString(if (pcPage == 0) R.string.kb_page_fn_sym else R.string.kb_page_abc_123)

        // 顶部共享修饰键行（组合键模式 + Ctrl/Shift/Alt/Win）
        (pcModRow.layoutParams as? LayoutParams)?.let { lp ->
            if (lp.bottomMargin != gap) {
                lp.bottomMargin = gap
                pcModRow.layoutParams = lp
            }
        }
        val cb = TextView(context).apply {
            text = context.getString(R.string.kb_combo_mode)
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(NativeUi.dp(context, 8f), 0, NativeUi.dp(context, 8f), 0)
            setOnClickListener {
                comboMode = !comboMode
                if (!comboMode) comboMods.clear()
                refreshKeyboardState()
            }
        }
        comboModeBtn = cb
        stylePcModKey(cb, comboMode)
        pcModRow.addView(cb, LayoutParams(LayoutParams.WRAP_CONTENT, modH).apply { marginEnd = gap })

        listOf(
            KeyboardController.Mod.CTRL to "Ctrl",
            KeyboardController.Mod.SHIFT to "Shift",
            KeyboardController.Mod.ALT to "Alt",
            KeyboardController.Mod.META to metaLabel,
        ).forEachIndexed { idx, (mod, label) ->
            val tv = TextView(context).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (comboMode) {
                        if (!comboMods.add(mod)) comboMods.remove(mod)
                        refreshKeyboardState()
                    } else {
                        kb.press(mod.code)
                    }
                }
            }
            pcModButtons[mod] = tv
            stylePcModKey(tv, comboMode && mod in comboMods)
            pcModRow.addView(tv, LayoutParams(0, modH, 1f).apply {
                if (idx < 3) marginEnd = gap
            })
        }

        if (fullKeyboard) {
            // 6 行标准 ANSI/75% 物理键盘（单页免翻页）
            val screenHDp = resources.configuration.screenHeightDp
            val fnRowHDp = if (screenHDp >= 600) 38f else 36f
            val mainRowHDp = when {
                screenHDp >= 760 -> 48f
                screenHDp >= 620 -> 44f
                else -> 40f
            }
            val fnRowH = NativeUi.dp(context, fnRowHDp)
            val mainRowH = NativeUi.dp(context, mainRowHDp)
            val rows = buildFullAnsiRows(metaLabel)
            val heights = List(rows.size) { idx -> if (idx == 0) fnRowH else mainRowH }
            populatePcPage(pcPage0, rows, gap, heights)
            pcKeysHost.addView(pcPage0, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val totalH = heights.sum() + gap * (rows.size - 1)
            pcKeysHost.layoutParams = (pcKeysHost.layoutParams as LayoutParams).apply {
                height = totalH
            }
            pcPage = 0
            pcKeysHost.setPage(0, false)
        } else {
            // 窄屏 2 页水平跟手滑动
            val keyH = NativeUi.dp(context, if (landscape) 30f else 40f)
            val heights0 = List(PC_PAGE_1.size) { keyH }
            val heights1 = List(PC_PAGE_2.size) { keyH }
            populatePcPage(pcPage0, PC_PAGE_1, gap, heights0)
            populatePcPage(pcPage1, PC_PAGE_2, gap, heights1)
            pcKeysHost.addView(pcPage0, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            pcKeysHost.addView(pcPage1, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            val maxRows = maxOf(PC_PAGE_1.size, PC_PAGE_2.size)
            val totalH = maxRows * keyH + gap * (maxRows - 1)
            pcKeysHost.layoutParams = (pcKeysHost.layoutParams as LayoutParams).apply {
                height = totalH
            }
            val targetPage = pcPage.coerceIn(0, 1)
            pcPage = targetPage
            pcKeysHost.setPage(targetPage, false)
        }
        rebuildPcShortcutsStrip()
        refreshKeyboardState()
    }

    private fun populatePcPage(target: LinearLayout, rows: List<List<KeyDef>>, gap: Int, rowHeights: List<Int>) {
        rows.forEachIndexed { rIdx, row ->
            val h = rowHeights.getOrElse(rIdx) { rowHeights.lastOrNull() ?: NativeUi.dp(context, 40f) }
            val rowLayout = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.forEachIndexed { kIdx, def ->
                val lp = LayoutParams(0, h, def.weight).apply {
                    if (kIdx < row.lastIndex) marginEnd = gap
                }
                if (def.code.isEmpty()) {
                    rowLayout.addView(View(context), lp)
                } else {
                    val keyView = makePcKey(def)
                    rowLayout.addView(keyView, lp)
                }
            }
            target.addView(rowLayout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (rIdx < rows.lastIndex) bottomMargin = gap
            })
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makePcKey(def: KeyDef): View {
        val gridMod = modifierForCode(def.code)
        val keyView: View = if (def.iconRes != 0) {
            FrameLayout(context).apply {
                background = makeKeyBg(keyFillColor(scheme.surfaceTrack), scheme.border)
                contentDescription = def.label
                val icon = checkNotNull(ContextCompat.getDrawable(context, def.iconRes)).mutate()
                DrawableCompat.setTint(icon, scheme.textPrimary)
                val iconView = View(context).apply {
                    background = icon
                }
                val sz = NativeUi.dp(context, 20f)
                addView(iconView, FrameLayout.LayoutParams(sz, sz, Gravity.CENTER))
            }
        } else {
            TextView(context).apply {
                gravity = Gravity.CENTER
                setTextColor(scheme.textPrimary)
                setTextSize(
                    TypedValue.COMPLEX_UNIT_SP,
                    when {
                        def.sub.isNotEmpty() -> if (fullKeyboard) 10.5f else 10f
                        def.label.length >= 4 -> if (fullKeyboard) 11f else 10.5f
                        else -> if (fullKeyboard) 13.5f else 12.5f
                    },
                )
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setLineSpacing(0f, 0.92f)
                background = makeKeyBg(keyFillColor(scheme.surfaceTrack), scheme.border)
                maxLines = if (def.sub.isNotEmpty()) 2 else 1
                val shiftedNow = (comboMode && KeyboardController.Mod.SHIFT in comboMods) ||
                    kb.state(KeyboardController.Mod.SHIFT) != KeyboardController.Sticky.OFF
                updatePcKeyText(this, def, shiftedNow)
                if (def.shiftLabel != null) {
                    pcKeyViews += this to def
                }
            }
        }
        if (gridMod != null) {
            pcGridModButtons += keyView to gridMod
        }
        val fire = {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (gridMod != null && comboMode) {
                if (!comboMods.add(gridMod)) comboMods.remove(gridMod)
                refreshKeyboardState()
            } else if (comboMode && comboMods.isNotEmpty()) {
                val mods = KeyboardController.Mod.entries.filter { it in comboMods }.map { it.code }
                kb.chord(mods + def.code)
                comboMods.clear()
                refreshKeyboardState()
            } else {
                kb.press(def.code)
            }
        }
        var repeatRunnable: Runnable? = null
        var didRepeat = false
        keyView.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    didRepeat = false
                    v.background = makeKeyBg(scheme.railLens, scheme.accent)
                    if (def.repeatable) {
                        val r = object : Runnable {
                            override fun run() {
                                didRepeat = true
                                fire()
                                handler.postDelayed(this, 60L)
                            }
                        }
                        repeatRunnable = r
                        handler.postDelayed(r, 380L)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    repeatRunnable?.let { handler.removeCallbacks(it) }
                    repeatRunnable = null
                    refreshKeyboardState()
                    if (gridMod == null) {
                        v.background = makeKeyBg(keyFillColor(scheme.surfaceTrack), scheme.border)
                    }
                    if (!didRepeat) fire()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    repeatRunnable?.let { handler.removeCallbacks(it) }
                    repeatRunnable = null
                    if (gridMod != null) {
                        refreshKeyboardState()
                    } else {
                        v.background = makeKeyBg(keyFillColor(scheme.surfaceTrack), scheme.border)
                    }
                    true
                }
                else -> false
            }
        }
        return keyView
    }

    private fun modifierForCode(code: String): KeyboardController.Mod? = when (code) {
        "ControlLeft", "ControlRight" -> KeyboardController.Mod.CTRL
        "ShiftLeft", "ShiftRight" -> KeyboardController.Mod.SHIFT
        "AltLeft", "AltRight" -> KeyboardController.Mod.ALT
        "MetaLeft", "MetaRight" -> KeyboardController.Mod.META
        else -> null
    }

    private fun styleModifierKey(tv: TextView, state: KeyboardController.Sticky) {
        when (state) {
            KeyboardController.Sticky.OFF -> {
                tv.setTextColor(scheme.textPrimary)
                tv.background = makeKeyBg(scheme.surfaceTrack, scheme.border)
            }
            KeyboardController.Sticky.ONCE -> {
                tv.setTextColor(scheme.accent)
                tv.background = makeKeyBg(scheme.activeSurface, scheme.accent)
            }
            KeyboardController.Sticky.LOCK -> {
                tv.setTextColor(scheme.onAccent)
                tv.background = makeKeyBg(scheme.accent, scheme.accent)
            }
        }
    }

    private fun stylePcModKey(tv: TextView, selected: Boolean) {
        tv.setTextColor(if (selected) scheme.onAccent else scheme.textPrimary)
        tv.background = makeKeyBg(
            if (selected) scheme.accent else keyFillColor(scheme.surfaceTrack),
            if (selected) scheme.accent else scheme.border,
        )
    }

    private fun styleMiniHeaderBtn(tv: TextView, label: String, highlighted: Boolean, onClick: () -> Unit) {
        tv.apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(if (highlighted) scheme.accent else scheme.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(NativeUi.dp(context, 10f), 0, NativeUi.dp(context, 10f), 0)
            background = makeKeyBg(keyFillColor(scheme.surfaceTrack), scheme.border)
            setOnClickListener { onClick() }
        }
    }

    private fun makeKeyBg(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = NativeUi.dpf(context, 7f)
        setColor(fill)
        setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), stroke)
    }

    private fun switchPcPage(nextPage: Int) {
        if (fullKeyboard || pcKeysHost.childCount <= 1) return
        val clamped = nextPage.coerceIn(0, pcKeysHost.childCount - 1)
        pcKeysHost.setPage(clamped, true)
    }

    private data class KeyDef(
        val code: String,
        val label: String,
        val sub: String = "",
        val weight: Float = 1f,
        val repeatable: Boolean = false,
        val shiftLabel: String? = null,
        @DrawableRes val iconRes: Int = 0,
    )

    companion object {
        private const val FULL_KB_MIN_WIDTH_DP = 680f
        private const val FULL_KB_MIN_HEIGHT_DP = 480f
        private const val TRANSLUCENT_BG_ALPHA = 0.80f
        private const val TRANSLUCENT_KEY_ALPHA = 0.84f

        /** 标准 6 行 ANSI/75% 物理键盘布局（大屏/平板免翻页）。 */
        private fun buildFullAnsiRows(metaLabel: String): List<List<KeyDef>> = listOf(
            // Row 1: 功能行 Esc, F1-F12, Del
            listOf(KeyDef("Escape", "Esc", weight = 1.1f)) +
                (1..12).map { KeyDef("F$it", "F$it", weight = 1f) } +
                listOf(KeyDef("Delete", "Del", weight = 1.1f)),
            // Row 2: 数字/符号行
            listOf(
                KeyDef("Backquote", "`", "~", shiftLabel = "~"),
                KeyDef("Digit1", "1", "!", shiftLabel = "!"),
                KeyDef("Digit2", "2", "@", shiftLabel = "@"),
                KeyDef("Digit3", "3", "#", shiftLabel = "#"),
                KeyDef("Digit4", "4", "$", shiftLabel = "$"),
                KeyDef("Digit5", "5", "%", shiftLabel = "%"),
                KeyDef("Digit6", "6", "^", shiftLabel = "^"),
                KeyDef("Digit7", "7", "&", shiftLabel = "&"),
                KeyDef("Digit8", "8", "*", shiftLabel = "*"),
                KeyDef("Digit9", "9", "(", shiftLabel = "("),
                KeyDef("Digit0", "0", ")", shiftLabel = ")"),
                KeyDef("Minus", "-", "_", shiftLabel = "_"),
                KeyDef("Equal", "=", "+", shiftLabel = "+"),
                KeyDef("Backspace", "Backspace", weight = 1.6f, repeatable = true, iconRes = R.drawable.ic_backspace),
            ),
            // Row 3: Tab, Q-P, [ ], \
            listOf(KeyDef("Tab", "Tab", weight = 1.4f)) +
                listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P").map { KeyDef("Key$it", it.lowercase(), shiftLabel = it) } +
                listOf(
                    KeyDef("BracketLeft", "[", "{", shiftLabel = "{"),
                    KeyDef("BracketRight", "]", "}", shiftLabel = "}"),
                    KeyDef("Backslash", "\\", "|", weight = 1.2f, shiftLabel = "|"),
                ),
            // Row 4: Caps, A-L, ; ', Enter
            listOf(KeyDef("CapsLock", "Caps", weight = 1.6f)) +
                listOf("A", "S", "D", "F", "G", "H", "J", "K", "L").map { KeyDef("Key$it", it.lowercase(), shiftLabel = it) } +
                listOf(
                    KeyDef("Semicolon", ";", ":", shiftLabel = ":"),
                    KeyDef("Quote", "'", "\"", shiftLabel = "\""),
                    KeyDef("Enter", "Enter", weight = 1.8f, iconRes = R.drawable.ic_keyboard_return),
                ),
            // Row 5: Shift, Z-M, , . /, Shift, ↑
            listOf(KeyDef("ShiftLeft", "Shift", weight = 2.0f)) +
                listOf("Z", "X", "C", "V", "B", "N", "M").map { KeyDef("Key$it", it.lowercase(), shiftLabel = it) } +
                listOf(
                    KeyDef("Comma", ",", "<", shiftLabel = "<"),
                    KeyDef("Period", ".", ">", shiftLabel = ">"),
                    KeyDef("Slash", "/", "?", shiftLabel = "?"),
                    KeyDef("ShiftRight", "Shift", weight = 1.4f),
                    KeyDef("ArrowUp", "↑", repeatable = true),
                ),
            // Row 6: Ctrl, Win/⌘, Alt, Space, Alt, Ctrl, ←, ↓, →
            listOf(
                KeyDef("ControlLeft", "Ctrl", weight = 1.2f),
                KeyDef("MetaLeft", metaLabel, weight = 1.1f),
                KeyDef("AltLeft", "Alt", weight = 1.1f),
                KeyDef("Space", "Space", weight = 5.4f),
                KeyDef("AltRight", "Alt", weight = 1.1f),
                KeyDef("ControlRight", "Ctrl", weight = 1.2f),
                KeyDef("ArrowLeft", "←", repeatable = true),
                KeyDef("ArrowDown", "↓", repeatable = true),
                KeyDef("ArrowRight", "→", repeatable = true),
            ),
        )

        private val PC_PAGE_1 = listOf(
            listOf(
                KeyDef("Digit1", "1", shiftLabel = "!"),
                KeyDef("Digit2", "2", shiftLabel = "@"),
                KeyDef("Digit3", "3", shiftLabel = "#"),
                KeyDef("Digit4", "4", shiftLabel = "$"),
                KeyDef("Digit5", "5", shiftLabel = "%"),
                KeyDef("Digit6", "6", shiftLabel = "^"),
                KeyDef("Digit7", "7", shiftLabel = "&"),
                KeyDef("Digit8", "8", shiftLabel = "*"),
                KeyDef("Digit9", "9", shiftLabel = "("),
                KeyDef("Digit0", "0", shiftLabel = ")"),
            ),
            listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P").map { KeyDef("Key$it", it.lowercase(), shiftLabel = it) },
            listOf("A", "S", "D", "F", "G", "H", "J", "K", "L").map { KeyDef("Key$it", it.lowercase(), shiftLabel = it) } +
                KeyDef("Backspace", "Backspace", weight = 1.35f, repeatable = true, iconRes = R.drawable.ic_backspace),
            listOf("Z", "X", "C", "V", "B", "N", "M").map { KeyDef("Key$it", it.lowercase(), shiftLabel = it) } +
                listOf(KeyDef("Space", "Space", weight = 2.0f), KeyDef("Enter", "Enter", weight = 1.45f, iconRes = R.drawable.ic_keyboard_return)),
        )
        private val PC_PAGE_2 = listOf(
            listOf(
                KeyDef("Minus", "-", "_", shiftLabel = "_"), KeyDef("Equal", "=", "+", shiftLabel = "+"), KeyDef("BracketLeft", "[", "{", shiftLabel = "{"),
                KeyDef("BracketRight", "]", "}", shiftLabel = "}"), KeyDef("Backslash", "\\", "|", shiftLabel = "|"), KeyDef("Semicolon", ";", ":", shiftLabel = ":"),
                KeyDef("Quote", "'", "\"", shiftLabel = "\""), KeyDef("Comma", ",", "<", shiftLabel = "<"), KeyDef("Period", ".", ">", shiftLabel = ">"), KeyDef("Slash", "/", "?", shiftLabel = "?"),
            ),
            listOf(
                KeyDef("F1", "F1"), KeyDef("F2", "F2"), KeyDef("F3", "F3"), KeyDef("F4", "F4"),
                KeyDef("PrintScreen", "PrtSc"), KeyDef("ScrollLock", "ScrLK"), KeyDef("Pause", "Pause"),
                KeyDef("Escape", "Esc"), KeyDef("Tab", "Tab"), KeyDef("Backquote", "`", "~", shiftLabel = "~"),
            ),
            listOf(
                KeyDef("F5", "F5"), KeyDef("F6", "F6"), KeyDef("F7", "F7"), KeyDef("F8", "F8"),
                KeyDef("Insert", "Ins"), KeyDef("Home", "Home"), KeyDef("PageUp", "PgUp"),
                KeyDef("CapsLock", "Caps"), KeyDef("ArrowUp", "↑", repeatable = true), KeyDef("", ""),
            ),
            listOf(
                KeyDef("F9", "F9"), KeyDef("F10", "F10"), KeyDef("F11", "F11"), KeyDef("F12", "F12"),
                KeyDef("Delete", "Del"), KeyDef("End", "End"), KeyDef("PageDown", "PgDn"),
                KeyDef("ArrowLeft", "←", repeatable = true), KeyDef("ArrowDown", "↓", repeatable = true), KeyDef("ArrowRight", "→", repeatable = true),
            ),
        )
    }
}
