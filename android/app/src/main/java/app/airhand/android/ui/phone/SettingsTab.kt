package app.airhand.android.ui.phone

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mouse
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.NewReleases
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.StayCurrentLandscape
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.airhand.android.AirhandApp
import app.airhand.android.BuildConfig
import app.airhand.android.R
import app.airhand.android.controller.VideoDecoder
import app.airhand.android.core.Code
import app.airhand.android.core.Codec
import app.airhand.android.core.CrashLog
import app.airhand.android.core.Native
import app.airhand.android.core.Preset
import app.airhand.android.core.Quality
import app.airhand.android.core.ServerState
import app.airhand.android.core.ThemeMode
import app.airhand.android.core.UpdateChannel
import app.airhand.android.core.UpdateProblem
import app.airhand.android.core.UpdateState
import app.airhand.android.data.HostCode
import app.airhand.android.data.OrientationMode
import app.airhand.android.data.SavedDevice
import app.airhand.android.data.Settings
import app.airhand.android.data.TouchMode
import app.airhand.android.data.WheelMode
import app.airhand.android.host.HostService
import app.airhand.android.host.HostState
import app.airhand.android.host.HostStatus
import app.airhand.android.ui.ConfirmDialog
import app.airhand.android.ui.EditTextDialog
import app.airhand.android.ui.Messages
import app.airhand.android.ui.QualityControls
import app.airhand.android.ui.SectionTitle
import app.airhand.android.ui.TopStatusFade
import app.airhand.android.ui.components.AirhandBottomSheet
import app.airhand.android.ui.components.AirhandButton
import app.airhand.android.ui.components.AirhandButtonVariant
import app.airhand.android.ui.components.AirhandDivider
import app.airhand.android.ui.components.AirhandOptionSheet
import app.airhand.android.ui.components.AirhandSectionCard
import app.airhand.android.ui.components.AirhandSegmentedControl
import app.airhand.android.ui.components.AirhandSlider
import app.airhand.android.ui.components.AirhandSwitch
import app.airhand.android.ui.session.Gestures
import app.airhand.android.ui.rememberTopBarInset
import app.airhand.android.ui.snapPercent
import app.airhand.android.ui.theme.AirhandTransitions
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.Mono
import app.airhand.android.ui.theme.airhandPressable
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 一级设置分类（与会话悬浮窗的分类完全对齐） */
private enum class SettingsCategory {
    VIDEO,
    AUDIO,
    MOUSE_TOUCH,
    KEYBOARD,
    ON_SCREEN_KEYS,
    NETWORK_DEVICE,
    ABOUT,
}

/** "设置"页：一级分类导航 + 二级详情页（宽屏自动切换为 Master-Detail 双栏），所有设置保存在应用私有目录里 */
@Composable
fun SettingsTab(modifier: Modifier, snackbar: SnackbarHostState) {
    val app = AirhandApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by app.settings.flow.collectAsState()
    val server by app.controller.server.collectAsState()
    val devices by app.devices.flow.collectAsState()
    val host by HostState.flow.collectAsState()
    val paired = app.pairing.flow.collectAsState().value?.paired?.size ?: 0
    val crashes by CrashLog.summary.collectAsState()
    val update by app.updater.state.collectAsState()
    var categoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val category = categoryName?.let { n -> SettingsCategory.entries.firstOrNull { it.name == n } }
    var dialog by remember { mutableStateOf<String?>(null) }
    val reduced = rememberReducedMotion()

    @Composable
    fun ThemeCard(modifier: Modifier = Modifier) {
        AirhandSectionCard(modifier) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Palette, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.theme_title), style = MaterialTheme.typography.titleSmall)
                }
                Spacer(Modifier.height(12.dp))
                AirhandSegmentedControl(
                    options = ThemeMode.entries,
                    selected = s.themeMode,
                    onSelect = { m -> app.updateSettings { it.copy(themeMode = m) } },
                    label = { themeName(it) },
                )
            }
        }
    }

    @Composable
    fun categoryTitle(cat: SettingsCategory): String = stringResource(
        when (cat) {
            SettingsCategory.VIDEO -> R.string.cat_video
            SettingsCategory.AUDIO -> R.string.cat_audio
            SettingsCategory.MOUSE_TOUCH -> R.string.cat_mouse_touch
            SettingsCategory.KEYBOARD -> R.string.cat_keyboard
            SettingsCategory.ON_SCREEN_KEYS -> R.string.cat_on_screen_keys
            SettingsCategory.NETWORK_DEVICE -> R.string.cat_network_device
            SettingsCategory.ABOUT -> R.string.cat_about_data
        },
    )

    @Composable
    fun categorySummary(cat: SettingsCategory): String {
        val onText = stringResource(R.string.on)
        val offText = stringResource(R.string.off)
        return when (cat) {
            SettingsCategory.VIDEO -> {
                val defQ = s.resolvedQuality(VideoDecoder.decodable.firstOrNull { it in Codec.PRIORITY } ?: Codec.H264)
                val matched = Preset.match(defQ)
                val qualitySummary = matched?.let { presetName(it) } ?: stringResource(R.string.preset_custom)
                "$qualitySummary · ${orientationModeName(s.orientationMode)}"
            }
            SettingsCategory.AUDIO -> "${stringResource(R.string.play_audio)} ${if (s.audio) onText else offText} · ${stringResource(R.string.av_sync)} ${if (s.avSync) onText else offText}"
            SettingsCategory.MOUSE_TOUCH -> "${touchModeName(s.touchMode)} · ${stringResource(R.string.percent, s.wheelSpeed)} / ${stringResource(R.string.percent, s.touchScrollSpeed)}"
            SettingsCategory.KEYBOARD -> "${stringResource(R.string.double_tap_keyboard)} ${if (s.doubleTapKeyboard) onText else offText}"
            SettingsCategory.ON_SCREEN_KEYS -> "${stringResource(R.string.nav_keys)} ${if (s.navKeys) onText else offText}"
            SettingsCategory.NETWORK_DEVICE -> "${s.server} · ${Messages.server(ctx, server)}"
            SettingsCategory.ABOUT -> when {
                app.updater.enabled && update is UpdateState.Available -> Messages.update(ctx, update)
                crashes.count > 0 -> "${stringResource(R.string.crash_log)} · ${pluralStringResource(R.plurals.crash_log_count, crashes.count, crashes.count, Messages.ago(ctx, crashes.latest))}"
                else -> "${stringResource(R.string.version_value, BuildConfig.VERSION_NAME, Native.protocolVersion())} · ${stringResource(R.string.clear_devices_desc, devices.size)}"
            }
        }
    }

    fun categoryIcon(cat: SettingsCategory): ImageVector = when (cat) {
        SettingsCategory.VIDEO -> Icons.Outlined.HighQuality
        SettingsCategory.AUDIO -> Icons.AutoMirrored.Outlined.VolumeUp
        SettingsCategory.MOUSE_TOUCH -> Icons.Outlined.Mouse
        SettingsCategory.KEYBOARD -> Icons.Outlined.Keyboard
        SettingsCategory.ON_SCREEN_KEYS -> Icons.Outlined.SportsEsports
        SettingsCategory.NETWORK_DEVICE -> Icons.Outlined.Dns
        SettingsCategory.ABOUT -> Icons.Outlined.Info
    }

    val topInset = rememberTopBarInset()

    BoxWithConstraints(modifier) {
        val isWide = maxWidth >= 600.dp
        BackHandler(enabled = !isWide && category != null) { categoryName = null }

        if (isWide) {
            val activeCategory = category ?: SettingsCategory.VIDEO
            val leftWidth = (maxWidth * 0.36f).coerceIn(260.dp, 320.dp)
            Row(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .width(leftWidth)
                        .fillMaxHeight(),
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(top = topInset, bottom = 24.dp),
                    ) {
                        Text(
                            stringResource(R.string.tab_settings),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 12.dp),
                        )
                        ThemeCard(Modifier.padding(horizontal = 16.dp))
                        Spacer(Modifier.height(12.dp))
                        AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                            SettingsCategory.entries.forEachIndexed { idx, cat ->
                                if (idx > 0) AirhandDivider(startIndent = 54.dp)
                                CategoryRow(
                                    icon = categoryIcon(cat),
                                    title = categoryTitle(cat),
                                    summary = categorySummary(cat),
                                    selected = cat == activeCategory,
                                    showChevron = false,
                                    onClick = { categoryName = cat.name },
                                )
                            }
                        }
                    }
                    TopStatusFade(topInset)
                }
                Box(
                    Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                ) {
                    AnimatedContent(
                        targetState = activeCategory,
                        transitionSpec = {
                            AirhandTransitions.tabSwitch(
                                forward = targetState.ordinal > initialState.ordinal,
                                reduced = reduced,
                            )
                        },
                        label = "settingsWideDetail",
                    ) { current ->
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                        ) {
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(top = topInset, bottom = 24.dp),
                            ) {
                                Column(Modifier.widthIn(max = 680.dp)) {
                                    Text(
                                        categoryTitle(current),
                                        style = MaterialTheme.typography.titleLarge,
                                        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 12.dp),
                                    )
                                    SettingsCategoryDetail(
                                        current = current,
                                        s = s,
                                        server = server,
                                        devices = devices,
                                        host = host,
                                        savedCode = host.code ?: app.hostCodes.load()?.code?.toString(),
                                        paired = paired,
                                        crashes = crashes,
                                        update = update,
                                        onOpenDialog = { dialog = it },
                                    )
                                }
                            }
                            TopStatusFade(topInset)
                        }
                    }
                }
            }
        } else {
            AnimatedContent(
                targetState = category,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    AirhandTransitions.subpageSlide(
                        forward = targetState != null,
                        reduced = reduced,
                    )
                },
                label = "settingsCategoryTransition",
            ) { current ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(top = topInset, bottom = 24.dp),
                    ) {
                        if (current == null) {
                            Text(
                                stringResource(R.string.tab_settings),
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 12.dp),
                            )
                            ThemeCard(Modifier.padding(horizontal = 16.dp))
                            Spacer(Modifier.height(12.dp))

                            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                                listOf(
                                    SettingsCategory.VIDEO,
                                    SettingsCategory.AUDIO,
                                    SettingsCategory.MOUSE_TOUCH,
                                    SettingsCategory.KEYBOARD,
                                    SettingsCategory.ON_SCREEN_KEYS,
                                ).forEachIndexed { idx, cat ->
                                    if (idx > 0) AirhandDivider(startIndent = 54.dp)
                                    CategoryRow(categoryIcon(cat), categoryTitle(cat), categorySummary(cat)) {
                                        categoryName = cat.name
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))

                            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                                CategoryRow(
                                    categoryIcon(SettingsCategory.NETWORK_DEVICE),
                                    categoryTitle(SettingsCategory.NETWORK_DEVICE),
                                    categorySummary(SettingsCategory.NETWORK_DEVICE),
                                ) { categoryName = SettingsCategory.NETWORK_DEVICE.name }
                                AirhandDivider(startIndent = 54.dp)
                                CategoryRow(
                                    categoryIcon(SettingsCategory.ABOUT),
                                    categoryTitle(SettingsCategory.ABOUT),
                                    categorySummary(SettingsCategory.ABOUT),
                                ) { categoryName = SettingsCategory.ABOUT.name }
                            }
                        } else {
                            Row(
                                Modifier.padding(start = 10.dp, top = 12.dp, end = 20.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .airhandPressable(pressedScale = 0.92f) { categoryName = null },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back))
                                }
                                Spacer(Modifier.width(4.dp))
                                Text(categoryTitle(current), style = MaterialTheme.typography.titleLarge)
                            }
                            SettingsCategoryDetail(
                                current = current,
                                s = s,
                                server = server,
                                devices = devices,
                                host = host,
                                savedCode = host.code ?: app.hostCodes.load()?.code?.toString(),
                                paired = paired,
                                crashes = crashes,
                                update = update,
                                onOpenDialog = { dialog = it },
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    TopStatusFade(topInset)
                }
            }
        }
    }

    when (dialog) {
        "server" -> EditTextDialog(
            title = stringResource(R.string.server_address),
            initial = s.server,
            placeholder = "relay.example.com:4433",
            supporting = stringResource(R.string.server_address_hint),
            keyboardType = KeyboardType.Uri,
            validate = { v -> if (validServer(v)) null else ctx.getString(R.string.server_address_invalid) },
            onDismiss = { dialog = null },
            onSave = { v ->
                dialog = null
                app.updateSettings { it.copy(server = v.trim()) }
            },
        )
        "fingerprint" -> EditTextDialog(
            title = stringResource(R.string.server_fingerprint),
            initial = s.fingerprint,
            placeholder = "3A:5F:…",
            supporting = stringResource(R.string.fingerprint_hint),
            singleLine = false,
            validate = { v -> Native.checkFingerprint(v)?.let { ctx.getString(R.string.fingerprint_invalid) } },
            onDismiss = { dialog = null },
            onSave = { v ->
                dialog = null
                // 第一次连接时记下的指纹也不要了：填了指纹就用填的，清空了就下次连接时重新记
                app.updateSettings { it.copy(fingerprint = v.trim(), trustedServer = "", trustedFp = "") }
            },
        )
        "name" -> EditTextDialog(
            title = stringResource(R.string.device_name),
            initial = s.deviceName,
            placeholder = app.settings.deviceName(),
            supporting = stringResource(R.string.device_name_hint),
            onDismiss = { dialog = null },
            onSave = { v ->
                dialog = null
                app.updateSettings { it.copy(deviceName = v.trim()) }
            },
        )
        "newCode" -> ConfirmDialog(
            title = stringResource(R.string.share_new_code_title),
            text = stringResource(R.string.share_new_code_text),
            confirm = stringResource(R.string.share_new_code),
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                if (host.running) {
                    HostService.newCode()
                } else {
                    // 没在共享：忘掉保存的控制码，下次共享时服务器分配新的（旧的绑定 180 天不用会被清理）；
                    // 配对也全部重来（和共享时更换控制码一样）：新的配对码，配对过的都忘掉
                    app.hostCodes.save(null)
                    app.pairing.save(null)
                    HostState.update { it.copy(code = null) }
                    scope.launch { snackbar.showSnackbar(ctx.getString(R.string.settings_code_reset)) }
                }
            },
        )
        "forgetPaired" -> ConfirmDialog(
            title = stringResource(R.string.share_forget_paired_title),
            text = stringResource(R.string.share_forget_paired_text),
            confirm = stringResource(R.string.forget),
            destructive = true,
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                app.forgetPaired()
            },
        )
        "preset" -> {
            val defQ = s.resolvedQuality(VideoDecoder.decodable.firstOrNull { it in Codec.PRIORITY } ?: Codec.H264)
            val autoCodec = Codec.fromWire(s.codec) == null
            AirhandBottomSheet(
                onDismissRequest = { dialog = null },
                title = stringResource(R.string.default_quality),
            ) {
                QualityControls(
                    quality = defQ,
                    usableCodecs = Codec.PRIORITY.reversed().filter { it in VideoDecoder.decodable },
                    autoCodec = autoCodec,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                    onChange = { next -> app.updateSettings { it.withQualityParams(next) } },
                    onCodecChange = { c -> app.updateSettings { it.withCodecPref(c) } },
                )
            }
        }
        "mode" -> AirhandOptionSheet(
            title = stringResource(R.string.touch_mode),
            options = TouchMode.entries,
            selected = s.touchMode,
            label = { touchModeName(it) },
            description = { touchModeDesc(it) },
            onDismissRequest = { dialog = null },
            onSelect = { m -> app.updateSettings { it.copy(touchMode = m) } },
        )
        "orientationMode" -> AirhandOptionSheet(
            title = stringResource(R.string.orientation_mode),
            options = OrientationMode.entries,
            selected = s.orientationMode,
            label = { orientationModeName(it) },
            description = { orientationModeDesc(it) },
            onDismissRequest = { dialog = null },
            onSelect = { m -> app.updateSettings { it.copy(orientationMode = m) } },
        )
        "wheelSpeed" -> PercentSliderSheet(
            title = stringResource(R.string.wheel_speed),
            initial = s.wheelSpeed,
            min = Settings.WHEEL_SPEED_MIN,
            max = Settings.WHEEL_SPEED_MAX,
            step = Settings.WHEEL_SPEED_STEP,
            onDismiss = { dialog = null },
            onSave = { p ->
                dialog = null
                app.updateSettings { it.copy(wheelSpeed = p) }
            },
        )
        "wheelMode" -> AirhandOptionSheet(
            title = stringResource(R.string.wheel_mode),
            options = WheelMode.entries,
            selected = s.wheelMode,
            label = { wheelModeName(it) },
            description = { wheelModeDesc(it) },
            onDismissRequest = { dialog = null },
            onSelect = { m -> app.updateSettings { it.copy(wheelMode = m) } },
        )
        "touchScrollSpeed" -> PercentSliderSheet(
            title = stringResource(R.string.touch_scroll_speed),
            initial = s.touchScrollSpeed,
            min = Settings.TOUCH_SCROLL_MIN,
            max = Gestures.maxScrollPercent(LocalDensity.current.density, Settings.TOUCH_SCROLL_STEP),
            step = Settings.TOUCH_SCROLL_STEP,
            onDismiss = { dialog = null },
            onSave = { p ->
                dialog = null
                app.updateSettings { it.copy(touchScrollSpeed = p) }
            },
        )
        "updateChannel" -> AirhandOptionSheet(
            title = stringResource(R.string.update_channel),
            options = UpdateChannel.entries,
            selected = s.updateChannel,
            label = { updateChannelName(it) },
            description = { c ->
                stringResource(if (c == UpdateChannel.STABLE) R.string.update_channel_stable_desc else R.string.update_channel_prerelease_desc)
            },
            onDismissRequest = { dialog = null },
            onSelect = { c -> app.updateSettings { it.copy(updateChannel = c) } },
        )
        "crashLog" -> CrashLogSheet(
            onDismiss = { dialog = null },
            onCopy = { text ->
                dialog = null
                app.clipboard.write(text, "Airhand crash log")
                scope.launch { snackbar.showSnackbar(ctx.getString(R.string.copied)) }
            },
            onShare = { text ->
                dialog = null
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Airhand crash log")
                    .putExtra(Intent.EXTRA_TEXT, text)
                runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
            },
            onClear = {
                dialog = null
                scope.launch {
                    withContext(Dispatchers.IO) { CrashLog.clear() }
                    snackbar.showSnackbar(ctx.getString(R.string.crash_log_cleared))
                }
            },
        )
        "clear" -> ConfirmDialog(
            title = stringResource(R.string.clear_devices),
            text = stringResource(R.string.clear_devices_confirm),
            confirm = stringResource(R.string.clear),
            destructive = true,
            onDismiss = { dialog = null },
            onConfirm = {
                dialog = null
                app.devices.clear()
            },
        )
    }
}

@Composable
private fun SettingsCategoryDetail(
    current: SettingsCategory,
    s: Settings,
    server: ServerState,
    devices: List<SavedDevice>,
    host: HostStatus,
    savedCode: String?,
    paired: Int,
    crashes: CrashLog.Summary,
    update: UpdateState,
    onOpenDialog: (String) -> Unit,
) {
    val app = AirhandApp.instance
    val ctx = LocalContext.current
    when (current) {
        SettingsCategory.VIDEO -> {
            val defQ = s.resolvedQuality(VideoDecoder.decodable.firstOrNull { it in Codec.PRIORITY } ?: Codec.H264)
            val matched = Preset.match(defQ)
            val qLabel = matched?.let { presetName(it) }
                ?: "${if (defQ.maxShort == 0) stringResource(R.string.quality_native) else "${defQ.maxShort}p"} · ${defQ.fps}fps · ${Quality.formatKbps(defQ.kbps)}"
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Item(Icons.Outlined.HighQuality, stringResource(R.string.default_quality), qLabel) { onOpenDialog("preset") }
                AirhandDivider(startIndent = 54.dp)
                Toggle(Icons.Outlined.Speed, stringResource(R.string.show_stats), stringResource(R.string.show_stats_desc), s.showStats) { v ->
                    app.updateSettings { it.copy(showStats = v) }
                }
                AirhandDivider(startIndent = 54.dp)
                Item(Icons.Outlined.StayCurrentLandscape, stringResource(R.string.orientation_mode), orientationModeName(s.orientationMode)) {
                    onOpenDialog("orientationMode")
                }
            }
        }
        SettingsCategory.AUDIO -> {
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Toggle(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.play_audio), stringResource(R.string.play_audio_desc), s.audio) { v ->
                    app.updateSettings { it.copy(audio = v) }
                }
                AirhandDivider(startIndent = 54.dp)
                Toggle(Icons.Outlined.Sync, stringResource(R.string.av_sync), stringResource(R.string.av_sync_desc), s.avSync) { v ->
                    app.updateSettings { it.copy(avSync = v) }
                }
            }
        }
        SettingsCategory.MOUSE_TOUCH -> {
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Item(Icons.Outlined.Gesture, stringResource(R.string.touch_mode), touchModeName(s.touchMode)) { onOpenDialog("mode") }
                AirhandDivider(startIndent = 54.dp)
                Toggle(Icons.Outlined.Mouse, stringResource(R.string.local_cursor), stringResource(R.string.local_cursor_desc), s.localCursor) { v ->
                    app.updateSettings { it.copy(localCursor = v) }
                }
            }
            SectionTitle(stringResource(R.string.scroll_section_mouse))
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Item(Icons.Outlined.Speed, stringResource(R.string.wheel_speed), stringResource(R.string.percent, s.wheelSpeed)) { onOpenDialog("wheelSpeed") }
                AirhandDivider(startIndent = 54.dp)
                Item(Icons.Outlined.Mouse, stringResource(R.string.wheel_mode), wheelModeName(s.wheelMode)) { onOpenDialog("wheelMode") }
                AirhandDivider(startIndent = 54.dp)
                Toggle(Icons.Outlined.Gesture, stringResource(R.string.smooth_wheel), stringResource(R.string.smooth_wheel_desc), s.smoothWheel) { v ->
                    app.updateSettings { it.copy(smoothWheel = v) }
                }
                AirhandDivider(startIndent = 54.dp)
                Toggle(Icons.Outlined.SwapVert, stringResource(R.string.reverse_wheel), stringResource(R.string.reverse_wheel_desc), s.reverseWheel) { v ->
                    app.updateSettings { it.copy(reverseWheel = v) }
                }
            }
            SectionTitle(stringResource(R.string.scroll_section_touch))
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Item(Icons.Outlined.TouchApp, stringResource(R.string.touch_scroll_speed), stringResource(R.string.percent, s.touchScrollSpeed)) { onOpenDialog("touchScrollSpeed") }
                AirhandDivider(startIndent = 54.dp)
                Toggle(Icons.Outlined.Gesture, stringResource(R.string.touch_scroll_fling), stringResource(R.string.touch_scroll_fling_desc), s.touchScrollFling) { v ->
                    app.updateSettings { it.copy(touchScrollFling = v) }
                }
            }
        }
        SettingsCategory.KEYBOARD -> {
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Toggle(Icons.Outlined.Keyboard, stringResource(R.string.double_tap_keyboard), stringResource(R.string.double_tap_keyboard_desc), s.doubleTapKeyboard) { v ->
                    app.updateSettings { it.copy(doubleTapKeyboard = v) }
                }
            }
        }
        SettingsCategory.ON_SCREEN_KEYS -> {
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Toggle(Icons.Outlined.Navigation, stringResource(R.string.nav_keys), stringResource(R.string.nav_keys_desc), s.navKeys) { v ->
                    app.updateSettings { it.copy(navKeys = v) }
                }
            }
            Text(
                stringResource(R.string.on_screen_keys_game_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 20.dp, top = 8.dp),
            )
        }
        SettingsCategory.NETWORK_DEVICE -> {
            SectionTitle(stringResource(R.string.settings_server))
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Item(Icons.Outlined.Dns, stringResource(R.string.server_address), s.server) { onOpenDialog("server") }
                AirhandDivider(startIndent = 54.dp)
                val learned = s.learnedFp
                Item(
                    Icons.Outlined.VerifiedUser,
                    stringResource(R.string.server_fingerprint),
                    when {
                        s.fingerprint.isNotBlank() -> s.fingerprint
                        learned != null -> stringResource(R.string.fingerprint_learned, learned.take(16))
                        else -> stringResource(R.string.fingerprint_none)
                    },
                ) { onOpenDialog("fingerprint") }
            }
            Text(
                Messages.server(ctx, server),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 20.dp, top = 8.dp),
            )

            SectionTitle(stringResource(R.string.settings_this_device))
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Item(Icons.Outlined.Smartphone, stringResource(R.string.device_name), app.settings.deviceName()) { onOpenDialog("name") }
                AirhandDivider(startIndent = 54.dp)
                Item(
                    Icons.Outlined.Refresh,
                    stringResource(R.string.share_new_code),
                    if (savedCode != null) stringResource(R.string.settings_current_code, Code.format(savedCode)) else stringResource(R.string.settings_no_code),
                    enabled = savedCode != null,
                ) { onOpenDialog("newCode") }
                AirhandDivider(startIndent = 54.dp)
                Item(
                    Icons.Outlined.VerifiedUser,
                    stringResource(R.string.settings_paired),
                    if (paired > 0) pluralStringResource(R.plurals.settings_paired_count, paired, paired) else stringResource(R.string.settings_paired_none),
                    enabled = paired > 0,
                ) { onOpenDialog("forgetPaired") }
            }
        }
        SettingsCategory.ABOUT -> {
            SectionTitle(stringResource(R.string.settings_data))
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Item(
                    Icons.Outlined.DeleteSweep,
                    stringResource(R.string.clear_devices),
                    stringResource(R.string.clear_devices_desc, devices.size),
                    enabled = devices.isNotEmpty(),
                ) { onOpenDialog("clear") }
            }
            Text(
                stringResource(R.string.data_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, end = 20.dp, top = 8.dp),
            )

            SectionTitle(stringResource(R.string.settings_about))
            AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
                Item(Icons.Outlined.Info, stringResource(R.string.version), stringResource(R.string.version_value, BuildConfig.VERSION_NAME, Native.protocolVersion()))
                if (app.updater.enabled) {
                    AirhandDivider(startIndent = 54.dp)
                    UpdateItems(update, s.updateChannel, s.checkUpdates, onChannel = { onOpenDialog("updateChannel") }) { v ->
                        app.updateSettings { it.copy(checkUpdates = v) }
                    }
                }
                AirhandDivider(startIndent = 54.dp)
                Item(
                    Icons.Outlined.BugReport,
                    stringResource(R.string.crash_log),
                    if (crashes.count == 0) {
                        stringResource(R.string.crash_log_none)
                    } else {
                        pluralStringResource(R.plurals.crash_log_count, crashes.count, crashes.count, Messages.ago(ctx, crashes.latest))
                    },
                    enabled = crashes.count > 0,
                ) { onOpenDialog("crashLog") }
            }
            if (app.updater.enabled) {
                val release = update.release
                val note = when {
                    !app.updater.canInstall -> R.string.update_debug_note
                    release != null -> R.string.update_restart_note
                    else -> null
                }
                if (note != null) {
                    Text(
                        stringResource(note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 24.dp, end = 20.dp, top = 8.dp),
                    )
                }
            }
        }
    }
}

/**
 * 崩溃日志底部抽屉：说明记了什么、内容预览，复制 / 分享 / 清除。
 */
@Composable
private fun CrashLogSheet(onDismiss: () -> Unit, onCopy: (String) -> Unit, onShare: (String) -> Unit, onClear: () -> Unit) {
    val text by produceState<String?>(null) { value = withContext(Dispatchers.IO) { CrashLog.export() } }
    val ready = !text.isNullOrEmpty()
    AirhandBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.crash_log),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.crash_log_text), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Text(
                    text?.take(CRASH_PREVIEW_CHARS) ?: "…",
                    fontFamily = Mono,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AirhandButton(
                    text = stringResource(R.string.clear),
                    variant = AirhandButtonVariant.Danger,
                    onClick = onClear,
                )
                Spacer(Modifier.weight(1f))
                AirhandButton(
                    text = stringResource(R.string.share),
                    variant = AirhandButtonVariant.Secondary,
                    enabled = ready,
                    onClick = { text?.let(onShare) },
                )
                AirhandButton(
                    text = stringResource(R.string.copy),
                    variant = AirhandButtonVariant.Primary,
                    enabled = ready,
                    onClick = { text?.let(onCopy) },
                )
            }
        }
    }
}

/**
 * 自动更新（关于页里，见 core/Update.kt）：现在怎么样（点一下检查 / 更新 / 重试 / 继续安装）、更新说明、更新通道、自动检查
 */
@Composable
private fun UpdateItems(
    state: UpdateState,
    channel: UpdateChannel,
    auto: Boolean,
    onChannel: () -> Unit,
    onAuto: (Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val updater = AirhandApp.instance.updater
    val release = state.release
    val manual = !updater.canInstall || (state is UpdateState.Failed && state.problem == UpdateProblem.Conflict)
    val title = when {
        state is UpdateState.Installing -> stringResource(R.string.update_continue)
        state is UpdateState.Downloading -> stringResource(R.string.update_title)
        release != null && manual -> stringResource(R.string.update_download, release.version)
        release != null -> stringResource(R.string.update_install, release.version)
        else -> stringResource(R.string.update_check)
    }
    val retry = stringResource(R.string.update_retry)
    val status = Messages.update(ctx, state) + if (state is UpdateState.Failed) " · $retry" else ""
    Item(
        Icons.Outlined.SystemUpdate,
        title,
        status,
        enabled = state !is UpdateState.Checking && state !is UpdateState.Downloading,
        warn = state is UpdateState.Failed,
    ) {
        if (release != null || state is UpdateState.Installing) updater.install(ctx) else updater.check()
    }
    if (release != null) {
        AirhandDivider(startIndent = 54.dp)
        Item(Icons.Outlined.Description, stringResource(R.string.update_notes), stringResource(R.string.update_notes_desc)) { updater.openPage(ctx) }
    }
    AirhandDivider(startIndent = 54.dp)
    Item(Icons.Outlined.NewReleases, stringResource(R.string.update_channel), updateChannelName(channel), onClick = onChannel)
    AirhandDivider(startIndent = 54.dp)
    Toggle(Icons.Outlined.Update, stringResource(R.string.update_auto), stringResource(R.string.update_auto_desc), auto, onAuto)
}

@Composable
fun updateChannelName(c: UpdateChannel): String = stringResource(
    when (c) {
        UpdateChannel.STABLE -> R.string.update_channel_stable
        UpdateChannel.PRERELEASE -> R.string.update_channel_prerelease
    },
)

/** 预览只显示开头这么多（长文本放进 Text 里会卡），复制、分享的是全部 */
private const val CRASH_PREVIEW_CHARS = 8_000

/** `host:port`，端口 1–65535（IPv6 写成 `[::1]:4433`） */
fun validServer(v: String): Boolean {
    val s = v.trim()
    val i = s.lastIndexOf(':')
    if (i <= 0 || i == s.length - 1) return false
    val host = s.substring(0, i)
    val port = s.substring(i + 1).toIntOrNull() ?: return false
    if (port !in 1..65535) return false
    if (host.any { it.isWhitespace() }) return false
    return host.startsWith("[") == host.endsWith("]") && (host.startsWith("[") || !host.contains(':'))
}

@Composable
private fun CategoryRow(
    icon: ImageVector,
    title: String,
    summary: String,
    selected: Boolean = false,
    showChevron: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .airhandPressable(pressedScale = 0.99f, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            Spacer(Modifier.height(2.dp))
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showChevron) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Item(
    icon: ImageVector,
    title: String,
    value: String,
    enabled: Boolean = true,
    warn: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val rowMod = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .airhandPressable(enabled = enabled, pressedScale = 0.99f, onClick = onClick)
    } else {
        Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
    }
    Row(
        modifier = rowMod.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = if (warn) Brand.warn else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
            )
        }
    }
}

@Composable
private fun Toggle(icon: ImageVector, title: String, desc: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .airhandPressable(pressedScale = 0.99f) { onChange(!value) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(2.dp))
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        AirhandSwitch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
fun themeName(m: ThemeMode): String = stringResource(
    when (m) {
        ThemeMode.LIGHT -> R.string.theme_light
        ThemeMode.DARK -> R.string.theme_dark
        ThemeMode.SYSTEM -> R.string.theme_system
    },
)

@Composable
fun presetName(p: Preset): String = stringResource(
    when (p) {
        Preset.SAVER -> R.string.preset_saver
        Preset.BALANCED -> R.string.preset_balanced
        Preset.SMOOTH -> R.string.preset_smooth
        Preset.HD -> R.string.preset_hd
        Preset.NATIVE -> R.string.preset_native
        Preset.ULTRA -> R.string.preset_ultra
    },
)

@Composable
fun presetDesc(p: Preset): String = stringResource(
    when (p) {
        Preset.SAVER -> R.string.preset_saver_desc
        Preset.BALANCED -> R.string.preset_balanced_desc
        Preset.SMOOTH -> R.string.preset_smooth_desc
        Preset.HD -> R.string.preset_hd_desc
        Preset.NATIVE -> R.string.preset_native_desc
        Preset.ULTRA -> R.string.preset_ultra_desc
    },
)

@Composable
fun touchModeName(m: TouchMode): String = stringResource(
    when (m) {
        TouchMode.AUTO -> R.string.mode_auto
        TouchMode.TRACKPAD -> R.string.mode_trackpad
        TouchMode.TOUCH -> R.string.mode_touch
    },
)

@Composable
fun touchModeDesc(m: TouchMode): String = stringResource(
    when (m) {
        TouchMode.AUTO -> R.string.mode_auto_desc
        TouchMode.TRACKPAD -> R.string.mode_trackpad_desc
        TouchMode.TOUCH -> R.string.mode_touch_desc
    },
)

@Composable
fun wheelModeName(m: WheelMode): String = stringResource(
    when (m) {
        WheelMode.ADAPTIVE -> R.string.wheel_mode_adaptive
        WheelMode.LINEAR -> R.string.wheel_mode_linear
    },
)

@Composable
fun wheelModeDesc(m: WheelMode): String = stringResource(
    when (m) {
        WheelMode.ADAPTIVE -> R.string.wheel_mode_adaptive_desc
        WheelMode.LINEAR -> R.string.wheel_mode_linear_desc
    },
)

@Composable
fun orientationModeName(m: OrientationMode): String = stringResource(
    when (m) {
        OrientationMode.AUTO -> R.string.orientation_auto
        OrientationMode.FOLLOW_REMOTE -> R.string.orientation_follow_remote
        OrientationMode.LOCK_LANDSCAPE -> R.string.orientation_lock_landscape
        OrientationMode.LOCK_PORTRAIT -> R.string.orientation_lock_portrait
    },
)

@Composable
fun orientationModeDesc(m: OrientationMode): String = stringResource(
    when (m) {
        OrientationMode.AUTO -> R.string.orientation_auto_desc
        OrientationMode.FOLLOW_REMOTE -> R.string.orientation_follow_remote_desc
        OrientationMode.LOCK_LANDSCAPE -> R.string.orientation_lock_landscape_desc
        OrientationMode.LOCK_PORTRAIT -> R.string.orientation_lock_portrait_desc
    },
)

/** 百分比设置底部抽屉（[min]..[max]，按 [step] 取整）：拖动滑块，保存时才写进设置 */
@Composable
private fun PercentSliderSheet(
    title: String,
    initial: Int,
    min: Int,
    max: Int,
    step: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    var value by remember(initial, min, max) { mutableIntStateOf(initial.coerceIn(min, max)) }
    AirhandBottomSheet(
        onDismissRequest = onDismiss,
        title = title,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.percent, min), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.percent, value), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.percent, max), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            AirhandSlider(
                value = value.toFloat(),
                onValueChange = { value = snapPercent(it, min, max, step) },
                valueRange = min.toFloat()..max.toFloat(),
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AirhandButton(
                    text = stringResource(R.string.cancel),
                    variant = AirhandButtonVariant.Secondary,
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
                AirhandButton(
                    text = stringResource(R.string.save),
                    variant = AirhandButtonVariant.Primary,
                    modifier = Modifier.weight(1f),
                    onClick = { onSave(value) },
                )
            }
        }
    }
}