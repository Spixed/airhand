package app.airhand.android.ui.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ScreenShare
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.core.Code
import app.airhand.android.core.Invite
import app.airhand.android.core.Pairing
import app.airhand.android.core.RefreshPolicy
import app.airhand.android.core.ServerState
import app.airhand.android.core.SessionPermissions
import app.airhand.android.data.PairedDevice
import app.airhand.android.host.HostService
import app.airhand.android.host.HostState
import app.airhand.android.host.InputService
import app.airhand.android.ui.AnimatedCopyIcon
import app.airhand.android.ui.ConfirmDialog
import app.airhand.android.ui.Messages
import app.airhand.android.ui.SectionTitle
import app.airhand.android.ui.SpinningRefreshIcon
import app.airhand.android.ui.StatusDot
import app.airhand.android.ui.TopStatusFade
import app.airhand.android.ui.components.AirhandBottomSheet
import app.airhand.android.ui.components.AirhandButton
import app.airhand.android.ui.components.AirhandButtonVariant
import app.airhand.android.ui.components.AirhandCard
import app.airhand.android.ui.components.AirhandChoiceChip
import app.airhand.android.ui.components.AirhandDivider
import app.airhand.android.ui.components.AirhandSectionCard
import app.airhand.android.ui.components.AirhandSwitch
import app.airhand.android.ui.rememberTopBarInset
import app.airhand.android.ui.serverColor
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.CodeStyle
import app.airhand.android.ui.theme.airhandPressable
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "共享本机"页：让别人看 / 操作这台手机。
 *
 * 没开始时：说明 + 一个大按钮"开始共享"（系统会弹出录屏确认）。
 * 共享中：大字显示控制码（复制 / 分享），配对码（第一次连接本机的设备要输入；可以换一个、忘掉配对过的），
 * 谁在看（可以全部断开），更换控制码，停止共享。
 * 下面始终是需要的权限，每一项说明用途、状态和"去开启"。
 */
@Composable
fun ShareTab(modifier: Modifier, snackbar: SnackbarHostState) {
    val app = AirhandApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by HostState.flow.collectAsState()
    var confirmStop by remember { mutableStateOf(false) }
    var confirmNewCode by remember { mutableStateOf(false) }
    var confirmKick by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    var revokeTarget by remember { mutableStateOf<PairedDevice?>(null) }
    val pairing by app.pairing.flow.collectAsState()
    val settings by app.settings.flow.collectAsState()
    var showA11yGuide by remember { mutableStateOf(false) }
    val perms = rememberPermissions()
    val reduced = rememberReducedMotion()

    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            HostService.start(ctx, r.resultCode, data)
        } else {
            scope.launch { snackbar.showSnackbar(ctx.getString(R.string.share_cancelled)) }
        }
    }
    fun askProjection() {
        val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection.launch(mpm.createScreenCaptureIntent())
    }
    // 先要通知和录音（声音共享）权限，不管给不给都接着请求录屏
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        perms.refresh()
        askProjection()
    }
    fun start() {
        HostState.update { it.copy(stoppedReason = null) }
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= 33 && !perms.notifications) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Build.VERSION.SDK_INT >= 29 && !perms.audio) add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) runtime.launch(needed.toTypedArray()) else askProjection()
    }

    val allowRemoteAssistCard: @Composable () -> Unit = {
        AirhandCard(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.allow_remote_assist), style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(R.string.allow_remote_assist_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                AirhandSwitch(
                    checked = settings.allowRemoteAssist,
                    onCheckedChange = { app.setAllowRemoteAssist(it) },
                )
            }
        }
    }

    val introCard: @Composable () -> Unit = {
        AirhandCard(
            modifier = Modifier.padding(horizontal = 16.dp),
            contentPadding = PaddingValues(24.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.ScreenShare, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.share_intro_title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.share_intro_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                st.stoppedReason?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(20.dp))
                AirhandButton(
                    text = stringResource(R.string.share_start),
                    variant = AirhandButtonVariant.Primary,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { start() },
                )
            }
        }
    }

    val sharingControls: @Composable () -> Unit = {
        SharingCard(
            code = st.code,
            server = st.server,
            onCopy = {
                st.code?.let { app.clipboard.write(Code.format(it)) }
            },
            onShare = {
                st.code?.let { c ->
                    val p = pairing?.takeIf { !it.locked }?.code
                    val text = Invite.formatShare(Code.format(c), p)
                    ctx.startActivity(
                        Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null),
                    )
                }
            },
        )

        PairingCard(
            code = pairing?.code,
            locked = pairing?.locked == true,
            refreshPolicy = pairing?.refreshPolicy ?: RefreshPolicy.AFTER_SESSION,
            paired = pairing?.paired ?: emptyList(),
            onCopy = {
                pairing?.code?.let { app.clipboard.write(Pairing.formatDisplay(it)) }
            },
            onNewCode = { HostService.newPairingCode() },
            onRefreshPolicyChange = { policy -> app.setRefreshPolicy(policy) },
            onUpdatePermissions = { key, next -> app.updatePairedPermissions(key, next) },
            onRevokeDevice = { d -> revokeTarget = d },
            onForget = { confirmForget = true },
        )

        Spacer(Modifier.height(16.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AirhandButton(
                text = stringResource(R.string.share_new_code_button),
                variant = AirhandButtonVariant.Secondary,
                leadingIcon = Icons.Outlined.Refresh,
                enabled = st.server == ServerState.Connected,
                modifier = Modifier.weight(1f),
                onClick = { confirmNewCode = true },
            )
            AirhandButton(
                text = stringResource(R.string.share_stop),
                variant = AirhandButtonVariant.Danger,
                modifier = Modifier.weight(1f),
                onClick = { if (st.viewers.isEmpty()) HostService.stop(ctx) else confirmStop = true },
            )
        }
    }

    val viewersSection: @Composable () -> Unit = {
        SectionTitle(stringResource(R.string.share_viewers))
        AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
            if (st.viewers.isEmpty()) {
                Text(
                    stringResource(R.string.share_no_viewers),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(20.dp),
                )
            } else {
                Column(Modifier.padding(vertical = 8.dp)) {
                    st.viewers.forEachIndexed { idx, v ->
                        if (idx > 0) AirhandDivider(Modifier.padding(vertical = 4.dp), startIndent = 16.dp)
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(
                                    color = if (v.permissions.control) Brand.emerald else Brand.warn,
                                    pulsing = false,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(v.name.ifBlank { stringResource(R.string.unknown_device) }, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        "${v.ip} · " + stringResource(R.string.session_safety, v.safety),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    stringResource(
                                        when {
                                            v.upgradeRequested -> R.string.share_upgrade_requested
                                            v.permissions.control -> R.string.share_badge_control
                                            else -> R.string.share_badge_watch
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (v.permissions.control) Brand.emerald else Brand.warn,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            PermissionChips(
                                perms = v.permissions,
                                onChange = { next -> HostService.grantSessionPermissions(v.id, next) },
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (v.upgradeRequested) {
                                    TextButton(onClick = {
                                        HostService.grantSessionPermissions(v.id, v.permissions.copy(control = true, watch = true))
                                    }) {
                                        Text(stringResource(R.string.share_allow_control))
                                    }
                                } else if (v.permissions.control) {
                                    TextButton(onClick = { HostService.downgradeSessionWatch(v.id) }) {
                                        Text(stringResource(R.string.share_downgrade_watch), color = Brand.warn)
                                    }
                                }
                            }
                        }
                    }
                    AirhandDivider(Modifier.padding(vertical = 4.dp), startIndent = 16.dp)
                    TextButton(onClick = { confirmKick = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(stringResource(R.string.share_kick_all), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    val permissionsSection: @Composable () -> Unit = {
        SectionTitle(stringResource(R.string.permissions))
        AirhandSectionCard(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.padding(vertical = 4.dp)) {
                PermissionRow(
                    icon = Icons.Outlined.TouchApp,
                    title = stringResource(R.string.perm_control),
                    desc = stringResource(R.string.perm_control_desc),
                    granted = perms.accessibility,
                    action = stringResource(R.string.turn_on),
                    onAction = { showA11yGuide = true },
                )
                if (Build.VERSION.SDK_INT >= 29) {
                    AirhandDivider(startIndent = 56.dp)
                    PermissionRow(
                        icon = Icons.AutoMirrored.Outlined.VolumeUp,
                        title = stringResource(R.string.perm_audio),
                        desc = stringResource(R.string.perm_audio_desc),
                        granted = perms.audio,
                        action = stringResource(R.string.allow),
                        onAction = { runtime.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) },
                        problem = st.audioProblem.takeIf { st.running },
                    )
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    AirhandDivider(startIndent = 56.dp)
                    PermissionRow(
                        icon = Icons.Outlined.Notifications,
                        title = stringResource(R.string.perm_notifications),
                        desc = stringResource(R.string.perm_notifications_desc),
                        granted = perms.notifications,
                        action = stringResource(R.string.allow),
                        onAction = { runtime.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) },
                    )
                }
                AirhandDivider(startIndent = 56.dp)
                PermissionRow(
                    icon = Icons.Outlined.BatteryAlert,
                    title = stringResource(R.string.perm_battery),
                    desc = stringResource(R.string.perm_battery_desc),
                    granted = perms.battery,
                    action = stringResource(R.string.allow),
                    onAction = { requestIgnoreBattery(ctx) },
                )
            }
        }
    }

    val topInset = rememberTopBarInset()

    BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
        val isWide = maxWidth >= 600.dp
        if (isWide) {
            Column(
                Modifier
                    .widthIn(max = 1040.dp)
                    .fillMaxSize()
                    .padding(top = topInset),
            ) {
                Text(
                    stringResource(R.string.share_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 12.dp),
                )
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 24.dp),
                    ) {
                        allowRemoteAssistCard()
                        AnimatedContent(
                            targetState = st.running,
                            transitionSpec = {
                                ContentTransform(
                                    targetContentEnter = fadeIn(tween(if (reduced) 90 else 200)),
                                    initialContentExit = fadeOut(tween(if (reduced) 90 else 140)),
                                    sizeTransform = SizeTransform(clip = false) { _, _ -> AirhandMotion.morph(reduced) },
                                )
                            },
                            label = "shareRunningWideTransition",
                        ) { running ->
                            Column(Modifier.fillMaxWidth()) {
                                if (!running) introCard() else sharingControls()
                            }
                        }
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 24.dp),
                    ) {
                        if (st.running) viewersSection()
                        permissionsSection()
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxSize()) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(top = topInset, bottom = 24.dp),
                ) {
                    Text(
                        stringResource(R.string.share_title),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 12.dp),
                    )
                    allowRemoteAssistCard()
                    AnimatedContent(
                        targetState = st.running,
                        transitionSpec = {
                            ContentTransform(
                                targetContentEnter = fadeIn(tween(if (reduced) 90 else 200)),
                                initialContentExit = fadeOut(tween(if (reduced) 90 else 140)),
                                sizeTransform = SizeTransform(clip = false) { _, _ -> AirhandMotion.morph(reduced) },
                            )
                        },
                        label = "shareRunningTransition",
                    ) { running ->
                        Column(Modifier.fillMaxWidth()) {
                            if (!running) {
                                introCard()
                            } else {
                                sharingControls()
                                viewersSection()
                            }
                        }
                    }
                    permissionsSection()
                }
                TopStatusFade(topInset)
            }
        }
    }

    if (confirmStop) {
        ConfirmDialog(
            title = stringResource(R.string.share_stop_title),
            text = pluralStringResource(R.plurals.share_stop_text, st.viewers.size, st.viewers.size),
            confirm = stringResource(R.string.share_stop),
            destructive = true,
            onDismiss = { confirmStop = false },
            onConfirm = {
                confirmStop = false
                HostService.stop(ctx)
            },
        )
    }
    if (confirmNewCode) {
        ConfirmDialog(
            title = stringResource(R.string.share_new_code_title),
            text = stringResource(R.string.share_new_code_text),
            confirm = stringResource(R.string.share_new_code),
            onDismiss = { confirmNewCode = false },
            onConfirm = {
                confirmNewCode = false
                HostService.newCode()
            },
        )
    }
    if (confirmKick) {
        ConfirmDialog(
            title = stringResource(R.string.share_kick_all),
            text = stringResource(R.string.share_kick_text),
            confirm = stringResource(R.string.disconnect),
            destructive = true,
            onDismiss = { confirmKick = false },
            onConfirm = {
                confirmKick = false
                HostService.kickAll()
            },
        )
    }
    if (confirmForget) {
        ConfirmDialog(
            title = stringResource(R.string.share_forget_paired_title),
            text = stringResource(R.string.share_forget_paired_text),
            confirm = stringResource(R.string.forget),
            destructive = true,
            onDismiss = { confirmForget = false },
            onConfirm = {
                confirmForget = false
                app.forgetPaired()
            },
        )
    }
    revokeTarget?.let { dev ->
        val label = dev.note.ifBlank { dev.name.ifBlank { dev.key.take(8) } }
        ConfirmDialog(
            title = stringResource(R.string.share_revoke_device_title),
            text = stringResource(R.string.share_revoke_device_text, label),
            confirm = stringResource(R.string.share_revoke_device),
            destructive = true,
            onDismiss = { revokeTarget = null },
            onConfirm = {
                revokeTarget = null
                app.revokePaired(dev.key)
            },
        )
    }
    if (showA11yGuide) {
        AccessibilityGuide(onDismiss = { showA11yGuide = false })
    }
}

/**
 * 配对码：第一次连接本机的设备除了控制码还要输入它（配对之后记住那台设备，以后只要控制码）。
 * 有人多次输错时配对暂停，换一个配对码才恢复（规则在 Rust 的 airhand_link::host::pairing）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionChips(perms: SessionPermissions, onChange: (SessionPermissions) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AirhandChoiceChip(
            label = stringResource(R.string.share_perm_control),
            selected = perms.control,
            onClick = { onChange(perms.copy(control = !perms.control, watch = true)) },
        )
        AirhandChoiceChip(
            label = stringResource(R.string.share_perm_clipboard),
            selected = perms.clipboard,
            onClick = { onChange(perms.copy(clipboard = !perms.clipboard)) },
        )
        AirhandChoiceChip(
            label = stringResource(R.string.share_perm_files),
            selected = perms.files,
            onClick = { onChange(perms.copy(files = !perms.files)) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PairingCard(
    code: String?,
    locked: Boolean,
    refreshPolicy: RefreshPolicy,
    paired: List<PairedDevice>,
    onCopy: () -> Unit,
    onNewCode: () -> Unit,
    onRefreshPolicyChange: (RefreshPolicy) -> Unit,
    onUpdatePermissions: (String, SessionPermissions) -> Unit,
    onRevokeDevice: (PairedDevice) -> Unit,
    onForget: () -> Unit,
) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    var refreshSpinCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    AirhandCard(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.share_pairing), style = MaterialTheme.typography.labelLarge)
                Text(
                    code?.let { Pairing.formatDisplay(it) } ?: "–––– ––––",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (locked || code == null) 0.45f else 1f),
                )
            }
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .airhandPressable(enabled = code != null && !locked, pressedScale = 0.92f) {
                        copied = true
                        onCopy()
                    },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedCopyIcon(
                    copied = copied,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (code != null && !locked) 1f else 0.38f),
                    contentDescription = stringResource(R.string.copy),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        if (locked) {
            Text(stringResource(R.string.share_pairing_locked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        } else {
            Text(
                stringResource(R.string.share_pairing_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.share_refresh_policy), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RefreshPolicy.entries.forEach { policy ->
                val labelId = when (policy) {
                    RefreshPolicy.AFTER_SESSION -> R.string.refresh_after_session
                    RefreshPolicy.HOURLY -> R.string.refresh_hourly
                    RefreshPolicy.DAILY -> R.string.refresh_daily
                }
                AirhandChoiceChip(
                    label = stringResource(labelId),
                    selected = refreshPolicy == policy,
                    onClick = { onRefreshPolicyChange(policy) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .alpha(if (code != null) 1f else 0.45f)
                    .airhandPressable(enabled = code != null, pressedScale = 0.96f) {
                        refreshSpinCount++
                        onNewCode()
                    }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpinningRefreshIcon(
                    spinTrigger = refreshSpinCount,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.share_pairing_new),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.weight(1f))
            if (paired.isNotEmpty()) {
                TextButton(onClick = onForget) {
                    Text(pluralStringResource(R.plurals.share_forget_paired, paired.size, paired.size), color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (paired.isNotEmpty()) {
            AirhandDivider(Modifier.padding(vertical = 4.dp), startIndent = 0.dp)
            Text(
                stringResource(R.string.share_paired_devices),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
            )
            paired.forEach { dev ->
                val title = dev.note.ifBlank { dev.name.ifBlank { stringResource(R.string.unknown_device) } }
                val time = if (dev.lastConnected > 0) Messages.ago(ctx, dev.lastConnected) else Messages.ago(ctx, dev.since)
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                listOf(dev.key.take(8), time).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { onRevokeDevice(dev) }) {
                            Text(stringResource(R.string.share_revoke_device), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    PermissionChips(
                        perms = dev.permissions,
                        onChange = { next -> onUpdatePermissions(dev.key, next) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SharingCard(code: String?, server: ServerState, onCopy: () -> Unit, onShare: () -> Unit) {
    val ctx = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    AirhandCard(
        modifier = Modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(24.dp),
        containerColor = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(R.string.share_your_code),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                code?.let { Code.format(it) } ?: "––– –––",
                style = CodeStyle,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = if (server == ServerState.Connected) 1f else 0.45f),
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(
                    color = serverColor(server),
                    pulsing = server == ServerState.Connected || server == ServerState.Connecting,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (server == ServerState.Connected) stringResource(R.string.share_ready) else Messages.server(ctx, server),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AirhandButton(
                    text = stringResource(if (copied) R.string.copied else R.string.copy),
                    alternateText = stringResource(if (copied) R.string.copy else R.string.copied),
                    variant = AirhandButtonVariant.Secondary,
                    leadingContent = { fg ->
                        AnimatedCopyIcon(
                            copied = copied,
                            tint = fg,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    enabled = code != null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        copied = true
                        onCopy()
                    },
                )
                AirhandButton(
                    text = stringResource(R.string.share),
                    variant = AirhandButtonVariant.Secondary,
                    leadingIcon = Icons.Outlined.Share,
                    enabled = code != null,
                    modifier = Modifier.weight(1f),
                    onClick = onShare,
                )
            }
        }
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    desc: String,
    granted: Boolean,
    action: String,
    onAction: () -> Unit,
    problem: String? = null,
) {
    Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Brand.warn) }
        }
        Spacer(Modifier.width(8.dp))
        if (granted) {
            Icon(Icons.Outlined.CheckCircle, stringResource(R.string.granted), tint = Brand.emerald, modifier = Modifier.padding(12.dp))
        } else {
            AirhandButton(
                text = action,
                variant = AirhandButtonVariant.Secondary,
                onClick = onAction,
            )
        }
    }
}

/** 开启无障碍服务的引导（包括 Android 13 起侧载应用要先"允许受限制的设置"） */
@Composable
private fun AccessibilityGuide(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AirhandBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.a11y_guide_title),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Text(stringResource(R.string.a11y_guide_steps), style = MaterialTheme.typography.bodyMedium)
            if (Build.VERSION.SDK_INT >= 33) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.a11y_guide_restricted),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (Build.VERSION.SDK_INT >= 33) {
                    AirhandButton(
                        text = stringResource(R.string.app_info),
                        variant = AirhandButtonVariant.Secondary,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onDismiss()
                            runCatching {
                                ctx.startActivity(
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    )
                } else {
                    AirhandButton(
                        text = stringResource(R.string.cancel),
                        variant = AirhandButtonVariant.Secondary,
                        modifier = Modifier.weight(1f),
                        onClick = onDismiss,
                    )
                }
                AirhandButton(
                    text = stringResource(R.string.open_settings),
                    variant = AirhandButtonVariant.Primary,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        onDismiss()
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    },
                )
            }
        }
    }
}

/** 各项权限的当前状态（回到前台时刷新） */
class PermissionState(private val ctx: Context) {
    var accessibility by mutableStateOf(false)
    var audio by mutableStateOf(false)
    var notifications by mutableStateOf(false)
    var battery by mutableStateOf(false)
    var version by mutableIntStateOf(0)

    fun refresh() {
        accessibility = InputService.isEnabled(ctx)
        audio = Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.RECORD_AUDIO)
        notifications = Build.VERSION.SDK_INT < 33 || granted(Manifest.permission.POST_NOTIFICATIONS)
        battery = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
        version++
    }

    private fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
}

@Composable
private fun rememberPermissions(): PermissionState {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val state = remember { PermissionState(ctx).apply { refresh() } }
    val a11y by InputService.connected.collectAsState()
    LaunchedEffect(a11y) { state.refresh() }
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) state.refresh() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    return state
}

@SuppressLint("BatteryLife")
private fun requestIgnoreBattery(ctx: Context) {
    val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
    runCatching { ctx.startActivity(i) }.onFailure {
        runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }
}