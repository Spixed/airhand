package app.airhand.android.ui.session

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.airhand.android.R
import app.airhand.android.core.OsKind
import app.airhand.android.core.ShortcutItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 底部键盘面板状态：完全独立于系统 IME 的 imeVisible 生命周期，切换 Tab 或打开编辑器不会卸载状态 */
enum class KeyboardPanelMode { CLOSED, IME, SHORTCUTS, PC_KEYBOARD }

private val PanelBg = Color(0xFF161618)
private val PanelBorder = Color(0xFF2A2A2E)
private val KeyBg = Color(0xFF26262A)
private val KeyBgPressed = Color(0xFF52525B)
private val AccentWhite = Color(0xFFFAFAFA)
private val AccentInk = Color(0xFF111113)
private val SoftHighlight = Color(0x24FAFAFA)
private val MutedText = Color(0xFFA1A1AA)
private val MutedDim = Color(0xFF52525B)
private val DangerRed = Color(0xFFEF4444)

private data class PcKeyDef(
    val code: String,
    val label: String,
    val sub: String = "",
    val weight: Float = 1f,
    val repeatable: Boolean = false,
)

@Composable
fun KeyboardBottomPanel(
    mode: KeyboardPanelMode,
    os: OsKind,
    kb: KeyboardController,
    shortcuts: List<ShortcutItem>,
    draftShortcuts: List<ShortcutItem>,
    editingShortcuts: Boolean,
    landscape: Boolean,
    imeBottom: Dp,
    onSelectMode: (KeyboardPanelMode) -> Unit,
    onEnterEdit: () -> Unit,
    onDraftChange: (List<ShortcutItem>) -> Unit,
    onDoneEdit: () -> Unit,
    onOpenAddShortcut: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (mode == KeyboardPanelMode.CLOSED) return

    val headerH = if (landscape) 36.dp else 42.dp
    val contentH = if (landscape) 184.dp else 264.dp
    val bottomModifier = when {
        mode == KeyboardPanelMode.IME && imeBottom > 2.dp -> Modifier.padding(bottom = imeBottom)
        else -> Modifier.windowInsetsPadding(WindowInsets.navigationBars)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(bottomModifier)
            .background(PanelBg),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(PanelBorder))

        if (mode == KeyboardPanelMode.SHORTCUTS && editingShortcuts) {
            ShortcutEditHeader(
                height = headerH,
                onRestore = { onDraftChange(ShortcutItem.DEFAULTS) },
                onDone = onDoneEdit,
            )
        } else {
            PanelTabBar(
                mode = mode,
                height = headerH,
                onSelectMode = onSelectMode,
                onClose = onClose,
            )
        }

        when (mode) {
            KeyboardPanelMode.IME -> {
                if (imeBottom <= 2.dp) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clickable { onSelectMode(KeyboardPanelMode.IME) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(R.string.kb_tap_for_ime),
                            color = MutedText,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            KeyboardPanelMode.SHORTCUTS -> {
                ShortcutsGridTab(
                    shortcuts = if (editingShortcuts) draftShortcuts else shortcuts,
                    editing = editingShortcuts,
                    landscape = landscape,
                    kb = kb,
                    onEnterEdit = onEnterEdit,
                    onOpenAdd = onOpenAddShortcut,
                    onDelete = { idx ->
                        onDraftChange(draftShortcuts.filterIndexed { i, _ -> i != idx })
                    },
                    onMove = { idx, delta ->
                        val target = idx + delta
                        if (target in draftShortcuts.indices) {
                            val mut = draftShortcuts.toMutableList()
                            val moved = mut.removeAt(idx)
                            mut.add(target, moved)
                            onDraftChange(mut)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(contentH),
                )
            }

            KeyboardPanelMode.PC_KEYBOARD -> {
                PcKeyboardTab(
                    os = os,
                    kb = kb,
                    landscape = landscape,
                    modifier = Modifier.fillMaxWidth().height(contentH),
                )
            }

            KeyboardPanelMode.CLOSED -> {}
        }
    }
}

@Composable
private fun PanelTabBar(
    mode: KeyboardPanelMode,
    height: Dp,
    onSelectMode: (KeyboardPanelMode) -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            PanelTab(
                title = stringResource(R.string.kb_tab_ime),
                selected = mode == KeyboardPanelMode.IME,
                height = height,
                onClick = { onSelectMode(KeyboardPanelMode.IME) },
            )
            PanelTab(
                title = stringResource(R.string.kb_tab_shortcuts),
                selected = mode == KeyboardPanelMode.SHORTCUTS,
                height = height,
                onClick = { onSelectMode(KeyboardPanelMode.SHORTCUTS) },
            )
            PanelTab(
                title = stringResource(R.string.kb_tab_pc),
                selected = mode == KeyboardPanelMode.PC_KEYBOARD,
                height = height,
                onClick = { onSelectMode(KeyboardPanelMode.PC_KEYBOARD) },
            )
        }
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(KeyBg)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, stringResource(R.string.hide_keyboard), tint = Color.White, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun PanelTab(title: String, selected: Boolean, height: Dp, onClick: () -> Unit) {
    Box(
        Modifier
            .height(height)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title,
            color = if (selected) AccentWhite else MutedText,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .width(24.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(AccentWhite),
            )
        }
    }
}

@Composable
private fun ShortcutEditHeader(
    height: Dp,
    onRestore: () -> Unit,
    onDone: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(height)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.shortcuts_edit),
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Row(
            Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(KeyBg)
                .clickable(onClick = onRestore)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(Icons.Outlined.Refresh, null, tint = Color.White, modifier = Modifier.size(14.dp))
            Text(stringResource(R.string.shortcuts_restore), color = Color.White, fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(AccentWhite)
                .clickable(onClick = onDone)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(Icons.Outlined.Check, null, tint = AccentInk, modifier = Modifier.size(14.dp))
            Text(stringResource(R.string.shortcuts_done), color = AccentInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ShortcutsGridTab(
    shortcuts: List<ShortcutItem>,
    editing: Boolean,
    landscape: Boolean,
    kb: KeyboardController,
    onEnterEdit: () -> Unit,
    onOpenAdd: () -> Unit,
    onDelete: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val columns = if (landscape) 5 else 3
    val cardH = if (landscape) 52.dp else 58.dp

    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "__action_slot") {
            if (editing) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(cardH)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SoftHighlight)
                        .drawBehind {
                            drawRoundRect(
                                color = AccentWhite,
                                style = Stroke(
                                    width = 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                                ),
                                cornerRadius = CornerRadius(10.dp.toPx()),
                            )
                        }
                        .clickable(onClick = onOpenAdd),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Outlined.Add, null, tint = AccentWhite, modifier = Modifier.size(16.dp))
                        Text(stringResource(R.string.shortcuts_add_short), color = AccentWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(cardH)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SoftHighlight)
                        .border(1.dp, AccentWhite.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .clickable(onClick = onEnterEdit),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Outlined.Edit, null, tint = AccentWhite, modifier = Modifier.size(15.dp))
                        Text(stringResource(R.string.shortcuts_edit_short), color = AccentWhite, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        itemsIndexed(shortcuts, key = { idx, item -> "${item.id}_$idx" }) { idx, item ->
            val desc = localizedShortcutSubtitle(item)
            Box(Modifier.fillMaxWidth().height(cardH)) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(10.dp))
                        .background(KeyBg)
                        .then(
                            if (!editing) {
                                Modifier.clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (item.keys.size == 1) kb.press(item.keys[0]) else kb.chord(item.keys)
                                }
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        item.label,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    if (desc.isNotBlank() && !editing) {
                        Spacer(Modifier.height(1.dp))
                        Text(
                            desc,
                            color = MutedText,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (editing) {
                        Spacer(Modifier.height(2.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                stringResource(R.string.shortcuts_move_left),
                                tint = if (idx > 0) MutedText else MutedDim,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = idx > 0) { onMove(idx, -1) },
                            )
                            Icon(
                                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                stringResource(R.string.shortcuts_move_right),
                                tint = if (idx < shortcuts.lastIndex) MutedText else MutedDim,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = idx < shortcuts.lastIndex) { onMove(idx, 1) },
                            )
                        }
                    }
                }
                if (editing) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(DangerRed)
                            .clickable { onDelete(idx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Remove, stringResource(R.string.delete), tint = Color.White, modifier = Modifier.size(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PcKeyboardTab(
    os: OsKind,
    kb: KeyboardController,
    landscape: Boolean,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var comboMode by remember { mutableStateOf(false) }
    var hintedCombo by remember { mutableStateOf(false) }
    var comboMods by remember { mutableStateOf(setOf<KeyboardController.Mod>()) }
    val pagerState = rememberPagerState(pageCount = { 2 })

    val rowGap = if (landscape) 4.dp else 6.dp
    val modH = if (landscape) 28.dp else 34.dp
    val keyH = if (landscape) 30.dp else 44.dp
    val metaLabel = if (os == OsKind.MAC) "⌘" else "Win"

    fun sendKeyWithMods(code: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (comboMode && comboMods.isNotEmpty()) {
            val mods = KeyboardController.Mod.entries.filter { it in comboMods }.map { it.code }
            kb.chord(mods + code)
            comboMods = emptySet()
        } else {
            kb.press(code)
        }
    }

    Column(
        modifier = modifier.padding(horizontal = 6.dp, vertical = if (landscape) 4.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
        // 顶部：组合键模式 + 4 个修饰键
        Row(
            Modifier.fillMaxWidth().height(modH),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .height(modH)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (comboMode) SoftHighlight else KeyBg)
                    .then(if (comboMode) Modifier.border(1.dp, AccentWhite, RoundedCornerShape(7.dp)) else Modifier)
                    .clickable {
                        val next = !comboMode
                        comboMode = next
                        if (!next) {
                            comboMods = emptySet()
                        } else if (!hintedCombo) {
                            hintedCombo = true
                            Toast.makeText(ctx, R.string.kb_combo_mode_hint, Toast.LENGTH_SHORT).show()
                        }
                    }
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    Modifier
                        .size(14.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (comboMode) AccentWhite else Color.Transparent)
                        .border(1.5.dp, if (comboMode) AccentWhite else MutedText, RoundedCornerShape(3.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (comboMode) {
                        Icon(Icons.Outlined.Check, null, tint = AccentInk, modifier = Modifier.size(11.dp))
                    }
                }
                Text(stringResource(R.string.kb_combo_mode), color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }

            listOf(
                KeyboardController.Mod.CTRL to "Ctrl",
                KeyboardController.Mod.SHIFT to "Shift",
                KeyboardController.Mod.ALT to "Alt",
                KeyboardController.Mod.META to metaLabel,
            ).forEach { (mod, label) ->
                val selected = comboMode && mod in comboMods
                PcModKeyButton(
                    label = label,
                    selected = selected,
                    modifier = Modifier.weight(1f).height(modH),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (comboMode) {
                            comboMods = if (mod in comboMods) comboMods - mod else comboMods + mod
                        } else {
                            kb.press(mod.code)
                        }
                    },
                )
            }
        }

        // 中部：两页可滑动完整 PC 键盘
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { page ->
            val rows = if (page == 0) PC_PAGE_1 else PC_PAGE_2
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(rowGap),
            ) {
                rows.forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        row.forEach { keyDef ->
                            if (keyDef.code.isEmpty()) {
                                Spacer(Modifier.weight(keyDef.weight))
                            } else {
                                PcKeyButton(
                                    label = keyDef.label,
                                    sub = keyDef.sub,
                                    repeatable = keyDef.repeatable,
                                    height = keyH,
                                    modifier = Modifier.weight(keyDef.weight),
                                    onFire = { sendKeyWithMods(keyDef.code) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 底部：2 条分页指示条
        Row(
            Modifier.fillMaxWidth().height(10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(2) { idx ->
                val active = pagerState.currentPage == idx
                Box(
                    Modifier
                        .padding(horizontal = 4.dp)
                        .width(if (active) 20.dp else 10.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (active) AccentWhite else MutedDim)
                        .clickable { scope.launch { pagerState.animateScrollToPage(idx) } },
                )
            }
        }
    }
}

@Composable
private fun PcModKeyButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(7.dp)
    val bg = when {
        pressed -> KeyBgPressed
        selected -> SoftHighlight
        else -> KeyBg
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(if (selected) Modifier.border(1.5.dp, AccentWhite, shape) else Modifier)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) AccentWhite else Color.White,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun PcKeyButton(
    label: String,
    sub: String = "",
    repeatable: Boolean = false,
    height: Dp,
    modifier: Modifier = Modifier,
    onFire: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val currentOnFire by rememberUpdatedState(onFire)
    var didRepeat by remember { mutableStateOf(false) }

    LaunchedEffect(pressed, repeatable) {
        if (!pressed) return@LaunchedEffect
        didRepeat = false
        if (!repeatable) return@LaunchedEffect
        delay(380)
        while (isActive) {
            didRepeat = true
            currentOnFire()
            delay(55)
        }
    }

    val shape = RoundedCornerShape(7.dp)
    Box(
        modifier = modifier
            .height(height)
            .clip(shape)
            .background(if (pressed) KeyBgPressed else KeyBg)
            .clickable(interactionSource = interactionSource, indication = null) {
                if (!didRepeat) currentOnFire()
                didRepeat = false
            }
            .padding(horizontal = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (sub.isNotEmpty()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(sub, color = if (pressed) Color.White else MutedText, fontSize = 9.sp, lineHeight = 10.sp, maxLines = 1)
                Text(label, color = Color.White, fontSize = 12.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        } else {
            Text(
                label,
                color = Color.White,
                fontSize = if (label.length >= 4) 10.5.sp else 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

/**
 * 独立的「按键编辑」覆盖页：直接挂载在会话根层，完全脱离 system IME 生命周期。
 * 点击自定义名称输入框时不会关闭当前编辑器。
 */
@Composable
fun ShortcutRecorderOverlay(
    os: OsKind,
    onCancel: () -> Unit,
    onSave: (ShortcutItem) -> Unit,
) {
    val recorded = remember { mutableStateListOf<String>() }
    var customName by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    val hScroll = rememberScrollState()

    Surface(
        color = AccentInk,
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶部栏：< 返回 + 按键编辑 | 取消 + 蓝色保存
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(PanelBg)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onCancel) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back), tint = Color.White)
                }
                Text(
                    stringResource(R.string.shortcuts_editor_title),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.cancel), color = MutedText)
                }
                Spacer(Modifier.width(4.dp))
                Button(
                    onClick = {
                        val keys = recorded.toList()
                        val name = customName.trim().take(ShortcutItem.MAX_LABEL_LEN)
                            .ifEmpty { formatCompactLabel(keys, os) }
                        onSave(ShortcutItem("custom_${System.nanoTime()}", name, keys, ""))
                    },
                    enabled = recorded.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentWhite, contentColor = AccentInk),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(stringResource(R.string.save), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(PanelBorder))

            // 中间两列输入区
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.shortcuts_keys_label), color = MutedText, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(KeyBg)
                            .border(1.dp, PanelBorder, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (recorded.isEmpty()) {
                                stringResource(R.string.shortcuts_keys_hint)
                            } else {
                                recorded.joinToString(" + ") { keyDisplayName(it, os) }
                            },
                            color = if (recorded.isEmpty()) MutedText else Color.White,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (recorded.isNotEmpty()) {
                            TextButton(
                                onClick = { recorded.clear() },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(stringResource(R.string.shortcuts_clear), color = AccentWhite, fontSize = 12.sp)
                            }
                        }
                    }
                }

                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.shortcuts_name_label), color = MutedText, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    BasicTextField(
                        value = customName,
                        onValueChange = { v ->
                            if (v.length <= ShortcutItem.MAX_LABEL_LEN) customName = v
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                        cursorBrush = SolidColor(AccentWhite),
                        decorationBox = { inner ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(KeyBg)
                                    .border(1.dp, if (customName.isNotEmpty()) AccentWhite else PanelBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    if (customName.isEmpty()) {
                                        Text(
                                            stringResource(R.string.shortcuts_name_hint),
                                            color = MutedText,
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    inner()
                                }
                                if (customName.isNotEmpty()) {
                                    Box(
                                        Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .clickable { customName = "" },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Outlined.Close, stringResource(R.string.shortcuts_clear), tint = MutedText, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        },
                    )
                }
            }

            // 下方：紧凑完整的虚拟 PC 全键盘
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                val wide = maxWidth >= 640.dp
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(scroll)
                        .horizontalScroll(hScroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (wide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                            RecorderMainPad(os = os, recorded = recorded)
                            RecorderNumPad(recorded = recorded)
                        }
                    } else {
                        RecorderMainPad(os = os, recorded = recorded)
                        RecorderNumPad(recorded = recorded)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecorderMainPad(
    os: OsKind,
    recorded: MutableList<String>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        RECORDER_MAIN_ROWS.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { key ->
                    val label = if (key.code == "MetaLeft") {
                        if (os == OsKind.MAC) "⌘" else "Win"
                    } else {
                        key.label
                    }
                    val selected = key.code in recorded
                    Box(
                        Modifier
                            .width((35f * key.weight).dp)
                            .height(34.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) AccentWhite else KeyBg)
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) AccentWhite else PanelBorder,
                                shape = RoundedCornerShape(6.dp),
                            )
                            .clickable {
                                if (selected) {
                                    recorded.remove(key.code)
                                } else if (recorded.size < ShortcutItem.MAX_KEYS) {
                                    recorded.add(key.code)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            color = if (selected) AccentInk else Color.White,
                            fontSize = if (label.length >= 4) 10.sp else 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecorderNumPad(recorded: MutableList<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        RECORDER_NUMPAD_ROWS.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { key ->
                    val selected = key.code in recorded
                    Box(
                        Modifier
                            .width((40f * key.weight).dp)
                            .height(34.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) AccentWhite else KeyBg)
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) AccentWhite else PanelBorder,
                                shape = RoundedCornerShape(6.dp),
                            )
                            .clickable {
                                if (selected) {
                                    recorded.remove(key.code)
                                } else if (recorded.size < ShortcutItem.MAX_KEYS) {
                                    recorded.add(key.code)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            key.label,
                            color = if (selected) AccentInk else Color.White,
                            fontSize = if (key.label.length >= 4) 10.sp else 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun localizedShortcutSubtitle(item: ShortcutItem): String {
    val builtIn = when (item.id) {
        "alt_f4" -> R.string.sc_alt_f4
        "caps_lock" -> R.string.sc_caps_lock
        "ctrl_c" -> R.string.sc_ctrl_c
        "ctrl_v" -> R.string.sc_ctrl_v
        "ctrl_x" -> R.string.sc_ctrl_x
        "ctrl_a" -> R.string.sc_ctrl_a
        "ctrl_z" -> R.string.sc_ctrl_z
        "ctrl_s" -> R.string.sc_ctrl_s
        "win" -> R.string.sc_win
        "win_d" -> R.string.sc_win_d
        "alt_tab" -> R.string.sc_alt_tab
        "win_l" -> R.string.sc_win_l
        "taskmgr" -> R.string.sc_taskmgr
        "cad" -> R.string.sc_cad
        else -> null
    }
    return if (builtIn != null && (item.subtitle.isBlank() || item.id in DEFAULT_SUBTITLE_IDS)) {
        stringResource(builtIn)
    } else {
        item.subtitle
    }
}

private val DEFAULT_SUBTITLE_IDS = ShortcutItem.DEFAULTS.mapTo(HashSet()) { it.id }

private fun keyDisplayName(code: String, os: OsKind): String = when (code) {
    "ControlLeft", "ControlRight" -> "Ctrl"
    "ShiftLeft", "ShiftRight" -> "Shift"
    "AltLeft", "AltRight" -> "Alt"
    "MetaLeft", "MetaRight" -> if (os == OsKind.MAC) "⌘" else "Win"
    "Escape" -> "Esc"
    "CapsLock" -> "Caps Lock"
    "PrintScreen" -> "PrtSc"
    "ScrollLock" -> "ScrLK"
    "Backspace" -> "⌫"
    "Delete" -> "Del"
    "Insert" -> "Ins"
    "PageUp" -> "PgUp"
    "PageDown" -> "PgDn"
    "Backquote" -> "`"
    "Minus" -> "-"
    "Equal" -> "="
    "BracketLeft" -> "["
    "BracketRight" -> "]"
    "Backslash" -> "\\"
    "Semicolon" -> ";"
    "Quote" -> "'"
    "Comma" -> ","
    "Period" -> "."
    "Slash" -> "/"
    "ArrowUp" -> "↑"
    "ArrowDown" -> "↓"
    "ArrowLeft" -> "←"
    "ArrowRight" -> "→"
    else -> when {
        code.startsWith("Key") -> code.removePrefix("Key")
        code.startsWith("Digit") -> code.removePrefix("Digit")
        code.startsWith("Numpad") -> "Num" + code.removePrefix("Numpad")
        else -> code
    }
}

private fun formatCompactLabel(keys: List<String>, os: OsKind): String =
    keys.joinToString("+") { keyDisplayName(it, os) }

private val PC_PAGE_1: List<List<PcKeyDef>> = listOf(
    (1..9).map { PcKeyDef("Digit$it", "$it") } + PcKeyDef("Digit0", "0"),
    listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P").map { PcKeyDef("Key$it", it) },
    listOf("A", "S", "D", "F", "G", "H", "J", "K", "L").map { PcKeyDef("Key$it", it) } +
        PcKeyDef("Backspace", "⌫", weight = 1.3f, repeatable = true),
    listOf("Z", "X", "C", "V", "B", "N", "M").map { PcKeyDef("Key$it", it) } +
        listOf(PcKeyDef("Space", "Space", weight = 2.0f), PcKeyDef("Enter", "Enter", weight = 1.5f)),
)

private val PC_PAGE_2: List<List<PcKeyDef>> = listOf(
    listOf(
        PcKeyDef("Minus", "-", "_"),
        PcKeyDef("Equal", "=", "+"),
        PcKeyDef("BracketLeft", "[", "{"),
        PcKeyDef("BracketRight", "]", "}"),
        PcKeyDef("Backslash", "\\", "|"),
        PcKeyDef("Semicolon", ";", ":"),
        PcKeyDef("Quote", "'", "\""),
        PcKeyDef("Comma", ",", "<"),
        PcKeyDef("Period", ".", ">"),
        PcKeyDef("Slash", "/", "?"),
    ),
    listOf(
        PcKeyDef("F1", "F1"),
        PcKeyDef("F2", "F2"),
        PcKeyDef("F3", "F3"),
        PcKeyDef("F4", "F4"),
        PcKeyDef("PrintScreen", "PrtSc"),
        PcKeyDef("ScrollLock", "ScrLK"),
        PcKeyDef("Pause", "Pause"),
        PcKeyDef("Escape", "Esc"),
        PcKeyDef("Tab", "Tab"),
        PcKeyDef("Backquote", "`", "~"),
    ),
    listOf(
        PcKeyDef("F5", "F5"),
        PcKeyDef("F6", "F6"),
        PcKeyDef("F7", "F7"),
        PcKeyDef("F8", "F8"),
        PcKeyDef("Insert", "Ins"),
        PcKeyDef("Home", "Home"),
        PcKeyDef("PageUp", "PgUp"),
        PcKeyDef("CapsLock", "Caps"),
        PcKeyDef("ArrowUp", "↑", repeatable = true),
        PcKeyDef("", ""),
    ),
    listOf(
        PcKeyDef("F9", "F9"),
        PcKeyDef("F10", "F10"),
        PcKeyDef("F11", "F11"),
        PcKeyDef("F12", "F12"),
        PcKeyDef("Delete", "Del"),
        PcKeyDef("End", "End"),
        PcKeyDef("PageDown", "PgDn"),
        PcKeyDef("ArrowLeft", "←", repeatable = true),
        PcKeyDef("ArrowDown", "↓", repeatable = true),
        PcKeyDef("ArrowRight", "→", repeatable = true),
    ),
)

private val RECORDER_MAIN_ROWS: List<List<PcKeyDef>> = listOf(
    listOf(PcKeyDef("Escape", "Esc", weight = 1.15f)) +
        (1..12).map { PcKeyDef("F$it", "F$it", weight = 0.95f) },
    listOf(PcKeyDef("Backquote", "`", weight = 0.9f)) +
        (1..9).map { PcKeyDef("Digit$it", "$it", weight = 0.9f) } +
        listOf(
            PcKeyDef("Digit0", "0", weight = 0.9f),
            PcKeyDef("Minus", "-", weight = 0.9f),
            PcKeyDef("Equal", "=", weight = 0.9f),
            PcKeyDef("Backspace", "⌫", weight = 1.45f),
        ),
    listOf(PcKeyDef("Tab", "Tab", weight = 1.25f)) +
        listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P").map { PcKeyDef("Key$it", it, weight = 0.95f) } +
        listOf(
            PcKeyDef("BracketLeft", "[", weight = 0.9f),
            PcKeyDef("BracketRight", "]", weight = 0.9f),
            PcKeyDef("Backslash", "\\", weight = 1.1f),
        ),
    listOf(PcKeyDef("CapsLock", "Caps", weight = 1.45f)) +
        listOf("A", "S", "D", "F", "G", "H", "J", "K", "L").map { PcKeyDef("Key$it", it, weight = 0.95f) } +
        listOf(
            PcKeyDef("Semicolon", ";", weight = 0.9f),
            PcKeyDef("Quote", "'", weight = 0.9f),
            PcKeyDef("Enter", "Enter", weight = 1.65f),
        ),
    listOf(PcKeyDef("ShiftLeft", "Shift", weight = 1.75f)) +
        listOf("Z", "X", "C", "V", "B", "N", "M").map { PcKeyDef("Key$it", it, weight = 0.95f) } +
        listOf(
            PcKeyDef("Comma", ",", weight = 0.9f),
            PcKeyDef("Period", ".", weight = 0.9f),
            PcKeyDef("Slash", "/", weight = 0.9f),
            PcKeyDef("ArrowUp", "↑", weight = 1.0f),
            PcKeyDef("PrintScreen", "PrtSc", weight = 1.2f),
        ),
    listOf(
        PcKeyDef("ControlLeft", "Ctrl", weight = 1.35f),
        PcKeyDef("MetaLeft", "Win", weight = 1.25f),
        PcKeyDef("AltLeft", "Alt", weight = 1.25f),
        PcKeyDef("Space", "Space", weight = 4.6f),
        PcKeyDef("ArrowLeft", "←", weight = 1.0f),
        PcKeyDef("ArrowDown", "↓", weight = 1.0f),
        PcKeyDef("ArrowRight", "→", weight = 1.0f),
    ),
)

private val RECORDER_NUMPAD_ROWS: List<List<PcKeyDef>> = listOf(
    listOf(PcKeyDef("Insert", "Ins", weight = 1.1f), PcKeyDef("Home", "Home", weight = 1.1f), PcKeyDef("PageUp", "PgUp", weight = 1.1f)),
    listOf(PcKeyDef("Delete", "Del", weight = 1.1f), PcKeyDef("End", "End", weight = 1.1f), PcKeyDef("PageDown", "PgDn", weight = 1.1f)),
    listOf(PcKeyDef("Numpad7", "Num7", weight = 1.1f), PcKeyDef("Numpad8", "Num8", weight = 1.1f), PcKeyDef("Numpad9", "Num9", weight = 1.1f)),
    listOf(PcKeyDef("Numpad4", "Num4", weight = 1.1f), PcKeyDef("Numpad5", "Num5", weight = 1.1f), PcKeyDef("Numpad6", "Num6", weight = 1.1f)),
    listOf(PcKeyDef("Numpad1", "Num1", weight = 1.1f), PcKeyDef("Numpad2", "Num2", weight = 1.1f), PcKeyDef("Numpad3", "Num3", weight = 1.1f)),
    listOf(PcKeyDef("Numpad0", "Num0", weight = 2.3f), PcKeyDef("NumpadDecimal", "Num.", weight = 1.1f)),
)
