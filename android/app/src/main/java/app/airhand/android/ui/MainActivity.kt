package app.airhand.android.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ScreenShare
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.controller.RemoteSession
import app.airhand.android.core.CrashLog
import app.airhand.android.core.UpdateState
import app.airhand.android.host.HostState
import app.airhand.android.ui.components.AirhandBottomBar
import app.airhand.android.ui.components.AirhandNavItem
import app.airhand.android.ui.components.AirhandNavRail
import app.airhand.android.ui.components.AirhandSheetHostState
import app.airhand.android.ui.components.LocalAirhandSheetHost
import app.airhand.android.ui.phone.ConnectTab
import app.airhand.android.ui.phone.SettingsTab
import app.airhand.android.ui.phone.ShareTab
import app.airhand.android.ui.session.SessionActivity
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.AirhandTheme
import app.airhand.android.ui.theme.AirhandTransitions
import app.airhand.android.ui.theme.rememberReducedMotion
import app.airhand.android.ui.tv.TvActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 手机 / 平板的主界面：三个页签
 *
 * * **远程**：输入控制码连接别的设备，下面是连接过的设备，点一下就连；
 * * **共享本机**：让别人看 / 操作这台手机（控制码、谁在看、权限）；
 * * **设置**：服务器、本机名称、默认画质和操作方式等。
 *
 * 从电视的桌面打开（或者在电视上点了手机图标）时转到 [TvActivity]。
 */
class MainActivity : ComponentActivity() {
    private val pendingTab = mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (AirhandApp.isTv(this)) {
            startActivity(Intent(this, TvActivity::class.java))
            finish()
            return
        }
        enableEdgeToEdge()
        setContent {
            val st by AirhandApp.instance.settings.flow.collectAsState()
            var tab by rememberSaveable {
                mutableIntStateOf(intent?.getIntExtra(EXTRA_TAB, TAB_CONNECT) ?: TAB_CONNECT)
            }
            val overrideTab = pendingTab.value
            LaunchedEffect(overrideTab) {
                if (overrideTab != null) {
                    tab = overrideTab
                    pendingTab.value = null
                }
            }
            AirhandTheme(mode = st.themeMode) {
                PhoneHome(tab) { tab = it }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_TAB)) {
            pendingTab.value = intent.getIntExtra(EXTRA_TAB, TAB_CONNECT)
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_CONNECT = 0
        const val TAB_SHARE = 1
        const val TAB_SETTINGS = 2
    }
}

@Composable
private fun PhoneHome(tab: Int, onTab: (Int) -> Unit) {
    val app = AirhandApp.instance
    val ctx = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val host by HostState.flow.collectAsState()
    val session by app.session.collectAsState()
    val reduced = rememberReducedMotion()
    val sheetHost = remember { AirhandSheetHostState() }

    val backdropScale by animateFloatAsState(
        targetValue = if (sheetHost.isAnyOpen) 0.97f else 1f,
        animationSpec = AirhandMotion.morph(reduced),
        label = "sheetBackdropScale",
    )
    val backdropRadius by animateDpAsState(
        targetValue = if (sheetHost.isAnyOpen) 18.dp else 0.dp,
        animationSpec = AirhandMotion.morph(reduced),
        label = "sheetBackdropRadius",
    )

    // 连上了（或者在等对方上线时对方上线了）：打开远程画面
    LaunchedEffect(session) {
        val s = session ?: return@LaunchedEffect
        var opened = false
        s.phase.collect { p ->
            if (p is RemoteSession.Phase.Live && !opened) {
                opened = true
                ctx.startActivity(Intent(ctx, SessionActivity::class.java))
            }
        }
    }

    // 自动检查更新（打开了的话，最多 6 小时一次）。自动检查找到了新版本：提示一次，点"更新"就下载安装
    LaunchedEffect(Unit) {
        app.updater.autoCheck()
        app.updater.state.collect { st ->
            if (st is UpdateState.Available && app.updater.announce(st.release)) {
                val r = snackbar.showSnackbar(
                    ctx.getString(R.string.update_found, st.release.version),
                    ctx.getString(R.string.update_now),
                    withDismissAction = true,
                    duration = SnackbarDuration.Long,
                )
                if (r == SnackbarResult.ActionPerformed) app.updater.install(ctx)
            }
        }
    }

    // 之前意外退出过（闪退、无响应、正在用的时候被系统杀掉，见 CrashLog）：提示一次，可以去设置里复制崩溃日志反馈
    LaunchedEffect(Unit) {
        CrashLog.unseen.first { it }
        withContext(Dispatchers.IO) { CrashLog.markSeen() }
        val r = snackbar.showSnackbar(
            ctx.getString(R.string.crash_log_notice),
            ctx.getString(R.string.crash_log_view),
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        if (r == SnackbarResult.ActionPerformed) onTab(MainActivity.TAB_SETTINGS)
    }

    val navItems = listOf(
        AirhandNavItem(
            id = MainActivity.TAB_CONNECT,
            label = stringResource(R.string.tab_connect),
            icon = Icons.Outlined.Devices,
        ),
        AirhandNavItem(
            id = MainActivity.TAB_SHARE,
            label = stringResource(R.string.tab_share),
            icon = Icons.AutoMirrored.Outlined.ScreenShare,
            badgeActive = host.running,
        ),
        AirhandNavItem(
            id = MainActivity.TAB_SETTINGS,
            label = stringResource(R.string.tab_settings),
            icon = Icons.Outlined.Settings,
        ),
    )

    val safeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)

    CompositionLocalProvider(LocalAirhandSheetHost provides sheetHost) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = backdropScale
                        scaleY = backdropScale
                        if (backdropRadius > 0.dp) {
                            shape = RoundedCornerShape(backdropRadius)
                            clip = true
                        }
                    }
                    .background(MaterialTheme.colorScheme.background),
            ) {
                val isWide = maxWidth >= 600.dp

                val contentBody: @Composable (Modifier) -> Unit = { contentModifier ->
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = {
                            AirhandTransitions.tabSwitch(
                                forward = targetState > initialState,
                                reduced = reduced,
                            )
                        },
                        label = "mainTabSwitch",
                    ) { currentTab ->
                        when (currentTab) {
                            MainActivity.TAB_SHARE -> ShareTab(contentModifier, snackbar)
                            MainActivity.TAB_SETTINGS -> SettingsTab(contentModifier, snackbar)
                            else -> ConnectTab(contentModifier, snackbar, onOpenSettings = { onTab(MainActivity.TAB_SETTINGS) })
                        }
                    }
                }

                if (isWide) {
                    Row(Modifier.fillMaxSize()) {
                        AirhandNavRail(
                            items = navItems,
                            selectedId = tab,
                            onSelect = onTab,
                        )
                        Scaffold(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentWindowInsets = safeInsets.only(WindowInsetsSides.Vertical + WindowInsetsSides.End),
                            snackbarHost = {
                                Box(
                                    Modifier
                                        .navigationBarsPadding()
                                        .padding(bottom = 12.dp),
                                ) {
                                    SnackbarHost(snackbar)
                                }
                            },
                        ) { padding ->
                            contentBody(Modifier.fillMaxSize().padding(padding))
                        }
                    }
                } else {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        contentWindowInsets = safeInsets,
                        snackbarHost = {
                            Box(Modifier.padding(bottom = 8.dp)) {
                                SnackbarHost(snackbar)
                            }
                        },
                        bottomBar = {
                            AirhandBottomBar(
                                items = navItems,
                                selectedId = tab,
                                onSelect = onTab,
                            )
                        },
                    ) { padding ->
                        contentBody(Modifier.fillMaxSize().padding(padding))
                    }
                }
            }
        }
    }
}