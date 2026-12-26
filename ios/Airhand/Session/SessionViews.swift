import SwiftUI
import UIKit

/// 触摸拦截容器：确保键盘面板/虚拟鼠标胶囊内部（含按键缝隙）完全消费触摸，绝不透传到底层 SessionCanvas
final class TouchBlockerView: UIView {
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {}
}

/// 画面还没来、断线重连、对方离线、会话结束时盖在画面上的那一层（纯黑底高对比固定深色前景，避免浅色模式不可读）
struct SessionOverlay: View {
    let session: RemoteSession
    let ui: SessionUIState
    let close: () -> Void

    private static let subColor = Color(hex: 0x9CA3AF)
    private static let btnBg = Color(hex: 0x1F2227)
    private static let btnStroke = Color(hex: 0x323740)

    var body: some View {
        ZStack {
            Color.black.opacity(session.phase == .live ? 0.45 : 0.92).ignoresSafeArea()
            VStack(spacing: 18) {
                switch session.phase {
                case .connecting:
                    spinner(L.t("session_connecting", session.hostName))
                    actionButton(L.t("cancel"), close)
                case .live:
                    spinner(L.t("session_waiting_video"))
                case .reconnecting:
                    spinner(L.t("session_reconnecting"))
                    actionButton(L.t("disconnect"), close)
                case .waitingHost:
                    DeviceIcon(os: session.os, size: 64).opacity(0.85)
                    Text(L.t("session_waiting_host", session.hostName))
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.white)
                    Text(L.t("session_waiting_host_detail"))
                        .font(.subheadline)
                        .foregroundStyle(Self.subColor)
                        .multilineTextAlignment(.center)
                    HStack(spacing: 12) {
                        actionButton(L.t("retry")) { session.retryNow() }
                        actionButton(L.t("disconnect"), close)
                    }
                case .ended(let p), .failed(let p):
                    Image(systemName: "bolt.horizontal.circle")
                        .font(.system(size: 48))
                        .foregroundStyle(Self.subColor)
                    Text(L.t("session_ended"))
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.white)
                    Text(Messages.problem(p))
                        .font(.subheadline)
                        .foregroundStyle(Self.subColor)
                        .multilineTextAlignment(.center)
                    actionButton(L.t("close"), close)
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
            Text(text)
                .font(.headline)
                .foregroundStyle(.white)
                .multilineTextAlignment(.center)
        }
    }

    private func actionButton(_ t: String, _ f: @escaping () -> Void) -> some View {
        Button(action: f) {
            Text(t)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 18)
                .frame(minHeight: 42)
                .background(Self.btnBg, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(Self.btnStroke, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

/// 画面顶上的提示：纯实色深灰胶囊 + 1pt 描边（零模糊 / 零 Liquid Glass）
struct SessionBanner: View {
    let session: RemoteSession
    let app: AppModel
    @State private var hidden: Set<String> = []

    private static let pillBg = Color(hex: 0x1A1C1F, alpha: 0.95)
    private static let pillStroke = Color(hex: 0x2F353E)
    private static let warnStroke = Color(hex: 0xD97706, alpha: 0.55)

    private var lines: [(String, String, Color)] {
        var out: [(String, String, Color)] = []
        if session.viewOnly, session.phase == .live { out.append(("viewOnly", L.t("view_only_host"), Color(hex: 0x9CA3AF))) }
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
                        }
                        .font(.footnote.weight(.bold))
                        .foregroundStyle(Color(hex: 0x3B82F6))
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .background(Self.pillBg, in: Capsule())
                .overlay(Capsule().stroke(Self.pillStroke, lineWidth: 1))
                .transition(.move(edge: .top).combined(with: .opacity))
                .task(id: t.id) {
                    try? await Task.sleep(for: .seconds(t.action == nil ? 2.4 : 6))
                    if app.toast?.id == t.id { withAnimation { app.toast = nil } }
                }
            }
            if !session.viewOnly, !session.canControl, session.phase == .live {
                HStack(spacing: 8) {
                    Image(systemName: "eye").foregroundStyle(Color(hex: 0x3B82F6))
                    Text(L.t("watch_only_badge")).font(.footnote.weight(.medium)).foregroundStyle(.white)
                    Button(L.t("request_control_upgrade")) {
                        session.requestControlUpgrade()
                        app.show(L.t("control_upgrade_requested"))
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(Color(hex: 0x3B82F6), in: Capsule())
                }
                .padding(.leading, 12)
                .padding(.trailing, 8)
                .padding(.vertical, 6)
                .background(Self.pillBg, in: Capsule())
                .overlay(Capsule().stroke(Self.pillStroke, lineWidth: 1))
            }
            ForEach(lines, id: \.0) { k, text, color in
                Button {
                    withAnimation { _ = hidden.insert(k) }
                } label: {
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: color == Theme.warn ? "exclamationmark.triangle.fill" : "eye").foregroundStyle(color)
                        Text(text).font(.footnote).foregroundStyle(.white).multilineTextAlignment(.leading)
                        Image(systemName: "xmark").font(.caption2).foregroundStyle(Color(hex: 0x9CA3AF))
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(Self.pillBg, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .stroke(color == Theme.warn ? Self.warnStroke : Self.pillStroke, lineWidth: 1)
                    )
                }
                .buttonStyle(.plain)
            }
        }
        .frame(maxWidth: 560)
        .animation(.spring(duration: 0.3), value: app.toast)
        .preferredColorScheme(.dark)
    }
}

/// 左上角轻透 3 档 OSD 状态浮窗（0 关 / 1 简 1 行 / 2 详 3 行纵排，约 35% 深色实底，完全穿透触摸）
final class StatsHudView: UIView {
    private let line1 = UILabel()
    private let line2 = UILabel()
    private let line3 = UILabel()
    private let stack = UIStackView()

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        backgroundColor = UIColor(red: 14 / 255, green: 15 / 255, blue: 17 / 255, alpha: 0.35)
        layer.cornerRadius = 8
        layer.borderWidth = 1
        layer.borderColor = UIColor(white: 1, alpha: 0.14).cgColor

        line1.font = .monospacedDigitSystemFont(ofSize: 10, weight: .regular)
        line1.textColor = UIColor(white: 1, alpha: 0.88)
        for l in [line2, line3] {
            l.font = .monospacedDigitSystemFont(ofSize: 9.5, weight: .regular)
            l.textColor = UIColor(white: 1, alpha: 0.72)
        }
        for l in [line1, line2, line3] {
            l.numberOfLines = 1
            l.lineBreakMode = .byTruncatingTail
        }

        stack.axis = .vertical
        stack.alignment = .leading
        stack.spacing = 1.5
        stack.translatesAutoresizingMaskIntoConstraints = false
        stack.addArrangedSubview(line1)
        stack.addArrangedSubview(line2)
        stack.addArrangedSubview(line3)
        addSubview(stack)
        NSLayoutConstraint.activate([
            stack.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 8),
            stack.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -8),
            stack.topAnchor.constraint(equalTo: topAnchor, constant: 4),
            stack.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -4),
        ])
        isHidden = true
    }

    required init?(coder: NSCoder) { fatalError() }

    func update(level: Int, stats: Stats?, encoder: EncoderInfo?, decodeMs: Double, videoSize: CGSize?, allowed: Bool) {
        guard allowed, level > 0 else {
            isHidden = true
            return
        }
        let none = "--"
        let rtt = stats?.rttMs.map { "\(Int($0.rounded()))ms" } ?? none
        let fps = stats.map { String(format: "%.0ffps", $0.fps) } ?? none

        if level == 1 {
            let br: String
            if let k = stats?.kbps, k > 0 {
                br = k >= 1000 ? String(format: "%.1fM", k / 1000) : "\(Int(k.rounded()))k"
            } else {
                br = none
            }
            line1.text = "\(rtt) · \(fps) · \(br)"
            line2.isHidden = true
            line3.isHidden = true
            layer.cornerRadius = 10
        } else {
            let w = Int(videoSize?.width ?? CGFloat(stats?.width ?? 0))
            let h = Int(videoSize?.height ?? CGFloat(stats?.height ?? 0))
            let res = w > 0 && h > 0 ? "\(w)×\(h)" : none
            let br: String
            if let k = stats?.kbps, k > 0 {
                br = k >= 1000 ? String(format: "%.1fMbps", k / 1000) : "\(Int(k.rounded()))kbps"
            } else {
                br = none
            }
            let codec = encoder?.codec.short ?? none
            let path: String
            if let st = stats, st.width > 0 {
                path = L.t(st.direct ? "path_direct" : "path_relayed")
            } else {
                path = none
            }
            let dec = decodeMs > 0 ? String(format: "%.1fms", decodeMs) : none
            let loss = stats.map { String(format: "%.1f%%", $0.stallPct) } ?? none
            // 详（3 行纵排：分辨率·帧率·延迟 / 码率·编码·链路 / 解码·丢包）
            line1.text = "\(res) · \(fps) · \(rtt)"
            line2.text = "\(br) · \(codec) · \(path)"
            line3.text = L.t("osd_decode_stall", dec, loss)
            line2.isHidden = false
            line3.isHidden = false
            layer.cornerRadius = 8
        }
        isHidden = false
        invalidateIntrinsicContentSize()
    }
}

/// 缩放复位胶囊：当 zoom > 1.05 时显示 1.8x 样式胶囊（点击一键复位 1.0x），无操作 3 秒自动隐藏
final class ZoomPillView: UIControl {
    var onReset: () -> Void = {}
    private let icon = UIImageView(image: UIImage(systemName: "arrow.down.right.and.arrow.up.left"))
    private let label = UILabel()
    private var hideWork: DispatchWorkItem?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = UIColor(red: 26 / 255, green: 28 / 255, blue: 31 / 255, alpha: 0.94)
        layer.cornerRadius = 16
        layer.borderWidth = 1
        layer.borderColor = UIColor(red: 59 / 255, green: 130 / 255, blue: 246 / 255, alpha: 1).cgColor

        icon.tintColor = UIColor(red: 59 / 255, green: 130 / 255, blue: 246 / 255, alpha: 1)
        icon.contentMode = .scaleAspectFit
        icon.isUserInteractionEnabled = false

        label.font = .monospacedDigitSystemFont(ofSize: 12, weight: .bold)
        label.textColor = .white
        label.isUserInteractionEnabled = false

        let row = UIStackView(arrangedSubviews: [icon, label])
        row.axis = .horizontal
        row.alignment = .center
        row.spacing = 5
        row.isUserInteractionEnabled = false
        row.translatesAutoresizingMaskIntoConstraints = false
        addSubview(row)
        NSLayoutConstraint.activate([
            icon.widthAnchor.constraint(equalToConstant: 13),
            icon.heightAnchor.constraint(equalToConstant: 13),
            row.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 12),
            row.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -12),
            row.topAnchor.constraint(equalTo: topAnchor, constant: 6),
            row.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -6),
        ])
        addTarget(self, action: #selector(tapped), for: .touchUpInside)
        isHidden = true
        alpha = 0
    }

    required init?(coder: NSCoder) { fatalError() }

    @objc private func tapped() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        hideNow()
        onReset()
    }

    func showZoom(_ zoom: CGFloat) {
        hideWork?.cancel()
        guard zoom > 1.05 else {
            hideNow()
            return
        }
        let txt = String(format: "%.1fx", zoom)
        label.text = txt
        accessibilityLabel = L.t("zoom_reset_hint", txt)
        invalidateIntrinsicContentSize()
        isHidden = false
        UIView.animate(withDuration: 0.14) { self.alpha = 1 }
        let w = DispatchWorkItem { [weak self] in
            guard let self else { return }
            UIView.animate(withDuration: 0.24, animations: { self.alpha = 0 }) { finished in
                if finished && self.alpha <= 0.01 { self.isHidden = true }
            }
        }
        hideWork = w
        DispatchQueue.main.asyncAfter(deadline: .now() + 3.0, execute: w)
    }

    func hideNow() {
        hideWork?.cancel()
        hideWork = nil
        layer.removeAllAnimations()
        alpha = 0
        isHidden = true
    }

    deinit {
        hideWork?.cancel()
    }
}

/// 弱引用代理，防止 CADisplayLink 强引用持有 CursorOverlayView 造成内存泄漏
private final class DisplayLinkProxy: NSObject {
    weak var target: CursorOverlayView?
    init(_ target: CursorOverlayView) { self.target = target }
    @objc func tick(_ link: CADisplayLink) { target?.onTick(link) }
}

/// 指针、22pt 双层反差十字准星环、上下滚动三角箭头（340ms / 35ms淡入 / 70ms淡出）与三色点击波纹叠加层
final class CursorOverlayView: UIView {
    struct RippleItem {
        let point: CGPoint
        let startMs: Double
        let kind: Kind
        enum Kind { case left, right, middle }
    }

    private var cursorImage: CGImage?
    private var cursorHot: CGPoint = .zero
    private var cursorSize: CGSize = CGSize(width: 18, height: 26)
    private var cursorPos: CGPoint = .zero
    private var cursorVisible = false
    private var isDragging = false

    private var lastCursorMoveMs: Double = 0
    private var lastScrollMs: Double = 0
    private var scrollDir: Int = 0 // -1 上（▲高亮），+1 下（▼高亮），0 无
    private var crosshairProgress: CGFloat = 0
    private var scrollProgress: CGFloat = 0
    private var lastTickMs: Double = 0
    private var ripples: [RippleItem] = []

    private var displayLink: CADisplayLink?

    private static let accentBlue = UIColor(red: 59 / 255, green: 130 / 255, blue: 246 / 255, alpha: 1)
    private static let amberRight = UIColor(red: 251 / 255, green: 191 / 255, blue: 36 / 255, alpha: 1)
    private static let emeraldMiddle = UIColor(red: 16 / 255, green: 185 / 255, blue: 129 / 255, alpha: 1)
    private static let rippleDurationMs: Double = 360
    private static let rippleDotDurationMs: Double = 160
    private static let crosshairIdleMs: Double = 900
    private static let scrollIdleMs: Double = 340

    private static let defaultCursor: CGImage = {
        let r = UIGraphicsImageRenderer(size: CGSize(width: 18, height: 26))
        let img = r.image { _ in
            let p = UIBezierPath()
            p.move(to: CGPoint(x: 1, y: 1))
            p.addLine(to: CGPoint(x: 1, y: 21))
            p.addLine(to: CGPoint(x: 6, y: 16.5))
            p.addLine(to: CGPoint(x: 9.5, y: 24.5))
            p.addLine(to: CGPoint(x: 12.5, y: 23))
            p.addLine(to: CGPoint(x: 9, y: 15))
            p.addLine(to: CGPoint(x: 15.5, y: 15))
            p.close()
            UIColor.black.setFill()
            p.fill()
            UIColor.white.setStroke()
            p.lineWidth = 1.4
            p.stroke()
        }
        return img.cgImage!
    }()

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        backgroundColor = .clear
        contentMode = .redraw
    }

    required init?(coder: NSCoder) { fatalError() }

    deinit { stopLink() }

    override func removeFromSuperview() {
        stopLink()
        super.removeFromSuperview()
    }

    func updateCursor(visible: Bool, point: CGPoint, image: CGImage?, size: CGSize, hot: CGPoint, moved: Bool, dragging: Bool) {
        cursorVisible = visible
        cursorPos = point
        cursorImage = image
        cursorSize = image == nil ? CGSize(width: 18, height: 26) : size
        cursorHot = image == nil ? CGPoint(x: 1, y: 1) : hot
        isDragging = dragging
        if moved { lastCursorMoveMs = CACurrentMediaTime() * 1000 }
        setNeedsDisplay()
        if moved || dragging || crosshairProgress > 0.005 { ensureLink() }
    }

    func notifyScroll(dy: Int) {
        guard dy != 0 else { return }
        // 协议约定 dy > 0 向上滚动，dy < 0 向下滚动
        scrollDir = dy > 0 ? -1 : 1
        lastScrollMs = CACurrentMediaTime() * 1000
        ensureLink()
        setNeedsDisplay()
    }

    func addRipple(at point: CGPoint, kind: RippleItem.Kind) {
        ripples.append(RippleItem(point: point, startMs: CACurrentMediaTime() * 1000, kind: kind))
        ensureLink()
        setNeedsDisplay()
    }

    func addRippleAtCursor(kind: RippleItem.Kind) {
        addRipple(at: cursorPos, kind: kind)
    }

    private func ensureLink() {
        guard displayLink == nil, window != nil else { return }
        lastTickMs = 0
        let link = CADisplayLink(target: DisplayLinkProxy(self), selector: #selector(DisplayLinkProxy.tick(_:)))
        link.add(to: .main, forMode: .common)
        displayLink = link
    }

    private func stopLink() {
        displayLink?.invalidate()
        displayLink = nil
        lastTickMs = 0
    }

    fileprivate func onTick(_ link: CADisplayLink) {
        setNeedsDisplay()
    }

    override func draw(_ rect: CGRect) {
        guard let ctx = UIGraphicsGetCurrentContext() else { return }
        let now = CACurrentMediaTime() * 1000
        let dt = lastTickMs == 0 ? 16.0 : min(max(now - lastTickMs, 1.0), 50.0)
        lastTickMs = now
        var needsNext = false

        // 1. 点击扩散波纹（左键白外廓+蓝环+白微点 / 右键琥珀双圈 / 中键翠绿单圈）
        if !ripples.isEmpty {
            ripples.removeAll { rp in
                let k = (now - rp.startMs) / Self.rippleDurationMs
                if k >= 1.0 { return true }
                let inv = 1.0 - k
                let eased = 1.0 - inv * inv * inv
                let fade = CGFloat(1.0 - eased)
                let radius = CGFloat(8.0 + 26.0 * eased)
                let center = rp.point

                switch rp.kind {
                case .left:
                    ctx.setFillColor(Self.accentBlue.withAlphaComponent(fade * 0.20).cgColor)
                    ctx.fillEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))

                    ctx.setStrokeColor(UIColor.white.withAlphaComponent(fade * 0.78).cgColor)
                    ctx.setLineWidth(4.4)
                    ctx.strokeEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))

                    ctx.setStrokeColor(Self.accentBlue.withAlphaComponent(fade * 0.98).cgColor)
                    ctx.setLineWidth(2.4)
                    ctx.strokeEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))

                    let dotK = (now - rp.startMs) / Self.rippleDotDurationMs
                    if dotK < 1.0 {
                        let dotR = CGFloat(3.5 * (1.0 - dotK))
                        ctx.setFillColor(UIColor.white.withAlphaComponent(CGFloat(1.0 - dotK)).cgColor)
                        ctx.fillEllipse(in: CGRect(x: center.x - dotR, y: center.y - dotR, width: dotR * 2, height: dotR * 2))
                    }
                case .right:
                    let innerR = radius * 0.62
                    ctx.setFillColor(Self.amberRight.withAlphaComponent(fade * 0.22).cgColor)
                    ctx.fillEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))

                    ctx.setStrokeColor(UIColor.black.withAlphaComponent(fade * 0.40).cgColor)
                    ctx.setLineWidth(3.8)
                    ctx.strokeEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
                    ctx.setStrokeColor(Self.amberRight.withAlphaComponent(fade * 0.95).cgColor)
                    ctx.setLineWidth(2.4)
                    ctx.strokeEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))

                    ctx.setStrokeColor(UIColor.black.withAlphaComponent(fade * 0.40).cgColor)
                    ctx.setLineWidth(3.2)
                    ctx.strokeEllipse(in: CGRect(x: center.x - innerR, y: center.y - innerR, width: innerR * 2, height: innerR * 2))
                    ctx.setStrokeColor(Self.amberRight.withAlphaComponent(fade * 0.80).cgColor)
                    ctx.setLineWidth(1.8)
                    ctx.strokeEllipse(in: CGRect(x: center.x - innerR, y: center.y - innerR, width: innerR * 2, height: innerR * 2))
                case .middle:
                    ctx.setFillColor(Self.emeraldMiddle.withAlphaComponent(fade * 0.22).cgColor)
                    ctx.fillEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))

                    ctx.setStrokeColor(UIColor.black.withAlphaComponent(fade * 0.40).cgColor)
                    ctx.setLineWidth(3.8)
                    ctx.strokeEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
                    ctx.setStrokeColor(Self.emeraldMiddle.withAlphaComponent(fade * 0.95).cgColor)
                    ctx.setLineWidth(2.4)
                    ctx.strokeEllipse(in: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
                }
                return false
            }
            if !ripples.isEmpty { needsNext = true }
        }

        // 2. 十字准星环（22pt 直径 = 11pt 半径，双层反差描边）+ 滚轮上下三角箭头
        if cursorVisible {
            let isScrolling = lastScrollMs > 0 && (now - lastScrollMs) < Self.scrollIdleMs
            let showCrosshair = isDragging || isScrolling || (lastCursorMoveMs > 0 && (now - lastCursorMoveMs) < Self.crosshairIdleMs)
            let cTarget: CGFloat = showCrosshair ? 1 : 0
            let cTau: Double = cTarget > crosshairProgress ? 35.0 : 70.0
            let cStep = CGFloat(1.0 - exp(-dt / cTau))
            crosshairProgress = min(max(crosshairProgress + (cTarget - crosshairProgress) * cStep, 0), 1)
            if abs(cTarget - crosshairProgress) < 0.005 { crosshairProgress = cTarget }

            let ringScale: CGFloat = 0.86 + 0.14 * crosshairProgress
            let outerR: CGFloat = 11.0 * ringScale
            let innerR: CGFloat = 4.0 * ringScale
            let x = cursorPos.x
            let y = cursorPos.y

            if crosshairProgress > 0.005 {
                let drawCrosshair: (UIColor, CGFloat) -> Void = { color, lw in
                    ctx.setStrokeColor(color.cgColor)
                    ctx.setLineWidth(lw)
                    ctx.setLineCap(.round)
                    ctx.strokeEllipse(in: CGRect(x: x - outerR, y: y - outerR, width: outerR * 2, height: outerR * 2))
                    ctx.beginPath()
                    ctx.move(to: CGPoint(x: x - outerR, y: y)); ctx.addLine(to: CGPoint(x: x - innerR, y: y))
                    ctx.move(to: CGPoint(x: x + innerR, y: y)); ctx.addLine(to: CGPoint(x: x + outerR, y: y))
                    ctx.move(to: CGPoint(x: x, y: y - outerR)); ctx.addLine(to: CGPoint(x: x, y: y - innerR))
                    ctx.move(to: CGPoint(x: x, y: y + innerR)); ctx.addLine(to: CGPoint(x: x, y: y + outerR))
                    ctx.strokePath()
                }
                drawCrosshair(UIColor.black.withAlphaComponent(0.47 * crosshairProgress), 3.2)
                let innerColor = isDragging
                    ? Self.accentBlue.withAlphaComponent(crosshairProgress)
                    : UIColor.white.withAlphaComponent(0.95 * crosshairProgress)
                drawCrosshair(innerColor, 1.6)
            }

            let scrollActive = scrollDir != 0 && isScrolling
            let sTarget: CGFloat = scrollActive ? 1 : 0
            let sTau: Double = sTarget > scrollProgress ? 35.0 : 70.0
            let sStep = CGFloat(1.0 - exp(-dt / sTau))
            scrollProgress = min(max(scrollProgress + (sTarget - scrollProgress) * sStep, 0), 1)
            if abs(sTarget - scrollProgress) < 0.005 {
                scrollProgress = sTarget
                if !scrollActive { scrollDir = 0 }
            }
            if scrollProgress > 0.005 {
                let offset = outerR + 4.0
                let halfW: CGFloat = 4.0
                let triH: CGFloat = 5.0
                let drawTri: (Bool, CGFloat) -> Void = { isUp, activeAlpha in
                    let p = UIBezierPath()
                    if isUp {
                        p.move(to: CGPoint(x: x, y: y - offset - triH))
                        p.addLine(to: CGPoint(x: x - halfW, y: y - offset))
                        p.addLine(to: CGPoint(x: x + halfW, y: y - offset))
                    } else {
                        p.move(to: CGPoint(x: x, y: y + offset + triH))
                        p.addLine(to: CGPoint(x: x - halfW, y: y + offset))
                        p.addLine(to: CGPoint(x: x + halfW, y: y + offset))
                    }
                    p.close()
                    let isActive = isUp ? (self.scrollDir == -1) : (self.scrollDir == 1)
                    UIColor.black.withAlphaComponent(0.47 * self.scrollProgress * activeAlpha).setStroke()
                    p.lineWidth = 1.2
                    p.lineJoinStyle = .round
                    p.stroke()
                    let fill = isActive ? Self.accentBlue : UIColor.white
                    fill.withAlphaComponent(self.scrollProgress * (isActive ? 0.95 : 0.55)).setFill()
                    p.fill()
                }
                drawTri(true, scrollDir == -1 ? 1.0 : 0.6)
                drawTri(false, scrollDir == 1 ? 1.0 : 0.6)
            }

            if showCrosshair || crosshairProgress > 0.005 || scrollActive || scrollProgress > 0.005 {
                needsNext = true
            }

            // 3. 远端光标图像或默认箭头
            let img = cursorImage ?? Self.defaultCursor
            let drawRect = CGRect(x: cursorPos.x - cursorHot.x, y: cursorPos.y - cursorHot.y, width: cursorSize.width, height: cursorSize.height)
            UIImage(cgImage: img).draw(in: drawRect)
        } else {
            crosshairProgress = 0
            scrollProgress = 0
            scrollDir = 0
        }

        if !needsNext { stopLink() }
    }
}

/// 可选底部虚拟鼠标胶囊栏（默认关闭、纯实色、支持拖动定位，完整接入 Gestures.virtualButtonHeld 防误触状态机 #351）
final class VirtualMouseBarView: UIView {
    var onButton: (String, Bool) -> Void = { _, _ in }
    var onWheel: (Int, Int) -> Void = { _, _ in }
    var onHeldChanged: (Bool) -> Void = { _ in }
    var onRipple: (CursorOverlayView.RippleItem.Kind) -> Void = { _ in }

    private let gripView = UIImageView(image: UIImage(systemName: "line.3.horizontal"))
    private let leftBtn = UIButton(type: .custom)
    private let lockBtn = UIButton(type: .custom)
    private let rightBtn = UIButton(type: .custom)
    private let scrollStrip = UILabel()
    private let stack = UIStackView()

    private var leftHeld = false
    private var rightHeld = false
    private var dragLocked = false
    private var wheelAcc: CGFloat = 0
    private var dragStart = CGPoint.zero
    private var scrollStartY: CGFloat = 0
    private var scrollLastY: CGFloat = 0
    private var scrollStartX: CGFloat = 0
    private var scrollMoved = false

    private static let surfaceBg = UIColor(red: 26 / 255, green: 28 / 255, blue: 31 / 255, alpha: 0.96)
    private static let trackBg = UIColor(red: 38 / 255, green: 43 / 255, blue: 51 / 255, alpha: 1)
    private static let border = UIColor(red: 45 / 255, green: 51 / 255, blue: 59 / 255, alpha: 1)
    private static let accent = UIColor(red: 59 / 255, green: 130 / 255, blue: 246 / 255, alpha: 1)
    private static let amber = UIColor(red: 251 / 255, green: 191 / 255, blue: 36 / 255, alpha: 1)
    private static let amberBg = UIColor(red: 58 / 255, green: 45 / 255, blue: 11 / 255, alpha: 1)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = Self.surfaceBg
        layer.cornerRadius = 24
        layer.borderWidth = 1
        layer.borderColor = Self.border.cgColor

        gripView.tintColor = UIColor(white: 1, alpha: 0.55)
        gripView.contentMode = .scaleAspectFit
        gripView.isUserInteractionEnabled = true
        let pan = UIPanGestureRecognizer(target: self, action: #selector(handleGripPan(_:)))
        gripView.addGestureRecognizer(pan)

        setupChip(leftBtn, title: L.t("vmouse_left"), minW: 54)
        leftBtn.addTarget(self, action: #selector(leftDown), for: .touchDown)
        leftBtn.addTarget(self, action: #selector(leftUp), for: [.touchUpInside, .touchUpOutside, .touchCancel])

        setupChip(lockBtn, title: L.t("vmouse_drag_lock"), minW: 58)
        lockBtn.addTarget(self, action: #selector(toggleLock), for: .touchUpInside)

        setupChip(rightBtn, title: L.t("vmouse_right"), minW: 54)
        rightBtn.addTarget(self, action: #selector(rightDown), for: .touchDown)
        rightBtn.addTarget(self, action: #selector(rightUp), for: [.touchUpInside, .touchUpOutside, .touchCancel])

        scrollStrip.text = "↕ " + L.t("vmouse_scroll")
        scrollStrip.font = .systemFont(ofSize: 12, weight: .bold)
        scrollStrip.textColor = .white
        scrollStrip.textAlignment = .center
        scrollStrip.backgroundColor = Self.trackBg
        scrollStrip.layer.cornerRadius = 18
        scrollStrip.layer.borderWidth = 1
        scrollStrip.layer.borderColor = Self.border.cgColor
        scrollStrip.clipsToBounds = true
        scrollStrip.isUserInteractionEnabled = true
        let sp = UILongPressGestureRecognizer(target: self, action: #selector(handleScrollGesture(_:)))
        sp.minimumPressDuration = 0
        scrollStrip.addGestureRecognizer(sp)

        stack.axis = .horizontal
        stack.alignment = .center
        stack.spacing = 5
        stack.translatesAutoresizingMaskIntoConstraints = false
        stack.addArrangedSubview(gripView)
        stack.addArrangedSubview(leftBtn)
        stack.addArrangedSubview(lockBtn)
        stack.addArrangedSubview(rightBtn)
        stack.addArrangedSubview(scrollStrip)
        addSubview(stack)
        NSLayoutConstraint.activate([
            gripView.widthAnchor.constraint(equalToConstant: 24),
            gripView.heightAnchor.constraint(equalToConstant: 34),
            scrollStrip.widthAnchor.constraint(greaterThanOrEqualToConstant: 66),
            scrollStrip.heightAnchor.constraint(equalToConstant: 36),
            stack.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 8),
            stack.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -8),
            stack.topAnchor.constraint(equalTo: topAnchor, constant: 6),
            stack.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -6),
        ])
        refreshStyles()
        isHidden = true
    }

    required init?(coder: NSCoder) { fatalError() }

    private func setupChip(_ btn: UIButton, title: String, minW: CGFloat) {
        btn.setTitle(title, for: .normal)
        btn.titleLabel?.font = .systemFont(ofSize: 12, weight: .bold)
        btn.contentEdgeInsets = UIEdgeInsets(top: 0, left: 10, bottom: 0, right: 10)
        btn.layer.cornerRadius = 18
        btn.layer.borderWidth = 1
        btn.heightAnchor.constraint(equalToConstant: 36).isActive = true
        btn.widthAnchor.constraint(greaterThanOrEqualToConstant: minW).isActive = true
    }

    private func refreshStyles() {
        applyChip(leftBtn, active: leftHeld || dragLocked, amber: false)
        applyChip(lockBtn, active: dragLocked, amber: false)
        applyChip(rightBtn, active: rightHeld, amber: true)
    }

    private func applyChip(_ btn: UIButton, active: Bool, amber: Bool) {
        if active {
            btn.backgroundColor = amber ? Self.amberBg : Self.accent
            btn.layer.borderColor = (amber ? Self.amber : Self.accent).cgColor
            btn.setTitleColor(amber ? Self.amber : .white, for: .normal)
        } else {
            btn.backgroundColor = Self.trackBg
            btn.layer.borderColor = Self.border.cgColor
            btn.setTitleColor(.white, for: .normal)
        }
    }

    private func syncHeld() {
        onHeldChanged(leftHeld || dragLocked || rightHeld)
    }

    @objc private func leftDown() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if dragLocked {
            dragLocked = false
            onButton("left", false)
        } else {
            leftHeld = true
            onButton("left", true)
            onRipple(.left)
        }
        refreshStyles()
        syncHeld()
    }

    @objc private func leftUp() {
        guard leftHeld else { return }
        leftHeld = false
        onButton("left", false)
        refreshStyles()
        syncHeld()
    }

    @objc private func toggleLock() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        dragLocked.toggle()
        if dragLocked {
            onButton("left", true)
            onRipple(.left)
        } else {
            onButton("left", false)
        }
        refreshStyles()
        syncHeld()
    }

    @objc private func rightDown() {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        rightHeld = true
        onButton("right", true)
        onRipple(.right)
        refreshStyles()
        syncHeld()
    }

    @objc private func rightUp() {
        guard rightHeld else { return }
        rightHeld = false
        onButton("right", false)
        refreshStyles()
        syncHeld()
    }

    @objc private func handleScrollGesture(_ g: UILongPressGestureRecognizer) {
        let p = g.location(in: window)
        switch g.state {
        case .began:
            scrollStartX = p.x
            scrollStartY = p.y
            scrollLastY = p.y
            scrollMoved = false
            wheelAcc = 0
            scrollStrip.backgroundColor = Self.accent
            scrollStrip.layer.borderColor = Self.accent.cgColor
        case .changed:
            if !scrollMoved && hypot(p.x - scrollStartX, p.y - scrollStartY) >= 8 {
                scrollMoved = true
            }
            let dy = p.y - scrollLastY
            scrollLastY = p.y
            if scrollMoved {
                wheelAcc += dy * 2.2
                let stepSize = Gestures.wheelStep
                let step = Int(wheelAcc / stepSize) * Int(stepSize)
                if step != 0 {
                    wheelAcc -= CGFloat(step)
                    onWheel(0, step)
                }
            }
        case .ended:
            scrollStrip.backgroundColor = Self.trackBg
            scrollStrip.layer.borderColor = Self.border.cgColor
            wheelAcc = 0
            if !scrollMoved {
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                onRipple(.middle)
                onButton("middle", true)
                onButton("middle", false)
            }
        default:
            scrollStrip.backgroundColor = Self.trackBg
            scrollStrip.layer.borderColor = Self.border.cgColor
            wheelAcc = 0
        }
    }

    @objc private func handleGripPan(_ g: UIPanGestureRecognizer) {
        guard let sv = superview else { return }
        switch g.state {
        case .began:
            dragStart = transform.tx == 0 && transform.ty == 0 ? .zero : CGPoint(x: transform.tx, y: transform.ty)
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        case .changed:
            let t = g.translation(in: sv)
            let maxTx = max(0, (sv.bounds.width - bounds.width) * 0.5 - 8)
            let maxTy = max(0, sv.bounds.height - bounds.height - 80)
            let nx = min(max(dragStart.x + t.x, -maxTx), maxTx)
            let ny = min(max(dragStart.y + t.y, -maxTy), 0)
            transform = CGAffineTransform(translationX: nx, y: ny)
        default: break
        }
    }

    func releaseAll() {
        var changed = false
        if leftHeld { leftHeld = false; onButton("left", false); changed = true }
        if dragLocked { dragLocked = false; onButton("left", false); changed = true }
        if rightHeld { rightHeld = false; onButton("right", false); changed = true }
        if changed {
            refreshStyles()
            syncHeld()
        }
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {}
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {}

    override func removeFromSuperview() {
        releaseAll()
        super.removeFromSuperview()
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
            Image(systemName: icon)
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(.white.opacity(0.85))
                .frame(width: 64, height: 44)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(L.t("action_\(a.rawValue)"))
    }
}

/// 底部键盘面板（对齐 Android NativeKeyboardView.kt）：
/// - IME 模式：横向可滚动基础键 + AppSettings.shortcuts 快捷条，右侧固定「PC 键盘切换」与「收起」双图标钮；
/// - PC 键盘模式：
///   - 可用宽度 >= 680pt 且可用高度 >= 480pt 时自动切换为单页 6 行标准 ANSI/75% 物理键盘（隐藏翻页钮）；
///   - 窄屏保持左右并排跟手滑动双页（ABC/123 ↔ Fn/符号，零淡入淡出）；
///   - 顶栏提供轻透模式切换图标钮（默认 100% 实色，开启后约 80% alpha 纯色，零模糊）；
/// - 全区域完整消费触摸，绝不透传到底层画布。
struct KeyboardBottomPanel: View {
    @Bindable var app: AppModel
    let session: RemoteSession
    @Bindable var ui: SessionUIState
    @Bindable var keyboard: KeyboardState
    let onSelectMode: (KeyboardPanelMode) -> Void
    let onClose: () -> Void
    var onToggleTranslucent: ((Bool) -> Void)? = nil

    var body: some View {
        let size = ui.viewportSize.width > 0 ? ui.viewportSize : UIScreen.main.bounds.size
        let isPcMode = ui.keyboardMode == .pcKeyboard || ui.keyboardMode == .shortcuts
        let translucent = isPcMode && app.settings.keyboardTranslucent
        let contentH = PcKeyboardLayout.panelHeight(
            width: size.width,
            height: size.height,
            landscape: ui.isLandscape,
            hasShortcuts: !app.settings.shortcuts.isEmpty
        )

        VStack(spacing: 0) {
            if ui.keyboardMode == .ime, !keyboard.composing.isEmpty {
                Text(keyboard.composing)
                    .font(.callout.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 6)
                    .background(KeyPalette.surfaceBg.opacity(0.96), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).stroke(KeyPalette.panelBorder, lineWidth: 1))
                    .frame(maxWidth: .infinity, alignment: .center)
                    .padding(.bottom, 6)
                    .allowsHitTesting(false)
            }

            VStack(spacing: 0) {
                Rectangle()
                    .fill(KeyPalette.panelBorder)
                    .frame(height: 1)

                switch ui.keyboardMode {
                case .ime:
                    imeQuickStrip
                    if ui.imeKeyboardHeight <= 2 {
                        Button { onSelectMode(.ime) } label: {
                            Text(L.t("kb_tap_for_ime"))
                                .font(.caption)
                                .foregroundStyle(KeyPalette.muted)
                                .frame(maxWidth: .infinity)
                                .frame(height: 30)
                        }
                        .buttonStyle(.plain)
                    }
                case .pcKeyboard, .shortcuts:
                    PcKeyboardSwipeView(
                        os: session.os,
                        keyboard: keyboard,
                        shortcuts: app.settings.shortcuts,
                        landscape: ui.isLandscape,
                        availableWidth: size.width,
                        availableHeight: size.height,
                        translucent: translucent,
                        onToggleTranslucent: {
                            let next = !app.settings.keyboardTranslucent
                            app.settings.keyboardTranslucent = next
                            onToggleTranslucent?(next)
                        },
                        onSwitchIme: { onSelectMode(.ime) },
                        onClose: onClose,
                    )
                    .frame(height: contentH)
                case .closed:
                    EmptyView()
                }
            }
            .background(isPcMode ? Color.clear : KeyPalette.panelBg)
            .contentShape(Rectangle())
        }
        .preferredColorScheme(.dark)
    }

    private var imeQuickStrip: some View {
        let metaLabel = session.os == .mac ? "⌘" : "Win"
        let shortcuts = app.settings.shortcuts
        return HStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 5) {
                    stripKey("Esc") { keyboard.press("Escape") }
                    stripKey("Tab") { keyboard.press("Tab") }
                    modKey("Ctrl", code: "ControlLeft")
                    modKey("Alt", code: "AltLeft")
                    modKey("Shift", code: "ShiftLeft")
                    modKey(metaLabel, code: "MetaLeft")
                    stripKey("Del") { keyboard.press("Delete") }
                    if !shortcuts.isEmpty {
                        Rectangle()
                            .fill(KeyPalette.panelBorder)
                            .frame(width: 1, height: 20)
                            .padding(.horizontal, 2)
                        ForEach(shortcuts) { item in
                            stripKey(item.label) {
                                if item.keys.count == 1 {
                                    keyboard.press(item.keys[0])
                                } else {
                                    keyboard.chord(item.keys)
                                }
                            }
                        }
                    }
                }
                .padding(.horizontal, 6)
                .padding(.vertical, 6)
            }
            .frame(maxWidth: .infinity)

            Rectangle()
                .fill(KeyPalette.panelBorder)
                .frame(width: 1, height: 20)
                .padding(.horizontal, 5)

            HStack(spacing: 5) {
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    onSelectMode(.pcKeyboard)
                } label: {
                    Image(systemName: "keyboard")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(KeyPalette.blueAccent)
                        .frame(width: 36, height: 34)
                        .background(KeyPalette.blueSoft, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(KeyPalette.blueAccent, lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.t("kb_strip_pc"))

                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    onClose()
                } label: {
                    Image(systemName: "keyboard.chevron.compact.down")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 36, height: 34)
                        .background(KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(KeyPalette.panelBorder, lineWidth: 1))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.t("kb_strip_hide"))
            }
            .padding(.trailing, 6)
            .padding(.vertical, 6)
        }
    }

    private func stripKey(_ label: String, action: @escaping () -> Void) -> some View {
        Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            action()
        } label: {
            Text(label)
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(.white)
                .padding(.horizontal, 10)
                .frame(minWidth: 42, minHeight: 34)
                .background(KeyPalette.keyBg, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(KeyPalette.panelBorder, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func modKey(_ label: String, code: String) -> some View {
        let state = keyboard.state(code)
        let fg: Color = state == .locked ? .white : (state == .once ? KeyPalette.blueAccent : .white)
        let bg: Color = state == .locked ? KeyPalette.blueAccent : (state == .once ? KeyPalette.blueSoft : KeyPalette.keyBg)
        let stroke: Color = state == .off ? KeyPalette.panelBorder : KeyPalette.blueAccent
        return Button {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            keyboard.toggle(code)
        } label: {
            Text(label)
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(fg)
                .padding(.horizontal, 10)
                .frame(minWidth: 42, minHeight: 34)
                .background(bg, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(stroke, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }
}

enum KeyPalette {
    static let panelBg = Color(hex: 0x0E0F11)
    static let surfaceBg = Color(hex: 0x1A1C1F)
    static let panelBorder = Color(hex: 0x2B313B)
    static let keyBg = Color(hex: 0x242830)
    static let keyPressed = Color(hex: 0x3B82F6)
    static let blueAccent = Color(hex: 0x3B82F6)
    static let bluePrimary = Color(hex: 0x2563EB)
    static let blueSoft = Color(hex: 0x3B82F6, alpha: 0.16)
    static let muted = Color(hex: 0x9CA3AF)
    static let dangerRed = Color(hex: 0xEF4444)
}

private struct PcKeyDef: Identifiable {
    let id = UUID()
    let code: String
    let label: String
    var sub: String = ""
    var shiftLabel: String? = nil
    var weight: CGFloat = 1
    var repeatable: Bool = false
}

private struct KeyCapButtonStyle: ButtonStyle {
    var corner: CGFloat = 7
    var translucent: Bool = false
    var active: Bool = false
    var onPress: (Bool) -> Void

    func makeBody(configuration: Configuration) -> some View {
        let fill: Color = (configuration.isPressed || active)
            ? KeyPalette.keyPressed
            : (translucent ? KeyPalette.keyBg.opacity(0.84) : KeyPalette.keyBg)
        let stroke: Color = (configuration.isPressed || active)
            ? KeyPalette.blueAccent
            : KeyPalette.panelBorder
        configuration.label
            .background(
                RoundedRectangle(cornerRadius: corner, style: .continuous)
                    .fill(fill)
            )
            .overlay(
                RoundedRectangle(cornerRadius: corner, style: .continuous)
                    .stroke(stroke, lineWidth: 1)
            )
            .onChange(of: configuration.isPressed) { _, next in
                onPress(next)
            }
    }
}

private struct PcKeyButton: View {
    let def: PcKeyDef
    let shifted: Bool
    let height: CGFloat
    var translucent: Bool = false
    var active: Bool = false
    var fullLayout: Bool = false
    let onFire: () -> Void

    @State private var isPressed = false
    @State private var didRepeat = false

    var body: some View {
        let primary = (shifted && def.shiftLabel != nil) ? (def.shiftLabel ?? def.label) : def.label
        Button {
            if didRepeat {
                didRepeat = false
            } else {
                onFire()
            }
        } label: {
            Group {
                if !def.sub.isEmpty {
                    let secondary = shifted ? def.label : def.sub
                    VStack(spacing: 0) {
                        Text(secondary)
                            .font(.system(size: fullLayout ? 9.5 : 9))
                            .foregroundStyle((isPressed || active) ? .white : KeyPalette.muted)
                            .lineLimit(1)
                        Text(primary)
                            .font(.system(size: fullLayout ? 12 : 11.5, weight: .bold))
                            .foregroundStyle(.white)
                            .lineLimit(1)
                    }
                } else {
                    Text(primary)
                        .font(.system(size: primary.count >= 4 ? (fullLayout ? 11 : 10) : (fullLayout ? 13.5 : 12.5), weight: .bold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                        .minimumScaleFactor(0.72)
                }
            }
            .padding(.horizontal, 2)
            .frame(maxWidth: .infinity)
            .frame(height: height)
            .contentShape(Rectangle())
        }
        .buttonStyle(KeyCapButtonStyle(translucent: translucent, active: active) { next in isPressed = next })
        .task(id: isPressed) {
            guard isPressed else { return }
            didRepeat = false
            guard def.repeatable else { return }
            try? await Task.sleep(for: .milliseconds(380))
            while !Task.isCancelled && isPressed {
                didRepeat = true
                onFire()
                try? await Task.sleep(for: .milliseconds(60))
            }
        }
    }
}

/// 大屏单页 6 行 ANSI/75% 标准物理键盘 + 窄屏左右并排跟手滑动双页 PC 键盘（零淡入淡出，零模糊）
private struct PcKeyboardSwipeView: View {
    let os: OsKind
    @Bindable var keyboard: KeyboardState
    let shortcuts: [ShortcutItem]
    let landscape: Bool
    let availableWidth: CGFloat
    let availableHeight: CGFloat
    let translucent: Bool
    let onToggleTranslucent: () -> Void
    let onSwitchIme: () -> Void
    let onClose: () -> Void

    @State private var comboMode = false
    @State private var comboMods: Set<String> = []
    @State private var page = 0
    @State private var dragTx: CGFloat = 0

    private let modOrder = ["ControlLeft", "ShiftLeft", "AltLeft", "MetaLeft"]

    private var shifted: Bool {
        (comboMode && comboMods.contains("ShiftLeft")) || keyboard.state("ShiftLeft") != .off
    }

    private var isFullLayout: Bool {
        PcKeyboardLayout.usesFullLayout(width: availableWidth, height: availableHeight)
    }

    private func canonicalMod(_ code: String) -> String? {
        switch code {
        case "ControlLeft", "ControlRight": return "ControlLeft"
        case "ShiftLeft", "ShiftRight": return "ShiftLeft"
        case "AltLeft", "AltRight": return "AltLeft"
        case "MetaLeft", "MetaRight": return "MetaLeft"
        default: return nil
        }
    }

    private func isGridModActive(_ code: String) -> Bool {
        guard let mod = canonicalMod(code) else { return false }
        return (comboMode && comboMods.contains(mod)) || keyboard.state(mod) != .off
    }

    var body: some View {
        let full = isFullLayout
        let gap: CGFloat = full ? 4 : (landscape ? 3 : 4)
        let modH: CGFloat = full ? 30 : (landscape ? 28 : 34)
        let compactKeyH: CGFloat = landscape ? 28 : 38
        let metaLabel = os == .mac ? "⌘" : "Win"
        let keyFill = translucent ? KeyPalette.keyBg.opacity(0.84) : KeyPalette.keyBg

        VStack(spacing: gap) {
            // 顶部极简栏：切回 IME /（窄屏）切页按钮 / 轻透切换图标 / 收起
            HStack(spacing: 6) {
                miniHeaderButton(L.t("kb_strip_ime"), keyFill: keyFill, action: onSwitchIme)
                if !full {
                    miniHeaderButton(L.t(page == 0 ? "kb_page_fn_sym" : "kb_page_abc_123"), keyFill: keyFill) {
                        UIImpactFeedbackGenerator(style: .light).impactOccurred()
                        withAnimation(.spring(duration: 0.28, bounce: 0.12)) {
                            page = page == 0 ? 1 : 0
                            dragTx = 0
                        }
                    }
                }
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    onToggleTranslucent()
                } label: {
                    Image(systemName: "circle.lefthalf.filled")
                        .font(.system(size: 13.5, weight: .semibold))
                        .foregroundStyle(translucent ? KeyPalette.blueAccent : KeyPalette.muted)
                        .frame(width: 34, height: 28)
                        .background(
                            translucent ? KeyPalette.blueSoft : keyFill,
                            in: RoundedRectangle(cornerRadius: 7, style: .continuous)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 7, style: .continuous)
                                .stroke(translucent ? KeyPalette.blueAccent : KeyPalette.panelBorder, lineWidth: 1)
                        )
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.t("kb_translucent_toggle"))
                Spacer(minLength: 0)
                miniHeaderButton(L.t("kb_strip_hide"), keyFill: keyFill, action: onClose)
            }
            .padding(.horizontal, 2)

            // 自定义快捷键条（与 IME 横条共用 AppSettings.shortcuts）
            if !shortcuts.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 4) {
                        ForEach(shortcuts) { item in
                            Button {
                                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                if item.keys.count == 1 {
                                    keyboard.press(item.keys[0])
                                } else {
                                    keyboard.chord(item.keys)
                                }
                            } label: {
                                Text(item.label)
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundStyle(.white)
                                    .padding(.horizontal, 9)
                                    .frame(minWidth: 38, minHeight: 26, maxHeight: 26)
                                    .background(keyFill, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                                    .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(KeyPalette.panelBorder, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 2)
                }
                .frame(height: 26)
            }

            // 固定共享修饰键行（翻页不跟随移动）
            HStack(spacing: gap) {
                Button {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    comboMode.toggle()
                    if !comboMode { comboMods.removeAll() }
                } label: {
                    Text(L.t("kb_combo_mode"))
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 8)
                        .frame(height: modH)
                        .background(comboMode ? KeyPalette.blueAccent : keyFill, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                        .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(comboMode ? KeyPalette.blueAccent : KeyPalette.panelBorder, lineWidth: 1))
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
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .frame(height: modH)
                            .background(selected ? KeyPalette.blueAccent : keyFill, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                            .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(selected ? KeyPalette.blueAccent : KeyPalette.panelBorder, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }

            // 键盘主体：大屏单页 6 行 ANSI/75%，窄屏双页水平跟手平移（零 alpha 淡出）
            GeometryReader { geo in
                let w = max(1, geo.size.width)
                if full {
                    let rows = PcKeyboardLayout.fullAnsiRows(os: os)
                    let heights = PcKeyboardLayout.fullRowHeights(availableHeight: availableHeight)
                    keyGrid(rows, width: w, rowHeights: heights, gap: gap, fullLayout: true)
                } else {
                    let baseOffset = page == 0 ? 0 : -w
                    let totalOffset = baseOffset + dragTx
                    HStack(spacing: 0) {
                        keyGrid(PcKeyboardLayout.page1, width: w, rowHeights: Array(repeating: compactKeyH, count: PcKeyboardLayout.page1.count), gap: gap, fullLayout: false)
                        keyGrid(PcKeyboardLayout.page2, width: w, rowHeights: Array(repeating: compactKeyH, count: PcKeyboardLayout.page2.count), gap: gap, fullLayout: false)
                    }
                    .frame(width: w * 2, alignment: .leading)
                    .offset(x: totalOffset)
                    .contentShape(Rectangle())
                    .simultaneousGesture(
                        DragGesture(minimumDistance: 14, coordinateSpace: .local)
                            .onChanged { value in
                                let dx = value.translation.width
                                let dy = value.translation.height
                                guard abs(dx) > abs(dy) * 1.2 || dragTx != 0 else { return }
                                let raw = baseOffset + dx
                                if raw > 0 {
                                    dragTx = (raw * 0.22) - baseOffset
                                } else if raw < -w {
                                    dragTx = (-w + (raw + w) * 0.22) - baseOffset
                                } else {
                                    dragTx = dx
                                }
                            }
                            .onEnded { value in
                                let dx = value.translation.width
                                let predicted = value.predictedEndTranslation.width
                                let threshold = w * 0.25
                                var nextPage = page
                                if page == 0 && (dx <= -threshold || predicted <= -w * 0.45) {
                                    nextPage = 1
                                } else if page == 1 && (dx >= threshold || predicted >= w * 0.45) {
                                    nextPage = 0
                                }
                                if nextPage != page {
                                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                                }
                                withAnimation(.spring(duration: 0.28, bounce: 0.1)) {
                                    page = nextPage
                                    dragTx = 0
                                }
                            }
                    )
                }
            }
            .clipped()
        }
        .padding(.horizontal, 6)
        .padding(.vertical, full ? 6 : (landscape ? 4 : 6))
        .background(Color.clear)
        .contentShape(Rectangle())
    }

    private func miniHeaderButton(_ label: String, keyFill: Color, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 11.5, weight: .bold))
                .foregroundStyle(KeyPalette.muted)
                .padding(.horizontal, 10)
                .frame(height: 28)
                .background(keyFill, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 7, style: .continuous).stroke(KeyPalette.panelBorder, lineWidth: 1))
        }
        .buttonStyle(.plain)
    }

    private func keyGrid(_ rows: [[PcKeyDef]], width: CGFloat, rowHeights: [CGFloat], gap: CGFloat, fullLayout: Bool) -> some View {
        return VStack(spacing: gap) {
            ForEach(Array(rows.enumerated()), id: \.offset) { rIdx, row in
                let rowH = rowHeights.indices.contains(rIdx) ? rowHeights[rIdx] : (rowHeights.last ?? 38)
                let totalWeight = row.reduce(CGFloat(0)) { $0 + $1.weight }
                let usableW = max(1, width - gap * CGFloat(max(0, row.count - 1)))
                HStack(spacing: gap) {
                    ForEach(row) { key in
                        let kw = usableW * (key.weight / max(totalWeight, 1))
                        if key.code.isEmpty {
                            Color.clear.frame(width: kw, height: rowH)
                        } else {
                            PcKeyButton(
                                def: key,
                                shifted: shifted,
                                height: rowH,
                                translucent: translucent,
                                active: isGridModActive(key.code),
                                fullLayout: fullLayout
                            ) {
                                sendKey(key.code)
                            }
                            .frame(width: kw, height: rowH)
                        }
                    }
                }
            }
        }
        .frame(width: width)
        .contentShape(Rectangle())
    }

    private func sendKey(_ code: String) {
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        if let mod = canonicalMod(code), comboMode {
            if comboMods.contains(mod) { comboMods.remove(mod) } else { comboMods.insert(mod) }
            return
        }
        if comboMode, !comboMods.isEmpty {
            let mods = modOrder.filter { comboMods.contains($0) }
            keyboard.chord(mods + [code])
            comboMods.removeAll()
        } else {
            keyboard.press(code)
        }
    }
}

/// 独立的「按键编辑」录制覆盖页（统一读写 AppSettings.shortcuts）
struct ShortcutRecorderView: View {
    let os: OsKind
    var existing: ShortcutItem? = nil
    let onCancel: () -> Void
    let onSave: (ShortcutItem) -> Void

    @State private var recorded: [String] = []
    @State private var customName = ""

    init(os: OsKind, existing: ShortcutItem? = nil, onCancel: @escaping () -> Void, onSave: @escaping (ShortcutItem) -> Void) {
        self.os = os
        self.existing = existing
        self.onCancel = onCancel
        self.onSave = onSave
        _recorded = State(initialValue: existing?.keys ?? [])
        _customName = State(initialValue: existing?.label ?? "")
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Button(action: onCancel) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 34, height: 34)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.t("back"))
                Text(L.t(existing == nil ? "shortcuts_new_title" : "shortcuts_edit_title"))
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                Spacer()
                Button(L.t("cancel"), action: onCancel)
                    .font(.system(size: 14))
                    .foregroundStyle(KeyPalette.muted)
                Button {
                    let trimmed = customName.trimmingCharacters(in: .whitespacesAndNewlines)
                    let label = trimmed.isEmpty ? PcKeyboardLayout.compactLabel(recorded, os: os) : String(trimmed.prefix(24))
                    onSave(ShortcutItem(
                        id: existing?.id ?? "custom_\(UUID().uuidString)",
                        label: label,
                        keys: recorded,
                        subtitle: existing?.label == label ? (existing?.subtitle ?? "") : "",
                    ))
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
                        TextField(L.t("shortcuts_name_optional_hint"), text: $customName)
                            .font(.system(size: 13))
                            .foregroundStyle(.white)
                            .onChange(of: customName) { _, next in
                                if next.count > 24 { customName = String(next.prefix(24)) }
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
        .background(Color(hex: 0x0E0F11).ignoresSafeArea())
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

enum PcKeyboardLayout {
    static let fullMinWidth: CGFloat = 680
    static let fullMinHeight: CGFloat = 480

    static func usesFullLayout(width: CGFloat, height: CGFloat) -> Bool {
        width >= fullMinWidth && height >= fullMinHeight
    }

    static func fullRowHeights(availableHeight: CGFloat) -> [CGFloat] {
        let fnH: CGFloat = availableHeight >= 600 ? 38 : 36
        let mainH: CGFloat
        if availableHeight >= 760 {
            mainH = 48
        } else if availableHeight >= 620 {
            mainH = 44
        } else {
            mainH = 40
        }
        return [fnH, mainH, mainH, mainH, mainH, mainH]
    }

    static func panelHeight(width: CGFloat, height: CGFloat, landscape: Bool, hasShortcuts: Bool) -> CGFloat {
        let shortcutH: CGFloat = hasShortcuts ? 30 : 0
        if usesFullLayout(width: width, height: height) {
            let rowHeights = fullRowHeights(availableHeight: height)
            let gap: CGFloat = 4
            let headerH: CGFloat = 28
            let modH: CGFloat = 30
            let rowsTotal = rowHeights.reduce(0, +) + gap * CGFloat(max(0, rowHeights.count - 1))
            let chrome = headerH + shortcutH + modH + gap * (hasShortcuts ? 3 : 2) + 12
            return rowsTotal + chrome
        }
        return (landscape ? 176 : 244) + shortcutH
    }

    fileprivate static func fullAnsiRows(os: OsKind) -> [[PcKeyDef]] {
        let metaLabel = os == .mac ? "⌘" : "Win"
        return [
            // Row 1: Esc, F1-F12, Del
            [PcKeyDef(code: "Escape", label: "Esc", weight: 1.1)]
                + (1...12).map { PcKeyDef(code: "F\($0)", label: "F\($0)", weight: 1.0) }
                + [PcKeyDef(code: "Delete", label: "Del", weight: 1.1)],
            // Row 2: `~, 1-0, -=, Backspace (1.6x)
            [
                PcKeyDef(code: "Backquote", label: "`", sub: "~", shiftLabel: "~"),
                PcKeyDef(code: "Digit1", label: "1", sub: "!", shiftLabel: "!"),
                PcKeyDef(code: "Digit2", label: "2", sub: "@", shiftLabel: "@"),
                PcKeyDef(code: "Digit3", label: "3", sub: "#", shiftLabel: "#"),
                PcKeyDef(code: "Digit4", label: "4", sub: "$", shiftLabel: "$"),
                PcKeyDef(code: "Digit5", label: "5", sub: "%", shiftLabel: "%"),
                PcKeyDef(code: "Digit6", label: "6", sub: "^", shiftLabel: "^"),
                PcKeyDef(code: "Digit7", label: "7", sub: "&", shiftLabel: "&"),
                PcKeyDef(code: "Digit8", label: "8", sub: "*", shiftLabel: "*"),
                PcKeyDef(code: "Digit9", label: "9", sub: "(", shiftLabel: "("),
                PcKeyDef(code: "Digit0", label: "0", sub: ")", shiftLabel: ")"),
                PcKeyDef(code: "Minus", label: "-", sub: "_", shiftLabel: "_"),
                PcKeyDef(code: "Equal", label: "=", sub: "+", shiftLabel: "+"),
                PcKeyDef(code: "Backspace", label: "⌫", weight: 1.6, repeatable: true),
            ],
            // Row 3: Tab (1.4x), Q-P, [, ], \ (1.2x)
            [PcKeyDef(code: "Tab", label: "Tab", weight: 1.4)]
                + ["Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"].map { PcKeyDef(code: "Key\($0)", label: $0.lowercased(), shiftLabel: $0) }
                + [
                    PcKeyDef(code: "BracketLeft", label: "[", sub: "{", shiftLabel: "{"),
                    PcKeyDef(code: "BracketRight", label: "]", sub: "}", shiftLabel: "}"),
                    PcKeyDef(code: "Backslash", label: "\\", sub: "|", shiftLabel: "|", weight: 1.2),
                ],
            // Row 4: Caps (1.6x), A-L, ;, ', Enter (1.8x)
            [PcKeyDef(code: "CapsLock", label: "Caps", weight: 1.6)]
                + ["A", "S", "D", "F", "G", "H", "J", "K", "L"].map { PcKeyDef(code: "Key\($0)", label: $0.lowercased(), shiftLabel: $0) }
                + [
                    PcKeyDef(code: "Semicolon", label: ";", sub: ":", shiftLabel: ":"),
                    PcKeyDef(code: "Quote", label: "'", sub: "\"", shiftLabel: "\""),
                    PcKeyDef(code: "Enter", label: "↵", weight: 1.8),
                ],
            // Row 5: Shift (2.0x), Z-M, ,, ., /, Shift (1.4x), ↑
            [PcKeyDef(code: "ShiftLeft", label: "Shift", weight: 2.0)]
                + ["Z", "X", "C", "V", "B", "N", "M"].map { PcKeyDef(code: "Key\($0)", label: $0.lowercased(), shiftLabel: $0) }
                + [
                    PcKeyDef(code: "Comma", label: ",", sub: "<", shiftLabel: "<"),
                    PcKeyDef(code: "Period", label: ".", sub: ">", shiftLabel: ">"),
                    PcKeyDef(code: "Slash", label: "/", sub: "?", shiftLabel: "?"),
                    PcKeyDef(code: "ShiftRight", label: "Shift", weight: 1.4),
                    PcKeyDef(code: "ArrowUp", label: "↑", repeatable: true),
                ],
            // Row 6: Ctrl, Win/⌘, Alt, Space, Alt, Ctrl, ←, ↓, →
            [
                PcKeyDef(code: "ControlLeft", label: "Ctrl", weight: 1.2),
                PcKeyDef(code: "MetaLeft", label: metaLabel, weight: 1.1),
                PcKeyDef(code: "AltLeft", label: "Alt", weight: 1.1),
                PcKeyDef(code: "Space", label: "Space", weight: 5.4),
                PcKeyDef(code: "AltRight", label: "Alt", weight: 1.1),
                PcKeyDef(code: "ControlRight", label: "Ctrl", weight: 1.2),
                PcKeyDef(code: "ArrowLeft", label: "←", repeatable: true),
                PcKeyDef(code: "ArrowDown", label: "↓", repeatable: true),
                PcKeyDef(code: "ArrowRight", label: "→", repeatable: true),
            ],
        ]
    }

    fileprivate static let page1: [[PcKeyDef]] = [
        [
            PcKeyDef(code: "Digit1", label: "1", shiftLabel: "!"),
            PcKeyDef(code: "Digit2", label: "2", shiftLabel: "@"),
            PcKeyDef(code: "Digit3", label: "3", shiftLabel: "#"),
            PcKeyDef(code: "Digit4", label: "4", shiftLabel: "$"),
            PcKeyDef(code: "Digit5", label: "5", shiftLabel: "%"),
            PcKeyDef(code: "Digit6", label: "6", shiftLabel: "^"),
            PcKeyDef(code: "Digit7", label: "7", shiftLabel: "&"),
            PcKeyDef(code: "Digit8", label: "8", shiftLabel: "*"),
            PcKeyDef(code: "Digit9", label: "9", shiftLabel: "("),
            PcKeyDef(code: "Digit0", label: "0", shiftLabel: ")"),
        ],
        ["Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"].map { PcKeyDef(code: "Key\($0)", label: $0.lowercased(), shiftLabel: $0) },
        ["A", "S", "D", "F", "G", "H", "J", "K", "L"].map { PcKeyDef(code: "Key\($0)", label: $0.lowercased(), shiftLabel: $0) }
            + [PcKeyDef(code: "Backspace", label: "⌫", weight: 1.35, repeatable: true)],
        ["Z", "X", "C", "V", "B", "N", "M"].map { PcKeyDef(code: "Key\($0)", label: $0.lowercased(), shiftLabel: $0) }
            + [PcKeyDef(code: "Space", label: "Space", weight: 2.0), PcKeyDef(code: "Enter", label: "Enter", weight: 1.45)],
    ]

    fileprivate static let page2: [[PcKeyDef]] = [
        [
            PcKeyDef(code: "Minus", label: "-", sub: "_", shiftLabel: "_"),
            PcKeyDef(code: "Equal", label: "=", sub: "+", shiftLabel: "+"),
            PcKeyDef(code: "BracketLeft", label: "[", sub: "{", shiftLabel: "{"),
            PcKeyDef(code: "BracketRight", label: "]", sub: "}", shiftLabel: "}"),
            PcKeyDef(code: "Backslash", label: "\\", sub: "|", shiftLabel: "|"),
            PcKeyDef(code: "Semicolon", label: ";", sub: ":", shiftLabel: ":"),
            PcKeyDef(code: "Quote", label: "'", sub: "\"", shiftLabel: "\""),
            PcKeyDef(code: "Comma", label: ",", sub: "<", shiftLabel: "<"),
            PcKeyDef(code: "Period", label: ".", sub: ">", shiftLabel: ">"),
            PcKeyDef(code: "Slash", label: "/", sub: "?", shiftLabel: "?"),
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
            PcKeyDef(code: "Backquote", label: "`", sub: "~", shiftLabel: "~"),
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

    fileprivate static let recorderMain: [[PcKeyDef]] = [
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

    fileprivate static let recorderNumpad: [[PcKeyDef]] = [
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
                    ("hand.point.up.braille", "g_long_press", "g_long_press_drag"),
                    ("hand.tap.fill", "g_two_tap", "g_right_click"),
                    ("hand.draw.fill", "g_two_long_press", "g_middle_click_drag"),
                    ("arrow.up.and.down", "g_two_slide", "g_scroll"),
                    ("arrow.up.left.and.arrow.down.right", "g_pinch", "g_zoom"), ("keyboard", "g_three_tap", "g_keyboard"),
                    ("computermouse", "g_mouse", "g_mouse_desc")]
        case .touch:
            return [("hand.tap", "g_tap", "g_click_there"),
                    ("hand.draw", "g_slide", "g_drag"),
                    ("hand.tap.fill", "g_two_tap", "g_right_click"),
                    ("hand.draw.fill", "g_two_long_press", "g_middle_click_drag"),
                    ("arrow.up.and.down", "g_two_slide", "g_scroll"),
                    ("arrow.up.left.and.arrow.down.right", "g_pinch", "g_zoom_pan"),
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
                            Image(systemName: icon).font(.title3).foregroundStyle(Color(hex: 0x3B82F6)).frame(width: 34)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(L.t(g)).font(.headline)
                                Text(L.t(what)).font(.subheadline).foregroundStyle(Color(hex: 0x9CA3AF))
                            }
                        }
                        .padding(.vertical, 4)
                    }
                } footer: {
                    Text(L.t("tips_edge_handle"))
                }
            }
            .scrollContentBackground(.hidden)
            .background(Color(hex: 0x0E0F11))
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(L.t("done")) { dismiss() } } }
        }
        .preferredColorScheme(.dark)
    }
}
