package app.airhand.android.ui.phone

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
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
import app.airhand.android.data.OrientationMode
import app.airhand.android.data.SavedDevice
import app.airhand.android.data.Settings as AppSettings
import app.airhand.android.data.TouchMode
import app.airhand.android.data.WheelMode
import app.airhand.android.host.HostService
import app.airhand.android.host.HostState
import app.airhand.android.host.HostStatus
import app.airhand.android.ui.Messages
import app.airhand.android.ui.session.Gestures
import app.airhand.android.ui.snapPercent
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.motion.ChoiceRail
import dev.spixed.motion.ComponentTheme
import dev.spixed.motion.FormSheet
import dev.spixed.motion.Level
import dev.spixed.motion.OptionRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 「设置」页原生 View（使用 `dev.spixed.motion`）。
 * 所有滑杆均开启 `deferToScroll(true)` 避免与外层 ScrollView 抢手势。
 */
internal class SettingsTabView(
    context: Context,
    private val rootHost: FrameLayout,
    private val scope: CoroutineScope,
    private val noticeBottomSpace: () -> Int,
) : FrameLayout(context) {
    private val app = AirhandApp.instance
    private val scroll = ScrollView(context)
    private val container = LinearLayout(context)

    private var dark = false
    private var scheme: QingwanPalette.Scheme = QingwanPalette.Light
    private var theme: ComponentTheme = MotionPresets.lightComponentTheme

    private var s: AppSettings = app.settings.flow.value
    private var server: ServerState = app.controller.server.value
    private var devices: List<SavedDevice> = app.devices.flow.value
    private var host: HostStatus = HostState.flow.value
    private var pairedCount: Int = app.pairing.flow.value?.paired?.size ?: 0
    private var crashes: CrashLog.Summary = CrashLog.summary.value
    private var update: UpdateState = app.updater.state.value

    private var lastRenderKey: Any? = null
    private var isDraggingSlider = false

    init {
        clipChildren = false
        clipToPadding = false
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.isFillViewport = true
        scroll.overScrollMode = View.OVER_SCROLL_ALWAYS

        container.orientation = LinearLayout.VERTICAL
        container.clipChildren = false
        container.clipToPadding = false
        container.setPadding(0, 0, 0, NativeUi.dp(context, 28f))
        scroll.addView(container, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        render(force = true)
    }

    fun applyTheme(isDark: Boolean) {
        dark = isDark
        scheme = QingwanPalette.resolve(isDark)
        theme = MotionPresets.componentThemeFor(isDark)
        render(force = true)
    }

    fun setTopPadding(topPx: Int) {
        container.setPadding(0, topPx, 0, NativeUi.dp(context, 28f))
    }

    fun updateState(
        settings: AppSettings,
        serverState: ServerState,
        deviceList: List<SavedDevice>,
        hostStatus: HostStatus,
        paired: Int,
        crashSummary: CrashLog.Summary,
        updateState: UpdateState,
    ) {
        s = settings
        server = serverState
        devices = deviceList
        host = hostStatus
        pairedCount = paired
        crashes = crashSummary
        update = updateState
        if (!isDraggingSlider) render(force = false)
    }

    private fun render(force: Boolean) {
        val savedCode = host.code ?: app.hostCodes.load()?.code?.toString()
        val key = listOf(s, server, devices.size, savedCode, host.running, pairedCount, crashes, update, dark)
        if (!force && key == lastRenderKey) return
        lastRenderKey = key

        val savedScrollY = scroll.scrollY
        container.removeAllViews()
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }

        val title = NativeUi.makeText(ctx, ctx.getString(R.string.tab_settings), 20f, scheme.textPrimary, bold = true)
        title.setPadding(dp(20f), dp(18f), dp(20f), dp(10f))
        container.addView(title)

        renderThemeCard(dp)
        renderVideoCard(dp)
        renderAudioCard(dp)
        renderMouseTouchCard(dp)
        renderKeyboardKeysCard(dp)
        renderNetworkDeviceCard(dp, savedCode)
        renderDataAboutCard(dp)

        scroll.post { scroll.scrollTo(0, savedScrollY) }
    }

    private fun renderThemeCard(dp: (Float) -> Int) {
        val ctx = context
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 16f, paddingV = 14f)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        col.addView(NativeUi.makeText(ctx, ctx.getString(R.string.theme_title), 14f, scheme.textPrimary, bold = true))
        val modes = ThemeMode.entries
        val rail = ChoiceRail(ctx, *modes.map { themeName(ctx, it) }.toTypedArray()).apply {
            NativeUi.styleRail(this, scheme, theme)
            setHeightDp(44f)
            select(modes.indexOf(s.themeMode).coerceAtLeast(0), false)
            onChange { idx ->
                val target = modes[idx]
                if (target != s.themeMode) {
                    app.updateSettings { it.copy(themeMode = target) }
                }
            }
        }
        val railWrap = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
            addView(rail, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        col.addView(railWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10f)
        })
        card.addView(col)
        container.addView(card, cardMargins(dp, top = 4f, bottom = 6f))
    }

    private fun renderVideoCard(dp: (Float) -> Int) {
        val ctx = context
        container.addView(NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.cat_video), scheme))
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 12f)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }

        val defaultCodec = VideoDecoder.decodable.firstOrNull { it in Codec.PRIORITY } ?: Codec.H264
        val defQ = s.resolvedQuality(defaultCodec)
        val matched = Preset.match(defQ)
        val qSummary = matched?.let { presetName(ctx, it) }
            ?: "${if (defQ.maxShort == 0) ctx.getString(R.string.quality_native) else "${defQ.maxShort}p"} · ${defQ.fps}fps · ${Quality.formatKbps(defQ.kbps)}"

        // 预设快捷分段（常用的 3 档 + 更多选项走完整画质 Sheet）
        val quickPresets = listOf(Preset.SAVER, Preset.BALANCED, Preset.HD)
        col.addView(NativeUi.makeText(ctx, ctx.getString(R.string.default_quality), 13f, scheme.textSecondary, bold = true))
        val presetRail = ChoiceRail(ctx, *quickPresets.map { presetName(ctx, it) }.toTypedArray()).apply {
            NativeUi.styleRail(this, scheme, theme)
            setHeightDp(42f)
            val idx = quickPresets.indexOf(matched)
            if (idx >= 0) select(idx, false)
            onChange { i ->
                val q = quickPresets[i].quality(defQ.codec)
                app.updateSettings { it.withQualityParams(q) }
            }
        }
        col.addView(wrapUnclipped(presetRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
            bottomMargin = dp(12f)
        })

        // 码率滑杆（Level + deferToScroll(true)）
        val bitrateRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bitrateRow.addView(NativeUi.makeText(ctx, ctx.getString(R.string.quality_bitrate), 13f, scheme.textSecondary, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val bitrateVal = NativeUi.makeText(ctx, Quality.formatKbps(defQ.kbps), 13f, scheme.accent, bold = true, mono = true)
        bitrateRow.addView(bitrateVal)
        col.addView(bitrateRow)

        val bitrateSlider = Level(ctx).apply {
            applyTheme(theme)
            setMotionTheme(MotionPresets.briskMotionTheme)
            palette(scheme.accent, scheme.surfaceTrack)
            deferToScroll(true)
            max = 100
            progress = Quality.kbpsToSlider(defQ.kbps).roundToInt().coerceIn(0, 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) bitrateVal.text = Quality.formatKbps(Quality.sliderToKbps(progress.toFloat()))
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { isDraggingSlider = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isDraggingSlider = false
                    val nextKbps = Quality.sliderToKbps((seekBar?.progress ?: 0).toFloat())
                    app.updateSettings { it.withQualityParams(defQ.copy(kbps = nextKbps)) }
                }
            })
        }
        col.addView(bitrateSlider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2f)
            bottomMargin = dp(10f)
        })

        // 方向模式分段
        val orientations = OrientationMode.entries
        col.addView(NativeUi.makeText(ctx, ctx.getString(R.string.orientation_mode), 13f, scheme.textSecondary, bold = true))
        val orientRail = ChoiceRail(
            ctx,
            *orientations.map {
                when (it) {
                    OrientationMode.AUTO -> ctx.getString(R.string.orientation_auto)
                    OrientationMode.FOLLOW_REMOTE -> ctx.getString(R.string.orientation_follow_remote)
                    OrientationMode.LOCK_LANDSCAPE -> ctx.getString(R.string.orientation_lock_landscape)
                    OrientationMode.LOCK_PORTRAIT -> ctx.getString(R.string.orientation_lock_portrait)
                }
            }.toTypedArray(),
        ).apply {
            NativeUi.styleRail(this, scheme, theme)
            setHeightDp(42f)
            select(orientations.indexOf(s.orientationMode).coerceAtLeast(0), false)
            onChange { idx ->
                val target = orientations[idx]
                app.updateSettings { it.copy(orientationMode = target) }
            }
        }
        col.addView(wrapUnclipped(orientRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
            bottomMargin = dp(8f)
        })

        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
        col.addView(makeActionRow(ctx.getString(R.string.default_quality), qSummary) { showQualitySheet() })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
        col.addView(makeSwitchRow(ctx.getString(R.string.show_stats), ctx.getString(R.string.show_stats_desc), s.showStats) { v ->
            app.updateSettings { it.copy(showStats = v) }
        })

        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 6f))
    }

    private fun renderAudioCard(dp: (Float) -> Int) {
        val ctx = context
        container.addView(NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.cat_audio), scheme))
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 6f)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(makeSwitchRow(ctx.getString(R.string.play_audio), ctx.getString(R.string.play_audio_desc), s.audio) { v ->
            app.updateSettings { it.copy(audio = v) }
        })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
        col.addView(makeSwitchRow(ctx.getString(R.string.av_sync), ctx.getString(R.string.av_sync_desc), s.avSync) { v ->
            app.updateSettings { it.copy(avSync = v) }
        })
        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 6f))
    }

    private fun renderMouseTouchCard(dp: (Float) -> Int) {
        val ctx = context
        container.addView(NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.cat_mouse_touch), scheme))
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 12f)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }

        // 触控模式分段
        val touchModes = TouchMode.entries
        col.addView(NativeUi.makeText(ctx, ctx.getString(R.string.touch_mode), 13f, scheme.textSecondary, bold = true))
        val touchRail = ChoiceRail(ctx, *touchModes.map { touchModeName(ctx, it) }.toTypedArray()).apply {
            NativeUi.styleRail(this, scheme, theme)
            setHeightDp(42f)
            select(touchModes.indexOf(s.touchMode).coerceAtLeast(0), false)
            onChange { idx ->
                val target = touchModes[idx]
                app.updateSettings { it.copy(touchMode = target) }
            }
        }
        col.addView(wrapUnclipped(touchRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
            bottomMargin = dp(10f)
        })

        col.addView(makeSwitchRow(ctx.getString(R.string.local_cursor), ctx.getString(R.string.local_cursor_desc), s.localCursor) { v ->
            app.updateSettings { it.copy(localCursor = v) }
        })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))

        // 鼠标滚轮灵敏度滑杆
        col.addView(makePercentSliderBlock(
            title = ctx.getString(R.string.wheel_speed),
            value = s.wheelSpeed,
            min = AppSettings.WHEEL_SPEED_MIN,
            max = AppSettings.WHEEL_SPEED_MAX,
            step = AppSettings.WHEEL_SPEED_STEP,
        ) { p -> app.updateSettings { it.copy(wheelSpeed = p) } })

        // 滚轮模式分段
        val wheelModes = WheelMode.entries
        col.addView(NativeUi.makeText(ctx, ctx.getString(R.string.wheel_mode), 13f, scheme.textSecondary, bold = true))
        val wheelRail = ChoiceRail(ctx, *wheelModes.map { wheelModeName(ctx, it) }.toTypedArray()).apply {
            NativeUi.styleRail(this, scheme, theme)
            setHeightDp(42f)
            select(wheelModes.indexOf(s.wheelMode).coerceAtLeast(0), false)
            onChange { idx ->
                val target = wheelModes[idx]
                app.updateSettings { it.copy(wheelMode = target) }
            }
        }
        col.addView(wrapUnclipped(wheelRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
            bottomMargin = dp(8f)
        })

        col.addView(makeSwitchRow(ctx.getString(R.string.smooth_wheel), ctx.getString(R.string.smooth_wheel_desc), s.smoothWheel) { v ->
            app.updateSettings { it.copy(smoothWheel = v) }
        })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
        col.addView(makeSwitchRow(ctx.getString(R.string.reverse_wheel), ctx.getString(R.string.reverse_wheel_desc), s.reverseWheel) { v ->
            app.updateSettings { it.copy(reverseWheel = v) }
        })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))

        // 触控滚动灵敏度滑杆
        val maxTouchScroll = Gestures.maxScrollPercent(resources.displayMetrics.density, AppSettings.TOUCH_SCROLL_STEP)
        col.addView(makePercentSliderBlock(
            title = ctx.getString(R.string.touch_scroll_speed),
            value = s.touchScrollSpeed,
            min = AppSettings.TOUCH_SCROLL_MIN,
            max = maxTouchScroll,
            step = AppSettings.TOUCH_SCROLL_STEP,
        ) { p -> app.updateSettings { it.copy(touchScrollSpeed = p) } })

        col.addView(makeSwitchRow(ctx.getString(R.string.touch_scroll_fling), ctx.getString(R.string.touch_scroll_fling_desc), s.touchScrollFling) { v ->
            app.updateSettings { it.copy(touchScrollFling = v) }
        })

        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 6f))
    }

    private fun renderKeyboardKeysCard(dp: (Float) -> Int) {
        val ctx = context
        container.addView(NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.cat_keyboard), scheme))
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 6f)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(makeSwitchRow(ctx.getString(R.string.double_tap_keyboard), ctx.getString(R.string.double_tap_keyboard_desc), s.doubleTapKeyboard) { v ->
            app.updateSettings { it.copy(doubleTapKeyboard = v) }
        })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
        col.addView(makeSwitchRow(ctx.getString(R.string.nav_keys), ctx.getString(R.string.nav_keys_desc), s.navKeys) { v ->
            app.updateSettings { it.copy(navKeys = v) }
        })
        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 4f))

        val note = NativeUi.makeText(ctx, ctx.getString(R.string.on_screen_keys_game_note), 12f, scheme.textSecondary)
        note.setPadding(dp(24f), dp(2f), dp(20f), dp(4f))
        container.addView(note)
    }

    private fun renderNetworkDeviceCard(dp: (Float) -> Int, savedCode: String?) {
        val ctx = context
        container.addView(NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.cat_network_device), scheme))
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 6f)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        col.addView(makeActionRow(ctx.getString(R.string.server_address), s.server) {
            NativeUi.showInputPrompt(
                rootHost = rootHost,
                dark = dark,
                title = ctx.getString(R.string.server_address),
                initial = s.server,
                hint = "relay.example.com:4433",
                supporting = ctx.getString(R.string.server_address_hint),
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                validate = { v -> if (validServer(v)) null else ctx.getString(R.string.server_address_invalid) },
            ) { v ->
                app.updateSettings { it.copy(server = v.trim()) }
            }
        })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))

        val learned = s.learnedFp
        val fpText = when {
            s.fingerprint.isNotBlank() -> s.fingerprint
            learned != null -> ctx.getString(R.string.fingerprint_learned, learned.take(16))
            else -> ctx.getString(R.string.fingerprint_none)
        }
        col.addView(makeActionRow(ctx.getString(R.string.server_fingerprint), fpText) {
            NativeUi.showInputPrompt(
                rootHost = rootHost,
                dark = dark,
                title = ctx.getString(R.string.server_fingerprint),
                initial = s.fingerprint,
                hint = "3A:5F:…",
                supporting = ctx.getString(R.string.fingerprint_hint),
                singleLine = false,
                validate = { v -> Native.checkFingerprint(v)?.let { ctx.getString(R.string.fingerprint_invalid) } },
            ) { v ->
                app.updateSettings { it.copy(fingerprint = v.trim(), trustedServer = "", trustedFp = "") }
            }
        })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))

        col.addView(makeActionRow(ctx.getString(R.string.device_name), app.settings.deviceName()) {
            NativeUi.showInputPrompt(
                rootHost = rootHost,
                dark = dark,
                title = ctx.getString(R.string.device_name),
                initial = s.deviceName,
                hint = app.settings.deviceName(),
                supporting = ctx.getString(R.string.device_name_hint),
            ) { v ->
                app.updateSettings { it.copy(deviceName = v.trim()) }
            }
        })
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))

        col.addView(
            makeActionRow(
                ctx.getString(R.string.share_new_code),
                if (savedCode != null) ctx.getString(R.string.settings_current_code, Code.format(savedCode)) else ctx.getString(R.string.settings_no_code),
                enabled = savedCode != null,
            ) {
                NativeUi.showConfirmSheet(
                    rootHost,
                    dark,
                    ctx.getString(R.string.share_new_code_title),
                    ctx.getString(R.string.share_new_code_text),
                    ctx.getString(R.string.share_new_code),
                ) {
                    if (host.running) {
                        HostService.newCode()
                    } else {
                        app.hostCodes.save(null)
                        app.pairing.save(null)
                        HostState.update { it.copy(code = null) }
                        NativeUi.showNotice(rootHost, ctx.getString(R.string.settings_code_reset), dark, noticeBottomSpace())
                    }
                }
            },
        )
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))

        col.addView(
            makeActionRow(
                ctx.getString(R.string.settings_paired),
                if (pairedCount > 0) ctx.resources.getQuantityString(R.plurals.settings_paired_count, pairedCount, pairedCount)
                else ctx.getString(R.string.settings_paired_none),
                enabled = pairedCount > 0,
            ) {
                NativeUi.showConfirmSheet(
                    rootHost,
                    dark,
                    ctx.getString(R.string.share_forget_paired_title),
                    ctx.getString(R.string.share_forget_paired_text),
                    ctx.getString(R.string.forget),
                    destructive = true,
                ) { app.forgetPaired() }
            },
        )

        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 4f))

        val statusNote = NativeUi.makeText(ctx, Messages.server(ctx, server), 12f, scheme.textSecondary)
        statusNote.setPadding(dp(24f), dp(2f), dp(20f), dp(4f))
        container.addView(statusNote)
    }

    private fun renderDataAboutCard(dp: (Float) -> Int) {
        val ctx = context
        container.addView(NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.cat_about_data), scheme))
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 6f)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        col.addView(
            makeActionRow(
                ctx.getString(R.string.clear_devices),
                ctx.getString(R.string.clear_devices_desc, devices.size),
                enabled = devices.isNotEmpty(),
            ) {
                NativeUi.showConfirmSheet(
                    rootHost,
                    dark,
                    ctx.getString(R.string.clear_devices),
                    ctx.getString(R.string.clear_devices_confirm),
                    ctx.getString(R.string.clear),
                    destructive = true,
                ) { app.devices.clear() }
            },
        )
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))

        col.addView(
            makeActionRow(
                ctx.getString(R.string.version),
                ctx.getString(R.string.version_value, BuildConfig.VERSION_NAME, Native.protocolVersion()),
                onClick = null,
            ),
        )

        if (app.updater.enabled) {
            col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
            val release = update.release
            val manual = !app.updater.canInstall || (update is UpdateState.Failed && (update as UpdateState.Failed).problem == UpdateProblem.Conflict)
            val uTitle = when {
                update is UpdateState.Installing -> ctx.getString(R.string.update_continue)
                update is UpdateState.Downloading -> ctx.getString(R.string.update_title)
                release != null && manual -> ctx.getString(R.string.update_download, release.version)
                release != null -> ctx.getString(R.string.update_install, release.version)
                else -> ctx.getString(R.string.update_check)
            }
            val uStatus = Messages.update(ctx, update) + if (update is UpdateState.Failed) " · ${ctx.getString(R.string.update_retry)}" else ""
            col.addView(
                makeActionRow(
                    uTitle,
                    uStatus,
                    enabled = update !is UpdateState.Checking && update !is UpdateState.Downloading,
                    warn = update is UpdateState.Failed,
                ) {
                    if (release != null || update is UpdateState.Installing) app.updater.install(ctx) else app.updater.check()
                },
            )
            if (release != null) {
                col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
                col.addView(makeActionRow(ctx.getString(R.string.update_notes), ctx.getString(R.string.update_notes_desc)) {
                    app.updater.openPage(ctx)
                })
            }
            col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
            col.addView(makeActionRow(ctx.getString(R.string.update_channel), updateChannelName(ctx, s.updateChannel)) {
                showUpdateChannelSheet()
            })
            col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
            col.addView(makeSwitchRow(ctx.getString(R.string.update_auto), ctx.getString(R.string.update_auto_desc), s.checkUpdates) { v ->
                app.updateSettings { it.copy(checkUpdates = v) }
            })
        }

        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
        val crashSummary = if (crashes.count == 0) {
            ctx.getString(R.string.crash_log_none)
        } else {
            ctx.resources.getQuantityString(R.plurals.crash_log_count, crashes.count, crashes.count, Messages.ago(ctx, crashes.latest))
        }
        col.addView(makeActionRow(ctx.getString(R.string.crash_log), crashSummary, enabled = crashes.count > 0) {
            showCrashLogSheet()
        })

        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 6f))
    }

    private fun makePercentSliderBlock(
        title: String,
        value: Int,
        min: Int,
        max: Int,
        step: Int,
        onCommit: (Int) -> Unit,
    ): LinearLayout {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val block = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10f), 0, dp(10f))
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(NativeUi.makeText(ctx, title, 14f, scheme.textPrimary, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valView = NativeUi.makeText(ctx, ctx.getString(R.string.percent, value), 13f, scheme.accent, bold = true, mono = true)
        top.addView(valView)
        block.addView(top)

        val safeMax = (max - min).coerceAtLeast(1)
        val slider = Level(ctx).apply {
            applyTheme(theme)
            setMotionTheme(MotionPresets.briskMotionTheme)
            palette(scheme.accent, scheme.surfaceTrack)
            deferToScroll(true)
            this.max = safeMax
            progress = (value - min).coerceIn(0, safeMax)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val snapped = snapPercent((min + progress).toFloat(), min, max, step)
                        valView.text = ctx.getString(R.string.percent, snapped)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { isDraggingSlider = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isDraggingSlider = false
                    val raw = (min + (seekBar?.progress ?: 0)).toFloat()
                    onCommit(snapPercent(raw, min, max, step))
                }
            })
        }
        block.addView(slider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return block
    }

    private fun makeActionRow(
        title: String,
        value: String,
        enabled: Boolean = true,
        warn: Boolean = false,
        onClick: (() -> Unit)?,
    ): LinearLayout {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            alpha = if (enabled) 1f else 0.45f
            isClickable = enabled && onClick != null
            isFocusable = enabled && onClick != null
            setPadding(dp(2f), dp(12f), dp(2f), dp(12f))
            addView(NativeUi.makeText(ctx, title, 15f, scheme.textPrimary, bold = false))
            val sub = NativeUi.makeText(ctx, value, 12f, if (warn) scheme.warn else scheme.textSecondary, maxLines = 3)
            sub.setPadding(0, dp(2f), 0, 0)
            addView(sub)
            if (enabled && onClick != null) setOnClickListener { onClick() }
        }
    }

    private fun makeSwitchRow(
        title: String,
        desc: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): LinearLayout {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2f), 0, dp(6f))
            val row = NativeUi.makeOptionRow(ctx, title, OptionRow.Kind.SWITCH, scheme, theme, checked = checked, onToggle = onChange)
            addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val d = NativeUi.makeText(ctx, desc, 12f, scheme.textSecondary)
            d.setPadding(dp(2f), 0, dp(12f), dp(4f))
            addView(d)
        }
    }

    private fun showQualitySheet() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val defaultCodec = VideoDecoder.decodable.firstOrNull { it in Codec.PRIORITY } ?: Codec.H264
        var currentQ = s.resolvedQuality(defaultCodec)
        var autoCodec = Codec.fromWire(s.codec) == null
        val usable = Codec.PRIORITY.reversed().filter { it in VideoDecoder.decodable }

        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.default_quality), scheme.surface, scheme.textPrimary, scheme.accent)
        val content = sheet.content()

        // 预设（RADIO）
        sheet.group(ctx.getString(R.string.default_quality))
        Preset.entries.forEach { p ->
            sheet.option(presetName(ctx, p), OptionRow.Kind.RADIO, Preset.match(currentQ) == p) {
                currentQ = p.quality(currentQ.codec)
                app.updateSettings { it.withQualityParams(currentQ) }
                sheet.dismiss()
            }
        }

        // 分辨率
        sheet.group(ctx.getString(R.string.quality_resolution))
        val resOptions = Quality.RES_OPTIONS
        val resRail = ChoiceRail(
            ctx,
            *resOptions.map { if (it == 0) ctx.getString(R.string.quality_native) else if (it == 2160) "4K" else "${it}p" }.toTypedArray(),
        ).apply {
            NativeUi.styleRail(this, scheme, theme)
            setHeightDp(40f)
            val idx = resOptions.indexOf(currentQ.maxShort)
            if (idx >= 0) select(idx, false)
            onChange { i ->
                currentQ = currentQ.copy(maxShort = resOptions[i])
                app.updateSettings { it.withQualityParams(currentQ) }
            }
        }
        content.addView(wrapUnclipped(resRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10f)
        })

        // 帧率
        sheet.group(ctx.getString(R.string.quality_fps))
        val fpsOptions = Quality.FPS_OPTIONS
        val fpsRail = ChoiceRail(ctx, *fpsOptions.map { "$it" }.toTypedArray()).apply {
            NativeUi.styleRail(this, scheme, theme)
            setHeightDp(40f)
            val idx = fpsOptions.indexOf(currentQ.fps)
            if (idx >= 0) select(idx, false)
            onChange { i ->
                currentQ = currentQ.copy(fps = fpsOptions[i])
                app.updateSettings { it.withQualityParams(currentQ) }
            }
        }
        content.addView(wrapUnclipped(fpsRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10f)
        })

        // 自适应码率
        sheet.option(ctx.getString(R.string.quality_adaptive), OptionRow.Kind.SWITCH, currentQ.adaptive) {
            currentQ = currentQ.copy(adaptive = !currentQ.adaptive)
            app.updateSettings { it.withQualityParams(currentQ) }
        }

        // 编码器
        sheet.group(ctx.getString(R.string.codec))
        sheet.option(ctx.getString(R.string.codec_auto), OptionRow.Kind.RADIO, autoCodec) {
            autoCodec = true
            app.updateSettings { it.withCodecPref(null) }
            sheet.dismiss()
        }
        usable.forEach { codec ->
            sheet.option(codec.label, OptionRow.Kind.RADIO, !autoCodec && currentQ.codec == codec) {
                autoCodec = false
                app.updateSettings { it.withCodecPref(codec) }
                sheet.dismiss()
            }
        }

        sheet.show()
    }

    private fun showUpdateChannelSheet() {
        val ctx = context
        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.update_channel), scheme.surface, scheme.textPrimary, scheme.accent)
        sheet.fitContent(true)
        UpdateChannel.entries.forEach { ch ->
            sheet.option(updateChannelName(ctx, ch), OptionRow.Kind.RADIO, s.updateChannel == ch) {
                app.updateSettings { it.copy(updateChannel = ch) }
                sheet.dismiss()
            }
        }
        sheet.show()
    }

    private fun showCrashLogSheet() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.crash_log), scheme.surface, scheme.textPrimary, scheme.accent)
        val content = sheet.content()
        content.addView(NativeUi.makeText(ctx, ctx.getString(R.string.crash_log_text), 13f, scheme.textSecondary))

        val preview = NativeUi.makeText(ctx, "…", 11f, scheme.textPrimary, mono = true).apply {
            setBackgroundColor(scheme.surfaceRaised)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        val previewScroll = ScrollView(ctx).apply {
            addView(preview)
        }
        content.addView(previewScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190f)).apply {
            topMargin = dp(10f)
            bottomMargin = dp(14f)
        })

        var exported: String? = null
        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(NativeUi.makeButton(ctx, ctx.getString(R.string.clear), scheme, theme, NativeUi.ButtonStyle.DANGER) {
            sheet.dismiss()
            scope.launch {
                withContext(Dispatchers.IO) { CrashLog.clear() }
                NativeUi.showNotice(rootHost, ctx.getString(R.string.crash_log_cleared), dark, noticeBottomSpace())
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) })
        btns.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        btns.addView(NativeUi.makeButton(ctx, ctx.getString(R.string.share), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
            exported?.let { text ->
                sheet.dismiss()
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Airhand crash log")
                    .putExtra(Intent.EXTRA_TEXT, text)
                runCatching { ctx.startActivity(Intent.createChooser(send, null)) }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) })
        btns.addView(NativeUi.makeButton(ctx, ctx.getString(R.string.copy), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
            exported?.let { text ->
                sheet.dismiss()
                app.clipboard.write(text, "Airhand crash log")
                NativeUi.showNotice(rootHost, ctx.getString(R.string.copied), dark, noticeBottomSpace())
            }
        })
        content.addView(btns)
        sheet.show()

        scope.launch {
            val text = withContext(Dispatchers.IO) { CrashLog.export() }
            exported = text
            preview.text = text.take(8_000)
        }
    }

    private fun wrapUnclipped(view: View): FrameLayout = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
        addView(view, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun cardMargins(dp: (Float) -> Int, top: Float, bottom: Float) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16f), dp(top), dp(16f), dp(bottom))
        }
}
