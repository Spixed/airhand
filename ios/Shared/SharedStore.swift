import Foundation

/// App 和屏幕广播扩展共用的存储：都在 App Group 的共享目录里（没有 App Group 时退回 App 自己的目录，
/// 例如没签名的调试构建；那样扩展读不到，共享本机就用不了）。只有这台设备上 Airhand 自己的两个进程能读，
/// 不备份，卸载应用时系统一并删除。
enum SharedStore {
    static let group: String = (Bundle.main.object(forInfoDictionaryKey: "AirhandAppGroup") as? String)
        .flatMap { $0.isEmpty ? nil : $0 } ?? "group.app.airhand.ios"

    static let dir: URL = {
        let fm = FileManager.default
        let base = fm.containerURL(forSecurityApplicationGroupIdentifier: group)
            ?? fm.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let d = base.appendingPathComponent("Airhand", isDirectory: true)
        try? fm.createDirectory(at: d, withIntermediateDirectories: true)
        var u = d
        var v = URLResourceValues()
        v.isExcludedFromBackup = true
        try? u.setResourceValues(v)
        return d
    }()

    static var hasGroup: Bool { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) != nil }

    static func url(_ name: String) -> URL { dir.appendingPathComponent(name) }

    static func read<T: Decodable>(_ name: String, as: T.Type) -> T? {
        guard let d = try? Data(contentsOf: url(name)) else { return nil }
        return try? JSONDecoder().decode(T.self, from: d)
    }

    static func write<T: Encodable>(_ name: String, _ v: T) {
        guard let d = try? JSONEncoder().encode(v) else { return }
        try? d.write(to: url(name), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    static func readRaw(_ name: String) -> JSON? {
        guard let d = try? Data(contentsOf: url(name)) else { return nil }
        return Json.parse(d)
    }

    static func writeRaw(_ name: String, _ o: Any) {
        try? Json.string(o).data(using: .utf8)?.write(to: url(name), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }

    static func remove(_ name: String) { try? FileManager.default.removeItem(at: url(name)) }

    // ── 文件名 ──
    static let settingsFile = "settings.json"
    static let identityFile = "identity.json"
    /// 本机做被控端时分配到的控制码和取回它用的密钥
    static let hostCodeFile = "host.json"
    /// 配对码和配对过的控制端（Rust 的 PairingState，原样存、原样传回去）
    static let pairingFile = "pairing.json"
    /// 广播扩展的实时状态（扩展写、App 读）
    static let hostLiveFile = "host-live.json"
    /// App 发给广播扩展的命令
    static let hostCommandFile = "host-command.json"
}

/// 设置（App 和扩展都读；只有 App 写）
struct AppSettings: Codable, Equatable {
    var server: String = BuildDefaults.server
    var fingerprint: String = BuildDefaults.fingerprint
    /// 第一次连上服务器时记下的证书指纹（指纹留空时）
    var trustServer: String? = nil
    var trustFp: String? = nil
    var deviceName: String = ""
    var preset: String = Preset.default.rawValue
    /// 完整默认画质参数（包含自定义帧率、码率上限、分辨率、自适应开关）
    var customQuality: Quality? = nil
    /// 三态主题（light / dark / system）
    var themeMode: String = ThemeMode.system.rawValue
    /// 可编辑键盘快捷键
    var shortcuts: [ShortcutItem] = ShortcutItem.defaults
    /// 用户选的编码格式（空 = 自动）
    var codec: String = ""
    /// auto / trackpad / touch
    var touchMode: String = "auto"
    var audio: Bool = true
    var avSync: Bool = false
    var navKeys: Bool = true
    var localCursor: Bool = true
    var tipsShown: Bool = false
    /// 更新通道：stable（默认）/ prerelease（见 Updater.swift 的 UpdateChannel）
    var updateChannel: String = "stable"
    /// 更新源策略：auto（默认）/ github / custom
    var updateSource: String = "auto"
    /// 自定义更新镜像地址（仅 updateSource == "custom" 生效）
    var updateMirrorUrl: String = ""
    /// 回到 Airhand 时自动检查更新（最多 6 小时一次）
    var checkUpdates: Bool = true
    /// 允许他人远程协助本机
    var allowRemoteAssist: Bool = true
    /// 远程会话屏幕方向：auto / portrait / landscape（对应 #153）
    var sessionOrientation: String = "auto"
    /// 远程画面 OSD 档位：0 关 / 1 简（1 行）/ 2 详（3 行纵排）
    var osdLevel: Int = 0
    /// 可选底部虚拟鼠标胶囊栏（默认关闭，对应 #351）
    var virtualMouseBar: Bool = false
    /// PC 虚拟键盘轻透模式（默认关闭，开启后使用约 80% alpha 纯色，无模糊）
    var keyboardTranslucent: Bool = false
    /// 贴边细线把手停靠边：left / right
    var edgeHandleSide: String = "right"
    /// 贴边细线把手纵向停靠比例（0.15...0.85）
    var edgeHandleY: Double = 0.5
    /// 扇形选择盘 3 个扇区绑定的动作 ID
    var radialActions: [String] = AppSettings.defaultRadialActions
    /// 贴边把手一次性引导是否已展示
    var edgeGuideShown: Bool = false

    static let defaultRadialActions: [String] = ["disconnect", "keyboard", "privacy"]
    static let validOrientations: [String] = ["auto", "portrait", "landscape"]
    static let validHandleSides: [String] = ["left", "right"]
    static let edgeHandleYRange: ClosedRange<Double> = 0.15...0.85

    init() {}

    init(from decoder: Decoder) throws {
        // 每一项都有默认值：以后加了新的设置，旧文件照样读得出
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let d = AppSettings()
        server = (try? c.decode(String.self, forKey: .server)) ?? d.server
        fingerprint = (try? c.decode(String.self, forKey: .fingerprint)) ?? d.fingerprint
        trustServer = try? c.decode(String.self, forKey: .trustServer)
        trustFp = try? c.decode(String.self, forKey: .trustFp)
        deviceName = (try? c.decode(String.self, forKey: .deviceName)) ?? d.deviceName
        preset = (try? c.decode(String.self, forKey: .preset)) ?? d.preset
        customQuality = try? c.decodeIfPresent(Quality.self, forKey: .customQuality)
        themeMode = (try? c.decode(String.self, forKey: .themeMode)) ?? d.themeMode
        let decodedShortcuts = try? c.decode([ShortcutItem].self, forKey: .shortcuts)
        shortcuts = decodedShortcuts?.isEmpty == false ? decodedShortcuts! : d.shortcuts
        codec = (try? c.decode(String.self, forKey: .codec)) ?? d.codec
        touchMode = (try? c.decode(String.self, forKey: .touchMode)) ?? d.touchMode
        audio = (try? c.decode(Bool.self, forKey: .audio)) ?? d.audio
        avSync = (try? c.decode(Bool.self, forKey: .avSync)) ?? d.avSync
        navKeys = (try? c.decode(Bool.self, forKey: .navKeys)) ?? d.navKeys
        localCursor = (try? c.decode(Bool.self, forKey: .localCursor)) ?? d.localCursor
        tipsShown = (try? c.decode(Bool.self, forKey: .tipsShown)) ?? d.tipsShown
        updateChannel = (try? c.decode(String.self, forKey: .updateChannel)).flatMap { ["stable", "prerelease"].contains($0) ? $0 : nil } ?? d.updateChannel
        updateSource = (try? c.decode(String.self, forKey: .updateSource)).flatMap { ["auto", "github", "custom"].contains($0) ? $0 : nil } ?? d.updateSource
        updateMirrorUrl = ((try? c.decode(String.self, forKey: .updateMirrorUrl)) ?? d.updateMirrorUrl)
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        checkUpdates = (try? c.decode(Bool.self, forKey: .checkUpdates)) ?? d.checkUpdates
        allowRemoteAssist = (try? c.decode(Bool.self, forKey: .allowRemoteAssist)) ?? d.allowRemoteAssist
        sessionOrientation = (try? c.decode(String.self, forKey: .sessionOrientation))
            .flatMap { Self.validOrientations.contains($0) ? $0 : nil } ?? d.sessionOrientation
        let rawOsd = (try? c.decode(Int.self, forKey: .osdLevel)) ?? d.osdLevel
        osdLevel = min(max(rawOsd, 0), 2)
        virtualMouseBar = (try? c.decode(Bool.self, forKey: .virtualMouseBar)) ?? d.virtualMouseBar
        keyboardTranslucent = (try? c.decode(Bool.self, forKey: .keyboardTranslucent)) ?? d.keyboardTranslucent
        edgeHandleSide = (try? c.decode(String.self, forKey: .edgeHandleSide))
            .flatMap { Self.validHandleSides.contains($0) ? $0 : nil } ?? d.edgeHandleSide
        let rawY = (try? c.decode(Double.self, forKey: .edgeHandleY)) ?? d.edgeHandleY
        edgeHandleY = rawY.isFinite ? min(max(rawY, Self.edgeHandleYRange.lowerBound), Self.edgeHandleYRange.upperBound) : d.edgeHandleY
        if let rawRadial = try? c.decode([String].self, forKey: .radialActions), rawRadial.count == 3 {
            radialActions = rawRadial.enumerated().map { idx, id in
                RadialAction(rawValue: id)?.rawValue ?? Self.defaultRadialActions[idx]
            }
        } else {
            radialActions = d.radialActions
        }
        edgeGuideShown = (try? c.decode(Bool.self, forKey: .edgeGuideShown)) ?? d.edgeGuideShown
    }

    var resolvedRadialActions: [RadialAction] {
        (0..<3).map { idx in
            let raw = radialActions.indices.contains(idx) ? radialActions[idx] : Self.defaultRadialActions[idx]
            return RadialAction(rawValue: raw) ?? RadialAction(rawValue: Self.defaultRadialActions[idx]) ?? .disconnect
        }
    }

    mutating func setRadialAction(_ action: RadialAction, at index: Int) {
        guard (0..<3).contains(index) else { return }
        var next = resolvedRadialActions.map(\.rawValue)
        next[index] = action.rawValue
        radialActions = next
    }

    static func load() -> AppSettings { SharedStore.read(SharedStore.settingsFile, as: AppSettings.self) ?? AppSettings() }
    func save() { SharedStore.write(SharedStore.settingsFile, self) }

    func resolvedQuality(fallbackCodec: Codec) -> Quality {
        let effective = Codec.fromWire(codec) ?? fallbackCodec
        if var q = customQuality {
            q.codec = effective
            return q
        }
        return Preset.of(preset).quality(effective)
    }

    mutating func applyQuality(_ q: Quality) {
        customQuality = q
        preset = Preset.match(q)?.rawValue ?? "custom"
        codec = q.codec.wire
    }

    mutating func applyQualityParams(_ q: Quality) {
        customQuality = q
        preset = Preset.match(q)?.rawValue ?? "custom"
    }

    mutating func applyCodecPref(_ c: Codec?) {
        codec = c?.wire ?? ""
        if let c, var q = customQuality {
            q.codec = c
            customQuality = q
        }
    }

    /// 第一次连上服务器时记下的指纹（交给 Rust）
    var trustJson: Any {
        if let s = trustServer, let f = trustFp, fingerprint.trimmingCharacters(in: .whitespaces).isEmpty {
            return ["server": s, "fp": f]
        }
        return NSNull()
    }
}

/// 编译时写进 Info.plist 的默认服务器（AIRHAND_SERVER / AIRHAND_SERVER_FP）
enum BuildDefaults {
    static var server: String { plist("AirhandServer") }
    static var fingerprint: String { plist("AirhandServerFingerprint") }

    private static func plist(_ k: String) -> String {
        let v = (Bundle.main.object(forInfoDictionaryKey: k) as? String) ?? ""
        return v.hasPrefix("$(") ? "" : v.trimmingCharacters(in: .whitespaces)
    }
}

/// 本机的端到端加密身份（64 位十六进制的私钥）：做控制端、被控端用的是同一个，配对过的设备靠它认出本机
enum IdentityStore {
    struct File: Codable { var key: String }

    static func load() -> String? { SharedStore.read(SharedStore.identityFile, as: File.self)?.key }

    static func save(_ key: String) {
        guard key.count == 64, load() == nil else { return }
        SharedStore.write(SharedStore.identityFile, File(key: key))
    }
}

/// 本机做被控端时的控制码（固定不变，直到用户更换）
struct SavedHostCode: Codable, Equatable {
    var code: Int
    var secret: String

    static func load() -> SavedHostCode? { SharedStore.read(SharedStore.hostCodeFile, as: SavedHostCode.self) }
    func save() { SharedStore.write(SharedStore.hostCodeFile, self) }
    static func clear() { SharedStore.remove(SharedStore.hostCodeFile) }
}

/// 广播扩展的实时状态（扩展每隔一会儿、有变化时写）
struct HostLive: Codable, Equatable {
    struct Viewer: Codable, Equatable, Identifiable {
        var id: String
        var key: String
        var name: String
        var ip: String
        var safety: String
        var justPaired: Bool
        var mode: String = "watch"
        var permissions: SessionPermissions = SessionPermissions(watch: true, control: false, files: true, terminal: false, clipboard: true, privacy: false, adminUac: false)

        enum CodingKeys: String, CodingKey {
            case id, key, name, ip, safety, justPaired, mode, permissions
        }

        init(
            id: String,
            key: String,
            name: String,
            ip: String,
            safety: String,
            justPaired: Bool,
            mode: String = "watch",
            permissions: SessionPermissions = SessionPermissions(watch: true, control: false, files: true, terminal: false, clipboard: true, privacy: false, adminUac: false),
        ) {
            self.id = id
            self.key = key
            self.name = name
            self.ip = ip
            self.safety = safety
            self.justPaired = justPaired
            self.mode = mode
            self.permissions = permissions
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            id = (try? c.decode(String.self, forKey: .id)) ?? ""
            key = (try? c.decode(String.self, forKey: .key)) ?? ""
            name = (try? c.decode(String.self, forKey: .name)) ?? ""
            ip = (try? c.decode(String.self, forKey: .ip)) ?? ""
            safety = (try? c.decode(String.self, forKey: .safety)) ?? ""
            justPaired = (try? c.decode(Bool.self, forKey: .justPaired)) ?? false
            mode = (try? c.decode(String.self, forKey: .mode)) ?? "watch"
            permissions = (try? c.decode(SessionPermissions.self, forKey: .permissions))
                ?? SessionPermissions(watch: true, control: false, files: true, terminal: false, clipboard: true, privacy: false, adminUac: false)
        }
    }

    var running = false
    /// 写入的时间（秒）：扩展被系统停掉时来不及写，太旧的状态当作没在共享
    var updated: Double = 0
    /// connecting / connected / disconnected
    var server = "connecting"
    var serverProblem: String? = nil
    var code: Int? = nil
    var pairingCode: String? = nil
    var pairingLocked = false
    var pairedCount = 0
    var refreshPolicy: String = "afterSession"
    var pairedDevices: [PairedDeviceInfo] = []
    var viewers: [Viewer] = []
    var watching = false
    var audioActive = false
    var audioFailure: String? = nil

    enum CodingKeys: String, CodingKey {
        case running, updated, server, serverProblem, code, pairingCode, pairingLocked, pairedCount
        case refreshPolicy, pairedDevices, viewers, watching, audioActive, audioFailure
    }

    init() {}

    init(running: Bool = false, updated: Double = 0) {
        self.running = running
        self.updated = updated
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        running = (try? c.decode(Bool.self, forKey: .running)) ?? false
        updated = (try? c.decode(Double.self, forKey: .updated)) ?? 0
        server = (try? c.decode(String.self, forKey: .server)) ?? "connecting"
        serverProblem = try? c.decodeIfPresent(String.self, forKey: .serverProblem)
        code = try? c.decodeIfPresent(Int.self, forKey: .code)
        pairingCode = try? c.decodeIfPresent(String.self, forKey: .pairingCode)
        pairingLocked = (try? c.decode(Bool.self, forKey: .pairingLocked)) ?? false
        pairedCount = (try? c.decode(Int.self, forKey: .pairedCount)) ?? 0
        refreshPolicy = (try? c.decode(String.self, forKey: .refreshPolicy)) ?? "afterSession"
        pairedDevices = (try? c.decode([PairedDeviceInfo].self, forKey: .pairedDevices)) ?? []
        viewers = (try? c.decode([Viewer].self, forKey: .viewers)) ?? []
        watching = (try? c.decode(Bool.self, forKey: .watching)) ?? false
        audioActive = (try? c.decode(Bool.self, forKey: .audioActive)) ?? false
        audioFailure = try? c.decodeIfPresent(String.self, forKey: .audioFailure)
    }

    var isLive: Bool { running && Date().timeIntervalSince1970 - updated < 6 }

    static func load() -> HostLive? { SharedStore.read(SharedStore.hostLiveFile, as: HostLive.self) }
    func save() { SharedStore.write(SharedStore.hostLiveFile, self) }
}

/// App 发给广播扩展的命令
struct HostCommand: Codable {
    var id: String
    /// kickAll / newCode / newPairingCode / forgetPaired / setRefreshPolicy / revokePaired / setAllowRemoteAssist / grantSessionPermissions / downgradeSessionWatch / updatePairedPermissions / stop
    var op: String
    var arg: String? = nil
    var payload: String? = nil

    static func send(_ op: String, arg: String? = nil, payload: String? = nil) {
        SharedStore.write(SharedStore.hostCommandFile, HostCommand(id: UUID().uuidString, op: op, arg: arg, payload: payload))
        IPC.post(IPC.hostCommand)
    }
}

/// 配对状态（Rust 的 PairingState：`{code, refreshPolicy, locked, paired:[{key,name,since,note,lastConnected}]}`），原样存着
enum PairingFile {
    static func load() -> JSON? { SharedStore.readRaw(SharedStore.pairingFile) }
    static func save(_ state: Any) { SharedStore.writeRaw(SharedStore.pairingFile, state) }
    static var pairedCount: Int { (load()?.arr("paired") ?? []).count }

    /// 忘掉配对过的设备（没在共享时直接改文件）
    static func forgetPaired() {
        guard var s = load() else { return }
        s["paired"] = [Any]()
        save(s)
    }

    static func revoke(_ key: String) {
        guard var s = load() else { return }
        let target = key.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let next = (s.arr("paired") ?? []).filter { (($0 as? JSON)?.str("key") ?? "").lowercased() != target }
        s["paired"] = next
        save(s)
    }

    static func setRefreshPolicy(_ policy: RefreshPolicy) {
        guard var s = load() else { return }
        s["refreshPolicy"] = policy.rawValue
        save(s)
    }

    static func updatePairedPermissions(_ key: String, permissions: SessionPermissions) {
        guard var s = load() else { return }
        let target = key.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let next: [Any] = (s.arr("paired") ?? []).map { item in
            guard var o = item as? JSON, (o.str("key") ?? "").lowercased() == target else { return item }
            o["permissions"] = permissions.json
            return o
        }
        s["paired"] = next
        save(s)
    }

    /// 换一个配对码：下次开始共享时由 Rust 生成
    static func reset() { SharedStore.remove(SharedStore.pairingFile) }
}

/// 进程之间的通知（Darwin notify）：只是“有变化了，去读文件”
enum IPC {
    static let hostLive = "app.airhand.ios.host.live"
    static let hostCommand = "app.airhand.ios.host.command"

    private final class Box { let f: () -> Void; init(_ f: @escaping () -> Void) { self.f = f } }
    private static var boxes: [String: Box] = [:]
    private static let lock = NSLock()

    static func post(_ name: String) {
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName(name as CFString), nil, nil, true)
    }

    /// 观察一个通知（每个名字一个回调，在主线程上调用）
    static func observe(_ name: String, _ f: @escaping () -> Void) {
        lock.lock()
        defer { lock.unlock() }
        let box = Box(f)
        if let old = boxes[name] {
            CFNotificationCenterRemoveObserver(CFNotificationCenterGetDarwinNotifyCenter(), Unmanaged.passUnretained(old).toOpaque(),
                                               CFNotificationName(name as CFString), nil)
        }
        boxes[name] = box
        CFNotificationCenterAddObserver(CFNotificationCenterGetDarwinNotifyCenter(), Unmanaged.passUnretained(box).toOpaque(), { _, observer, _, _, _ in
            guard let observer else { return }
            let box = Unmanaged<Box>.fromOpaque(observer).takeUnretainedValue()
            DispatchQueue.main.async { box.f() }
        }, name as CFString, nil, .deliverImmediately)
    }
}
