import SwiftUI
import UIKit

/// 画面还没来、断线重连、对方离线、会话结束时盖在画面上的那一层
struct SessionOverlay: View {
    let session: RemoteSession
    let ui: SessionUIState
    let close: () -> Void

    var body: some View {
        ZStack {
            Color.black.opacity(session.phase == .live ? 0.35 : 0.8).ignoresSafeArea()
            VStack(spacing: 18) {
                switch session.phase {
                case .connecting:
                    spinner(L.t("session_connecting", session.hostName))
                    button(L.t("cancel"), close)
                case .live:
                    spinner(L.t("session_waiting_video"))
                case .reconnecting:
                    spinner(L.t("session_reconnecting"))
                    button(L.t("disconnect"), close)
                case .waitingHost:
                    DeviceIcon(os: session.os, size: 64).opacity(0.7)
                    Text(L.t("session_waiting_host", session.hostName)).font(.title3.weight(.semibold)).foregroundStyle(.white)
                    Text(L.t("session_waiting_host_detail")).font(.subheadline).foregroundStyle(Theme.sub)
                    HStack(spacing: 12) {
                        button(L.t("retry")) { session.retryNow() }
                        button(L.t("disconnect"), close)
                    }
                case .ended(let p), .failed(let p):
                    Image(systemName: "bolt.horizontal.circle").font(.system(size: 48)).foregroundStyle(Theme.sub)
                    Text(L.t("session_ended")).font(.title3.weight(.semibold)).foregroundStyle(.white)
                    Text(Messages.problem(p)).font(.subheadline).foregroundStyle(Theme.sub).multilineTextAlignment(.center)
                    button(L.t("close"), close)
                case .closed:
                    EmptyView()
                }
            }
            .padding(32)
            .frame(maxWidth: 460)
        }
        .preferredColorScheme(.dark)
    }

    private func spinner(_ text: String) -> some View {
        VStack(spacing: 14) {
            ProgressView().controlSize(.large).tint(.white)
            Text(text).font(.headline).foregroundStyle(.white).multilineTextAlignment(.center)
        }
    }

    private func button(_ t: String, _ f: @escaping () -> Void) -> some View {
        Button(t, action: f).buttonStyle(SecondaryButtonStyle())
    }
}

/// 画面顶上的提示：被控端的问题（缺权限、采集失败）、只能看、剪贴板来了这类短提示
struct SessionBanner: View {
    let session: RemoteSession
    let app: AppModel
    @State private var hidden: Set<String> = []

    private var lines: [(String, String, Color)] {
        var out: [(String, String, Color)] = []
        if session.viewOnly, session.phase == .live { out.append(("viewOnly", L.t("view_only_host"), Theme.sub)) }
        for (k, n) in session.notices.sorted(by: { $0.key < $1.key }) {
            if let text = Messages.notice(n, host: session.os) { out.append((k, text, Theme.warn)) }
        }
        if let e = session.audioError { out.append(("audio", L.t("audio_playback_failed", e), Theme.warn)) }
        return out.filter { !hidden.contains($0.0) }
    }

    var body: some View {
        VStack(spacing: 8) {
            if let t = app.toast {
                HStack(spacing: 10) {
                    Text(t.text).font(.footnote.weight(.medium)).foregroundStyle(.white)
                    if let a = t.action {
                        Button(a) {
                            app.toastAction?()
                            app.toast = nil
                        }.font(.footnote.weight(.bold)).foregroundStyle(Theme.accent)
                    }
                }
                .padding(.horizontal, 14).padding(.vertical, 9)
                .background(.ultraThinMaterial, in: Capsule())
                .transition(.move(edge: .top).combined(with: .opacity))
                .task(id: t.id) {
                    try? await Task.sleep(for: .seconds(t.action == nil ? 2.4 : 6))
                    if app.toast?.id == t.id { withAnimation { app.toast = nil } }
                }
            }
            if !session.viewOnly, !session.canControl, session.phase == .live {
                HStack(spacing: 8) {
                    Image(systemName: "eye").foregroundStyle(Theme.accent)
                    Text(L.t("watch_only_badge")).font(.footnote.weight(.medium)).foregroundStyle(.white)
                    Button(L.t("request_control_upgrade")) {
                        session.requestControlUpgrade()
                        app.show(L.t("control_upgrade_requested"))
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Theme.accent, in: Capsule())
                }
                .padding(.leading, 12).padding(.trailing, 8).padding(.vertical, 6)
                .background(.ultraThinMaterial, in: Capsule())
            }
            ForEach(lines, id: \.0) { k, text, color in
                Button {
                    withAnimation { _ = hidden.insert(k) }
                } label: {
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: color == Theme.warn ? "exclamationmark.triangle.fill" : "eye").foregroundStyle(color)
                        Text(text).font(.footnote).foregroundStyle(.white).multilineTextAlignment(.leading)
                        Image(systemName: "xmark").font(.caption2).foregroundStyle(Theme.faint)
                    }
                    .padding(.horizontal, 14).padding(.vertical, 10)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)
            }
        }
        .frame(maxWidth: 560)
        .animation(.spring(duration: 0.3), value: app.toast)
        .preferredColorScheme(.dark)
    }
}

/// 控制手机时画面下方的返回 / 主页 / 最近任务
struct NavKeysBar: View {
    let action: (SystemAction) -> Void

    var body: some View {
        HStack {
            Spacer()
            key("arrowtriangle.backward.fill", .back)
            Spacer()
            key("circle", .home)
            Spacer()
            key("square", .recents)
            Spacer()
        }
        .frame(height: 52)
        .frame(maxHeight: .infinity, alignment: .top)
        .background(Color.black)
    }

    private func key(_ icon: String, _ a: SystemAction) -> some View {
        Button { action(a) } label: {
            Image(systemName: icon).font(.system(size: 18, weight: .semibold)).foregroundStyle(.white.opacity(0.85))
                .frame(width: 64, height: 44).contentShape(Rectangle())
        }
        .accessibilityLabel(L.t("action_\(a.rawValue)"))
    }
}

/// 底部 3-Tab 键盘面板（完全独立于系统 IME 焦点周期）
struct KeyboardBottomPanel: View {
    @Bindable var app: AppModel
    let session: RemoteSession
    @Bindable var ui: SessionUIState
    @Bindable var keyboard: KeyboardState
    let onSelectMode: (KeyboardPanelMode) -> Void
    let onEnterEdit: () -> Void
    let onDoneEdit: () -> Void
    let onOpenAddShortcut: () -> Void
    let onClose: () -> Void

    var body: some View {
        let headerH: CGFloat = ui.isLandscape ? 36 : 42
        let contentH: CGFloat = ui.isLandscape ? 184 : 264
        let list = ui.editingShortcuts ? ui.draftShortcuts : app.settings.shortcuts

        VStack(spacing: 0) {
            if ui.keyboardMode == .ime, !keyboard.composing.isEmpty {
                Text(keyboard.composing)
                    .font(.callout)
                    .foregroundStyle(.white)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 5)
                    .background(Color.black.opacity(0.38), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .frame(maxWidth: .infinity, alignment: .center)
                    .padding(.bottom, 6)
                    .allowsHitTesting(false)
            }

            VStack(spacing: 0) {
                Rectangle()
                    .fill(KeyPalette.panelBorder)
                    .frame(height: 1)

                if ui.keyboardMode == .shortcuts, ui.editingShortcuts {
                    shortcutEditHeader(height: headerH)
                } else {
                    tabBar(height: headerH)
                }

                switch ui.keyboardMode {
                case .ime:
                    if ui.imeKeyboardHeight <= 2 {
                        Button { onSelectMode(.ime) } label: {
                            Text(L.t("kb_tap_for_ime"))
                                .font(.caption)
                                .foregroundStyle(KeyPalette.muted)
                                .frame(maxWidth: .infinity)
                                .frame(height: 34)
                        }
                        .buttonStyle(.plain)
                    }
                case .shortcuts:
                    ShortcutsGridTab(
                        shortcuts: list,
                        editing: ui.editingShortcuts,
                        landscape: ui.isLandscape,
                        keyboard: keyboard,
                        os: session.os,
                        onEnterEdit: onEnterEdit,
                        onOpenAdd: onOpenAddShortcut,
                        onDelete: { idx in
                            guard idx < ui.draftShortcuts.count else { return }
                            ui.draftShortcuts.remove(at: idx)
                        },
                        onMove: { idx, delta in
                            let target = idx + delta
                            guard ui.draftShortcuts.indices.contains(idx), ui.draftShortcuts.indices.contains(target) else { return }
                            let item = ui.draftShortcuts.remove(at: idx)
                            ui.draftShortcuts.insert(item, at: target)
                        },
                    )
                    .frame(height: contentH)
                case .pcKeyboard:
                    PcKeyboardTab(os: session.os, keyboard: keyboard, landscape: ui.isLandscape)
                        .frame(height: contentH)
                case .closed:
                    EmptyView()
                }
            }
            .background(KeyPalette.panelBg)
        }
        .preferredColorScheme(.dark)
    }

    private func tabBar(height: CGFloat) -> some View {
        HStack(spacing: 0) {
            HStack(spacing: 2) {
                tabButton(L.t("kb_tab_ime"), mode: .ime, height: height)
                tabButton(L.t("kb_tab_shortcuts"), mode: .shortcuts, height: height)
                tabButton(L.t("kb_tab_pc"), mode: .pcKeyboard, height: height)
            }
            Spacer(minLength: 0)
            Button(action: onClose) {
                Image(systemName: "xmark")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 28, height: 28)
                    .background(KeyPalette.keyBg, in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L.t("hide_keyboard"))
        }
        .frame(height: height)
        .padding(.horizontal, 10)
    }

    private func tabButton(_ title: String, mode: KeyboardPanelMode, height: CGFloat) -> some View {
        let selected = ui.keyboardMode == mode
        return Button { onSelectMode(mode) } label: {
            ZStack(alignment: .bottom) {
                Text(title)
                    .font(.system(size: 13, weight: selected ? .semibold : .medium))
                    .foregroundStyle(selected ? KeyPalette.blueAccent : KeyPalette.muted)
                    .padding(.horizontal, 12)
                    .frame(height: height)
                if selected {
                    RoundedRectangle(cornerRadius: 1.5)
                        .fill(KeyPalette.blueAccent)
                        .frame(width: 24, height: 2.5)
                }
            }
        }
        .buttonStyle(.plain)
    }

    private func shortcutEditHeader(height: CGFloat) -> some View {
        HStack(spacing: 8) {
            Text(L.t("shortcuts_edit"))
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(.white)
            Spacer()
            Button {
                ui.draftShortcuts = ShortcutItem.defaults
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "arrow.counterclockwise").font(.system(size: 11, weight: .semibold))
                    Text(L.t("shortcuts_restore")).font(.system(size: 12))
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
            }
            .buttonStyle(.plain)
            Button(action: onDoneEdit) {
                HStack(spacing: 4) {
                    Image(systemName: "checkmark").font(.system(size: 11, weight: .bold))
                    Text(L.t("shortcuts_done")).font(.system(size: 12, weight: .semibold))
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 12)
                .padding(.vertical, 5)
                .background(KeyPalette.bluePrimary, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
            }
            .buttonStyle(.plain)
        }
        .frame(height: height)
        .padding(.horizontal, 10)
    }
}

private enum KeyPalette {
    static let panelBg = Color(hex: 0x181B20)
    static let panelBorder = Color(hex: 0x2B313B)
    static let keyBg = Color(hex: 0x262B33)
    static let keyPressed = Color(hex: 0x3B82F6)
    static let blueAccent = Color(hex: 0x3B82F6)
    static let bluePrimary = Color(hex: 0x2563EB)
    static let blueSoft = Color(hex: 0x3B82F6, alpha: 0.16)
    static let muted = Color(hex: 0x9CA3AF)
    static let dangerRed = Color(hex: 0xEF4444)

    static let defaultSubtitleIds: Set<String> = Set(ShortcutItem.defaults.map(\.id))
}

private struct ShortcutsGridTab: View {
    let shortcuts: [ShortcutItem]
    let editing: Bool
    let landscape: Bool
    let keyboard: KeyboardState
    let os: OsKind
    let onEnterEdit: () -> Void
    let onOpenAdd: () -> Void
    let onDelete: (Int) -> Void
    let onMove: (Int, Int) -> Void

    var body: some View {
        let count = landscape ? 5 : 3
        let cardH: CGFloat = landscape ? 52 : 58
        let columns = Array(repeating: GridItem(.flexible(), spacing: 8), count: count)

        ScrollView {
            LazyVGrid(columns: columns, spacing: 8) {
                if editing {
                    Button(action: onOpenAdd) {
                        HStack(spacing: 4) {
                            Image(systemName: "plus").font(.system(size: 13, weight: .bold))
                            Text(L.t("shortcuts_add_short")).font(.system(size: 13, weight: .semibold))
                        }
                        .foregroundStyle(KeyPalette.blueAccent)
                        .frame(maxWidth: .infinity)
                        .frame(height: cardH)
                        .background(KeyPalette.blueSoft, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .overlay {
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .strokeBorder(KeyPalette.blueAccent, style: StrokeStyle(lineWidth: 1.5, dash: [6, 5]))
                        }
                    }
                    .buttonStyle(.plain)
                } else {
                    Button(action: onEnterEdit) {
                        HStack(spacing: 4) {
                            Image(systemName: "pencil").font(.system(size: 12, weight: .semibold))
                            Text(L.t("shortcuts_edit_short")).font(.system(size: 13, weight: .semibold))
                        }
                        .foregroundStyle(KeyPalette.blueAccent)
                        .frame(maxWidth: .infinity)
                        .frame(height: cardH)
                        .background(KeyPalette.blueSoft, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(KeyPalette.blueAccent.opacity(0.5), lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }

                ForEach(Array(shortcuts.enumerated()), id: \.offset) { idx, item in
                    let sub = localizedSubtitle(item)
                    ZStack(alignment: .topTrailing) {
                        Group {
                            if editing {
                                cardContent(item: item, sub: sub, idx: idx, cardH: cardH)
                            } else {
                                Button {
                                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                    if item.keys.count == 1 {
                                        keyboard.press(item.keys[0])
                                    } else {
                                        keyboard.chord(item.keys)
                                    }
                                } label: {
                                    cardContent(item: item, sub: sub, idx: idx, cardH: cardH)
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if editing {
                            Button { onDelete(idx) } label: {
                                Image(systemName: "minus")
                                    .font(.system(size: 9, weight: .bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 18, height: 18)
                                    .background(KeyPalette.dangerRed, in: Circle())
                            }
                            .buttonStyle(.plain)
                            .padding(3)
                            .accessibilityLabel(L.t("delete"))
                        }
                    }
                }
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
        }
    }

    private func cardContent(item: ShortcutItem, sub: String, idx: Int, cardH: CGFloat) -> some View {
        VStack(spacing: 2) {
            Text(item.label)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(.white)
                .lineLimit(1)
            if editing {
                HStack(spacing: 12) {
                    Button { onMove(idx, -1) } label: {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(idx > 0 ? KeyPalette.muted : Color(hex: 0x4B5563))
                            .frame(width: 22, height: 16)
                    }
                    .buttonStyle(.plain)
                    .disabled(idx <= 0)
                    Button { onMove(idx, 1) } label: {
                        Image(systemName: "chevron.right")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(idx < shortcuts.count - 1 ? KeyPalette.muted : Color(hex: 0x4B5563))
                            .frame(width: 22, height: 16)
                    }
                    .buttonStyle(.plain)
                    .disabled(idx >= shortcuts.count - 1)
                }
            } else if !sub.isEmpty {
                Text(sub)
                    .font(.system(size: 10.5))
                    .foregroundStyle(KeyPalette.muted)
                    .lineLimit(1)
            }
        }
        .padding(.horizontal, 6)
        .frame(maxWidth: .infinity)
        .frame(height: cardH)
        .background(KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private func localizedSubtitle(_ item: ShortcutItem) -> String {
        if item.subtitle.isEmpty || KeyPalette.defaultSubtitleIds.contains(item.id) {
            let k = "sc_\(item.id)"
            let v = L.t(k)
            if v != k { return v }
        }
        return item.subtitle
    }
}

private struct PcKeyDef: Identifiable {
    let id = UUID()
    let code: String
    let label: String
    var sub: String = ""
    var weight: CGFloat = 1
    var repeatable: Bool = false
}

private struct KeyCapButtonStyle: ButtonStyle {
    var corner: CGFloat = 7
    var onPress: (Bool) -> Void

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(
                RoundedRectangle(cornerRadius: corner, style: .continuous)
                    .fill(configuration.isPressed ? KeyPalette.keyPressed : KeyPalette.keyBg)
            )
            .onChange(of: configuration.isPressed) { _, next in
                onPress(next)
            }
    }
}

private struct PcKeyButton: View {
    let def: PcKeyDef
    let height: CGFloat
    let onFire: () -> Void

    @State private var isPressed = false
    @State private var didRepeat = false

    var body: some View {
        Button {
            if didRepeat {
                didRepeat = false
            } else {
                onFire()
            }
        } label: {
            Group {
                if !def.sub.isEmpty {
                    VStack(spacing: 0) {
                        Text(def.sub)
                            .font(.system(size: 9))
                            .foregroundStyle(isPressed ? .white : KeyPalette.muted)
                            .lineLimit(1)
                        Text(def.label)
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                    }
                } else {
                    Text(def.label)
                        .font(.system(size: def.label.count >= 4 ? 10.5 : 13, weight: .medium))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                }
            }
            .padding(.horizontal, 2)
            .frame(maxWidth: .infinity)
            .frame(height: height)
        }
        .buttonStyle(KeyCapButtonStyle { next in isPressed = next })
        .task(id: isPressed) {
            guard isPressed else { return }
            didRepeat = false
            guard def.repeatable else { return }
            try? await Task.sleep(for: .milliseconds(380))
            while !Task.isCancelled && isPressed {
                didRepeat = true
                onFire()
                try? await Task.sleep(for: .milliseconds(55))
            }
        }
    }
}

private struct PcKeyboardTab: View {
    let os: OsKind
    let keyboard: KeyboardState
    let landscape: Bool

    @State private var comboMode = false
    @State private var comboMods: Set<String> = []
    @State private var page = 0
    @State private var hintText: String?

    private let modOrder = ["ControlLeft", "ShiftLeft", "AltLeft", "MetaLeft"]

    var body: some View {
        let gap: CGFloat = landscape ? 4 : 6
        let modH: CGFloat = landscape ? 28 : 34
        let keyH: CGFloat = landscape ? 30 : 44
        let metaLabel = os == .mac ? "⌘" : "Win"

        VStack(spacing: gap) {
            if let hintText {
                Text(hintText)
                    .font(.caption2)
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 3)
                    .background(KeyPalette.bluePrimary.opacity(0.9), in: Capsule())
                    .task(id: hintText) {
                        try? await Task.sleep(for: .seconds(2.2))
                        if self.hintText == hintText { self.hintText = nil }
                    }
            }

            HStack(spacing: 5) {
                Button {
                    comboMode.toggle()
                    if !comboMode {
                        comboMods.removeAll()
                    } else {
                        hintText = L.t("kb_combo_mode_hint")
                    }
                } label: {
                    HStack(spacing: 5) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 3, style: .continuous)
                                .fill(comboMode ? KeyPalette.blueAccent : Color.clear)
                                .frame(width: 14, height: 14)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 3, style: .continuous)
                                        .stroke(comboMode ? KeyPalette.blueAccent : KeyPalette.muted, lineWidth: 1.5)
                                )
                            if comboMode {
                                Image(systemName: "checkmark").font(.system(size: 9, weight: .bold)).foregroundStyle(.white)
                            }
                        }
                        Text(L.t("kb_combo_mode"))
                            .font(.system(size: 11.5, weight: .medium))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                    }
                    .padding(.horizontal, 8)
                    .frame(height: modH)
                    .background(comboMode ? KeyPalette.blueSoft : KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                    .overlay {
                        if comboMode {
                            RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(KeyPalette.blueAccent, lineWidth: 1)
                        }
                    }
                }
                .buttonStyle(.plain)

                ForEach([
                    ("ControlLeft", "Ctrl"),
                    ("ShiftLeft", "Shift"),
                    ("AltLeft", "Alt"),
                    ("MetaLeft", metaLabel),
                ], id: \.0) { code, label in
                    let selected = comboMode && comboMods.contains(code)
                    Button {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        if comboMode {
                            if comboMods.contains(code) { comboMods.remove(code) } else { comboMods.insert(code) }
                        } else {
                            keyboard.press(code)
                        }
                    } label: {
                        Text(label)
                            .font(.system(size: 12, weight: selected ? .semibold : .medium))
                            .foregroundStyle(selected ? KeyPalette.blueAccent : .white)
                            .frame(maxWidth: .infinity)
                            .frame(height: modH)
                            .background(selected ? KeyPalette.blueSoft : KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                            .overlay {
                                if selected {
                                    RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(KeyPalette.blueAccent, lineWidth: 1.5)
                                }
                            }
                    }
                    .buttonStyle(.plain)
                }
            }
            .frame(height: modH)

            TabView(selection: $page) {
                keyGrid(PcKeyboardLayout.page1, keyH: keyH, gap: gap).tag(0)
                keyGrid(PcKeyboardLayout.page2, keyH: keyH, gap: gap).tag(1)
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            .frame(maxHeight: .infinity)

            HStack(spacing: 8) {
                ForEach(0..<2, id: \.self) { idx in
                    let active = page == idx
                    Button { withAnimation(.easeInOut(duration: 0.2)) { page = idx } } label: {
                        RoundedRectangle(cornerRadius: 2)
                            .fill(active ? KeyPalette.blueAccent : Color(hex: 0x4B5563))
                            .frame(width: active ? 20 : 10, height: 3)
                    }
                    .buttonStyle(.plain)
                }
            }
            .frame(height: 10)
        }
        .padding(.horizontal, 6)
        .padding(.vertical, landscape ? 4 : 6)
    }

    private func keyGrid(_ rows: [[PcKeyDef]], keyH: CGFloat, gap: CGFloat) -> some View {
        GeometryReader { geo in
            let rowSpacing: CGFloat = 4
            VStack(spacing: gap) {
                ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                    let totalWeight = row.reduce(CGFloat(0)) { $0 + $1.weight }
                    let usableW = max(1, geo.size.width - rowSpacing * CGFloat(max(0, row.count - 1)))
                    HStack(spacing: rowSpacing) {
                        ForEach(row) { key in
                            let w = usableW * (key.weight / max(totalWeight, 1))
                            if key.code.isEmpty {
                                Color.clear.frame(width: w, height: keyH)
                            } else {
                                PcKeyButton(def: key, height: keyH) {
                                    sendKey(key.code)
                                }
                                .frame(width: w, height: keyH)
                            }
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private func sendKey(_ code: String) {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if comboMode, !comboMods.isEmpty {
            let mods = modOrder.filter { comboMods.contains($0) }
            keyboard.chord(mods + [code])
            comboMods.removeAll()
        } else {
            keyboard.press(code)
        }
    }
}

/// 独立的「按键编辑」录制覆盖页：挂载在 SessionController 顶层，不因自定义名称框失焦/聚焦而关闭
struct ShortcutRecorderView: View {
    let os: OsKind
    let onCancel: () -> Void
    let onSave: (ShortcutItem) -> Void

    @State private var recorded: [String] = []
    @State private var customName = ""

    var body: some View {
        VStack(spacing: 0) {
            // 顶部栏
            HStack(spacing: 8) {
                Button(action: onCancel) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.t("back"))
                Text(L.t("shortcuts_editor_title"))
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                Spacer()
                Button(L.t("cancel"), action: onCancel)
                    .font(.system(size: 14))
                    .foregroundStyle(KeyPalette.muted)
                Button {
                    let trimmed = customName.trimmingCharacters(in: .whitespacesAndNewlines)
                    let clipped = String(trimmed.prefix(ShortcutItem.maxLabelLen))
                    let label = clipped.isEmpty ? PcKeyboardLayout.compactLabel(recorded, os: os) : clipped
                    onSave(ShortcutItem(id: "custom_\(UUID().uuidString)", label: label, keys: recorded, subtitle: ""))
                } label: {
                    Text(L.t("save"))
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 6)
                        .background(KeyPalette.bluePrimary.opacity(recorded.isEmpty ? 0.45 : 1), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                }
                .buttonStyle(.plain)
                .disabled(recorded.isEmpty)
            }
            .frame(height: 48)
            .padding(.horizontal, 10)
            .background(KeyPalette.panelBg)

            Rectangle().fill(KeyPalette.panelBorder).frame(height: 1)

            // 中间两列输入区
            HStack(alignment: .top, spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(L.t("shortcuts_keys_label")).font(.caption).foregroundStyle(KeyPalette.muted)
                    HStack(spacing: 6) {
                        Text(recorded.isEmpty ? L.t("shortcuts_keys_hint") : recorded.map { PcKeyboardLayout.displayName($0, os: os) }.joined(separator: " + "))
                            .font(.system(size: 13))
                            .foregroundStyle(recorded.isEmpty ? KeyPalette.muted : .white)
                            .lineLimit(1)
                        Spacer(minLength: 0)
                        if !recorded.isEmpty {
                            Button(L.t("shortcuts_clear")) { recorded.removeAll() }
                                .font(.caption.weight(.medium))
                                .foregroundStyle(KeyPalette.blueAccent)
                        }
                    }
                    .padding(.horizontal, 10)
                    .frame(height: 46)
                    .background(KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(KeyPalette.panelBorder, lineWidth: 1))
                }
                .frame(maxWidth: .infinity)

                VStack(alignment: .leading, spacing: 4) {
                    Text(L.t("shortcuts_name_label")).font(.caption).foregroundStyle(KeyPalette.muted)
                    HStack(spacing: 6) {
                        TextField(L.t("shortcuts_name_hint"), text: $customName)
                            .font(.system(size: 13))
                            .foregroundStyle(.white)
                            .onChange(of: customName) { _, next in
                                if next.count > ShortcutItem.maxLabelLen {
                                    customName = String(next.prefix(ShortcutItem.maxLabelLen))
                                }
                            }
                        if !customName.isEmpty {
                            Button { customName = "" } label: {
                                Image(systemName: "xmark.circle.fill").font(.system(size: 14)).foregroundStyle(KeyPalette.muted)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 10)
                    .frame(height: 46)
                    .background(KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(customName.isEmpty ? KeyPalette.panelBorder : KeyPalette.blueAccent, lineWidth: 1))
                }
                .frame(maxWidth: .infinity)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)

            // 下方完整虚拟 PC 键盘
            GeometryReader { geo in
                let wide = geo.size.width >= 640
                ScrollView([.horizontal, .vertical]) {
                    Group {
                        if wide {
                            HStack(alignment: .top, spacing: 10) {
                                recorderRows(PcKeyboardLayout.recorderMain, unitW: 35)
                                recorderRows(PcKeyboardLayout.recorderNumpad, unitW: 40)
                            }
                        } else {
                            VStack(alignment: .leading, spacing: 8) {
                                recorderRows(PcKeyboardLayout.recorderMain, unitW: 35)
                                recorderRows(PcKeyboardLayout.recorderNumpad, unitW: 40)
                            }
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                }
            }
        }
        .background(Color(hex: 0x111418).ignoresSafeArea())
        .preferredColorScheme(.dark)
    }

    private func recorderRows(_ rows: [[PcKeyDef]], unitW: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                HStack(spacing: 4) {
                    ForEach(row) { key in
                        let label = key.code == "MetaLeft" ? (os == .mac ? "⌘" : "Win") : key.label
                        let selected = recorded.contains(key.code)
                        Button {
                            if let idx = recorded.firstIndex(of: key.code) {
                                recorded.remove(at: idx)
                            } else if recorded.count < ShortcutItem.maxKeys {
                                recorded.append(key.code)
                            }
                        } label: {
                            Text(label)
                                .font(.system(size: label.count >= 4 ? 10 : 11.5, weight: selected ? .semibold : .medium))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                                .frame(width: unitW * key.weight, height: 34)
                                .background(selected ? KeyPalette.bluePrimary : KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
                                .overlay(
                                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                                        .stroke(selected ? Color(hex: 0x93C5FD) : KeyPalette.panelBorder, lineWidth: selected ? 1.5 : 1)
                                )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }
}

private enum PcKeyboardLayout {
    static let page1: [[PcKeyDef]] = [
        (1...9).map { PcKeyDef(code: "Digit\($0)", label: "\($0)") } + [PcKeyDef(code: "Digit0", label: "0")],
        ["Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"].map { PcKeyDef(code: "Key\($0)", label: $0) },
        ["A", "S", "D", "F", "G", "H", "J", "K", "L"].map { PcKeyDef(code: "Key\($0)", label: $0) }
            + [PcKeyDef(code: "Backspace", label: "⌫", weight: 1.3, repeatable: true)],
        ["Z", "X", "C", "V", "B", "N", "M"].map { PcKeyDef(code: "Key\($0)", label: $0) }
            + [PcKeyDef(code: "Space", label: "Space", weight: 2.0), PcKeyDef(code: "Enter", label: "Enter", weight: 1.5)],
    ]

    static let page2: [[PcKeyDef]] = [
        [
            PcKeyDef(code: "Minus", label: "-", sub: "_"),
            PcKeyDef(code: "Equal", label: "=", sub: "+"),
            PcKeyDef(code: "BracketLeft", label: "[", sub: "{"),
            PcKeyDef(code: "BracketRight", label: "]", sub: "}"),
            PcKeyDef(code: "Backslash", label: "\\", sub: "|"),
            PcKeyDef(code: "Semicolon", label: ";", sub: ":"),
            PcKeyDef(code: "Quote", label: "'", sub: "\""),
            PcKeyDef(code: "Comma", label: ",", sub: "<"),
            PcKeyDef(code: "Period", label: ".", sub: ">"),
            PcKeyDef(code: "Slash", label: "/", sub: "?"),
        ],
        [
            PcKeyDef(code: "F1", label: "F1"),
            PcKeyDef(code: "F2", label: "F2"),
            PcKeyDef(code: "F3", label: "F3"),
            PcKeyDef(code: "F4", label: "F4"),
            PcKeyDef(code: "PrintScreen", label: "PrtSc"),
            PcKeyDef(code: "ScrollLock", label: "ScrLK"),
            PcKeyDef(code: "Pause", label: "Pause"),
            PcKeyDef(code: "Escape", label: "Esc"),
            PcKeyDef(code: "Tab", label: "Tab"),
            PcKeyDef(code: "Backquote", label: "`", sub: "~"),
        ],
        [
            PcKeyDef(code: "F5", label: "F5"),
            PcKeyDef(code: "F6", label: "F6"),
            PcKeyDef(code: "F7", label: "F7"),
            PcKeyDef(code: "F8", label: "F8"),
            PcKeyDef(code: "Insert", label: "Ins"),
            PcKeyDef(code: "Home", label: "Home"),
            PcKeyDef(code: "PageUp", label: "PgUp"),
            PcKeyDef(code: "CapsLock", label: "Caps"),
            PcKeyDef(code: "ArrowUp", label: "↑", repeatable: true),
            PcKeyDef(code: "", label: ""),
        ],
        [
            PcKeyDef(code: "F9", label: "F9"),
            PcKeyDef(code: "F10", label: "F10"),
            PcKeyDef(code: "F11", label: "F11"),
            PcKeyDef(code: "F12", label: "F12"),
            PcKeyDef(code: "Delete", label: "Del"),
            PcKeyDef(code: "End", label: "End"),
            PcKeyDef(code: "PageDown", label: "PgDn"),
            PcKeyDef(code: "ArrowLeft", label: "←", repeatable: true),
            PcKeyDef(code: "ArrowDown", label: "↓", repeatable: true),
            PcKeyDef(code: "ArrowRight", label: "→", repeatable: true),
        ],
    ]

    static let recorderMain: [[PcKeyDef]] = [
        [PcKeyDef(code: "Escape", label: "Esc", weight: 1.15)] + (1...12).map { PcKeyDef(code: "F\($0)", label: "F\($0)", weight: 0.95) },
        [PcKeyDef(code: "Backquote", label: "`", weight: 0.9)]
            + (1...9).map { PcKeyDef(code: "Digit\($0)", label: "\($0)", weight: 0.9) }
            + [
                PcKeyDef(code: "Digit0", label: "0", weight: 0.9),
                PcKeyDef(code: "Minus", label: "-", weight: 0.9),
                PcKeyDef(code: "Equal", label: "=", weight: 0.9),
                PcKeyDef(code: "Backspace", label: "⌫", weight: 1.45),
            ],
        [PcKeyDef(code: "Tab", label: "Tab", weight: 1.25)]
            + ["Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"].map { PcKeyDef(code: "Key\($0)", label: $0, weight: 0.95) }
            + [
                PcKeyDef(code: "BracketLeft", label: "[", weight: 0.9),
                PcKeyDef(code: "BracketRight", label: "]", weight: 0.9),
                PcKeyDef(code: "Backslash", label: "\\", weight: 1.1),
            ],
        [PcKeyDef(code: "CapsLock", label: "Caps", weight: 1.45)]
            + ["A", "S", "D", "F", "G", "H", "J", "K", "L"].map { PcKeyDef(code: "Key\($0)", label: $0, weight: 0.95) }
            + [
                PcKeyDef(code: "Semicolon", label: ";", weight: 0.9),
                PcKeyDef(code: "Quote", label: "'", weight: 0.9),
                PcKeyDef(code: "Enter", label: "Enter", weight: 1.65),
            ],
        [PcKeyDef(code: "ShiftLeft", label: "Shift", weight: 1.75)]
            + ["Z", "X", "C", "V", "B", "N", "M"].map { PcKeyDef(code: "Key\($0)", label: $0, weight: 0.95) }
            + [
                PcKeyDef(code: "Comma", label: ",", weight: 0.9),
                PcKeyDef(code: "Period", label: ".", weight: 0.9),
                PcKeyDef(code: "Slash", label: "/", weight: 0.9),
                PcKeyDef(code: "ArrowUp", label: "↑", weight: 1.0),
                PcKeyDef(code: "PrintScreen", label: "PrtSc", weight: 1.2),
            ],
        [
            PcKeyDef(code: "ControlLeft", label: "Ctrl", weight: 1.35),
            PcKeyDef(code: "MetaLeft", label: "Win", weight: 1.25),
            PcKeyDef(code: "AltLeft", label: "Alt", weight: 1.25),
            PcKeyDef(code: "Space", label: "Space", weight: 4.6),
            PcKeyDef(code: "ArrowLeft", label: "←", weight: 1.0),
            PcKeyDef(code: "ArrowDown", label: "↓", weight: 1.0),
            PcKeyDef(code: "ArrowRight", label: "→", weight: 1.0),
        ],
    ]

    static let recorderNumpad: [[PcKeyDef]] = [
        [PcKeyDef(code: "Insert", label: "Ins", weight: 1.1), PcKeyDef(code: "Home", label: "Home", weight: 1.1), PcKeyDef(code: "PageUp", label: "PgUp", weight: 1.1)],
        [PcKeyDef(code: "Delete", label: "Del", weight: 1.1), PcKeyDef(code: "End", label: "End", weight: 1.1), PcKeyDef(code: "PageDown", label: "PgDn", weight: 1.1)],
        [PcKeyDef(code: "Numpad7", label: "Num7", weight: 1.1), PcKeyDef(code: "Numpad8", label: "Num8", weight: 1.1), PcKeyDef(code: "Numpad9", label: "Num9", weight: 1.1)],
        [PcKeyDef(code: "Numpad4", label: "Num4", weight: 1.1), PcKeyDef(code: "Numpad5", label: "Num5", weight: 1.1), PcKeyDef(code: "Numpad6", label: "Num6", weight: 1.1)],
        [PcKeyDef(code: "Numpad1", label: "Num1", weight: 1.1), PcKeyDef(code: "Numpad2", label: "Num2", weight: 1.1), PcKeyDef(code: "Numpad3", label: "Num3", weight: 1.1)],
        [PcKeyDef(code: "Numpad0", label: "Num0", weight: 2.3), PcKeyDef(code: "NumpadDecimal", label: "Num.", weight: 1.1)],
    ]

    static func displayName(_ code: String, os: OsKind) -> String {
        switch code {
        case "ControlLeft", "ControlRight": return "Ctrl"
        case "ShiftLeft", "ShiftRight": return "Shift"
        case "AltLeft", "AltRight": return "Alt"
        case "MetaLeft", "MetaRight": return os == .mac ? "⌘" : "Win"
        case "Escape": return "Esc"
        case "CapsLock": return "Caps Lock"
        case "PrintScreen": return "PrtSc"
        case "ScrollLock": return "ScrLK"
        case "Backspace": return "⌫"
        case "Delete": return "Del"
        case "Insert": return "Ins"
        case "PageUp": return "PgUp"
        case "PageDown": return "PgDn"
        case "Backquote": return "`"
        case "Minus": return "-"
        case "Equal": return "="
        case "BracketLeft": return "["
        case "BracketRight": return "]"
        case "Backslash": return "\\"
        case "Semicolon": return ";"
        case "Quote": return "'"
        case "Comma": return ","
        case "Period": return "."
        case "Slash": return "/"
        case "ArrowUp": return "↑"
        case "ArrowDown": return "↓"
        case "ArrowLeft": return "←"
        case "ArrowRight": return "→"
        case "NumpadDecimal": return "Num."
        default:
            if code.hasPrefix("Key") { return String(code.dropFirst(3)) }
            if code.hasPrefix("Digit") { return String(code.dropFirst(5)) }
            if code.hasPrefix("Numpad") { return "Num" + String(code.dropFirst(6)) }
            return code
        }
    }

    static func compactLabel(_ keys: [String], os: OsKind) -> String {
        keys.map { displayName($0, os: os) }.joined(separator: "+")
    }
}

/// 手势说明（第一次进入远程画面时，菜单里也能打开）
struct GestureTips: View {
    let mode: Gestures.Mode
    let os: OsKind
    @Environment(\.dismiss) private var dismiss

    private var rows: [(String, String, String)] {
        switch mode {
        case .trackpad:
            return [("hand.point.up.left", "g_slide", "g_move_pointer"), ("hand.tap", "g_tap", "g_left_click"),
                    ("hand.point.up.braille", "g_long_press", "g_right_click"), ("hand.draw", "g_tap_then_drag", "g_drag"),
                    ("hand.tap.fill", "g_two_tap", "g_right_click"), ("arrow.up.and.down", "g_two_slide", "g_scroll"),
                    ("arrow.up.left.and.arrow.down.right", "g_pinch", "g_zoom"), ("keyboard", "g_three_tap", "g_keyboard"),
                    ("computermouse", "g_mouse", "g_mouse_desc")]
        case .touch:
            return [("hand.tap", "g_tap", "g_click_there"), ("hand.point.up.braille", "g_long_press", "g_right_click_there"),
                    ("hand.draw", "g_slide", "g_drag"), ("hand.tap.fill", "g_two_tap", "g_right_click"),
                    ("arrow.up.and.down", "g_two_slide", "g_scroll"), ("arrow.up.left.and.arrow.down.right", "g_pinch", "g_zoom_pan"),
                    ("keyboard", "g_three_tap", "g_keyboard"), ("computermouse", "g_mouse", "g_mouse_desc")]
        default:
            return [("hand.tap", "g_tap", "g_same_as_phone"), ("hand.draw", "g_slide", "g_same_as_phone"),
                    ("arrow.up.left.and.arrow.down.right", "g_pinch", "g_same_as_phone"), ("keyboard", "g_three_tap", "g_keyboard")]
        }
    }

    private var title: String {
        switch mode {
        case .trackpad: return L.t("tips_trackpad")
        case .touch: return L.t("tips_touch")
        default: return L.t("tips_phone")
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(rows, id: \.1) { icon, g, what in
                        HStack(spacing: 14) {
                            Image(systemName: icon).font(.title3).foregroundStyle(Theme.accent).frame(width: 34)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(L.t(g)).font(.headline)
                                Text(L.t(what)).font(.subheadline).foregroundStyle(Theme.sub)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                } footer: {
                    Text(L.t("tips_menu"))
                }
            }
            .scrollContentBackground(.hidden)
            .background(Theme.bg)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L.t("done")) { dismiss() } } }
        }
        .preferredColorScheme(.dark)
    }
}
