package app.airhand.android.ui.session

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.controller.Input
import app.airhand.android.controller.RemoteSession
import app.airhand.android.core.Code
import app.airhand.android.core.DisplayInfo
import app.airhand.android.core.OsKind
import app.airhand.android.core.PrivacyState
import app.airhand.android.core.SystemAction
import app.airhand.android.data.OrientationMode
import app.airhand.android.data.RadialAction
import app.airhand.android.data.StatsMode
import app.airhand.android.data.TouchMode
import app.airhand.android.host.SessionKeepAliveService
import app.airhand.android.ui.Messages
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.theme.AirhandTheme
import app.airhand.android.ui.theme.QingwanPalette
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * 远程画面（全屏）。
 * - 手机端：纯原生 Android View + `dev.spixed.motion` 弹簧动效（贴边细线把手、3 扇区扇形选择盘、
 *   双栏侧滑抽屉、光标十字准星与波纹、缩放复位胶囊、2 行 OSD、原生键盘条、可选虚拟鼠标胶囊）。
 *   屏幕快捷宏按键（[GamePage] / [GameEditOverlay] / [GameTips]）通过独立 [ComposeView] 按需挂载，未激活时完全隐藏零触控开销。
 * - 电视端：保持 [TvSession]（留待 Step D2 迁移并移除 Compose）。
 */
class SessionActivity : ComponentActivity(), RemoteView.Host {
    private val app get() = AirhandApp.instance
    private var session: RemoteSession? = null
    private lateinit var view: RemoteView
    private val keyboardOpen = mutableStateOf(false)
    private val orientation = ScreenOrientation()
    private val landscape = mutableStateOf(true)
    private var orientationMode = OrientationMode.AUTO
    private var autoRotateVirtualDisplay = false
    private var manualLandscape: Boolean? = null

    // 手机端原生 UI 组件（TV 模式下为 null）
    private var rootHost: FrameLayout? = null
    private var topOverlay: LinearLayout? = null
    private var statsHud: StatsHudView? = null
    private var watchOnlyPill: WatchOnlyPillView? = null
    private var noticesHost: LinearLayout? = null
    private var zoomPill: ZoomPillView? = null
    private var keyboardView: NativeKeyboardView? = null
    private var navBarView: AndroidNavBarView? = null
    private var virtualMouseBar: VirtualMouseBarView? = null
    private var edgeMenu: EdgeRadialMenuView? = null
    private var drawerView: SessionDrawerView? = null
    private var statusView: SessionStatusView? = null
    private var tipsHost: FrameLayout? = null
    private var gameComposeOverlay: ComposeView? = null
    private var confirmExitSheet: NativeUi.ConfirmSheet? = null

    // 手机端会话 UI 状态
    private var currentDark = true
    private var panelMode: KeyboardPanelMode = KeyboardPanelMode.CLOSED
    private var trackpadUiMode: Boolean? = null
    private var activeEditor: LayoutEditor? = null
    private var macroSheetOpen = false
    private var dismissedNotices = HashSet<String>()
    private var lastShownTipKey: String? = null
    private var imeVisible = false
    private var imeWasVisibleInIme = false
    private var safeLeft = 0
    private var safeTop = 0
    private var safeRight = 0
    private var safeBottom = 0
    private var navBarInsetPx = 0
    private var keyboardInsetPx = 0
    private var navBarHeightPx = 0

    // 主机端文本焦点钩子（供 Phase 2 接入自动唤起输入法，带 400ms 离焦防抖）
    private val mainHandler = Handler(Looper.getMainLooper())
    private var hostTextFocusSerial = 0
    private var hostBlurRunnable: Runnable? = null

    override val keyboard = KeyboardController(
        swapCtrlCommand = { session?.let { it.os == OsKind.MAC && it.swapCtrlCommand.value } == true },
    ) { events -> session?.input(events, true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = app.session.value
        if (s == null) {
            finish()
            return
        }
        session = s
        currentDark = QingwanPalette.isDark(this, app.settings.value.themeMode)
        val tv = s.viewOnly || AirhandApp.isTv(this)
        volumeControlStream = AudioManager.STREAM_MUSIC
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        view = RemoteView(this, this, useSurfaceView = app.settings.value.useSurfaceView).apply {
            interactive = !tv
            if (tv) {
                isFocusable = false
                isFocusableInTouchMode = false
                showCursor = false
            }
        }

        if (AirhandApp.isTv(this)) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            orientationMode = app.settings.value.orientationMode
            autoRotateVirtualDisplay = app.settings.value.autoRotateVirtualDisplay
            landscape.value = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            remoteSize(s.videoSize.value, s.displays.value, s.currentDisplay.value)?.let { (w, h) -> orientation.remote(w, h) }
            applyOrientation()
            lifecycleScope.launch {
                app.settings.flow.collect { st ->
                    var orientationChanged = false
                    if (orientationMode != st.orientationMode) {
                        orientationMode = st.orientationMode
                        manualLandscape = null
                        orientationChanged = true
                    }
                    val autoRotateChanged = autoRotateVirtualDisplay != st.autoRotateVirtualDisplay
                    if (autoRotateChanged) {
                        autoRotateVirtualDisplay = st.autoRotateVirtualDisplay
                    }
                    if (orientationChanged) {
                        applyOrientation()
                    } else if (autoRotateChanged) {
                        syncVirtualDisplayOrientation()
                    }
                }
            }
            lifecycleScope.launch {
                combine(s.videoSize, s.displays, s.currentDisplay, ::remoteSize).filterNotNull().collect { (w, h) ->
                    orientation.remote(w, h)
                    if (orientationMode == OrientationMode.FOLLOW_REMOTE && manualLandscape == null) applyOrientation()
                }
            }
        }

        lifecycleScope.launch {
            s.clipboardIn.collect { Toast.makeText(this@SessionActivity, R.string.clipboard_received, Toast.LENGTH_SHORT).show() }
        }
        lifecycleScope.launch {
            s.watchDowngraded.collect { Toast.makeText(this@SessionActivity, R.string.watch_mode_downgraded, Toast.LENGTH_SHORT).show() }
        }

        if (tv) {
            setContent {
                AirhandTheme(dark = true) {
                    TvSession(s, view, onExit = ::exit)
                }
            }
        } else {
            setupPhoneNativeUi(s)
        }
    }

    /**
     * 预留给 Phase 2 接入主机端文本框焦点变化自动唤起/收起输入法。
     * 聚焦时立即进入 IME 模式；离焦采用 400ms 防抖避免快速切换输入框导致键盘闪烁。
     */
    @Suppress("unused")
    fun onHostTextFocusChanged(active: Boolean, serial: Int) {
        if (serial < hostTextFocusSerial) return
        hostTextFocusSerial = serial
        hostBlurRunnable?.let { mainHandler.removeCallbacks(it) }
        hostBlurRunnable = null
        if (session?.canControl?.value != true) return
        if (active) {
            if (panelMode == KeyboardPanelMode.CLOSED) {
                setPanelMode(KeyboardPanelMode.IME)
            }
        } else {
            val r = Runnable {
                hostBlurRunnable = null
                if (panelMode == KeyboardPanelMode.IME && !imeVisible) {
                    setPanelMode(KeyboardPanelMode.CLOSED)
                }
            }
            hostBlurRunnable = r
            mainHandler.postDelayed(r, HOST_BLUR_DEBOUNCE_MS)
        }
    }

    private fun setupPhoneNativeUi(s: RemoteSession) {
        val root = FrameLayout(this).apply {
            setBackgroundColor(AndroidColor.BLACK)
        }
        rootHost = root

        // 1. 底层远控画布（零额外拦截层）
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 2. 状态覆盖层（连接中 / 重连 / 等待上线 / 已结束）
        val status = SessionStatusView(
            this,
            onRetry = { s.retryNow() },
            onExit = ::exit,
        )
        statusView = status

        // 3. 左上角紧凑 OSD 胶囊（穿透触摸，避免遮挡画面中央）
        val osd = StatsHudView(this)
        statsHud = osd
        root.addView(osd, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))

        // 3b. 顶部居中浮层栈（仅观看横幅 + 提示胶囊，全部穿透触摸）
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = false
            isFocusable = false
        }
        val watchPill = WatchOnlyPillView(this) {
            s.requestControlUpgrade()
            Toast.makeText(this, R.string.control_upgrade_requested, Toast.LENGTH_SHORT).show()
        }.apply { visibility = View.GONE }
        watchOnlyPill = watchPill
        top.addView(watchPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = NativeUi.dp(this@SessionActivity, 6f)
        })
        val notices = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = false
            isFocusable = false
        }
        noticesHost = notices
        top.addView(notices, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        topOverlay = top
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))

        // 4. 缩放倍率复位胶囊（无操作 3s 自动淡出）
        val zp = ZoomPillView(this) { view.fit() }
        zoomPill = zp
        root.addView(zp, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        view.onZoomChanged = { zoomed, ratio ->
            zp.showZoom(zoomed, ratio)
        }

        // 5. 可选底部虚拟鼠标胶囊（默认关闭，支持自由拖动）
        val vmouse = VirtualMouseBarView(this, view) { btn, down ->
            if (s.canControl.value) s.input(listOf(Input.button(btn, down)), true)
        }
        virtualMouseBar = vmouse
        root.addView(vmouse, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = NativeUi.dp(this@SessionActivity, 16f)
        })

        // 6. 原生底部 3 键导航栏（仅被控端是手机时出现）
        val nav = AndroidNavBarView(this) { action -> s.system(action) }.apply {
            visibility = View.GONE
        }
        navBarView = nav
        root.addView(nav, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        // 7. 原生键盘层（IME 悬浮快捷修饰键条 + 全尺寸 PC 键盘）
        val kbView = NativeKeyboardView(
            this,
            keyboard,
            onModeChange = { next -> setPanelMode(next) },
            onClose = { setPanelMode(KeyboardPanelMode.CLOSED) },
            onInsetHeightChanged = { h ->
                keyboardInsetPx = h
                view.setKeyboardInset(if (panelMode == KeyboardPanelMode.CLOSED) 0f else h.toFloat())
                syncAuxiliaryOverlays(s)
            },
        )
        keyboardView = kbView
        root.addView(kbView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        keyboard.onStateChanged = {
            runOnUiThread { kbView.refreshKeyboardState() }
        }

        // 8. 按需挂载的 Compose 覆盖层（仅用于 GamePage / GameEditOverlay / GameTips）
        val gameOverlay = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            visibility = View.GONE
        }
        gameComposeOverlay = gameOverlay
        root.addView(gameOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 9. 首次手势说明容器
        val tHost = FrameLayout(this).apply {
            visibility = View.GONE
        }
        tipsHost = tHost
        root.addView(tHost, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 10. 会话状态覆盖层（连接中/断线盖住画面，但仍低于把手与抽屉以便随时退出）
        root.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 11. 贴边细线把手 + 3 扇区扇形选择盘
        val radial = EdgeRadialMenuView(
            this,
            onOpenDrawer = { openDrawer() },
            onAction = { act -> executeRadialAction(s, act) },
            onPositionChanged = { atEnd, yFrac ->
                app.updateSettings { it.copy(edgeHandleAtEnd = atEnd, edgeHandleYFraction = yFrac) }
                drawerView?.setSide(atEnd)
            },
            isActionEnabled = { act -> isRadialActionEnabled(s, act) },
            onUnavailableAction = { act -> showUnavailableRadialHint(s, act) },
        )
        edgeMenu = radial
        root.addView(radial, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 12. 双栏侧滑控制抽屉
        val drawer = SessionDrawerView(
            this,
            session = s,
            remoteView = view,
            rootHost = root,
            onRequestExit = ::showExitConfirm,
            onRotate = ::rotate,
            onSelectOrientation = { mode ->
                manualLandscape = null
                orientationMode = mode
                app.updateSettings { it.copy(orientationMode = mode) }
                applyOrientation()
            },
            onOpenKeyboard = { mode -> setPanelMode(mode) },
            onSelectTouchUiMode = { isTp ->
                trackpadUiMode = isTp
                syncGestureMode(s)
            },
            onSendCombo = { codes -> keyboard.chord(codes) },
            onOpenMacroSheet = { openMacroManager(s) },
            currentGestureMode = { view.gestures.mode },
            isTrackpadMode = { resolveTrackpadMode(s) },
            onOpenStateChanged = { refreshOverlayVisibility(s) },
        )
        drawerView = drawer
        root.addView(drawer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        setContentView(root)

        // 安全区与 IME 监听
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val navBar = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            safeLeft = safe.left
            safeTop = safe.top
            safeRight = safe.right
            safeBottom = safe.bottom
            navBarInsetPx = navBar.bottom
            val nextImeVisible = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (panelMode == KeyboardPanelMode.IME && activeEditor == null && !macroSheetOpen) {
                if (imeWasVisibleInIme && !nextImeVisible) {
                    setPanelMode(KeyboardPanelMode.CLOSED)
                }
                imeWasVisibleInIme = nextImeVisible
            } else {
                imeWasVisibleInIme = false
            }
            imeVisible = nextImeVisible
            applySafeInsets()
            kbView.updateInsets(ime.bottom, navBar.bottom)
            insets
        }

        // 系统返回键拦截优先级：退出确认弹窗 → 快捷宏管理/编辑器 → 侧滑抽屉 → 扇形盘 → 键盘面板 → 弹出退出确认
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    confirmExitSheet != null -> {
                        confirmExitSheet?.dismiss()
                        confirmExitSheet = null
                    }
                    macroSheetOpen -> {
                        closeGameOverlay()
                    }
                    activeEditor != null -> {
                        // GameEditOverlay 自带 BackHandler
                        activeEditor = null
                        view.editor = null
                        closeGameOverlay()
                    }
                    drawerView?.isOpen() == true -> drawerView?.close()
                    edgeMenu?.isRadialOpen() == true -> edgeMenu?.closeRadialIfOpen()
                    panelMode != KeyboardPanelMode.CLOSED -> setPanelMode(KeyboardPanelMode.CLOSED)
                    else -> showExitConfirm()
                }
            }
        })

        // 绑定会话与设置状态流
        observePhoneSession(s)
        applySafeInsets()
        applyTheme(currentDark)
        syncSettings(s)
        syncGestureMode(s)
        syncAuxiliaryOverlays(s)
    }

    private fun applyTheme(dark: Boolean) {
        currentDark = dark
        val scheme = QingwanPalette.resolve(dark)
        view.accentColor = scheme.accent
        drawerView?.applyTheme(dark)
        edgeMenu?.applyTheme(dark)
        keyboardView?.applyTheme(dark)
        virtualMouseBar?.applyTheme(dark)
        zoomPill?.applyTheme(dark)
        watchOnlyPill?.applyTheme(dark)
        navBarView?.applyTheme(dark)
        noticesHost?.let { host ->
            for (i in 0 until host.childCount) {
                (host.getChildAt(i) as? NoticePillView)?.applyTheme(dark)
            }
        }
        tipsHost?.let { host ->
            for (i in 0 until host.childCount) {
                (host.getChildAt(i) as? GestureTipsOverlay)?.applyTheme(dark)
            }
        }
    }

    private fun observePhoneSession(s: RemoteSession) {
        lifecycleScope.launch {
            s.phase.collect { p ->
                if (p is RemoteSession.Phase.Closed) {
                    exit()
                    return@collect
                }
                syncAuxiliaryOverlays(s)
            }
        }
        lifecycleScope.launch {
            s.videoSize.collect { video ->
                video?.let { view.setVideoSize(it.first, it.second) }
                syncAuxiliaryOverlays(s)
            }
        }
        lifecycleScope.launch {
            s.quality.collect { q ->
                view.setTargetFps(q.fps)
                drawerView?.notifyStateChanged()
            }
        }
        lifecycleScope.launch { s.cursor.collect { view.setCursor(it) } }
        lifecycleScope.launch { s.mouseLock.collect { view.mouseLock = it } }
        lifecycleScope.launch {
            combine(s.displays, s.currentDisplay) { ds, cur -> ds.firstOrNull { it.index == cur } }
                .collect { d ->
                    d?.let { view.setRemoteSize(it.width, it.height) }
                    drawerView?.notifyStateChanged()
                }
        }
        lifecycleScope.launch {
            s.hello.collect {
                syncGestureMode(s)
                syncAuxiliaryOverlays(s)
                drawerView?.notifyStateChanged()
            }
        }
        lifecycleScope.launch {
            s.hostOs.collect {
                syncGestureMode(s)
                drawerView?.notifyStateChanged()
            }
        }
        lifecycleScope.launch {
            s.canControl.collect { ok ->
                view.canControl = ok
                if (!ok) {
                    setPanelMode(KeyboardPanelMode.CLOSED)
                    virtualMouseBar?.releaseAll()
                }
                syncAuxiliaryOverlays(s)
                drawerView?.notifyStateChanged()
            }
        }
        lifecycleScope.launch {
            s.privacyState.collect { st ->
                if (st != PrivacyState.FAILED) dismissedNotices.remove(PRIVACY_NOTICE)
                syncAuxiliaryOverlays(s)
                drawerView?.notifyStateChanged()
            }
        }
        lifecycleScope.launch { s.privacyDetail.collect { syncAuxiliaryOverlays(s) } }
        lifecycleScope.launch { s.notices.collect { syncAuxiliaryOverlays(s) } }
        lifecycleScope.launch { s.audioError.collect { syncAuxiliaryOverlays(s) } }
        lifecycleScope.launch { s.hostName.collect { drawerView?.refreshLive() } }
        lifecycleScope.launch { s.stats.collect { updateOsdAndHeader(s) } }
        lifecycleScope.launch { s.encoder.collect { updateOsdAndHeader(s) } }
        lifecycleScope.launch { s.decoderStats.collect { updateOsdAndHeader(s) } }
        lifecycleScope.launch {
            app.settings.flow.collect {
                syncSettings(s)
                syncGestureMode(s)
                syncAuxiliaryOverlays(s)
            }
        }
        lifecycleScope.launch {
            app.games.flow.collect { syncAuxiliaryOverlays(s) }
        }
    }

    private fun syncSettings(s: RemoteSession) {
        val st = app.settings.value
        val nextDark = QingwanPalette.isDark(this, st.themeMode)
        if (nextDark != currentDark) {
            applyTheme(nextDark)
        }
        view.localCursor = st.localCursor
        view.cursorFeedback = st.cursorFeedback
        view.setWheel(st.reverseWheel, st.wheelSpeed, st.wheelMode, st.smoothWheel)
        view.setTouchScroll(st.touchScrollSpeed, st.touchScrollFling)
        edgeMenu?.configure(
            atEnd = st.edgeHandleAtEnd,
            yFraction = st.edgeHandleYFraction,
            up = st.radialUp,
            mid = st.radialMid,
            down = st.radialDown,
        )
        drawerView?.setSide(st.edgeHandleAtEnd)
        keyboardView?.setShortcuts(st.shortcuts)
        updateOsdAndHeader(s)
    }

    private fun resolveTrackpadMode(s: RemoteSession): Boolean {
        val manual = trackpadUiMode
        if (manual != null) return manual
        val os = s.os
        return when (app.settings.value.touchMode) {
            TouchMode.TRACKPAD -> true
            TouchMode.TOUCH -> false
            TouchMode.AUTO -> os != OsKind.ANDROID && os != OsKind.IOS
        }
    }

    private fun syncGestureMode(s: RemoteSession) {
        val isTp = resolveTrackpadMode(s)
        val os = s.os
        val touch = s.hello.value?.touch == true
        val gm = when {
            isTp -> Gestures.Mode.TRACKPAD
            touch -> Gestures.Mode.MULTITOUCH
            os == OsKind.ANDROID || os == OsKind.IOS -> Gestures.Mode.PASSTHROUGH
            else -> Gestures.Mode.TOUCH
        }
        if (view.gestures.mode != gm) {
            view.gestures.cancel()
            view.gestures.mode = gm
        }
        view.showCursor = gm == Gestures.Mode.TRACKPAD || gm == Gestures.Mode.TOUCH
    }

    private fun updateOsdAndHeader(s: RemoteSession) {
        val covering = statusView?.covering == true
        val allowOsd = !covering && activeEditor == null && !macroSheetOpen && !(panelMode != KeyboardPanelMode.CLOSED && landscape.value)
        statsHud?.update(
            mode = app.settings.value.effectiveStatsMode(),
            stats = s.stats.value,
            encoder = s.encoder.value,
            decoder = s.decoderStats.value,
            videoSize = s.videoSize.value,
            allowed = allowOsd,
        )
        drawerView?.refreshLive()
    }

    private fun syncAuxiliaryOverlays(s: RemoteSession) {
        val phase = s.phase.value
        val videoReady = s.videoSize.value != null
        val live = phase == RemoteSession.Phase.Live && videoReady
        statusView?.update(s, phase, videoReady, s.hostName.value)
        val covered = statusView?.covering == true
        val canControl = s.canControl.value
        val st = app.settings.value

        // 仅观看胶囊
        watchOnlyPill?.visibility = if (!s.viewOnly && !canControl && live && !covered && activeEditor == null && !macroSheetOpen) View.VISIBLE else View.GONE

        // 通知胶囊
        rebuildNotices(s, covered)

        // 底部 3 键导航栏
        val actions = s.hello.value?.actions ?: emptyList()
        val navActions = listOf(SystemAction.BACK, SystemAction.HOME, SystemAction.RECENTS).filter { it in actions }
        val showNav = navActions.isNotEmpty() && st.navKeys && panelMode == KeyboardPanelMode.CLOSED && !macroSheetOpen && activeEditor == null
        navBarView?.let { nav ->
            if (showNav) {
                nav.setActions(navActions)
                nav.setPadding(safeLeft, 0, safeRight, navBarInsetPx)
                nav.visibility = View.VISIBLE
                navBarHeightPx = NativeUi.dp(this, 48f) + navBarInsetPx
            } else {
                nav.visibility = View.GONE
                navBarHeightPx = 0
            }
        }
        (view.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            if (lp.bottomMargin != navBarHeightPx) {
                lp.bottomMargin = navBarHeightPx
                view.layoutParams = lp
            }
        }

        // 游戏快捷宏按键覆盖
        val os = s.os
        val gamesData = app.games.flow.value
        val gameLayout = gamesData.layoutFor(s.code)
        val gameOn = os != OsKind.ANDROID && os != OsKind.IOS && gamesData.isOn(s.code) && gameLayout != null
        val showGame = gameOn && canControl && live && !covered && panelMode == KeyboardPanelMode.CLOSED && !macroSheetOpen && activeEditor == null
        view.setGame(if (showGame) gameLayout else null)

        // 虚拟鼠标胶囊
        val showVirtualMouse = st.virtualMouseBar && canControl && live && !covered && panelMode == KeyboardPanelMode.CLOSED && !macroSheetOpen && activeEditor == null
        virtualMouseBar?.let { vm ->
            if (showVirtualMouse) {
                val lp = vm.layoutParams as FrameLayout.LayoutParams
                val targetBottom = navBarHeightPx + safeBottom + NativeUi.dp(this, 14f)
                if (lp.bottomMargin != targetBottom) {
                    lp.bottomMargin = targetBottom
                    vm.layoutParams = lp
                }
                vm.visibility = View.VISIBLE
            } else {
                vm.releaseAll()
                vm.visibility = View.GONE
            }
        }

        // 贴边细线把手显隐
        refreshOverlayVisibility(s)
        edgeMenu?.setSafeArea(safeLeft, safeTop, safeRight, safeBottom, keyboardInsetPx + navBarHeightPx)

        // OSD
        updateOsdAndHeader(s)

        // 首次手势说明
        val tipKey = view.gestures.mode.name.lowercase()
        val showTips = live && !covered && activeEditor == null && !macroSheetOpen && tipKey !in st.tipsSeen
        val host = tipsHost
        if (host != null) {
            if (showTips) {
                if (lastShownTipKey != tipKey || host.visibility != View.VISIBLE) {
                    lastShownTipKey = tipKey
                    host.removeAllViews()
                    host.addView(
                        GestureTipsOverlay(this, view.gestures.mode, dark = currentDark) {
                            val showEdgeTipAfter = EDGE_HANDLE_TIP !in app.settings.value.tipsSeen
                            app.updateSettings { it.copy(tipsSeen = it.tipsSeen + tipKey) }
                            if (showEdgeTipAfter) {
                                edgeMenu?.showEdgeTip {
                                    app.updateSettings { it.copy(tipsSeen = it.tipsSeen + EDGE_HANDLE_TIP) }
                                }
                            }
                        },
                        FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                    )
                    host.visibility = View.VISIBLE
                }
            } else {
                host.visibility = View.GONE
                lastShownTipKey = null
            }
        }
    }

    private fun rebuildNotices(s: RemoteSession, covered: Boolean) {
        val host = noticesHost ?: return
        host.removeAllViews()
        if (covered || activeEditor != null || macroSheetOpen) return
        val os = s.os
        val items = ArrayList<Pair<String, String>>()
        s.notices.value.forEach { (k, n) ->
            if (k !in dismissedNotices) items += k to Messages.notice(this, n, os)
        }
        s.audioError.value?.let { err ->
            if ("localAudio" !in dismissedNotices) items += "localAudio" to getString(R.string.audio_playback_failed, err)
        }
        if (s.privacyState.value == PrivacyState.FAILED && PRIVACY_NOTICE !in dismissedNotices) {
            items += PRIVACY_NOTICE to getString(R.string.privacy_failed, s.privacyDetail.value ?: "—")
        }
        for ((key, text) in items) {
            val pill = NoticePillView(this, text) {
                dismissedNotices.add(key)
                rebuildNotices(s, statusView?.covering == true)
            }.apply { applyTheme(currentDark) }
            host.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = NativeUi.dp(this@SessionActivity, 6f)
                marginStart = NativeUi.dp(this@SessionActivity, 32f)
                marginEnd = NativeUi.dp(this@SessionActivity, 32f)
            })
        }
    }

    private fun applySafeInsets() {
        statsHud?.let { osd ->
            val lp = osd.layoutParams as FrameLayout.LayoutParams
            lp.leftMargin = safeLeft + NativeUi.dp(this, 10f)
            lp.topMargin = safeTop + NativeUi.dp(this, 8f)
            osd.layoutParams = lp
        }
        topOverlay?.setPadding(safeLeft + NativeUi.dp(this, 12f), safeTop + NativeUi.dp(this, 8f), safeRight + NativeUi.dp(this, 12f), 0)
        zoomPill?.let { zp ->
            val lp = zp.layoutParams as FrameLayout.LayoutParams
            lp.topMargin = safeTop + NativeUi.dp(this, 10f)
            lp.rightMargin = safeRight + NativeUi.dp(this, 36f)
            zp.layoutParams = lp
        }
        edgeMenu?.setSafeArea(safeLeft, safeTop, safeRight, safeBottom, keyboardInsetPx + navBarHeightPx)
        drawerView?.setSafeArea(safeLeft, safeTop, safeRight, safeBottom)
    }

    private fun refreshOverlayVisibility(s: RemoteSession) {
        val covered = statusView?.covering == true
        val showHandle = !covered && activeEditor == null && !macroSheetOpen && drawerView?.isOpen() != true
        edgeMenu?.setHandleVisible(showHandle)
        edgeMenu?.setSafeArea(safeLeft, safeTop, safeRight, safeBottom, keyboardInsetPx + navBarHeightPx)
    }

    private fun openDrawer() {
        drawerView?.open()
    }

    private fun setPanelMode(next: KeyboardPanelMode) {
        val s = session ?: return
        if (next != KeyboardPanelMode.CLOSED && !s.canControl.value) {
            Toast.makeText(this, R.string.radial_unavailable_view_only, Toast.LENGTH_SHORT).show()
            return
        }
        if (panelMode == next) return
        panelMode = next
        keyboardOpen.value = next != KeyboardPanelMode.CLOSED
        if (next == KeyboardPanelMode.IME) {
            view.showKeyboard()
        } else {
            view.hideKeyboard()
            imeWasVisibleInIme = false
        }
        keyboardView?.configure(next, s.os, landscape.value)
        syncAuxiliaryOverlays(s)
    }

    private fun isRadialActionEnabled(s: RemoteSession, action: RadialAction): Boolean = when (action) {
        RadialAction.EXIT_REMOTE -> true
        RadialAction.TOGGLE_AUDIO -> true
        RadialAction.KEYBOARD, RadialAction.PC_KEYBOARD, RadialAction.VIRTUAL_MOUSE, RadialAction.TOGGLE_TOUCH_MODE, RadialAction.MIDDLE_CLICK ->
            s.canControl.value
        RadialAction.PRIVACY_MODE -> s.canControl.value && s.privacyState.value?.usable == true
        RadialAction.RESET_ZOOM -> view.zoomed
    }

    private fun showUnavailableRadialHint(s: RemoteSession, action: RadialAction) {
        val msg = when (action) {
            RadialAction.PRIVACY_MODE -> if (!s.canControl.value) R.string.radial_unavailable_view_only else R.string.radial_unavailable_privacy
            RadialAction.RESET_ZOOM -> R.string.radial_unavailable_zoom
            else -> R.string.radial_unavailable_view_only
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun executeRadialAction(s: RemoteSession, action: RadialAction) {
        when (action) {
            RadialAction.EXIT_REMOTE -> showExitConfirm()
            RadialAction.KEYBOARD -> {
                val target = if (panelMode == KeyboardPanelMode.IME) KeyboardPanelMode.CLOSED else KeyboardPanelMode.IME
                setPanelMode(target)
            }
            RadialAction.PC_KEYBOARD -> {
                val target = if (panelMode == KeyboardPanelMode.PC_KEYBOARD) KeyboardPanelMode.CLOSED else KeyboardPanelMode.PC_KEYBOARD
                setPanelMode(target)
            }
            RadialAction.PRIVACY_MODE -> {
                val st = s.privacyState.value
                if (st != null && st.usable && s.canControl.value) {
                    s.setPrivacy(!st.active)
                } else {
                    showUnavailableRadialHint(s, action)
                }
            }
            RadialAction.VIRTUAL_MOUSE -> {
                app.updateSettings { it.copy(virtualMouseBar = !it.virtualMouseBar) }
            }
            RadialAction.TOGGLE_TOUCH_MODE -> {
                trackpadUiMode = !resolveTrackpadMode(s)
                syncGestureMode(s)
            }
            RadialAction.TOGGLE_AUDIO -> {
                s.setAudio(!s.audioOn.value)
            }
            RadialAction.RESET_ZOOM -> {
                view.fit()
            }
            RadialAction.MIDDLE_CLICK -> {
                if (s.canControl.value) {
                    view.triggerVirtualMiddleClickRipple()
                    s.input(listOf(Input.button(Input.MIDDLE, true), Input.button(Input.MIDDLE, false)), true)
                } else {
                    showUnavailableRadialHint(s, action)
                }
            }
        }
    }

    private fun openMacroManager(s: RemoteSession) {
        val overlay = gameComposeOverlay ?: return
        macroSheetOpen = true
        setPanelMode(KeyboardPanelMode.CLOSED)
        overlay.visibility = View.VISIBLE
        overlay.setContent {
            AirhandTheme(dark = currentDark) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(if (currentDark) 0x99000000 else 0x47000000))
                        .clickable { closeGameOverlay() },
                    contentAlignment = Alignment.Center,
                ) {
                    ComposeSurface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .clickable(enabled = false) {},
                    ) {
                        Column(
                            Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 12.dp),
                        ) {
                            GamePage(
                                code = s.code,
                                onEdit = { layout ->
                                    macroSheetOpen = false
                                    app.games.setDevice(s.code, on = true, layout = layout.id)
                                    val ed = view.newEditor(layout)
                                    activeEditor = ed
                                    view.editor = ed
                                    showGameEditor(ed)
                                },
                                onClose = { closeGameOverlay() },
                            )
                        }
                    }
                }
            }
        }
        syncAuxiliaryOverlays(s)
    }

    private fun showGameEditor(ed: LayoutEditor) {
        val overlay = gameComposeOverlay ?: return
        overlay.visibility = View.VISIBLE
        overlay.setContent {
            AirhandTheme(dark = currentDark) {
                GameEditOverlay(
                    ed = ed,
                    onCancel = {
                        activeEditor = null
                        view.editor = null
                        closeGameOverlay()
                    },
                    onDone = {
                        app.games.save(ed.layout)
                        activeEditor = null
                        view.editor = null
                        closeGameOverlay()
                    },
                )
            }
        }
        session?.let { syncAuxiliaryOverlays(it) }
    }

    private fun closeGameOverlay() {
        macroSheetOpen = false
        val overlay = gameComposeOverlay
        if (overlay != null) {
            overlay.setContent {}
            overlay.visibility = View.GONE
        }
        session?.let { syncAuxiliaryOverlays(it) }
    }

    private fun showExitConfirm() {
        val host = rootHost ?: run {
            exit()
            return
        }
        val s = session ?: return
        if (confirmExitSheet != null) return
        val who = s.hostName.value.ifBlank { Code.format(s.code) }
        val sheet = NativeUi.showConfirmSheet(
            rootHost = host,
            dark = currentDark,
            title = getString(R.string.disconnect_title),
            body = getString(R.string.disconnect_text, who),
            confirmLabel = getString(R.string.disconnect),
            destructive = true,
            onConfirm = {
                confirmExitSheet = null
                exit()
            },
        )
        confirmExitSheet = sheet
        sheet.onClosed {
            if (confirmExitSheet === sheet) confirmExitSheet = null
        }
    }

    /** 对方画面的尺寸：收到的画面；还没收到时用对方当前显示器的尺寸 */
    private fun remoteSize(video: Pair<Int, Int>?, displays: List<DisplayInfo>, current: Int): Pair<Int, Int>? =
        video ?: displays.firstOrNull { it.index == current }?.let { it.width to it.height }

    private fun applyOrientation() {
        val manual = manualLandscape
        val target = when {
            manual != null ->
                if (manual) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            orientationMode == OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_USER
            orientationMode == OrientationMode.FOLLOW_REMOTE ->
                if (orientation.landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            orientationMode == OrientationMode.LOCK_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            orientationMode == OrientationMode.LOCK_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_USER
        }
        requestedOrientation = target
        landscape.value = when (target) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE -> true
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT -> false
            else -> resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
        syncVirtualDisplayOrientation()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!AirhandApp.isTv(this)) {
            val nextDark = QingwanPalette.isDark(this, app.settings.value.themeMode)
            if (nextDark != currentDark) {
                applyTheme(nextDark)
            }
            landscape.value = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
            syncVirtualDisplayOrientation()
            session?.let { s ->
                keyboardView?.configure(panelMode, s.os, landscape.value)
                syncAuxiliaryOverlays(s)
            }
        }
    }

    private fun syncVirtualDisplayOrientation() {
        val syncTarget = if (!autoRotateVirtualDisplay || (orientationMode == OrientationMode.FOLLOW_REMOTE && manualLandscape == null)) {
            null
        } else {
            landscape.value
        }
        session?.setClientOrientation(syncTarget)
    }

    /** 菜单里的“切到竖屏 / 切到横屏”：手动切到另一个方向 */
    private fun rotate() {
        manualLandscape = !landscape.value
        applyOrientation()
    }

    /** 结束会话并离开 */
    fun exit() {
        SessionKeepAliveService.stop(this)
        virtualMouseBar?.releaseAll()
        session?.let { app.endSession(it) }
        finish()
    }

    override fun onStart() {
        super.onStart()
        app.cancelBackgroundTimeout()
        SessionKeepAliveService.stop(this)
        session?.setBackground(false)
    }

    override fun onStop() {
        super.onStop()
        virtualMouseBar?.releaseAll()
        session?.setBackground(true)
        val s = session
        if (s != null && !isFinishing && !isChangingConfigurations && s.phase.value !is RemoteSession.Phase.Failed && s.phase.value !is RemoteSession.Phase.Closed) {
            val label = s.hostName.value.ifBlank { Code.format(s.code) }
            if (!SessionKeepAliveService.start(this, label)) {
                app.scheduleBackgroundTimeout(s)
            }
        }
    }

    override fun onDestroy() {
        hostBlurRunnable?.let { mainHandler.removeCallbacks(it) }
        hostBlurRunnable = null
        keyboard.onStateChanged = null
        val s = session
        if (s != null && isFinishing && !isChangingConfigurations && app.session.value === s) {
            SessionKeepAliveService.stop(this)
            android.util.Log.i("airhand", "the session screen went away (task removed), disconnecting")
            app.endSession(s)
        }
        super.onDestroy()
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::view.isInitialized && session?.phase?.value == RemoteSession.Phase.Live && view.hardwareKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onSurface(surface: Surface?) {
        session?.setSurface(surface)
    }

    override fun onZoom(zoomed: Boolean, shownW: Float, shownH: Float) {
        session?.setZoom(zoomed, shownW, shownH)
    }

    override fun onInput(events: List<Any>, now: Boolean) {
        session?.input(events, now)
    }

    override fun onToggleKeyboard() {
        if (session?.canControl?.value != false) {
            if (rootHost != null) {
                val target = if (panelMode == KeyboardPanelMode.CLOSED) KeyboardPanelMode.IME else KeyboardPanelMode.CLOSED
                setPanelMode(target)
            } else {
                keyboardOpen.value = !keyboardOpen.value
            }
        }
    }

    companion object {
        private const val PRIVACY_NOTICE = "privacy"
        private const val EDGE_HANDLE_TIP = "edge_handle_tip"
        private const val HOST_BLUR_DEBOUNCE_MS = 400L
    }
}

/**
 * 电视端会话状态覆盖层（保留给 [TvSession]，Step D2 迁移）。
 */
@Composable
fun SessionStatus(session: RemoteSession, big: Boolean, onExit: () -> Unit): Boolean {
    val ctx = LocalContext.current
    val phase by session.phase.collectAsState()
    val video by session.videoSize.collectAsState()
    val name by session.hostName.collectAsState()
    val who = name.ifBlank { Code.format(session.code) }
    LaunchedEffect(phase) { if (phase is RemoteSession.Phase.Closed) onExit() }

    data class St(val busy: Boolean, val title: String, val detail: String?, val icon: Boolean, val ended: Boolean, val scrim: Boolean)

    val st: St? = when (val p = phase) {
        RemoteSession.Phase.Connecting -> St(true, ctx.getString(R.string.session_connecting, who), null, false, false, true)
        RemoteSession.Phase.Live -> if (video == null) St(true, ctx.getString(R.string.session_waiting_video), null, false, false, false) else null
        is RemoteSession.Phase.Reconnecting -> St(true, ctx.getString(R.string.session_reconnecting), Messages.problem(ctx, p.reason), false, false, true)
        is RemoteSession.Phase.WaitingHost -> St(true, ctx.getString(R.string.session_waiting_host, who), ctx.getString(R.string.session_waiting_host_detail), true, false, true)
        is RemoteSession.Phase.Ended -> St(false, ctx.getString(R.string.session_ended), Messages.problem(ctx, p.reason), true, true, true)
        is RemoteSession.Phase.Failed -> St(false, ctx.getString(R.string.session_ended), Messages.problem(ctx, p.reason), true, true, true)
        RemoteSession.Phase.Closed -> null
    }
    AnimatedVisibility(st != null, enter = fadeIn(), exit = fadeOut()) {
        val s = st ?: return@AnimatedVisibility
        val focus = androidx.compose.runtime.remember { FocusRequester() }
        Box(
            Modifier
                .fillMaxSize()
                .background(if (s.scrim) Color.Black.copy(alpha = 0.72f) else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = if (big) 640.dp else 420.dp)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                when {
                    s.busy && !s.icon -> CircularProgressIndicator(Modifier.size(if (big) 56.dp else 40.dp), color = Color.White)
                    s.ended -> Icon(Icons.Outlined.LinkOff, null, tint = Color.White, modifier = Modifier.size(if (big) 64.dp else 48.dp))
                    else -> Icon(Icons.Outlined.CloudOff, null, tint = Color.White, modifier = Modifier.size(if (big) 64.dp else 48.dp))
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    s.title,
                    color = Color.White,
                    style = if (big) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                s.detail?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        it,
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodyMedium,
                        fontSize = if (big) 18.sp else 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(24.dp))
                if (s.ended) {
                    Button(onClick = onExit, modifier = Modifier.focusRequester(focus), shape = RoundedCornerShape(24.dp)) {
                        Text(stringResource(R.string.back))
                    }
                } else if (s.scrim) {
                    if (phase is RemoteSession.Phase.WaitingHost) {
                        OutlinedButton(onClick = { session.retryNow() }) { Text(stringResource(R.string.retry)) }
                        Spacer(Modifier.height(8.dp))
                    }
                    OutlinedButton(onClick = onExit, modifier = Modifier.focusRequester(focus)) {
                        Text(stringResource(R.string.disconnect), color = Color.White)
                    }
                }
            }
        }
        LaunchedEffect(s.ended, s.scrim) {
            if (big && s.scrim) runCatching { focus.requestFocus() }
        }
    }
    return st != null && st.scrim
}
