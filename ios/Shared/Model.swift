import Foundation

/// 视频编码格式，与 Rust 的 `airhand_proto::session::Codec` 对应（JSON 里是 `wire`，媒体包头里是 `id`）
enum Codec: Int, CaseIterable, Codable, Identifiable {
    case h264 = 0, h265 = 1, av1 = 2

    var id: Int { rawValue }
    var wire: String { ["h264", "h265", "av1"][rawValue] }
    var label: String { ["H.264", "H.265 / HEVC", "AV1"][rawValue] }
    var short: String { ["H.264", "HEVC", "AV1"][rawValue] }

    static func fromWire(_ s: String?) -> Codec? {
        guard let s else { return nil }
        return allCases.first { $0.wire.caseInsensitiveCompare(s) == .orderedSame }
    }

    /// 压缩率从高到低（与桌面控制台相同：AV1 > HEVC > H.264）
    static let priority: [Codec] = [.av1, .h265, .h264]
}

struct SessionPermissions: Codable, Equatable {
    var watch: Bool = true
    var control: Bool = true
    var files: Bool = true
    var terminal: Bool = false
    var clipboard: Bool = true
    var privacy: Bool = false
    var adminUac: Bool = false

    enum CodingKeys: String, CodingKey {
        case watch, control, files, terminal, clipboard, privacy, adminUac
    }

    init(
        watch: Bool = true,
        control: Bool = true,
        files: Bool = true,
        terminal: Bool = false,
        clipboard: Bool = true,
        privacy: Bool = false,
        adminUac: Bool = false,
    ) {
        self.watch = watch
        self.control = control
        self.files = files
        self.terminal = terminal
        self.clipboard = clipboard
        self.privacy = privacy
        self.adminUac = adminUac
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        watch = (try? c.decode(Bool.self, forKey: .watch)) ?? true
        control = (try? c.decode(Bool.self, forKey: .control)) ?? true
        files = (try? c.decode(Bool.self, forKey: .files)) ?? true
        terminal = (try? c.decode(Bool.self, forKey: .terminal)) ?? false
        clipboard = (try? c.decode(Bool.self, forKey: .clipboard)) ?? true
        privacy = (try? c.decode(Bool.self, forKey: .privacy)) ?? false
        adminUac = (try? c.decode(Bool.self, forKey: .adminUac)) ?? false
    }

    static func parse(_ o: JSON?) -> SessionPermissions {
        guard let o else { return SessionPermissions() }
        return SessionPermissions(
            watch: o["watch"] as? Bool ?? true,
            control: o["control"] as? Bool ?? true,
            files: o["files"] as? Bool ?? true,
            terminal: o["terminal"] as? Bool ?? false,
            clipboard: o["clipboard"] as? Bool ?? true,
            privacy: o["privacy"] as? Bool ?? false,
            adminUac: o["adminUac"] as? Bool ?? false,
        )
    }

    var json: JSON {
        ["watch": watch, "control": control, "files": files, "terminal": terminal,
         "clipboard": clipboard, "privacy": privacy, "adminUac": adminUac]
    }
}

/// 画质设置，与 `QualitySettings` 对应
struct Quality: Codable, Equatable {
    var fps: Int
    var kbps: Int
    var maxShort: Int
    var adaptive = true
    var codec: Codec = .h264
    var drawCursor = false

    enum CodingKeys: String, CodingKey {
        case fps, kbps, maxShort, adaptive, codec
    }

    var json: JSON {
        var j: JSON = ["fps": fps, "bitrateKbps": kbps, "maxShort": maxShort, "adaptive": adaptive, "codec": codec.wire]
        if drawCursor { j["drawCursor"] = true }
        return j
    }

    static let fpsOptions = [15, 24, 30, 60, 90, 120]
    static let resOptions = [720, 1080, 1440, 2160, 0]
    static let minKbps = 500
    static let maxKbps = 100_000

    static func kbpsToSlider(_ kbps: Int) -> Double {
        let clamped = Double(min(max(kbps, minKbps), maxKbps))
        return (log(clamped / Double(minKbps)) / log(Double(maxKbps) / Double(minKbps))) * 100.0
    }

    static func sliderToKbps(_ v: Double) -> Int {
        let pct = min(max(v, 0.0), 100.0) / 100.0
        let raw = Double(minKbps) * pow(Double(maxKbps) / Double(minKbps), pct)
        let rounded = raw >= 10_000 ? (raw / 1000.0).rounded() * 1000.0 : (raw / 100.0).rounded() * 100.0
        return min(max(Int(rounded), minKbps), maxKbps)
    }

    static func formatKbps(_ kbps: Int) -> String {
        if kbps >= 10_000 { return "\(kbps / 1000) Mbps" }
        if kbps >= 1000 { return String(format: "%.1f Mbps", Double(kbps) / 1000.0) }
        return "\(kbps) kbps"
    }
}

/// 画质预设：与桌面控制台、Android 相同
enum Preset: String, CaseIterable, Identifiable {
    case saver, balanced, smooth, hd, native, ultra

    var id: String { rawValue }
    var fps: Int { [24, 30, 60, 60, 60, 120][index] }
    var kbps: Int { [1200, 4000, 8000, 16000, 30000, 40000][index] }
    var maxShort: Int { [720, 1080, 1080, 1440, 0, 0][index] }
    private var index: Int { Preset.allCases.firstIndex(of: self)! }

    func quality(_ codec: Codec) -> Quality { Quality(fps: fps, kbps: kbps, maxShort: maxShort, adaptive: true, codec: codec) }

    static let `default` = Preset.balanced
    static func of(_ id: String?) -> Preset { Preset(rawValue: id ?? "") ?? .default }
    static func match(_ q: Quality) -> Preset? {
        allCases.first { $0.fps == q.fps && $0.kbps == q.kbps && $0.maxShort == q.maxShort && q.adaptive }
    }
}

enum ThemeMode: String, CaseIterable, Identifiable {
    case light, dark, system
    var id: String { rawValue }
    static func of(_ id: String?) -> ThemeMode { ThemeMode(rawValue: id ?? "") ?? .system }
}

struct ShortcutItem: Codable, Equatable, Identifiable {
    var id: String
    var label: String
    var subtitle: String = ""
    var keys: [String]

    static let maxKeys = 4
    static let maxLabelLen = 5

    enum CodingKeys: String, CodingKey {
        case id, label, subtitle, keys
    }

    init(id: String, label: String, keys: [String], subtitle: String = "") {
        self.id = id
        self.label = label
        self.subtitle = subtitle
        self.keys = Self.sanitizeKeys(keys)
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        label = try c.decode(String.self, forKey: .label)
        subtitle = (try? c.decodeIfPresent(String.self, forKey: .subtitle)) ?? ""
        let rawKeys = try c.decode([String].self, forKey: .keys)
        let cleaned = Self.sanitizeKeys(rawKeys)
        if cleaned.isEmpty {
            throw DecodingError.dataCorruptedError(forKey: .keys, in: c, debugDescription: "Shortcut keys cannot be empty")
        }
        keys = cleaned
    }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(label, forKey: .label)
        try c.encode(subtitle, forKey: .subtitle)
        try c.encode(Self.sanitizeKeys(keys), forKey: .keys)
    }

    private static func sanitizeKeys(_ raw: [String]) -> [String] {
        var seen: Set<String> = []
        var out: [String] = []
        for k in raw {
            let trimmed = k.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty || seen.contains(trimmed) { continue }
            seen.insert(trimmed)
            out.append(trimmed)
            if out.count >= maxKeys { break }
        }
        return out
    }

    static let defaults: [ShortcutItem] = [
        ShortcutItem(id: "alt_f4", label: "Alt+F4", keys: ["AltLeft", "F4"], subtitle: "关闭应用"),
        ShortcutItem(id: "caps_lock", label: "Caps Lock", keys: ["CapsLock"], subtitle: "大小写锁定"),
        ShortcutItem(id: "ctrl_c", label: "Ctrl+C", keys: ["ControlLeft", "KeyC"], subtitle: "复制"),
        ShortcutItem(id: "ctrl_v", label: "Ctrl+V", keys: ["ControlLeft", "KeyV"], subtitle: "粘贴"),
        ShortcutItem(id: "ctrl_x", label: "Ctrl+X", keys: ["ControlLeft", "KeyX"], subtitle: "剪切"),
        ShortcutItem(id: "ctrl_a", label: "Ctrl+A", keys: ["ControlLeft", "KeyA"], subtitle: "全选"),
        ShortcutItem(id: "ctrl_z", label: "Ctrl+Z", keys: ["ControlLeft", "KeyZ"], subtitle: "撤销"),
        ShortcutItem(id: "ctrl_s", label: "Ctrl+S", keys: ["ControlLeft", "KeyS"], subtitle: "保存"),
        ShortcutItem(id: "win", label: "Win", keys: ["MetaLeft"], subtitle: "开始"),
        ShortcutItem(id: "win_d", label: "Win+D", keys: ["MetaLeft", "KeyD"], subtitle: "显示桌面"),
        ShortcutItem(id: "alt_tab", label: "Alt+Tab", keys: ["AltLeft", "Tab"], subtitle: "切换窗口"),
        ShortcutItem(id: "win_l", label: "Win+L", keys: ["MetaLeft", "KeyL"], subtitle: "锁屏"),
        ShortcutItem(id: "taskmgr", label: "Ctrl+Shift+Esc", keys: ["ControlLeft", "ShiftLeft", "Escape"], subtitle: "任务管理器"),
        ShortcutItem(id: "cad", label: "Ctrl+Alt+Del", keys: ["ControlLeft", "AltLeft", "Delete"], subtitle: "安全选项"),
    ]

    static let presetAddons: [ShortcutItem] = [
        ShortcutItem(id: "ctrl_c", label: "Ctrl+C", keys: ["ControlLeft", "KeyC"], subtitle: "复制"),
        ShortcutItem(id: "ctrl_v", label: "Ctrl+V", keys: ["ControlLeft", "KeyV"], subtitle: "粘贴"),
        ShortcutItem(id: "ctrl_x", label: "Ctrl+X", keys: ["ControlLeft", "KeyX"], subtitle: "剪切"),
        ShortcutItem(id: "ctrl_z", label: "Ctrl+Z", keys: ["ControlLeft", "KeyZ"], subtitle: "撤销"),
        ShortcutItem(id: "ctrl_a", label: "Ctrl+A", keys: ["ControlLeft", "KeyA"], subtitle: "全选"),
        ShortcutItem(id: "alt_tab", label: "Alt+Tab", keys: ["AltLeft", "Tab"], subtitle: "切换窗口"),
        ShortcutItem(id: "alt_f4", label: "Alt+F4", keys: ["AltLeft", "F4"], subtitle: "关闭应用"),
        ShortcutItem(id: "win_d", label: "Win+D", keys: ["MetaLeft", "KeyD"], subtitle: "显示桌面"),
        ShortcutItem(id: "taskmgr", label: "Ctrl+Shift+Esc", keys: ["ControlLeft", "ShiftLeft", "Escape"], subtitle: "任务管理器"),
        ShortcutItem(id: "cad", label: "Ctrl+Alt+Del", keys: ["ControlLeft", "AltLeft", "Delete"], subtitle: "安全选项"),
        ShortcutItem(id: "prtsc", label: "PrtSc", keys: ["PrintScreen"], subtitle: "截屏"),
        ShortcutItem(id: "f5", label: "F5", keys: ["F5"], subtitle: "刷新"),
        ShortcutItem(id: "f11", label: "F11", keys: ["F11"], subtitle: "全屏"),
    ]
}

enum RefreshPolicy: String, CaseIterable, Codable, Identifiable {
    case afterSession, hourly, daily
    var id: String { rawValue }
    static func of(_ s: String?) -> RefreshPolicy { RefreshPolicy(rawValue: s ?? "") ?? .afterSession }
}

struct PairedDeviceInfo: Codable, Equatable, Identifiable {
    var key: String
    var name: String
    var since: Int64
    var note: String = ""
    var lastConnected: Int64 = 0
    var permissions: SessionPermissions = SessionPermissions()
    var id: String { key }

    enum CodingKeys: String, CodingKey {
        case key, name, since, note, lastConnected, permissions
    }

    init(
        key: String,
        name: String,
        since: Int64,
        note: String = "",
        lastConnected: Int64 = 0,
        permissions: SessionPermissions = SessionPermissions(),
    ) {
        self.key = key
        self.name = name
        self.since = since
        self.note = note
        self.lastConnected = lastConnected
        self.permissions = permissions
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        key = try c.decode(String.self, forKey: .key)
        name = (try? c.decode(String.self, forKey: .name)) ?? ""
        since = (try? c.decode(Int64.self, forKey: .since)) ?? 0
        note = (try? c.decode(String.self, forKey: .note)) ?? ""
        lastConnected = (try? c.decode(Int64.self, forKey: .lastConnected)) ?? 0
        permissions = (try? c.decode(SessionPermissions.self, forKey: .permissions)) ?? SessionPermissions()
    }
}

enum Pairing {
    private static let charset = Set("23456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz")

    private static func isAnySpace(_ ch: Character) -> Bool {
        ch.isWhitespace || ch == "\u{00A0}" || ch == "\u{2007}" || ch == "\u{202F}" || ch == "\u{3000}"
    }

    static func isTempCode(_ raw: String) -> Bool {
        let stripped = raw.filter { !isAnySpace($0) }
        return stripped.count == 8 && stripped.allSatisfy { charset.contains($0) }
    }

    static func normalize(_ raw: String) -> String {
        let trimmed = String(raw.drop(while: isAnySpace).reversed().drop(while: isAnySpace).reversed())
        guard !trimmed.isEmpty else { return "" }
        if isTempCode(trimmed) {
            return trimmed.filter { !isAnySpace($0) }
        }
        let stripped = trimmed.filter { !isAnySpace($0) && $0 != "-" }
        if stripped.count == 6 && stripped.allSatisfy({ $0.isASCII && $0.isNumber }) {
            return stripped
        }
        return trimmed
    }

    static func isValid(_ raw: String) -> Bool {
        let norm = normalize(raw)
        if isTempCode(norm) { return true }
        return (8...64).contains(norm.count) && norm.unicodeScalars.allSatisfy {
            !CharacterSet.whitespacesAndNewlines.contains($0) && !CharacterSet.controlCharacters.contains($0)
        }
    }

    static func formatDisplay(_ raw: String) -> String {
        if isTempCode(raw) {
            let clean = raw.filter { !isAnySpace($0) }
            let idx = clean.index(clean.startIndex, offsetBy: 4)
            return "\(clean[..<idx]) \(clean[idx...])"
        }
        return Code.format(raw)
    }
}

struct ParsedInvite: Equatable {
    var code: String
    var pairing: String?
}

enum Invite {
    static func formatShare(_ formattedControlCode: String, _ formattedPairingCode: String? = nil) -> String {
        var lines = ["Airhand 远程协助", "设备 ID：\(formattedControlCode)"]
        if let p = formattedPairingCode?.trimmingCharacters(in: .whitespacesAndNewlines), !p.isEmpty {
            lines.append("验证码：\(Pairing.formatDisplay(p))")
        }
        return lines.joined(separator: "\n")
    }

    static func parse(_ text: String) -> ParsedInvite? {
        let raw = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else { return nil }
        let ns = raw as NSString
        let fullRange = NSRange(location: 0, length: ns.length)

        var code: String?
        if let idRe = try? NSRegularExpression(pattern: #"(?:设备\s*ID|Device\s*ID|控制码|Code|ID)\s*[:：]\s*([1-9](?:[\s\u{3000}\u{00A0}-]?\d){5})"#, options: [.caseInsensitive]),
           let m = idRe.firstMatch(in: raw, range: fullRange), m.numberOfRanges > 1
        {
            let digits = ns.substring(with: m.range(at: 1)).filter { $0.isASCII && $0.isNumber }
            code = Code.parse(digits)
        }
        if code == nil, raw.range(of: "airhand", options: .caseInsensitive) != nil,
           let fbRe = try? NSRegularExpression(pattern: #"\b([1-9]\d{2}[\s\u{3000}\u{00A0}-]?\d{3})\b"#),
           let m = fbRe.firstMatch(in: raw, range: fullRange), m.numberOfRanges > 1
        {
            let digits = ns.substring(with: m.range(at: 1)).filter { $0.isASCII && $0.isNumber }
            code = Code.parse(digits)
        }
        guard let code else { return nil }

        var pairing: String?
        if let pairRe = try? NSRegularExpression(pattern: #"(?:验证码|配对码|固定密码|密码|Pairing(?:\s*Code)?|Password|PIN)\s*[:：]\s*([^\r\n]+)"#, options: [.caseInsensitive]),
           let m = pairRe.firstMatch(in: raw, range: fullRange), m.numberOfRanges > 1
        {
            let tail = ns.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespaces)
            let tailNs = tail as NSString
            var candidate = tail.split(whereSeparator: \.isWhitespace).first.map(String.init) ?? ""
            if let twoRe = try? NSRegularExpression(pattern: #"^([2-9A-Za-z]{4}[\s\u{3000}\u{00A0}]+[2-9A-Za-z]{4})(?:[\s\u{3000}\u{00A0}]|$)"#),
               let tm = twoRe.firstMatch(in: tail, range: NSRange(location: 0, length: tailNs.length)), tm.numberOfRanges > 1
            {
                let two = tailNs.substring(with: tm.range(at: 1))
                if Pairing.isTempCode(two) { candidate = two }
            }
            let norm = Pairing.normalize(candidate)
            if Pairing.isValid(norm) { pairing = norm }
        }
        return ParsedInvite(code: code, pairing: pairing)
    }
}

/// 显示给用户的问题，与 Rust 的 `airhand_link::Problem` 对应（JSON 以 kind 区分）
struct Problem: Equatable, Error {
    var kind: String
    var detail: String? = nil
    var server: Int? = nil
    var client: Int? = nil
    var peer: Int? = nil
    var ours: Int? = nil

    /// 对方有意结束，或者要用户来决定（对方的身份变了、要配对码、版本不兼容），不应该自动重连
    var isFinal: Bool { Problem.final.contains(kind) }

    /// 端到端握手的问题：要用户输入配对码
    var needsPairing: Bool {
        ["pairingRequired", "pairingFailed", "pairingUnavailable", "hostKeyChanged"].contains(kind)
    }

    static let final: Set<String> = [
        "kicked", "codeChanged", "hostKeyChanged", "pairingRequired", "pairingFailed", "pairingUnavailable",
        "remoteAssistDisabled", "connectionRejected", "peerIncompatible",
    ]

    static func parse(_ o: JSON?) -> Problem {
        guard let o else { return Problem(kind: "failed", detail: "?") }
        return Problem(kind: o.str("kind") ?? "failed", detail: o.str("detail"), server: o.int("server"),
                       client: o.int("client"), peer: o.int("peer"), ours: o.int("ours"))
    }
}

/// 与中转服务器的连接状态
enum ServerState: Equatable {
    case connecting, connected, disconnected(Problem)

    static func parse(_ o: JSON?) -> ServerState {
        switch o?.str("state") {
        case "connected": return .connected
        case "disconnected": return .disconnected(Problem.parse(o?.obj("reason")))
        default: return .connecting
        }
    }

    var isConnected: Bool { if case .connected = self { return true } else { return false } }
}

struct DisplayInfo: Equatable, Identifiable {
    var index: Int
    var name: String
    var width: Int
    var height: Int
    var primary: Bool
    var id: Int { index }

    var json: JSON { ["index": index, "name": name, "x": 0, "y": 0, "width": width, "height": height, "primary": primary] }

    static func parse(_ o: JSON) -> DisplayInfo {
        DisplayInfo(index: o.int("index") ?? 0, name: o.str("name") ?? "", width: o.int("width") ?? 0,
                    height: o.int("height") ?? 0, primary: o.bool("primary"))
    }

    static func parseList(_ a: [Any]?) -> [DisplayInfo] { (a ?? []).compactMap { $0 as? JSON }.map(parse) }
}

/// 系统操作，与 Rust 的 `airhand_proto::session::SystemAction` 对应
enum SystemAction: String, CaseIterable {
    case back, home, recents, notifications, quickSettings, screenshot, lockScreen, powerMenu, volumeUp, volumeDown
}

/// 被控端是哪种系统：决定默认的操作方式、快捷键和导航键
enum OsKind: String {
    case windows, mac, linux, android, ios, unknown = ""

    static func fromWire(_ s: String?) -> OsKind {
        guard let s, !s.isEmpty else { return .unknown }
        return OsKind(rawValue: s) ?? .unknown
    }

    static func of(_ os: String?) -> OsKind {
        let s = (os ?? "").lowercased()
        if s.hasPrefix("android") { return .android }
        if s.hasPrefix("ios") || s.hasPrefix("ipados") || s.contains("iphone") || s.contains("ipad") { return .ios }
        if s.contains("windows") { return .windows }
        if s.contains("mac") || s.contains("os x") { return .mac }
        return s.trimmingCharacters(in: .whitespaces).isEmpty ? .unknown : .linux
    }

    var isPhone: Bool { self == .android || self == .ios }

    var symbol: String {
        switch self {
        case .windows: return "pc"
        case .mac: return "laptopcomputer"
        case .linux: return "desktopcomputer"
        case .android: return "smartphone"
        case .ios: return "iphone"
        case .unknown: return "display"
        }
    }
}

/// 被控端的防窥模式（会话事件 `privacy` 的 `state`），与 Rust 的 `airhand_proto::session::PrivacyState` 对应。
/// 对方是装了虚拟显示器驱动的 Windows、允许了“辅助功能”的 Mac 时才会说；不支持的被控端不说，界面也就没有这个开关
enum PrivacyState: String, CaseIterable {
    /// 开不了：Windows 没装虚拟显示器驱动 / 不是为所有用户安装的；Mac 没允许“辅助功能”
    case unavailable
    /// 被控端的设置不允许（config.toml 的 privacy_mode）
    case notAllowed
    case off
    /// 正在打开（Windows 换成虚拟显示器要几秒钟）
    case starting
    case on
    /// 刚才没能打开（对方已经恢复原样），detail 是原因
    case failed

    /// 不认识的（对方版本新增的；Rust 那边已经报成 unavailable，这里再保险一次）当作开不了
    static func fromWire(_ s: String?) -> PrivacyState { s.flatMap(PrivacyState.init(rawValue:)) ?? .unavailable }

    /// 开关是开着的：开着或者正在打开
    var active: Bool { self == .on || self == .starting }
    /// 这台被控端能开（开关可以点）
    var usable: Bool { self != .unavailable && self != .notAllowed }
}

struct HostHello {
    var hostname: String
    var os: String
    var version: String
    var displays: [DisplayInfo]
    var current: Int
    var codecs: [Codec]
    var platform: OsKind
    var touch: Bool
    var actions: [SystemAction]
}

struct EncoderInfo: Equatable {
    var codec: Codec
    var name: String
    var hardware: Bool
    var width: Int
    var height: Int
}

/// 被控端发来的提示（`NoticeView`）。`active`：`awdl` 的（对方 Mac 走 Wi-Fi、AWDL 开着；false 是撤下）
struct Notice: Equatable {
    var kind: String
    var detail: String?
    var screen = false
    var input = false
    var active = false
}

struct Stats: Equatable {
    var fps: Double
    var kbps: Double
    var rttMs: Double?
    var width: Int
    var height: Int
    var direct: Bool
    var stallPct: Double = 0
}

/// 贴边细线把手内滑 3 扇区扇形盘的可绑定动作
enum RadialAction: String, CaseIterable, Codable, Identifiable {
    case disconnect
    case keyboard
    case privacy
    case virtualMouse = "virtual_mouse"
    case touchMode = "touch_mode"
    case pcKeyboard = "pc_keyboard"
    case audio
    case resetZoom = "reset_zoom"
    case middleClick = "middle_click"

    var id: String { rawValue }

    var labelKey: String { "radial_action_\(rawValue)" }

    var symbolName: String {
        switch self {
        case .disconnect: return "rectangle.portrait.and.arrow.right"
        case .keyboard: return "keyboard"
        case .privacy: return "lock.shield"
        case .virtualMouse: return "computermouse"
        case .touchMode: return "hand.point.up.left"
        case .pcKeyboard: return "keyboard.fill"
        case .audio: return "speaker.wave.2"
        case .resetZoom: return "arrow.down.right.and.arrow.up.left"
        case .middleClick: return "capsule.portrait"
        }
    }
}

/// 远控会话屏幕方向模式（#153）
enum SessionOrientationMode: String, CaseIterable, Identifiable {
    case auto, portrait, landscape
    var id: String { rawValue }
    static func of(_ raw: String?) -> SessionOrientationMode {
        SessionOrientationMode(rawValue: raw ?? "") ?? .auto
    }
}

enum Code {
    /// 用户输入的控制码 → 6 位数字（允许空格 / 短横线），不合法返回 nil。规则与 `airhand_proto::parse_code` 相同
    static func parse(_ input: String) -> String? {
        let digits = input.filter { !$0.isWhitespace && $0 != "-" }
        guard digits.count == 6, digits.allSatisfy({ $0.isASCII && $0.isNumber }), digits.first != "0" else { return nil }
        return digits
    }

    /// 从任意文本里找出一个控制码（例如粘贴的是“控制码：123 456”）
    static func find(_ text: String?) -> String? {
        guard let text, text.count <= 200 else { return nil }
        let re = try! NSRegularExpression(pattern: #"(?<!\d)([1-9]\d{2})[\s-]?(\d{3})(?!\d)"#)
        let ns = text as NSString
        guard let m = re.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)) else { return nil }
        return ns.substring(with: m.range(at: 1)) + ns.substring(with: m.range(at: 2))
    }

    static func format(_ code: String) -> String {
        code.count == 6 ? "\(code.prefix(3)) \(code.suffix(3))" : code
    }
}
