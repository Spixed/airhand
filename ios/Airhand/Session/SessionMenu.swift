import SwiftUI
import UIKit

struct SessionMenuActions {
    var keyboard: (KeyboardPanelMode) -> Void
    var fit: () -> Void
    var rotate: (() -> Void)?
    var selectOrientation: (SessionOrientationMode) -> Void
    var files: () -> Void
    var mode: (String) -> Void
    var openGame: () -> Void
    var editGame: (GameLayout) -> Void
    var openShortcutEditor: (ShortcutItem?) -> Void
    var sendCombo: ([String]) -> Void
    var reconnect: () -> Void
    var tips: () -> Void
    var disconnect: () -> Void
    var minimize: () -> Void
}

enum SessionDrawerTab: Int, CaseIterable, Identifiable {
    case common, media, controls, shortcuts, help
    var id: Int { rawValue }

    var labelKey: String {
        switch self {
        case .common: return "drawer_tab_common"
        case .media: return "drawer_tab_media"
        case .controls: return "drawer_tab_controls"
        case .shortcuts: return "drawer_tab_shortcuts"
        case .help: return "drawer_tab_help"
        }
    }

    var symbolName: String {
        switch self {
        case .common: return "bolt.fill"
        case .media: return "sparkles.tv"
        case .controls: return "hand.draw"
        case .shortcuts: return "command"
        case .help: return "questionmark.circle"
        }
    }
}

@Observable
final class DrawerState {
    var tab: SessionDrawerTab = .common
}

/// 纯实色双栏镜像侧滑控制抽屉（零模糊 / 零 Liquid Glass）：
/// - 外侧固定 64pt 分类 Rail（顶部带收起按钮），根据把手停靠边自动左右镜像；
/// - 支持向外跟手滑动 + 速度阈值弹性收起；
/// - 内部嵌 SwiftUI 滚动内容区，底部常驻醒目退出远控按钮（触发二次确认弹窗）。
final class SessionDrawerContainerView: UIView, UIGestureRecognizerDelegate {
    var onClose: () -> Void = {}
    var onExitRequested: () -> Void = {}

    private let app: AppModel
    private let session: RemoteSession
    private let ui: SessionUIState
    private let drawerState = DrawerState()
    private let actions: SessionMenuActions

    private let scrim = UIControl()
    private let card = UIView()
    private let rail = UIView()
    private let railCollapseBtn = UIButton(type: .system)
    private let railDivider = UIView()
    private let railStack = UIStackView()
    private let sideDivider = UIView()
    private let contentContainer = UIView()
    private let contentHost: UIHostingController<SessionDrawerContentView>

    private var railButtons: [SessionDrawerTab: UIButton] = [:]
    private var railIndicators: [SessionDrawerTab: UIView] = [:]
    private var atRightEdge = true
    private var isOpen = false
    private var slideProgress: CGFloat = 0
    private var safeInsets: UIEdgeInsets = .zero
    private var panStartProgress: CGFloat = 1

    private static let railWidth: CGFloat = 64
    private static let bgDark = UIColor(red: 14 / 255, green: 15 / 255, blue: 17 / 255, alpha: 1)
    private static let surfaceDark = UIColor(red: 26 / 255, green: 28 / 255, blue: 31 / 255, alpha: 1)
    private static let borderDark = UIColor(red: 45 / 255, green: 51 / 255, blue: 59 / 255, alpha: 1)
    private static let accentBlue = UIColor(red: 59 / 255, green: 130 / 255, blue: 246 / 255, alpha: 1)
    private static let mutedText = UIColor(red: 156 / 255, green: 163 / 255, blue: 175 / 255, alpha: 1)
    private static let activeLens = UIColor(red: 59 / 255, green: 130 / 255, blue: 246 / 255, alpha: 0.16)

    init(parent: UIViewController, app: AppModel, session: RemoteSession, ui: SessionUIState, actions: SessionMenuActions) {
        self.app = app
        self.session = session
        self.ui = ui
        self.actions = actions
        self.contentHost = UIHostingController(rootView: SessionDrawerContentView(
            app: app,
            session: session,
            ui: ui,
            drawer: drawerState,
            actions: actions,
            closeDrawer: {},
        ))
        super.init(frame: .zero)
        isHidden = true
        backgroundColor = .clear

        // 覆盖重新注入 closeDrawer 回调
        contentHost.rootView = SessionDrawerContentView(
            app: app,
            session: session,
            ui: ui,
            drawer: drawerState,
            actions: actions,
            closeDrawer: { [weak self] in self?.close() },
        )

        scrim.backgroundColor = UIColor.black.withAlphaComponent(0.58)
        scrim.alpha = 0
        scrim.addTarget(self, action: #selector(scrimTapped), for: .touchUpInside)
        addSubview(scrim)

        card.backgroundColor = Self.surfaceDark
        card.layer.borderWidth = 1
        card.layer.borderColor = Self.borderDark.cgColor
        addSubview(card)

        // Rail
        rail.backgroundColor = Self.bgDark
        railCollapseBtn.tintColor = .white
        railCollapseBtn.layer.cornerRadius = 10
        railCollapseBtn.accessibilityLabel = L.t("drawer_close_menu")
        railCollapseBtn.addTarget(self, action: #selector(scrimTapped), for: .touchUpInside)
        rail.addSubview(railCollapseBtn)

        railDivider.backgroundColor = Self.borderDark
        rail.addSubview(railDivider)

        railStack.axis = .vertical
        railStack.alignment = .fill
        railStack.spacing = 6
        rail.addSubview(railStack)

        for tab in SessionDrawerTab.allCases {
            let wrap = UIView()
            let ind = UIView()
            ind.backgroundColor = Self.accentBlue
            ind.layer.cornerRadius = 2
            ind.isHidden = true
            railIndicators[tab] = ind

            let btn = UIButton(type: .custom)
            btn.tag = tab.rawValue
            btn.layer.cornerRadius = 12
            var cfg = UIButton.Configuration.plain()
            cfg.image = UIImage(systemName: tab.symbolName, withConfiguration: UIImage.SymbolConfiguration(pointSize: 16, weight: .semibold))
            cfg.title = L.t(tab.labelKey)
            cfg.imagePlacement = .top
            cfg.imagePadding = 4
            cfg.titleTextAttributesTransformer = UIConfigurationTextAttributesTransformer { incoming in
                var out = incoming
                out.font = .systemFont(ofSize: 10.5, weight: .bold)
                return out
            }
            cfg.contentInsets = NSDirectionalEdgeInsets(top: 6, leading: 2, bottom: 6, trailing: 2)
            btn.configuration = cfg
            btn.addTarget(self, action: #selector(tabTapped(_:)), for: .touchUpInside)
            railButtons[tab] = btn

            wrap.addSubview(btn)
            wrap.addSubview(ind)
            btn.translatesAutoresizingMaskIntoConstraints = false
            ind.translatesAutoresizingMaskIntoConstraints = false
            NSLayoutConstraint.activate([
                wrap.heightAnchor.constraint(equalToConstant: 56),
                btn.leadingAnchor.constraint(equalTo: wrap.leadingAnchor, constant: 4),
                btn.trailingAnchor.constraint(equalTo: wrap.trailingAnchor, constant: -4),
                btn.topAnchor.constraint(equalTo: wrap.topAnchor),
                btn.bottomAnchor.constraint(equalTo: wrap.bottomAnchor),
                ind.widthAnchor.constraint(equalToConstant: 3.5),
                ind.heightAnchor.constraint(equalToConstant: 24),
                ind.centerYAnchor.constraint(equalTo: wrap.centerYAnchor),
                ind.leadingAnchor.constraint(equalTo: wrap.leadingAnchor, constant: 1),
            ])
            railStack.addArrangedSubview(wrap)
        }

        sideDivider.backgroundColor = Self.borderDark
        card.addSubview(sideDivider)
        card.addSubview(rail)

        contentContainer.backgroundColor = Self.surfaceDark
        card.addSubview(contentContainer)

        contentHost.view.backgroundColor = Self.surfaceDark
        contentHost.overrideUserInterfaceStyle = .dark
        parent.addChild(contentHost)
        contentContainer.addSubview(contentHost.view)
        contentHost.didMove(toParent: parent)

        let pan = UIPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
        pan.delegate = self
        card.addGestureRecognizer(pan)

        updateSide(app.settings.edgeHandleSide != "left")
        updateRailHighlight()
    }

    required init?(coder: NSCoder) { fatalError() }

    var isDrawerOpen: Bool { isOpen }

    func updateSafeArea(_ insets: UIEdgeInsets) {
        safeInsets = insets
        setNeedsLayout()
    }

    func updateSide(_ rightEdge: Bool) {
        atRightEdge = rightEdge
        let chevron = rightEdge ? "chevron.right" : "chevron.left"
        railCollapseBtn.setImage(
            UIImage(systemName: chevron, withConfiguration: UIImage.SymbolConfiguration(pointSize: 16, weight: .semibold)),
            for: .normal,
        )
        setNeedsLayout()
        applyTransform()
    }

    func open(tab: SessionDrawerTab? = nil) {
        if let tab { drawerState.tab = tab }
        updateSide(app.settings.edgeHandleSide != "left")
        updateRailHighlight()
        isOpen = true
        isHidden = false
        setNeedsLayout()
        layoutIfNeeded()
        UIView.animate(
            withDuration: 0.34,
            delay: 0,
            usingSpringWithDamping: 0.88,
            initialSpringVelocity: 0.4,
            options: [.allowUserInteraction, .beginFromCurrentState],
        ) {
            self.slideProgress = 1
            self.applyTransform()
        }
    }

    func close(velocity: CGFloat = 0, completion: (() -> Void)? = nil) {
        guard isOpen || !isHidden else {
            completion?()
            return
        }
        isOpen = false
        UIView.animate(
            withDuration: 0.28,
            delay: 0,
            usingSpringWithDamping: 0.92,
            initialSpringVelocity: velocity,
            options: [.beginFromCurrentState],
            animations: {
                self.slideProgress = 0
                self.applyTransform()
            },
            completion: { _ in
                if !self.isOpen {
                    self.isHidden = true
                    self.onClose()
                }
                completion?()
            },
        )
    }

    @objc private func scrimTapped() {
        close()
    }

    @objc private func tabTapped(_ sender: UIButton) {
        guard let tab = SessionDrawerTab(rawValue: sender.tag) else { return }
        UISelectionFeedbackGenerator().selectionChanged()
        drawerState.tab = tab
        updateRailHighlight()
    }

    private func updateRailHighlight() {
        for tab in SessionDrawerTab.allCases {
            let selected = tab == drawerState.tab
            let btn = railButtons[tab]
            let ind = railIndicators[tab]
            btn?.backgroundColor = selected ? Self.activeLens : .clear
            btn?.tintColor = selected ? Self.accentBlue : Self.mutedText
            if var cfg = btn?.configuration {
                cfg.baseForegroundColor = selected ? Self.accentBlue : Self.mutedText
                btn?.configuration = cfg
            }
            ind?.isHidden = !selected
        }
    }

    private func drawerWidth() -> CGFloat {
        let portrait = bounds.height >= bounds.width
        let desired: CGFloat = portrait ? 368 : 350
        let maxW = max(270, bounds.width - (portrait ? 24 : 44))
        return min(desired, maxW)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        scrim.frame = bounds
        let dw = drawerWidth()
        let x = atRightEdge ? bounds.width - dw : 0
        card.frame = CGRect(x: x, y: 0, width: dw, height: bounds.height)

        let outerSafe = atRightEdge ? safeInsets.right : safeInsets.left
        let railTotalW = Self.railWidth + outerSafe
        let contentW = max(0, dw - railTotalW - 1)

        if atRightEdge {
            contentContainer.frame = CGRect(x: 0, y: 0, width: contentW, height: bounds.height)
            sideDivider.frame = CGRect(x: contentW, y: 0, width: 1, height: bounds.height)
            rail.frame = CGRect(x: contentW + 1, y: 0, width: railTotalW, height: bounds.height)
            railCollapseBtn.frame = CGRect(x: (Self.railWidth - 44) / 2, y: safeInsets.top + 10, width: 44, height: 40)
            railDivider.frame = CGRect(x: 16, y: safeInsets.top + 56, width: 32, height: 1)
            railStack.frame = CGRect(x: 0, y: safeInsets.top + 66, width: Self.railWidth, height: CGFloat(SessionDrawerTab.allCases.count) * 62)
        } else {
            rail.frame = CGRect(x: 0, y: 0, width: railTotalW, height: bounds.height)
            sideDivider.frame = CGRect(x: railTotalW, y: 0, width: 1, height: bounds.height)
            contentContainer.frame = CGRect(x: railTotalW + 1, y: 0, width: contentW, height: bounds.height)
            railCollapseBtn.frame = CGRect(x: outerSafe + (Self.railWidth - 44) / 2, y: safeInsets.top + 10, width: 44, height: 40)
            railDivider.frame = CGRect(x: outerSafe + 16, y: safeInsets.top + 56, width: 32, height: 1)
            railStack.frame = CGRect(x: outerSafe, y: safeInsets.top + 66, width: Self.railWidth, height: CGFloat(SessionDrawerTab.allCases.count) * 62)
        }

        contentHost.view.frame = CGRect(
            x: 0,
            y: safeInsets.top,
            width: contentContainer.bounds.width,
            height: max(0, contentContainer.bounds.height - safeInsets.top - safeInsets.bottom),
        )
        applyTransform()
    }

    private func applyTransform() {
        let dw = max(1, card.bounds.width)
        let dir: CGFloat = atRightEdge ? 1 : -1
        card.transform = CGAffineTransform(translationX: dir * (1 - slideProgress) * dw, y: 0)
        scrim.alpha = min(max(slideProgress, 0), 1)
    }

    override func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard isOpen, let pan = gestureRecognizer as? UIPanGestureRecognizer else { return false }
        let v = pan.velocity(in: card)
        let outwardVx = atRightEdge ? v.x : -v.x
        return outwardVx > 0 && abs(v.x) > abs(v.y) * 1.25
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer) -> Bool {
        false
    }

    @objc private func handlePan(_ g: UIPanGestureRecognizer) {
        let w = max(1, card.bounds.width)
        let t = g.translation(in: self)
        let v = g.velocity(in: self)
        let outwardDx = atRightEdge ? t.x : -t.x
        let outwardVx = atRightEdge ? v.x : -v.x
        switch g.state {
        case .began:
            card.layer.removeAllAnimations()
            scrim.layer.removeAllAnimations()
            panStartProgress = slideProgress
        case .changed:
            slideProgress = min(max(panStartProgress - outwardDx / w, 0), 1)
            applyTransform()
        case .ended, .cancelled:
            if outwardDx > w * 0.25 || outwardVx > 500 {
                close(velocity: max(0, outwardVx / w))
            } else {
                UIView.animate(withDuration: 0.26, delay: 0, usingSpringWithDamping: 0.88, initialSpringVelocity: 0.2) {
                    self.slideProgress = 1
                    self.applyTransform()
                }
            }
        default: break
        }
    }

    // 阻断任何穿透到画布的点击
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {}
}

/// 抽屉内侧 SwiftUI 内容栏（纯实色暗色主题，零模糊 / 零 Liquid Glass）
struct SessionDrawerContentView: View {
    @Bindable var app: AppModel
    @Bindable var session: RemoteSession
    @Bindable var ui: SessionUIState
    @Bindable var drawer: DrawerState
    let actions: SessionMenuActions
    let closeDrawer: () -> Void

    private static let bg = Color(hex: 0x0E0F11)
    private static let surface = Color(hex: 0x1A1C1F)
    private static let raised = Color(hex: 0x242830)
    private static let border = Color(hex: 0x2D333B)
    private static let accent = Color(hex: 0x3B82F6)
    private static let sub = Color(hex: 0x9CA3AF)
    private static let danger = Color(hex: 0xEF4444)
    private static let dangerBg = Color(hex: 0x3A1618)

    private var computer: Bool { !session.os.isPhone }

    var body: some View {
        VStack(spacing: 0) {
            header
            Rectangle().fill(Self.border).frame(height: 1)

            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    switch drawer.tab {
                    case .common: commonTab
                    case .media: mediaTab
                    case .controls: controlsTab
                    case .shortcuts: shortcutsTab
                    case .help: helpTab
                    }
                }
                .padding(.horizontal, 14)
                .padding(.top, 12)
                .padding(.bottom, 18)
            }

            // 底部醒目退出远控入口（触发二次确认弹窗）
            VStack(spacing: 0) {
                Rectangle().fill(Self.border).frame(height: 1)
                Button {
                    UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                    closeDrawer()
                    actions.disconnect()
                } label: {
                    HStack(spacing: 8) {
                        Image(systemName: "rectangle.portrait.and.arrow.right")
                            .font(.system(size: 14, weight: .bold))
                        Text(L.t("session_exit_remote_full"))
                            .font(.system(size: 14, weight: .bold))
                    }
                    .foregroundStyle(Self.danger)
                    .frame(maxWidth: .infinity, minHeight: 42)
                    .background(Self.dangerBg, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Self.danger.opacity(0.45), lineWidth: 1))
                }
                .buttonStyle(.plain)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
            }
            .background(Self.surface)
        }
        .background(Self.surface)
        .preferredColorScheme(.dark)
    }

    // ── 固定顶部 ──

    private var header: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                Text(session.hostName)
                    .font(.system(size: 15.5, weight: .bold))
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Spacer(minLength: 4)
                latencyBadge
            }
            if let s = session.safety, !s.isEmpty {
                Text(L.t("session_safety", s))
                    .font(.system(size: 11, design: .monospaced))
                    .foregroundStyle(Self.sub)
                    .lineLimit(1)
            }
            HStack(spacing: 6) {
                quickRound("rectangle.portrait.and.arrow.right", L.t("drawer_exit_remote"), danger: true) {
                    closeDrawer()
                    actions.disconnect()
                }
                if let rot = actions.rotate {
                    quickRound("rotate.right", L.t("drawer_rotate")) {
                        closeDrawer()
                        rot()
                    }
                }
                quickRound(session.audioOn ? "speaker.wave.2.fill" : "speaker.slash", L.t("drawer_audio"), active: session.audioOn) {
                    session.setAudio(!session.audioOn)
                }
                quickRound(
                    (session.privacyState?.active == true) ? "lock.shield.fill" : "lock.shield",
                    L.t("drawer_privacy"),
                    active: session.privacyState?.active == true,
                    enabled: session.canControl && (session.privacyState?.usable == true),
                ) {
                    if let st = session.privacyState, st.usable, session.canControl {
                        session.setPrivacy(!st.active)
                    } else {
                        app.show(L.t(session.canControl ? "radial_unavailable_privacy" : "radial_unavailable_view_only"))
                    }
                }
                quickRound("arrow.clockwise", L.t("drawer_reconnect")) {
                    actions.reconnect()
                }
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
    }

    private var latencyBadge: some View {
        let rtt = session.stats?.rttMs.map { Int($0.rounded()) }
        let color: Color = {
            guard let rtt else { return Self.sub }
            if rtt < 60 { return Color(hex: 0x22C55E) }
            if rtt < 120 { return Color(hex: 0xF59E0B) }
            return Self.danger
        }()
        return Text(rtt.map { "\($0)ms" } ?? "-- ms")
            .font(.system(size: 11, weight: .bold, design: .monospaced))
            .foregroundStyle(color)
            .padding(.horizontal, 8)
            .padding(.vertical, 3)
            .background(Self.raised, in: Capsule())
            .overlay(Capsule().stroke(Self.border, lineWidth: 1))
    }

    private func quickRound(_ symbol: String, _ label: String, active: Bool = false, danger: Bool = false, enabled: Bool = true, action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            VStack(spacing: 4) {
                Image(systemName: symbol)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(danger ? Self.danger : (active ? Self.accent : .white))
                    .frame(width: 38, height: 38)
                    .background(danger ? Self.dangerBg : Self.raised, in: Circle())
                    .overlay(Circle().stroke(danger ? Self.danger.opacity(0.5) : (active ? Self.accent : Self.border), lineWidth: 1))
                Text(label)
                    .font(.system(size: 10, weight: danger ? .bold : .medium))
                    .foregroundStyle(danger ? Self.danger : Self.sub)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .opacity(enabled ? 1 : 0.42)
        }
        .buttonStyle(.plain)
    }

    // ── 常用 Tab ──

    @ViewBuilder
    private var commonTab: some View {
        if !session.viewOnly, !session.canControl {
            watchBanner
        }

        // 状态摘要
        sectionCard {
            Text(statsSummaryLine)
                .font(.system(size: 11.5, design: .monospaced))
                .foregroundStyle(Self.sub)
        }

        // 键盘快捷入口
        if session.canControl {
            sectionHeader(L.t("menu_keyboard"))
            HStack(spacing: 8) {
                pillButton(L.t("kb_tab_ime"), symbol: "keyboard") {
                    closeDrawer()
                    actions.keyboard(.ime)
                }
                pillButton(L.t("kb_tab_pc"), symbol: "keyboard.fill") {
                    closeDrawer()
                    actions.keyboard(.pcKeyboard)
                }
            }
        }

        // OSD 3 档切换（关 / 简 / 详）
        sectionHeader(L.t("stats_mode_label"))
        segmentedRow(
            options: [(0, L.t("stats_mode_off")), (1, L.t("stats_mode_compact")), (2, L.t("stats_mode_detailed"))],
            selection: $app.settings.osdLevel,
        )

        // 屏幕方向（#153）
        sectionHeader(L.t("orientation_mode"))
        let currentOri = SessionOrientationMode.of(app.settings.sessionOrientation)
        HStack(spacing: 6) {
            ForEach(SessionOrientationMode.allCases) { mode in
                chipButton(L.t("orientation_\(mode.rawValue)"), selected: currentOri == mode) {
                    actions.selectOrientation(mode)
                }
            }
        }
        Text(L.t("orientation_\(currentOri.rawValue)_desc"))
            .font(.caption2)
            .foregroundStyle(Self.sub)

        if ui.zoomRatio > 1.05 {
            Button {
                actions.fit()
                closeDrawer()
            } label: {
                Text(L.t("menu_fit"))
                    .font(.system(size: 13.5, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, minHeight: 40)
                    .background(Self.accent, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
            .buttonStyle(.plain)
        }

        // 画质预设
        sectionHeader(L.t("menu_quality"))
        let curPreset = Preset.match(session.quality)
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 74), spacing: 6)], spacing: 6) {
            ForEach(Preset.allCases) { p in
                chipButton(L.t("preset_\(p.rawValue)"), selected: curPreset == p) {
                    session.setQuality(p.quality(session.quality.codec))
                }
            }
        }

        // 回到首页 / 文件
        HStack(spacing: 8) {
            if session.canControl {
                pillButton(L.t("menu_files"), symbol: "doc.badge.arrow.up") {
                    closeDrawer()
                    actions.files()
                }
            }
            pillButton(L.t("menu_minimize"), symbol: "rectangle.portrait.and.arrow.forward") {
                closeDrawer()
                actions.minimize()
            }
        }
    }

    // ── 影音 Tab ──

    @ViewBuilder
    private var mediaTab: some View {
        sectionCard {
            Toggle(isOn: Binding(get: { session.audioOn }, set: { session.setAudio($0) })) {
                labeledText(L.t("play_audio"), L.t("play_audio_desc"))
            }
            .tint(Self.accent)
            Divider().overlay(Self.border)
            Toggle(isOn: Binding(get: { session.avSyncOn }, set: { session.setAvSync($0) })) {
                labeledText(L.t("av_sync"), L.t("av_sync_desc"))
            }
            .tint(Self.accent)
            .disabled(!session.audioOn)
        }

        sectionHeader(L.t("menu_quality"))
        sectionCard {
            let q = session.quality
            let curPreset = Preset.match(q)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 72), spacing: 6)], spacing: 6) {
                ForEach(Preset.allCases) { p in
                    chipButton(L.t("preset_\(p.rawValue)"), selected: curPreset == p) {
                        session.setQuality(p.quality(q.codec))
                        app.settings.applyQualityParams(p.quality(q.codec))
                    }
                }
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(L.t("quality_bitrate")).font(.caption.weight(.semibold)).foregroundStyle(Self.sub)
                    Spacer()
                    Text(Quality.formatKbps(q.kbps)).font(.caption.weight(.bold).monospacedDigit()).foregroundStyle(Self.accent)
                }
                Slider(
                    value: Binding(
                        get: { Quality.kbpsToSlider(session.quality.kbps) },
                        set: { v in
                            var next = session.quality
                            next.kbps = Quality.sliderToKbps(v)
                            session.setQuality(next)
                            app.settings.applyQualityParams(next)
                        },
                    ),
                    in: 0...100,
                )
                .tint(Self.accent)
            }
            .padding(.top, 4)

            // 分辨率
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 56), spacing: 6)], spacing: 6) {
                ForEach(Quality.resOptions, id: \.self) { ms in
                    let lbl = ms == 0 ? L.t("quality_native") : (ms == 2160 ? "4K" : "\(ms)p")
                    chipButton(lbl, selected: q.maxShort == ms) {
                        var next = q
                        next.maxShort = ms
                        session.setQuality(next)
                        app.settings.applyQualityParams(next)
                    }
                }
            }

            // 帧率
            let fpsList = [30, 60, 90, 120]
            HStack(spacing: 6) {
                ForEach(fpsList, id: \.self) { fps in
                    chipButton("\(fps)fps", selected: q.fps == fps) {
                        var next = q
                        next.fps = fps
                        session.setQuality(next)
                        app.settings.applyQualityParams(next)
                    }
                }
            }

            Toggle(isOn: Binding(
                get: { session.quality.adaptive },
                set: { v in
                    var next = session.quality
                    next.adaptive = v
                    session.setQuality(next)
                    app.settings.applyQualityParams(next)
                },
            )) {
                Text(L.t("quality_adaptive")).font(.subheadline).foregroundStyle(.white)
            }
            .tint(Self.accent)

            // 编码格式
            let autoSelected = Codec.fromWire(app.settings.codec) == nil
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 68), spacing: 6)], spacing: 6) {
                chipButton(L.t("codec_auto"), selected: autoSelected) {
                    session.setCodec(nil)
                }
                ForEach(session.usableCodecs) { c in
                    chipButton(c.short, selected: !autoSelected && session.quality.codec == c) {
                        session.setCodec(c)
                    }
                }
            }

            if let e = session.encoder {
                Text(L.t("encoder_info", e.codec.label, e.width, e.height, e.name, e.hardware ? L.t("hardware") : L.t("software")))
                    .font(.caption2)
                    .foregroundStyle(Self.sub)
            }
        }

        if session.displays.count > 1 {
            sectionHeader(L.t("menu_displays"))
            sectionCard {
                ForEach(Array(session.displays.enumerated()), id: \.element.id) { idx, d in
                    if idx > 0 { Divider().overlay(Self.border) }
                    Button {
                        session.selectDisplay(d.index)
                        closeDrawer()
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(d.name.isEmpty ? L.t("display_n", d.index + 1) : d.name)
                                    .font(.subheadline)
                                    .foregroundStyle(.white)
                                Text("\(d.width)×\(d.height)\(d.primary ? " · " + L.t("display_primary") : "")")
                                    .font(.caption2)
                                    .foregroundStyle(Self.sub)
                            }
                            Spacer()
                            if d.index == session.currentDisplay {
                                Image(systemName: "checkmark").foregroundStyle(Self.accent)
                            }
                        }
                        .contentShape(Rectangle())
                        .padding(.vertical, 4)
                    }
                    .buttonStyle(.plain)
                }
            }
        }

        if let priv = session.privacyState {
            sectionHeader(L.t("privacy_toggle"))
            sectionCard {
                let mac = session.os == .mac
                let hint: String = {
                    switch priv {
                    case .unavailable: return L.t(mac ? "privacy_unavailable_mac" : "privacy_unavailable")
                    case .notAllowed: return L.t("privacy_not_allowed")
                    case .starting: return L.t(mac ? "privacy_starting_mac" : "privacy_starting")
                    case .on: return L.t("privacy_on")
                    case .failed: return L.t("privacy_failed", session.privacyDetail ?? "—")
                    case .off: return L.t(mac ? "privacy_off_mac" : "privacy_off")
                    }
                }()
                Toggle(isOn: Binding(get: { priv.active }, set: { session.setPrivacy($0) })) {
                    labeledText(L.t("privacy_toggle"), hint)
                }
                .tint(Self.accent)
                .disabled(!priv.usable || !session.canControl)
            }
        }
    }

    // ── 操作 Tab ──

    @ViewBuilder
    private var controlsTab: some View {
        if computer {
            HStack(spacing: 8) {
                modeCard("computermouse", L.t("mode_trackpad"), L.t("mode_trackpad_short"), selected: ui.effectiveMode == "trackpad") {
                    actions.mode("trackpad")
                }
                modeCard("hand.point.up.left", L.t("mode_touch"), L.t("mode_touch_short"), selected: ui.effectiveMode == "touch") {
                    actions.mode("touch")
                }
            }
        }

        sectionCard {
            if computer {
                Toggle(isOn: $session.mouseLock) {
                    labeledText(L.t("menu_mouse_lock"), L.t("pointer_locked"))
                }
                .tint(Self.accent)
                Divider().overlay(Self.border)
            }
            Toggle(isOn: $app.settings.localCursor) {
                labeledText(L.t("local_cursor"), L.t("local_cursor_desc"))
            }
            .tint(Self.accent)
            Divider().overlay(Self.border)
            Toggle(isOn: $app.settings.virtualMouseBar) {
                labeledText(L.t("virtual_mouse_bar"), L.t("virtual_mouse_bar_desc"))
            }
            .tint(Self.accent)
        }

        // 3 扇区自定义
        sectionHeader(L.t("drawer_radial_section"))
        sectionCard {
            Text(L.t("drawer_radial_desc"))
                .font(.caption2)
                .foregroundStyle(Self.sub)
            Divider().overlay(Self.border)
            radialPickerRow(L.t("radial_slot_up"), index: 0)
            Divider().overlay(Self.border)
            radialPickerRow(L.t("radial_slot_mid"), index: 1)
            Divider().overlay(Self.border)
            radialPickerRow(L.t("radial_slot_down"), index: 2)
        }
    }

    private func radialPickerRow(_ title: String, index: Int) -> some View {
        let current = app.settings.resolvedRadialActions[index]
        return Menu {
            ForEach(RadialAction.allCases) { act in
                Button {
                    app.settings.setRadialAction(act, at: index)
                } label: {
                    if act == current {
                        Label(L.t(act.labelKey), systemImage: "checkmark")
                    } else {
                        Label(L.t(act.labelKey), systemImage: act.symbolName)
                    }
                }
            }
        } label: {
            HStack {
                Text(title).font(.subheadline).foregroundStyle(.white)
                Spacer()
                Text(L.t(current.labelKey)).font(.caption.weight(.bold)).foregroundStyle(Self.accent)
                Image(systemName: "chevron.up.chevron.down").font(.caption2).foregroundStyle(Self.sub)
            }
            .padding(.vertical, 4)
            .contentShape(Rectangle())
        }
    }

    // ── 按键 Tab（唯一数据源：AppSettings.shortcuts） ──

    @ViewBuilder
    private var shortcutsTab: some View {
        if session.canControl {
            sectionCard {
                clickRow(L.t("clipboard_send"), L.t("clipboard_send_desc")) {
                    guard let text = UIPasteboard.general.string, !text.isEmpty else {
                        app.show(L.t("clipboard_empty"))
                        return
                    }
                    session.sendClipboard(text)
                    app.show(L.t("clipboard_sent"))
                    closeDrawer()
                }
                Divider().overlay(Self.border)
                clickRow(L.t("clipboard_type"), L.t("clipboard_type_desc")) {
                    guard let text = UIPasteboard.general.string, !text.isEmpty else {
                        app.show(L.t("clipboard_empty"))
                        return
                    }
                    session.typeText(text)
                    closeDrawer()
                }
            }
        }

        if let hostActions = session.hello?.actions, !hostActions.isEmpty {
            sectionHeader(L.t("menu_shortcuts"))
            sectionCard {
                ForEach(Array(hostActions.enumerated()), id: \.element) { idx, a in
                    if idx > 0 { Divider().overlay(Self.border) }
                    clickRow(L.t("action_\(a.rawValue)"), nil) {
                        session.system(a)
                        closeDrawer()
                    }
                }
            }
        } else if session.canControl {
            HStack {
                Text(L.t("menu_shortcuts"))
                    .font(.caption.weight(.bold))
                    .foregroundStyle(Self.accent)
                Spacer()
                Button(L.t("shortcuts_restore_defaults")) {
                    app.settings.shortcuts = ShortcutItem.defaults
                    app.show(L.t("shortcuts_restored"))
                }
                .font(.caption2.weight(.bold))
                .foregroundStyle(Self.sub)
                .buttonStyle(.plain)

                Button(L.t("shortcuts_add_short_plus")) {
                    closeDrawer()
                    actions.openShortcutEditor(nil)
                }
                .font(.caption2.weight(.bold))
                .foregroundStyle(.white)
                .padding(.horizontal, 10)
                .padding(.vertical, 4)
                .background(Self.accent, in: Capsule())
                .buttonStyle(.plain)
            }

            sectionCard {
                let list = app.settings.shortcuts
                if list.isEmpty {
                    Text(L.t("shortcuts_empty_hint"))
                        .font(.caption)
                        .foregroundStyle(Self.sub)
                        .padding(.vertical, 6)
                } else {
                    ForEach(Array(list.enumerated()), id: \.element.id) { idx, item in
                        if idx > 0 { Divider().overlay(Self.border) }
                        HStack(spacing: 8) {
                            Button {
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                actions.sendCombo(item.keys)
                                closeDrawer()
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.label)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .lineLimit(1)
                                    let combo = item.keys.map { PcKeyboardLayout.displayName($0, os: session.os) }.joined(separator: " + ")
                                    Text(combo)
                                        .font(.caption2.monospaced())
                                        .foregroundStyle(Self.sub)
                                        .lineLimit(1)
                                }
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.vertical, 4)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)

                            Menu {
                                Button {
                                    closeDrawer()
                                    actions.openShortcutEditor(item)
                                } label: {
                                    Label(L.t("shortcuts_edit_short"), systemImage: "pencil")
                                }
                                if idx > 0 {
                                    Button {
                                        var next = app.settings.shortcuts
                                        if let i = next.firstIndex(where: { $0.id == item.id }) {
                                            let moved = next.remove(at: i)
                                            next.insert(moved, at: 0)
                                            app.settings.shortcuts = next
                                            app.show(L.t("shortcuts_pinned"))
                                        }
                                    } label: {
                                        Label(L.t("shortcuts_pin_top"), systemImage: "arrow.up.to.line")
                                    }
                                }
                                Button(role: .destructive) {
                                    app.settings.shortcuts.removeAll { $0.id == item.id }
                                    app.show(L.t("shortcuts_deleted"))
                                } label: {
                                    Label(L.t("delete"), systemImage: "trash")
                                }
                            } label: {
                                Image(systemName: "ellipsis")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(Self.sub)
                                    .frame(width: 30, height: 30)
                            }
                        }
                    }
                }
            }

            // 屏幕快捷宏按键（完整保留 GamePage / GameLayer / GameEditor / GameModel）
            if computer {
                sectionHeader(L.t("drawer_macro_keys"))
                sectionCard {
                    Text(L.t("drawer_macro_desc"))
                        .font(.caption2)
                        .foregroundStyle(Self.sub)
                    Button {
                        closeDrawer()
                        actions.openGame()
                    } label: {
                        HStack(spacing: 8) {
                            Image(systemName: "gamecontroller")
                                .font(.system(size: 15, weight: .semibold))
                            Text(L.t("drawer_macro_open"))
                                .font(.system(size: 13.5, weight: .semibold))
                        }
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity, minHeight: 38)
                        .background(Self.raised, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Self.border, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    // ── 帮助 Tab ──

    @ViewBuilder
    private var helpTab: some View {
        sectionCard {
            VStack(alignment: .leading, spacing: 4) {
                Text(L.t("drawer_help_edge_title"))
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(.white)
                Text(L.t("drawer_help_edge_desc"))
                    .font(.caption)
                    .foregroundStyle(Self.sub)
            }
        }

        sectionHeader(L.t("menu_help"))
        sectionCard {
            let pairs: [(String, String)] = ui.effectiveMode == "touch"
                ? [
                    ("g_tap", "g_click_there"),
                    ("g_slide", "g_drag"),
                    ("g_two_tap", "g_right_click"),
                    ("g_two_long_press", "g_middle_click_drag"),
                    ("g_two_slide", "g_scroll"),
                    ("g_pinch", "g_zoom_pan"),
                    ("g_three_tap", "g_keyboard"),
                ]
                : (ui.effectiveMode == "trackpad"
                    ? [
                        ("g_slide", "g_move_pointer"),
                        ("g_tap", "g_left_click"),
                        ("g_long_press", "g_long_press_drag"),
                        ("g_two_tap", "g_right_click"),
                        ("g_two_long_press", "g_middle_click_drag"),
                        ("g_two_slide", "g_scroll"),
                        ("g_pinch", "g_zoom"),
                        ("g_three_tap", "g_keyboard"),
                    ]
                    : [
                        ("g_tap", "g_same_as_phone"),
                        ("g_slide", "g_same_as_phone"),
                        ("g_pinch", "g_same_as_phone"),
                        ("g_three_tap", "g_keyboard"),
                    ])
            ForEach(Array(pairs.enumerated()), id: \.offset) { idx, pair in
                if idx > 0 { Divider().overlay(Self.border) }
                HStack(alignment: .top, spacing: 10) {
                    Text(L.t(pair.0))
                        .font(.caption.weight(.bold))
                        .foregroundStyle(.white)
                        .frame(width: 88, alignment: .leading)
                    Text(L.t(pair.1))
                        .font(.caption)
                        .foregroundStyle(Self.sub)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.vertical, 3)
            }
        }

        if session.os.isPhone {
            sectionCard {
                Toggle(isOn: $app.settings.navKeys) {
                    labeledText(L.t("nav_keys"), L.t("nav_keys_desc"))
                }
                .tint(Self.accent)
            }
        }
    }

    // ── 组件助手 ──

    private var statsSummaryLine: String {
        var parts: [String] = []
        if let e = session.encoder { parts.append(e.codec.short) }
        if let s = session.stats {
            if s.width > 0 { parts.append("\(s.width)×\(s.height)") }
            parts.append("\(Int(s.fps.rounded()))fps")
            if let r = s.rttMs { parts.append("\(Int(r.rounded()))ms") }
            parts.append(s.kbps >= 1000 ? String(format: "%.1fMbps", s.kbps / 1000) : "\(Int(s.kbps))kbps")
            parts.append(L.t(s.direct ? "path_direct" : "path_relayed"))
        }
        return parts.isEmpty ? Code.format(session.code) : parts.joined(separator: " · ")
    }

    private var watchBanner: some View {
        HStack(spacing: 8) {
            Image(systemName: "eye").foregroundStyle(Self.accent)
            Text(L.t("watch_only_badge")).font(.caption.weight(.semibold)).foregroundStyle(.white)
            Spacer()
            Button(L.t("request_control_upgrade")) {
                session.requestControlUpgrade()
                app.show(L.t("control_upgrade_requested"))
                closeDrawer()
            }
            .font(.caption.weight(.bold))
            .foregroundStyle(.white)
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(Self.accent, in: Capsule())
        }
        .padding(10)
        .background(Self.bg, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Self.border, lineWidth: 1))
    }

    private func sectionHeader(_ text: String) -> some View {
        Text(text)
            .font(.caption.weight(.bold))
            .foregroundStyle(Self.accent)
            .padding(.top, 2)
    }

    private func sectionCard<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            content()
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Self.bg, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Self.border, lineWidth: 1))
    }

    private func labeledText(_ title: String, _ desc: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.subheadline).foregroundStyle(.white)
            Text(desc).font(.caption2).foregroundStyle(Self.sub)
        }
    }

    private func clickRow(_ title: String, _ desc: String?, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.subheadline).foregroundStyle(.white)
                if let desc, !desc.isEmpty {
                    Text(desc).font(.caption2).foregroundStyle(Self.sub)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 4)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func pillButton(_ label: String, symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: symbol).font(.system(size: 13, weight: .semibold))
                Text(label).font(.system(size: 12.5, weight: .semibold)).lineLimit(1)
            }
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity, minHeight: 38)
            .background(Self.raised, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Self.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func chipButton(_ label: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            Text(label)
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(selected ? .white : Self.sub)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity, minHeight: 34)
                .background(selected ? Self.accent : Self.raised, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(selected ? Self.accent : Self.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func segmentedRow(options: [(Int, String)], selection: Binding<Int>) -> some View {
        HStack(spacing: 4) {
            ForEach(options, id: \.0) { val, label in
                let selected = selection.wrappedValue == val
                Button {
                    UISelectionFeedbackGenerator().selectionChanged()
                    selection.wrappedValue = val
                } label: {
                    Text(label)
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundStyle(selected ? .white : Self.sub)
                        .frame(maxWidth: .infinity, minHeight: 34)
                        .background(selected ? Self.accent : Color.clear, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(3)
        .background(Self.bg, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Self.border, lineWidth: 1))
    }

    private func modeCard(_ symbol: String, _ title: String, _ desc: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Image(systemName: symbol)
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundStyle(selected ? Self.accent : Self.sub)
                Text(title)
                    .font(.subheadline.weight(.bold))
                    .foregroundStyle(.white)
                Text(desc)
                    .font(.caption2)
                    .foregroundStyle(Self.sub)
                    .lineLimit(2)
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(selected ? Self.accent.opacity(0.16) : Self.bg, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(selected ? Self.accent : Self.border, lineWidth: selected ? 1.5 : 1))
        }
        .buttonStyle(.plain)
    }
}

// ───────────────────────────── 快捷键（唯一数据源：AppSettings.shortcuts） ─────────────────────────────

struct ShortcutsPage: View {
    @Bindable var app: AppModel
    let session: RemoteSession
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        List {
            if let actions = session.hello?.actions, !actions.isEmpty {
                Section {
                    ForEach(actions, id: \.self) { a in
                        Button(L.t("action_\(a.rawValue)")) {
                            session.system(a)
                            dismiss()
                        }
                    }
                }
            }
            if !app.settings.shortcuts.isEmpty {
                Section {
                    ForEach(app.settings.shortcuts) { item in
                        Button {
                            UIImpactFeedbackGenerator(style: .light).impactOccurred()
                            session.input(Input.chord(item.keys))
                        } label: {
                            HStack {
                                Text(item.label).foregroundStyle(Theme.text)
                                Spacer()
                                Text(item.keys.map { PcKeyboardLayout.displayName($0, os: session.os) }.joined(separator: " + "))
                                    .font(.caption.monospaced())
                                    .foregroundStyle(Theme.sub)
                            }
                        }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Color(hex: 0x0E0F11))
        .navigationTitle(L.t("menu_shortcuts"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .preferredColorScheme(.dark)
    }
}

// ───────────────────────────── 画质 ─────────────────────────────

struct QualityPage: View {
    let app: AppModel
    let session: RemoteSession

    var body: some View {
        List {
            QualityControlsSections(
                quality: Binding(
                    get: { session.quality },
                    set: { next in
                        session.setQuality(next)
                        app.settings.applyQualityParams(next)
                    },
                ),
                usableCodecs: session.usableCodecs,
                autoCodec: Codec.fromWire(app.settings.codec) == nil,
                onSelectCodec: { c in session.setCodec(c) },
            )
            if let e = session.encoder {
                Section {
                    Text(L.t("encoder_info", e.codec.label, e.width, e.height, e.name, e.hardware ? L.t("hardware") : L.t("software")))
                        .font(.caption).foregroundStyle(Theme.sub)
                }
            }
            Section {
                Toggle(isOn: Binding(get: { session.avSyncOn }, set: { session.setAvSync($0) })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L.t("av_sync"))
                        Text(L.t("av_sync_desc")).font(.caption).foregroundStyle(Theme.sub)
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Color(hex: 0x0E0F11))
        .navigationTitle(L.t("menu_quality"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .preferredColorScheme(.dark)
    }
}

// ───────────────────────────── 剪贴板、显示器 ─────────────────────────────

struct ClipboardPage: View {
    let app: AppModel
    let session: RemoteSession
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        List {
            Section {
                Button { send(type: false) } label: { item("doc.on.clipboard", "clipboard_send", "clipboard_send_desc") }
                Button { send(type: true) } label: { item("keyboard.badge.ellipsis", "clipboard_type", "clipboard_type_desc") }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Color(hex: 0x0E0F11))
        .navigationTitle(L.t("menu_clipboard"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .preferredColorScheme(.dark)
    }

    private func item(_ icon: String, _ t: String, _ d: String) -> some View {
        HStack(spacing: 14) {
            Image(systemName: icon).foregroundStyle(Theme.accent).frame(width: 26)
            VStack(alignment: .leading, spacing: 2) {
                Text(L.t(t)).foregroundStyle(Theme.text)
                Text(L.t(d)).font(.caption).foregroundStyle(Theme.sub)
            }
        }
    }

    private func send(type: Bool) {
        guard let text = UIPasteboard.general.string, !text.isEmpty else {
            app.show(L.t("clipboard_empty"))
            return
        }
        if type {
            session.typeText(text)
        } else {
            session.sendClipboard(text)
            app.show(L.t("clipboard_sent"))
        }
        dismiss()
    }
}

struct DisplaysPage: View {
    let session: RemoteSession

    var body: some View {
        List {
            ForEach(session.displays) { d in
                Button { session.selectDisplay(d.index) } label: {
                    HStack {
                        Image(systemName: "display").foregroundStyle(Theme.accent)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(d.name.isEmpty ? L.t("display_n", d.index + 1) : d.name).foregroundStyle(Theme.text)
                            Text("\(d.width)×\(d.height)\(d.primary ? " · " + L.t("display_primary") : "")").font(.caption).foregroundStyle(Theme.sub)
                        }
                        Spacer()
                        if d.index == session.currentDisplay { Image(systemName: "checkmark").foregroundStyle(Theme.accent) }
                    }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Color(hex: 0x0E0F11))
        .navigationTitle(L.t("menu_displays"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .preferredColorScheme(.dark)
    }
}

// ───────────────────────────── 防窥模式 ─────────────────────────────

struct PrivacyPage: View {
    let session: RemoteSession

    var body: some View {
        List {
            if let s = session.privacyState {
                Section {
                    Toggle(isOn: Binding(get: { session.privacyState?.active ?? false }, set: { session.setPrivacy($0) })) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L.t("privacy_toggle"))
                            Text(hint(s)).font(.caption).foregroundStyle(s == .failed ? Theme.bad : Theme.sub)
                        }
                    }
                    .disabled(!s.usable)
                } footer: {
                    if s.usable { Text(L.t("privacy_note")) }
                }
            } else {
                Text(L.t("session_reconnecting")).foregroundStyle(Theme.sub)
            }
        }
        .scrollContentBackground(.hidden)
        .background(Color(hex: 0x0E0F11))
        .navigationTitle(L.t("privacy_toggle"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .preferredColorScheme(.dark)
    }

    private func hint(_ s: PrivacyState) -> String {
        let mac = session.os == .mac
        switch s {
        case .unavailable: return L.t(mac ? "privacy_unavailable_mac" : "privacy_unavailable")
        case .notAllowed: return L.t("privacy_not_allowed")
        case .starting: return L.t(mac ? "privacy_starting_mac" : "privacy_starting")
        case .on: return L.t("privacy_on")
        case .failed: return L.t("privacy_failed", session.privacyDetail ?? "—")
        case .off: return L.t(mac ? "privacy_off_mac" : "privacy_off")
        }
    }
}

// ───────────────────────────── 游戏按键 / 屏幕快捷宏 ─────────────────────────────

struct GamePage: View {
    let app: AppModel
    let session: RemoteSession
    let edit: (GameLayout) -> Void
    @State private var newSheet = false
    @State private var renaming: GameLayout?
    @State private var name = ""
    @State private var deleting: GameLayout?

    private var store: GameStore { app.games }

    var body: some View {
        List {
            Section {
                Toggle(isOn: Binding(get: { store.pref(session.code).enabled }, set: { store.setEnabled(session.code, $0) })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(L.t("game_show"))
                        Text(L.t("game_show_desc")).font(.caption).foregroundStyle(Theme.sub)
                    }
                }
            } footer: {
                Text(L.t("game_tip"))
            }
            Section(L.t("game_layouts")) {
                if store.layouts.isEmpty {
                    Text(L.t("game_no_layouts")).foregroundStyle(Theme.sub)
                }
                ForEach(store.layouts) { l in
                    let selected = (store.active(session.code)?.id ?? store.pref(session.code).layout) == l.id
                    Button { store.select(session.code, l.id) } label: {
                        HStack {
                            Image(systemName: selected ? "largecircle.fill.circle" : "circle").foregroundStyle(selected ? Theme.accent : Theme.faint)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(l.name).foregroundStyle(Theme.text)
                                Text("\(l.items.count)").font(.caption).foregroundStyle(Theme.sub)
                            }
                            Spacer()
                            Menu {
                                Button { edit(l) } label: { Label(L.t("game_edit"), systemImage: "slider.horizontal.3") }
                                Button { name = l.name; renaming = l } label: { Label(L.t("rename"), systemImage: "pencil") }
                                Button { _ = store.duplicate(l) } label: { Label(L.t("game_duplicate"), systemImage: "plus.square.on.square") }
                                Button(role: .destructive) { deleting = l } label: { Label(L.t("delete"), systemImage: "trash") }
                            } label: {
                                Image(systemName: "ellipsis.circle").font(.title3).foregroundStyle(Theme.sub).frame(width: 40, height: 36)
                            }
                        }
                    }
                }
                Button { newSheet = true } label: { Label(L.t("game_new"), systemImage: "plus") }
            }
            if let active = store.active(session.code) {
                Section {
                    Button { edit(active) } label: { Label(L.t("game_edit"), systemImage: "slider.horizontal.3") }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(Color(hex: 0x0E0F11))
        .navigationTitle(L.t("menu_game"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .preferredColorScheme(.dark)
        .confirmationDialog(L.t("game_new_title"), isPresented: $newSheet, titleVisibility: .visible) {
            Button(L.t("game_tpl_shooter")) { create(GameTemplates.shooter()) }
            Button(L.t("game_tpl_skills")) { create(GameTemplates.skills()) }
            Button(L.t("game_tpl_arrows")) { create(GameTemplates.arrows()) }
            Button(L.t("game_tpl_blank")) { create(GameTemplates.blank()) }
        }
        .alert(L.t("rename"), isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })) {
            TextField(L.t("game_layout_name"), text: $name)
            Button(L.t("save")) {
                if var l = renaming, !name.trimmingCharacters(in: .whitespaces).isEmpty {
                    l.name = name.trimmingCharacters(in: .whitespaces)
                    store.update(l)
                }
                renaming = nil
            }
            Button(L.t("cancel"), role: .cancel) { renaming = nil }
        }
        .confirmationDialog(deleting.map { L.t("game_delete_title", $0.name) } ?? "", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
                            titleVisibility: .visible) {
            Button(L.t("delete"), role: .destructive) {
                if let d = deleting { store.delete(d.id) }
                deleting = nil
            }
        }
    }

    private func create(_ l: GameLayout) {
        let added = store.add(l)
        store.select(session.code, added.id)
        if !store.pref(session.code).enabled { store.setEnabled(session.code, true) }
        if l.items.isEmpty { edit(added) }
    }
}
