import SwiftUI
import UIKit

/// 工程软件极简自适应主题（浅色默认 / 中性深灰可选，移除紫青双色极光渐变）
enum Theme {
    private static func dynamic(light: UInt32, dark: UInt32, alpha: Double = 1) -> Color {
        Color(UIColor { traits in
            let hex = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(
                red: CGFloat((hex >> 16) & 0xff) / 255,
                green: CGFloat((hex >> 8) & 0xff) / 255,
                blue: CGFloat(hex & 0xff) / 255,
                alpha: alpha,
            )
        })
    }

    static let accent = dynamic(light: 0x2563EB, dark: 0x3B82F6)
    static let accentSoft = dynamic(light: 0xEFF6FF, dark: 0x3B82F6, alpha: 0.14)
    static let good = Color(hex: 0x16A34A)
    static let warn = Color(hex: 0xD97706)
    static let bad = Color(hex: 0xDC2626)

    static let bg = dynamic(light: 0xFFFFFF, dark: 0x141619)
    static let bgSidebar = dynamic(light: 0xF3F5F8, dark: 0x1A1D21)
    static let card = dynamic(light: 0xFFFFFF, dark: 0x1E2228)
    static let cardHi = dynamic(light: 0xEEF2F6, dark: 0x262B33)
    static let stroke = dynamic(light: 0xE5E7EB, dark: 0x2D333B)
    static let text = dynamic(light: 0x111827, dark: 0xF3F4F6)
    static let sub = dynamic(light: 0x6B7280, dark: 0x9CA3AF)
    static let faint = dynamic(light: 0x9CA3AF, dark: 0x6B7280)
}

extension Color {
    init(hex: UInt32, alpha: Double = 1) {
        self.init(.sRGB, red: Double((hex >> 16) & 0xff) / 255, green: Double((hex >> 8) & 0xff) / 255,
                  blue: Double(hex & 0xff) / 255, opacity: alpha)
    }
}

/// 1pt 描边克制卡片
struct Card<Content: View>: View {
    var padding: CGFloat = 16
    @ViewBuilder var content: Content

    var body: some View {
        content
            .padding(padding)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.card, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.stroke, lineWidth: 1))
    }
}

struct SectionTitle: View {
    let text: String
    var body: some View {
        Text(text).font(.footnote.weight(.semibold)).foregroundStyle(Theme.sub).textCase(nil)
            .padding(.horizontal, 4)
    }
}

/// 单蓝主按钮
struct PrimaryButtonStyle: ButtonStyle {
    var enabled = true
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.headline)
            .foregroundStyle(.white)
            .frame(maxWidth: .infinity, minHeight: 50)
            .background(Theme.accent.opacity(enabled ? 1 : 0.4), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .scaleEffect(configuration.isPressed ? 0.99 : 1)
            .opacity(configuration.isPressed ? 0.9 : 1)
            .animation(.easeOut(duration: 0.15), value: configuration.isPressed)
    }
}

struct SecondaryButtonStyle: ButtonStyle {
    var tint: Color = Theme.text
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(tint)
            .padding(.horizontal, 14)
            .frame(minHeight: 40)
            .background(Theme.cardHi, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Theme.stroke, lineWidth: 1))
            .scaleEffect(configuration.isPressed ? 0.98 : 1)
            .animation(.easeOut(duration: 0.15), value: configuration.isPressed)
    }
}

/// 状态小圆点 + 文字
struct StatusPill: View {
    let color: Color
    let text: String
    var spinning = false

    var body: some View {
        HStack(spacing: 6) {
            if spinning {
                ProgressView().controlSize(.mini).tint(color)
            } else {
                Circle().fill(color).frame(width: 7, height: 7)
            }
            Text(text).font(.caption.weight(.medium)).foregroundStyle(Theme.sub).lineLimit(1)
        }
        .padding(.horizontal, 10).padding(.vertical, 6)
        .background(Theme.card, in: Capsule())
        .overlay(Capsule().stroke(Theme.stroke, lineWidth: 1))
    }
}

/// 设备图标（系统类型）
struct DeviceIcon: View {
    let os: OsKind
    var size: CGFloat = 44

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.28, style: .continuous).fill(Theme.accentSoft)
            RoundedRectangle(cornerRadius: size * 0.28, style: .continuous).stroke(Theme.stroke, lineWidth: 1)
            Image(systemName: os.symbol).font(.system(size: size * 0.42, weight: .medium)).foregroundStyle(Theme.accent)
        }
        .frame(width: size, height: size)
    }
}

/// 底部弹出的提示条
struct ToastView: View {
    let toast: AppModel.Toast
    let action: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Text(toast.text).font(.subheadline).foregroundStyle(Theme.text).lineLimit(3)
            if let a = toast.action {
                Spacer(minLength: 4)
                Button(a, action: action).font(.subheadline.weight(.bold)).foregroundStyle(Theme.accent)
            }
        }
        .padding(.horizontal, 16).padding(.vertical, 12)
        .background(Theme.card, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.stroke, lineWidth: 1))
        .shadow(color: .black.opacity(0.16), radius: 12, y: 4)
        .padding(.horizontal, 16)
    }
}

/// 在任意视图上叠一个提示条
struct ToastHost: ViewModifier {
    @Bindable var app: AppModel

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            if let t = app.toast {
                ToastView(toast: t) {
                    app.toastAction?()
                    app.toast = nil
                }
                .padding(.bottom, 24)
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .task(id: t.id) {
                    try? await Task.sleep(for: .seconds(t.action == nil ? 2.6 : 6))
                    if app.toast?.id == t.id { withAnimation { app.toast = nil } }
                }
            }
        }
        .animation(.spring(duration: 0.35), value: app.toast)
    }
}

extension View {
    func toasts(_ app: AppModel) -> some View { modifier(ToastHost(app: app)) }
}

/// 相对时间（“3 分钟前”）
func relativeTime(_ t: Double) -> String {
    guard t > 0 else { return "" }
    let f = RelativeDateTimeFormatter()
    f.unitsStyle = .short
    return f.localizedString(for: Date(timeIntervalSince1970: t), relativeTo: Date())
}

/// 跨端统一的画质预设 + 自定义（分辨率 / 帧率 / 码率对数滑块 / 自适应 / 编码格式）
struct QualityControlsSections: View {
    @Binding var quality: Quality
    let usableCodecs: [Codec]
    var autoCodec: Bool = false
    var onSelectCodec: ((Codec?) -> Void)? = nil

    private var currentPreset: Preset? { Preset.match(quality) }

    var body: some View {
        Section(L.t("menu_quality")) {
            ForEach(Preset.allCases) { p in
                Button {
                    quality = p.quality(quality.codec)
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(L.t("preset_\(p.rawValue)")).foregroundStyle(Theme.text)
                            Text(L.t("preset_\(p.rawValue)_desc")).font(.caption).foregroundStyle(Theme.sub)
                        }
                        Spacer()
                        if currentPreset == p {
                            Image(systemName: "checkmark").foregroundStyle(Theme.accent)
                        }
                    }
                }
            }
            if currentPreset == nil {
                HStack {
                    Text(L.t("preset_custom")).foregroundStyle(Theme.accent).fontWeight(.semibold)
                    Spacer()
                    Image(systemName: "checkmark").foregroundStyle(Theme.accent)
                }
            }
        }

        Section {
            Picker(L.t("quality_resolution"), selection: $quality.maxShort) {
                ForEach(Quality.resOptions, id: \.self) { res in
                    Text(res == 0 ? L.t("quality_native") : (res == 2160 ? "4K" : "\(res)p")).tag(res)
                }
            }
            Picker(L.t("quality_fps"), selection: $quality.fps) {
                ForEach(Quality.fpsOptions, id: \.self) { fps in
                    Text("\(fps) fps").tag(fps)
                }
            }
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    Text(L.t("quality_bitrate")).foregroundStyle(Theme.text)
                    Spacer()
                    Text(Quality.formatKbps(quality.kbps)).font(.subheadline.monospacedDigit()).foregroundStyle(Theme.accent)
                }
                Slider(
                    value: Binding(
                        get: { Quality.kbpsToSlider(quality.kbps) },
                        set: { quality.kbps = Quality.sliderToKbps($0) },
                    ),
                    in: 0...100,
                )
            }
            Toggle(L.t("quality_adaptive"), isOn: $quality.adaptive)
        }

        Section(L.t("codec")) {
            if let onSelectCodec {
                Button {
                    onSelectCodec(nil)
                } label: {
                    HStack {
                        Text(L.t("codec_auto")).foregroundStyle(Theme.text)
                        Spacer()
                        if autoCodec { Image(systemName: "checkmark").foregroundStyle(Theme.accent) }
                    }
                }
            }
            ForEach(usableCodecs) { c in
                Button {
                    if let onSelectCodec { onSelectCodec(c) } else { quality.codec = c }
                } label: {
                    HStack {
                        Text(c.label).foregroundStyle(Theme.text)
                        Spacer()
                        if !autoCodec && quality.codec == c { Image(systemName: "checkmark").foregroundStyle(Theme.accent) }
                    }
                }
            }
        }
    }
}
