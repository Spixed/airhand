package app.airhand.android.ui.phone

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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
import app.airhand.android.core.UpdateCheck
import app.airhand.android.core.UpdateProblem
import app.airhand.android.core.UpdateSource
import app.airhand.android.core.UpdateState
import app.airhand.android.data.OrientationMode
import app.airhand.android.data.SavedDevice
import app.airhand.android.data.Settings as AppSettings
import app.airhand.android.data.StatsMode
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
import dev.spixed.atelier.ChoiceRail
import dev.spixed.atelier.CollapsiblePane
import dev.spixed.atelier.ComponentTheme
import dev.spixed.atelier.EntryField
import dev.spixed.atelier.FormSheet
import dev.spixed.atelier.LensButton
import dev.spixed.atelier.Level
import dev.spixed.atelier.OptionRow
import dev.spixed.atelier.Pane
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 「设置」页原生 View（使用 `dev.spixed.atelier`）。
 * - 默认画质：3×2 等宽预设网格 + 码率滑杆 + 可折叠「自定义画质参数」（分辨率 3+2 等宽、帧率单行 ChoiceRail、自适应开关、编码格式单行等宽）。
 * - 画面与显示：2×2 等宽方向网格 + 顶部状态信息开关。
 * - 宽屏（`>= 600dp`）：自动切换双列 Bento 自适应布局，旋转不丢状态、不重建控件。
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

    private var isDraggingSlider = false
    private var isWideLayout = false
    private var constrainSingleColumn = false
    private var lastDynamicUpdateKey: Any? = null

    private val cards = mutableListOf<Pane>()
    private val headers = mutableListOf<TextView>()
    private val dividers = mutableListOf<View>()
    private val actionRows = mutableListOf<ActionRowRef>()
    private val switchRows = mutableListOf<SwitchRowRef>()
    private val sliders = mutableListOf<Level>()
    private val labelTexts = mutableListOf<TextView>()
    private val valueTexts = mutableListOf<TextView>()
    private val rails = mutableListOf<ChoiceRail>()
    private val secondaryNotes = mutableListOf<TextView>()

    private lateinit var headerBar: LinearLayout
    private lateinit var headerDivider: View
    private lateinit var pageTitle: TextView
    private lateinit var bodySlot: NativeUi.MaxWidthLinearLayout

    // 卡片块引用（供宽窄屏切换无损重排）
    private lateinit var themeCard: Pane
    private lateinit var qualityHeader: TextView
    private lateinit var qualityCard: Pane
    private lateinit var audioHeader: TextView
    private lateinit var audioCard: Pane
    private lateinit var advancedHeader: TextView
    private lateinit var advancedCard: Pane
    private lateinit var displayHeader: TextView
    private lateinit var displayCard: Pane
    private lateinit var mouseHeader: TextView
    private lateinit var mouseCard: Pane
    private lateinit var kbHeader: TextView
    private lateinit var kbCard: Pane
    private lateinit var keysNote: TextView
    private lateinit var netHeader: TextView
    private lateinit var netCard: Pane
    private lateinit var serverStatusNote: TextView
    private lateinit var aboutHeader: TextView
    private lateinit var aboutCard: Pane

    private lateinit var themeRail: ChoiceRail

    // 默认画质控件
    private val presetChips = linkedMapOf<Preset, LensButton>()
    private lateinit var customBadge: TextView
    private lateinit var bitrateValueTv: TextView
    private lateinit var bitrateSlider: Level
    private lateinit var customPane: CollapsiblePane
    private lateinit var customChevron: View
    private lateinit var customSummaryTv: TextView
    private lateinit var advancedPane: CollapsiblePane
    private lateinit var advancedChevron: View
    private val resChips = linkedMapOf<Int, LensButton>()
    private lateinit var fpsRail: ChoiceRail
    private lateinit var adaptiveSwitch: SwitchRowRef
    private lateinit var autoCodecChip: LensButton
    private val codecChips = linkedMapOf<Codec, LensButton>()

    // 画面与显示控件
    private val orientationChips = linkedMapOf<OrientationMode, LensButton>()
    private lateinit var autoRotateVirtualDisplaySwitch: SwitchRowRef
    private lateinit var showStatsSwitch: SwitchRowRef

    // 音频
    private lateinit var audioSwitch: SwitchRowRef
    private lateinit var avSyncSwitch: SwitchRowRef
    private lateinit var useSurfaceViewSwitch: SwitchRowRef

    // 鼠标与触控
    private lateinit var touchRail: ChoiceRail
    private lateinit var localCursorSwitch: SwitchRowRef
    private lateinit var wheelSpeedValueTv: TextView
    private lateinit var wheelSpeedSlider: Level
    private lateinit var wheelRail: ChoiceRail
    private lateinit var smoothWheelSwitch: SwitchRowRef
    private lateinit var reverseWheelSwitch: SwitchRowRef
    private lateinit var touchScrollValueTv: TextView
    private lateinit var touchScrollSlider: Level
    private lateinit var touchFlingSwitch: SwitchRowRef

    // 键盘与屏幕按键
    private lateinit var doubleTapKbSwitch: SwitchRowRef
    private lateinit var navKeysSwitch: SwitchRowRef

    // 网络与本机
    private lateinit var relayServerRow: ActionRowRef
    private lateinit var deviceNameRow: ActionRowRef
    private lateinit var newCodeRow: ActionRowRef
    private lateinit var pairedRow: ActionRowRef

    // 数据与关于
    private lateinit var clearDevicesRow: ActionRowRef
    private lateinit var versionRow: ActionRowRef
    private lateinit var crashLogRow: ActionRowRef
    private var updateActionRow: ActionRowRef? = null
    private var updateNotesDivider: View? = null
    private var updateNotesRow: ActionRowRef? = null
    private var updateChannelRow: ActionRowRef? = null
    private var updateSourceRow: ActionRowRef? = null
    private var updateMirrorDivider: View? = null
    private var updateMirrorRow: ActionRowRef? = null
    private var updateAutoSwitch: SwitchRowRef? = null

    init {
        clipChildren = true
        clipToPadding = true
        val rootCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
        }
        headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            translationZ = NativeUi.dpf(context, 2f)
            outlineProvider = null
            setBackgroundColor(scheme.background)
        }
        headerDivider = View(context).apply {
            setBackgroundColor(scheme.border)
            alpha = 0f
        }
        scroll.clipChildren = true
        scroll.clipToPadding = true
        scroll.outlineProvider = ViewOutlineProvider.BOUNDS
        scroll.clipToOutline = true
        scroll.isFillViewport = true
        scroll.overScrollMode = View.OVER_SCROLL_ALWAYS
        scroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            headerDivider.alpha = if (scrollY > 0) 1f else 0f
        }

        container.orientation = LinearLayout.VERTICAL
        container.gravity = Gravity.CENTER_HORIZONTAL
        container.clipChildren = true
        container.clipToPadding = true
        container.setPadding(0, 0, 0, NativeUi.dp(context, 32f))
        scroll.addView(container, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        rootCol.addView(headerBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        rootCol.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(rootCol, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        buildAllCards()
        rebuildBodyLayout()
        applyTheme(dark)
        bindValues()
    }

    fun setLayoutMode(twoColumn: Boolean, constrainSingle: Boolean) {
        if (twoColumn == isWideLayout && constrainSingle == constrainSingleColumn) return
        isWideLayout = twoColumn
        constrainSingleColumn = constrainSingle
        rebuildBodyLayout()
    }

    private fun buildAllCards() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }

        pageTitle = NativeUi.makeText(ctx, ctx.getString(R.string.tab_settings), 20f, scheme.textPrimary, bold = true)
        pageTitle.setPadding(dp(20f), dp(18f), dp(20f), dp(10f))
        headerBar.addView(pageTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        headerBar.addView(headerDivider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        bodySlot = NativeUi.MaxWidthLinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        container.addView(bodySlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 1. 界面主题
        themeCard = makeCard(paddingH = 16f, paddingV = 14f)
        val themeCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        val themeTitle = NativeUi.makeText(ctx, ctx.getString(R.string.theme_title), 14f, scheme.textPrimary, bold = true)
        labelTexts += themeTitle
        themeCol.addView(themeTitle)
        val themeModes = ThemeMode.entries
        themeRail = ChoiceRail(ctx, *themeModes.map { themeName(ctx, it) }.toTypedArray()).apply {
            setHeightDp(40f)
            select(themeModes.indexOf(s.themeMode).coerceAtLeast(0), false)
            onChange { idx ->
                val target = themeModes[idx]
                if (target != s.themeMode) app.updateSettings { it.copy(themeMode = target) }
            }
        }
        rails += themeRail
        themeCol.addView(wrapUnclipped(themeRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10f)
        })
        themeCard.addView(themeCol)

        // 2. 默认画质（3×2 等宽预设网格 + 码率滑杆 + 可折叠高级参数）
        qualityHeader = makeHeader(ctx.getString(R.string.default_quality))
        qualityCard = makeCard(paddingH = 12f, paddingV = 12f)
        val qualityCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        customBadge = NativeUi.makeBadge(ctx, ctx.getString(R.string.preset_custom), QingwanPalette.withAlpha(scheme.accent, 0.16f), scheme.accent).apply {
            visibility = View.GONE
        }

        // 3 列 × 2 行等宽预设网格
        val presets = Preset.entries
        val presetGrid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(NativeUi.OPTION_START_DP), dp(2f), dp(NativeUi.OPTION_START_DP), dp(10f))
        }
        for (rowIdx in 0..1) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            for (colIdx in 0..2) {
                val p = presets[rowIdx * 3 + colIdx]
                val chip = NativeUi.makeChipButton(ctx, presetName(ctx, p), scheme, theme) {
                    val cur = currentDefaultQuality()
                    app.updateSettings { it.withQualityParams(p.quality(cur.codec)) }
                }
                presetChips[p] = chip
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (colIdx < 2) marginEnd = dp(8f)
                }
                row.addView(chip, lp)
            }
            val rowLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (rowIdx == 0) bottomMargin = dp(8f)
            }
            presetGrid.addView(row, rowLp)
        }
        qualityCol.addView(presetGrid)

        // 码率上限滑杆
        val brBlock = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(NativeUi.OPTION_START_DP), dp(4f), dp(NativeUi.OPTION_START_DP), dp(8f))
        }
        val brHeader = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brLabel = NativeUi.makeText(ctx, ctx.getString(R.string.quality_bitrate), 13f, scheme.textSecondary, bold = true)
        secondaryNotes += brLabel
        brHeader.addView(brLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bitrateValueTv = NativeUi.makeText(ctx, "", 13f, scheme.accent, bold = true, mono = true)
        valueTexts += bitrateValueTv
        brHeader.addView(bitrateValueTv)
        brBlock.addView(brHeader)

        bitrateSlider = Level(ctx).apply {
            deferToScroll(true)
            max = 100
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) bitrateValueTv.text = Quality.formatKbps(Quality.sliderToKbps(progress.toFloat()))
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) { isDraggingSlider = true }
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isDraggingSlider = false
                    val defQ = currentDefaultQuality()
                    val nextKbps = Quality.sliderToKbps((seekBar?.progress ?: 0).toFloat())
                    app.updateSettings { it.withQualityParams(defQ.copy(kbps = nextKbps)) }
                }
            })
        }
        sliders += bitrateSlider
        brBlock.addView(bitrateSlider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        qualityCol.addView(brBlock)

        qualityCol.addView(createDivider())

        // 折叠开关行：「自定义画质参数」
        val customInitialExpanded = Preset.match(currentDefaultQuality()) == null
        val (customToggleRow, customArrow, customSummary) = createCollapsibleHeader(
            title = ctx.getString(R.string.quality_custom_params),
            initialExpanded = customInitialExpanded,
            trailingBadge = customBadge,
        )
        customChevron = customArrow
        customSummaryTv = customSummary
        qualityCol.addView(customToggleRow)
        val customContent = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // 分辨率（3 + 2 等宽双行网格，绝无截断与孤儿）
        customContent.addView(makeSubLabel(ctx.getString(R.string.quality_resolution), topDp = 6f))
        val resOptions = Quality.RES_OPTIONS
        val resGrid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(NativeUi.OPTION_START_DP), 0, dp(NativeUi.OPTION_START_DP), dp(8f))
        }
        val resRows = listOf(resOptions.take(3), resOptions.drop(3))
        resRows.forEachIndexed { rIdx, rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            rowItems.forEachIndexed { cIdx, res ->
                val label = if (res == 0) ctx.getString(R.string.quality_native) else if (res == 2160) "4K" else "${res}p"
                val chip = NativeUi.makeChipButton(ctx, label, scheme, theme) {
                    val cur = currentDefaultQuality()
                    app.updateSettings { it.withQualityParams(cur.copy(maxShort = res)) }
                }
                resChips[res] = chip
                row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (cIdx < rowItems.lastIndex) marginEnd = dp(8f)
                })
            }
            resGrid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (rIdx == 0) bottomMargin = dp(8f)
            })
        }
        customContent.addView(resGrid)

        // 帧率（6 项纯数字单行等宽 ChoiceRail）
        customContent.addView(makeSubLabel(ctx.getString(R.string.quality_fps), topDp = 4f))
        val fpsOptions = Quality.FPS_OPTIONS
        fpsRail = ChoiceRail(ctx, *fpsOptions.map { "$it" }.toTypedArray()).apply {
            setHeightDp(40f)
            onChange { idx ->
                val cur = currentDefaultQuality()
                val nextFps = fpsOptions[idx]
                if (cur.fps != nextFps) app.updateSettings { it.withQualityParams(cur.copy(fps = nextFps)) }
            }
        }
        rails += fpsRail
        customContent.addView(wrapUnclipped(fpsRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(NativeUi.OPTION_START_DP), 0, dp(NativeUi.OPTION_START_DP), dp(6f))
        })

        // 自适应码率
        adaptiveSwitch = createSwitchRow(ctx.getString(R.string.quality_adaptive), null) { v ->
            val cur = currentDefaultQuality()
            app.updateSettings { it.withQualityParams(cur.copy(adaptive = v)) }
        }
        customContent.addView(adaptiveSwitch.root)

        // 编码格式（2×2 等宽网格，不可用置灰）
        customContent.addView(makeSubLabel(ctx.getString(R.string.codec), topDp = 4f))
        val codecGrid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(NativeUi.OPTION_START_DP), 0, dp(NativeUi.OPTION_START_DP), dp(4f))
        }
        autoCodecChip = NativeUi.makeChipButton(ctx, ctx.getString(R.string.codec_auto), scheme, theme) {
            app.updateSettings { it.withCodecPref(null) }
        }
        val decodable = VideoDecoder.decodable
        val codecs = Codec.PRIORITY.reversed()
        val codecChipList = buildList<LensButton> {
            add(autoCodecChip)
            codecs.forEach { codec ->
                val chip = NativeUi.makeChipButton(ctx, codec.label, scheme, theme, enabled = codec in decodable) {
                    app.updateSettings { it.withCodecPref(codec) }
                }
                codecChips[codec] = chip
                add(chip)
            }
        }
        val codecRows = codecChipList.chunked(2)
        codecRows.forEachIndexed { rIdx, rowItems ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            rowItems.forEachIndexed { cIdx, chip ->
                row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (cIdx < rowItems.lastIndex) marginEnd = dp(8f)
                })
            }
            codecGrid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (rIdx < codecRows.lastIndex) bottomMargin = dp(8f)
            })
        }
        customContent.addView(codecGrid)
        customPane = CollapsiblePane(ctx).apply {
            applyTheme(theme)
            setMotionTheme(MotionPresets.briskMotionTheme)
            addView(customContent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            bind(customToggleRow, customChevron)
            setExpanded(customInitialExpanded, false)
        }
        qualityCol.addView(customPane, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        qualityCard.addView(qualityCol)

        // 3. 画面与显示
        displayHeader = makeHeader(ctx.getString(R.string.cat_video))
        displayCard = makeCard(paddingH = 12f, paddingV = 12f)
        val displayCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        displayCol.addView(makeSubLabel(ctx.getString(R.string.orientation_mode), topDp = 2f))
        val modes = OrientationMode.entries
        val orientGrid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(NativeUi.OPTION_START_DP), 0, dp(NativeUi.OPTION_START_DP), dp(10f))
        }
        for (rowIdx in 0..1) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
            }
            for (colIdx in 0..1) {
                val m = modes.getOrNull(rowIdx * 2 + colIdx) ?: continue
                val chip = NativeUi.makeChipButton(ctx, orientationModeName(ctx, m), scheme, theme) {
                    if (s.orientationMode != m) app.updateSettings { it.copy(orientationMode = m) }
                }
                orientationChips[m] = chip
                row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (colIdx == 0) marginEnd = dp(8f)
                })
            }
            orientGrid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (rowIdx == 0) bottomMargin = dp(8f)
            })
        }
        displayCol.addView(orientGrid)
        displayCol.addView(createDivider())
        autoRotateVirtualDisplaySwitch = createSwitchRow(
            ctx.getString(R.string.auto_rotate_virtual_display),
            ctx.getString(R.string.auto_rotate_virtual_display_desc),
        ) { v ->
            app.updateSettings { it.copy(autoRotateVirtualDisplay = v) }
        }
        displayCol.addView(autoRotateVirtualDisplaySwitch.root)
        displayCol.addView(createDivider())
        showStatsSwitch = createSwitchRow(ctx.getString(R.string.show_stats), ctx.getString(R.string.show_stats_desc)) { v ->
            app.updateSettings { it.withStatsMode(if (v) StatsMode.COMPACT else StatsMode.OFF) }
        }
        displayCol.addView(showStatsSwitch.root)
        displayCard.addView(displayCol)

        // 4. 音频（av_sync 已收纳至「高级与外接设备」）
        audioHeader = makeHeader(ctx.getString(R.string.cat_audio))
        audioCard = makeCard(paddingH = 12f, paddingV = 6f)
        val audioCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        audioSwitch = createSwitchRow(ctx.getString(R.string.play_audio), ctx.getString(R.string.play_audio_desc)) { v ->
            app.updateSettings { it.copy(audio = v) }
        }
        audioCol.addView(audioSwitch.root)
        audioCard.addView(audioCol)

        // 5. 鼠标与触控（外接物理鼠标滚轮与本地光标收纳至「高级与外接设备」）
        mouseHeader = makeHeader(ctx.getString(R.string.cat_mouse_touch))
        mouseCard = makeCard(paddingH = 12f, paddingV = 10f)
        val mouseCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        mouseCol.addView(makeSubLabel(ctx.getString(R.string.touch_mode), topDp = 2f))
        val touchModes = TouchMode.entries
        touchRail = ChoiceRail(ctx, *touchModes.map { touchModeName(ctx, it) }.toTypedArray()).apply {
            setHeightDp(40f)
            select(touchModes.indexOf(s.touchMode).coerceAtLeast(0), false)
            onChange { idx ->
                val target = touchModes[idx]
                if (target != s.touchMode) app.updateSettings { it.copy(touchMode = target) }
            }
        }
        rails += touchRail
        mouseCol.addView(wrapUnclipped(touchRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(NativeUi.OPTION_START_DP), 0, dp(NativeUi.OPTION_START_DP), dp(8f))
        })

        val maxTouchScroll = Gestures.maxScrollPercent(resources.displayMetrics.density, AppSettings.TOUCH_SCROLL_STEP)
        val tsBlock = createPercentSliderBlock(ctx.getString(R.string.touch_scroll_speed), AppSettings.TOUCH_SCROLL_MIN, maxTouchScroll, AppSettings.TOUCH_SCROLL_STEP) { p ->
            app.updateSettings { it.copy(touchScrollSpeed = p) }
        }
        touchScrollValueTv = tsBlock.valueTv
        touchScrollSlider = tsBlock.slider
        mouseCol.addView(tsBlock.root)
        touchFlingSwitch = createSwitchRow(ctx.getString(R.string.touch_scroll_fling), ctx.getString(R.string.touch_scroll_fling_desc)) { v ->
            app.updateSettings { it.copy(touchScrollFling = v) }
        }
        mouseCol.addView(touchFlingSwitch.root)
        mouseCard.addView(mouseCol)

        // 5b. 高级与外接设备（默认收起的折叠卡片：本地光标、音画同步、外接物理鼠标滚轮 4 项）
        advancedHeader = makeHeader(ctx.getString(R.string.settings_advanced_external))
        advancedCard = makeCard(paddingH = 12f, paddingV = 6f)
        val advCardCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val (advToggleRow, advArrow, _) = createCollapsibleHeader(
            title = ctx.getString(R.string.settings_advanced_external),
            initialExpanded = false,
            initialSummary = ctx.getString(R.string.settings_advanced_external_desc),
        )
        advancedChevron = advArrow
        advCardCol.addView(advToggleRow)
        val advContent = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        advContent.addView(createDivider())

        localCursorSwitch = createSwitchRow(ctx.getString(R.string.local_cursor), ctx.getString(R.string.local_cursor_desc)) { v ->
            app.updateSettings { it.copy(localCursor = v) }
        }
        advContent.addView(localCursorSwitch.root)
        advContent.addView(createDivider())

        avSyncSwitch = createSwitchRow(ctx.getString(R.string.av_sync), ctx.getString(R.string.av_sync_desc)) { v ->
            app.updateSettings { it.copy(avSync = v) }
        }
        advContent.addView(avSyncSwitch.root)
        advContent.addView(createDivider())

        useSurfaceViewSwitch = createSwitchRow(ctx.getString(R.string.use_surface_view), ctx.getString(R.string.use_surface_view_desc)) { v ->
            app.updateSettings { it.copy(useSurfaceView = v) }
        }
        advContent.addView(useSurfaceViewSwitch.root)
        advContent.addView(createDivider())

        val wsBlock = createPercentSliderBlock(ctx.getString(R.string.wheel_speed), AppSettings.WHEEL_SPEED_MIN, AppSettings.WHEEL_SPEED_MAX, AppSettings.WHEEL_SPEED_STEP) { p ->
            app.updateSettings { it.copy(wheelSpeed = p) }
        }
        wheelSpeedValueTv = wsBlock.valueTv
        wheelSpeedSlider = wsBlock.slider
        advContent.addView(wsBlock.root)

        advContent.addView(makeSubLabel(ctx.getString(R.string.wheel_mode), topDp = 4f))
        val wheelModes = WheelMode.entries
        wheelRail = ChoiceRail(ctx, *wheelModes.map { wheelModeName(ctx, it) }.toTypedArray()).apply {
            setHeightDp(40f)
            select(wheelModes.indexOf(s.wheelMode).coerceAtLeast(0), false)
            onChange { idx ->
                val target = wheelModes[idx]
                if (target != s.wheelMode) app.updateSettings { it.copy(wheelMode = target) }
            }
        }
        rails += wheelRail
        advContent.addView(wrapUnclipped(wheelRail), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(NativeUi.OPTION_START_DP), 0, dp(NativeUi.OPTION_START_DP), dp(8f))
        })
        smoothWheelSwitch = createSwitchRow(ctx.getString(R.string.smooth_wheel), ctx.getString(R.string.smooth_wheel_desc)) { v ->
            app.updateSettings { it.copy(smoothWheel = v) }
        }
        advContent.addView(smoothWheelSwitch.root)
        advContent.addView(createDivider())
        reverseWheelSwitch = createSwitchRow(ctx.getString(R.string.reverse_wheel), ctx.getString(R.string.reverse_wheel_desc)) { v ->
            app.updateSettings { it.copy(reverseWheel = v) }
        }
        advContent.addView(reverseWheelSwitch.root)

        advancedPane = CollapsiblePane(ctx).apply {
            applyTheme(theme)
            setMotionTheme(MotionPresets.briskMotionTheme)
            addView(advContent, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            bind(advToggleRow, advancedChevron)
            setExpanded(false, false)
        }
        advCardCol.addView(advancedPane, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        advancedCard.addView(advCardCol)

        // 6. 键盘与屏幕按键
        kbHeader = makeHeader(ctx.getString(R.string.cat_keyboard))
        kbCard = makeCard(paddingH = 12f, paddingV = 6f)
        val kbCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        doubleTapKbSwitch = createSwitchRow(ctx.getString(R.string.double_tap_keyboard), ctx.getString(R.string.double_tap_keyboard_desc)) { v ->
            app.updateSettings { it.copy(doubleTapKeyboard = v) }
        }
        kbCol.addView(doubleTapKbSwitch.root)
        kbCol.addView(createDivider())
        navKeysSwitch = createSwitchRow(ctx.getString(R.string.nav_keys), ctx.getString(R.string.nav_keys_desc)) { v ->
            app.updateSettings { it.copy(navKeys = v) }
        }
        kbCol.addView(navKeysSwitch.root)
        kbCard.addView(kbCol)
        keysNote = NativeUi.makeText(ctx, ctx.getString(R.string.on_screen_keys_game_note), 12f, scheme.textSecondary)
        secondaryNotes += keysNote

        // 7. 网络与设备
        netHeader = makeHeader(ctx.getString(R.string.cat_network_device))
        netCard = makeCard(paddingH = 12f, paddingV = 6f)
        val netCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        relayServerRow = createActionRow(ctx.getString(R.string.settings_relay_server), "") {
            showRelayServerSheet()
        }
        netCol.addView(relayServerRow.root)
        netCol.addView(createDivider())
        deviceNameRow = createActionRow(ctx.getString(R.string.device_name), "") {
            NativeUi.showInputPrompt(
                rootHost = rootHost,
                dark = dark,
                title = ctx.getString(R.string.device_name),
                initial = s.deviceName,
                hint = app.settings.deviceName(),
                supporting = ctx.getString(R.string.device_name_hint),
            ) { v -> app.updateSettings { it.copy(deviceName = v.trim()) } }
        }
        netCol.addView(deviceNameRow.root)
        netCol.addView(createDivider())
        newCodeRow = createActionRow(ctx.getString(R.string.share_new_code), "") {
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
        }
        netCol.addView(newCodeRow.root)
        netCol.addView(createDivider())
        pairedRow = createActionRow(ctx.getString(R.string.settings_paired), "") {
            NativeUi.showConfirmSheet(
                rootHost,
                dark,
                ctx.getString(R.string.share_forget_paired_title),
                ctx.getString(R.string.share_forget_paired_text),
                ctx.getString(R.string.forget),
                destructive = true,
            ) { app.forgetPaired() }
        }
        netCol.addView(pairedRow.root)
        netCard.addView(netCol)
        serverStatusNote = NativeUi.makeText(ctx, "", 12f, scheme.textSecondary)
        secondaryNotes += serverStatusNote

        // 8. 数据与关于
        aboutHeader = makeHeader(ctx.getString(R.string.cat_about_data))
        aboutCard = makeCard(paddingH = 12f, paddingV = 6f)
        val aboutCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        clearDevicesRow = createActionRow(ctx.getString(R.string.clear_devices), "") {
            NativeUi.showConfirmSheet(
                rootHost,
                dark,
                ctx.getString(R.string.clear_devices),
                ctx.getString(R.string.clear_devices_confirm),
                ctx.getString(R.string.clear),
                destructive = true,
            ) { app.devices.clear() }
        }
        aboutCol.addView(clearDevicesRow.root)
        aboutCol.addView(createDivider())
        versionRow = createActionRow(
            ctx.getString(R.string.version),
            ctx.getString(R.string.version_value, BuildConfig.VERSION_NAME, Native.protocolVersion()),
            onClick = null,
        )
        aboutCol.addView(versionRow.root)
        if (app.updater.enabled) {
            aboutCol.addView(createDivider())
            updateActionRow = createActionRow(ctx.getString(R.string.update_check), "") {
                val release = update.release
                if (release != null || update is UpdateState.Installing) app.updater.install(ctx) else app.updater.check()
            }.also { aboutCol.addView(it.root) }
            updateNotesDivider = createDivider().also { aboutCol.addView(it) }
            updateNotesRow = createActionRow(ctx.getString(R.string.update_notes), ctx.getString(R.string.update_notes_desc)) {
                app.updater.openPage(ctx)
            }.also { aboutCol.addView(it.root) }
            aboutCol.addView(createDivider())
            updateChannelRow = createActionRow(ctx.getString(R.string.update_channel), "") {
                showUpdateChannelSheet()
            }.also { aboutCol.addView(it.root) }
            aboutCol.addView(createDivider())
            updateSourceRow = createActionRow(ctx.getString(R.string.update_source), "") {
                showUpdateSourceSheet()
            }.also { aboutCol.addView(it.root) }
            updateMirrorDivider = createDivider().also { aboutCol.addView(it) }
            updateMirrorRow = createActionRow(ctx.getString(R.string.update_mirror_url), "") {
                showUpdateMirrorSheet()
            }.also { aboutCol.addView(it.root) }
            aboutCol.addView(createDivider())
            updateAutoSwitch = createSwitchRow(ctx.getString(R.string.update_auto), ctx.getString(R.string.update_auto_desc)) { v ->
                app.updateSettings { it.copy(checkUpdates = v) }
            }.also { aboutCol.addView(it.root) }
        }
        aboutCol.addView(createDivider())
        crashLogRow = createActionRow(ctx.getString(R.string.crash_log), "") { showCrashLogSheet() }
        aboutCol.addView(crashLogRow.root)
        aboutCard.addView(aboutCol)
    }

    private fun detachAllCards() {
        val views = listOf(
            themeCard, qualityHeader, qualityCard, audioHeader, audioCard,
            advancedHeader, advancedCard,
            displayHeader, displayCard, mouseHeader, mouseCard, kbHeader, kbCard, keysNote,
            netHeader, netCard, serverStatusNote, aboutHeader, aboutCard,
        )
        views.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        bodySlot.removeAllViews()
    }

    private fun rebuildBodyLayout() {
        val dp = { v: Float -> NativeUi.dp(context, v) }
        detachAllCards()

        fun cardLp(h: Int, top: Float, bottom: Float) =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(h, dp(top), h, dp(bottom))
            }

        if (isWideLayout) {
            bodySlot.maxWidthPx = 0
            bodySlot.orientation = LinearLayout.HORIZONTAL
            bodySlot.setPadding(dp(16f), dp(4f), dp(16f), 0)
            val leftCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            val rightCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            headers.forEach { it.setPadding(dp(4f), dp(18f), dp(4f), dp(8f)) }
            keysNote.setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            serverStatusNote.setPadding(dp(4f), dp(4f), dp(4f), dp(4f))

            // 左列：界面主题 + 默认画质 + 音频 + 高级与外接设备
            leftCol.addView(themeCard, cardLp(0, 0f, 6f))
            leftCol.addView(qualityHeader)
            leftCol.addView(qualityCard, cardLp(0, 0f, 6f))
            leftCol.addView(audioHeader)
            leftCol.addView(audioCard, cardLp(0, 0f, 6f))
            leftCol.addView(advancedHeader)
            leftCol.addView(advancedCard, cardLp(0, 0f, 8f))

            // 右列：画面与显示 + 鼠标与触控 + 键盘 + 网络与设备 + 关于与数据
            displayHeader.setPadding(dp(4f), dp(0f), dp(4f), dp(8f))
            rightCol.addView(displayHeader)
            rightCol.addView(displayCard, cardLp(0, 0f, 6f))
            rightCol.addView(mouseHeader)
            rightCol.addView(mouseCard, cardLp(0, 0f, 6f))
            rightCol.addView(kbHeader)
            rightCol.addView(kbCard, cardLp(0, 0f, 4f))
            rightCol.addView(keysNote)
            rightCol.addView(netHeader)
            rightCol.addView(netCard, cardLp(0, 0f, 4f))
            rightCol.addView(serverStatusNote)
            rightCol.addView(aboutHeader)
            rightCol.addView(aboutCard, cardLp(0, 0f, 8f))

            bodySlot.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(14f)
            })
            bodySlot.addView(rightCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            bodySlot.maxWidthPx = if (constrainSingleColumn) dp(680f) else 0
            val h = dp(16f)
            bodySlot.orientation = LinearLayout.VERTICAL
            bodySlot.setPadding(0, 0, 0, 0)
            headers.forEach { it.setPadding(dp(20f), dp(20f), dp(20f), dp(8f)) }
            keysNote.setPadding(dp(20f), dp(4f), dp(20f), dp(4f))
            serverStatusNote.setPadding(dp(20f), dp(4f), dp(20f), dp(4f))

            bodySlot.addView(themeCard, cardLp(h, 4f, 6f))
            bodySlot.addView(qualityHeader)
            bodySlot.addView(qualityCard, cardLp(h, 0f, 6f))
            bodySlot.addView(displayHeader)
            bodySlot.addView(displayCard, cardLp(h, 0f, 6f))
            bodySlot.addView(audioHeader)
            bodySlot.addView(audioCard, cardLp(h, 0f, 6f))
            bodySlot.addView(mouseHeader)
            bodySlot.addView(mouseCard, cardLp(h, 0f, 6f))
            bodySlot.addView(advancedHeader)
            bodySlot.addView(advancedCard, cardLp(h, 0f, 6f))
            bodySlot.addView(kbHeader)
            bodySlot.addView(kbCard, cardLp(h, 0f, 4f))
            bodySlot.addView(keysNote)
            bodySlot.addView(netHeader)
            bodySlot.addView(netCard, cardLp(h, 0f, 4f))
            bodySlot.addView(serverStatusNote)
            bodySlot.addView(aboutHeader)
            bodySlot.addView(aboutCard, cardLp(h, 0f, 8f))
        }
    }

    private fun createCollapsibleHeader(
        title: String,
        initialExpanded: Boolean,
        initialSummary: String = "",
        trailingBadge: View? = null,
    ): Triple<LinearLayout, View, TextView> {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val toggleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(NativeUi.OPTION_START_DP), dp(12f), dp(NativeUi.OPTION_START_DP), dp(10f))
        }
        val textCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = NativeUi.makeText(ctx, title, NativeUi.OPTION_TITLE_SP, scheme.textPrimary)
        labelTexts += titleTv
        val summaryTv = NativeUi.makeText(ctx, initialSummary, 12f, scheme.textSecondary, maxLines = 1)
        secondaryNotes += summaryTv
        summaryTv.setPadding(0, dp(2f), 0, 0)
        textCol.addView(titleTv)
        textCol.addView(summaryTv)
        toggleRow.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (trailingBadge != null) {
            toggleRow.addView(trailingBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8f)
            })
        }
        val chevron = View(ctx).apply {
            background = NativeUi.Icons.chevronDown(ctx, scheme.textSecondary)
            rotation = if (initialExpanded) 180f else 0f
        }
        toggleRow.addView(chevron, LinearLayout.LayoutParams(dp(18f), dp(18f)).apply { marginStart = dp(8f) })
        return Triple(toggleRow, chevron, summaryTv)
    }

    fun applyTheme(isDark: Boolean) {
        dark = isDark
        scheme = QingwanPalette.resolve(isDark)
        theme = MotionPresets.componentThemeFor(isDark)

        headerBar.setBackgroundColor(scheme.background)
        headerDivider.setBackgroundColor(scheme.border)
        pageTitle.setTextColor(scheme.textPrimary)
        cards.forEach { NativeUi.applyCardStyle(it, scheme, theme) }
        headers.forEach { it.setTextColor(scheme.textSecondary) }
        dividers.forEach { it.setBackgroundColor(scheme.border) }
        labelTexts.forEach { it.setTextColor(scheme.textPrimary) }
        valueTexts.forEach { it.setTextColor(scheme.accent) }
        secondaryNotes.forEach { it.setTextColor(scheme.textSecondary) }
        val compactRailTheme = theme.toBuilder()
            .set(ComponentTheme.Key.RAIL_HEIGHT, 40f)
            .build()
        rails.forEach { NativeUi.styleSegmentedRail(it, scheme, compactRailTheme) }
        customChevron.background = NativeUi.Icons.chevronDown(context, scheme.textSecondary)
        advancedChevron.background = NativeUi.Icons.chevronDown(context, scheme.textSecondary)
        customPane.applyTheme(theme)
        customPane.setMotionTheme(MotionPresets.briskMotionTheme)
        advancedPane.applyTheme(theme)
        advancedPane.setMotionTheme(MotionPresets.briskMotionTheme)
        customBadge.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 99f)
            setColor(QingwanPalette.withAlpha(scheme.accent, 0.16f))
        }
        customBadge.setTextColor(scheme.accent)
        sliders.forEach {
            it.applyTheme(theme)
            it.setMotionTheme(MotionPresets.briskMotionTheme)
            it.palette(scheme.accent, scheme.surfaceTrack)
        }
        actionRows.forEach {
            it.titleTv.setTextColor(scheme.textPrimary)
            it.subTv.setTextColor(if (it.isWarn) scheme.warn else scheme.textSecondary)
        }
        switchRows.forEach {
            it.row.applyTheme(theme)
            it.row.palette(scheme.textPrimary, scheme.accent)
            it.descTv?.setTextColor(scheme.textSecondary)
        }

        bindQualityChips()
        bindOrientationChips()
    }

    fun setTopPadding(topPx: Int) {
        headerBar.setPadding(0, topPx, 0, 0)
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
        if (!isDraggingSlider) bindValues()
    }

    private fun currentDefaultQuality(): Quality {
        val defaultCodec = VideoDecoder.decodable.firstOrNull { it in Codec.PRIORITY } ?: Codec.H264
        return s.resolvedQuality(defaultCodec)
    }

    private fun bindValues() {
        val ctx = context
        val savedCode = host.code ?: app.hostCodes.load()?.code?.toString()
        val key = listOf(s, server, devices.size, savedCode, host.running, pairedCount, crashes, update)
        if (key == lastDynamicUpdateKey) return
        lastDynamicUpdateKey = key

        val themeIdx = ThemeMode.entries.indexOf(s.themeMode).coerceAtLeast(0)
        if (themeRail.selected() != themeIdx) themeRail.select(themeIdx, true)

        val defQ = currentDefaultQuality()
        bindQualityChips()
        bitrateValueTv.text = Quality.formatKbps(defQ.kbps)
        val brProg = Quality.kbpsToSlider(defQ.kbps).roundToInt().coerceIn(0, 100)
        if (bitrateSlider.progress != brProg) bitrateSlider.progress = brProg
        setSwitchChecked(adaptiveSwitch.row, defQ.adaptive)

        val resLabel = if (defQ.maxShort == 0) ctx.getString(R.string.quality_native) else if (defQ.maxShort == 2160) "4K" else "${defQ.maxShort}p"
        val codecLabel = Codec.fromWire(s.codec)?.label ?: ctx.getString(R.string.codec_auto)
        customSummaryTv.text = "$resLabel · ${defQ.fps}fps · $codecLabel"

        bindOrientationChips()
        setSwitchChecked(autoRotateVirtualDisplaySwitch.row, s.autoRotateVirtualDisplay)
        setSwitchChecked(showStatsSwitch.row, s.showStats)

        setSwitchChecked(audioSwitch.row, s.audio)
        setSwitchChecked(avSyncSwitch.row, s.avSync)
        setSwitchChecked(useSurfaceViewSwitch.row, s.useSurfaceView)

        val touchIdx = TouchMode.entries.indexOf(s.touchMode).coerceAtLeast(0)
        if (touchRail.selected() != touchIdx) touchRail.select(touchIdx, true)
        setSwitchChecked(localCursorSwitch.row, s.localCursor)

        wheelSpeedValueTv.text = ctx.getString(R.string.percent, s.wheelSpeed)
        val wsProg = (s.wheelSpeed - AppSettings.WHEEL_SPEED_MIN).coerceIn(0, wheelSpeedSlider.max)
        if (wheelSpeedSlider.progress != wsProg) wheelSpeedSlider.progress = wsProg

        val wheelIdx = WheelMode.entries.indexOf(s.wheelMode).coerceAtLeast(0)
        if (wheelRail.selected() != wheelIdx) wheelRail.select(wheelIdx, true)
        setSwitchChecked(smoothWheelSwitch.row, s.smoothWheel)
        setSwitchChecked(reverseWheelSwitch.row, s.reverseWheel)

        touchScrollValueTv.text = ctx.getString(R.string.percent, s.touchScrollSpeed)
        val tsProg = (s.touchScrollSpeed - AppSettings.TOUCH_SCROLL_MIN).coerceIn(0, touchScrollSlider.max)
        if (touchScrollSlider.progress != tsProg) touchScrollSlider.progress = tsProg
        setSwitchChecked(touchFlingSwitch.row, s.touchScrollFling)

        setSwitchChecked(doubleTapKbSwitch.row, s.doubleTapKeyboard)
        setSwitchChecked(navKeysSwitch.row, s.navKeys)

        val isDefaultRelay = s.server == BuildConfig.DEFAULT_SERVER && s.fingerprint == BuildConfig.DEFAULT_SERVER_FP
        relayServerRow.subTv.text = if (isDefaultRelay) {
            ctx.getString(R.string.settings_relay_default)
        } else {
            s.server
        }
        deviceNameRow.subTv.text = app.settings.deviceName()
        newCodeRow.setEnabledState(savedCode != null)
        newCodeRow.subTv.text = if (savedCode != null) ctx.getString(R.string.settings_current_code, Code.format(savedCode))
        else ctx.getString(R.string.settings_no_code)
        pairedRow.setEnabledState(pairedCount > 0)
        pairedRow.subTv.text = if (pairedCount > 0) ctx.resources.getQuantityString(R.plurals.settings_paired_count, pairedCount, pairedCount)
        else ctx.getString(R.string.settings_paired_none)
        serverStatusNote.text = Messages.server(ctx, server)

        clearDevicesRow.setEnabledState(devices.isNotEmpty())
        clearDevicesRow.subTv.text = ctx.getString(R.string.clear_devices_desc, devices.size)

        if (app.updater.enabled) {
            val release = update.release
            val manual = !app.updater.canInstall || (update is UpdateState.Failed && (update as UpdateState.Failed).problem == UpdateProblem.Conflict)
            updateActionRow?.let { row ->
                row.titleTv.text = when {
                    update is UpdateState.Installing -> ctx.getString(R.string.update_continue)
                    update is UpdateState.Downloading -> ctx.getString(R.string.update_title)
                    release != null && manual -> ctx.getString(R.string.update_download, release.version)
                    release != null -> ctx.getString(R.string.update_install, release.version)
                    else -> ctx.getString(R.string.update_check)
                }
                row.isWarn = update is UpdateState.Failed
                row.subTv.setTextColor(if (row.isWarn) scheme.warn else scheme.textSecondary)
                row.subTv.text = Messages.update(ctx, update) + if (update is UpdateState.Failed) " · ${ctx.getString(R.string.update_retry)}" else ""
                row.setEnabledState(update !is UpdateState.Checking && update !is UpdateState.Downloading)
            }
            val showNotes = release != null
            updateNotesDivider?.visibility = if (showNotes) View.VISIBLE else View.GONE
            updateNotesRow?.root?.visibility = if (showNotes) View.VISIBLE else View.GONE
            updateChannelRow?.subTv?.text = updateChannelName(ctx, s.updateChannel)
            updateSourceRow?.subTv?.text = updateSourceName(ctx, s.updateSource)
            val showMirror = s.updateSource == UpdateSource.CUSTOM
            updateMirrorDivider?.visibility = if (showMirror) View.VISIBLE else View.GONE
            updateMirrorRow?.root?.visibility = if (showMirror) View.VISIBLE else View.GONE
            updateMirrorRow?.subTv?.text = s.updateMirrorUrl.ifBlank { ctx.getString(R.string.update_mirror_url_empty) }
            updateAutoSwitch?.let { setSwitchChecked(it.row, s.checkUpdates) }
        }

        crashLogRow.setEnabledState(crashes.count > 0)
        crashLogRow.subTv.text = if (crashes.count == 0) {
            ctx.getString(R.string.crash_log_none)
        } else {
            ctx.resources.getQuantityString(R.plurals.crash_log_count, crashes.count, crashes.count, Messages.ago(ctx, crashes.latest))
        }
    }

    private fun bindQualityChips() {
        val defQ = currentDefaultQuality()
        val matched = Preset.match(defQ)
        presetChips.forEach { (p, chip) ->
            NativeUi.styleChipButton(chip, p == matched, scheme, theme, enabled = true)
        }
        customBadge.visibility = if (matched == null) View.VISIBLE else View.GONE

        resChips.forEach { (res, chip) ->
            NativeUi.styleChipButton(chip, defQ.maxShort == res, scheme, theme, enabled = true)
        }
        val fpsIdx = Quality.FPS_OPTIONS.indexOf(defQ.fps)
        if (fpsIdx >= 0 && fpsRail.selected() != fpsIdx) fpsRail.select(fpsIdx, true)

        val autoCodec = Codec.fromWire(s.codec) == null
        NativeUi.styleChipButton(autoCodecChip, autoCodec, scheme, theme, enabled = true)
        val decodable = VideoDecoder.decodable
        codecChips.forEach { (codec, chip) ->
            NativeUi.styleChipButton(chip, !autoCodec && defQ.codec == codec, scheme, theme, enabled = codec in decodable)
        }
    }

    private fun bindOrientationChips() {
        orientationChips.forEach { (mode, chip) ->
            NativeUi.styleChipButton(chip, s.orientationMode == mode, scheme, theme, enabled = true)
        }
    }

    private fun setSwitchChecked(row: OptionRow, checked: Boolean) {
        if (row.isChecked != checked) row.isChecked = checked
    }

    private fun makeHeader(title: String): TextView =
        NativeUi.makeSectionHeader(context, title, scheme).also { headers += it }

    private fun makeSubLabel(text: String, topDp: Float = 8f): TextView {
        val dp = { v: Float -> NativeUi.dp(context, v) }
        return NativeUi.makeText(context, text, 13f, scheme.textSecondary, bold = true).apply {
            setPadding(dp(NativeUi.OPTION_START_DP), dp(topDp), dp(NativeUi.OPTION_START_DP), dp(8f))
            secondaryNotes += this
        }
    }

    private fun makeCard(paddingH: Float, paddingV: Float): Pane =
        NativeUi.makeCard(context, scheme, theme, paddingH, paddingV).also { cards += it }

    private fun createDivider(): View =
        NativeUi.makeDivider(context, scheme, startInsetDp = NativeUi.OPTION_START_DP).also { dividers += it }

    private fun createActionRow(title: String, value: String, onClick: (() -> Unit)?): ActionRowRef {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val titleTv = NativeUi.makeText(ctx, title, NativeUi.OPTION_TITLE_SP, scheme.textPrimary)
        val subTv = NativeUi.makeText(ctx, value, 12f, scheme.textSecondary, maxLines = 3)
        subTv.setPadding(0, dp(2f), 0, 0)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = onClick != null
            isFocusable = onClick != null
            setPadding(dp(NativeUi.OPTION_START_DP), dp(12f), dp(NativeUi.OPTION_START_DP), dp(12f))
            addView(titleTv)
            addView(subTv)
            if (onClick != null) setOnClickListener { if (isEnabled) onClick() }
        }
        return ActionRowRef(root, titleTv, subTv, hasClick = onClick != null).also { actionRows += it }
    }

    private fun createSwitchRow(title: String, desc: String?, onChange: (Boolean) -> Unit): SwitchRowRef {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val row = NativeUi.makeOptionRow(ctx, title, OptionRow.Kind.SWITCH, scheme, theme, checked = false, onToggle = onChange)
        val descTv = desc?.let {
            NativeUi.makeText(ctx, it, 12f, scheme.textSecondary).apply {
                setPadding(dp(NativeUi.OPTION_START_DP), 0, dp(16f), dp(8f))
            }
        }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2f), 0, dp(2f))
            addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (descTv != null) addView(descTv)
        }
        return SwitchRowRef(root, row, descTv).also { switchRows += it }
    }

    private fun createPercentSliderBlock(
        title: String,
        min: Int,
        max: Int,
        step: Int,
        onCommit: (Int) -> Unit,
    ): SliderBlockRef {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(NativeUi.OPTION_START_DP), dp(10f), dp(NativeUi.OPTION_START_DP), dp(8f))
        }
        val top = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = NativeUi.makeText(ctx, title, NativeUi.OPTION_TITLE_SP, scheme.textPrimary)
        labelTexts += titleTv
        top.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueTv = NativeUi.makeText(ctx, "", 13f, scheme.accent, bold = true, mono = true)
        valueTexts += valueTv
        top.addView(valueTv)
        root.addView(top)

        val safeMax = (max - min).coerceAtLeast(1)
        val slider = Level(ctx).apply {
            deferToScroll(true)
            this.max = safeMax
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val snapped = snapPercent((min + progress).toFloat(), min, max, step)
                        valueTv.text = ctx.getString(R.string.percent, snapped)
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
        sliders += slider
        root.addView(slider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return SliderBlockRef(root, valueTv, slider)
    }

    private fun showRelayServerSheet() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.settings_relay_server), scheme.surface, scheme.textPrimary, scheme.accent)
        sheet.fitContent(true)
        val content = sheet.content()

        val addrLabel = NativeUi.makeText(ctx, ctx.getString(R.string.server_address), 13f, scheme.textSecondary, bold = true)
        content.addView(addrLabel)
        val addrField = EntryField(ctx).apply {
            applyTheme(theme)
            palette(scheme.surfaceRaised, scheme.textPrimary, scheme.accent)
            input().apply {
                setText(s.server)
                setSelection(s.server.length)
                hint = "relay.example.com:4433"
                setHintTextColor(QingwanPalette.withAlpha(scheme.textSecondary, 0.72f))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                isSingleLine = true
            }
        }
        content.addView(addrField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f)
        })
        val addrErr = NativeUi.makeText(ctx, ctx.getString(R.string.server_address_hint), 12f, scheme.textSecondary)
        addrErr.setPadding(dp(4f), dp(4f), dp(4f), dp(12f))
        content.addView(addrErr)

        val fpLabel = NativeUi.makeText(ctx, ctx.getString(R.string.server_fingerprint), 13f, scheme.textSecondary, bold = true)
        content.addView(fpLabel)
        val fpField = EntryField(ctx).apply {
            applyTheme(theme)
            palette(scheme.surfaceRaised, scheme.textPrimary, scheme.accent)
            input().apply {
                setText(s.fingerprint)
                setSelection(s.fingerprint.length)
                hint = "3A:5F:…"
                setHintTextColor(QingwanPalette.withAlpha(scheme.textSecondary, 0.72f))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                isSingleLine = false
                maxLines = 3
            }
        }
        content.addView(fpField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f)
        })
        val fpSupporting = when {
            s.fingerprint.isBlank() && s.learnedFp != null -> ctx.getString(R.string.fingerprint_learned, s.learnedFp!!.take(16)) + "\n" + ctx.getString(R.string.fingerprint_hint)
            else -> ctx.getString(R.string.fingerprint_hint)
        }
        val fpErr = NativeUi.makeText(ctx, fpSupporting, 12f, scheme.textSecondary)
        fpErr.setPadding(dp(4f), dp(4f), dp(4f), dp(18f))
        content.addView(fpErr)

        val btns = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
        }
        val resetBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.shortcuts_reset), scheme, theme, NativeUi.ButtonStyle.GHOST) {
            app.updateSettings {
                it.copy(
                    server = BuildConfig.DEFAULT_SERVER,
                    fingerprint = BuildConfig.DEFAULT_SERVER_FP,
                    trustedServer = "",
                    trustedFp = "",
                )
            }
            sheet.dismiss()
            NativeUi.showNotice(rootHost, ctx.getString(R.string.settings_relay_restored), dark, noticeBottomSpace())
        }
        val cancelBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
            sheet.dismiss()
        }
        val saveBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.save), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
            val nextAddr = addrField.input().text?.toString().orEmpty().trim()
            val nextFp = fpField.input().text?.toString().orEmpty().trim()
            var ok = true
            if (!validServer(nextAddr)) {
                addrErr.text = ctx.getString(R.string.server_address_invalid)
                addrErr.setTextColor(scheme.danger)
                ok = false
            } else {
                addrErr.text = ctx.getString(R.string.server_address_hint)
                addrErr.setTextColor(scheme.textSecondary)
            }
            val fpProblem = Native.checkFingerprint(nextFp)
            if (fpProblem != null) {
                fpErr.text = ctx.getString(R.string.fingerprint_invalid)
                fpErr.setTextColor(scheme.danger)
                ok = false
            } else {
                fpErr.text = fpSupporting
                fpErr.setTextColor(scheme.textSecondary)
            }
            if (!ok) return@makeButton
            app.updateSettings {
                it.copy(server = nextAddr, fingerprint = nextFp, trustedServer = "", trustedFp = "")
            }
            sheet.dismiss()
            NativeUi.showNotice(rootHost, ctx.getString(R.string.settings_relay_saved), dark, noticeBottomSpace())
        }
        btns.addView(resetBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6f) })
        btns.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        btns.addView(cancelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) })
        btns.addView(saveBtn)
        content.addView(btns)
        sheet.show()
    }

    private fun showUpdateChannelSheet() {
        val ctx = context
        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.update_channel), scheme.surface, scheme.textPrimary, scheme.accent)
        sheet.fitContent(true)
        NativeUi.applyOptionCardToSheet(sheet, scheme, theme)
        UpdateChannel.entries.forEach { ch ->
            val row = sheet.option(updateChannelName(ctx, ch), OptionRow.Kind.RADIO, s.updateChannel == ch) {
                app.updateSettings { it.copy(updateChannel = ch) }
                sheet.dismiss()
            }
            NativeUi.styleOptionCard(row, scheme, theme)
        }
        sheet.show()
    }

    private fun showUpdateSourceSheet() {
        val ctx = context
        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.update_source), scheme.surface, scheme.textPrimary, scheme.accent)
        sheet.fitContent(true)
        NativeUi.applyOptionCardToSheet(sheet, scheme, theme)
        UpdateSource.entries.forEach { src ->
            val row = sheet.option(updateSourceName(ctx, src), OptionRow.Kind.RADIO, s.updateSource == src) {
                app.updateSettings { it.copy(updateSource = src) }
                sheet.dismiss()
            }
            NativeUi.styleOptionCard(row, scheme, theme)
        }
        sheet.show()
    }

    private fun showUpdateMirrorSheet() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.update_mirror_url), scheme.surface, scheme.textPrimary, scheme.accent)
        sheet.fitContent(true)
        val content = sheet.content()
        val field = EntryField(ctx).apply {
            applyTheme(theme)
            palette(scheme.surfaceRaised, scheme.textPrimary, scheme.accent)
            input().apply {
                setText(s.updateMirrorUrl)
                setSelection(s.updateMirrorUrl.length)
                hint = "https://dl.example.com/airhand"
                setHintTextColor(QingwanPalette.withAlpha(scheme.textSecondary, 0.72f))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                isSingleLine = true
            }
        }
        content.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val helper = NativeUi.makeText(ctx, ctx.getString(R.string.update_mirror_url_hint), 12f, scheme.textSecondary)
        helper.setPadding(dp(4f), dp(6f), dp(4f), dp(16f))
        content.addView(helper)
        val btns = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cancelBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
            sheet.dismiss()
        }
        val saveBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.save), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
            val raw = field.input().text?.toString().orEmpty().trim()
            if (raw.isEmpty()) {
                app.updateSettings { it.copy(updateMirrorUrl = "") }
                sheet.dismiss()
                return@makeButton
            }
            val normalized = UpdateCheck.normalizeMirrorUrl(raw, allowHttp = true)
            if (normalized == null) {
                helper.text = ctx.getString(R.string.update_mirror_url_invalid)
                helper.setTextColor(scheme.danger)
                return@makeButton
            }
            app.updateSettings { it.copy(updateMirrorUrl = normalized) }
            sheet.dismiss()
        }
        btns.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        btns.addView(cancelBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) })
        btns.addView(saveBtn)
        content.addView(btns)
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
        val previewScroll = ScrollView(ctx).apply { addView(preview) }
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

    private class ActionRowRef(
        val root: LinearLayout,
        val titleTv: TextView,
        val subTv: TextView,
        val hasClick: Boolean,
        var isWarn: Boolean = false,
    ) {
        fun setEnabledState(enabled: Boolean) {
            root.isEnabled = enabled
            root.isClickable = hasClick && enabled
            root.isFocusable = hasClick && enabled
            root.alpha = if (enabled) 1f else 0.45f
        }
    }

    private class SwitchRowRef(
        val root: LinearLayout,
        val row: OptionRow,
        val descTv: TextView?,
    )

    private class SliderBlockRef(
        val root: LinearLayout,
        val valueTv: TextView,
        val slider: Level,
    )
}
