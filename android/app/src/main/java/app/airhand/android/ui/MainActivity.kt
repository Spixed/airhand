package app.airhand.android.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.controller.RemoteSession
import app.airhand.android.core.CrashLog
import app.airhand.android.core.UpdateState
import app.airhand.android.host.HostService
import app.airhand.android.host.HostState
import app.airhand.android.host.HostStatus
import app.airhand.android.host.InputService
import app.airhand.android.ui.phone.ConnectTabView
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.phone.SettingsTabView
import app.airhand.android.ui.phone.ShareTabView
import app.airhand.android.ui.session.SessionActivity
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.atelier.ChoiceRail
import dev.spixed.atelier.Overlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手机 / 平板主界面（纯原生 Android Views + `dev.spixed.atelier`）。
 *
 * 三个页签：**远程** / **共享本机** / **设置**。
 * - 根宿主 `rootHost` 关闭裁剪，统一承载 `Overlay` / `FormSheet` / `InputPrompt` / `Dock` / `Flyout` / `Notice`。
 * - 窄屏底部横向 `ChoiceRail`，宽屏（>= 600dp）自动切换为左侧纵向 `ChoiceRail(setVertical(true))`；双列内容仅在 >= 840dp 启用。
 * - 返回键优先交给 `Overlay.dismissTop(rootHost)` 消费。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainActivity : ComponentActivity() {
    private val app get() = AirhandApp.instance

    private var currentTab: Int = TAB_CONNECT
    private var currentDark: Boolean = false
    private var useNavRail: Boolean = false
    private var useTwoColumn: Boolean = false
    private var safeTopPx: Int = 0
    private var safeBottomPx: Int = 0
    private var safeLeftPx: Int = 0
    private var safeRightPx: Int = 0
    private var imeBottomPx: Int = 0
    private var launchedSession: RemoteSession? = null

    private lateinit var rootHost: FrameLayout
    private lateinit var shellContainer: LinearLayout
    private lateinit var navWrap: FrameLayout
    private lateinit var navRail: ChoiceRail
    private lateinit var contentHost: FrameLayout

    private lateinit var connectTab: ConnectTabView
    private lateinit var shareTab: ShareTabView
    private lateinit var settingsTab: SettingsTabView

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            HostService.start(this, r.resultCode, data)
        } else {
            NativeUi.showNotice(rootHost, getString(R.string.share_cancelled), currentDark, noticeBottomSpace())
        }
    }

    private val startSharePermsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        shareTab.refreshPermissions()
        launchMediaProjection()
    }

    private val singlePermLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        shareTab.refreshPermissions()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        currentTab = savedInstanceState?.getInt(STATE_TAB)
            ?: intent?.getIntExtra(EXTRA_TAB, TAB_CONNECT)
            ?: TAB_CONNECT
        currentDark = QingwanPalette.isDark(this, app.settings.value.themeMode)
        useNavRail = usesNavRailConfig(resources.configuration)
        useTwoColumn = usesTwoColumnConfig(resources.configuration)

        buildHierarchy()
        setContentView(rootHost)
        rebuildShellForOrientation()
        applyInsets()
        syncWideLayoutToTabs()
        applyTheme(currentDark)
        switchTab(currentTab, animate = false)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (Overlay.dismissTop(rootHost)) return
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })

        observeState()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_TAB, currentTab)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_TAB)) {
            val next = intent.getIntExtra(EXTRA_TAB, TAB_CONNECT).coerceIn(TAB_CONNECT, TAB_SETTINGS)
            switchTab(next, animate = true)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nextNavRail = usesNavRailConfig(newConfig)
        val nextTwoColumn = usesTwoColumnConfig(newConfig)
        val navChanged = nextNavRail != useNavRail
        val colChanged = nextTwoColumn != useTwoColumn
        if (navChanged || colChanged) {
            useNavRail = nextNavRail
            useTwoColumn = nextTwoColumn
            if (navChanged) {
                rebuildShellForOrientation()
                applyInsets()
            }
            syncWideLayoutToTabs()
        }
        val nextDark = QingwanPalette.isDark(this, app.settings.value.themeMode)
        if (nextDark != currentDark) {
            applyTheme(nextDark)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::shareTab.isInitialized) shareTab.refreshPermissions()
    }

    private fun buildHierarchy() {
        rootHost = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        shellContainer = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }

        contentHost = FrameLayout(this).apply {
            clipChildren = true
            clipToPadding = true
        }

        connectTab = ConnectTabView(
            context = this,
            rootHost = rootHost,
            onOpenSettings = { switchTab(TAB_SETTINGS, animate = true) },
            noticeBottomSpace = ::noticeBottomSpace,
        )
        shareTab = ShareTabView(
            context = this,
            rootHost = rootHost,
            onRequestStartShare = { needed ->
                if (needed.isNotEmpty()) {
                    startSharePermsLauncher.launch(needed.toTypedArray())
                } else {
                    launchMediaProjection()
                }
            },
            onRequestRuntimePerms = { perms -> singlePermLauncher.launch(perms) },
            noticeBottomSpace = ::noticeBottomSpace,
        )
        settingsTab = SettingsTabView(
            context = this,
            rootHost = rootHost,
            scope = lifecycleScope,
            noticeBottomSpace = ::noticeBottomSpace,
        )

        contentHost.addView(connectTab, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        contentHost.addView(shareTab, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        contentHost.addView(settingsTab, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        navWrap = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        navRail = ChoiceRail(
            this,
            getString(R.string.tab_connect),
            getString(R.string.tab_share),
            getString(R.string.tab_settings),
        ).apply {
            select(currentTab, false)
            onChange { idx -> switchTab(idx, animate = false) }
        }
        navWrap.addView(navRail)

        rootHost.addView(shellContainer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        ViewCompat.setOnApplyWindowInsetsListener(rootHost) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            safeTopPx = bars.top
            safeBottomPx = bars.bottom
            safeLeftPx = bars.left
            safeRightPx = bars.right
            imeBottomPx = ime.bottom
            applyInsets()
            insets
        }
    }

    private fun rebuildShellForOrientation() {
        val dp = { v: Float -> NativeUi.dp(this, v) }
        shellContainer.removeAllViews()

        if (useNavRail) {
            shellContainer.orientation = LinearLayout.HORIZONTAL
            navWrap.translationZ = dp(4f).toFloat()
            navWrap.background = null
            navRail.setVertical(true)
            navRail.capsule(false)
            navRail.setHeightDp(72f)
            navRail.layoutParams = FrameLayout.LayoutParams(dp(72f), dp(248f), Gravity.CENTER_VERTICAL)
            shellContainer.addView(navWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
            shellContainer.addView(contentHost, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        } else {
            shellContainer.orientation = LinearLayout.VERTICAL
            navWrap.translationZ = 0f
            navWrap.setBackgroundColor(QingwanPalette.resolve(currentDark).background)
            navRail.setVertical(false)
            navRail.capsule(true)
            navRail.setHeightDp(58f)
            navRail.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            shellContainer.addView(contentHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            shellContainer.addView(navWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val scheme = QingwanPalette.resolve(currentDark)
        NativeUi.styleNavRail(navRail, scheme, MotionPresets.componentThemeFor(currentDark))
        navRail.stroke(scheme.border, 1f)
    }

    private fun applyInsets() {
        val dp = { v: Float -> NativeUi.dp(this, v) }
        if (useNavRail) {
            navWrap.visibility = View.VISIBLE
            navWrap.setPadding(
                safeLeftPx + dp(12f),
                safeTopPx + dp(16f),
                dp(8f),
                safeBottomPx + dp(16f),
            )
            contentHost.setPadding(0, 0, safeRightPx, maxOf(safeBottomPx, imeBottomPx))
        } else {
            val hideBottomNav = imeBottomPx > safeBottomPx + dp(80f)
            navWrap.visibility = if (hideBottomNav) View.GONE else View.VISIBLE
            navWrap.setPadding(
                safeLeftPx + dp(14f),
                dp(6f),
                safeRightPx + dp(14f),
                safeBottomPx + dp(10f),
            )
            contentHost.setPadding(safeLeftPx, 0, safeRightPx, if (hideBottomNav) imeBottomPx else 0)
        }

        connectTab.setTopPadding(safeTopPx)
        shareTab.setTopPadding(safeTopPx)
        settingsTab.setTopPadding(safeTopPx)
    }

    private fun syncWideLayoutToTabs() {
        val constrainSingle = useNavRail && !useTwoColumn
        connectTab.setLayoutMode(useTwoColumn, constrainSingle)
        shareTab.setLayoutMode(useTwoColumn, constrainSingle)
        settingsTab.setLayoutMode(useTwoColumn, constrainSingle)
    }

    private fun applyTheme(dark: Boolean) {
        currentDark = dark
        val scheme = QingwanPalette.resolve(dark)
        val theme = MotionPresets.componentThemeFor(dark)

        rootHost.setBackgroundColor(scheme.background)
        contentHost.setBackgroundColor(scheme.background)
        shellContainer.setBackgroundColor(scheme.background)
        if (useNavRail) {
            navWrap.background = null
        } else {
            navWrap.setBackgroundColor(scheme.background)
        }

        refreshNavIcons()
        NativeUi.styleNavRail(navRail, scheme, theme)
        navRail.capsule(!useNavRail)
        navRail.stroke(scheme.border, 1f)

        connectTab.applyTheme(dark)
        shareTab.applyTheme(dark)
        settingsTab.applyTheme(dark)

        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !dark
        controller.isAppearanceLightNavigationBars = !dark
    }

    private fun refreshNavIcons() {
        navRail.icon(TAB_CONNECT, NativeUi.Icons.devices(this, null, 20f))
        navRail.icon(TAB_SHARE, NativeUi.Icons.shareScreen(this, null, 20f))
        navRail.icon(TAB_SETTINGS, NativeUi.Icons.settings(this, null, 20f))
    }

    private fun switchTab(index: Int, animate: Boolean) {
        val clamped = index.coerceIn(TAB_CONNECT, TAB_SETTINGS)
        currentTab = clamped
        if (navRail.selected() != clamped) {
            navRail.select(clamped, animate)
        }
        connectTab.visibility = if (clamped == TAB_CONNECT) View.VISIBLE else View.GONE
        shareTab.visibility = if (clamped == TAB_SHARE) View.VISIBLE else View.GONE
        settingsTab.visibility = if (clamped == TAB_SETTINGS) View.VISIBLE else View.GONE
        if (clamped == TAB_SHARE) shareTab.refreshPermissions()
    }

    private fun noticeBottomSpace(): Int {
        val dp = { v: Float -> NativeUi.dp(this, v) }
        return if (useNavRail) {
            safeBottomPx + dp(20f)
        } else {
            safeBottomPx + dp(84f)
        }
    }

    private fun launchMediaProjection() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun observeState() {
        // 自动检查更新
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.updater.autoCheck()
                app.updater.state.collect { st ->
                    if (st is UpdateState.Available && app.updater.announce(st.release)) {
                        NativeUi.showNotice(
                            rootHost,
                            getString(R.string.update_found, st.release.version),
                            currentDark,
                            noticeBottomSpace(),
                        )
                    }
                }
            }
        }

        // 未读崩溃日志提醒
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                CrashLog.unseen.first { it }
                withContext(Dispatchers.IO) { CrashLog.markSeen() }
                NativeUi.showNotice(rootHost, getString(R.string.crash_log_notice), currentDark, noticeBottomSpace())
            }
        }

        // 主题与基础状态同步
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.settings.flow.collect { st ->
                    val nextDark = QingwanPalette.isDark(this@MainActivity, st.themeMode)
                    if (nextDark != currentDark) {
                        applyTheme(nextDark)
                    }
                }
            }
        }

        // 远程页签状态
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.controller.server.collect { connectTab.updateServer(it) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.devices.flow.collect { connectTab.updateDevices(it) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.session
                    .flatMapLatest { s ->
                        if (s == null) {
                            flowOf(SessionSnapshot(null, null, "", ""))
                        } else {
                            combine(s.phase, s.hostName, s.hostOs) { p, name, os ->
                                SessionSnapshot(s, p, name, os)
                            }
                        }
                    }
                    .collect { snap ->
                        connectTab.updateSession(snap.session, snap.phase, snap.name, snap.os)
                        val s = snap.session
                        if (s != null && snap.phase is RemoteSession.Phase.Live && launchedSession !== s) {
                            launchedSession = s
                            startActivity(Intent(this@MainActivity, SessionActivity::class.java))
                        }
                        if (s == null) launchedSession = null
                    }
            }
        }

        // 共享本机页签状态
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(HostState.flow, app.pairing.flow, app.settings.flow) { h, p, s ->
                    Triple(h, p, s)
                }.collect { (h, p, s) ->
                    shareTab.updateState(h, p, s)
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                InputService.connected.collect { shareTab.refreshPermissions() }
            }
        }

        // 设置页签状态
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val partA = combine(app.settings.flow, app.controller.server, app.devices.flow) { s, srv, devs ->
                    Triple(s, srv, devs)
                }
                val partB = combine(HostState.flow, app.pairing.flow, CrashLog.summary, app.updater.state) { h, p, c, u ->
                    SettingsExtra(h, p?.paired?.size ?: 0, c, u)
                }
                combine(partA, partB) { (s, srv, devs), extra ->
                    settingsTab.updateState(s, srv, devs, extra.host, extra.pairedCount, extra.crashes, extra.update)
                }.collect {}
            }
        }
    }

    private fun usesNavRailConfig(cfg: Configuration): Boolean = cfg.screenWidthDp >= 600
    private fun usesTwoColumnConfig(cfg: Configuration): Boolean = cfg.screenWidthDp >= 840

    private data class SessionSnapshot(
        val session: RemoteSession?,
        val phase: RemoteSession.Phase?,
        val name: String,
        val os: String,
    )

    private data class SettingsExtra(
        val host: HostStatus,
        val pairedCount: Int,
        val crashes: CrashLog.Summary,
        val update: UpdateState,
    )

    companion object {
        private const val STATE_TAB = "active_tab"
        const val EXTRA_TAB = "tab"
        const val TAB_CONNECT = 0
        const val TAB_SHARE = 1
        const val TAB_SETTINGS = 2
    }
}
