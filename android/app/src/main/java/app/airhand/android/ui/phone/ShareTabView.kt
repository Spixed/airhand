package app.airhand.android.ui.phone

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.core.Code
import app.airhand.android.core.Invite
import app.airhand.android.core.Pairing
import app.airhand.android.core.RefreshPolicy
import app.airhand.android.core.ServerState
import app.airhand.android.core.SessionPermissions
import app.airhand.android.data.PairedDevice
import app.airhand.android.data.Pairing as SavedPairing
import app.airhand.android.data.Settings as AppSettings
import app.airhand.android.host.HostService
import app.airhand.android.host.HostState
import app.airhand.android.host.HostStatus
import app.airhand.android.host.InputService
import app.airhand.android.ui.Messages
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import dev.spixed.atelier.ChoiceRail
import dev.spixed.atelier.ComponentTheme
import dev.spixed.atelier.FormSheet
import dev.spixed.atelier.LensButton
import dev.spixed.atelier.OptionRow
import dev.spixed.atelier.Pane

/**
 * 「共享本机」页原生 View（使用 `dev.spixed.atelier`）。
 * 顶层卡片（含「允许远程协助」开关）与主要结构永久复用，状态变更时仅就地更新对应插槽，避免截断开关弹簧动画。
 */
internal class ShareTabView(
    context: Context,
    private val rootHost: FrameLayout,
    private val onRequestStartShare: (neededPerms: List<String>) -> Unit,
    private val onRequestRuntimePerms: (perms: Array<String>) -> Unit,
    private val noticeBottomSpace: () -> Int,
) : FrameLayout(context) {
    private val app = AirhandApp.instance
    private val scroll = ScrollView(context)
    private val container = LinearLayout(context)

    private var dark = false
    private var scheme: QingwanPalette.Scheme = QingwanPalette.Light
    private var theme: ComponentTheme = MotionPresets.lightComponentTheme

    private var host: HostStatus = HostState.flow.value
    private var pairing: SavedPairing? = app.pairing.flow.value
    private var settings: AppSettings = app.settings.flow.value
    private var a11yGranted = false
    private var audioGranted = false
    private var notifGranted = false
    private var batteryGranted = false

    private var lastSharingKey: Any? = null
    private var lastPairingKey: Any? = null
    private var lastViewersKey: Any? = null
    private var lastPermsKey: Any? = null
    private var isWideLayout = false
    private var constrainSingleColumn = false

    private lateinit var headerBar: LinearLayout
    private lateinit var headerDivider: View
    private lateinit var bodySlot: NativeUi.MaxWidthLinearLayout

    // 长期复用引用
    private lateinit var pageTitle: TextView
    private lateinit var assistCard: Pane
    private lateinit var assistRow: OptionRow
    private lateinit var assistDesc: TextView

    private lateinit var introCard: Pane
    private lateinit var introBadge: FrameLayout
    private lateinit var introBadgeIcon: View
    private lateinit var introTitle: TextView
    private lateinit var introBody: TextView
    private lateinit var introError: TextView
    private lateinit var startBtn: LensButton

    private lateinit var runningGroup: LinearLayout
    private lateinit var sharingCard: Pane
    private lateinit var sharingCodeLabel: TextView
    private lateinit var sharingCodeTv: TextView
    private lateinit var sharingDot: NativeUi.StatusDotView
    private lateinit var sharingStatusTv: TextView
    private lateinit var sharingCopyBtn: LensButton
    private lateinit var sharingShareBtn: LensButton

    private lateinit var pairingCard: Pane
    private lateinit var pairingLabel: TextView
    private lateinit var pairingCodeTv: TextView
    private lateinit var pairingCopyBtn: LensButton
    private lateinit var pairingDescTv: TextView
    private lateinit var policyLabel: TextView
    private lateinit var policyRail: ChoiceRail
    private lateinit var newPairBtn: LensButton
    private lateinit var forgetPairedBtn: LensButton
    private lateinit var pairedListSlot: LinearLayout

    private lateinit var newCodeBtn: LensButton
    private lateinit var stopShareBtn: LensButton

    private lateinit var viewersHeader: TextView
    private lateinit var viewersCard: Pane
    private lateinit var viewersSlot: LinearLayout

    private lateinit var permsHeader: TextView
    private lateinit var permsCard: Pane
    private lateinit var permsSlot: LinearLayout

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

        buildStaticLayout()
        refreshPermissions(bind = false)
        applyTheme(dark)
        bindAll(force = true)
    }

    private fun buildStaticLayout() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }

        pageTitle = NativeUi.makeText(ctx, ctx.getString(R.string.share_title), 20f, scheme.textPrimary, bold = true)
        pageTitle.setPadding(dp(20f), dp(18f), dp(20f), dp(10f))
        headerBar.addView(pageTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        headerBar.addView(headerDivider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))

        // 允许远程协助总开关（与 desc 严格左对齐在 4dp 基线）
        assistCard = NativeUi.makeCard(ctx, scheme, theme, paddingH = 12f, paddingV = 6f)
        val assistCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        assistRow = NativeUi.makeOptionRow(
            ctx,
            ctx.getString(R.string.allow_remote_assist),
            OptionRow.Kind.SWITCH,
            scheme,
            theme,
            checked = settings.allowRemoteAssist,
            onToggle = { app.setAllowRemoteAssist(it) },
        )
        assistCol.addView(assistRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        assistDesc = NativeUi.makeText(ctx, ctx.getString(R.string.allow_remote_assist_desc), 12f, scheme.textSecondary)
        assistDesc.setPadding(dp(NativeUi.OPTION_START_DP), 0, dp(16f), dp(8f))
        assistCol.addView(assistDesc)
        assistCard.addView(assistCol)
        container.addView(assistCard, cardMargins(dp, top = 4f, bottom = 12f))

        // 未共享引导卡片
        introCard = NativeUi.makeCard(ctx, scheme, theme, paddingH = 22f, paddingV = 24f)
        val introCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        introBadgeIcon = View(ctx)
        introBadge = FrameLayout(ctx).apply {
            addView(introBadgeIcon, LayoutParams(dp(32f), dp(32f), Gravity.CENTER))
        }
        introCol.addView(introBadge, LinearLayout.LayoutParams(dp(68f), dp(68f)))

        introTitle = NativeUi.makeText(ctx, ctx.getString(R.string.share_intro_title), 16f, scheme.textPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(16f), 0, dp(8f))
        }
        introCol.addView(introTitle)

        introBody = NativeUi.makeText(ctx, ctx.getString(R.string.share_intro_body), 14f, scheme.textSecondary).apply {
            gravity = Gravity.CENTER
        }
        introCol.addView(introBody)

        introError = NativeUi.makeText(ctx, "", 13f, scheme.danger).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10f), 0, 0)
            visibility = View.GONE
        }
        introCol.addView(introError)

        startBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.share_start), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
            HostState.update { it.copy(stoppedReason = null) }
            val needed = buildList {
                if (Build.VERSION.SDK_INT >= 33 && !notifGranted) add(Manifest.permission.POST_NOTIFICATIONS)
                if (Build.VERSION.SDK_INT >= 29 && !audioGranted) add(Manifest.permission.RECORD_AUDIO)
            }
            onRequestStartShare(needed)
        }
        introCol.addView(startBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(20f)
        })
        introCard.addView(introCol)
        container.addView(introCard, cardMargins(dp, top = 0f, bottom = 8f))

        // 共享中容器
        runningGroup = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }
        buildSharingCard(dp)
        buildPairingCard(dp)
        buildActionRow(dp)
        viewersHeader = NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.share_viewers), scheme)
        runningGroup.addView(viewersHeader)
        viewersCard = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 12f)
        viewersSlot = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        viewersCard.addView(viewersSlot)
        runningGroup.addView(viewersCard, cardMargins(dp, top = 0f, bottom = 8f))
        container.addView(runningGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // 权限区（固定骨架，仅权限集合变化时更新插槽）
        permsHeader = NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.permissions), scheme)
        container.addView(permsHeader)
        permsCard = NativeUi.makeCard(ctx, scheme, theme, paddingH = 12f, paddingV = 6f)
        permsSlot = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        permsCard.addView(permsSlot)
        container.addView(permsCard, cardMargins(dp, top = 0f, bottom = 8f))

        bodySlot = NativeUi.MaxWidthLinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        container.addView(bodySlot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        rebuildBodyLayout()
    }

    fun setLayoutMode(twoColumn: Boolean, constrainSingle: Boolean) {
        if (twoColumn == isWideLayout && constrainSingle == constrainSingleColumn) return
        isWideLayout = twoColumn
        constrainSingleColumn = constrainSingle
        rebuildBodyLayout()
    }

    private fun detachFromParent(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
    }

    private fun rebuildBodyLayout() {
        val dp = { v: Float -> NativeUi.dp(context, v) }
        detachFromParent(assistCard)
        detachFromParent(permsHeader)
        detachFromParent(permsCard)
        detachFromParent(introCard)
        detachFromParent(runningGroup)
        bodySlot.removeAllViews()

        fun zeroMarginCard(view: View, top: Float, bottom: Float) =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, dp(top), 0, dp(bottom))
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
            leftCol.addView(assistCard, zeroMarginCard(assistCard, 0f, 4f))
            permsHeader.setPadding(dp(4f), dp(16f), dp(4f), dp(8f))
            leftCol.addView(permsHeader)
            leftCol.addView(permsCard, zeroMarginCard(permsCard, 0f, 8f))

            rightCol.addView(introCard, zeroMarginCard(introCard, 0f, 8f))
            rightCol.addView(runningGroup, zeroMarginCard(runningGroup, 0f, 8f))
            setRunningCardMargins(horizontalDp = 0f)

            bodySlot.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(14f)
            })
            bodySlot.addView(rightCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            bodySlot.maxWidthPx = if (constrainSingleColumn) dp(680f) else 0
            bodySlot.orientation = LinearLayout.VERTICAL
            bodySlot.setPadding(0, 0, 0, 0)
            bodySlot.addView(assistCard, cardMargins(dp, top = 4f, bottom = 12f))
            bodySlot.addView(introCard, cardMargins(dp, top = 0f, bottom = 8f))
            bodySlot.addView(runningGroup, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            permsHeader.setPadding(dp(20f), dp(20f), dp(20f), dp(8f))
            bodySlot.addView(permsHeader)
            bodySlot.addView(permsCard, cardMargins(dp, top = 0f, bottom = 8f))
            setRunningCardMargins(horizontalDp = 16f)
        }
    }

    private fun setRunningCardMargins(horizontalDp: Float) {
        val h = NativeUi.dp(context, horizontalDp)
        val dp = { v: Float -> NativeUi.dp(context, v) }
        (sharingCard.layoutParams as? LinearLayout.LayoutParams)?.setMargins(h, 0, h, dp(10f))
        (pairingCard.layoutParams as? LinearLayout.LayoutParams)?.setMargins(h, 0, h, dp(10f))
        (viewersCard.layoutParams as? LinearLayout.LayoutParams)?.setMargins(h, 0, h, dp(8f))
        viewersHeader.setPadding(if (horizontalDp == 0f) dp(4f) else dp(20f), dp(20f), dp(20f), dp(8f))
        val actionRow = newCodeBtn.parent as? LinearLayout
        actionRow?.setPadding(h, dp(2f), h, dp(4f))
    }

    private fun buildSharingCard(dp: (Float) -> Int) {
        val ctx = context
        sharingCard = NativeUi.makeCard(ctx, scheme, theme, paddingH = 20f, paddingV = 22f, elevated = true)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        sharingCodeLabel = NativeUi.makeText(ctx, ctx.getString(R.string.share_your_code), 13f, scheme.textSecondary, bold = true)
        col.addView(sharingCodeLabel)

        sharingCodeTv = NativeUi.makeText(ctx, "––– –––", 36f, scheme.textPrimary, bold = true, mono = true).apply {
            letterSpacing = 0.08f
            setPadding(0, dp(8f), 0, dp(8f))
        }
        col.addView(sharingCodeTv)

        val statusRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sharingDot = NativeUi.StatusDotView(ctx)
        statusRow.addView(sharingDot, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { marginEnd = dp(8f) })
        sharingStatusTv = NativeUi.makeText(ctx, "", 12f, scheme.textSecondary)
        statusRow.addView(sharingStatusTv)
        col.addView(statusRow)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
        }
        sharingCopyBtn = NativeUi.makeButton(
            ctx,
            ctx.getString(R.string.copy),
            scheme,
            theme,
            NativeUi.ButtonStyle.SECONDARY,
            NativeUi.Icons.copy(ctx, scheme.textPrimary),
        ) {
            host.code?.let {
                app.clipboard.write(Code.format(it))
                NativeUi.showNotice(rootHost, ctx.getString(R.string.copied), dark, noticeBottomSpace())
            }
        }
        sharingShareBtn = NativeUi.makeButton(
            ctx,
            ctx.getString(R.string.share),
            scheme,
            theme,
            NativeUi.ButtonStyle.SECONDARY,
            NativeUi.Icons.share(ctx, scheme.textPrimary),
        ) {
            host.code?.let { c ->
                val p = pairing?.takeIf { !it.locked }?.code
                val text = Invite.formatShare(Code.format(c), p)
                ctx.startActivity(
                    Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null),
                )
            }
        }
        btnRow.addView(sharingCopyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) })
        btnRow.addView(sharingShareBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(btnRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16f)
        })
        sharingCard.addView(col)
        runningGroup.addView(sharingCard, cardMargins(dp, top = 0f, bottom = 10f))
    }

    private fun buildPairingCard(dp: (Float) -> Int) {
        val ctx = context
        pairingCard = NativeUi.makeCard(ctx, scheme, theme, paddingH = 16f, paddingV = 16f)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }

        val headRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headText = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        pairingLabel = NativeUi.makeText(ctx, ctx.getString(R.string.share_pairing), 13f, scheme.textSecondary, bold = true)
        pairingCodeTv = NativeUi.makeText(ctx, "–––– ––––", 22f, scheme.textPrimary, bold = true, mono = true)
        headText.addView(pairingLabel)
        headText.addView(pairingCodeTv)
        headRow.addView(headText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        pairingCopyBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.copy), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
            pairing?.code?.let {
                app.clipboard.write(Pairing.formatDisplay(it))
                NativeUi.showNotice(rootHost, ctx.getString(R.string.copied), dark, noticeBottomSpace())
            }
        }
        headRow.addView(pairingCopyBtn)
        col.addView(headRow)

        pairingDescTv = NativeUi.makeText(ctx, ctx.getString(R.string.share_pairing_desc), 12f, scheme.textSecondary).apply {
            setPadding(0, dp(6f), 0, dp(10f))
        }
        col.addView(pairingDescTv)

        policyLabel = NativeUi.makeText(ctx, ctx.getString(R.string.share_refresh_policy), 12f, scheme.textSecondary, bold = true)
        col.addView(policyLabel)

        val policies = RefreshPolicy.entries
        policyRail = ChoiceRail(
            ctx,
            *policies.map {
                ctx.getString(
                    when (it) {
                        RefreshPolicy.AFTER_SESSION -> R.string.refresh_after_session
                        RefreshPolicy.HOURLY -> R.string.refresh_hourly
                        RefreshPolicy.DAILY -> R.string.refresh_daily
                    },
                )
            }.toTypedArray(),
        ).apply {
            setHeightDp(42f)
            onChange { idx ->
                val target = policies[idx]
                if (target != pairing?.refreshPolicy) app.setRefreshPolicy(target)
            }
        }
        val railWrap = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
            addView(policyRail, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        col.addView(railWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f)
        })

        val actionRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12f), 0, 0)
        }
        newPairBtn = NativeUi.makeButton(
            ctx,
            ctx.getString(R.string.share_pairing_new),
            scheme,
            theme,
            NativeUi.ButtonStyle.SECONDARY,
            NativeUi.Icons.refresh(ctx, scheme.textPrimary),
        ) {
            HostService.newPairingCode()
            NativeUi.showNotice(rootHost, ctx.getString(R.string.share_pairing_new), dark, noticeBottomSpace())
        }
        actionRow.addView(newPairBtn)
        actionRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        forgetPairedBtn = NativeUi.makeButton(ctx, "", scheme, theme, NativeUi.ButtonStyle.DANGER) {
            NativeUi.showConfirmSheet(
                rootHost,
                dark,
                ctx.getString(R.string.share_forget_paired_title),
                ctx.getString(R.string.share_forget_paired_text),
                ctx.getString(R.string.forget),
                destructive = true,
            ) { app.forgetPaired() }
        }
        actionRow.addView(forgetPairedBtn)
        col.addView(actionRow)

        pairedListSlot = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(pairedListSlot)
        pairingCard.addView(col)
        runningGroup.addView(pairingCard, cardMargins(dp, top = 0f, bottom = 10f))
    }

    private fun buildActionRow(dp: (Float) -> Int) {
        val ctx = context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            setPadding(dp(16f), dp(2f), dp(16f), dp(4f))
        }
        newCodeBtn = NativeUi.makeButton(
            ctx,
            ctx.getString(R.string.share_new_code_button),
            scheme,
            theme,
            NativeUi.ButtonStyle.SECONDARY,
            NativeUi.Icons.refresh(ctx, scheme.textPrimary),
        ) {
            NativeUi.showConfirmSheet(
                rootHost,
                dark,
                ctx.getString(R.string.share_new_code_title),
                ctx.getString(R.string.share_new_code_text),
                ctx.getString(R.string.share_new_code),
            ) { HostService.newCode() }
        }
        stopShareBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.share_stop), scheme, theme, NativeUi.ButtonStyle.DANGER) {
            if (host.viewers.isEmpty()) {
                HostService.stop(ctx)
            } else {
                NativeUi.showConfirmSheet(
                    rootHost,
                    dark,
                    ctx.getString(R.string.share_stop_title),
                    ctx.resources.getQuantityString(R.plurals.share_stop_text, host.viewers.size, host.viewers.size),
                    ctx.getString(R.string.share_stop),
                    destructive = true,
                ) { HostService.stop(ctx) }
            }
        }
        row.addView(newCodeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) })
        row.addView(stopShareBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        runningGroup.addView(row)
    }

    fun applyTheme(isDark: Boolean) {
        dark = isDark
        scheme = QingwanPalette.resolve(isDark)
        theme = MotionPresets.componentThemeFor(isDark)

        headerBar.setBackgroundColor(scheme.background)
        headerDivider.setBackgroundColor(scheme.border)
        pageTitle.setTextColor(scheme.textPrimary)
        NativeUi.applyCardStyle(assistCard, scheme, theme)
        assistRow.applyTheme(theme)
        assistRow.palette(scheme.textPrimary, scheme.accent)
        assistDesc.setTextColor(scheme.textSecondary)

        NativeUi.applyCardStyle(introCard, scheme, theme)
        introBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(scheme.accent)
        }
        introBadgeIcon.background = NativeUi.Icons.shareScreen(context, scheme.onAccent, 32f)
        introTitle.setTextColor(scheme.textPrimary)
        introBody.setTextColor(scheme.textSecondary)
        introError.setTextColor(scheme.danger)
        NativeUi.styleButton(startBtn, NativeUi.ButtonStyle.PRIMARY, scheme, theme, enabled = true)

        NativeUi.applyCardStyle(sharingCard, scheme, theme, elevated = true)
        sharingCodeLabel.setTextColor(scheme.textSecondary)
        sharingStatusTv.setTextColor(scheme.textSecondary)

        NativeUi.applyCardStyle(pairingCard, scheme, theme)
        pairingLabel.setTextColor(scheme.textSecondary)
        policyLabel.setTextColor(scheme.textSecondary)
        NativeUi.styleSegmentedRail(policyRail, scheme, theme)

        NativeUi.styleButton(stopShareBtn, NativeUi.ButtonStyle.DANGER, scheme, theme, enabled = true)
        NativeUi.styleButton(forgetPairedBtn, NativeUi.ButtonStyle.DANGER, scheme, theme, enabled = true)

        viewersHeader.setTextColor(scheme.textSecondary)
        NativeUi.applyCardStyle(viewersCard, scheme, theme)

        permsHeader.setTextColor(scheme.textSecondary)
        NativeUi.applyCardStyle(permsCard, scheme, theme)

        bindAll(force = true)
    }

    fun setTopPadding(topPx: Int) {
        headerBar.setPadding(0, topPx, 0, 0)
    }

    fun updateState(h: HostStatus, p: SavedPairing?, s: AppSettings) {
        host = h
        pairing = p
        settings = s
        bindAll(force = false)
    }

    fun refreshPermissions(bind: Boolean = true) {
        val ctx = context
        a11yGranted = InputService.isEnabled(ctx)
        audioGranted = Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        notifGranted = Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        batteryGranted = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
        if (bind) bindPermissions(force = false)
    }

    private fun bindAll(force: Boolean) {
        if (assistRow.isChecked != settings.allowRemoteAssist) {
            assistRow.isChecked = settings.allowRemoteAssist
        }
        introCard.visibility = if (host.running) View.GONE else View.VISIBLE
        runningGroup.visibility = if (host.running) View.VISIBLE else View.GONE

        introError.text = host.stoppedReason.orEmpty()
        introError.visibility = if (host.stoppedReason.isNullOrBlank()) View.GONE else View.VISIBLE

        bindSharing(force)
        bindPairing(force)
        bindViewers(force)
        bindPermissions(force)
    }

    private fun bindSharing(force: Boolean) {
        val key = listOf(host.code, host.server, dark)
        if (!force && key == lastSharingKey) return
        lastSharingKey = key

        val ctx = context
        sharingCodeTv.text = host.code?.let { Code.format(it) } ?: "––– –––"
        sharingCodeTv.setTextColor(
            if (host.server == ServerState.Connected) scheme.textPrimary else QingwanPalette.withAlpha(scheme.textPrimary, 0.45f),
        )
        sharingDot.setState(
            NativeUi.serverColor(scheme, host.server),
            host.server == ServerState.Connected || host.server == ServerState.Connecting,
        )
        sharingStatusTv.text = if (host.server == ServerState.Connected) ctx.getString(R.string.share_ready) else Messages.server(ctx, host.server)
        NativeUi.styleButton(sharingCopyBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = host.code != null)
        NativeUi.styleButton(sharingShareBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = host.code != null)
        NativeUi.styleButton(newCodeBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = host.server == ServerState.Connected)
    }

    private fun bindPairing(force: Boolean) {
        val key = listOf(pairing, dark)
        if (!force && key == lastPairingKey) return
        lastPairingKey = key

        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val p = pairing
        val locked = p?.locked == true

        pairingCodeTv.text = p?.code?.let { Pairing.formatDisplay(it) } ?: "–––– ––––"
        pairingCodeTv.setTextColor(
            if (locked || p?.code == null) QingwanPalette.withAlpha(scheme.textPrimary, 0.45f) else scheme.textPrimary,
        )
        NativeUi.styleButton(pairingCopyBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = p?.code != null && !locked)
        NativeUi.styleButton(newPairBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = p?.code != null)

        pairingDescTv.text = ctx.getString(if (locked) R.string.share_pairing_locked else R.string.share_pairing_desc)
        pairingDescTv.setTextColor(if (locked) scheme.danger else scheme.textSecondary)

        val policies = RefreshPolicy.entries
        val curIdx = policies.indexOf(p?.refreshPolicy ?: RefreshPolicy.AFTER_SESSION).coerceAtLeast(0)
        if (policyRail.selected() != curIdx) policyRail.select(curIdx, true)

        val paired = p?.paired.orEmpty()
        forgetPairedBtn.visibility = if (paired.isNotEmpty()) View.VISIBLE else View.GONE
        if (paired.isNotEmpty()) {
            NativeUi.setButtonLabel(forgetPairedBtn, ctx.resources.getQuantityString(R.plurals.share_forget_paired, paired.size, paired.size))
        }

        pairedListSlot.removeAllViews()
        if (paired.isNotEmpty()) {
            pairedListSlot.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f).coerceAtLeast(1)).apply {
                    topMargin = dp(12f)
                    bottomMargin = dp(8f)
                }
            })
            pairedListSlot.addView(NativeUi.makeText(ctx, ctx.getString(R.string.share_paired_devices), 12f, scheme.textSecondary, bold = true))
            for (dev in paired) {
                pairedListSlot.addView(makePairedDeviceRow(dp, dev))
            }
        }
    }

    private fun bindViewers(force: Boolean) {
        val key = listOf(host.viewers, dark)
        if (!force && key == lastViewersKey) return
        lastViewersKey = key

        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        viewersSlot.removeAllViews()
        if (host.viewers.isEmpty()) {
            val tv = NativeUi.makeText(ctx, ctx.getString(R.string.share_no_viewers), 14f, scheme.textSecondary)
            tv.setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
            viewersSlot.addView(tv)
            return
        }

        host.viewers.forEachIndexed { idx, v ->
            if (idx > 0) viewersSlot.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
            val vCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8f), 0, dp(8f))
            }
            val top = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dot = NativeUi.StatusDotView(ctx).apply {
                setState(if (v.permissions.control) scheme.good else scheme.warn, false)
            }
            top.addView(dot, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { marginEnd = dp(10f) })
            val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            info.addView(NativeUi.makeText(ctx, v.name.ifBlank { ctx.getString(R.string.unknown_device) }, 15f, scheme.textPrimary, bold = true))
            info.addView(NativeUi.makeText(ctx, "${v.ip} · " + ctx.getString(R.string.session_safety, v.safety), 12f, scheme.textSecondary))
            top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val badgeText = ctx.getString(
                when {
                    v.upgradeRequested -> R.string.share_upgrade_requested
                    v.permissions.control -> R.string.share_badge_control
                    else -> R.string.share_badge_watch
                },
            )
            val badgeColor = if (v.permissions.control) scheme.good else scheme.warn
            top.addView(NativeUi.makeBadge(ctx, badgeText, QingwanPalette.withAlpha(badgeColor, 0.16f), badgeColor))
            vCol.addView(top)

            vCol.addView(makePermissionToggles(dp, v.permissions) { next ->
                HostService.grantSessionPermissions(v.id, next)
            })
            if (v.upgradeRequested) {
                val allowBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.share_allow_control), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
                    HostService.grantSessionPermissions(v.id, v.permissions.copy(control = true, watch = true))
                }
                vCol.addView(allowBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8f)
                })
            } else if (v.permissions.control) {
                val downBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.share_downgrade_watch), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                    HostService.downgradeSessionWatch(v.id)
                }
                vCol.addView(downBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8f)
                })
            }
            viewersSlot.addView(vCol)
        }
        viewersSlot.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
        val kickBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.share_kick_all), scheme, theme, NativeUi.ButtonStyle.DANGER) {
            NativeUi.showConfirmSheet(
                rootHost,
                dark,
                ctx.getString(R.string.share_kick_all),
                ctx.getString(R.string.share_kick_text),
                ctx.getString(R.string.disconnect),
                destructive = true,
            ) { HostService.kickAll() }
        }
        viewersSlot.addView(kickBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10f)
        })
    }

    private fun bindPermissions(force: Boolean) {
        val key = listOf(a11yGranted, audioGranted, notifGranted, batteryGranted, host.audioProblem, host.running, dark)
        if (!force && key == lastPermsKey) return
        lastPermsKey = key

        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        permsSlot.removeAllViews()

        fun addPermRow(title: String, desc: String, granted: Boolean, actionLabel: String, problem: String? = null, onAction: () -> Unit) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(NativeUi.OPTION_START_DP), dp(10f), dp(NativeUi.OPTION_START_DP), dp(10f))
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(10f), 0)
            }
            textCol.addView(NativeUi.makeText(ctx, title, NativeUi.OPTION_TITLE_SP, scheme.textPrimary))
            textCol.addView(NativeUi.makeText(ctx, desc, 12f, scheme.textSecondary))
            if (!problem.isNullOrBlank()) {
                textCol.addView(NativeUi.makeText(ctx, problem, 12f, scheme.warn))
            }
            row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (granted) {
                row.addView(NativeUi.makeBadge(ctx, ctx.getString(R.string.granted), QingwanPalette.withAlpha(scheme.good, 0.16f), scheme.good))
            } else {
                row.addView(NativeUi.makeButton(ctx, actionLabel, scheme, theme, NativeUi.ButtonStyle.SECONDARY) { onAction() })
            }
            permsSlot.addView(row)
        }

        addPermRow(
            ctx.getString(R.string.perm_control),
            ctx.getString(R.string.perm_control_desc),
            a11yGranted,
            ctx.getString(R.string.turn_on),
        ) { showAccessibilityGuide() }

        if (Build.VERSION.SDK_INT >= 29) {
            permsSlot.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = NativeUi.OPTION_START_DP))
            addPermRow(
                ctx.getString(R.string.perm_audio),
                ctx.getString(R.string.perm_audio_desc),
                audioGranted,
                ctx.getString(R.string.allow),
                problem = host.audioProblem.takeIf { host.running },
            ) { onRequestRuntimePerms(arrayOf(Manifest.permission.RECORD_AUDIO)) }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            permsSlot.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = NativeUi.OPTION_START_DP))
            addPermRow(
                ctx.getString(R.string.perm_notifications),
                ctx.getString(R.string.perm_notifications_desc),
                notifGranted,
                ctx.getString(R.string.allow),
            ) { onRequestRuntimePerms(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
        }
        permsSlot.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = NativeUi.OPTION_START_DP))
        addPermRow(
            ctx.getString(R.string.perm_battery),
            ctx.getString(R.string.perm_battery_desc),
            batteryGranted,
            ctx.getString(R.string.allow),
        ) { requestIgnoreBattery(ctx) }
    }

    private fun makePairedDeviceRow(dp: (Float) -> Int, dev: PairedDevice): LinearLayout {
        val ctx = context
        val block = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8f), 0, dp(4f))
        }
        val title = dev.note.ifBlank { dev.name.ifBlank { ctx.getString(R.string.unknown_device) } }
        val time = if (dev.lastConnected > 0) Messages.ago(ctx, dev.lastConnected) else Messages.ago(ctx, dev.since)
        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val info = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        info.addView(NativeUi.makeText(ctx, title, 14f, scheme.textPrimary, bold = true))
        info.addView(NativeUi.makeText(ctx, listOf(dev.key.take(8), time).filter { it.isNotBlank() }.joinToString(" · "), 12f, scheme.textSecondary))
        topRow.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(NativeUi.makeButton(ctx, ctx.getString(R.string.share_revoke_device), scheme, theme, NativeUi.ButtonStyle.DANGER) {
            NativeUi.showConfirmSheet(
                rootHost,
                dark,
                ctx.getString(R.string.share_revoke_device_title),
                ctx.getString(R.string.share_revoke_device_text, title),
                ctx.getString(R.string.share_revoke_device),
                destructive = true,
            ) { app.revokePaired(dev.key) }
        })
        block.addView(topRow)
        block.addView(makePermissionToggles(dp, dev.permissions) { next -> app.updatePairedPermissions(dev.key, next) })
        return block
    }

    private fun makePermissionToggles(
        dp: (Float) -> Int,
        perms: SessionPermissions,
        onChange: (SessionPermissions) -> Unit,
    ): LinearLayout {
        val ctx = context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8f), 0, 0)
        }
        fun chip(label: String, active: Boolean, onTap: () -> Unit): TextView =
            NativeUi.makeBadge(
                ctx,
                label,
                if (active) QingwanPalette.withAlpha(scheme.accent, 0.20f) else scheme.surfaceTrack,
                if (active) scheme.accent else scheme.textSecondary,
            ).apply {
                setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                isClickable = true
                isFocusable = true
                setOnClickListener { onTap() }
            }
        row.addView(chip(ctx.getString(R.string.share_perm_control), perms.control) {
            onChange(perms.copy(control = !perms.control, watch = true))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) })
        row.addView(chip(ctx.getString(R.string.share_perm_clipboard), perms.clipboard) {
            onChange(perms.copy(clipboard = !perms.clipboard))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) })
        row.addView(chip(ctx.getString(R.string.share_perm_files), perms.files) {
            onChange(perms.copy(files = !perms.files))
        })
        return row
    }

    private fun showAccessibilityGuide() {
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }
        val sheet = FormSheet(rootHost, theme, ctx.getString(R.string.a11y_guide_title), scheme.surface, scheme.textPrimary, scheme.accent)
        sheet.fitContent(true)
        val content = sheet.content()
        content.addView(NativeUi.makeText(ctx, ctx.getString(R.string.a11y_guide_steps), 14f, scheme.textPrimary))
        if (Build.VERSION.SDK_INT >= 33) {
            val rest = NativeUi.makeText(ctx, ctx.getString(R.string.a11y_guide_restricted), 12f, scheme.textSecondary)
            rest.setPadding(0, dp(10f), 0, 0)
            content.addView(rest)
        }
        val btns = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(20f), 0, 0)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            btns.addView(
                NativeUi.makeButton(ctx, ctx.getString(R.string.app_info), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                    sheet.dismiss()
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) },
            )
        } else {
            btns.addView(
                NativeUi.makeButton(ctx, ctx.getString(R.string.cancel), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
                    sheet.dismiss()
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) },
            )
        }
        btns.addView(
            NativeUi.makeButton(ctx, ctx.getString(R.string.open_settings), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
                sheet.dismiss()
                runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        content.addView(btns)
        sheet.show()
    }

    private fun cardMargins(dp: (Float) -> Int, top: Float, bottom: Float) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(16f), dp(top), dp(16f), dp(bottom))
        }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBattery(ctx: Context) {
        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
        runCatching { ctx.startActivity(i) }.onFailure {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }
}
