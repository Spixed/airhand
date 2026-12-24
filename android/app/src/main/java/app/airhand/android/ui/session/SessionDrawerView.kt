package app.airhand.android.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.controller.RemoteSession
import app.airhand.android.core.Code
import app.airhand.android.core.Codec
import app.airhand.android.core.OsKind
import app.airhand.android.core.Preset
import app.airhand.android.core.PrivacyState
import app.airhand.android.core.Quality
import app.airhand.android.core.ShortcutItem
import app.airhand.android.core.SystemAction
import app.airhand.android.data.OrientationMode
import app.airhand.android.data.RadialAction
import app.airhand.android.data.Settings
import app.airhand.android.data.StatsMode
import app.airhand.android.data.WheelMode
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.phone.orientationModeDescRes
import app.airhand.android.ui.phone.orientationModeName
import app.airhand.android.ui.phone.presetName
import app.airhand.android.ui.phone.wheelModeName
import app.airhand.android.ui.snapPercent
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.motion.ChoiceRail
import dev.spixed.motion.FormSheet
import dev.spixed.motion.LensButton
import dev.spixed.motion.Level
import dev.spixed.motion.OptionRow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 纯原生双栏侧滑控制抽屉（零模糊、全实色 `#0E0F11` / `#1A1C1F` + `#3B82F6`、`MotionSpring` 弹簧位移）。
 *
 * - 外侧 `60dp` 纵向图标 Rail（常用 / 影音 / 操作 / 快捷按键 / 帮助），根据贴边把手左右边自动镜像；
 * - 顶部显示远端设备名、实时延迟胶囊及紧凑圆形快捷动作行（红底退出带二次确认、旋转、静音、防窥、重连）；
 * - 内容区完整置于 `ScrollView` 内，小屏 / 横屏下完整滚动不裁切（覆盖上游 #291）。
 */
@SuppressLint("ViewConstructor")
internal class SessionDrawerView(
    context: Context,
    private val session: RemoteSession,
    private val remoteView: RemoteView,
    private val rootHost: FrameLayout,
    private val onRequestExit: () -> Unit,
    private val onRotate: () -> Unit,
    private val onSelectOrientation: (OrientationMode) -> Unit,
    private val onOpenKeyboard: (KeyboardPanelMode) -> Unit,
    private val onSelectTouchUiMode: (Boolean) -> Unit, // true = trackpad, false = touch
    private val onSendCombo: (List<String>) -> Unit,
    private val onOpenMacroSheet: () -> Unit,
    private val currentGestureMode: () -> Gestures.Mode,
    private val isTrackpadMode: () -> Boolean,
    private val onOpenStateChanged: (Boolean) -> Unit = {},
) : FrameLayout(context) {

    enum class Tab { COMMON, MEDIA, CONTROLS, SHORTCUTS, HELP }

    private val app = AirhandApp.instance
    private var scheme = QingwanPalette.Dark
    private var theme = MotionPresets.darkComponentTheme

    private val scrim = View(context)
    private val drawerCard = LinearLayout(context)
    private val railCol = LinearLayout(context)
    private val railCloseBtn = FrameLayout(context)
    private val railCloseIcon = View(context)
    private val railCloseDivider = View(context)
    private val mainCol = LinearLayout(context)
    private val header = LinearLayout(context)
    private val headerDivider = View(context)
    private val sideDivider = View(context)
    private val contentScroll = DrawerScrollView(context)
    private val contentHost = LinearLayout(context)

    // 顶部状态元素
    private val deviceTitleTv = TextView(context)
    private val latencyBadgeTv = TextView(context)
    private val safetyTv = TextView(context)
    private val quickActionRefs = ArrayList<QuickActionRef>()
    private val quickAudioBtn: FrameLayout
    private val quickPrivacyBtn: FrameLayout
    private var quickAudioIcon: View? = null
    private var quickPrivacyIcon: View? = null

    private data class QuickActionRef(
        val glyph: SessionIcons.Glyph,
        val danger: Boolean,
        val circle: FrameLayout,
        val icon: View,
        val label: TextView,
    )

    // 外滑收起手势状态
    private val dragTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val dismissVelocityPx = maxOf(
        ViewConfiguration.get(context).scaledMinimumFlingVelocity * 6f,
        NativeUi.dpf(context, 500f),
    )
    private var velocityTracker: VelocityTracker? = null
    private var dragDownX = 0f
    private var dragDownY = 0f
    private var dragAnchorX = 0f
    private var dragStartProgress = 1f
    private var dragActive = false
    private var dragBlockedByControl = false
    private val hitLocBuf = IntArray(2)

    private val railButtons = HashMap<Tab, FrameLayout>()
    private val railIcons = HashMap<Tab, View>()
    private val railLabels = HashMap<Tab, TextView>()
    private val railIndicators = HashMap<Tab, View>()

    private var activeTab = Tab.COMMON
    private var atEnd = true
    private var isOpen = false
    private var slideProgress = 0f
    private var drawerWidthPx = 0
    private var safeTop = 0
    private var safeBottom = 0
    private var safeLeft = 0
    private var safeRight = 0
    private var lastDynamicSummaryTv: TextView? = null
    private var lastHeaderStatsRefreshMs = 0L

    private val slideSpring = MotionSpring(this, MotionPresets.EXPAND_SPEC, 0f) { v ->
        slideProgress = v.coerceIn(0f, 1.04f)
        applySlideTransform()
        if (!isOpen && v <= 0.005f) {
            visibility = GONE
        }
    }

    init {
        visibility = GONE
        isClickable = false
        isFocusable = false

        scrim.apply {
            setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (scheme.dark) 0.60f else 0.25f))
            alpha = 0f
            setOnClickListener { close() }
        }
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        drawerCard.apply {
            orientation = LinearLayout.HORIZONTAL
            isClickable = true
            isFocusable = true
        }

        // 纵向 64dp 图标 Rail（顶部收起按钮 + 细分割线 + 5 个分类 Tab）
        railCol.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val vp = NativeUi.dp(context, 10f)
            setPadding(0, vp, 0, vp)
        }
        railCloseBtn.apply {
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.drawer_close_menu)
            addView(railCloseIcon, LayoutParams(NativeUi.dp(context, 22f), NativeUi.dp(context, 22f), Gravity.CENTER))
            setOnClickListener { close() }
        }
        railCol.addView(railCloseBtn, LinearLayout.LayoutParams(NativeUi.dp(context, 44f), NativeUi.dp(context, 44f)).apply {
            bottomMargin = NativeUi.dp(context, 6f)
        })
        railCol.addView(railCloseDivider, LinearLayout.LayoutParams(NativeUi.dp(context, 32f), NativeUi.dp(context, 1f).coerceAtLeast(1)).apply {
            bottomMargin = NativeUi.dp(context, 8f)
        })
        val tabDefs = listOf(
            Triple(Tab.COMMON, SessionIcons.Glyph.QUICK, R.string.drawer_tab_common),
            Triple(Tab.MEDIA, SessionIcons.Glyph.MEDIA, R.string.drawer_tab_media),
            Triple(Tab.CONTROLS, SessionIcons.Glyph.CONTROLS, R.string.drawer_tab_controls),
            Triple(Tab.SHORTCUTS, SessionIcons.Glyph.SHORTCUTS, R.string.drawer_tab_shortcuts),
            Triple(Tab.HELP, SessionIcons.Glyph.HELP, R.string.drawer_tab_help),
        )
        for ((tab, glyph, labelRes) in tabDefs) {
            val item = FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = context.getString(labelRes)
                val indicator = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = NativeUi.dpf(context, 3f)
                        setColor(scheme.accent)
                    }
                    visibility = INVISIBLE
                }
                addView(indicator, LayoutParams(NativeUi.dp(context, 3.5f), NativeUi.dp(context, 24f), Gravity.CENTER_VERTICAL or Gravity.START))
                railIndicators[tab] = indicator

                val inner = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                }
                val icon = View(context).apply {
                    background = SessionIcons.get(context, glyph, scheme.textSecondary, 20f)
                }
                railIcons[tab] = icon
                inner.addView(icon, LinearLayout.LayoutParams(NativeUi.dp(context, 20f), NativeUi.dp(context, 20f)))
                val label = NativeUi.makeText(context, context.getString(labelRes), 10.5f, scheme.textSecondary, bold = true, maxLines = 1).apply {
                    gravity = Gravity.CENTER
                    setPadding(NativeUi.dp(context, 2f), NativeUi.dp(context, 3f), NativeUi.dp(context, 2f), 0)
                }
                railLabels[tab] = label
                inner.addView(label, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                })
                addView(inner, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                setOnClickListener {
                    selectTab(tab)
                }
            }
            railButtons[tab] = item
            railCol.addView(item, LinearLayout.LayoutParams(NativeUi.dp(context, 64f), NativeUi.dp(context, 56f)).apply {
                bottomMargin = NativeUi.dp(context, 4f)
            })
        }

        // 右/左主内容栏（固定头部 + 可滚动主体）
        mainCol.orientation = LinearLayout.VERTICAL

        // 顶部设备名 + 延迟胶囊
        header.apply {
            orientation = LinearLayout.VERTICAL
            val hp = NativeUi.dp(context, 14f)
            setPadding(hp, NativeUi.dp(context, 12f), hp, NativeUi.dp(context, 10f))
        }
        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        deviceTitleTv.apply {
            setTextColor(scheme.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleRow.addView(deviceTitleTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        latencyBadgeTv.apply {
            setTextColor(scheme.good)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(NativeUi.dp(context, 8f), NativeUi.dp(context, 3f), NativeUi.dp(context, 8f), NativeUi.dp(context, 3f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(context, 999f)
                setColor(scheme.surfaceTrack)
                setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
            }
        }
        titleRow.addView(latencyBadgeTv, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = NativeUi.dp(context, 8f)
        })
        header.addView(titleRow)

        safetyTv.apply {
            setTextColor(scheme.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, NativeUi.dp(context, 2f), 0, 0)
            maxLines = 1
            visibility = GONE
        }
        header.addView(safetyTv)

        // 紧凑圆形快捷动作行
        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, NativeUi.dp(context, 10f), 0, 0)
        }
        val exitBtn = makeRoundQuickAction(SessionIcons.Glyph.EXIT, R.string.drawer_exit_remote, danger = true) {
            close()
            onRequestExit()
        }.first
        val rotateBtn = makeRoundQuickAction(SessionIcons.Glyph.ROTATE, R.string.drawer_rotate) {
            close()
            onRotate()
        }.first
        val audioPair = makeRoundQuickAction(SessionIcons.Glyph.AUDIO_ON, R.string.drawer_audio) {
            session.setAudio(!session.audioOn.value)
            refreshHeader()
            if (activeTab == Tab.MEDIA) rebuildContent()
        }
        quickAudioBtn = audioPair.first
        quickAudioIcon = audioPair.second
        val privacyPair = makeRoundQuickAction(SessionIcons.Glyph.PRIVACY, R.string.drawer_privacy) {
            val st = session.privacyState.value
            if (st == null || !st.usable || !session.canControl.value) {
                Toast.makeText(context, R.string.radial_unavailable_privacy, Toast.LENGTH_SHORT).show()
            } else {
                session.setPrivacy(!st.active)
                refreshHeader()
                if (activeTab == Tab.MEDIA) rebuildContent()
            }
        }
        quickPrivacyBtn = privacyPair.first
        quickPrivacyIcon = privacyPair.second
        val reconnectBtn = makeRoundQuickAction(SessionIcons.Glyph.REFRESH, R.string.drawer_reconnect) {
            session.retryNow()
            Toast.makeText(context, R.string.drawer_reconnect, Toast.LENGTH_SHORT).show()
        }.first

        listOf(exitBtn, rotateBtn, quickAudioBtn, quickPrivacyBtn, reconnectBtn).forEach { v ->
            quickRow.addView(v, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        header.addView(quickRow)
        mainCol.addView(header, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        mainCol.addView(headerDivider, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, NativeUi.dp(context, 1f).coerceAtLeast(1)))

        contentHost.apply {
            orientation = LinearLayout.VERTICAL
            val hp = NativeUi.dp(context, 14f)
            setPadding(hp, NativeUi.dp(context, 10f), hp, NativeUi.dp(context, 24f))
        }
        contentScroll.apply {
            isVerticalScrollBarEnabled = true
            isFillViewport = false
            addView(contentHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        mainCol.addView(contentScroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        addView(drawerCard, LayoutParams(drawerTargetWidth(), LayoutParams.MATCH_PARENT))
        applyTheme(true)
        applySideLayout()
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        theme = MotionPresets.componentThemeFor(dark)
        scrim.setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (dark) 0.60f else 0.25f))
        drawerCard.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(scheme.surface)
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        railCol.setBackgroundColor(scheme.background)
        railCloseDivider.setBackgroundColor(scheme.border)
        header.setBackgroundColor(scheme.surface)
        headerDivider.setBackgroundColor(scheme.border)
        sideDivider.setBackgroundColor(scheme.border)
        deviceTitleTv.setTextColor(scheme.textPrimary)
        safetyTv.setTextColor(scheme.textSecondary)
        latencyBadgeTv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 999f)
            setColor(scheme.surfaceTrack)
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        updateRailCloseButton()
        updateRailHighlight()
        refreshQuickActionStyles()
        refreshHeader()
        if (isOpen) rebuildContent()
    }

    private fun updateRailCloseButton() {
        val iconRes = if (atEnd) R.drawable.ic_chevron_right else R.drawable.ic_chevron_left
        val d = checkNotNull(ContextCompat.getDrawable(context, iconRes)).mutate()
        DrawableCompat.setTint(d, scheme.textPrimary)
        railCloseIcon.background = d
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 12f)
            setColor(Color.WHITE)
        }
        val base = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 12f)
            setColor(Color.TRANSPARENT)
        }
        railCloseBtn.background = RippleDrawable(
            ColorStateList.valueOf(QingwanPalette.withAlpha(scheme.accent, if (scheme.dark) 0.24f else 0.16f)),
            base,
            mask,
        )
    }

    private fun refreshQuickActionStyles() {
        for (ref in quickActionRefs) {
            ref.circle.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (ref.danger) scheme.dangerSurface else scheme.surfaceTrack)
                setStroke(
                    NativeUi.dp(context, 1f).coerceAtLeast(1),
                    if (ref.danger) QingwanPalette.withAlpha(scheme.danger, 0.55f) else scheme.border,
                )
            }
            ref.icon.background = SessionIcons.get(
                context,
                ref.glyph,
                if (ref.danger) scheme.danger else scheme.textPrimary,
                18f,
            )
            ref.label.setTextColor(if (ref.danger) scheme.danger else scheme.textSecondary)
        }
    }

    fun isOpen(): Boolean = isOpen

    fun setSide(atEnd: Boolean) {
        if (this.atEnd == atEnd) return
        this.atEnd = atEnd
        applySideLayout()
        applySlideTransform()
    }

    fun setSafeArea(left: Int, top: Int, right: Int, bottom: Int) {
        safeLeft = left
        safeTop = top
        safeRight = right
        safeBottom = bottom
        railCol.setPadding(0, top + NativeUi.dp(context, 10f), 0, bottom + NativeUi.dp(context, 10f))
        mainCol.setPadding(0, top, 0, bottom)
        applySideLayout()
    }

    fun open(initialTab: Tab? = null) {
        if (initialTab != null) activeTab = initialTab
        refreshHeader()
        updateRailHighlight()
        rebuildContent()
        isOpen = true
        visibility = VISIBLE
        isClickable = true
        drawerCard.layoutParams = drawerCard.layoutParams.apply {
            width = drawerTargetWidth()
        }
        applySideLayout()
        onOpenStateChanged(true)
        slideSpring.animateTo(1f)
    }

    fun close(initialVelocity: Float? = null) {
        if (!isOpen && visibility == GONE) return
        isOpen = false
        isClickable = false
        onOpenStateChanged(false)
        slideSpring.animateTo(0f, initialVelocity)
    }

    override fun onDetachedFromWindow() {
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    private fun ensureVelocityTracker(): VelocityTracker =
        velocityTracker ?: VelocityTracker.obtain().also { velocityTracker = it }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun isPointInView(view: View, rawX: Float, rawY: Float): Boolean {
        view.getLocationOnScreen(hitLocBuf)
        val l = hitLocBuf[0].toFloat()
        val t = hitLocBuf[1].toFloat()
        return rawX >= l && rawX <= l + view.width && rawY >= t && rawY <= t + view.height
    }

    private fun isTouchInsideHorizontalControl(view: View, rawX: Float, rawY: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view is SeekBar || view is ChoiceRail) {
            return isPointInView(view, rawX, rawY)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (isTouchInsideHorizontalControl(view.getChildAt(i), rawX, rawY)) return true
            }
        }
        return false
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (!isOpen) return super.onInterceptTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragActive = false
                if (!isPointInView(drawerCard, ev.rawX, ev.rawY)) {
                    dragBlockedByControl = true
                    return false
                }
                dragBlockedByControl = isTouchInsideHorizontalControl(drawerCard, ev.rawX, ev.rawY)
                dragDownX = ev.rawX
                dragDownY = ev.rawY
                if (!dragBlockedByControl) {
                    val vt = ensureVelocityTracker()
                    vt.clear()
                    vt.addMovement(ev)
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragBlockedByControl) return false
                ensureVelocityTracker().addMovement(ev)
                val dx = ev.rawX - dragDownX
                val dy = ev.rawY - dragDownY
                val outwardDx = if (atEnd) dx else -dx
                if (outwardDx > dragTouchSlop && abs(dx) > abs(dy) * 1.25f) {
                    dragActive = true
                    dragAnchorX = ev.rawX
                    dragStartProgress = slideProgress.coerceIn(0f, 1f)
                    slideSpring.stop()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragActive = false
                dragBlockedByControl = false
                recycleVelocityTracker()
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragActive) return super.onTouchEvent(ev)
        ensureVelocityTracker().addMovement(ev)
        val w = (drawerCard.width.takeIf { it > 0 } ?: drawerWidthPx).toFloat().coerceAtLeast(1f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val outwardDx = if (atEnd) ev.rawX - dragAnchorX else dragAnchorX - ev.rawX
                slideProgress = (dragStartProgress - outwardDx / w).coerceIn(0f, 1f)
                applySlideTransform()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val vt = ensureVelocityTracker()
                vt.computeCurrentVelocity(1000)
                val vx = vt.xVelocity
                val outwardVelocityPx = if (atEnd) vx else -vx
                val totalOutward = if (atEnd) ev.rawX - dragDownX else dragDownX - ev.rawX
                val progressVelocity = -outwardVelocityPx / w
                dragActive = false
                dragBlockedByControl = false
                recycleVelocityTracker()
                if (totalOutward > w * 0.25f || outwardVelocityPx > dismissVelocityPx) {
                    close(initialVelocity = progressVelocity)
                } else {
                    slideSpring.animateTo(1f, progressVelocity)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragActive = false
                dragBlockedByControl = false
                recycleVelocityTracker()
                if (isOpen) {
                    slideSpring.animateTo(1f)
                } else {
                    slideSpring.animateTo(0f)
                }
                return true
            }
        }
        return true
    }

    fun refreshLive() {
        if (!isOpen) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastHeaderStatsRefreshMs < 250L) return
        lastHeaderStatsRefreshMs = now
        refreshHeader()
        updateStatsSummaryText()
    }

    fun notifyStateChanged() {
        if (!isOpen) return
        refreshHeader()
        rebuildContent()
    }

    /** 纵向滚动优先容器：防止 LensButton / ChoiceRail 抢占纵向滑动，同时保留横向 SeekBar 拖动。 */
    private class DrawerScrollView(context: Context) : ScrollView(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var touchOnSeekBar = false
        private var seekBarHorizontalLock = false
        private val locBuf = IntArray(2)

        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            // 仅在明确横向拖动 SeekBar 时锁定不拦截；普通按钮按压态允许父容器随时接管纵向翻页
            if (disallowIntercept && !seekBarHorizontalLock) {
                return
            }
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    touchOnSeekBar = isTouchInsideSeekBar(this, ev.rawX, ev.rawY)
                    seekBarHorizontalLock = false
                    return super.onInterceptTouchEvent(ev)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(ev.x - downX)
                    val dy = abs(ev.y - downY)
                    if (touchOnSeekBar && !seekBarHorizontalLock && dx > touchSlop && dx > dy) {
                        seekBarHorizontalLock = true
                        super.requestDisallowInterceptTouchEvent(true)
                        return false
                    }
                    if (seekBarHorizontalLock) {
                        return false
                    }
                    if (dy > touchSlop && dy > dx * 1.15f) {
                        // 强制接管滚动并让下层按钮收到 ACTION_CANCEL 释放按压态
                        super.onInterceptTouchEvent(ev)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touchOnSeekBar = false
                    seekBarHorizontalLock = false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        private fun isTouchInsideSeekBar(view: View, rawX: Float, rawY: Float): Boolean {
            if (view.visibility != View.VISIBLE) return false
            if (view is SeekBar) {
                view.getLocationOnScreen(locBuf)
                val l = locBuf[0].toFloat()
                val t = locBuf[1].toFloat()
                return rawX >= l && rawX <= l + view.width && rawY >= t && rawY <= t + view.height
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    if (isTouchInsideSeekBar(view.getChildAt(i), rawX, rawY)) return true
                }
            }
            return false
        }
    }

    private fun drawerTargetWidth(): Int {
        val screenW = resources.displayMetrics.widthPixels
        val isPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val desired = if (isPortrait) NativeUi.dp(context, 376f) else NativeUi.dp(context, 344f)
        val margin = NativeUi.dp(context, if (isPortrait) 20f else 28f)
        val maxW = (screenW - margin).coerceAtLeast(NativeUi.dp(context, 260f))
        drawerWidthPx = desired.coerceAtMost(maxW)
        return drawerWidthPx
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val targetW = drawerTargetWidth()
        if (drawerCard.layoutParams.width != targetW) {
            drawerCard.layoutParams = drawerCard.layoutParams.apply { width = targetW }
        }
        applySideLayout()
        applySlideTransform()
    }

    private fun applySideLayout() {
        drawerCard.removeAllViews()
        val lp = drawerCard.layoutParams as LayoutParams
        sideDivider.setBackgroundColor(scheme.border)
        if (atEnd) {
            lp.gravity = Gravity.END
            lp.rightMargin = 0
            lp.leftMargin = 0
            mainCol.setPadding(0, safeTop, 0, safeBottom)
            railCol.setPadding(0, safeTop + NativeUi.dp(context, 10f), safeRight, safeBottom + NativeUi.dp(context, 10f))
            drawerCard.addView(mainCol, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            drawerCard.addView(sideDivider, LinearLayout.LayoutParams(NativeUi.dp(context, 1f).coerceAtLeast(1), LayoutParams.MATCH_PARENT))
            drawerCard.addView(railCol, LinearLayout.LayoutParams(NativeUi.dp(context, 64f) + safeRight, LayoutParams.MATCH_PARENT))
        } else {
            lp.gravity = Gravity.START
            lp.leftMargin = 0
            lp.rightMargin = 0
            railCol.setPadding(safeLeft, safeTop + NativeUi.dp(context, 10f), 0, safeBottom + NativeUi.dp(context, 10f))
            mainCol.setPadding(0, safeTop, 0, safeBottom)
            drawerCard.addView(railCol, LinearLayout.LayoutParams(NativeUi.dp(context, 64f) + safeLeft, LayoutParams.MATCH_PARENT))
            drawerCard.addView(sideDivider, LinearLayout.LayoutParams(NativeUi.dp(context, 1f).coerceAtLeast(1), LayoutParams.MATCH_PARENT))
            drawerCard.addView(mainCol, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        drawerCard.layoutParams = lp
        updateRailCloseButton()
    }

    private fun applySlideTransform() {
        val w = (drawerCard.width.takeIf { it > 0 } ?: drawerWidthPx).toFloat()
        val dir = if (atEnd) 1f else -1f
        drawerCard.translationX = dir * (1f - slideProgress) * w
        scrim.alpha = slideProgress.coerceIn(0f, 1f)
    }

    private fun selectTab(tab: Tab) {
        if (activeTab == tab) return
        activeTab = tab
        updateRailHighlight()
        rebuildContent()
        contentScroll.scrollTo(0, 0)
    }

    private fun updateRailHighlight() {
        for ((tab, btn) in railButtons) {
            val selected = tab == activeTab
            val bgColor = if (selected) scheme.railLens else Color.TRANSPARENT
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(context, 12f)
                setColor(bgColor)
            }
            railIndicators[tab]?.apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = NativeUi.dpf(context, 3f)
                    setColor(scheme.accent)
                }
                visibility = if (selected) VISIBLE else INVISIBLE
            }
            railIcons[tab]?.background?.mutate()?.setTint(if (selected) scheme.accent else scheme.textSecondary)
            railLabels[tab]?.setTextColor(if (selected) scheme.accent else scheme.textSecondary)
        }
    }

    private fun refreshHeader() {
        val name = session.hostName.value.ifBlank { Code.format(session.code) }
        deviceTitleTv.text = name
        val rtt = session.stats.value?.rttMs?.roundToInt()
        latencyBadgeTv.text = if (rtt != null) "${rtt}ms" else "-- ms"
        latencyBadgeTv.setTextColor(
            when {
                rtt == null -> scheme.textSecondary
                rtt < 60 -> scheme.good
                rtt < 120 -> scheme.warn
                else -> scheme.danger
            },
        )
        val safety = session.safety.value
        if (!safety.isNullOrBlank()) {
            safetyTv.text = context.getString(R.string.session_safety, safety)
            safetyTv.visibility = VISIBLE
        } else {
            safetyTv.visibility = GONE
        }

        val audioOn = session.audioOn.value
        quickAudioIcon?.background = SessionIcons.get(
            context,
            if (audioOn) SessionIcons.Glyph.AUDIO_ON else SessionIcons.Glyph.AUDIO_OFF,
            if (audioOn) scheme.accent else scheme.textSecondary,
            18f,
        )
        quickAudioBtn.alpha = 1f

        val priv = session.privacyState.value
        val privUsable = priv != null && priv.usable && session.canControl.value
        val privActive = priv?.active == true
        quickPrivacyIcon?.background?.mutate()?.setTint(
            when {
                privActive -> scheme.accent
                privUsable -> scheme.textPrimary
                else -> QingwanPalette.withAlpha(scheme.textSecondary, 0.4f)
            },
        )
        quickPrivacyBtn.alpha = if (privUsable) 1f else 0.45f
    }

    private fun updateStatsSummaryText() {
        val tv = lastDynamicSummaryTv ?: return
        val st = session.stats.value
        val video = session.videoSize.value
        val enc = session.encoder.value
        val parts = listOfNotNull(
            enc?.codec?.label,
            (video ?: st?.takeIf { it.width > 0 }?.let { it.width to it.height })?.let { "${it.first}×${it.second}" },
            st?.let { "${it.fps.roundToInt()} fps" },
            st?.let { if (it.kbps >= 1000) "%.1f Mbps".format(Locale.US, it.kbps / 1000) else "${it.kbps.roundToInt()} kbps" },
            st?.takeIf { it.width > 0 }?.let { context.getString(if (it.direct) R.string.path_direct else R.string.path_relayed) },
        )
        tv.text = parts.joinToString(" · ").ifEmpty { Code.format(session.code) }
    }

    private fun makeRoundQuickAction(
        glyph: SessionIcons.Glyph,
        labelRes: Int,
        danger: Boolean = false,
        onClick: () -> Unit,
    ): Pair<FrameLayout, View> {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val circle = FrameLayout(context).apply {
            val sz = NativeUi.dp(context, 40f)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (danger) scheme.dangerSurface else scheme.surfaceTrack)
                setStroke(
                    NativeUi.dp(context, 1f).coerceAtLeast(1),
                    if (danger) QingwanPalette.withAlpha(scheme.danger, 0.55f) else scheme.border,
                )
            }
        }
        val icon = View(context).apply {
            background = SessionIcons.get(context, glyph, if (danger) scheme.danger else scheme.textPrimary, 18f)
        }
        circle.addView(icon, LayoutParams(NativeUi.dp(context, 18f), NativeUi.dp(context, 18f), Gravity.CENTER))
        col.addView(circle)
        val tv = NativeUi.makeText(
            context,
            context.getString(labelRes),
            10.5f,
            if (danger) scheme.danger else scheme.textSecondary,
            bold = danger,
            maxLines = 1,
        ).apply {
            gravity = Gravity.CENTER
        }
        col.addView(tv, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = NativeUi.dp(context, 4f)
        })
        val wrap = FrameLayout(context).apply {
            addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        quickActionRefs += QuickActionRef(glyph, danger, circle, icon, tv)
        return wrap to icon
    }

    private fun rebuildContent() {
        contentHost.removeAllViews()
        lastDynamicSummaryTv = null
        val s = app.settings.value
        val os = session.os
        when (activeTab) {
            Tab.COMMON -> buildCommonTab(s)
            Tab.MEDIA -> buildMediaTab(s, os)
            Tab.CONTROLS -> buildControlsTab(s, os)
            Tab.SHORTCUTS -> buildShortcutsTab(os)
            Tab.HELP -> buildHelpTab(s, os)
        }
    }

    private fun buildCommonTab(s: Settings) {
        val ctx = context
        if (!session.viewOnly && !session.canControl.value) {
            val banner = WatchOnlyPillView(ctx) {
                session.requestControlUpgrade()
                Toast.makeText(ctx, R.string.control_upgrade_requested, Toast.LENGTH_SHORT).show()
            }.apply { applyTheme(scheme.dark) }
            contentHost.addView(banner, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = NativeUi.dp(ctx, 10f)
            })
        }

        val summaryCard = makeSectionCard()
        val summaryTv = NativeUi.makeText(ctx, "", 12f, scheme.textSecondary, mono = true)
        lastDynamicSummaryTv = summaryTv
        summaryCard.addView(summaryTv)
        updateStatsSummaryText()
        contentHost.addView(summaryCard)

        // 键盘快捷入口
        if (session.canControl.value) {
            addLabel(ctx.getString(R.string.menu_keyboard))
            val kbRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val imeBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.kb_tab_ime), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                close()
                onOpenKeyboard(KeyboardPanelMode.IME)
            }
            val pcBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.kb_tab_pc), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                close()
                onOpenKeyboard(KeyboardPanelMode.PC_KEYBOARD)
            }
            kbRow.addView(imeBtn, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = NativeUi.dp(ctx, 8f) })
            kbRow.addView(pcBtn, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            contentHost.addView(kbRow)
        }

        // OSD 3 档切换（关 / 简 / 详）
        addLabel(ctx.getString(R.string.stats_mode_label))
        val osdModes = StatsMode.entries
        val osdRail = ChoiceRail(ctx, *osdModes.map { SessionLabels.statsModeLabel(ctx, it) }.toTypedArray()).apply {
            NativeUi.styleSegmentedRail(this, scheme, theme)
            select(osdModes.indexOf(s.effectiveStatsMode()).coerceAtLeast(0), false)
            onChange { idx ->
                val mode = osdModes[idx]
                app.updateSettings { it.withStatsMode(mode) }
            }
        }
        contentHost.addView(osdRail, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, NativeUi.dp(ctx, 42f)))

        // 屏幕方向
        addLabel(ctx.getString(R.string.orientation_mode))
        val oriFlow = NativeUi.ChipFlowLayout(ctx, 8f, 8f)
        OrientationMode.entries.forEach { mode ->
            val chip = NativeUi.makeChipButton(ctx, orientationModeName(ctx, mode), scheme, theme, selected = s.orientationMode == mode) {
                onSelectOrientation(mode)
                rebuildContent()
            }
            oriFlow.addView(chip)
        }
        contentHost.addView(oriFlow)
        contentHost.addView(NativeUi.makeText(ctx, ctx.getString(orientationModeDescRes(s.orientationMode)), 11.5f, scheme.textSecondary).apply {
            setPadding(0, NativeUi.dp(ctx, 4f), 0, 0)
        })

        // 缩放复位
        if (remoteView.zoomed) {
            contentHost.addView(
                NativeUi.makeButton(ctx, ctx.getString(R.string.menu_fit), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
                    remoteView.fit()
                    close()
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    topMargin = NativeUi.dp(ctx, 12f)
                },
            )
        }

        // 画质预设
        addLabel(ctx.getString(R.string.menu_quality))
        val q = session.quality.value
        val curPreset = Preset.match(q)
        val presetFlow = NativeUi.ChipFlowLayout(ctx, 8f, 8f)
        Preset.entries.forEach { p ->
            val chip = NativeUi.makeChipButton(ctx, presetName(ctx, p), scheme, theme, selected = curPreset == p) {
                session.setQuality(p.quality(q.codec))
                rebuildContent()
            }
            presetFlow.addView(chip)
        }
        contentHost.addView(presetFlow)
    }

    private fun buildMediaTab(s: Settings, os: OsKind) {
        val ctx = context
        val card = makeSectionCard()
        val audioOn = session.audioOn.value
        card.addView(makeSwitchRow(ctx.getString(R.string.play_audio), ctx.getString(R.string.play_audio_desc), audioOn) { v ->
            session.setAudio(v)
            refreshHeader()
            rebuildContent()
        })
        card.addView(NativeUi.makeDivider(ctx, scheme, 0f))
        card.addView(makeSwitchRow(ctx.getString(R.string.av_sync), ctx.getString(R.string.av_sync_desc), session.avSyncOn.value, enabled = audioOn) { v ->
            session.setAvSync(v)
        })
        contentHost.addView(card)

        // 画质与编码
        addLabel(ctx.getString(R.string.menu_quality))
        val qCard = makeSectionCard()
        val q = session.quality.value
        val curPreset = Preset.match(q)
        val presetFlow = NativeUi.ChipFlowLayout(ctx, 8f, 8f)
        Preset.entries.forEach { p ->
            presetFlow.addView(
                NativeUi.makeChipButton(ctx, presetName(ctx, p), scheme, theme, selected = curPreset == p) {
                    session.setQuality(p.quality(q.codec))
                    rebuildContent()
                },
            )
        }
        qCard.addView(presetFlow)

        // 码率滑杆
        val brHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, NativeUi.dp(ctx, 12f), 0, 0)
        }
        brHeader.addView(NativeUi.makeText(ctx, ctx.getString(R.string.quality_bitrate), 12.5f, scheme.textSecondary, bold = true), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val brVal = NativeUi.makeText(ctx, Quality.formatKbps(q.kbps), 12.5f, scheme.accent, bold = true, mono = true)
        brHeader.addView(brVal)
        qCard.addView(brHeader)
        val brSlider = Level(ctx).apply {
            deferToScroll(true)
            max = 100
            progress = Quality.kbpsToSlider(q.kbps).roundToInt().coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) brVal.text = Quality.formatKbps(Quality.sliderToKbps(progress.toFloat()))
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    session.setQuality(session.quality.value.copy(kbps = Quality.sliderToKbps((seekBar?.progress ?: 0).toFloat())))
                }
            })
        }
        qCard.addView(brSlider, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // 分辨率 & 帧率
        val resFlow = NativeUi.ChipFlowLayout(ctx, 6f, 6f)
        val resChoices = listOf(0 to ctx.getString(R.string.quality_native), 720 to "720p", 1080 to "1080p", 1440 to "1440p", 2160 to "4K")
        resChoices.forEach { (ms, label) ->
            resFlow.addView(NativeUi.makeChipButton(ctx, label, scheme, theme, selected = q.maxShort == ms) {
                session.setQuality(q.copy(maxShort = ms))
                rebuildContent()
            })
        }
        qCard.addView(resFlow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = NativeUi.dp(ctx, 6f) })

        val fpsOptions = listOf(30, 60, 90, 120)
        val fpsRail = ChoiceRail(ctx, *fpsOptions.map { "${it}fps" }.toTypedArray()).apply {
            NativeUi.styleSegmentedRail(this, scheme, theme)
            select(fpsOptions.indexOfFirst { it >= q.fps }.coerceAtLeast(0), false)
            onChange { idx ->
                session.setQuality(session.quality.value.copy(fps = fpsOptions[idx]))
            }
        }
        qCard.addView(fpsRail, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, NativeUi.dp(ctx, 38f)).apply { topMargin = NativeUi.dp(ctx, 10f) })

        qCard.addView(makeSwitchRow(ctx.getString(R.string.quality_adaptive), null, q.adaptive) { v ->
            session.setQuality(session.quality.value.copy(adaptive = v))
        })

        // 编码格式
        val usable = session.usableCodecs().reversed()
        val chosenCodec = Codec.fromWire(s.codec)?.takeIf { it in usable }
        val codecFlow = NativeUi.ChipFlowLayout(ctx, 6f, 6f)
        codecFlow.addView(NativeUi.makeChipButton(ctx, ctx.getString(R.string.codec_auto), scheme, theme, selected = chosenCodec == null) {
            session.setCodec(null)
            rebuildContent()
        })
        usable.forEach { c ->
            codecFlow.addView(NativeUi.makeChipButton(ctx, c.label, scheme, theme, selected = chosenCodec == c) {
                session.setCodec(c)
                rebuildContent()
            })
        }
        qCard.addView(codecFlow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = NativeUi.dp(ctx, 6f) })

        session.encoder.value?.let { e ->
            qCard.addView(
                NativeUi.makeText(
                    ctx,
                    ctx.getString(R.string.encoder_info, e.codec.label, e.width, e.height, e.name, ctx.getString(if (e.hardware) R.string.hardware else R.string.software)),
                    11f,
                    scheme.textSecondary,
                ).apply { setPadding(0, NativeUi.dp(ctx, 8f), 0, 0) },
            )
        }
        contentHost.addView(qCard)

        // 多显示器切换
        val displays = session.displays.value
        if (displays.size > 1) {
            addLabel(ctx.getString(R.string.menu_displays))
            val dCard = makeSectionCard()
            val cur = session.currentDisplay.value
            displays.forEachIndexed { idx, d ->
                if (idx > 0) dCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
                val label = ctx.getString(R.string.display_n, d.index + 1) +
                    (if (d.primary) " · " + ctx.getString(R.string.display_primary) else "") +
                    "  (${d.width}×${d.height})"
                val row = NativeUi.makeOptionRow(ctx, label, OptionRow.Kind.RADIO, scheme, theme, checked = d.index == cur) {
                    session.selectDisplay(d.index)
                    close()
                }
                row.setOnClickListener {
                    session.selectDisplay(d.index)
                    close()
                }
                dCard.addView(row)
            }
            contentHost.addView(dCard)
        }

        // 防窥模式
        val priv = session.privacyState.value
        if (priv != null) {
            addLabel(ctx.getString(R.string.privacy_toggle))
            val pCard = makeSectionCard()
            val mac = os == OsKind.MAC
            val hint = when (priv) {
                PrivacyState.UNAVAILABLE -> ctx.getString(if (mac) R.string.privacy_unavailable_mac else R.string.privacy_unavailable)
                PrivacyState.NOT_ALLOWED -> ctx.getString(R.string.privacy_not_allowed)
                PrivacyState.STARTING -> ctx.getString(if (mac) R.string.privacy_starting_mac else R.string.privacy_starting)
                PrivacyState.ON -> ctx.getString(R.string.privacy_on)
                PrivacyState.FAILED -> ctx.getString(R.string.privacy_failed, session.privacyDetail.value ?: "—")
                PrivacyState.OFF -> ctx.getString(if (mac) R.string.privacy_off_mac else R.string.privacy_off)
            }
            pCard.addView(
                makeSwitchRow(ctx.getString(R.string.privacy_toggle), hint, priv.active, enabled = priv.usable && session.canControl.value) { v ->
                    session.setPrivacy(v)
                    refreshHeader()
                    rebuildContent()
                },
            )
            contentHost.addView(pCard)
        }
    }

    private fun buildControlsTab(s: Settings, os: OsKind) {
        val ctx = context
        // 操作模式
        val modeRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val tp = isTrackpadMode()
        modeRow.addView(makeModeCard(SessionIcons.Glyph.MOUSE, R.string.mode_trackpad, R.string.mode_trackpad_short, tp) {
            onSelectTouchUiMode(true)
            rebuildContent()
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = NativeUi.dp(ctx, 8f) })
        modeRow.addView(makeModeCard(SessionIcons.Glyph.TOUCH, R.string.mode_touch, if (os == OsKind.ANDROID) R.string.mode_touch_phone_short else R.string.mode_touch_short, !tp) {
            onSelectTouchUiMode(false)
            rebuildContent()
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        contentHost.addView(modeRow)

        val optCard = makeSectionCard()
        val lockable = os != OsKind.ANDROID && os != OsKind.IOS
        if (lockable) {
            optCard.addView(makeSwitchRow(ctx.getString(if (session.mouseLock.value) R.string.menu_mouse_lock_on else R.string.menu_mouse_lock_off), ctx.getString(R.string.menu_mouse_lock_desc), session.mouseLock.value) { v ->
                session.mouseLock.value = v
                rebuildContent()
            })
            optCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
        }
        optCard.addView(makeSwitchRow(ctx.getString(R.string.local_cursor), ctx.getString(R.string.local_cursor_desc), s.localCursor) { v ->
            app.updateSettings { it.copy(localCursor = v) }
        })
        optCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
        optCard.addView(makeSwitchRow(ctx.getString(R.string.cursor_feedback), ctx.getString(R.string.cursor_feedback_desc), s.cursorFeedback) { v ->
            app.updateSettings { it.copy(cursorFeedback = v) }
        })
        optCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
        optCard.addView(makeSwitchRow(ctx.getString(R.string.virtual_mouse_bar), ctx.getString(R.string.virtual_mouse_bar_desc), s.virtualMouseBar) { v ->
            app.updateSettings { it.copy(virtualMouseBar = v) }
        })
        contentHost.addView(optCard)

        // 扇形 3 扇区自定义
        addLabel(ctx.getString(R.string.drawer_radial_section))
        val radCard = makeSectionCard()
        radCard.addView(NativeUi.makeText(ctx, ctx.getString(R.string.drawer_radial_desc), 11.5f, scheme.textSecondary).apply {
            setPadding(0, 0, 0, NativeUi.dp(ctx, 8f))
        })
        radCard.addView(makeRadialSlotRow(R.string.radial_slot_up, s.radialUp) { picked ->
            app.updateSettings { it.copy(radialUp = picked) }
            rebuildContent()
        })
        radCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
        radCard.addView(makeRadialSlotRow(R.string.radial_slot_mid, s.radialMid) { picked ->
            app.updateSettings { it.copy(radialMid = picked) }
            rebuildContent()
        })
        radCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
        radCard.addView(makeRadialSlotRow(R.string.radial_slot_down, s.radialDown) { picked ->
            app.updateSettings { it.copy(radialDown = picked) }
            rebuildContent()
        })
        contentHost.addView(radCard)

        // 滚轮与触控滚动
        addLabel(ctx.getString(R.string.scroll_section_mouse))
        val wheelCard = makeSectionCard()
        wheelCard.addView(makePercentSlider(ctx.getString(R.string.wheel_speed), s.wheelSpeed, Settings.WHEEL_SPEED_MIN, Settings.WHEEL_SPEED_MAX, Settings.WHEEL_SPEED_STEP) { v ->
            app.updateSettings { it.copy(wheelSpeed = v) }
        })
        val wModes = WheelMode.entries
        val wRail = ChoiceRail(ctx, *wModes.map { wheelModeName(ctx, it) }.toTypedArray()).apply {
            NativeUi.styleSegmentedRail(this, scheme, theme)
            select(wModes.indexOf(s.wheelMode).coerceAtLeast(0), false)
            onChange { idx -> app.updateSettings { it.copy(wheelMode = wModes[idx]) } }
        }
        wheelCard.addView(wRail, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, NativeUi.dp(ctx, 38f)).apply { topMargin = NativeUi.dp(ctx, 6f) })
        wheelCard.addView(makeSwitchRow(ctx.getString(R.string.smooth_wheel), ctx.getString(R.string.smooth_wheel_desc), s.smoothWheel) { v ->
            app.updateSettings { it.copy(smoothWheel = v) }
        })
        wheelCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
        wheelCard.addView(makeSwitchRow(ctx.getString(R.string.reverse_wheel), ctx.getString(R.string.reverse_wheel_desc), s.reverseWheel) { v ->
            app.updateSettings { it.copy(reverseWheel = v) }
        })
        contentHost.addView(wheelCard)

        addLabel(ctx.getString(R.string.scroll_section_touch))
        val tsCard = makeSectionCard()
        val maxTouchPct = Gestures.maxScrollPercent(resources.displayMetrics.density, Settings.TOUCH_SCROLL_STEP)
        tsCard.addView(makePercentSlider(ctx.getString(R.string.touch_scroll_speed), s.touchScrollSpeed, Settings.TOUCH_SCROLL_MIN, maxTouchPct, Settings.TOUCH_SCROLL_STEP) { v ->
            app.updateSettings { it.copy(touchScrollSpeed = v) }
        })
        tsCard.addView(makeSwitchRow(ctx.getString(R.string.touch_scroll_fling), ctx.getString(R.string.touch_scroll_fling_desc), s.touchScrollFling) { v ->
            app.updateSettings { it.copy(touchScrollFling = v) }
        })
        contentHost.addView(tsCard)
    }

    private fun buildShortcutsTab(os: OsKind) {
        val ctx = context
        val clipCard = makeSectionCard()
        clipCard.addView(makeClickRow(ctx.getString(R.string.clipboard_send), ctx.getString(R.string.clipboard_send_desc)) {
            val t = app.clipboard.read()
            if (t.isNullOrEmpty()) {
                Toast.makeText(ctx, R.string.problem_no_clipboard_text, Toast.LENGTH_SHORT).show()
            } else {
                session.sendClipboard(t)
                Toast.makeText(ctx, R.string.clipboard_sent, Toast.LENGTH_SHORT).show()
                close()
            }
        })
        clipCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
        clipCard.addView(makeClickRow(ctx.getString(R.string.clipboard_type), ctx.getString(R.string.clipboard_type_desc)) {
            val t = app.clipboard.read()
            if (t.isNullOrEmpty()) {
                Toast.makeText(ctx, R.string.problem_no_clipboard_text, Toast.LENGTH_SHORT).show()
            } else {
                session.typeText(t)
                close()
            }
        })
        contentHost.addView(clipCard)

        val actions = session.hello.value?.actions ?: emptyList()
        if (actions.isNotEmpty()) {
            addLabel(ctx.getString(R.string.menu_shortcuts))
            val aCard = makeSectionCard()
            actions.forEachIndexed { idx, a ->
                if (idx > 0) aCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
                aCard.addView(makeClickRow(SessionLabels.systemActionLabel(ctx, a), null) {
                    session.system(a)
                    close()
                })
            }
            contentHost.addView(aCard)
        } else {
            if (os == OsKind.MAC) {
                val macCard = makeSectionCard()
                macCard.addView(makeSwitchRow(ctx.getString(R.string.swap_ctrl_command), ctx.getString(R.string.swap_ctrl_command_desc), session.swapCtrlCommand.value) { v ->
                    session.setSwapCtrlCommand(v)
                })
                contentHost.addView(macCard)
            }
            // 唯一快捷键区块：直接读写 Settings.shortcuts（含默认常用项），与输入法横条 100% 互通
            val customHeader = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(NativeUi.dp(ctx, 2f), NativeUi.dp(ctx, 12f), 0, NativeUi.dp(ctx, 6f))
            }
            customHeader.addView(
                NativeUi.makeText(ctx, ctx.getString(R.string.menu_shortcuts), 12f, scheme.accent, bold = true),
                LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
            )
            val restoreBtn = TextView(ctx).apply {
                text = ctx.getString(R.string.shortcuts_restore_defaults)
                setTextColor(scheme.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(NativeUi.dp(ctx, 8f), NativeUi.dp(ctx, 5f), NativeUi.dp(ctx, 8f), NativeUi.dp(ctx, 5f))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    app.updateSettings { it.copy(shortcuts = ShortcutItem.DEFAULTS) }
                    Toast.makeText(ctx, R.string.shortcuts_restored, Toast.LENGTH_SHORT).show()
                    rebuildContent()
                }
            }
            customHeader.addView(restoreBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = NativeUi.dp(ctx, 4f)
            })
            val addBtn = TextView(ctx).apply {
                text = ctx.getString(R.string.shortcuts_add_short_plus)
                setTextColor(scheme.onAccent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setPadding(NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 5f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 5f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = NativeUi.dpf(ctx, 999f)
                    setColor(scheme.accent)
                }
                isClickable = true
                isFocusable = true
                setOnClickListener { showShortcutDialog(os, null, -1) }
            }
            customHeader.addView(addBtn)
            contentHost.addView(customHeader)

            val customList = app.settings.value.shortcuts
            val customCard = makeSectionCard()
            if (customList.isEmpty()) {
                customCard.addView(
                    NativeUi.makeText(ctx, ctx.getString(R.string.shortcuts_empty_hint), 12f, scheme.textSecondary).apply {
                        setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 8f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 8f))
                    },
                )
            } else {
                customList.forEachIndexed { idx, item ->
                    if (idx > 0) customCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
                    val row = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 6f), 0, NativeUi.dp(ctx, 6f))
                    }
                    val mainArea = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        isClickable = true
                        isFocusable = true
                        setPadding(0, NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 8f), NativeUi.dp(ctx, 4f))
                        addView(NativeUi.makeText(ctx, item.label, 13.5f, scheme.textPrimary, bold = true, maxLines = 1))
                        val comboSummary = item.keys.joinToString(" + ") { shortcutKeyName(it, os) }
                        val desc = if (item.subtitle.isNotBlank() && item.subtitle != item.label) {
                            "${item.subtitle} · $comboSummary"
                        } else {
                            comboSummary
                        }
                        addView(
                            NativeUi.makeText(ctx, desc, 11f, scheme.textSecondary, mono = true, maxLines = 1).apply {
                                setPadding(0, NativeUi.dp(ctx, 2f), 0, 0)
                            },
                        )
                        setOnClickListener {
                            onSendCombo(item.keys)
                            close()
                        }
                        setOnLongClickListener {
                            showShortcutActionsModal(os, item, idx)
                            true
                        }
                    }
                    row.addView(mainArea, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

                    val editBtn = FrameLayout(ctx).apply {
                        val sz = NativeUi.dp(ctx, 36f)
                        layoutParams = LinearLayout.LayoutParams(sz, sz)
                        isClickable = true
                        isFocusable = true
                        contentDescription = ctx.getString(R.string.shortcuts_edit_title)
                        val icon = checkNotNull(ContextCompat.getDrawable(ctx, R.drawable.ic_edit)).mutate()
                        DrawableCompat.setTint(icon, scheme.textSecondary)
                        val iconView = View(ctx).apply { background = icon }
                        addView(iconView, FrameLayout.LayoutParams(NativeUi.dp(ctx, 18f), NativeUi.dp(ctx, 18f), Gravity.CENTER))
                        setOnClickListener { showShortcutDialog(os, item, idx) }
                    }
                    row.addView(editBtn)
                    customCard.addView(row)
                }
            }
            contentHost.addView(customCard)

            // 屏幕快捷宏按键（无缝挂接现有 GamePage + GameEditor）
            if (os != OsKind.ANDROID && os != OsKind.IOS) {
                addLabel(ctx.getString(R.string.drawer_macro_keys))
                val macroCard = makeSectionCard()
                macroCard.addView(
                    NativeUi.makeText(ctx, ctx.getString(R.string.drawer_macro_desc), 12f, scheme.textSecondary).apply {
                        setPadding(0, 0, 0, NativeUi.dp(ctx, 10f))
                    },
                )
                macroCard.addView(
                    NativeUi.makeButton(
                        ctx,
                        ctx.getString(R.string.drawer_macro_open),
                        scheme,
                        theme,
                        NativeUi.ButtonStyle.SECONDARY,
                        icon = SessionIcons.get(ctx, SessionIcons.Glyph.MACRO, scheme.textPrimary, 18f),
                    ) {
                        close()
                        onOpenMacroSheet()
                    },
                )
                contentHost.addView(macroCard)
            }
        }
    }

    private fun buildHelpTab(s: Settings, os: OsKind) {
        val ctx = context
        val edgeCard = makeSectionCard()
        edgeCard.addView(NativeUi.makeText(ctx, ctx.getString(R.string.drawer_help_edge_title), 13.5f, scheme.textPrimary, bold = true))
        edgeCard.addView(NativeUi.makeText(ctx, ctx.getString(R.string.drawer_help_edge_desc), 12f, scheme.textSecondary).apply {
            setPadding(0, NativeUi.dp(ctx, 4f), 0, 0)
        })
        contentHost.addView(edgeCard)

        val gm = currentGestureMode()
        addLabel(ctx.getString(R.string.menu_help))
        val gCard = makeSectionCard()
        SessionLabels.gestureList(gm).forEachIndexed { idx, (g, a) ->
            if (idx > 0) gCard.addView(NativeUi.makeDivider(ctx, scheme, 0f))
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, NativeUi.dp(ctx, 8f), 0, NativeUi.dp(ctx, 8f))
            }
            row.addView(NativeUi.makeText(ctx, ctx.getString(g), 12.5f, scheme.textPrimary, bold = true), LinearLayout.LayoutParams(NativeUi.dp(ctx, 100f), LayoutParams.WRAP_CONTENT))
            row.addView(NativeUi.makeText(ctx, ctx.getString(a), 12.5f, scheme.textSecondary), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            gCard.addView(row)
        }
        contentHost.addView(gCard)

        if (os == OsKind.ANDROID || os == OsKind.IOS) {
            val navCard = makeSectionCard()
            navCard.addView(makeSwitchRow(ctx.getString(R.string.nav_keys), ctx.getString(R.string.nav_keys_desc), s.navKeys) { v ->
                app.updateSettings { it.copy(navKeys = v) }
            })
            contentHost.addView(navCard)
        }
    }

    private fun makeSectionCard(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = NativeUi.dp(context, 12f)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(context, 14f)
                setColor(scheme.background)
                setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
            }
        }
        val lp = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = NativeUi.dp(context, 10f)
        }
        card.layoutParams = lp
        return card
    }

    private fun addLabel(text: String) {
        val tv = NativeUi.makeText(context, text, 12f, scheme.accent, bold = true).apply {
            setPadding(NativeUi.dp(context, 2f), NativeUi.dp(context, 10f), 0, NativeUi.dp(context, 6f))
        }
        contentHost.addView(tv)
    }

    private fun makeSwitchRow(
        title: String,
        desc: String?,
        checked: Boolean,
        enabled: Boolean = true,
        onChange: (Boolean) -> Unit,
    ): LinearLayout {
        val ctx = context
        val row = NativeUi.makeOptionRow(ctx, title, OptionRow.Kind.SWITCH, scheme, theme, checked = checked, onToggle = onChange)
        row.isEnabled = enabled
        val wrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            alpha = if (enabled) 1f else 0.45f
            addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            if (!desc.isNullOrBlank()) {
                addView(NativeUi.makeText(ctx, desc, 11.5f, scheme.textSecondary).apply {
                    setPadding(NativeUi.dp(ctx, 4f), 0, NativeUi.dp(ctx, 8f), NativeUi.dp(ctx, 6f))
                })
            }
        }
        return wrap
    }

    private fun makeClickRow(title: String, desc: String?, onClick: () -> Unit): LinearLayout {
        val ctx = context
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f))
            addView(NativeUi.makeText(ctx, title, 14f, scheme.textPrimary))
            if (!desc.isNullOrBlank()) {
                addView(NativeUi.makeText(ctx, desc, 11.5f, scheme.textSecondary).apply {
                    setPadding(0, NativeUi.dp(ctx, 2f), 0, 0)
                })
            }
            setOnClickListener { onClick() }
        }
    }

    private fun makeModeCard(
        glyph: SessionIcons.Glyph,
        titleRes: Int,
        descRes: Int,
        selected: Boolean,
        onClick: () -> Unit,
    ): LensButton {
        val ctx = context
        val btn = LensButton(ctx).apply {
            applyTheme(theme)
            setMotionTheme(MotionPresets.briskMotionTheme)
            corners(12f)
            val bg = if (selected) scheme.activeSurface else scheme.background
            val activeBg = QingwanPalette.mix(bg, scheme.accent, 0.16f)
            val border = if (selected) scheme.accent else scheme.border
            colors(bg, activeBg, border)
            stroke(border, if (selected) 1.5f else 1f)
            val p = NativeUi.dp(ctx, 12f)
            setPadding(p, p, p, p)
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(View(ctx).apply {
                background = SessionIcons.get(ctx, glyph, if (selected) scheme.accent else scheme.textSecondary, 20f)
            }, LinearLayout.LayoutParams(NativeUi.dp(ctx, 20f), NativeUi.dp(ctx, 20f)))
            col.addView(NativeUi.makeText(ctx, ctx.getString(titleRes), 13.5f, scheme.textPrimary, bold = true).apply {
                setPadding(0, NativeUi.dp(ctx, 6f), 0, 0)
            })
            col.addView(NativeUi.makeText(ctx, ctx.getString(descRes), 11f, scheme.textSecondary, maxLines = 2))
            addView(col, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            setOnClickListener { onClick() }
        }
        return btn
    }

    private fun makeRadialSlotRow(slotRes: Int, current: RadialAction, onPick: (RadialAction) -> Unit): LinearLayout {
        val ctx = context
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 4f), NativeUi.dp(ctx, 10f))
            addView(NativeUi.makeText(ctx, ctx.getString(slotRes), 13.5f, scheme.textPrimary), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(NativeUi.makeText(ctx, SessionLabels.radialLabel(ctx, current), 12.5f, scheme.accent, bold = true))
            setOnClickListener {
                val sheet = FormSheet(rootHost, theme, ctx.getString(slotRes), scheme.surface, scheme.textPrimary, scheme.accent)
                sheet.fitContent(true)
                RadialAction.entries.forEach { act ->
                    sheet.option(SessionLabels.radialLabel(ctx, act), OptionRow.Kind.RADIO, act == current) {
                        sheet.dismiss()
                        onPick(act)
                    }
                }
                sheet.show()
            }
        }
    }

    private fun makePercentSlider(
        label: String,
        value: Int,
        min: Int,
        max: Int,
        step: Int,
        onCommit: (Int) -> Unit,
    ): LinearLayout {
        val ctx = context
        val wrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(NativeUi.makeText(ctx, label, 13f, scheme.textPrimary), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val valTv = NativeUi.makeText(ctx, ctx.getString(R.string.percent, value.coerceIn(min, max)), 12.5f, scheme.accent, bold = true, mono = true)
        top.addView(valTv)
        wrap.addView(top)
        val slider = Level(ctx).apply {
            deferToScroll(true)
            this.max = (max - min).coerceAtLeast(1)
            progress = (value.coerceIn(min, max) - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val snapped = snapPercent((min + progress).toFloat(), min, max, step)
                        valTv.text = ctx.getString(R.string.percent, snapped)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    onCommit(snapPercent((min + (seekBar?.progress ?: 0)).toFloat(), min, max, step))
                }
            })
        }
        wrap.addView(slider, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return wrap
    }

    /** 长按快捷键项弹出原生操作卡片（编辑 / 置顶 / 删除）。 */
    private fun showShortcutActionsModal(os: OsKind, item: ShortcutItem, index: Int) {
        val ctx = rootHost.context
        val overlay = FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val scrim = View(ctx).apply {
            setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (scheme.dark) 0.60f else 0.28f))
            alpha = 0f
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = NativeUi.dp(ctx, 18f)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(ctx, 18f)
                setColor(scheme.surface)
                setStroke(NativeUi.dp(ctx, 1f).coerceAtLeast(1), scheme.border)
            }
            isClickable = true
            alpha = 0f
            scaleX = 0.94f
            scaleY = 0.94f
        }
        var closing = false
        var removed = false
        val spring = MotionSpring(overlay, MotionPresets.EXPAND_SPEC, 0f) { v ->
            val clamped = v.coerceIn(0f, 1f)
            scrim.alpha = clamped
            card.alpha = clamped
            val s = 0.94f + 0.06f * v
            card.scaleX = s
            card.scaleY = s
            if (closing && v <= 0.01f && !removed) {
                removed = true
                (overlay.parent as? ViewGroup)?.removeView(overlay)
            }
        }
        fun dismiss() {
            if (closing || removed) return
            closing = true
            spring.animateTo(0f)
        }
        overlay.setOnClickListener { dismiss() }
        overlay.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                dismiss()
                true
            } else {
                false
            }
        }

        card.addView(NativeUi.makeText(ctx, item.label, 16f, scheme.textPrimary, bold = true))
        val summary = item.keys.joinToString(" + ") { shortcutKeyName(it, os) }
        card.addView(
            NativeUi.makeText(ctx, summary, 11.5f, scheme.textSecondary, mono = true).apply {
                setPadding(0, NativeUi.dp(ctx, 2f), 0, NativeUi.dp(ctx, 14f))
            },
        )
        card.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.shortcuts_edit_short), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                dismiss()
                showShortcutDialog(os, item, index)
            },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = NativeUi.dp(ctx, 8f)
            },
        )
        if (index > 0) {
            card.addView(
                NativeUi.makeButton(ctx, ctx.getString(R.string.shortcuts_pin_top), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                    app.updateSettings { cur ->
                        val list = cur.shortcuts.toMutableList()
                        val idx = list.indexOfFirst { it.id == item.id }.takeIf { it >= 0 } ?: index
                        if (idx in list.indices && idx > 0) {
                            val picked = list.removeAt(idx)
                            list.add(0, picked)
                        }
                        cur.copy(shortcuts = list)
                    }
                    Toast.makeText(ctx, R.string.shortcuts_pinned, Toast.LENGTH_SHORT).show()
                    dismiss()
                    rebuildContent()
                },
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = NativeUi.dp(ctx, 8f)
                },
            )
        }
        card.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.delete), scheme, theme, NativeUi.ButtonStyle.DANGER) {
                app.updateSettings { cur ->
                    val next = cur.shortcuts.toMutableList()
                    val removeIdx = next.indexOfFirst { it.id == item.id }.takeIf { it >= 0 } ?: index
                    if (removeIdx in next.indices) next.removeAt(removeIdx)
                    cur.copy(shortcuts = next)
                }
                Toast.makeText(ctx, R.string.shortcuts_deleted, Toast.LENGTH_SHORT).show()
                dismiss()
                rebuildContent()
            },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = NativeUi.dp(ctx, 8f)
            },
        )
        card.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.GHOST) {
                dismiss()
            },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
        )

        val maxW = minOf(
            NativeUi.dp(ctx, 320f),
            (ctx.resources.displayMetrics.widthPixels - NativeUi.dp(ctx, 48f)).coerceAtLeast(NativeUi.dp(ctx, 240f)),
        )
        overlay.addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay.addView(card, LayoutParams(maxW, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        rootHost.addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay.requestFocus()
        overlay.post { spring.animateTo(1f) }
    }

    /** 原生新建 / 编辑自定义快捷键模态卡片（复用 MotionSpring 弹簧弹出，无返回箭头）。 */
    private fun showShortcutDialog(os: OsKind, existing: ShortcutItem?, existingIndex: Int) {
        val ctx = rootHost.context
        val isMac = os == OsKind.MAC
        val modOptions = listOf(
            "ControlLeft" to "Ctrl",
            "ShiftLeft" to "Shift",
            "AltLeft" to "Alt",
            "MetaLeft" to if (isMac) "⌘" else "Win",
        )
        val modSet = LinkedHashSet<String>()
        var primaryKey: String? = null
        if (existing != null) {
            for (k in existing.keys) {
                when (k) {
                    "ControlLeft", "ControlRight" -> modSet.add("ControlLeft")
                    "ShiftLeft", "ShiftRight" -> modSet.add("ShiftLeft")
                    "AltLeft", "AltRight" -> modSet.add("AltLeft")
                    "MetaLeft", "MetaRight" -> modSet.add("MetaLeft")
                    else -> if (primaryKey == null) primaryKey = k
                }
            }
        } else {
            modSet.add("ControlLeft")
        }

        val overlay = FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val scrim = View(ctx).apply {
            setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (scheme.dark) 0.60f else 0.28f))
            alpha = 0f
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = NativeUi.dp(ctx, 20f)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(ctx, 18f)
                setColor(scheme.surface)
                setStroke(NativeUi.dp(ctx, 1f).coerceAtLeast(1), scheme.border)
            }
            isClickable = true
            isFocusable = true
            alpha = 0f
            scaleX = 0.94f
            scaleY = 0.94f
            translationY = NativeUi.dpf(ctx, 16f)
        }
        var closing = false
        var removed = false
        val spring = MotionSpring(overlay, MotionPresets.EXPAND_SPEC, 0f) { v ->
            val clamped = v.coerceIn(0f, 1f)
            scrim.alpha = clamped
            card.alpha = clamped
            val s = 0.94f + 0.06f * v
            card.scaleX = s
            card.scaleY = s
            card.translationY = NativeUi.dpf(ctx, 16f) * (1f - v)
            if (closing && v <= 0.01f && !removed) {
                removed = true
                (overlay.parent as? ViewGroup)?.removeView(overlay)
            }
        }
        fun dismiss() {
            if (closing || removed) return
            closing = true
            spring.animateTo(0f)
        }
        overlay.setOnClickListener { dismiss() }
        overlay.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                dismiss()
                true
            } else {
                false
            }
        }

        val innerCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        innerCol.addView(
            NativeUi.makeText(
                ctx,
                ctx.getString(if (existing == null) R.string.shortcuts_new_title else R.string.shortcuts_edit_title),
                17f,
                scheme.textPrimary,
                bold = true,
            ),
        )

        // 名称输入框
        val nameInput = EditText(ctx).apply {
            setText(existing?.label.orEmpty())
            hint = ctx.getString(R.string.shortcuts_name_optional_hint)
            setTextColor(scheme.textPrimary)
            setHintTextColor(QingwanPalette.withAlpha(scheme.textSecondary, 0.72f))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            setPadding(NativeUi.dp(ctx, 12f), NativeUi.dp(ctx, 10f), NativeUi.dp(ctx, 12f), NativeUi.dp(ctx, 10f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(ctx, 10f)
                setColor(scheme.surfaceRaised)
                setStroke(NativeUi.dp(ctx, 1f).coerceAtLeast(1), scheme.border)
            }
        }
        innerCol.addView(nameInput, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = NativeUi.dp(ctx, 14f)
        })

        // 预览文本
        val previewTv = NativeUi.makeText(ctx, "", 12f, scheme.accent, bold = true, mono = true)
        fun updatePreview() {
            val keys = modOptions.map { it.first }.filter { it in modSet } + listOfNotNull(primaryKey)
            val txt = if (keys.isEmpty()) ctx.getString(R.string.shortcuts_primary_key_none) else keys.joinToString(" + ") { shortcutKeyName(it, os) }
            previewTv.text = ctx.getString(R.string.shortcuts_preview_label, txt)
        }

        // 修饰键勾选（Ctrl / Shift / Alt / Win）
        innerCol.addView(
            NativeUi.makeText(ctx, ctx.getString(R.string.shortcuts_modifiers_label), 12f, scheme.textSecondary, bold = true).apply {
                setPadding(0, NativeUi.dp(ctx, 14f), 0, NativeUi.dp(ctx, 6f))
            },
        )
        val modFlow = NativeUi.ChipFlowLayout(ctx, 8f, 8f)
        val modChips = HashMap<String, LensButton>()
        for ((code, label) in modOptions) {
            lateinit var chip: LensButton
            chip = NativeUi.makeChipButton(ctx, label, scheme, theme, selected = code in modSet) {
                if (!modSet.add(code)) modSet.remove(code)
                NativeUi.styleChipButton(chip, code in modSet, scheme, theme)
                updatePreview()
            }
            modChips[code] = chip
            modFlow.addView(chip)
        }
        innerCol.addView(modFlow)

        // 主键选择行
        innerCol.addView(
            NativeUi.makeText(ctx, ctx.getString(R.string.shortcuts_primary_key_label), 12f, scheme.textSecondary, bold = true).apply {
                setPadding(0, NativeUi.dp(ctx, 14f), 0, NativeUi.dp(ctx, 6f))
            },
        )
        val primaryKeyValueTv = NativeUi.makeText(ctx, "", 13.5f, scheme.textPrimary, bold = true, mono = true)
        fun updatePrimaryLabel() {
            primaryKeyValueTv.text = primaryKey?.let { shortcutKeyName(it, os) } ?: ctx.getString(R.string.shortcuts_primary_key_none)
        }
        updatePrimaryLabel()
        updatePreview()

        val primaryKeyRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(NativeUi.dp(ctx, 12f), NativeUi.dp(ctx, 11f), NativeUi.dp(ctx, 12f), NativeUi.dp(ctx, 11f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(ctx, 10f)
                setColor(scheme.surfaceRaised)
                setStroke(NativeUi.dp(ctx, 1f).coerceAtLeast(1), scheme.border)
            }
            addView(primaryKeyValueTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            val chev = checkNotNull(ContextCompat.getDrawable(ctx, R.drawable.ic_chevron_down)).mutate()
            DrawableCompat.setTint(chev, scheme.textSecondary)
            addView(View(ctx).apply { background = chev }, LinearLayout.LayoutParams(NativeUi.dp(ctx, 18f), NativeUi.dp(ctx, 18f)))
            setOnClickListener {
                showPrimaryKeyPicker(os, primaryKey) { picked ->
                    primaryKey = picked
                    updatePrimaryLabel()
                    updatePreview()
                }
            }
        }
        innerCol.addView(primaryKeyRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        innerCol.addView(previewTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = NativeUi.dp(ctx, 12f)
            bottomMargin = NativeUi.dp(ctx, 16f)
        })

        // 按钮行
        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        if (existing != null) {
            val delBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.delete), scheme, theme, NativeUi.ButtonStyle.DANGER) {
                app.updateSettings { cur ->
                    val next = cur.shortcuts.toMutableList()
                    val removeIdx = next.indexOfFirst { it.id == existing.id }.takeIf { it >= 0 } ?: existingIndex
                    if (removeIdx in next.indices) next.removeAt(removeIdx)
                    cur.copy(shortcuts = next)
                }
                Toast.makeText(ctx, R.string.shortcuts_deleted, Toast.LENGTH_SHORT).show()
                dismiss()
                rebuildContent()
            }
            btnRow.addView(delBtn, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = NativeUi.dp(ctx, 8f)
            })
        }
        val cancelBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
            dismiss()
        }
        val saveBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.save), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
            val keys = (modOptions.map { it.first }.filter { it in modSet } + listOfNotNull(primaryKey)).distinct().take(ShortcutItem.MAX_KEYS)
            if (keys.isEmpty()) {
                Toast.makeText(ctx, R.string.shortcuts_need_key, Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            val rawName = nameInput.text?.toString()?.trim().orEmpty().take(24)
            val label = rawName.ifEmpty { keys.joinToString("+") { shortcutKeyName(it, os) } }
            val updated = ShortcutItem(
                id = existing?.id ?: "custom_${System.currentTimeMillis()}",
                label = label,
                keys = keys,
                subtitle = existing?.takeIf { it.label == label }?.subtitle.orEmpty(),
            )
            app.updateSettings { cur ->
                val list = cur.shortcuts.toMutableList()
                if (existing != null) {
                    val idx = list.indexOfFirst { it.id == existing.id }.takeIf { it >= 0 } ?: existingIndex
                    if (idx in list.indices) list[idx] = updated else list.add(updated)
                } else {
                    list.add(updated)
                }
                cur.copy(shortcuts = list)
            }
            Toast.makeText(ctx, R.string.shortcuts_saved, Toast.LENGTH_SHORT).show()
            dismiss()
            rebuildContent()
        }
        btnRow.addView(cancelBtn, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = NativeUi.dp(ctx, 8f)
        })
        btnRow.addView(saveBtn, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        innerCol.addView(btnRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val scrollWrap = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(innerCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        card.addView(scrollWrap, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val maxW = minOf(
            NativeUi.dp(ctx, 400f),
            (ctx.resources.displayMetrics.widthPixels - NativeUi.dp(ctx, 40f)).coerceAtLeast(NativeUi.dp(ctx, 270f)),
        )
        overlay.addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay.addView(card, LayoutParams(maxW, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            val m = NativeUi.dp(ctx, 20f)
            setMargins(m, m, m, m)
        })
        rootHost.addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay.requestFocus()
        overlay.post { spring.animateTo(1f) }
    }

    /** 原生主键选择弹窗（分组网格，无返回箭头）。 */
    private fun showPrimaryKeyPicker(os: OsKind, current: String?, onPicked: (String?) -> Unit) {
        val ctx = rootHost.context
        val overlay = FrameLayout(ctx).apply {
            isClickable = true
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val scrim = View(ctx).apply {
            setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (scheme.dark) 0.60f else 0.28f))
            alpha = 0f
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = NativeUi.dp(ctx, 18f)
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(ctx, 18f)
                setColor(scheme.surface)
                setStroke(NativeUi.dp(ctx, 1f).coerceAtLeast(1), scheme.border)
            }
            isClickable = true
            alpha = 0f
            scaleX = 0.94f
            scaleY = 0.94f
        }
        var closing = false
        var removed = false
        val spring = MotionSpring(overlay, MotionPresets.EXPAND_SPEC, 0f) { v ->
            val clamped = v.coerceIn(0f, 1f)
            scrim.alpha = clamped
            card.alpha = clamped
            val s = 0.94f + 0.06f * v
            card.scaleX = s
            card.scaleY = s
            if (closing && v <= 0.01f && !removed) {
                removed = true
                (overlay.parent as? ViewGroup)?.removeView(overlay)
            }
        }
        fun dismiss() {
            if (closing || removed) return
            closing = true
            spring.animateTo(0f)
        }
        overlay.setOnClickListener { dismiss() }
        overlay.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                dismiss()
                true
            } else {
                false
            }
        }

        card.addView(
            NativeUi.makeText(ctx, ctx.getString(R.string.shortcuts_pick_key_title), 16f, scheme.textPrimary, bold = true).apply {
                setPadding(0, 0, 0, NativeUi.dp(ctx, 10f))
            },
        )
        val scroll = ScrollView(ctx)
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        val noneFlow = NativeUi.ChipFlowLayout(ctx, 6f, 6f)
        noneFlow.addView(NativeUi.makeChipButton(ctx, ctx.getString(R.string.shortcuts_primary_key_none), scheme, theme, selected = current == null) {
            onPicked(null)
            dismiss()
        })
        body.addView(noneFlow)

        for ((groupLabel, codes) in SHORTCUT_KEY_GROUPS) {
            body.addView(
                NativeUi.makeText(ctx, groupLabel, 11.5f, scheme.accent, bold = true).apply {
                    setPadding(0, NativeUi.dp(ctx, 12f), 0, NativeUi.dp(ctx, 6f))
                },
            )
            val flow = NativeUi.ChipFlowLayout(ctx, 6f, 6f)
            for (code in codes) {
                flow.addView(NativeUi.makeChipButton(ctx, shortcutKeyName(code, os), scheme, theme, selected = code == current) {
                    onPicked(code)
                    dismiss()
                })
            }
            body.addView(flow)
        }
        scroll.addView(body)
        val maxH = (ctx.resources.displayMetrics.heightPixels * 0.56f).roundToInt().coerceAtLeast(NativeUi.dp(ctx, 220f))
        card.addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, maxH))

        card.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                dismiss()
            },
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = NativeUi.dp(ctx, 12f)
            },
        )

        val maxW = minOf(
            NativeUi.dp(ctx, 420f),
            (ctx.resources.displayMetrics.widthPixels - NativeUi.dp(ctx, 36f)).coerceAtLeast(NativeUi.dp(ctx, 260f)),
        )
        overlay.addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay.addView(card, LayoutParams(maxW, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        rootHost.addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        overlay.requestFocus()
        overlay.post { spring.animateTo(1f) }
    }

    private fun shortcutKeyName(code: String, os: OsKind): String = when (code) {
        "ControlLeft", "ControlRight" -> "Ctrl"
        "ShiftLeft", "ShiftRight" -> "Shift"
        "AltLeft", "AltRight" -> "Alt"
        "MetaLeft", "MetaRight" -> if (os == OsKind.MAC) "⌘" else "Win"
        "Escape" -> "Esc"
        "CapsLock" -> "Caps Lock"
        "PrintScreen" -> "PrtSc"
        "ScrollLock" -> "ScrLK"
        "Backspace" -> "Backspace"
        "Delete" -> "Del"
        "Insert" -> "Ins"
        "PageUp" -> "PgUp"
        "PageDown" -> "PgDn"
        "Backquote" -> "`"
        "Minus" -> "-"
        "Equal" -> "="
        "BracketLeft" -> "["
        "BracketRight" -> "]"
        "Backslash" -> "\\"
        "Semicolon" -> ";"
        "Quote" -> "'"
        "Comma" -> ","
        "Period" -> "."
        "Slash" -> "/"
        "ArrowUp" -> "↑"
        "ArrowDown" -> "↓"
        "ArrowLeft" -> "←"
        "ArrowRight" -> "→"
        else -> when {
            code.startsWith("Key") -> code.removePrefix("Key")
            code.startsWith("Digit") -> code.removePrefix("Digit")
            code.startsWith("Numpad") -> "Num" + code.removePrefix("Numpad")
            else -> code
        }
    }

    companion object {
        private val SHORTCUT_KEY_GROUPS = listOf(
            "Common" to listOf("Escape", "Tab", "Enter", "Space", "Backspace", "Delete", "Insert", "Home", "End", "PageUp", "PageDown", "CapsLock", "PrintScreen", "Pause"),
            "Arrows" to listOf("ArrowUp", "ArrowDown", "ArrowLeft", "ArrowRight"),
            "Letters" to ('A'..'Z').map { "Key$it" },
            "Digits" to ('0'..'9').map { "Digit$it" },
            "F1–F12" to (1..12).map { "F$it" },
            "Symbols" to listOf("Backquote", "Minus", "Equal", "BracketLeft", "BracketRight", "Backslash", "Semicolon", "Quote", "Comma", "Period", "Slash"),
        )
    }
}
