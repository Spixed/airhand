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
import dev.spixed.motion.ChoiceRail
import dev.spixed.motion.ComponentTheme
import dev.spixed.motion.FormSheet
import dev.spixed.motion.OptionRow
import dev.spixed.motion.Pane

/**
 * 「共享本机」页原生 View（使用 `dev.spixed.motion`）。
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

    private var lastRenderKey: Any? = null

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
        container.setPadding(0, 0, 0, NativeUi.dp(context, 24f))
        scroll.addView(container, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        refreshPermissions()
        render(force = true)
    }

    fun applyTheme(isDark: Boolean) {
        dark = isDark
        scheme = QingwanPalette.resolve(isDark)
        theme = MotionPresets.componentThemeFor(isDark)
        render(force = true)
    }

    fun setTopPadding(topPx: Int) {
        container.setPadding(0, topPx, 0, NativeUi.dp(context, 24f))
    }

    fun updateState(h: HostStatus, p: SavedPairing?, s: AppSettings) {
        host = h
        pairing = p
        settings = s
        render(force = false)
    }

    fun refreshPermissions() {
        val ctx = context
        a11yGranted = InputService.isEnabled(ctx)
        audioGranted = Build.VERSION.SDK_INT < 29 || ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        notifGranted = Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        batteryGranted = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
        render(force = false)
    }

    private fun render(force: Boolean) {
        val key = listOf(host, pairing, settings.allowRemoteAssist, a11yGranted, audioGranted, notifGranted, batteryGranted, dark)
        if (!force && key == lastRenderKey) return
        lastRenderKey = key

        container.removeAllViews()
        val ctx = context
        val dp = { v: Float -> NativeUi.dp(ctx, v) }

        val title = NativeUi.makeText(ctx, ctx.getString(R.string.share_title), 20f, scheme.textPrimary, bold = true)
        title.setPadding(dp(20f), dp(18f), dp(20f), dp(10f))
        container.addView(title)

        // 允许远程协助总开关
        val assistCard = NativeUi.makeCard(ctx, scheme, theme, paddingH = 12f, paddingV = 6f)
        val assistCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val assistRow = NativeUi.makeOptionRow(
            ctx,
            ctx.getString(R.string.allow_remote_assist),
            OptionRow.Kind.SWITCH,
            scheme,
            theme,
            checked = settings.allowRemoteAssist,
            onToggle = { app.setAllowRemoteAssist(it) },
        )
        assistCol.addView(assistRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val assistDesc = NativeUi.makeText(ctx, ctx.getString(R.string.allow_remote_assist_desc), 12f, scheme.textSecondary)
        assistDesc.setPadding(dp(12f), 0, dp(12f), dp(8f))
        assistCol.addView(assistDesc)
        assistCard.addView(assistCol)
        container.addView(assistCard, cardMargins(dp, top = 4f, bottom = 12f))

        if (!host.running) {
            renderIntroCard(dp)
        } else {
            renderSharingCard(dp)
            renderPairingCard(dp)
            renderActionRow(dp)
            renderViewersSection(dp)
        }

        renderPermissionsSection(dp)
    }

    private fun renderIntroCard(dp: (Float) -> Int) {
        val ctx = context
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 22f, paddingV = 24f)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val badge = FrameLayout(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(scheme.accent)
            }
            val iv = View(ctx).apply { background = NativeUi.Icons.shareScreen(ctx, scheme.onAccent, 32f) }
            addView(iv, LayoutParams(dp(32f), dp(32f), Gravity.CENTER))
        }
        col.addView(badge, LinearLayout.LayoutParams(dp(68f), dp(68f)))

        val introTitle = NativeUi.makeText(ctx, ctx.getString(R.string.share_intro_title), 16f, scheme.textPrimary, bold = true)
        introTitle.gravity = Gravity.CENTER
        introTitle.setPadding(0, dp(16f), 0, dp(8f))
        col.addView(introTitle)

        val introBody = NativeUi.makeText(ctx, ctx.getString(R.string.share_intro_body), 14f, scheme.textSecondary)
        introBody.gravity = Gravity.CENTER
        col.addView(introBody)

        host.stoppedReason?.let { reason ->
            val err = NativeUi.makeText(ctx, reason, 13f, scheme.danger)
            err.gravity = Gravity.CENTER
            err.setPadding(0, dp(10f), 0, 0)
            col.addView(err)
        }

        val startBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.share_start), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
            HostState.update { it.copy(stoppedReason = null) }
            val needed = buildList {
                if (Build.VERSION.SDK_INT >= 33 && !notifGranted) add(Manifest.permission.POST_NOTIFICATIONS)
                if (Build.VERSION.SDK_INT >= 29 && !audioGranted) add(Manifest.permission.RECORD_AUDIO)
            }
            onRequestStartShare(needed)
        }
        col.addView(startBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(20f)
        })
        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 8f))
    }

    private fun renderSharingCard(dp: (Float) -> Int) {
        val ctx = context
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 20f, paddingV = 22f, elevated = true)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        col.addView(NativeUi.makeText(ctx, ctx.getString(R.string.share_your_code), 13f, scheme.textSecondary, bold = true))

        val codeTv = NativeUi.makeText(
            ctx,
            host.code?.let { Code.format(it) } ?: "––– –––",
            36f,
            if (host.server == ServerState.Connected) scheme.textPrimary else QingwanPalette.withAlpha(scheme.textPrimary, 0.45f),
            bold = true,
            mono = true,
        )
        codeTv.letterSpacing = 0.08f
        codeTv.setPadding(0, dp(8f), 0, dp(8f))
        col.addView(codeTv)

        val statusRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = NativeUi.StatusDotView(ctx).apply {
            setState(
                NativeUi.serverColor(scheme, host.server),
                host.server == ServerState.Connected || host.server == ServerState.Connecting,
            )
        }
        statusRow.addView(dot, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { marginEnd = dp(8f) })
        val statusMsg = if (host.server == ServerState.Connected) ctx.getString(R.string.share_ready) else Messages.server(ctx, host.server)
        statusRow.addView(NativeUi.makeText(ctx, statusMsg, 12f, scheme.textSecondary))
        col.addView(statusRow)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
        }
        val copyBtn = NativeUi.makeButton(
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
        NativeUi.styleButton(copyBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = host.code != null)

        val shareBtn = NativeUi.makeButton(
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
        NativeUi.styleButton(shareBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = host.code != null)

        btnRow.addView(copyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) })
        btnRow.addView(shareBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(btnRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16f)
        })
        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 10f))
    }

    private fun renderPairingCard(dp: (Float) -> Int) {
        val ctx = context
        val p = pairing
        val locked = p?.locked == true
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 16f, paddingV = 16f)
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }

        val headRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headText = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        headText.addView(NativeUi.makeText(ctx, ctx.getString(R.string.share_pairing), 13f, scheme.textSecondary, bold = true))
        val pairCode = NativeUi.makeText(
            ctx,
            p?.code?.let { Pairing.formatDisplay(it) } ?: "–––– ––––",
            22f,
            if (locked || p?.code == null) QingwanPalette.withAlpha(scheme.textPrimary, 0.45f) else scheme.textPrimary,
            bold = true,
            mono = true,
        )
        headText.addView(pairCode)
        headRow.addView(headText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val copyBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.copy), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
            p?.code?.let {
                app.clipboard.write(Pairing.formatDisplay(it))
                NativeUi.showNotice(rootHost, ctx.getString(R.string.copied), dark, noticeBottomSpace())
            }
        }
        NativeUi.styleButton(copyBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = p?.code != null && !locked)
        headRow.addView(copyBtn)
        col.addView(headRow)

        val desc = if (locked) {
            NativeUi.makeText(ctx, ctx.getString(R.string.share_pairing_locked), 12f, scheme.danger)
        } else {
            NativeUi.makeText(ctx, ctx.getString(R.string.share_pairing_desc), 12f, scheme.textSecondary)
        }
        desc.setPadding(0, dp(6f), 0, dp(10f))
        col.addView(desc)

        col.addView(NativeUi.makeText(ctx, ctx.getString(R.string.share_refresh_policy), 12f, scheme.textSecondary, bold = true))
        val policies = RefreshPolicy.entries
        val policyRail = ChoiceRail(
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
            NativeUi.styleRail(this, scheme, theme)
            setHeightDp(42f)
            val curIdx = policies.indexOf(p?.refreshPolicy ?: RefreshPolicy.AFTER_SESSION).coerceAtLeast(0)
            select(curIdx, false)
            onChange { idx -> app.setRefreshPolicy(policies[idx]) }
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
        val newPairBtn = NativeUi.makeButton(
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
        NativeUi.styleButton(newPairBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = p?.code != null)
        actionRow.addView(newPairBtn)

        val paired = p?.paired.orEmpty()
        if (paired.isNotEmpty()) {
            actionRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            val forgetLabel = ctx.resources.getQuantityString(R.plurals.share_forget_paired, paired.size, paired.size)
            actionRow.addView(NativeUi.makeButton(ctx, forgetLabel, scheme, theme, NativeUi.ButtonStyle.DANGER) {
                NativeUi.showConfirmSheet(
                    rootHost,
                    dark,
                    ctx.getString(R.string.share_forget_paired_title),
                    ctx.getString(R.string.share_forget_paired_text),
                    ctx.getString(R.string.forget),
                    destructive = true,
                ) { app.forgetPaired() }
            })
        }
        col.addView(actionRow)

        if (paired.isNotEmpty()) {
            col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f).coerceAtLeast(1)).apply {
                    topMargin = dp(12f)
                    bottomMargin = dp(8f)
                }
            })
            col.addView(NativeUi.makeText(ctx, ctx.getString(R.string.share_paired_devices), 12f, scheme.textSecondary, bold = true))
            for (dev in paired) {
                col.addView(makePairedDeviceRow(dp, dev))
            }
        }

        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 10f))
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

    private fun renderActionRow(dp: (Float) -> Int) {
        val ctx = context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            setPadding(dp(16f), dp(2f), dp(16f), dp(4f))
        }
        val newCodeBtn = NativeUi.makeButton(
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
        NativeUi.styleButton(newCodeBtn, NativeUi.ButtonStyle.SECONDARY, scheme, theme, enabled = host.server == ServerState.Connected)

        val stopBtn = NativeUi.makeButton(ctx, ctx.getString(R.string.share_stop), scheme, theme, NativeUi.ButtonStyle.DANGER) {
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
        row.addView(stopBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        container.addView(row)
    }

    private fun renderViewersSection(dp: (Float) -> Int) {
        val ctx = context
        container.addView(NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.share_viewers), scheme))
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 14f, paddingV = 12f)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (host.viewers.isEmpty()) {
            val tv = NativeUi.makeText(ctx, ctx.getString(R.string.share_no_viewers), 14f, scheme.textSecondary)
            tv.setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
            col.addView(tv)
        } else {
            host.viewers.forEachIndexed { idx, v ->
                if (idx > 0) col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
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
                col.addView(vCol)
            }
            col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 0f))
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
            col.addView(kickBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10f)
            })
        }
        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 8f))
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

    private fun renderPermissionsSection(dp: (Float) -> Int) {
        val ctx = context
        container.addView(NativeUi.makeSectionHeader(ctx, ctx.getString(R.string.permissions), scheme))
        val card = NativeUi.makeCard(ctx, scheme, theme, paddingH = 12f, paddingV = 6f)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        fun addPermRow(title: String, desc: String, granted: Boolean, actionLabel: String, problem: String? = null, onAction: () -> Unit) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4f), dp(10f), dp(4f), dp(10f))
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(10f), 0)
            }
            textCol.addView(NativeUi.makeText(ctx, title, 15f, scheme.textPrimary, bold = true))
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
            col.addView(row)
        }

        addPermRow(
            ctx.getString(R.string.perm_control),
            ctx.getString(R.string.perm_control_desc),
            a11yGranted,
            ctx.getString(R.string.turn_on),
        ) { showAccessibilityGuide() }

        if (Build.VERSION.SDK_INT >= 29) {
            col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 4f))
            addPermRow(
                ctx.getString(R.string.perm_audio),
                ctx.getString(R.string.perm_audio_desc),
                audioGranted,
                ctx.getString(R.string.allow),
                problem = host.audioProblem.takeIf { host.running },
            ) { onRequestRuntimePerms(arrayOf(Manifest.permission.RECORD_AUDIO)) }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 4f))
            addPermRow(
                ctx.getString(R.string.perm_notifications),
                ctx.getString(R.string.perm_notifications_desc),
                notifGranted,
                ctx.getString(R.string.allow),
            ) { onRequestRuntimePerms(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) }
        }
        col.addView(NativeUi.makeDivider(ctx, scheme, startInsetDp = 4f))
        addPermRow(
            ctx.getString(R.string.perm_battery),
            ctx.getString(R.string.perm_battery_desc),
            batteryGranted,
            ctx.getString(R.string.allow),
        ) { requestIgnoreBattery(ctx) }

        card.addView(col)
        container.addView(card, cardMargins(dp, top = 0f, bottom = 8f))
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
