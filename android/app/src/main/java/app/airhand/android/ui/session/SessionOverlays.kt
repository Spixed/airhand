package app.airhand.android.ui.session

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import app.airhand.android.R
import app.airhand.android.controller.RemoteSession
import app.airhand.android.core.Code
import app.airhand.android.core.DecoderStats
import app.airhand.android.core.EncoderInfo
import app.airhand.android.core.Stats
import app.airhand.android.core.SystemAction
import app.airhand.android.data.StatsMode
import app.airhand.android.ui.Messages
import app.airhand.android.ui.phone.NativeUi
import app.airhand.android.ui.theme.MotionPresets
import app.airhand.android.ui.theme.QingwanPalette
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 紧凑左上角半透明 OSD 状态胶囊（完全穿透触摸，不拦截画布手势）。
 * - 关（OFF）：隐藏
 * - 简（COMPACT）：紧凑单行（如 `14ms · 60fps · 1.2M`）
 * - 详（DETAILED）：收窄 3 行纵排（延迟/帧率/码率、分辨率/编码/路径、解码耗时/丢包率）
 */
internal class StatsHudView(context: Context) : LinearLayout(context) {
    private val scheme = QingwanPalette.Dark
    private val line1 = TextView(context)
    private val line2 = TextView(context)
    private val line3 = TextView(context)

    init {
        orientation = VERTICAL
        gravity = Gravity.START
        isClickable = false
        isFocusable = false
        val hp = NativeUi.dp(context, 7.5f)
        val vp = NativeUi.dp(context, 3.5f)
        setPadding(hp, vp, hp, vp)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 8f)
            setColor(0x590E0F11.toInt())
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), 0x1FFFFFFF.toInt())
        }
        line1.apply {
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            fontFeatureSettings = "tnum"
        }
        val secondaryStyle: TextView.() -> Unit = {
            setTextColor(0x99FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            fontFeatureSettings = "tnum"
            setPadding(0, NativeUi.dp(context, 1f), 0, 0)
        }
        line2.apply(secondaryStyle)
        line3.apply(secondaryStyle)
        addView(line1, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(line2, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(line3, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        visibility = GONE
    }

    fun update(
        mode: StatsMode,
        stats: Stats?,
        encoder: EncoderInfo?,
        decoder: DecoderStats?,
        videoSize: Pair<Int, Int>?,
        allowed: Boolean,
    ) {
        if (!allowed || mode == StatsMode.OFF) {
            visibility = GONE
            return
        }
        val none = "--"
        val rtt = stats?.rttMs?.let { "${it.roundToInt()}ms" } ?: none
        val fps = stats?.let { "%.0ffps".format(Locale.US, it.fps) } ?: none

        val bg = background as GradientDrawable
        if (mode == StatsMode.COMPACT) {
            val bitrateShort = stats?.kbps?.takeIf { it > 0f }?.let {
                if (it >= 1000f) "%.1fM".format(Locale.US, it / 1000f) else "${it.roundToInt()}k"
            } ?: none
            bg.cornerRadius = NativeUi.dpf(context, 999f)
            line1.text = "$rtt · $fps · $bitrateShort"
            line2.visibility = GONE
            line3.visibility = GONE
        } else {
            bg.cornerRadius = NativeUi.dpf(context, 10f)
            val bitrateFull = stats?.kbps?.takeIf { it > 0f }?.let {
                if (it >= 1000f) "%.1fMbps".format(Locale.US, it / 1000f) else "${it.roundToInt()}kbps"
            } ?: none
            val (w, h) = videoSize ?: stats?.takeIf { it.width > 0 }?.let { it.width to it.height } ?: (0 to 0)
            val path = stats?.takeIf { w > 0 }?.let {
                context.getString(if (it.direct) R.string.hud_path_direct else R.string.hud_path_relayed)
            } ?: none
            val res = if (w > 0) "${w}×${h}" else none
            val codec = (decoder?.codec ?: encoder?.codec)?.label ?: none
            val decodeMs = decoder?.decodeMs?.let { "%.1fms".format(Locale.US, it) } ?: none
            val stall = stats?.let { "%.1f%%".format(Locale.US, it.stallPct) } ?: none
            line1.text = "$rtt · $fps · $bitrateFull"
            line2.text = "$res · $codec · $path"
            line3.text = context.getString(R.string.osd_decode_stall, decodeMs, stall)
            line2.visibility = VISIBLE
            line3.visibility = VISIBLE
        }
        visibility = VISIBLE
    }
}

/**
 * 缩放倍率复位胶囊（画面放大时在右上角/顶部显现，无操作 3 秒自动淡出，点击一键复位 1.0x）。
 */
internal class ZoomPillView(context: Context, onReset: () -> Unit) : LinearLayout(context) {
    private var scheme = QingwanPalette.Dark
    private val iconView = View(context)
    private val labelTv = TextView(context)
    private var fadeOutRunnable = Runnable {
        animate().alpha(0f).setDuration(240L).withEndAction {
            if (alpha <= 0.01f) visibility = GONE
        }.start()
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isFocusable = true
        val hp = NativeUi.dp(context, 12f)
        val vp = NativeUi.dp(context, 6f)
        setPadding(hp, vp, hp, vp)
        addView(iconView, LayoutParams(NativeUi.dp(context, 14f), NativeUi.dp(context, 14f)).apply {
            marginEnd = NativeUi.dp(context, 5f)
        })
        labelTv.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
        }
        addView(labelTv)
        applyTheme(true)
        setOnClickListener {
            removeCallbacks(fadeOutRunnable)
            onReset()
            hideNow()
        }
        visibility = GONE
        alpha = 0f
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 999f)
            setColor(QingwanPalette.withAlpha(scheme.surface, 0.94f))
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.accent)
        }
        iconView.background = SessionIcons.get(context, SessionIcons.Glyph.ZOOM_RESET, scheme.accent, 14f)
        labelTv.setTextColor(scheme.textPrimary)
    }

    fun showZoom(zoomed: Boolean, ratio: Float) {
        removeCallbacks(fadeOutRunnable)
        if (!zoomed) {
            hideNow()
            return
        }
        val txt = String.format(Locale.US, "%.1fx", ratio.coerceAtLeast(1.0f))
        labelTv.text = txt
        contentDescription = context.getString(R.string.zoom_reset_hint, txt)
        animate().cancel()
        visibility = VISIBLE
        animate().alpha(1f).setDuration(140L).start()
        postDelayed(fadeOutRunnable, AUTO_HIDE_MS)
    }

    fun hideNow() {
        removeCallbacks(fadeOutRunnable)
        animate().cancel()
        alpha = 0f
        visibility = GONE
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(fadeOutRunnable)
        super.onDetachedFromWindow()
    }

    companion object {
        private const val AUTO_HIDE_MS = 3000L
    }
}

/** 仅观看模式横幅（纯实色胶囊 + 请求控制权按钮）。 */
internal class WatchOnlyPillView(context: Context, onRequestUpgrade: () -> Unit) : LinearLayout(context) {
    private var scheme = QingwanPalette.Dark
    private val iconView = View(context)
    private val labelTv = NativeUi.makeText(context, context.getString(R.string.watch_only_badge), 12f, scheme.textPrimary, bold = true, maxLines = 1)
    private val upgradeBtn = TextView(context).apply {
        text = context.getString(R.string.request_control_upgrade)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(NativeUi.dp(context, 10f), NativeUi.dp(context, 4f), NativeUi.dp(context, 10f), NativeUi.dp(context, 4f))
        setOnClickListener { onRequestUpgrade() }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(NativeUi.dp(context, 12f), NativeUi.dp(context, 5f), NativeUi.dp(context, 6f), NativeUi.dp(context, 5f))
        addView(iconView, LayoutParams(NativeUi.dp(context, 15f), NativeUi.dp(context, 15f)).apply {
            marginEnd = NativeUi.dp(context, 6f)
        })
        addView(labelTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = NativeUi.dp(context, 8f)
        })
        addView(upgradeBtn)
        applyTheme(true)
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 999f)
            setColor(QingwanPalette.withAlpha(scheme.surface, 0.94f))
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        iconView.background = SessionIcons.get(context, SessionIcons.Glyph.TOUCH, scheme.warn, 15f)
        labelTv.setTextColor(scheme.textPrimary)
        upgradeBtn.setTextColor(scheme.onAccent)
        upgradeBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 999f)
            setColor(scheme.accent)
        }
    }
}

/** 顶部警告/通知胶囊（实色卡片 + 琥珀细描边）。 */
internal class NoticePillView(context: Context, text: String, onDismiss: () -> Unit) : LinearLayout(context) {
    private var scheme = QingwanPalette.Dark
    private val warnIcon = View(context)
    private val labelTv = NativeUi.makeText(context, text, 12f, scheme.textPrimary, maxLines = 3)
    private val closeIcon = View(context)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(NativeUi.dp(context, 12f), NativeUi.dp(context, 6f), NativeUi.dp(context, 6f), NativeUi.dp(context, 6f))
        addView(warnIcon, LayoutParams(NativeUi.dp(context, 16f), NativeUi.dp(context, 16f)).apply {
            marginEnd = NativeUi.dp(context, 8f)
        })
        addView(labelTv, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val closeBtn = FrameLayout(context).apply {
            val sz = NativeUi.dp(context, 30f)
            layoutParams = LayoutParams(sz, sz).apply { marginStart = NativeUi.dp(context, 4f) }
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.close)
            addView(closeIcon, FrameLayout.LayoutParams(NativeUi.dp(context, 15f), NativeUi.dp(context, 15f), Gravity.CENTER))
            setOnClickListener { onDismiss() }
        }
        addView(closeBtn)
        applyTheme(true)
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 14f)
            setColor(QingwanPalette.withAlpha(scheme.surface, 0.96f))
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), QingwanPalette.withAlpha(scheme.warn, 0.55f))
        }
        warnIcon.background = SessionIcons.get(context, SessionIcons.Glyph.WARNING, scheme.warn, 16f)
        labelTv.setTextColor(scheme.textPrimary)
        closeIcon.background = SessionIcons.get(context, SessionIcons.Glyph.CLOSE, scheme.textSecondary, 15f)
    }
}

/** 手机端会话状态覆盖层（连接中 / 等待画面 / 重连 / 等待上线 / 已结束）。 */
internal class SessionStatusView(
    context: Context,
    private val onRetry: () -> Unit,
    private val onExit: () -> Unit,
) : FrameLayout(context) {
    private val scheme = QingwanPalette.Dark
    private val theme = MotionPresets.darkComponentTheme
    private val spinner = ProgressBar(context)
    private val iconView = View(context)
    private val titleTv = TextView(context)
    private val detailTv = TextView(context)
    private val retryBtn = NativeUi.makeButton(context, context.getString(R.string.retry), scheme, theme, NativeUi.ButtonStyle.SECONDARY) {
        onRetry()
    }
    private val exitBtn = NativeUi.makeButton(context, context.getString(R.string.disconnect), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
        onExit()
    }
    var covering: Boolean = false
        private set

    init {
        isClickable = false
        isFocusable = false
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val p = NativeUi.dp(context, 28f)
            setPadding(p, p, p, p)
        }
        spinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(scheme.accent)
        col.addView(spinner, LinearLayout.LayoutParams(NativeUi.dp(context, 40f), NativeUi.dp(context, 40f)))
        col.addView(iconView, LinearLayout.LayoutParams(NativeUi.dp(context, 46f), NativeUi.dp(context, 46f)))

        titleTv.apply {
            setTextColor(scheme.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, NativeUi.dp(context, 18f), 0, 0)
        }
        col.addView(titleTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        detailTv.apply {
            setTextColor(scheme.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(0, NativeUi.dp(context, 8f), 0, 0)
        }
        col.addView(detailTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val btnCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, NativeUi.dp(context, 22f), 0, 0)
        }
        btnCol.addView(retryBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = NativeUi.dp(context, 10f)
        })
        btnCol.addView(exitBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(btnCol)

        addView(col, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            val m = NativeUi.dp(context, 24f)
            setMargins(m, m, m, m)
        })
        visibility = GONE
    }

    fun update(session: RemoteSession, phase: RemoteSession.Phase, videoReady: Boolean, hostName: String) {
        val who = hostName.ifBlank { Code.format(session.code) }
        val ctx = context
        val (busy, title, detail, glyph, ended, scrim) = when (phase) {
            RemoteSession.Phase.Connecting -> StatusSpec(true, ctx.getString(R.string.session_connecting, who), null, null, false, true)
            RemoteSession.Phase.Live -> if (!videoReady) StatusSpec(true, ctx.getString(R.string.session_waiting_video), null, null, false, false) else null
            is RemoteSession.Phase.Reconnecting -> StatusSpec(true, ctx.getString(R.string.session_reconnecting), Messages.problem(ctx, phase.reason), null, false, true)
            is RemoteSession.Phase.WaitingHost -> StatusSpec(true, ctx.getString(R.string.session_waiting_host, who), ctx.getString(R.string.session_waiting_host_detail), SessionIcons.Glyph.CLOUD_OFF, false, true)
            is RemoteSession.Phase.Ended -> StatusSpec(false, ctx.getString(R.string.session_ended), Messages.problem(ctx, phase.reason), SessionIcons.Glyph.EXIT, true, true)
            is RemoteSession.Phase.Failed -> StatusSpec(false, ctx.getString(R.string.session_ended), Messages.problem(ctx, phase.reason), SessionIcons.Glyph.EXIT, true, true)
            RemoteSession.Phase.Closed -> null
        } ?: run {
            covering = false
            visibility = GONE
            return
        }

        covering = scrim
        isClickable = scrim
        isFocusable = scrim
        setBackgroundColor(if (scrim) QingwanPalette.withAlpha(scheme.background, 0.86f) else Color.TRANSPARENT)

        spinner.visibility = if (busy && glyph == null) VISIBLE else GONE
        if (glyph != null) {
            iconView.background = SessionIcons.get(ctx, glyph, scheme.textPrimary, 46f)
            iconView.visibility = VISIBLE
        } else {
            iconView.visibility = GONE
        }
        titleTv.text = title
        detailTv.text = detail.orEmpty()
        detailTv.visibility = if (detail.isNullOrBlank()) GONE else VISIBLE

        if (ended) {
            NativeUi.setButtonLabel(exitBtn, ctx.getString(R.string.back))
            retryBtn.visibility = GONE
            exitBtn.visibility = VISIBLE
        } else if (scrim) {
            NativeUi.setButtonLabel(exitBtn, ctx.getString(R.string.disconnect))
            retryBtn.visibility = if (phase is RemoteSession.Phase.WaitingHost) VISIBLE else GONE
            exitBtn.visibility = VISIBLE
        } else {
            retryBtn.visibility = GONE
            exitBtn.visibility = GONE
        }
        visibility = VISIBLE
    }

    private data class StatusSpec(
        val busy: Boolean,
        val title: String,
        val detail: String?,
        val glyph: SessionIcons.Glyph?,
        val ended: Boolean,
        val scrim: Boolean,
    )
}

/** 控制手机时的原生底部 3 键导航栏（返回 / 主页 / 最近任务）。 */
internal class AndroidNavBarView(context: Context, private val onAction: (SystemAction) -> Unit) : LinearLayout(context) {
    private var scheme = QingwanPalette.Dark
    private var currentActions: List<SystemAction> = emptyList()
    private val iconViews = ArrayList<Pair<SessionIcons.Glyph, View>>()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        setBackgroundColor(scheme.background)
        minimumHeight = NativeUi.dp(context, 48f)
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        setBackgroundColor(scheme.background)
        val tint = if (scheme.dark) 0xFFE5E7EB.toInt() else scheme.textPrimary
        for ((glyph, icon) in iconViews) {
            icon.background = SessionIcons.get(context, glyph, tint, 20f)
        }
    }

    fun setActions(actions: List<SystemAction>) {
        if (currentActions == actions && childCount > 0) return
        currentActions = actions
        iconViews.clear()
        removeAllViews()
        val tint = if (scheme.dark) 0xFFE5E7EB.toInt() else scheme.textPrimary
        for (a in actions) {
            val glyph = when (a) {
                SystemAction.BACK -> SessionIcons.Glyph.BACK
                SystemAction.HOME -> SessionIcons.Glyph.HOME
                else -> SessionIcons.Glyph.RECENTS
            }
            val btn = FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                contentDescription = SessionLabels.systemActionLabel(context, a)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = NativeUi.dpf(context, 22f)
                    setColor(Color.TRANSPARENT)
                }
                val icon = View(context).apply {
                    background = SessionIcons.get(context, glyph, tint, 20f)
                }
                iconViews += glyph to icon
                addView(icon, FrameLayout.LayoutParams(NativeUi.dp(context, 20f), NativeUi.dp(context, 20f), Gravity.CENTER))
                setOnClickListener { onAction(a) }
            }
            addView(btn, LayoutParams(0, NativeUi.dp(context, 44f), 1f))
        }
    }
}

/** 首次使用某种操作方式时的纯实色手势说明弹层。 */
internal class GestureTipsOverlay(
    context: Context,
    mode: Gestures.Mode,
    dark: Boolean = true,
    onDone: () -> Unit,
) : FrameLayout(context) {
    private var scheme = QingwanPalette.resolve(dark)
    private var theme = MotionPresets.componentThemeFor(dark)
    private val card = LinearLayout(context)
    private val titleTv: TextView
    private val primaryLabels = ArrayList<TextView>()
    private val secondaryLabels = ArrayList<TextView>()
    private val divider: View
    private val edgeTitleTv: TextView
    private val edgeDescTv: TextView
    private val okBtn: dev.spixed.atelier.LensButton

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener { onDone() }

        card.apply {
            orientation = LinearLayout.VERTICAL
            val padH = NativeUi.dp(context, 22f)
            val padV = NativeUi.dp(context, 20f)
            setPadding(padH, padV, padH, padV)
            isClickable = true
        }
        val titleRes = when (mode) {
            Gestures.Mode.TRACKPAD -> R.string.tips_trackpad
            Gestures.Mode.TOUCH -> R.string.tips_touch
            Gestures.Mode.PASSTHROUGH, Gestures.Mode.MULTITOUCH -> R.string.tips_passthrough
        }
        titleTv = NativeUi.makeText(context, context.getString(titleRes), 16f, scheme.textPrimary, bold = true)
        card.addView(titleTv)
        val listWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, NativeUi.dp(context, 10f), 0, NativeUi.dp(context, 10f))
        }
        SessionLabels.gestureList(mode).forEach { (g, a) ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, NativeUi.dp(context, 5f), 0, NativeUi.dp(context, 5f))
            }
            val pTv = NativeUi.makeText(context, context.getString(g), 13f, scheme.textPrimary, bold = true)
            val sTv = NativeUi.makeText(context, context.getString(a), 13f, scheme.textSecondary)
            primaryLabels += pTv
            secondaryLabels += sTv
            row.addView(
                pTv,
                LinearLayout.LayoutParams(NativeUi.dp(context, 120f), ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            row.addView(
                sTv,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            listWrap.addView(row)
        }
        card.addView(listWrap)
        divider = NativeUi.makeDivider(context, scheme, 0f)
        card.addView(divider.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                NativeUi.dp(context, 1f).coerceAtLeast(1),
            ).apply {
                topMargin = NativeUi.dp(context, 2f)
                bottomMargin = NativeUi.dp(context, 10f)
            }
        })
        edgeTitleTv = NativeUi.makeText(context, context.getString(R.string.drawer_help_edge_title), 13.5f, scheme.textPrimary, bold = true)
        card.addView(edgeTitleTv)
        edgeDescTv = NativeUi.makeText(context, context.getString(R.string.tips_edge_handle), 12f, scheme.textSecondary).apply {
            setPadding(0, NativeUi.dp(context, 4f), 0, NativeUi.dp(context, 14f))
        }
        card.addView(edgeDescTv)
        okBtn = NativeUi.makeButton(context, context.getString(R.string.got_it), scheme, theme, NativeUi.ButtonStyle.PRIMARY) {
            onDone()
        }
        card.addView(okBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.END
        })

        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            val m = NativeUi.dp(context, 24f)
            setMargins(m, m, m, m)
        })
        applyTheme(dark)
    }

    fun applyTheme(dark: Boolean) {
        scheme = QingwanPalette.resolve(dark)
        theme = MotionPresets.componentThemeFor(dark)
        setBackgroundColor(QingwanPalette.withAlpha(0xFF000000.toInt(), if (dark) 0.70f else 0.35f))
        card.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = NativeUi.dpf(context, 16f)
            setColor(scheme.surface)
            setStroke(NativeUi.dp(context, 1f).coerceAtLeast(1), scheme.border)
        }
        titleTv.setTextColor(scheme.textPrimary)
        primaryLabels.forEach { it.setTextColor(scheme.textPrimary) }
        secondaryLabels.forEach { it.setTextColor(scheme.textSecondary) }
        divider.setBackgroundColor(scheme.border)
        edgeTitleTv.setTextColor(scheme.textPrimary)
        edgeDescTv.setTextColor(scheme.textSecondary)
        NativeUi.styleButton(okBtn, NativeUi.ButtonStyle.PRIMARY, scheme, theme)
    }
}
