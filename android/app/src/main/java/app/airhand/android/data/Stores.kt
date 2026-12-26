package app.airhand.android.data

import android.content.Context
import android.os.Build
import android.provider.Settings as SystemSettings
import android.util.AtomicFile
import android.util.Log
import app.airhand.android.BuildConfig
import app.airhand.android.core.Codec
import app.airhand.android.core.Preset
import app.airhand.android.core.Quality
import app.airhand.android.core.RefreshPolicy
import app.airhand.android.core.SessionPermissions
import app.airhand.android.core.ShortcutItem
import app.airhand.android.core.ThemeMode
import app.airhand.android.core.UpdateChannel
import app.airhand.android.core.UpdateSource
import app.airhand.android.core.optStringOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 应用的全部数据：都是 JSON 文件，放在应用自己的数据目录（`filesDir`）里。
 * 没有别的地方存东西：卸载时系统把这个目录整个删掉；清单里也关掉了备份和设备迁移。
 */
internal object JsonFile {
    fun read(file: File): String? = try {
        if (file.exists()) String(AtomicFile(file).readFully(), Charsets.UTF_8) else null
    } catch (e: Exception) {
        Log.w("airhand", "can't read ${file.name}: $e")
        null
    }

    fun write(file: File, text: String) {
        val af = AtomicFile(file)
        val out = af.startWrite()
        try {
            out.write(text.toByteArray(Charsets.UTF_8))
            af.finishWrite(out)
        } catch (e: Exception) {
            af.failWrite(out)
            Log.w("airhand", "can't write ${file.name}: $e")
        }
    }
}

/** 操作方式：自动（电脑用触控板，手机用触屏）/ 触控板 / 触屏 */
enum class TouchMode(val id: String) {
    AUTO("auto"), TRACKPAD("trackpad"), TOUCH("touch");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/** 电视上画面怎样放进屏幕：完整显示（比例不同时有黑边）/ 铺满（保持比例，裁掉超出的部分）/ 拉伸（填满，不保持比例） */
enum class ScaleMode(val id: String) {
    FIT("fit"), FILL("fill"), STRETCH("stretch");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: FIT
    }
}

/** 外接鼠标滚轮怎么换算：自适应（慢滚一格只走一半、连着快滚加速到两倍，贴近 macOS 的手感）/ 固定（每格一样远） */
enum class WheelMode(val id: String) {
    ADAPTIVE("adaptive"), LINEAR("linear");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: ADAPTIVE
    }
}

/** 远程会话屏幕方向模式：跟随设备（尊重系统方向锁）/ 跟随对方画面 / 锁定横屏 / 锁定竖屏 */
enum class OrientationMode(val id: String) {
    AUTO("auto"),
    FOLLOW_REMOTE("follow_remote"),
    LOCK_LANDSCAPE("landscape"),
    LOCK_PORTRAIT("portrait");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/** 远程画面 OSD 信息显示档位：关 / 简（1 行）/ 详（2 行） */
enum class StatsMode(val id: String) {
    OFF("off"),
    COMPACT("compact"),
    DETAILED("detailed");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: OFF
    }
}

/** 贴边细线把手内滑扇形选择盘的 3 扇区动作 */
enum class RadialAction(val id: String) {
    EXIT_REMOTE("exit_remote"),
    KEYBOARD("keyboard"),
    PRIVACY_MODE("privacy_mode"),
    VIRTUAL_MOUSE("virtual_mouse"),
    TOGGLE_TOUCH_MODE("toggle_touch_mode"),
    PC_KEYBOARD("pc_keyboard"),
    TOGGLE_AUDIO("toggle_audio"),
    RESET_ZOOM("reset_zoom"),
    MIDDLE_CLICK("middle_click");

    companion object {
        fun of(id: String?, fallback: RadialAction) = entries.firstOrNull { it.id == id } ?: fallback
    }
}

data class Settings(
    /** 中转服务器 host:port */
    val server: String = BuildConfig.DEFAULT_SERVER,
    /** 服务器证书指纹，空字符串表示第一次连上时记下服务器的证书（[trustedFp]），之后只认它 */
    val fingerprint: String = BuildConfig.DEFAULT_SERVER_FP,
    /** 没有填指纹时，第一次连上服务器时记下的指纹（Rust 的 serverTrust 事件），和记下它时的服务器地址 */
    val trustedServer: String = "",
    val trustedFp: String = "",
    /** 告诉对方的本机名称，空字符串表示用系统里的设备名称 */
    val deviceName: String = "",
    /** 默认画质预设（向后兼容旧版 preset 字段） */
    val preset: String = "balanced",
    /** 完整默认画质参数（含自定义分辨率 / FPS / 码率 / 自适应 / 编码） */
    val customQuality: Quality? = null,
    /** 三态界面主题 */
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** 自定义快捷键列表 */
    val shortcuts: List<ShortcutItem> = ShortcutItem.DEFAULTS,
    val touchMode: TouchMode = TouchMode.AUTO,
    /** 连接后播放对方的声音 */
    val audio: Boolean = true,
    /** 看视频时让画面与声音对齐，关闭时优先操作延迟。 */
    val avSync: Boolean = false,
    /** 视频编码格式：空字符串表示自动（双方都支持的压缩率最高的格式），否则是 `Codec.wire` */
    val codec: String = "",
    /** 电视上画面的缩放方式 */
    val tvScale: ScaleMode = ScaleMode.FIT,
    /** 控制手机时显示返回 / 主页 / 最近任务按钮 */
    val navKeys: Boolean = true,
    /** 远程画面上方显示状态信息（走的路、编码格式、帧率、分辨率、码率、解码器、解码耗时、延迟、抖动、卡顿帧） */
    val showStats: Boolean = false,
    /** 远程画面 OSD 3 档模式（关 / 简 / 详），兼容旧版布尔 showStats */
    val statsMode: StatsMode = if (showStats) StatsMode.COMPACT else StatsMode.OFF,
    /** 光标视觉反馈（十字准星环 + 点击扩散波纹） */
    val cursorFeedback: Boolean = true,
    /** 底部虚拟鼠标胶囊栏（默认关闭） */
    val virtualMouseBar: Boolean = false,
    /** PC 虚拟键盘轻透模式（默认关闭，开启后使用约 80% alpha 纯色，无模糊） */
    val keyboardTranslucent: Boolean = false,
    /** 贴边细线把手是否贴在右侧（false 为左侧） */
    val edgeHandleAtEnd: Boolean = true,
    /** 贴边细线把手的纵向位置比例（0..1，默认 0.35） */
    val edgeHandleYFraction: Float = 0.35f,
    /** 扇形选择盘 3 个扇区的自定义动作 */
    val radialUp: RadialAction = RadialAction.EXIT_REMOTE,
    val radialMid: RadialAction = RadialAction.KEYBOARD,
    val radialDown: RadialAction = RadialAction.PRIVACY_MODE,
    /** 远程会话屏幕方向模式（默认跟随设备并尊重系统方向锁）；菜单里都可以临时手动换 */
    val orientationMode: OrientationMode = OrientationMode.AUTO,
    /** 手机切换横竖屏时自动匹配对方虚拟显示器方向（默认关闭：保持电脑方向仅缩放查看） */
    val autoRotateVirtualDisplay: Boolean = false,
    /** 使用 SurfaceView 渲染远程画面（延迟更低）；关闭时使用 TextureView（兼容缩放/分屏更好） */
    val useSurfaceView: Boolean = false,
    /** 双击悬浮圆钮直接呼出或收起虚拟键盘（单击仍打开菜单） */
    val doubleTapKeyboard: Boolean = false,
    /**
     * 对方把光标画进了画面里时（拖动、缩放窗口等）也画本机的光标：跟手，只是和画面里的那个一起有两个。
     * 关掉时只看画面里的（见 [app.airhand.android.ui.session.RemoteView]）
     */
    val localCursor: Boolean = true,
    /** 外接鼠标的滚轮反过来滚（屏幕上的双指滑动不变） */
    val reverseWheel: Boolean = false,
    /** 外接鼠标滚轮的速度：百分比，[WHEEL_SPEED_MIN]..[WHEEL_SPEED_MAX] */
    val wheelSpeed: Int = 100,
    /** 外接鼠标滚轮怎么换算 */
    val wheelMode: WheelMode = WheelMode.ADAPTIVE,
    /** 外接鼠标平滑滚动：每一格拆成几小步、约 16 ms 一步发出去（加起来不变），控制 Mac 时更像触控板 */
    val smoothWheel: Boolean = false,
    /**
     * 屏幕上双指滑动的速度：百分比，100 是每 dp 1.5（见 Gestures.WHEEL_PER_DP），[TOUCH_SCROLL_MIN] 起，
     * 最多到按 dp 换算之前的速度（每像素 3），能设到多少要看屏幕密度（Gestures.maxScrollPercent）
     */
    val touchScrollSpeed: Int = 100,
    /** 屏幕上双指滑动松手后接着滚一会儿（惯性） */
    val touchScrollFling: Boolean = false,
    /** 已经看过的手势说明（trackpad / touch / tv） */
    val tipsSeen: Set<String> = emptySet(),
    /**
     * 本机的端到端加密身份：64 位十六进制的私钥（X25519，见 Rust 的 `airhand_link::secure::Identity`）。
     * 做被控端和做控制端用同一个；配对过的电脑靠它认出本机。空字符串表示还没有（见 [SettingsStore.identity]）
     */
    val identity: String = "",
    /** 更新通道：正式版（默认）/ 预发布版（见 core/Update.kt） */
    val updateChannel: UpdateChannel = UpdateChannel.STABLE,
    /** 更新源策略：自动镜像（默认）/ 仅 GitHub / 自定义镜像 */
    val updateSource: UpdateSource = UpdateSource.AUTO,
    /** 自定义镜像地址（仅 [UpdateSource.CUSTOM] 生效） */
    val updateMirrorUrl: String = "",
    /** 打开 Airhand 时自动检查更新（最多 6 小时一次） */
    val checkUpdates: Boolean = true,
    /** 允许他人远程协助本机（被控端总开关） */
    val allowRemoteAssist: Boolean = true,
) {
    /** 为现在的服务器记下的指纹（换了服务器就不算） */
    val learnedFp: String? get() = trustedFp.takeIf { it.isNotBlank() && trustedServer.trim() == server.trim() }

    /** 只读兼容旧版字段 */
    val autoRotate: Boolean get() = orientationMode == OrientationMode.AUTO

    /** 有效 OSD 档位（兼容直接修改 showStats 的旧调用方） */
    fun effectiveStatsMode(): StatsMode = when {
        statsMode != StatsMode.OFF -> statsMode
        showStats -> StatsMode.COMPACT
        else -> StatsMode.OFF
    }

    /** 同步更新 OSD 档位与兼容布尔值 */
    fun withStatsMode(mode: StatsMode): Settings = copy(
        showStats = mode != StatsMode.OFF,
        statsMode = mode,
    )

    /** 传给 Rust 的 `trust`（`airhand_android::ctl::LinkSettings`） */
    fun trustJson(): Any =
        if (trustedFp.isBlank()) JSONObject.NULL else JSONObject().put("server", trustedServer).put("fp", trustedFp)

    /** 解析有效默认画质：优先使用已保存完整参数；若编码偏好为 auto（空字符串）则按本机+对方最优协商 */
    fun resolvedQuality(fallbackCodec: Codec): Quality {
        val effectiveCodec = Codec.fromWire(codec)?.takeIf { it.standard } ?: fallbackCodec
        return customQuality?.copy(codec = effectiveCodec) ?: Preset.of(preset).quality(effectiveCodec)
    }

    /** 更新默认画质并保持 preset/codec 字段同步 */
    fun withQuality(q: Quality): Settings = copy(
        customQuality = q,
        preset = Preset.match(q)?.id ?: "custom",
        codec = q.codec.wire,
    )

    /** 仅更新画质参数（保留当前编码偏好，不把 auto 锁死成具体格式） */
    fun withQualityParams(q: Quality): Settings = copy(
        customQuality = q,
        preset = Preset.match(q)?.id ?: "custom",
    )

    /** 更新编码偏好（null = 自动优选） */
    fun withCodecPref(c: Codec?): Settings = copy(
        codec = c?.wire ?: "",
        customQuality = customQuality?.let { if (c != null) it.copy(codec = c) else it },
    )

    fun toJson(): JSONObject = JSONObject()
        .put("server", server)
        .put("fingerprint", fingerprint)
        .put("trustedServer", trustedServer)
        .put("trustedFp", trustedFp)
        .put("deviceName", deviceName)
        .put("preset", preset)
        .put("customQuality", customQuality?.toJson() ?: JSONObject.NULL)
        .put("themeMode", themeMode.id)
        .put("shortcuts", JSONArray().apply { shortcuts.forEach { put(it.toJson()) } })
        .put("touchMode", touchMode.id)
        .put("audio", audio)
        .put("avSync", avSync)
        .put("codec", codec)
        .put("tvScale", tvScale.id)
        .put("navKeys", navKeys)
        .put("showStats", effectiveStatsMode() != StatsMode.OFF)
        .put("statsMode", effectiveStatsMode().id)
        .put("cursorFeedback", cursorFeedback)
        .put("virtualMouseBar", virtualMouseBar)
        .put("keyboardTranslucent", keyboardTranslucent)
        .put("edgeHandleAtEnd", edgeHandleAtEnd)
        .put("edgeHandleYFraction", edgeHandleYFraction.toDouble())
        .put("radialUp", radialUp.id)
        .put("radialMid", radialMid.id)
        .put("radialDown", radialDown.id)
        .put("orientationMode", orientationMode.id)
        .put("autoRotateVirtualDisplay", autoRotateVirtualDisplay)
        .put("useSurfaceView", useSurfaceView)
        .put("doubleTapKeyboard", doubleTapKeyboard)
        .put("localCursor", localCursor)
        .put("reverseWheel", reverseWheel)
        .put("wheelSpeed", wheelSpeed)
        .put("wheelMode", wheelMode.id)
        .put("smoothWheel", smoothWheel)
        .put("touchScrollSpeed", touchScrollSpeed)
        .put("touchScrollFling", touchScrollFling)
        .put("tipsSeen", JSONArray(tipsSeen.toList()))
        .put("identity", identity)
        .put("updateChannel", updateChannel.id)
        .put("updateSource", updateSource.id)
        .put("updateMirrorUrl", updateMirrorUrl)
        .put("checkUpdates", checkUpdates)
        .put("allowRemoteAssist", allowRemoteAssist)

    companion object {
        const val WHEEL_SPEED_MIN = 5
        const val WHEEL_SPEED_MAX = 200
        const val WHEEL_SPEED_STEP = 5
        const val TOUCH_SCROLL_MIN = 5
        const val TOUCH_SCROLL_STEP = 5

        /** 存着的双指滑动速度认到多少（屏幕密度 5 的上限）；这台能设到多少见 Gestures.maxScrollPercent */
        const val TOUCH_SCROLL_MAX = 1000

        fun parse(o: JSONObject): Settings {
            val d = Settings()
            val tips = o.optJSONArray("tipsSeen")
            val orientationMode = o.optStringOrNull("orientationMode")?.takeIf { it.isNotBlank() }?.let { OrientationMode.of(it) }
                ?: if (o.has("autoRotate") && !o.isNull("autoRotate")) {
                    if (o.optBoolean("autoRotate", true)) OrientationMode.AUTO else OrientationMode.FOLLOW_REMOTE
                } else {
                    d.orientationMode
                }
            val parsedStatsMode = o.optStringOrNull("statsMode")?.takeIf { it.isNotBlank() }?.let { StatsMode.of(it) }
                ?: if (o.optBoolean("showStats", d.showStats)) StatsMode.COMPACT else StatsMode.OFF
            val rawHandleY = if (o.has("edgeHandleYFraction") && !o.isNull("edgeHandleYFraction")) {
                o.optDouble("edgeHandleYFraction", d.edgeHandleYFraction.toDouble()).toFloat()
            } else {
                d.edgeHandleYFraction
            }
            val safeHandleY = if (rawHandleY.isFinite()) rawHandleY.coerceIn(0.08f, 0.92f) else d.edgeHandleYFraction
            return Settings(
                server = o.optString("server", d.server).ifBlank { d.server },
                fingerprint = o.optString("fingerprint", d.fingerprint),
                trustedServer = o.optString("trustedServer", ""),
                trustedFp = o.optString("trustedFp", ""),
                deviceName = o.optString("deviceName", ""),
                preset = o.optString("preset", d.preset),
                customQuality = Quality.parse(o.optJSONObject("customQuality")),
                themeMode = ThemeMode.of(o.optStringOrNull("themeMode")),
                shortcuts = ShortcutItem.parseList(o.optJSONArray("shortcuts")),
                touchMode = TouchMode.of(o.optStringOrNull("touchMode")),
                audio = o.optBoolean("audio", d.audio),
                avSync = o.optBoolean("avSync", d.avSync),
                codec = o.optString("codec", d.codec),
                tvScale = ScaleMode.of(o.optStringOrNull("tvScale")),
                navKeys = o.optBoolean("navKeys", d.navKeys),
                showStats = parsedStatsMode != StatsMode.OFF,
                statsMode = parsedStatsMode,
                cursorFeedback = o.optBoolean("cursorFeedback", d.cursorFeedback),
                virtualMouseBar = o.optBoolean("virtualMouseBar", d.virtualMouseBar),
                keyboardTranslucent = o.optBoolean("keyboardTranslucent", d.keyboardTranslucent),
                edgeHandleAtEnd = o.optBoolean("edgeHandleAtEnd", d.edgeHandleAtEnd),
                edgeHandleYFraction = safeHandleY,
                radialUp = RadialAction.of(o.optStringOrNull("radialUp"), d.radialUp),
                radialMid = RadialAction.of(o.optStringOrNull("radialMid"), d.radialMid),
                radialDown = RadialAction.of(o.optStringOrNull("radialDown"), d.radialDown),
                orientationMode = orientationMode,
                autoRotateVirtualDisplay = o.optBoolean("autoRotateVirtualDisplay", d.autoRotateVirtualDisplay),
                useSurfaceView = o.optBoolean("useSurfaceView", d.useSurfaceView),
                doubleTapKeyboard = o.optBoolean("doubleTapKeyboard", d.doubleTapKeyboard),
                localCursor = o.optBoolean("localCursor", d.localCursor),
                reverseWheel = o.optBoolean("reverseWheel", d.reverseWheel),
                wheelSpeed = o.optInt("wheelSpeed", d.wheelSpeed).takeIf { it in WHEEL_SPEED_MIN..WHEEL_SPEED_MAX } ?: d.wheelSpeed,
                wheelMode = WheelMode.of(o.optStringOrNull("wheelMode")),
                smoothWheel = o.optBoolean("smoothWheel", d.smoothWheel),
                touchScrollSpeed = o.optInt("touchScrollSpeed", d.touchScrollSpeed).takeIf { it in TOUCH_SCROLL_MIN..TOUCH_SCROLL_MAX } ?: d.touchScrollSpeed,
                touchScrollFling = o.optBoolean("touchScrollFling", d.touchScrollFling),
                tipsSeen = if (tips == null) emptySet() else (0 until tips.length()).map { tips.getString(it) }.toSet(),
                identity = o.optString("identity", ""),
                updateChannel = UpdateChannel.of(o.optStringOrNull("updateChannel")),
                updateSource = UpdateSource.of(o.optStringOrNull("updateSource")),
                updateMirrorUrl = o.optString("updateMirrorUrl", d.updateMirrorUrl).trim().trimEnd('/'),
                checkUpdates = o.optBoolean("checkUpdates", d.checkUpdates),
                allowRemoteAssist = o.optBoolean("allowRemoteAssist", d.allowRemoteAssist),
            )
        }
    }
}

class SettingsStore(context: Context) {
    private val file = File(context.filesDir, "settings.json")
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<Settings> = _flow.asStateFlow()
    val value: Settings get() = _flow.value

    private val systemName: String = defaultDeviceName(context)

    private fun load(): Settings =
        JsonFile.read(file)?.let { runCatching { Settings.parse(JSONObject(it)) }.getOrNull() } ?: Settings()

    @Synchronized
    fun update(f: (Settings) -> Settings) {
        val next = f(_flow.value)
        if (next == _flow.value) return
        _flow.value = next
        JsonFile.write(file, next.toJson().toString())
    }

    /** 第一次连上服务器时记下的证书指纹（Rust 的 serverTrust 事件）。设置里填了指纹时用不到，也照样记着 */
    fun learnTrust(server: String, fp: String) {
        if (server.isBlank() || fp.isBlank()) return
        update { it.copy(trustedServer = server, trustedFp = fp) }
    }

    /** 告诉对方的本机名称 */
    fun deviceName(): String = value.deviceName.trim().ifEmpty { systemName }

    /** 本机的端到端加密身份（传给 Rust 的 `identity`）。还没有就生成一个并保存：X25519 的私钥就是 32 个随机字节 */
    @Synchronized
    fun identity(): String {
        value.identity.takeIf { it.length == 64 }?.let { return it }
        val bytes = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val hex = bytes.joinToString("") { "%02x".format(it) }
        update { it.copy(identity = hex) }
        return hex
    }

    /** Rust 生成了身份（没有传给它时的 identity 事件）：还没有的话记下来 */
    @Synchronized
    fun learnIdentity(key: String) {
        if (value.identity.length != 64 && key.length == 64) update { it.copy(identity = key) }
    }

    companion object {
        fun defaultDeviceName(context: Context): String {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
                runCatching {
                    SystemSettings.Global.getString(context.contentResolver, SystemSettings.Global.DEVICE_NAME)
                }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
            }
            val model = Build.MODEL ?: ""
            val maker = Build.MANUFACTURER ?: ""
            return if (model.startsWith(maker, ignoreCase = true)) model
            else "${maker.replaceFirstChar { it.uppercase() }} $model".trim()
        }
    }
}

/** 连接过的设备 */
data class SavedDevice(
    /** 6 位控制码 */
    val code: String,
    /** 用户起的名字，null 表示用对方的设备名 */
    val alias: String? = null,
    val hostName: String = "",
    val hostOs: String = "",
    /** 重连凭证（32 位十六进制）：对方不在线时可以等它上线，不算猜码 */
    val resume: String? = null,
    val lastUsed: Long = 0,
    /** 对方的端到端加密公钥（64 位十六进制，第一次连上时记下）：之后只认它 */
    val hostKey: String? = null,
    /** 控制这台 Mac 时互换外接键盘的 Ctrl 和 ⌘（会话菜单的快捷键页里开关，和桌面控制台一样按设备记住） */
    val swapCtrlCommand: Boolean = false,
) {
    fun title(): String = alias?.takeIf { it.isNotBlank() } ?: hostName.takeIf { it.isNotBlank() } ?: ""

    fun toJson(): JSONObject = JSONObject()
        .put("code", code)
        .put("alias", alias ?: JSONObject.NULL)
        .put("hostName", hostName)
        .put("hostOs", hostOs)
        .put("resume", resume ?: JSONObject.NULL)
        .put("lastUsed", lastUsed)
        .put("hostKey", hostKey ?: JSONObject.NULL)
        .put("swapCtrlCommand", swapCtrlCommand)

    companion object {
        fun parse(o: JSONObject) = SavedDevice(
            code = o.getString("code"),
            alias = o.optStringOrNull("alias"),
            hostName = o.optString("hostName"),
            hostOs = o.optString("hostOs"),
            resume = o.optStringOrNull("resume"),
            lastUsed = o.optLong("lastUsed"),
            hostKey = o.optStringOrNull("hostKey"),
            swapCtrlCommand = o.optBoolean("swapCtrlCommand"),
        )
    }
}

class DeviceStore(context: Context) {
    private val file = File(context.filesDir, "devices.json")
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<List<SavedDevice>> = _flow.asStateFlow()

    private fun load(): List<SavedDevice> {
        val text = JsonFile.read(file) ?: return emptyList()
        return runCatching {
            val a = JSONArray(text)
            (0 until a.length()).mapNotNull { runCatching { SavedDevice.parse(a.getJSONObject(it)) }.getOrNull() }
        }.getOrDefault(emptyList()).sortedByDescending { it.lastUsed }
    }

    @Synchronized
    private fun set(list: List<SavedDevice>) {
        val sorted = list.sortedByDescending { it.lastUsed }.take(MAX)
        _flow.value = sorted
        JsonFile.write(file, JSONArray(sorted.map { it.toJson() }).toString())
    }

    fun get(code: String): SavedDevice? = _flow.value.firstOrNull { it.code == code }

    /** 连上了：记下（或者更新）这台设备。`hostKey` 是这次确认过的对方公钥（第一次连上、或者用户信任了新的身份） */
    @Synchronized
    fun connected(code: String, hostName: String, hostOs: String, resume: String, hostKey: String?) {
        val old = get(code)
        val d = (old ?: SavedDevice(code)).copy(
            hostName = hostName.ifBlank { old?.hostName ?: "" },
            hostOs = hostOs.ifBlank { old?.hostOs ?: "" },
            resume = resume,
            lastUsed = System.currentTimeMillis(),
            hostKey = hostKey?.takeIf { it.isNotBlank() } ?: old?.hostKey,
        )
        set(_flow.value.filter { it.code != code } + d)
    }

    @Synchronized
    fun rename(code: String, alias: String?) {
        set(_flow.value.map { if (it.code == code) it.copy(alias = alias?.trim()?.ifEmpty { null }) else it })
    }

    @Synchronized
    fun setSwapCtrlCommand(code: String, on: Boolean) {
        set(_flow.value.map { if (it.code == code) it.copy(swapCtrlCommand = on) else it })
    }

    @Synchronized
    fun delete(code: String) = set(_flow.value.filter { it.code != code })

    /** 撤销删除 */
    @Synchronized
    fun restore(d: SavedDevice) = set(_flow.value.filter { it.code != d.code } + d)

    @Synchronized
    fun clear() = set(emptyList())

    companion object {
        const val MAX = 50
    }
}

/** 本机作为被控端时服务器分配的控制码和取回它用的密钥 */
data class HostCode(val code: Int, val secret: String)

class HostCodeStore(context: Context) {
    private val file = File(context.filesDir, "host.json")

    @Synchronized
    fun load(): HostCode? = JsonFile.read(file)?.let {
        runCatching {
            val o = JSONObject(it)
            HostCode(o.getInt("code"), o.getString("secret"))
        }.getOrNull()
    }

    @Synchronized
    fun save(c: HostCode?) {
        if (c == null) {
            AtomicFile(file).delete()
        } else {
            JsonFile.write(file, JSONObject().put("code", c.code).put("secret", c.secret).toString())
        }
    }
}

/** 配对过的一个控制端（`key`：它在端到端握手里的公钥；`since`：配对的时间，Unix 毫秒） */
data class PairedDevice(
    val key: String,
    val name: String,
    val since: Long,
    val note: String = "",
    val lastConnected: Long = 0L,
    val starred: Boolean = false,
    val permissions: SessionPermissions = SessionPermissions(),
)

/**
 * 本机作为被控端的配对状态：配对码、有人多次输错之后暂停了没有、配对过的控制端、临时码刷新策略。
 * JSON 的格式和 Rust 的 `airhand_link::host::PairingState` 一样：规则都在 Rust 那边，这里只保存和显示
 */
data class Pairing(
    val code: String,
    val locked: Boolean,
    val paired: List<PairedDevice>,
    val codeCreatedAt: Long = 0L,
    val refreshPolicy: RefreshPolicy = RefreshPolicy.AFTER_SESSION,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("code", code)
        .put("codeCreatedAt", codeCreatedAt)
        .put("refreshPolicy", refreshPolicy.wire)
        .put("locked", locked)
        .put(
            "paired",
            JSONArray(
                paired.map {
                    JSONObject()
                        .put("key", it.key)
                        .put("name", it.name)
                        .put("since", it.since)
                        .put("note", it.note)
                        .put("lastConnected", it.lastConnected)
                        .put("starred", it.starred)
                        .put("permissions", it.permissions.toJson())
                },
            ),
        )

    companion object {
        fun parse(o: JSONObject): Pairing {
            val list = o.optJSONArray("paired") ?: JSONArray()
            return Pairing(
                code = o.optString("code"),
                locked = o.optBoolean("locked"),
                paired = (0 until list.length()).mapNotNull { i ->
                    list.optJSONObject(i)?.let {
                        PairedDevice(
                            key = it.optString("key"),
                            name = it.optString("name"),
                            since = it.optLong("since"),
                            note = it.optString("note"),
                            lastConnected = it.optLong("lastConnected"),
                            starred = it.optBoolean("starred"),
                            permissions = SessionPermissions.parse(it.optJSONObject("permissions")),
                        )
                    }
                },
                codeCreatedAt = o.optLong("codeCreatedAt"),
                refreshPolicy = RefreshPolicy.fromWire(o.optStringOrNull("refreshPolicy")),
            )
        }
    }
}

/**
 * 配对状态（`pairing.json`）。共享的时候由 Rust 维护：每次变化发 `pairing` 事件，这里保存下来，下次开始共享时传回去。
 * 没在共享时才直接改它（忘掉配对过的、更换控制码时一起重来）
 */
class PairingStore(context: Context) {
    private val file = File(context.filesDir, "pairing.json")
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<Pairing?> = _flow.asStateFlow()
    val value: Pairing? get() = _flow.value

    private fun load(): Pairing? = JsonFile.read(file)?.let { runCatching { Pairing.parse(JSONObject(it)) }.getOrNull() }

    /** `null`：全部重来（下次开始共享时生成新的配对码，配对过的都忘掉） */
    @Synchronized
    fun save(p: Pairing?) {
        if (p == null) AtomicFile(file).delete() else JsonFile.write(file, p.toJson().toString())
        _flow.value = p
    }

    /** 忘掉配对过的控制端（配对码不变） */
    @Synchronized
    fun forget() {
        value?.let { save(it.copy(paired = emptyList())) }
    }

    /** 单设备撤销 */
    @Synchronized
    fun revoke(key: String) {
        val target = key.trim().lowercase()
        value?.let { save(it.copy(paired = it.paired.filterNot { d -> d.key.lowercase() == target })) }
    }

    /** 更新临时配对码刷新策略 */
    @Synchronized
    fun setRefreshPolicy(policy: RefreshPolicy) {
        value?.let { save(it.copy(refreshPolicy = policy)) }
    }

    /** 离线更新单个已配对设备权限 */
    @Synchronized
    fun updatePairedPermissions(key: String, permissions: SessionPermissions) {
        val target = key.trim().lowercase()
        value?.let { p ->
            save(
                p.copy(
                    paired = p.paired.map { d ->
                        if (d.key.lowercase() == target) d.copy(permissions = permissions) else d
                    },
                ),
            )
        }
    }
}
