package app.airhand.android.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 视频编码格式，与 Rust 的 `airhand_proto::session::Codec` 对应（JSON 里是 `wire`，媒体包头里是 `id`）。
 *
 * `standard` 为 `false` 的扩展格式（如上游新增的 `RIV` / `AV1 4:4:4`）仅用于兼容识别 ID 与协议协商，
 * 本机不会将其上报到 `decodable` / `encodable` 能力列表，也不会放入 [PRIORITY]，通信时会自动回退到标准格式。
 */
enum class Codec(
    val id: Int,
    val wire: String,
    val mime: String,
    val label: String,
    val standard: Boolean = true,
) {
    H264(0, "h264", "video/avc", "H.264"),
    H265(1, "h265", "video/hevc", "H.265 / HEVC"),
    AV1(2, "av1", "video/av01", "AV1"),
    RIV(3, "riv", "video/riv", "RIV", standard = false),
    AV1_HIGH(4, "av1High", "video/av01", "AV1 4:4:4", standard = false);

    companion object {
        /** 不分大小写：之前的版本在设置里存的是 "H264" 这样的；同时兼容 av1_high / av1-high 别名 */
        fun fromWire(s: String?): Codec? {
            if (s.isNullOrBlank()) return null
            val norm = s.trim()
            entries.firstOrNull { it.wire.equals(norm, ignoreCase = true) }?.let { return it }
            return when (norm.lowercase(java.util.Locale.US)) {
                "av1_high", "av1-high", "av1444", "av1_444" -> AV1_HIGH
                else -> null
            }
        }

        /** 兼容字符串名称与数字编号（Rust `open_enum!` 遇到未知编号时会以 JSON 整数序列化） */
        fun fromWireOrId(raw: Any?): Codec? = when (raw) {
            is Number -> fromId(raw.toInt())
            is String -> raw.toIntOrNull()?.let(::fromId) ?: fromWire(raw)
            else -> null
        }

        /** 媒体包头里的编号；不认识的格式（对方版本更新）为 null，不猜成 H.264 */
        fun fromId(id: Int): Codec? = entries.firstOrNull { it.id == id }

        /** 压缩率从高到低（仅包含本机支持的标准格式：AV1 > HEVC > H.264） */
        val PRIORITY = listOf(AV1, H265, H264)
    }
}

/** 画质设置，与 `QualitySettings` 对应（JSON 是 camelCase，和其它界面 JSON 一样） */
data class Quality(
    val fps: Int,
    val kbps: Int,
    val maxShort: Int,
    val adaptive: Boolean = true,
    val codec: Codec = Codec.H264,
    val drawCursor: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("fps", fps)
        .put("bitrateKbps", kbps)
        .put("maxShort", maxShort)
        .put("adaptive", adaptive)
        .put("codec", codec.wire)
        .apply { if (drawCursor) put("drawCursor", true) }

    companion object {
        val FPS_OPTIONS = listOf(15, 24, 30, 60, 90, 120)
        val RES_OPTIONS = listOf(720, 1080, 1440, 2160, 0)
        const val MIN_KBPS = 500
        const val MAX_KBPS = 100_000

        fun kbpsToSlider(kbps: Int): Float {
            val c = kbps.coerceIn(MIN_KBPS, MAX_KBPS).toDouble()
            return (kotlin.math.ln(c / MIN_KBPS) / kotlin.math.ln(MAX_KBPS.toDouble() / MIN_KBPS)).toFloat() * 100f
        }

        fun sliderToKbps(v: Float): Int {
            val pct = v.coerceIn(0f, 100f).toDouble() / 100.0
            val raw = MIN_KBPS * Math.pow(MAX_KBPS.toDouble() / MIN_KBPS, pct)
            val rounded = if (raw >= 10000) Math.round(raw / 1000.0) * 1000 else Math.round(raw / 100.0) * 100
            return rounded.toInt().coerceIn(MIN_KBPS, MAX_KBPS)
        }

        fun formatKbps(kbps: Int): String = when {
            kbps >= 10000 -> "${kbps / 1000} Mbps"
            kbps >= 1000 -> String.format(java.util.Locale.US, "%.1f Mbps", kbps / 1000.0)
            else -> "$kbps kbps"
        }

        fun parse(o: JSONObject?): Quality? {
            if (o == null) return null
            val base = Preset.DEFAULT.quality(Codec.H264)
            return Quality(
                fps = o.optInt("fps", base.fps).coerceIn(1, 120),
                kbps = o.optInt("bitrateKbps", base.kbps).coerceIn(MIN_KBPS, MAX_KBPS),
                maxShort = o.optInt("maxShort", base.maxShort).coerceAtLeast(0),
                adaptive = o.optBoolean("adaptive", base.adaptive),
                codec = Codec.fromWireOrId(o.opt("codec"))?.takeIf { it.standard } ?: Codec.H264,
            )
        }
    }
}

/** 画质预设：与桌面控制台（client/src/lib/quality-core.ts）相同 */
enum class Preset(val id: String, val fps: Int, val kbps: Int, val maxShort: Int) {
    SAVER("saver", 24, 1200, 720),
    BALANCED("balanced", 30, 4000, 1080),
    SMOOTH("smooth", 60, 8000, 1080),
    HD("hd", 60, 16000, 1440),
    NATIVE("native", 60, 30000, 0),
    ULTRA("ultra", 120, 40000, 0);

    fun quality(codec: Codec) =
        Quality(fps, kbps, maxShort, true, codec)

    companion object {
        val DEFAULT = BALANCED
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: DEFAULT
        fun match(q: Quality) = entries.firstOrNull {
            it.fps == q.fps && it.kbps == q.kbps && it.maxShort == q.maxShort && q.adaptive
        }
    }
}

/**
 * 显示给用户的问题，与 Rust 的 `airhand_link::Problem` 对应（JSON 以 kind 区分）。
 * 文字由 [Messages] 按本机语言生成。
 */
data class Problem(
    val kind: String,
    val detail: String? = null,
    val server: Int? = null,
    val client: Int? = null,
    /** peerIncompatible：对方和本机的会话版本（对方的大就是本机该更新） */
    val peer: Int? = null,
    val ours: Int? = null,
) {
    /** 对方有意结束，或者要用户来决定（对方的身份变了、要配对码、版本不兼容），不应该自动重连 */
    val isFinal get() = kind in FINAL

    /**
     * 端到端握手的问题：要用户输入配对码。对方的身份变了也是：用户确认是对方重装了之后重新配对，
     * 不能不验证就换成新的身份（见 airhand_proto::handshake 的"身份"）
     */
    val needsPairing get() =
        kind == "pairingRequired" || kind == "pairingFailed" || kind == "pairingUnavailable" || kind == "hostKeyChanged"

    companion object {
        private val FINAL = setOf(
            "kicked",
            "codeChanged",
            "hostKeyChanged",
            "pairingRequired",
            "pairingFailed",
            "pairingUnavailable",
            "remoteAssistDisabled",
            "connectionRejected",
            "peerIncompatible",
        )

        fun parse(o: JSONObject?): Problem = if (o == null) Problem("failed", "?") else Problem(
            kind = o.optString("kind", "failed"),
            detail = o.optStringOrNull("detail"),
            server = if (o.has("server")) o.optInt("server") else null,
            client = if (o.has("client")) o.optInt("client") else null,
            peer = if (o.has("peer")) o.optInt("peer") else null,
            ours = if (o.has("ours")) o.optInt("ours") else null,
        )
    }
}

/** 与中转服务器的连接状态 */
sealed interface ServerState {
    data object Connecting : ServerState
    data object Connected : ServerState
    data class Disconnected(val reason: Problem) : ServerState

    companion object {
        fun parse(o: JSONObject): ServerState = when (o.optString("state")) {
            "connected" -> Connected
            "disconnected" -> Disconnected(Problem.parse(o.optJSONObject("reason")))
            else -> Connecting
        }
    }
}

data class DisplayInfo(val index: Int, val name: String, val width: Int, val height: Int, val primary: Boolean) {
    fun toJson(): JSONObject = JSONObject()
        .put("index", index).put("name", name).put("x", 0).put("y", 0)
        .put("width", width).put("height", height).put("primary", primary)

    companion object {
        fun parse(o: JSONObject) = DisplayInfo(
            o.optInt("index"), o.optString("name"), o.optInt("width"), o.optInt("height"), o.optBoolean("primary"),
        )

        fun parseList(a: JSONArray?): List<DisplayInfo> =
            if (a == null) emptyList() else (0 until a.length()).map { parse(a.getJSONObject(it)) }
    }
}

/** 被控端会话开始时的信息（`SessionEvent::Hello`） */
data class HostHello(
    val hostname: String,
    val os: String,
    val version: String,
    val displays: List<DisplayInfo>,
    val current: Int,
    val codecs: List<Codec>,
    val platform: OsKind,
    /** 能接收多点触摸 */
    val touch: Boolean,
    /** 支持的系统操作（返回、主页……） */
    val actions: List<SystemAction>,
)

/** 系统操作，与 Rust 的 `airhand_proto::session::SystemAction` 对应（JSON 里的名字是 camelCase） */
enum class SystemAction(val wire: String) {
    BACK("back"),
    HOME("home"),
    RECENTS("recents"),
    NOTIFICATIONS("notifications"),
    QUICK_SETTINGS("quickSettings"),
    SCREENSHOT("screenshot"),
    LOCK_SCREEN("lockScreen"),
    POWER_MENU("powerMenu"),
    VOLUME_UP("volumeUp"),
    VOLUME_DOWN("volumeDown");

    companion object {
        fun fromWire(s: String?) = entries.firstOrNull { it.wire == s }
    }
}

data class EncoderInfo(val codec: Codec, val name: String, val hardware: Boolean, val width: Int, val height: Int)

/** 被控端发来的提示（`NoticeView`）。`active`：`awdl` 的（对方 Mac 走 Wi-Fi、AWDL 开着；false 是撤下） */
data class Notice(
    val kind: String,
    val detail: String? = null,
    val screen: Boolean = false,
    val input: Boolean = false,
    val active: Boolean = false,
)

/**
 * `direct`：画面是从直连来的（两台设备之间打通的路，不经过服务器），否则经过中转。
 * `jitterMs`：往返时延前后两次相差多少（平滑过），还没量过两次时为 null；
 * `stallPct`：最近收到的画面里受丢包影响的占百分之几（等重传卡住过的，或者收到了却解不了、跳过的）。
 */
data class Stats(
    val fps: Float,
    val kbps: Float,
    val rttMs: Float?,
    val width: Int,
    val height: Int,
    val direct: Boolean,
    val jitterMs: Float?,
    val stallPct: Float,
)

/** 本机的视频解码器（画面上方的状态信息用）：`hardware` 是不是硬件解码；`decodeMs` 一帧解码要多久（平滑过），还没解出来时为 null */
data class DecoderStats(
    val codec: Codec,
    val name: String,
    val hardware: Boolean,
    val decodeMs: Float?,
)

/**
 * 被控端是哪种系统：决定默认的操作方式、快捷键和导航键。
 * 连上之后以被控端报告的平台（`HostHello.platform`）为准；连上之前（例如"我的设备"里的图标）按系统名称猜
 */
enum class OsKind(val wire: String) {
    WINDOWS("windows"), MAC("mac"), LINUX("linux"), ANDROID("android"), IOS("ios"), UNKNOWN("");

    companion object {
        fun fromWire(s: String?): OsKind = entries.firstOrNull { it.wire == s && s.isNotEmpty() } ?: UNKNOWN

        fun of(os: String?): OsKind {
            val s = os?.lowercase() ?: return UNKNOWN
            return when {
                s.startsWith("android") -> ANDROID
                s.startsWith("ios") || s.startsWith("ipados") -> IOS
                s.contains("windows") -> WINDOWS
                s.contains("mac") || s.contains("os x") -> MAC
                s.isNotBlank() -> LINUX
                else -> UNKNOWN
            }
        }
    }
}

/**
 * 被控端的防窥模式（会话事件 `privacy` 的 `state`），与 Rust 的 `airhand_proto::session::PrivacyState` 对应。
 * 对方是装了虚拟显示器驱动的 Windows、允许了"辅助功能"的 Mac 时才会说；不支持的被控端不说，界面也就没有这个开关
 */
enum class PrivacyState(val wire: String) {
    /** 这台被控端开不了：Windows 没装虚拟显示器驱动 / 不是为所有用户安装的；Mac 没允许"辅助功能" */
    UNAVAILABLE("unavailable"),

    /** 被控端的设置不允许（config.toml 的 privacy_mode） */
    NOT_ALLOWED("notAllowed"),
    OFF("off"),

    /** 正在打开（Windows 换成虚拟显示器要几秒钟） */
    STARTING("starting"),
    ON("on"),

    /** 刚才没能打开（对方已经恢复原样），detail 是原因 */
    FAILED("failed");

    /** 开关是开着的：开着或者正在打开 */
    val active get() = this == ON || this == STARTING

    /** 这台被控端能开（开关可以点） */
    val usable get() = this != UNAVAILABLE && this != NOT_ALLOWED

    companion object {
        /** 不认识的（对方版本新增的；Rust 那边已经报成 unavailable，这里再保险一次）当作开不了 */
        fun fromWire(s: String?): PrivacyState = entries.firstOrNull { it.wire == s } ?: UNAVAILABLE
    }
}

object Code {
    /** 用户输入的控制码 → 6 位数字（允许空格 / 短横线），不合法返回 null。规则与 `airhand_proto::parse_code` 相同 */
    fun parse(input: String): String? {
        val digits = input.filter { !it.isWhitespace() && it != '-' }
        if (digits.length != 6 || !digits.all { it in '0'..'9' } || digits[0] == '0') return null
        return digits
    }

    /** 从任意文本里找出一个控制码（例如粘贴的是"控制码：123 456"） */
    fun find(text: String?): String? {
        if (text == null || text.length > 200) return null
        val m = Regex("(?<!\\d)([1-9]\\d{2})[\\s-]?(\\d{3})(?!\\d)").find(text) ?: return null
        return m.groupValues[1] + m.groupValues[2]
    }

    fun format(code: String): String = if (code.length == 6) code.substring(0, 3) + " " + code.substring(3) else code
}

enum class ThemeMode(val id: String) {
    LIGHT("light"), DARK("dark"), SYSTEM("system");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/** 细粒度会话权限（与 Rust `SessionPermissions` camelCase JSON 一致） */
data class SessionPermissions(
    val watch: Boolean = true,
    val control: Boolean = true,
    val files: Boolean = true,
    val terminal: Boolean = false,
    val clipboard: Boolean = true,
    val privacy: Boolean = false,
    val adminUac: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("watch", watch)
        .put("control", control)
        .put("files", files)
        .put("terminal", terminal)
        .put("clipboard", clipboard)
        .put("privacy", privacy)
        .put("adminUac", adminUac)

    companion object {
        fun parse(o: JSONObject?): SessionPermissions {
            if (o == null) return SessionPermissions()
            return SessionPermissions(
                watch = o.optBoolean("watch", true),
                control = o.optBoolean("control", true),
                files = o.optBoolean("files", true),
                terminal = o.optBoolean("terminal", false),
                clipboard = o.optBoolean("clipboard", true),
                privacy = o.optBoolean("privacy", false),
                adminUac = o.optBoolean("adminUac", false),
            )
        }
    }
}

data class ShortcutItem(
    val id: String,
    val label: String,
    val keys: List<String>,
    val subtitle: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("label", label)
        .put("subtitle", subtitle)
        .put("keys", JSONArray(keys))

    companion object {
        const val MAX_KEYS = 4
        const val MAX_LABEL_LEN = 5

        val DEFAULTS = listOf(
            ShortcutItem("alt_f4", "Alt+F4", listOf("AltLeft", "F4"), "关闭应用"),
            ShortcutItem("caps_lock", "Caps Lock", listOf("CapsLock"), "大小写锁定"),
            ShortcutItem("ctrl_c", "Ctrl+C", listOf("ControlLeft", "KeyC"), "复制"),
            ShortcutItem("ctrl_v", "Ctrl+V", listOf("ControlLeft", "KeyV"), "粘贴"),
            ShortcutItem("ctrl_x", "Ctrl+X", listOf("ControlLeft", "KeyX"), "剪切"),
            ShortcutItem("ctrl_a", "Ctrl+A", listOf("ControlLeft", "KeyA"), "全选"),
            ShortcutItem("ctrl_z", "Ctrl+Z", listOf("ControlLeft", "KeyZ"), "撤销"),
            ShortcutItem("ctrl_s", "Ctrl+S", listOf("ControlLeft", "KeyS"), "保存"),
            ShortcutItem("win", "Win", listOf("MetaLeft"), "开始"),
            ShortcutItem("win_d", "Win+D", listOf("MetaLeft", "KeyD"), "显示桌面"),
            ShortcutItem("alt_tab", "Alt+Tab", listOf("AltLeft", "Tab"), "切换窗口"),
            ShortcutItem("win_l", "Win+L", listOf("MetaLeft", "KeyL"), "锁屏"),
            ShortcutItem("taskmgr", "Ctrl+Shift+Esc", listOf("ControlLeft", "ShiftLeft", "Escape"), "任务管理器"),
            ShortcutItem("cad", "Ctrl+Alt+Del", listOf("ControlLeft", "AltLeft", "Delete"), "安全选项"),
        )

        val PRESET_ADDONS = listOf(
            ShortcutItem("ctrl_c", "Ctrl+C", listOf("ControlLeft", "KeyC"), "复制"),
            ShortcutItem("ctrl_v", "Ctrl+V", listOf("ControlLeft", "KeyV"), "粘贴"),
            ShortcutItem("ctrl_x", "Ctrl+X", listOf("ControlLeft", "KeyX"), "剪切"),
            ShortcutItem("ctrl_z", "Ctrl+Z", listOf("ControlLeft", "KeyZ"), "撤销"),
            ShortcutItem("ctrl_a", "Ctrl+A", listOf("ControlLeft", "KeyA"), "全选"),
            ShortcutItem("alt_tab", "Alt+Tab", listOf("AltLeft", "Tab"), "切换窗口"),
            ShortcutItem("alt_f4", "Alt+F4", listOf("AltLeft", "F4"), "关闭应用"),
            ShortcutItem("win_d", "Win+D", listOf("MetaLeft", "KeyD"), "显示桌面"),
            ShortcutItem("taskmgr", "Ctrl+Shift+Esc", listOf("ControlLeft", "ShiftLeft", "Escape"), "任务管理器"),
            ShortcutItem("cad", "Ctrl+Alt+Del", listOf("ControlLeft", "AltLeft", "Delete"), "安全选项"),
            ShortcutItem("prtsc", "PrtSc", listOf("PrintScreen"), "截屏"),
            ShortcutItem("f5", "F5", listOf("F5"), "刷新"),
            ShortcutItem("f11", "F11", listOf("F11"), "全屏"),
        )

        fun parseList(arr: JSONArray?): List<ShortcutItem> {
            if (arr == null) return DEFAULTS
            val out = ArrayList<ShortcutItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                val label = o.optString("label")
                if (label.isBlank()) continue
                val subtitle = o.optString("subtitle", "")
                val ks = o.optJSONArray("keys") ?: continue
                val keys = (0 until ks.length())
                    .mapNotNull { j -> ks.optString(j).takeIf { it.isNotBlank() } }
                    .distinct()
                    .take(MAX_KEYS)
                if (keys.isNotEmpty()) out += ShortcutItem(id, label, keys, subtitle)
            }
            return out.ifEmpty { DEFAULTS }
        }
    }
}

enum class RefreshPolicy(val wire: String) {
    AFTER_SESSION("afterSession"),
    HOURLY("hourly"),
    DAILY("daily");

    companion object {
        fun fromWire(s: String?): RefreshPolicy = entries.firstOrNull { it.wire == s } ?: AFTER_SESSION
    }
}

object Pairing {
    private val PAIRING_CHARSET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz".toSet()

    private fun isAnySpace(ch: Char): Boolean =
        ch.isWhitespace() || Character.isSpaceChar(ch) || ch == '\u00A0' || ch == '\u2007' || ch == '\u202F' || ch == '\u3000'

    fun isTempCode(raw: String): Boolean {
        val s = raw.filterNot(::isAnySpace)
        return s.length == 8 && s.all { it in PAIRING_CHARSET }
    }

    fun normalize(raw: String): String {
        val t = raw.trim { isAnySpace(it) }
        if (t.isEmpty()) return ""
        if (isTempCode(t)) return t.filterNot(::isAnySpace)
        val stripped = t.filter { !isAnySpace(it) && it != '-' }
        return if (stripped.length == 6 && stripped.all(Char::isDigit)) stripped else t
    }

    fun isValid(raw: String): Boolean {
        val n = normalize(raw)
        if (isTempCode(n)) return true
        return n.length in 8..64 && n.none { isAnySpace(it) || it.isISOControl() }
    }

    fun formatDisplay(raw: String): String {
        if (isTempCode(raw)) {
            val clean = raw.filterNot(::isAnySpace)
            return "${clean.substring(0, 4)} ${clean.substring(4)}"
        }
        return Code.format(raw)
    }
}

data class ParsedInvite(val code: String, val pairing: String?)

object Invite {
    private val ID_REGEX = Regex(
        """(?:设备\s*ID|Device\s*ID|控制码|Code|ID)\s*[:：]\s*([1-9](?:[\s\u3000\u00A0-]?\d){5})""",
        RegexOption.IGNORE_CASE,
    )
    private val FALLBACK_ID_REGEX = Regex("""\b([1-9]\d{2}[\s\u3000\u00A0-]?\d{3})\b""")
    private val PAIR_REGEX = Regex(
        """(?:验证码|配对码|固定密码|密码|Pairing(?:\s*Code)?|Password|PIN)\s*[:：]\s*([^\r\n]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val SPACE_TWO_GROUP_REGEX = Regex("""^([2-9A-Za-z]{4}[\s\u3000\u00A0]+[2-9A-Za-z]{4})(?:[\s\u3000\u00A0]|$)""")

    fun formatShare(formattedControlCode: String, formattedPairingCode: String? = null): String {
        val lines = mutableListOf("Airhand 远程协助", "设备 ID：$formattedControlCode")
        val pair = formattedPairingCode?.trim()?.takeIf { it.isNotEmpty() }
        if (pair != null) {
            lines += "验证码：${Pairing.formatDisplay(pair)}"
        }
        return lines.joinToString("\n")
    }

    fun parse(text: String?): ParsedInvite? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null

        var code: String? = ID_REGEX.find(raw)?.let { m ->
            val digits = m.groupValues[1].filter(Char::isDigit)
            Code.parse(digits)
        }
        if (code == null && raw.contains("airhand", ignoreCase = true)) {
            code = FALLBACK_ID_REGEX.find(raw)?.let { m ->
                val digits = m.groupValues[1].filter(Char::isDigit)
                Code.parse(digits)
            }
        }
        if (code == null) return null

        var pairing: String? = null
        val pm = PAIR_REGEX.find(raw)
        if (pm != null) {
            val tail = pm.groupValues[1].trim()
            val twoGroup = SPACE_TWO_GROUP_REGEX.find(tail)?.groupValues?.get(1)
            val candidate = if (twoGroup != null && Pairing.isTempCode(twoGroup)) {
                twoGroup
            } else {
                tail.split(Regex("""\s+"""), limit = 2)[0]
            }
            val norm = Pairing.normalize(candidate)
            if (Pairing.isValid(norm)) pairing = norm
        }
        return ParsedInvite(code, pairing)
    }
}

fun JSONObject.optStringOrNull(key: String): String? = if (has(key) && !isNull(key)) optString(key) else null

fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
