package app.airhand.android.ui.phone

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DevicesOther
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.airhand.android.AirhandApp
import app.airhand.android.R
import app.airhand.android.controller.RemoteSession
import app.airhand.android.core.Code
import app.airhand.android.core.Invite
import app.airhand.android.core.Pairing
import app.airhand.android.core.Problem
import app.airhand.android.core.ServerState
import app.airhand.android.data.SavedDevice
import app.airhand.android.ui.CodeInput
import app.airhand.android.ui.ConfirmDialog
import app.airhand.android.ui.EditTextDialog
import app.airhand.android.ui.Logo
import app.airhand.android.ui.Messages
import app.airhand.android.ui.OsAvatar
import app.airhand.android.ui.SectionTitle
import app.airhand.android.ui.ServerPill
import app.airhand.android.ui.StatusDot
import app.airhand.android.ui.TopStatusFade
import app.airhand.android.ui.components.AirhandActionSheet
import app.airhand.android.ui.components.AirhandBottomSheet
import app.airhand.android.ui.components.AirhandButton
import app.airhand.android.ui.components.AirhandButtonVariant
import app.airhand.android.ui.components.AirhandCard
import app.airhand.android.ui.components.AirhandSegmentedControl
import app.airhand.android.ui.components.AirhandSheetAction
import app.airhand.android.ui.rememberTopBarInset
import app.airhand.android.ui.serverColor
import app.airhand.android.ui.session.SessionActivity
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.airhandPressable
import kotlinx.coroutines.launch

/**
 * "远程"页：输入控制码连接，或者点一下连接过的设备。
 *
 * 连接的过程留在这一页（按钮 / 设备上转圈），连上了才进入远程画面；连不上就在原地说明原因。
 * 连接过的设备不在线时，在设备上显示"等待上线"，对方一上线就自动连上。
 */
@Composable
fun ConnectTab(modifier: Modifier, snackbar: SnackbarHostState, onOpenSettings: () -> Unit) {
    val app = AirhandApp.instance
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val server by app.controller.server.collectAsState()
    val devices by app.devices.flow.collectAsState()
    val session by app.session.collectAsState()
    val phase = session?.phase?.collectAsState()?.value

    var code by rememberSaveable { mutableStateOf("") }
    var viewOnly by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var errorCode by remember { mutableStateOf<String?>(null) }
    var serverDetails by remember { mutableStateOf(false) }
    var actionDevice by remember { mutableStateOf<SavedDevice?>(null) }
    var renaming by remember { mutableStateOf<SavedDevice?>(null) }
    // 端到端握手要用户决定的失败（要配对码 / 对方的身份变了）：哪个控制码、什么问题
    var askUser by remember { mutableStateOf<Pair<String, Problem>?>(null) }
    var deleting by remember { mutableStateOf<SavedDevice?>(null) }

    // 第一次连接失败：在原地显示原因，会话作废
    LaunchedEffect(session, phase) {
        val s = session ?: return@LaunchedEffect
        if (phase is RemoteSession.Phase.Failed) {
            error = Messages.problem(ctx, phase.reason)
            errorCode = s.code
            if (phase.reason.needsPairing) askUser = s.code to phase.reason
            app.endSession(s)
        }
        // 连上了：这台已经在“我的设备”里，输入框清空
        if (phase is RemoteSession.Phase.Live && Code.parse(code) == s.code) code = ""
    }

    fun connect(c: String, watchOnly: Boolean = viewOnly) {
        val parsed = Code.parse(c)
        if (parsed == null) {
            error = ctx.getString(R.string.problem_invalid_code)
            errorCode = c
            return
        }
        // 已经在连这台了（连点两下、输入法重复提交）
        val cur = app.session.value
        if (cur != null && cur.code == parsed && cur.phase.value !is RemoteSession.Phase.Failed && cur.phase.value !is RemoteSession.Phase.Closed) return
        error = null
        errorCode = null
        app.startSession(parsed, viewOnly = watchOnly)
        focus.clearFocus()
    }

    val busyCode = session?.code.takeIf { phase is RemoteSession.Phase.Connecting }
    val waitingCode = session?.code.takeIf { phase is RemoteSession.Phase.WaitingHost }

    val headerBar: @Composable () -> Unit = {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Logo(32.dp)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            ServerPill(server) { serverDetails = true }
        }
    }

    val connectInputCard: @Composable () -> Unit = {
        val modeControl = stringResource(R.string.connect_mode_control)
        val modeWatch = stringResource(R.string.connect_mode_watch)
        AirhandCard(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            contentPadding = PaddingValues(20.dp),
        ) {
            Text(stringResource(R.string.connect_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.connect_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            CodeInput(
                value = code,
                onValueChange = {
                    code = it
                    if (errorCode != null) {
                        error = null
                        errorCode = null
                    }
                },
                onComplete = { connect(it) },
                enabled = busyCode == null,
                isError = error != null && errorCode == code,
                modifier = Modifier.fillMaxWidth(),
            )
            AnimatedVisibility(error != null && (errorCode == null || errorCode == code || code.isEmpty())) {
                Text(
                    error ?: "",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            AirhandSegmentedControl(
                options = listOf(false, true),
                selected = viewOnly,
                onSelect = { viewOnly = it },
                label = { watch -> if (watch) modeWatch else modeControl },
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AirhandButton(
                    text = stringResource(R.string.connect_paste),
                    variant = AirhandButtonVariant.Secondary,
                    leadingIcon = Icons.Outlined.ContentPaste,
                    enabled = busyCode == null,
                    onClick = {
                        val raw = app.clipboard.read()
                        val invite = Invite.parse(raw)
                        val found = invite?.code ?: Code.find(raw)
                        if (found != null) {
                            code = found
                            if (invite?.pairing != null) {
                                error = null
                                errorCode = null
                                app.startSession(found, viewOnly = viewOnly, pairing = invite.pairing)
                                focus.clearFocus()
                            } else {
                                connect(found)
                            }
                        } else {
                            scope.launch { snackbar.showSnackbar(ctx.getString(R.string.connect_no_code_in_clipboard)) }
                        }
                    },
                )
                val connectingThisCode = busyCode != null && busyCode == Code.parse(code)
                AirhandButton(
                    text = stringResource(R.string.connect),
                    variant = AirhandButtonVariant.Primary,
                    enabled = code.length == 6 && busyCode == null,
                    loading = connectingThisCode,
                    modifier = Modifier.weight(1f),
                    onClick = { connect(code) },
                )
            }
        }
    }

    val activeSession = session?.takeIf { phase is RemoteSession.Phase.Live || phase is RemoteSession.Phase.Reconnecting }
    val showServerProblem = server is ServerState.Disconnected
    val topInset = rememberTopBarInset()

    BoxWithConstraints(modifier) {
        val isWide = maxWidth >= 600.dp
        if (isWide) {
            val leftWidth = (maxWidth * 0.44f).coerceIn(340.dp, 420.dp)
            Column(Modifier.fillMaxSize().padding(top = topInset)) {
                headerBar()
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .width(leftWidth)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 24.dp),
                    ) {
                        connectInputCard()
                        activeSession?.let { s ->
                            ActiveSessionCard(
                                name = s.hostName.collectAsState().value.ifBlank { Code.format(s.code) },
                                os = s.hostOs.collectAsState().value,
                                onOpen = { ctx.startActivity(Intent(ctx, SessionActivity::class.java)) },
                                onDisconnect = { app.endSession(s) },
                            )
                        }
                        if (showServerProblem) {
                            ServerProblemCard(
                                (server as ServerState.Disconnected).let { Messages.problem(ctx, it.reason) },
                                onOpenSettings,
                            )
                        }
                    }
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        item { SectionTitle(stringResource(R.string.my_devices)) }
                        if (devices.isEmpty()) {
                            item { EmptyDevices() }
                        }
                        items(devices, key = { it.code }) { d ->
                            DeviceRow(
                                d = d,
                                modifier = Modifier.animateItem(),
                                connecting = busyCode == d.code,
                                waiting = waitingCode == d.code,
                                error = if (errorCode == d.code && code != d.code) error else null,
                                onClick = {
                                    if (waitingCode == d.code || busyCode == d.code) return@DeviceRow
                                    connect(d.code)
                                },
                                onCancel = { app.endSession() },
                                onMore = { actionDevice = d },
                            )
                        }
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = topInset, bottom = 24.dp),
                ) {
                    item { headerBar() }
                    item { connectInputCard() }
                    activeSession?.let { s ->
                        item {
                            ActiveSessionCard(
                                name = s.hostName.collectAsState().value.ifBlank { Code.format(s.code) },
                                os = s.hostOs.collectAsState().value,
                                onOpen = { ctx.startActivity(Intent(ctx, SessionActivity::class.java)) },
                                onDisconnect = { app.endSession(s) },
                            )
                        }
                    }
                    if (showServerProblem) {
                        item {
                            ServerProblemCard(
                                (server as ServerState.Disconnected).let { Messages.problem(ctx, it.reason) },
                                onOpenSettings,
                            )
                        }
                    }
                    item { SectionTitle(stringResource(R.string.my_devices)) }
                    if (devices.isEmpty()) {
                        item { EmptyDevices() }
                    }
                    items(devices, key = { it.code }) { d ->
                        DeviceRow(
                            d = d,
                            modifier = Modifier.animateItem(),
                            connecting = busyCode == d.code,
                            waiting = waitingCode == d.code,
                            error = if (errorCode == d.code && code != d.code) error else null,
                            onClick = {
                                if (waitingCode == d.code || busyCode == d.code) return@DeviceRow
                                connect(d.code)
                            },
                            onCancel = { app.endSession() },
                            onMore = { actionDevice = d },
                        )
                    }
                }
                TopStatusFade(topInset)
            }
        }
    }

    actionDevice?.let { d ->
        AirhandActionSheet(
            title = d.title().ifBlank { Code.format(d.code) },
            onDismissRequest = { actionDevice = null },
            actions = listOf(
                AirhandSheetAction(
                    label = stringResource(R.string.connect_watch_only),
                    icon = Icons.Outlined.Visibility,
                    onClick = {
                        if (waitingCode != d.code && busyCode != d.code) connect(d.code, watchOnly = true)
                    },
                ),
                AirhandSheetAction(
                    label = stringResource(R.string.device_rename),
                    icon = Icons.Outlined.Edit,
                    onClick = { renaming = d },
                ),
                AirhandSheetAction(
                    label = stringResource(R.string.copy_code),
                    icon = Icons.Outlined.ContentCopy,
                    onClick = {
                        app.clipboard.write(Code.format(d.code))
                        scope.launch { snackbar.showSnackbar(ctx.getString(R.string.copied)) }
                    },
                ),
                AirhandSheetAction(
                    label = stringResource(R.string.delete),
                    icon = Icons.Outlined.DeleteOutline,
                    danger = true,
                    onClick = { deleting = d },
                ),
            ),
        )
    }

    // 对方要配对码、或者对方的身份变了（用户确认是重装了之后重新配对）：输入对方托盘菜单里的配对码再连
    askUser?.let { (c, p) ->
        val hint = stringResource(R.string.pairing_hint)
        EditTextDialog(
            title = stringResource(R.string.pairing_title),
            initial = "",
            label = stringResource(R.string.pairing_label),
            supporting = Messages.problem(ctx, p),
            placeholder = "Ab23 Cd45",
            keyboardType = KeyboardType.Text,
            validate = { if (Pairing.isValid(it)) null else hint },
            onDismiss = { askUser = null },
            onSave = {
                askUser = null
                error = null
                errorCode = null
                app.startSession(c, viewOnly = viewOnly, pairing = Pairing.normalize(it))
            },
        )
    }
    renaming?.let { d ->
        EditTextDialog(
            title = stringResource(R.string.device_rename),
            initial = d.title(),
            placeholder = d.hostName.ifBlank { Code.format(d.code) },
            onDismiss = { renaming = null },
            onSave = {
                app.devices.rename(d.code, it.takeIf { n -> n != d.hostName })
                renaming = null
            },
        )
    }
    deleting?.let { d ->
        ConfirmDialog(
            title = stringResource(R.string.device_delete_title),
            text = stringResource(R.string.device_delete_text, d.title().ifBlank { Code.format(d.code) }),
            confirm = stringResource(R.string.delete),
            destructive = true,
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                val removed = d
                app.devices.delete(d.code)
                scope.launch {
                    val r = snackbar.showSnackbar(ctx.getString(R.string.device_deleted), ctx.getString(R.string.undo), withDismissAction = true)
                    if (r == SnackbarResult.ActionPerformed) app.devices.restore(removed)
                }
            },
        )
    }
    if (serverDetails) {
        AirhandBottomSheet(
            onDismissRequest = { serverDetails = false },
            title = stringResource(R.string.server),
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text(app.settings.value.server, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusDot(color = serverColor(server), pulsing = server is ServerState.Connecting)
                    Text(
                        Messages.server(ctx, server),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AirhandButton(
                        text = stringResource(R.string.open_settings),
                        variant = AirhandButtonVariant.Secondary,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            serverDetails = false
                            onOpenSettings()
                        },
                    )
                    AirhandButton(
                        text = stringResource(R.string.close),
                        variant = AirhandButtonVariant.Primary,
                        modifier = Modifier.weight(1f),
                        onClick = { serverDetails = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveSessionCard(name: String, os: String, onOpen: () -> Unit, onDisconnect: () -> Unit) {
    AirhandCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        onClick = onOpen,
        contentPadding = PaddingValues(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        containerColor = MaterialTheme.colorScheme.primaryContainer,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OsAvatar(os, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusDot(color = Brand.emerald, size = 7.dp, pulsing = true)
                    Text(stringResource(R.string.session_active), style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.width(8.dp))
            AirhandButton(
                text = stringResource(R.string.disconnect),
                variant = AirhandButtonVariant.Danger,
                onClick = onDisconnect,
            )
        }
    }
}

@Composable
private fun ServerProblemCard(text: String, onOpenSettings: () -> Unit) {
    AirhandCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        containerColor = MaterialTheme.colorScheme.errorContainer,
        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.28f),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            AirhandButton(
                text = stringResource(R.string.open_settings),
                variant = AirhandButtonVariant.Secondary,
                onClick = onOpenSettings,
            )
        }
    }
}

@Composable
private fun EmptyDevices() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Outlined.DevicesOther,
            null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.my_devices_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DeviceRow(
    d: SavedDevice,
    modifier: Modifier = Modifier,
    connecting: Boolean,
    waiting: Boolean,
    error: String?,
    onClick: () -> Unit,
    onCancel: () -> Unit,
    onMore: () -> Unit,
) {
    val ctx = LocalContext.current
    AirhandCard(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        onClick = onClick,
        contentPadding = PaddingValues(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OsAvatar(d.hostOs)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    d.title().ifBlank { Code.format(d.code) },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOf(Code.format(d.code), d.hostOs, Messages.ago(ctx, d.lastUsed)).filter { it.isNotBlank() }.joinToString(" · ")
                Text(
                    sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when {
                    connecting -> Row(
                        Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusDot(color = Brand.emerald, size = 7.dp, pulsing = true)
                        Text(stringResource(R.string.connecting), style = MaterialTheme.typography.bodySmall, color = Brand.emerald)
                    }
                    waiting -> Row(
                        Modifier.padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusDot(color = Brand.warn, size = 7.dp, pulsing = true)
                        Text(stringResource(R.string.device_waiting), style = MaterialTheme.typography.bodySmall, color = Brand.warn)
                    }
                    error != null -> Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            when {
                connecting -> Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
                waiting -> AirhandButton(
                    text = stringResource(R.string.cancel),
                    variant = AirhandButtonVariant.Secondary,
                    onClick = onCancel,
                )
                else -> Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .airhandPressable(pressedScale = 0.92f, onClick = onMore),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.MoreVert, stringResource(R.string.more), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}