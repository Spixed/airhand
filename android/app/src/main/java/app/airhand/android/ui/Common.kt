package app.airhand.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.LaptopMac
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorNode
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription as semanticsContentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.airhand.android.R
import app.airhand.android.core.OsKind
import app.airhand.android.core.ServerState
import app.airhand.android.ui.components.AirhandButton
import app.airhand.android.ui.components.AirhandButtonVariant
import app.airhand.android.ui.theme.AirhandMotion
import app.airhand.android.ui.theme.Brand
import app.airhand.android.ui.theme.Mono
import app.airhand.android.ui.theme.airhandPressable
import app.airhand.android.ui.theme.rememberReducedMotion
import kotlin.math.abs
import kotlin.math.roundToInt

/** 应用标志：深石墨圆角方块 + 白色光标 */
@Composable
fun Logo(size: Dp = 36.dp) {
    val shape = RoundedCornerShape(size * 0.24f)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .background(Color(0xFF18181B))
            .then(if (dark) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(size * 1.5f))
    }
}

fun osIcon(os: String?): ImageVector = when (OsKind.of(os)) {
    OsKind.WINDOWS -> Icons.Outlined.DesktopWindows
    OsKind.MAC -> Icons.Outlined.LaptopMac
    OsKind.LINUX -> Icons.Outlined.Terminal
    OsKind.ANDROID -> Icons.Outlined.PhoneAndroid
    OsKind.IOS -> Icons.Outlined.PhoneIphone
    OsKind.UNKNOWN -> Icons.Outlined.Computer
}

/** 设备图标（按系统），放在中性圆底里 */
@Composable
fun OsAvatar(os: String?, size: Dp = 44.dp, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(osIcon(os), null, tint = tint, modifier = Modifier.size(size * 0.52f))
    }
}

fun serverColor(s: ServerState): Color = when (s) {
    ServerState.Connected -> Brand.emerald
    ServerState.Connecting -> Brand.warn
    is ServerState.Disconnected -> Brand.bad
}

/** 状态小圆点：仅在 [pulsing] 且未启用减弱动态时执行克制透明度呼吸（0.45f..1f） */
@Composable
fun StatusDot(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp,
    pulsing: Boolean = false,
) {
    val reduced = rememberReducedMotion()
    val alpha = if (pulsing && !reduced) {
        val transition = rememberInfiniteTransition(label = "statusDotPulse")
        val anim by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "statusDotAlpha",
        )
        anim
    } else {
        1f
    }
    Box(
        modifier
            .size(size)
            .graphicsLayer { this.alpha = alpha }
            .clip(CircleShape)
            .background(color),
    )
}

/** 与服务器的连接状态：小圆点 + 文字 */
@Composable
fun ServerPill(state: ServerState, onClick: (() -> Unit)? = null) {
    val text = when (state) {
        ServerState.Connected -> stringResource(R.string.server_online)
        ServerState.Connecting -> stringResource(R.string.server_connecting)
        is ServerState.Disconnected -> stringResource(R.string.server_offline)
    }
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = if (onClick != null) {
            Modifier
                .airhandPressable(pressedScale = 0.96f, onClick = onClick)
                .clip(CircleShape)
        } else {
            Modifier
        },
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color = serverColor(state), pulsing = state is ServerState.Connecting)
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** 百分比滑块的值：按 [step] 取整，限制在 [min]..[max] */
fun snapPercent(raw: Float, min: Int, max: Int, step: Int): Int = ((raw / step).roundToInt() * step).coerceIn(min, max)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 8.dp),
    )
}

@Composable
fun rememberTopBarInset(): Dp = WindowInsets.systemBars
    .union(WindowInsets.displayCutout)
    .only(WindowInsetsSides.Top)
    .asPaddingValues()
    .calculateTopPadding()

/** 顶部状态栏渐隐遮罩：让滚动列表顺滑滑入状态栏下方而不在顶部产生生硬裁切 */
@Composable
fun TopStatusFade(topInset: Dp, modifier: Modifier = Modifier) {
    if (topInset <= 0.dp) return
    val bg = MaterialTheme.colorScheme.background
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(topInset + 14.dp)
            .background(
                Brush.verticalGradient(
                    0f to bg,
                    0.65f to bg.copy(alpha = 0.88f),
                    1f to Color.Transparent,
                ),
            ),
    )
}

private const val MORPH_SAMPLES = 48

private fun extractVectorContours(vector: ImageVector): List<List<Offset>> {
    val contours = mutableListOf<List<Offset>>()
    fun visit(node: VectorNode) {
        when (node) {
            is VectorGroup -> node.forEach { visit(it) }
            is VectorPath -> {
                val composePath = PathParser().addPathNodes(node.pathData).toPath()
                val pm = android.graphics.PathMeasure(composePath.asAndroidPath(), false)
                val pos = FloatArray(2)
                do {
                    val len = pm.length
                    if (len > 0f) {
                        val pts = ArrayList<Offset>(MORPH_SAMPLES)
                        for (i in 0 until MORPH_SAMPLES) {
                            val d = len * i / (MORPH_SAMPLES - 1)
                            pm.getPosTan(d, pos, null)
                            pts.add(Offset(pos[0], pos[1]))
                        }
                        contours.add(pts)
                    }
                } while (pm.nextContour())
            }
        }
    }
    visit(vector.root)
    return contours
}

private fun contourCentroid(pts: List<Offset>): Offset {
    if (pts.isEmpty()) return Offset.Zero
    var sx = 0f
    var sy = 0f
    for (p in pts) {
        sx += p.x
        sy += p.y
    }
    return Offset(sx / pts.size, sy / pts.size)
}

private fun alignContours(from: List<List<Offset>>, to: List<List<Offset>>): List<Pair<List<Offset>, List<Offset>>> {
    if (from.isEmpty() && to.isEmpty()) return emptyList()
    val maxCount = maxOf(from.size, to.size)
    val pairs = ArrayList<Pair<List<Offset>, List<Offset>>>(maxCount)
    val fallbackFrom = from.firstOrNull() ?: listOf(Offset(12f, 12f))
    val fallbackTo = to.firstOrNull() ?: listOf(Offset(12f, 12f))

    for (i in 0 until maxCount) {
        val rawA = if (i < from.size) from[i] else {
            val c = contourCentroid(to[i])
            List(MORPH_SAMPLES) { c }
        }
        val rawB = if (i < to.size) to[i] else {
            val anchor = if (fallbackTo.isNotEmpty()) contourCentroid(fallbackTo) else contourCentroid(rawA)
            val c = Offset((contourCentroid(rawA).x + anchor.x) * 0.5f, (contourCentroid(rawA).y + anchor.y) * 0.5f)
            List(MORPH_SAMPLES) { c }
        }
        val a = if (rawA.isEmpty()) List(MORPH_SAMPLES) { contourCentroid(fallbackFrom) } else rawA
        val bForward = if (rawB.isEmpty()) List(MORPH_SAMPLES) { contourCentroid(fallbackTo) } else rawB
        val bReversed = bForward.asReversed()
        var forwardDist = 0f
        var reverseDist = 0f
        for (k in a.indices) {
            forwardDist += abs(a[k].x - bForward[k].x) + abs(a[k].y - bForward[k].y)
            reverseDist += abs(a[k].x - bReversed[k].x) + abs(a[k].y - bReversed[k].y)
        }
        pairs.add(a to if (reverseDist < forwardDist) bReversed else bForward)
    }
    return pairs
}

/**
 * 纯 Compose 矢量路径变形图标：通过 `PathParser` + `PathMeasure` 提取轮廓采样点并插值，
 * 支持任意状态中途无缝打断，静止端像素级回落到原生 `Icon`。
 */
@Composable
fun AnimatedMorphIcon(
    from: ImageVector,
    to: ImageVector,
    targetState: Boolean,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    animationSpec: AnimationSpec<Float> = tween(
        durationMillis = if (rememberReducedMotion()) 90 else 300,
        easing = FastOutSlowInEasing,
    ),
) {
    val progress by animateFloatAsState(
        targetValue = if (targetState) 1f else 0f,
        animationSpec = animationSpec,
        label = "morphIconProgress",
    )
    val aligned = remember(from, to) {
        alignContours(extractVectorContours(from), extractVectorContours(to))
    }

    if (progress <= 0.001f || progress >= 0.999f || aligned.isEmpty()) {
        Icon(
            imageVector = if (progress >= 0.5f) to else from,
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier,
        )
        return
    }

    val path = remember { Path() }
    val semanticMod = if (contentDescription != null) {
        Modifier.semantics {
            semanticsContentDescription = contentDescription
            role = Role.Image
        }
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .size(from.defaultWidth, from.defaultHeight)
            .then(semanticMod),
    ) {
        val sx = size.width / from.viewportWidth.coerceAtLeast(1f)
        val sy = size.height / from.viewportHeight.coerceAtLeast(1f)
        val t = progress.coerceIn(0f, 1f)
        path.reset()
        path.fillType = PathFillType.EvenOdd
        for ((a, b) in aligned) {
            val firstX = a[0].x + (b[0].x - a[0].x) * t
            val firstY = a[0].y + (b[0].y - a[0].y) * t
            path.moveTo(firstX, firstY)
            for (k in 1 until a.size) {
                val x = a[k].x + (b[k].x - a[k].x) * t
                val y = a[k].y + (b[k].y - a[k].y) * t
                path.lineTo(x, y)
            }
            path.close()
        }
        scale(scaleX = sx, scaleY = sy, pivot = Offset.Zero) {
            drawPath(path = path, color = tint)
        }
    }
}

/** 复制矢量变形图标：将 `ContentCopy` 路径平滑变形为翡翠绿 `Check` 并支持中途打断 */
@Composable
fun AnimatedCopyIcon(
    copied: Boolean,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    val reduced = rememberReducedMotion()
    val iconTint by animateColorAsState(
        targetValue = if (copied) Brand.emerald else tint,
        animationSpec = tween(if (reduced) 90 else 180),
        label = "copyIconTint",
    )
    AnimatedMorphIcon(
        from = Icons.Outlined.ContentCopy,
        to = Icons.Outlined.Check,
        targetState = copied,
        contentDescription = contentDescription,
        tint = iconTint,
        animationSpec = tween(
            durationMillis = if (reduced) 90 else 300,
            easing = FastOutSlowInEasing,
        ),
        modifier = modifier,
    )
}

/** 刷新微动效图标：每次 [spinTrigger] 递增时带弹簧顺时针旋转 360° */
@Composable
fun SpinningRefreshIcon(
    spinTrigger: Int,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    val reduced = rememberReducedMotion()
    val rotation = remember { Animatable(0f) }
    LaunchedEffect(spinTrigger) {
        if (spinTrigger > 0) {
            val target = spinTrigger * 360f
            if (reduced) rotation.snapTo(target)
            else rotation.animateTo(target, AirhandMotion.morph(false))
        }
    }
    Icon(
        imageVector = Icons.Outlined.Refresh,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.graphicsLayer { rotationZ = rotation.value },
    )
}

/**
 * 6 位控制码输入框：六个格子，只能输入数字，可以粘贴"123 456"这样的文本。
 * 输满 6 位时调用 [onComplete]。
 */
@Composable
fun CodeInput(
    value: String,
    onValueChange: (String) -> Unit,
    onComplete: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val reduced = rememberReducedMotion()
    var tfv by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (tfv.text != value) tfv = TextFieldValue(value, TextRange(value.length))
    BasicTextField(
        value = tfv,
        onValueChange = { v ->
            val digits = v.text.filter { it.isDigit() }.take(6)
            // 和输入框自己的上一个值比（`value` 要等重组才更新）：同一个值只通知一次
            val old = tfv.text
            tfv = TextFieldValue(digits, TextRange(digits.length))
            if (digits != old) {
                onValueChange(digits)
                if (digits.length == 6) onComplete(digits)
            }
        },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { if (value.length == 6) onComplete(value) }),
        cursorBrush = SolidColor(Color.Transparent),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.Transparent),
        modifier = modifier.focusRequester(focusRequester),
        decorationBox = { inner ->
            Box {
                Box(Modifier.size(1.dp)) { inner() }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (i in 0 until 6) {
                        if (i == 3) Spacer(Modifier.width(6.dp))
                        val c = value.getOrNull(i)
                        val active = i == value.length && enabled
                        val borderTarget = when {
                            isError -> MaterialTheme.colorScheme.error
                            active -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }
                        val borderColor by animateColorAsState(
                            targetValue = borderTarget,
                            animationSpec = tween(if (reduced) 90 else 160),
                            label = "codeCellBorderColor",
                        )
                        val borderWidth by animateDpAsState(
                            targetValue = if (active || isError) 2.dp else 1.dp,
                            animationSpec = AirhandMotion.snappy(reduced),
                            label = "codeCellBorderWidth",
                        )
                        Box(
                            Modifier
                                .weight(1f)
                                .height(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
                                .border(borderWidth, borderColor, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            AnimatedContent(
                                targetState = c,
                                transitionSpec = {
                                    if (reduced) {
                                        fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                                    } else if (targetState != null) {
                                        (scaleIn(initialScale = 0.78f, animationSpec = AirhandMotion.snappy(false)) + fadeIn(tween(110))) togetherWith
                                            fadeOut(tween(70))
                                    } else {
                                        fadeIn(tween(70)) togetherWith
                                            (scaleOut(targetScale = 0.84f, animationSpec = tween(90)) + fadeOut(tween(90)))
                                    }
                                },
                                label = "codeDigitPop",
                            ) { digit ->
                                Text(
                                    digit?.toString() ?: "",
                                    fontFamily = Mono,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

/** 极简精密对话框容器：`16dp` 圆角 + `1dp` `outlineVariant` 细描边 */
@Composable
fun AirhandDialog(
    onDismissRequest: () -> Unit,
    title: String,
    content: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Dialog(onDismissRequest = onDismissRequest) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = shape,
            color = c.surfaceContainer,
            border = BorderStroke(1.dp, c.outlineVariant),
            shadowElevation = 6.dp,
            tonalElevation = 0.dp,
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = c.onSurface)
                Spacer(Modifier.height(12.dp))
                content()
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    actions()
                }
            }
        }
    }
}

/** 编辑一行文字的对话框。`validate` 返回错误信息（null 表示可以保存） */
@Composable
fun EditTextDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    label: String? = null,
    supporting: String? = null,
    placeholder: String? = null,
    validate: (String) -> String? = { null },
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    var text by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val error = validate(text.text)
    val focus = remember { FocusRequester() }
    AirhandDialog(
        onDismissRequest = onDismiss,
        title = title,
        content = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = label?.let { { Text(it) } },
                    placeholder = placeholder?.let { { Text(it) } },
                    singleLine = singleLine,
                    isError = error != null,
                    supportingText = (error ?: supporting)?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (error == null) onSave(text.text) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            // 打开时让输入框拿到焦点（弹出键盘）。要放在对话框自己的内容里：对话框是另一个窗口，它的内容挂上之前
            // focus 还没有对应的输入框，在外面请求的话 Compose 1.7 直接抛 IllegalStateException
            // （FocusRequester is not initialized），应用闪退。标准 Android 上对话框的窗口一般赶在前面挂上，
            // 别的系统上不一定（怀疑是第一次连接、弹出配对码对话框时偶尔闪退的原因）
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        },
        actions = {
            AirhandButton(
                text = stringResource(R.string.cancel),
                variant = AirhandButtonVariant.Secondary,
                onClick = onDismiss,
            )
            AirhandButton(
                text = stringResource(R.string.save),
                variant = AirhandButtonVariant.Primary,
                enabled = error == null,
                onClick = { onSave(text.text) },
            )
        },
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    destructive: Boolean = false,
) {
    AirhandDialog(
        onDismissRequest = onDismiss,
        title = title,
        content = {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        actions = {
            AirhandButton(
                text = stringResource(R.string.cancel),
                variant = AirhandButtonVariant.Secondary,
                onClick = onDismiss,
            )
            AirhandButton(
                text = confirm,
                variant = if (destructive) AirhandButtonVariant.Danger else AirhandButtonVariant.Primary,
                onClick = onConfirm,
            )
        },
    )
}

