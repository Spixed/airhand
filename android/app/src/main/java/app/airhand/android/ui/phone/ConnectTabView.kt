package app.airhand.android.ui.phone

import android.content.Context
import android.content.Intent
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.controller.RemoteSession
import app.airhand.android.core.Code
import app.airhand.android.core.Invite
import app.airhand.android.core.OsKind
import app.airhand.android.core.Pairing
import app.airhand.android.core.Problem
import app.airhand.android.core.ServerState
import app.airhand.android.data.SavedDevice
import app.airhand.android.ui.Messages
import app.airhand.android.ui.session.SessionActivity
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.motion.CodeField
import dev.spixed.motion.ComponentTheme
import dev.spixed.motion.Flyout
import dev.spixed.motion.FormSheet
import dev.spixed.motion.LensButton
import dev.spixed.motion.Pane

/**
 * 「远程」页原生 View（使用 `dev.spixed.motion`）。
 */
internal class ConnectTabView(
    context: Context,
    private val rootHost: FrameLayout,
    private val onOpenSettings: () -> Unit,
    private val noticeBottomSpace: () -> Int,
) : FrameLayout(context) {
    private val app = AirhandApp.instance
    private val scroll = ScrollView(context)
    private val container = LinearLayout(context)

    private var dark: Boolean = false
    private var scheme: QingwanPalette.Scheme = QingwanPalette.Light
    private var theme: ComponentTheme = MotionPresets.lightComponentTheme

    private var server: ServerState = ServerState.Connecting
    private var devices: List<SavedDevice> = emptyList()
    private var session: RemoteSession? = null
    private var phase: RemoteSession.Phase? = null
    private var activeHostName: String = ""
    private var activeHostOs: String = ""

    private var codeText: String = ""
    private var viewOnly: Boolean = false
    private var errorText: String? = null
    private var errorCode: String? = null
    private var lastHandledFailedPhase: RemoteSession.Phase.Failed? = null

    // 长期复用视图，避免输入/状态更新时重建控件丢失焦点
    private lateinit var headerLogoBox: FrameLayout
    private lateinit var appTitleView: TextView
    private lateinit var serverPill: Pane
    private lateinit var serverDot: NativeUi.StatusDotView
    private lateinit var serverPillLabel: TextView

    private lateinit var connectCard: Pane
    private lateinit var connectTitle: TextView
    private lateinit var connectHint: TextView
    private lateinit var codeField: CodeField
    private lateinit var errorView: TextView
    private lateinit var viewOnlyChip: LensButton
    private lateinit var pasteBtn: LensButton
    private lateinit var connectBtn: LensButton

    private lateinit var activeSessionSlot: LinearLayout
    private lateinit var serverProblemSlot: LinearLayout
    private lateinit var devicesHeader: TextView
    private lateinit var devicesSlot: LinearLayout

    private var ignoringCodeWatch = false
    private var isWideLayout = false
    private var isCodeFieldError = false
    private var lastDevicesRenderKey: Any? = null
    private var lastActiveKey: Any? = null
    private var lastProblemKey: Any? = null

    private lateinit var headerView: LinearLayout
    private lateinit var bodySlot: LinearLayout

    init {
        clipChildren = false
        clipToPadding = false
        scroll.clipChildren = true
        scroll.clipToPadding = true
        scroll.isFillViewport = true
        scroll.overScrollMode = View.OVER_SCROLL_ALWAYS

        container.orientation = LinearLayout.VERTICAL
        container.clipChildren = false
        container.clipToPadding = false
        container.setPadding(0, 0, 0, NativeUi.dp(context, 32f))
        scroll.addView(container, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        buildStaticLayout()
        applyTheme(dark)
        renderDynamicSlots(force = true)
    }

    private fun buildStaticLayout() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }

        // 顶部栏：Logo + 标题 + 服务器状态胶囊
        headerView = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20f), dp(14f), dp(16f), dp(8f))
            clipChildren = false
        }
        val header = headerView
        headerLogoBox = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(ctx, 9f)
                setColor(QingwanPalette.DEEP)
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, NativeUi.dpf(ctx, 9f))
                }
            }
            clipToOutline = true
            val iv = ImageView(ctx).apply {
                setImageResource(R.drawable.ic_launcher_foreground)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            addView(iv, LayoutParams(dp(44f), dp(44f), Gravity.CENTER))
        }
        header.addView(headerLogoBox, LinearLayout.LayoutParams(dp(34f), dp(34f)))

        appTitleView = NativeUi.makeText(ctx, ctx.getString(R.string.app_name), 20f, scheme.textPrimary, bold = true)
        appTitleView.setPadding(dp(12f), 0, dp(8f), 0)
        header.addView(appTitleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        serverPill = Pane(ctx).apply {
            corners(99f)
            isClickable = true
            isFocusable = true
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            setOnClickListener { showServerDetailsSheet() }
        }
        val pillRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        serverDot = NativeUi.StatusDotView(ctx)
        pillRow.addView(serverDot, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { marginEnd = dp(7f) })
        serverPillLabel = NativeUi.makeText(ctx, ctx.getString(R.string.server_connecting), 12f, scheme.textPrimary, bold = true)
        pillRow.addView(serverPillLabel)
        serverPill.addView(pillRow)
        header.addView(serverPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        container.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 快速连接卡片（Pane + CodeField + 紧凑仅观看开关 + LensButton）
        connectCard = NativeUi.makeCard(ctx, scheme, theme, paddingH = 18f, paddingV = 18f)
        val cardCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
        }
        connectTitle = NativeUi.makeText(ctx, ctx.getString(R.string.connect_title), 16f, scheme.textPrimary, bold = true)
        titleRow.addView(connectTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(8f)
        })
        viewOnlyChip = NativeUi.makeChipButton(
            ctx,
            ctx.getString(R.string.connect_mode_watch),
            scheme,
            theme,
            selected = viewOnly,
        ) {
            viewOnly = !viewOnly
            NativeUi.styleChipButton(viewOnlyChip, viewOnly, scheme, theme, enabled = true)
        }.apply {
            minimumHeight = dp(30f)
            setPadding(dp(11f), dp(4f), dp(11f), dp(4f))
        }
        titleRow.addView(viewOnlyChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        connectHint = NativeUi.makeText(ctx, ctx.getString(R.string.connect_hint), 13f, scheme.textSecondary)
        connectHint.setPadding(0, dp(4f), 0, dp(14f))
        cardCol.addView(titleRow)
        cardCol.addView(connectHint)

        codeField = CodeField(ctx, 6, 3).apply {
            setNumeric(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            applyTheme(theme)
            palette(
                CodeField.Palette(
                    QingwanPalette.Light.surfaceTrack,
                    QingwanPalette.Light.border,
                    QingwanPalette.Light.accent,
                    QingwanPalette.Light.danger,
                    QingwanPalette.Light.textPrimary,
                ),
                CodeField.Palette(
                    QingwanPalette.Dark.surfaceTrack,
                    QingwanPalette.Dark.border,
                    QingwanPalette.Dark.accent,
                    QingwanPalette.Dark.danger,
                    QingwanPalette.Dark.textPrimary,
                ),
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    // 彻底禁用系统原生 EditText.setError 气泡
                    if (error != null) setError(null)
                    if (ignoringCodeWatch) return
                    val digits = code().filter { it.isDigit() }.take(6)
                    if (digits != codeText) {
                        codeText = digits
                        if (errorCode != null || errorText != null) {
                            errorText = null
                            errorCode = null
                        }
                        updateConnectControls()
                    }
                }
            })
            onComplete { raw ->
                if (ignoringCodeWatch) return@onComplete
                val digits = raw.filter { it.isDigit() }.take(6)
                codeText = digits
                updateConnectControls()
                if (digits.length == 6) connect(digits)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    connect(codeText)
                    true
                } else {
                    false
                }
            }
        }
        val codeWrap = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
            addView(codeField, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        cardCol.addView(codeWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        errorView = NativeUi.makeText(ctx, "", 13f, scheme.danger)
        errorView.setPadding(dp(2f), dp(10f), dp(2f), 0)
        errorView.visibility = View.GONE
        cardCol.addView(errorView)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        pasteBtn = NativeUi.makeButton(
            ctx,
            ctx.getString(R.string.connect_paste),
            scheme,
            theme,
            NativeUi.ButtonStyle.SECONDARY,
            NativeUi.Icons.paste(ctx, scheme.textPrimary),
        ) {
            onPasteInvite()
        }
        connectBtn = NativeUi.makeButton(
            ctx,
            ctx.getString(R.string.connect),
            scheme,
            theme,
            NativeUi.ButtonStyle.PRIMARY,
        ) {
            connect(codeText)
        }
        btnRow.addView(pasteBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(10f)
        })
        btnRow.addView(connectBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        cardCol.addView(btnRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14f)
        })

        connectCard.addView(cardCol)
        activeSessionSlot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        serverProblemSlot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        devicesHeader = NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.my_devices), scheme)
        devicesSlot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        bodySlot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        container.addView(bodySlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        rebuildBodyLayout()
    }

    fun setWideLayout(wide: Boolean) {
        if (wide == isWideLayout) return
        isWideLayout = wide
        rebuildBodyLayout()
    }

    private fun detachFromParent(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
    }

    private fun rebuildBodyLayout() {
        val dp = { v: Float -> NativeUi.dp(context, v) }
        detachFromParent(connectCard)
        detachFromParent(activeSessionSlot)
        detachFromParent(serverProblemSlot)
        detachFromParent(devicesHeader)
        detachFromParent(devicesSlot)
        bodySlot.removeAllViews()

        if (isWideLayout) {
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
            leftCol.addView(connectCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(4f), 0, dp(6f))
            })
            leftCol.addView(activeSessionSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            leftCol.addView(serverProblemSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            devicesHeader.setPadding(dp(4f), dp(6f), dp(4f), dp(8f))
            rightCol.addView(devicesHeader)
            rightCol.addView(devicesSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

            bodySlot.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(14f)
            })
            bodySlot.addView(rightCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            bodySlot.orientation = LinearLayout.VERTICAL
            bodySlot.setPadding(0, 0, 0, 0)
            bodySlot.addView(connectCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(16f), dp(8f), dp(16f), dp(6f))
            })
            bodySlot.addView(activeSessionSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            bodySlot.addView(serverProblemSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            devicesHeader.setPadding(dp(20f), dp(20f), dp(20f), dp(8f))
            bodySlot.addView(devicesHeader)
            bodySlot.addView(devicesSlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        renderActiveSlot(force = true)
        renderProblemSlot(force = true)
        renderDevicesSlot(force = true)
    }

    fun applyTheme(isDark: Boolean) {
        dark = isDark
        scheme = QingwanPalette.resolve(isDark)
        theme = MotionPresets.componentThemeFor(isDark)

        appTitleView.setTextColor(scheme.textPrimary)
        serverPill.applyTheme(theme)
        serverPill.colors(scheme.surfaceTrack, QingwanPalette.mix(scheme.surfaceTrack, scheme.accent, 0.14f), scheme.border)
        serverPillLabel.setTextColor(scheme.textPrimary)
        serverDot.setState(NativeUi.serverColor(scheme, server), server is ServerState.Connecting)

        NativeUi.applyCardStyle(connectCard, scheme, theme)
        connectTitle.setTextColor(scheme.textPrimary)
        connectHint.setTextColor(scheme.textSecondary)
        codeField.applyTheme(theme)
        applyCodeFieldPalette(isCodeFieldError)
        errorView.setTextColor(scheme.danger)
        NativeUi.styleChipButton(viewOnlyChip, viewOnly, scheme, theme, enabled = true)
        devicesHeader.setTextColor(scheme.textSecondary)

        updateConnectControls()
        renderDynamicSlots(force = true)
    }

    fun setTopPadding(topPx: Int) {
        container.setPadding(0, topPx, 0, NativeUi.dp(context, 32f))
    }

    fun updateServer(state: ServerState) {
        server = state
        val label = when (state) {
            ServerState.Connected -> context.getString(R.string.server_online)
            ServerState.Connecting -> context.getString(R.string.server_connecting)
            is ServerState.Disconnected -> context.getString(R.string.server_offline)
        }
        serverPillLabel.text = label
        serverDot.setState(NativeUi.serverColor(scheme, state), state is ServerState.Connecting)
        renderProblemSlot(force = false)
    }

    fun updateDevices(list: List<SavedDevice>) {
        devices = list
        renderDevicesSlot(force = false)
    }

    fun updateSession(s: RemoteSession?, p: RemoteSession.Phase?, hostName: String, hostOs: String) {
        session = s
        phase = p
        activeHostName = hostName
        activeHostOs = hostOs

        if (s != null && p is RemoteSession.Phase.Failed && p !== lastHandledFailedPhase) {
            lastHandledFailedPhase = p
            errorText = Messages.problem(context, p.reason)
            errorCode = s.code
            if (p.reason.needsPairing) showPairingPrompt(s.code, p.reason)
            app.endSession(s)
        }
        if (s != null && p is RemoteSession.Phase.Live && Code.parse(codeText) == s.code) {
            setCodeInput("")
        }
        updateConnectControls()
        renderActiveSlot(force = false)
        renderDevicesSlot(force = false)
    }

    private fun setCodeInput(digits: String) {
        codeText = digits.filter { it.isDigit() }.take(6)
        ignoringCodeWatch = true
        if (codeText.isEmpty()) codeField.clear() else codeField.setCode(codeText)
        ignoringCodeWatch = false
        updateConnectControls()
    }

    private fun applyCodeFieldPalette(isError: Boolean) {
        val src = if (dark) QingwanPalette.Dark else QingwanPalette.Light
        val outline = if (isError) src.danger else src.border
        val accent = if (isError) src.danger else src.accent
        val pal = CodeField.Palette(src.surfaceTrack, outline, accent, src.danger, src.textPrimary)
        codeField.palette(pal, pal)
        if (codeField.error != null) codeField.setError(null)
    }

    private fun updateConnectControls() {
        val busyCode = session?.code.takeIf { phase is RemoteSession.Phase.Connecting }
        val connectingThis = busyCode != null && busyCode == Code.parse(codeText)
        val showErr = errorText != null && (errorCode == null || errorCode == codeText || codeText.isEmpty())

        if (isCodeFieldError != showErr) {
            isCodeFieldError = showErr
            applyCodeFieldPalette(showErr)
        } else if (codeField.error != null) {
            codeField.setError(null)
        }

        val wasVisible = errorView.visibility == View.VISIBLE
        if (showErr != wasVisible) {
            val transition = TransitionSet()
                .addTransition(ChangeBounds())
                .addTransition(Fade())
                .setDuration(220L)
                .setInterpolator(DecelerateInterpolator())
            TransitionManager.beginDelayedTransition(connectCard, transition)
            if (showErr) {
                errorView.text = errorText.orEmpty()
                errorView.visibility = View.VISIBLE
                errorView.alpha = 0f
                errorView.translationY = -NativeUi.dpf(context, 6f)
                errorView.animate().alpha(1f).translationY(0f).setDuration(220L).setInterpolator(DecelerateInterpolator()).start()
            } else {
                errorView.animate().cancel()
                errorView.alpha = 0f
                errorView.translationY = 0f
                errorView.visibility = View.GONE
            }
        } else if (showErr) {
            errorView.text = errorText.orEmpty()
        }

        NativeUi.setButtonLabel(
            connectBtn,
            context.getString(if (connectingThis) R.string.connecting else R.string.connect),
        )
        NativeUi.styleButton(
            pasteBtn,
            NativeUi.ButtonStyle.SECONDARY,
            scheme,
            theme,
            enabled = busyCode == null,
        )
        NativeUi.styleButton(
            connectBtn,
            NativeUi.ButtonStyle.PRIMARY,
            scheme,
            theme,
            enabled = codeText.length == 6 && busyCode == null,
            disabledAlpha = 0.62f,
        )
        codeField.isEnabled = busyCode == null
    }

    private fun onPasteInvite() {
        val raw = app.clipboard.read()
        val invite = Invite.parse(raw)
        val found = invite?.code ?: Code.find(raw)
        if (found != null) {
            setCodeInput(found)
            if (invite?.pairing != null) {
                errorText = null
                errorCode = null
                hideKeyboard()
                app.startSession(found, viewOnly = viewOnly, pairing = invite.pairing)
            } else {
                connect(found)
            }
        } else {
            NativeUi.showNotice(rootHost, context.getString(R.string.connect_no_code_in_clipboard), dark, noticeBottomSpace())
        }
    }

    private fun connect(c: String, watchOnly: Boolean = viewOnly) {
        val parsed = Code.parse(c)
        if (parsed == null) {
            errorText = context.getString(R.string.problem_invalid_code)
            errorCode = c
            updateConnectControls()
            return
        }
        val cur = app.session.value
        if (cur != null && cur.code == parsed && cur.phase.value !is RemoteSession.Phase.Failed && cur.phase.value !is RemoteSession.Phase.Closed) {
            return
        }
        errorText = null
        errorCode = null
        updateConnectControls()
        hideKeyboard()
        app.startSession(parsed, viewOnly = watchOnly)
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
        codeField.clearFocus()
    }

    private fun renderDynamicSlots(force: Boolean) {
        renderActiveSlot(force)
        renderProblemSlot(force)
        renderDevicesSlot(force)
    }

    private fun renderActiveSlot(force: Boolean) {
        val active = session?.takeIf { phase is RemoteSession.Phase.Live || phase is RemoteSession.Phase.Reconnecting }
        val key = if (active == null) null else Triple(active.code, activeHostName, activeHostOs)
        if (!force && key == lastActiveKey) return
        lastActiveKey = key

        activeSessionSlot.removeAllViews()
        val s = active ?: return
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 12f, elevated = true).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { ctx.startActivity(Intent(ctx, SessionActivity::class.java)) }
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val avatar = makeOsAvatar(ctx, activeHostOs, 40f)
        row.addView(avatar, LinearLayout.LayoutParams(dp(40f), dp(40f)))

        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, dp(8f), 0)
        }
        textCol.addView(NativeUi.makeText(ctx, activeHostName.ifBlank { Code.format(s.code) }, 15f, scheme.textPrimary, bold = true, maxLines = 1))
        val subRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = NativeUi.StatusDotView(ctx).apply { setState(scheme.good, pulsing = true) }
        subRow.addView(dot, LinearLayout.LayoutParams(dp(7f), dp(7f)).apply { marginEnd = dp(6f) })
        subRow.addView(NativeUi.makeText(ctx, ctx.getString(R.string.session_active), 12f, scheme.textSecondary))
        textCol.addView(subRow)
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val disc = NativeUi.makeButton(ctx, ctx.getString(R.string.disconnect), scheme, theme, NativeUi.ButtonStyle.DANGER) {
            app.endSession(s)
        }
        row.addView(disc)
        card.addView(row)
        val hMargin = if (isWideLayout) 0 else dp(16f)
        activeSessionSlot.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(hMargin, dp(4f), hMargin, dp(4f))
        })
    }

    private fun renderProblemSlot(force: Boolean) {
        val disc = server as? ServerState.Disconnected
        val key = disc?.reason
        if (!force && key == lastProblemKey) return
        lastProblemKey = key

        serverProblemSlot.removeAllViews()
        if (disc == null) return
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val card = Pane(ctx).apply {
            applyTheme(theme)
            corners(16f)
            colors(scheme.dangerSurface, scheme.dangerSurface, QingwanPalette.withAlpha(scheme.danger, 0.28f))
            setPadding(dp(16f), dp(12f), dp(12f), dp(12f))
        }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(
            NativeUi.makeText(ctx, Messages.problem(ctx, disc.reason), 13f, scheme.onDangerSurface),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        row.addView(NativeUi.makeButton(ctx, ctx.getString(R.string.open_settings), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
            onOpenSettings()
        })
        card.addView(row)
        val hMargin = if (isWideLayout) 0 else dp(16f)
        serverProblemSlot.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(hMargin, dp(4f), hMargin, dp(4f))
        })
    }

    private fun renderDevicesSlot(force: Boolean) {
        val busyCode = session?.code.takeIf { phase is RemoteSession.Phase.Connecting }
        val waitingCode = session?.code.takeIf { phase is RemoteSession.Phase.WaitingHost }
        val key = listOf(devices, busyCode, waitingCode, errorCode, errorText)
        if (!force && key == lastDevicesRenderKey) return
        lastDevicesRenderKey = key

        devicesSlot.removeAllViews()
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }

        if (devices.isEmpty()) {
            val empty = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(32f), dp(28f), dp(32f), dp(28f))
            }
            val icon = View(ctx).apply {
                background = NativeUi.Icons.devices(ctx, QingwanPalette.withAlpha(scheme.textSecondary, 0.55f), 42f)
            }
            empty.addView(icon, LinearLayout.LayoutParams(dp(42f), dp(42f)))
            val tv = NativeUi.makeText(ctx, ctx.getString(R.string.my_devices_empty), 14f, scheme.textSecondary)
            tv.gravity = Gravity.CENTER
            tv.setPadding(0, dp(12f), 0, 0)
            empty.addView(tv)
            devicesSlot.addView(empty)
            return
        }

        for (d in devices) {
            val isConnecting = busyCode == d.code
            val isWaiting = waitingCode == d.code
            val rowErr = if (errorCode == d.code && codeText != d.code) errorText else null

            val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 12f).apply {
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (!isConnecting && !isWaiting) connect(d.code)
                }
                setOnLongClickListener {
                    showDeviceFlyout(this, d, isConnecting || isWaiting)
                    true
                }
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(makeOsAvatar(ctx, d.hostOs, 42f), LinearLayout.LayoutParams(dp(42f), dp(42f)))

            val info = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14f), 0, dp(8f), 0)
            }
            info.addView(NativeUi.makeText(ctx, d.title().ifBlank { Code.format(d.code) }, 15f, scheme.textPrimary, bold = true, maxLines = 1))
            val sub = listOf(Code.format(d.code), d.hostOs, Messages.ago(ctx, d.lastUsed))
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            info.addView(NativeUi.makeText(ctx, sub, 12f, scheme.textSecondary, maxLines = 1))

            when {
                isConnecting -> {
                    val sRow = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(4f), 0, 0)
                    }
                    val dot = NativeUi.StatusDotView(ctx).apply { setState(scheme.good, pulsing = true) }
                    sRow.addView(dot, LinearLayout.LayoutParams(dp(7f), dp(7f)).apply { marginEnd = dp(6f) })
                    sRow.addView(NativeUi.makeText(ctx, ctx.getString(R.string.connecting), 12f, scheme.good))
                    info.addView(sRow)
                }
                isWaiting -> {
                    val sRow = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, dp(4f), 0, 0)
                    }
                    val dot = NativeUi.StatusDotView(ctx).apply { setState(scheme.warn, pulsing = true) }
                    sRow.addView(dot, LinearLayout.LayoutParams(dp(7f), dp(7f)).apply { marginEnd = dp(6f) })
                    sRow.addView(NativeUi.makeText(ctx, ctx.getString(R.string.device_waiting), 12f, scheme.warn))
                    info.addView(sRow)
                }
                rowErr != null -> {
                    val errTv = NativeUi.makeText(ctx, rowErr, 12f, scheme.danger)
                    errTv.setPadding(0, dp(3f), 0, 0)
                    info.addView(errTv)
                }
            }
            row.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (isWaiting) {
                row.addView(NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                    app.endSession()
                })
            } else if (!isConnecting) {
                val moreBtn = FrameLayout(ctx).apply {
                    contentDescription = ctx.getString(R.string.more)
                    isClickable = true
                    isFocusable = true
                    val iconView = View(ctx).apply {
                        background = NativeUi.Icons.moreVert(ctx, scheme.textSecondary)
                    }
                    addView(iconView, LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
                    setOnClickListener { showDeviceFlyout(this, d, false) }
                }
                row.addView(moreBtn, LinearLayout.LayoutParams(dp(40f), dp(40f)))
            }

            val hMargin = if (isWideLayout) 0 else dp(16f)
            card.addView(row)
            devicesSlot.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(hMargin, dp(4f), hMargin, dp(4f))
            })
        }
    }

    private fun makeOsAvatar(ctx: Context, os: String?, sizeDp: Float): FrameLayout =
        FrameLayout(ctx).apply {
            val kind = OsKind.of(os)
            val (bgColor, iconColor) = when (kind) {
                OsKind.WINDOWS, OsKind.MAC, OsKind.LINUX -> if (dark) {
                    QingwanPalette.withAlpha(QingwanPalette.BRIGHT, 0.16f) to QingwanPalette.BRIGHT
                } else {
                    QingwanPalette.withAlpha(QingwanPalette.MID, 0.14f) to QingwanPalette.MID
                }
                OsKind.ANDROID, OsKind.IOS -> if (dark) {
                    QingwanPalette.withAlpha(QingwanPalette.SUN, 0.16f) to QingwanPalette.SUN
                } else {
                    QingwanPalette.withAlpha(QingwanPalette.SUN, 0.55f) to QingwanPalette.DEEP
                }
                OsKind.UNKNOWN -> scheme.surfaceTrack to scheme.textSecondary
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = NativeUi.dpf(ctx, 12f)
                setColor(bgColor)
            }
            val iconSize = NativeUi.dp(ctx, sizeDp * 0.50f)
            val iconView = View(ctx).apply {
                background = NativeUi.Icons.os(ctx, os, iconColor)
            }
            addView(iconView, LayoutParams(iconSize, iconSize, Gravity.CENTER))
        }

    private fun showDeviceFlyout(anchor: View, d: SavedDevice, busy: Boolean) {
        val ctx = context
        val flyout = Flyout(rootHost, theme, scheme.surface, scheme.textPrimary, scheme.accent)
        flyout.item(
            ctx.getString(R.string.connect_watch_only),
            NativeUi.Icons.eye(ctx, scheme.textSecondary),
            false,
        ) {
            if (!busy) connect(d.code, watchOnly = true)
        }
        flyout.item(
            ctx.getString(R.string.device_rename),
            NativeUi.Icons.edit(ctx, scheme.textSecondary),
            false,
        ) {
            NativeUi.showInputPrompt(
                rootHost = rootHost,
                dark = dark,
                title = ctx.getString(R.string.device_rename),
                initial = d.title(),
                hint = d.hostName.ifBlank { Code.format(d.code) },
            ) { next ->
                app.devices.rename(d.code, next.takeIf { it != d.hostName })
            }
        }
        flyout.item(
            ctx.getString(R.string.copy_code),
            NativeUi.Icons.copy(ctx, scheme.textSecondary),
            false,
        ) {
            app.clipboard.write(Code.format(d.code))
            NativeUi.showNotice(rootHost, ctx.getString(R.string.copied), dark, noticeBottomSpace())
        }
        flyout.item(
            ctx.getString(R.string.delete),
            NativeUi.Icons.trash(ctx, scheme.danger),
            false,
        ) {
            val label = d.title().ifBlank { Code.format(d.code) }
            NativeUi.showConfirmSheet(
                rootHost = rootHost,
                dark = dark,
                title = ctx.getString(R.string.device_delete_title),
                body = ctx.getString(R.string.device_delete_text, label),
                confirmLabel = ctx.getString(R.string.delete),
                destructive = true,
            ) {
                app.devices.delete(d.code)
                NativeUi.showNotice(rootHost, ctx.getString(R.string.device_deleted), dark, noticeBottomSpace())
            }
        }
        flyout.show(anchor)
    }

    private fun showPairingPrompt(code: String, problem: Problem) {
        val ctx = context
        val hint = ctx.getString(R.string.pairing_hint)
        NativeUi.showInputPrompt(
            rootHost = rootHost,
            dark = dark,
            title = ctx.getString(R.string.pairing_title),
            initial = "",
            hint = "Ab23 Cd45",
            supporting = Messages.problem(ctx, problem),
            validate = { if (Pairing.isValid(it)) null else hint },
        ) { raw ->
            errorText = null
            errorCode = null
            app.startSession(code, viewOnly = viewOnly, pairing = Pairing.normalize(raw))
        }
    }

    private fun showServerDetailsSheet() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.server), scheme.surface, scheme.textPrimary, scheme.accent)
        sheet.fitContent(true)
        val content = sheet.content()
        content.addView(NativeUi.makeText(ctx, app.settings.value.server, 15f, scheme.textPrimary, bold = true, mono = true))
        val statusRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(20f))
        }
        val dot = NativeUi.StatusDotView(ctx).apply {
            setState(NativeUi.serverColor(scheme, server), server is ServerState.Connecting)
        }
        statusRow.addView(dot, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { marginEnd = dp(8f) })
        statusRow.addView(NativeUi.makeText(ctx, Messages.server(ctx, server), 14f, scheme.textSecondary))
        content.addView(statusRow)

        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        btns.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.open_settings), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                sheet.dismiss()
                onOpenSettings()
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) },
        )
        btns.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.close), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
                sheet.dismiss()
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        content.addView(btns)
        sheet.show()
    }
}
