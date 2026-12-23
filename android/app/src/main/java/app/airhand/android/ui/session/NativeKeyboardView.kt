package app.airhand.android.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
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
import app.airhand.android.ui.theme.QingwanPalette
import kotlin.math.abs

/**
 * 纯原生手机端键盘面板（替代 Compose `KeyboardBottomPanel`，零模糊、全实色 `#0E0F11` / `#1A1C1F` + `#3B82F6`）。
 *
 * - IME 模式：紧贴系统软键盘上方显示横向可滚动悬浮快捷修饰键条：
 *   `Esc | Tab | Ctrl | Alt | Shift | Win(⌘) | Ctrl+C | Ctrl+V | Alt+Tab | Del | PC键盘 | 收起`
 *   支持粘滞修饰键高亮（ONCE 描边高亮 / LOCK 实色蓝高亮）与上方组字预览胶囊；
 * - PC 键盘模式：原生绘制完整两页 PC 虚拟键盘（组合键模式、F1–F12、符号、方向键、长按连发），一键切回 IME 或收起。
 */
@SuppressLint("ViewConstructor")
internal class NativeKeyboardView(
    context: Context,
    private val kb: KeyboardController,
    private val onModeChange: (KeyboardPanelMode) -> Unit,
    private val onClose: () -> Unit,
    private val onInsetHeightChanged: (Int) -> Unit,
) : LinearLayout(context) {

    private val scheme = QingwanPalette.Dark
    private val handler = Handler(Looper.getMainLooper())

    private val composingPill = TextView(context)
    private val barContainer = LinearLayout(context)
    private val imeStripScroll = HorizontalScrollView(context)
    private val imeStripRow = LinearLayout(context)
    private val pcContainer = LinearLayout(context)
    private val pcKeysHost = SwipePageLayout(context)
    private val pcHeaderImeBtn = TextView(context)
    private val pcHeaderPageBtn = TextView(context)
    private val pcHeaderCloseBtn = TextView(context)

    private val modButtons = HashMap<KeyboardController.Mod, TextView>()
    private val pcModButtons = HashMap<KeyboardController.Mod, TextView>()
    private val pcKeyViews = ArrayList<Pair<TextView, KeyDef>>()
    private var comboModeBtn: TextView? = null

    private var mode: KeyboardPanelMode = KeyboardPanelMode.CLOSED
    private var os: OsKind = OsKind.WINDOWS
    private var landscape = false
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
            setTextColor(scheme.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(NativeUi.dp(context, 14f), NativeUi.dp(context, 6f), NativeUi.dp(context, 14f), NativeUi.dp(context, 6f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(context, 10f)
                setColor(0xF01A1C1F.toInt())
                setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
            }
            visibility = GONE
        }
        addView(composingPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = NativeUi.dp(context, 6f)
        })

        barContainer.apply {
            orientation = VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(scheme.background)
                setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
            }
        }

        // 1. IME 模式悬浮快捷修饰键条
        imeStripScroll.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            setPadding(NativeUi.dp(context, 6f), NativeUi.dp(context, 5f), NativeUi.dp(context, 6f), NativeUi.dp(context, 5f))
            clipToPadding = false
        }
        imeStripRow.apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        imeStripScroll.addView(imeStripRow, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        barContainer.addView(imeStripScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // 2. 全尺寸 PC 虚拟键盘容器
        pcContainer.apply {
            orientation = VERTICAL
            clipChildren = true
            clipToPadding = true
            setPadding(NativeUi.dp(context, 6f), NativeUi.dp(context, 4f), NativeUi.dp(context, 6f), NativeUi.dp(context, 6f))
            visibility = GONE
        }
        val pcHeader = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(NativeUi.dp(context, 2f), 0, NativeUi.dp(context, 2f), NativeUi.dp(context, 5f))
        }
        styleMiniHeaderBtn(pcHeaderImeBtn, context.getString(R.string.kb_strip_ime), highlighted = false) {
            onModeChange(KeyboardPanelMode.IME)
        }
        styleMiniHeaderBtn(pcHeaderPageBtn, context.getString(R.string.kb_page_fn_sym), highlighted = false) {
            switchPcPage(if (pcPage == 0) 1 else 0)
        }
        styleMiniHeaderBtn(pcHeaderCloseBtn, context.getString(R.string.kb_strip_hide), highlighted = false) {
            onClose()
        }
        pcHeader.addView(pcHeaderImeBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 30f)).apply { marginEnd = NativeUi.dp(context, 6f) })
        pcHeader.addView(pcHeaderPageBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 30f)).apply { marginEnd = NativeUi.dp(context, 6f) })
        pcHeader.addView(View(context), LayoutParams(0, 1, 1f))
        pcHeader.addView(pcHeaderCloseBtn, LayoutParams(LayoutParams.WRAP_CONTENT, NativeUi.dp(context, 30f)))
        pcContainer.addView(pcHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        pcKeysHost.orientation = VERTICAL
        pcContainer.addView(pcKeysHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        barContainer.addView(pcContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        addView(barContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        rebuildImeStrip()
        rebuildPcKeys()
    }

    fun getMode(): KeyboardPanelMode = mode

    /** 同步更新输入法横条的快捷芯片（与抽屉共用 Settings.shortcuts 数据源）。 */
    fun setShortcuts(list: List<ShortcutItem>) {
        if (shortcuts == list) return
        shortcuts = list
        rebuildImeStrip()
    }

    fun configure(nextMode: KeyboardPanelMode, nextOs: OsKind, isLandscape: Boolean) {
        val osChanged = os != nextOs
        val landChanged = landscape != isLandscape
        val modeChanged = mode != nextMode
        os = nextOs
        landscape = isLandscape
        mode = nextMode

        if (osChanged) {
            rebuildImeStrip()
            rebuildPcKeys()
        } else if (landChanged && mode == KeyboardPanelMode.PC_KEYBOARD) {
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
                imeStripScroll.visibility = VISIBLE
                pcContainer.visibility = GONE
                refreshKeyboardState()
                updateBottomPadding()
                postReportInset()
            }
            KeyboardPanelMode.PC_KEYBOARD, KeyboardPanelMode.SHORTCUTS -> {
                visibility = VISIBLE
                imeStripScroll.visibility = GONE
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

        // 左侧固定基础键：Esc | Tab | Ctrl | Alt | Shift | Win(⌘) | Del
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

        // 细竖线分隔 + 动态读取 Settings.shortcuts 全部快捷芯片
        if (shortcuts.isNotEmpty()) {
            addDivider()
            for (item in shortcuts) {
                addKey(item.label) {
                    if (item.keys.size == 1) kb.press(item.keys[0]) else kb.chord(item.keys)
                }
            }
        }
        addDivider()

        // 右侧固定：PC键盘 | 收起
        addKey(context.getString(R.string.kb_strip_pc), accent = true) {
            onModeChange(KeyboardPanelMode.PC_KEYBOARD)
        }
        addKey(context.getString(R.string.kb_strip_hide)) { onClose() }
        refreshKeyboardState()
    }

    private fun rebuildPcKeys() {
        pcKeysHost.removeAllViews()
        pcModButtons.clear()
        pcKeyViews.clear()
        val isMac = os == OsKind.MAC
        val metaLabel = if (isMac) "⌘" else "Win"
        val gap = NativeUi.dp(context, if (landscape) 3f else 4f)
        val keyH = NativeUi.dp(context, if (landscape) 30f else 40f)
        val modH = NativeUi.dp(context, if (landscape) 28f else 34f)
        pcHeaderPageBtn.text = context.getString(if (pcPage == 0) R.string.kb_page_fn_sym else R.string.kb_page_abc_123)

        // 顶部组合键 + 4 修饰键
        val modRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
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
        modRow.addView(cb, LayoutParams(LayoutParams.WRAP_CONTENT, modH).apply { marginEnd = gap })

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
            modRow.addView(tv, LayoutParams(0, modH, 1f).apply {
                if (idx < 3) marginEnd = gap
            })
        }
        pcKeysHost.addView(modRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = gap })

        val rows = if (pcPage == 0) PC_PAGE_1 else PC_PAGE_2
        rows.forEachIndexed { rIdx, row ->
            val rowLayout = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.forEachIndexed { kIdx, def ->
                val lp = LayoutParams(0, keyH, def.weight).apply {
                    if (kIdx < row.lastIndex) marginEnd = gap
                }
                if (def.code.isEmpty()) {
                    rowLayout.addView(View(context), lp)
                } else {
                    val keyView = makePcKey(def)
                    rowLayout.addView(keyView, lp)
                }
            }
            pcKeysHost.addView(rowLayout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (rIdx < rows.lastIndex) bottomMargin = gap
            })
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun makePcKey(def: KeyDef): View {
        val keyView: View = if (def.iconRes != 0) {
            FrameLayout(context).apply {
                background = makeKeyBg(scheme.surfaceTrack, scheme.border)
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (def.sub.isNotEmpty()) 10f else if (def.label.length >= 4) 10.5f else 12.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setLineSpacing(0f, 0.9f)
                background = makeKeyBg(scheme.surfaceTrack, scheme.border)
                maxLines = if (def.sub.isNotEmpty()) 2 else 1
                val shiftedNow = (comboMode && KeyboardController.Mod.SHIFT in comboMods) ||
                    kb.state(KeyboardController.Mod.SHIFT) != KeyboardController.Sticky.OFF
                updatePcKeyText(this, def, shiftedNow)
                if (def.shiftLabel != null) {
                    pcKeyViews += this to def
                }
            }
        }
        val fire = {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            if (comboMode && comboMods.isNotEmpty()) {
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
                    v.background = makeKeyBg(scheme.surfaceTrack, scheme.border)
                    if (!didRepeat) fire()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    repeatRunnable?.let { handler.removeCallbacks(it) }
                    repeatRunnable = null
                    v.background = makeKeyBg(scheme.surfaceTrack, scheme.border)
                    true
                }
                else -> false
            }
        }
        return keyView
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
        comboModeBtn?.let {
            if (it === tv) {
                tv.setTextColor(if (selected) scheme.onAccent else scheme.textPrimary)
                tv.background = makeKeyBg(if (selected) scheme.accent else scheme.surfaceTrack, if (selected) scheme.accent else scheme.border)
                return
            }
        }
        tv.setTextColor(if (selected) scheme.onAccent else scheme.textPrimary)
        tv.background = makeKeyBg(if (selected) scheme.accent else scheme.surfaceTrack, if (selected) scheme.accent else scheme.border)
    }

    private fun styleMiniHeaderBtn(tv: TextView, label: String, highlighted: Boolean, onClick: () -> Unit) {
        tv.apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(if (highlighted) scheme.accent else scheme.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(NativeUi.dp(context, 10f), 0, NativeUi.dp(context, 10f), 0)
            background = makeKeyBg(scheme.surfaceTrack, scheme.border)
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
        if (nextPage == pcPage) {
            pcKeysHost.animate().translationX(0f).alpha(1f).setDuration(140L).setInterpolator(SWIPE_INTERPOLATOR).start()
            return
        }
        val dir = if (nextPage > pcPage) -1f else 1f
        val shiftPx = NativeUi.dpf(context, 24f)
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        pcKeysHost.animate().cancel()
        pcKeysHost.animate()
            .translationX(dir * shiftPx)
            .alpha(0f)
            .setDuration(85L)
            .setInterpolator(SWIPE_INTERPOLATOR)
            .withEndAction {
                pcPage = nextPage
                rebuildPcKeys()
                pcKeysHost.translationX = -dir * shiftPx
                pcKeysHost.alpha = 0f
                pcKeysHost.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(160L)
                    .setInterpolator(SWIPE_INTERPOLATOR)
                    .start()
            }
            .start()
    }

    /** PC 键盘按键区水平翻页容器：横向滑动拦截后向子按键下发 ACTION_CANCEL 防止误发按键。 */
    private inner class SwipePageLayout(context: Context) : LinearLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private val switchThreshold = NativeUi.dpf(context, 40f)
        private var downX = 0f
        private var downY = 0f
        private var swiping = false

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    swiping = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.3f) {
                        swiping = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    swiping = false
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (!swiping) return super.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    val canSwitch = (pcPage == 0 && dx < 0f) || (pcPage == 1 && dx > 0f)
                    val factor = if (canSwitch) 0.22f else 0.06f
                    translationX = dx * factor
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.x - downX
                    swiping = false
                    when {
                        pcPage == 0 && dx <= -switchThreshold -> switchPcPage(1)
                        pcPage == 1 && dx >= switchThreshold -> switchPcPage(0)
                        else -> animate().translationX(0f).alpha(1f).setDuration(140L).setInterpolator(SWIPE_INTERPOLATOR).start()
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    swiping = false
                    animate().translationX(0f).alpha(1f).setDuration(140L).setInterpolator(SWIPE_INTERPOLATOR).start()
                    return true
                }
            }
            return true
        }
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
        private val SWIPE_INTERPOLATOR = DecelerateInterpolator()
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
