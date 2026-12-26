import AVFoundation
import GameController
import Observation
import SwiftUI
import UIKit

/// 画面：AVSampleBufferDisplayLayer，大小就是画面显示的区域（放大、移动时改它的 frame）
final class VideoView: UIView {
    override class var layerClass: AnyClass { AVSampleBufferDisplayLayer.self }
    var displayLayer: AVSampleBufferDisplayLayer { layer as! AVSampleBufferDisplayLayer }

    override init(frame: CGRect) {
        super.init(frame: frame)
        displayLayer.videoGravity = .resize
        isUserInteractionEnabled = false
        backgroundColor = .black
    }

    required init?(coder: NSCoder) { fatalError() }
}

/// 接收触摸的画布：把手指交给控制器
final class SessionCanvas: UIView {
    weak var controller: SessionController?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isMultipleTouchEnabled = true
        backgroundColor = .black
    }

    required init?(coder: NSCoder) { fatalError() }

    override func touchesBegan(_ t: Set<UITouch>, with e: UIEvent?) { controller?.touches(t, e, .began) }
    override func touchesMoved(_ t: Set<UITouch>, with e: UIEvent?) { controller?.touches(t, e, .moved) }
    override func touchesEnded(_ t: Set<UITouch>, with e: UIEvent?) { controller?.touches(t, e, .ended) }
    override func touchesCancelled(_ t: Set<UITouch>, with e: UIEvent?) { controller?.touches(t, e, .cancelled) }
}

/// 软键盘的输入框（看不见）：输入法组字时等它组完再发；删除键在框是空的时候也收得到
final class KeyField: UITextField, UITextFieldDelegate {
    var onText: (String) -> Void = { _ in }
    var onBackspace: () -> Void = {}
    var onEnter: () -> Void = {}
    var onComposing: (String) -> Void = { _ in }
    var onPresses: (Set<UIPress>, Bool) -> Bool = { _, _ in false }

    override init(frame: CGRect) {
        super.init(frame: frame)
        autocorrectionType = .no
        autocapitalizationType = .none
        spellCheckingType = .no
        smartQuotesType = .no
        smartDashesType = .no
        smartInsertDeleteType = .no
        keyboardType = .default
        returnKeyType = .default
        keyboardAppearance = .dark
        textColor = .clear
        tintColor = .clear
        delegate = self
        addTarget(self, action: #selector(changed), for: .editingChanged)
    }

    required init?(coder: NSCoder) { fatalError() }

    @objc private func changed() {
        if markedTextRange != nil {
            onComposing(text ?? "")
            return
        }
        onComposing("")
        if let t = text, !t.isEmpty {
            onText(t)
            text = ""
        }
    }

    override func deleteBackward() {
        if (text ?? "").isEmpty { onBackspace() } else { super.deleteBackward() }
    }

    func textFieldShouldReturn(_ textField: UITextField) -> Bool {
        if markedTextRange == nil { onEnter() }
        return false
    }

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        if !onPresses(presses, true) { super.pressesBegan(presses, with: event) }
    }

    override func pressesEnded(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        if !onPresses(presses, false) { super.pressesEnded(presses, with: event) }
    }

    override func pressesCancelled(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        if !onPresses(presses, false) { super.pressesCancelled(presses, with: event) }
    }
}

/// 软键盘上面那一排特殊键的状态：修饰键是“粘滞”的——点一下只对下一个键有效，再点一下锁定，再点取消
@Observable
final class KeyboardState {
    enum Sticky { case off, once, locked }
    static let mods = ["ControlLeft", "AltLeft", "ShiftLeft", "MetaLeft"]
    var mods: [String: Sticky] = [:]
    var composing = ""
    @ObservationIgnored var send: ([JSON]) -> Void = { _ in }

    func state(_ m: String) -> Sticky { mods[m] ?? .off }

    func toggle(_ m: String) {
        switch state(m) {
        case .off: mods[m] = .once
        case .once: mods[m] = .locked
        case .locked: mods[m] = .off
        }
    }

    func resetTransient() {
        for m in Self.mods where state(m) == .once { mods[m] = .off }
        composing = ""
    }

    private var active: [String] { Self.mods.filter { state($0) != .off } }

    private func consumeOnce() {
        for m in Self.mods where state(m) == .once { mods[m] = .off }
    }

    /// 按一个键（带上按着的修饰键）
    func press(_ code: String, shift: Bool = false) {
        var chord = active
        if shift && !chord.contains("ShiftLeft") { chord.append("ShiftLeft") }
        send(Input.chord(chord + [code]))
        consumeOnce()
    }

    func chord(_ codes: [String]) { send(Input.chord(codes)) }

    /// 软键盘打的字：没有修饰键时按文字发（输入法打的中文也行），有修饰键时按键发（Ctrl + C 这样的）
    func text(_ s: String) {
        let mods = active
        if mods.isEmpty || (mods == ["ShiftLeft"] && s.count > 1) {
            send([Input.text(s)])
            consumeOnce()
            return
        }
        for ch in s {
            if let (code, shift) = KeyMap.forChar(ch) { press(code, shift: shift) } else { send([Input.text(String(ch))]) }
        }
    }
}

/// 贴边极简细线把手（视觉 6×54pt，触控热区 24×72pt）+ 可自定义 145° 三扇区实色扇形选择盘（零模糊）
final class EdgeRadialMenuView: UIView {
    var onOpenDrawer: () -> Void = {}
    var onAction: (RadialAction) -> Void = { _ in }
    var onPositionChanged: (_ rightEdge: Bool, _ yFraction: Double) -> Void = { _, _ in }
    var isActionEnabled: (RadialAction) -> Bool = { _ in true }
    var onUnavailableAction: (RadialAction) -> Void = { _ in }
    var onTipDismissed: () -> Void = {}

    private enum GestureState { case idle, pending, radial, reposition }
    private var state: GestureState = .idle
    private var rightEdge = true
    private var yFraction: CGFloat = 0.5
    private var actions: [RadialAction] = [.disconnect, .keyboard, .privacy]
    private var safeInsets: UIEdgeInsets = .zero
    private var bottomExtraInset: CGFloat = 0
    private var handleVisible = true

    private var downPoint = CGPoint.zero
    private var origin = CGPoint.zero
    private var selectedSector = -1 // 0 上, 1 中, 2 下, -1 取消
    private var lastTouchInArc = false
    private var longPressWork: DispatchWorkItem?
    private var tipHideWork: DispatchWorkItem?
    private var tipVisible = false

    private let handleView = UIView()
    private var handleFrame = CGRect.zero
    private var hitFrame = CGRect.zero

    // 扇形盘层
    private let scrimLayer = CALayer()
    private let sectorLayers: [CAShapeLayer] = (0..<3).map { _ in CAShapeLayer() }
    private let sectorIcons: [UIImageView] = (0..<3).map { _ in UIImageView() }
    private let sectorLabels: [UILabel] = (0..<3).map { _ in UILabel() }
    private let cancelCircle = UIView()
    private let cancelIcon = UIImageView(image: UIImage(systemName: "xmark"))
    private let cancelHint = UILabel()

    // 首次引导气泡
    private let tipBubble = UIView()
    private let tipLabel = UILabel()
    private let tipArrow = CAShapeLayer()

    private static let handleW: CGFloat = 6
    private static let handleH: CGFloat = 54
    private static let edgeGap: CGFloat = 4
    private static let hitW: CGFloat = 24
    private static let hitH: CGFloat = 72
    private static let inwardThreshold: CGFloat = 12
    private static let cancelRadius: CGFloat = 24
    private static let innerR: CGFloat = 38
    private static let outerR: CGFloat = 114
    private static let totalArcDeg: CGFloat = 145
    private static let sectorSpanDeg: CGFloat = 145.0 / 3.0
    private static let minY: CGFloat = 0.15
    private static let maxY: CGFloat = 0.85

    private static let surfaceBg = UIColor(red: 26 / 255, green: 28 / 255, blue: 31 / 255, alpha: 0.96)
    private static let raisedBg = UIColor(red: 36 / 255, green: 40 / 255, blue: 48 / 255, alpha: 0.96)
    private static let bgDark = UIColor(red: 14 / 255, green: 15 / 255, blue: 17 / 255, alpha: 0.92)
    private static let border = UIColor(red: 45 / 255, green: 51 / 255, blue: 59 / 255, alpha: 1)
    private static let accent = UIColor(red: 59 / 255, green: 130 / 255, blue: 246 / 255, alpha: 1)
    private static let danger = UIColor(red: 239 / 255, green: 68 / 255, blue: 68 / 255, alpha: 1)
    private static let muted = UIColor(red: 156 / 255, green: 163 / 255, blue: 175 / 255, alpha: 1)

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        isMultipleTouchEnabled = false

        scrimLayer.backgroundColor = UIColor.black.withAlphaComponent(0.45).cgColor
        scrimLayer.opacity = 0
        layer.addSublayer(scrimLayer)

        for i in 0..<3 {
            let sl = sectorLayers[i]
            sl.lineWidth = 1.2
            sl.opacity = 0
            layer.addSublayer(sl)

            let iv = sectorIcons[i]
            iv.contentMode = .scaleAspectFit
            iv.isUserInteractionEnabled = false
            iv.alpha = 0
            addSubview(iv)

            let lb = sectorLabels[i]
            lb.font = .systemFont(ofSize: 11.5, weight: .bold)
            lb.textAlignment = .center
            lb.isUserInteractionEnabled = false
            lb.alpha = 0
            addSubview(lb)
        }

        cancelCircle.backgroundColor = Self.bgDark
        cancelCircle.layer.cornerRadius = Self.cancelRadius
        cancelCircle.layer.borderWidth = 1.2
        cancelCircle.layer.borderColor = Self.border.cgColor
        cancelCircle.isUserInteractionEnabled = false
        cancelCircle.alpha = 0
        cancelIcon.tintColor = Self.muted
        cancelIcon.contentMode = .scaleAspectFit
        cancelCircle.addSubview(cancelIcon)
        addSubview(cancelCircle)

        cancelHint.text = L.t("radial_cancel_hint")
        cancelHint.font = .systemFont(ofSize: 11.5, weight: .bold)
        cancelHint.textColor = Self.muted
        cancelHint.textAlignment = .center
        cancelHint.isUserInteractionEnabled = false
        cancelHint.alpha = 0
        addSubview(cancelHint)

        // 细线把手（6×54pt 圆角实色条 + 细描边）
        handleView.backgroundColor = UIColor(white: 0.93, alpha: 0.85)
        handleView.layer.cornerRadius = Self.handleW * 0.5
        handleView.layer.borderWidth = 1
        handleView.layer.borderColor = UIColor(white: 0.05, alpha: 0.6).cgColor
        handleView.isUserInteractionEnabled = false
        addSubview(handleView)

        // 一次性引导气泡
        tipBubble.backgroundColor = Self.surfaceBg
        tipBubble.layer.cornerRadius = 10
        tipBubble.layer.borderWidth = 1.2
        tipBubble.layer.borderColor = Self.accent.cgColor
        tipBubble.isUserInteractionEnabled = false
        tipBubble.alpha = 0
        tipLabel.text = L.t("edge_handle_tip_bubble")
        tipLabel.font = .systemFont(ofSize: 11.5, weight: .bold)
        tipLabel.textColor = .white
        tipLabel.translatesAutoresizingMaskIntoConstraints = false
        tipBubble.addSubview(tipLabel)
        NSLayoutConstraint.activate([
            tipLabel.leadingAnchor.constraint(equalTo: tipBubble.leadingAnchor, constant: 11),
            tipLabel.trailingAnchor.constraint(equalTo: tipBubble.trailingAnchor, constant: -11),
            tipLabel.topAnchor.constraint(equalTo: tipBubble.topAnchor, constant: 7),
            tipLabel.bottomAnchor.constraint(equalTo: tipBubble.bottomAnchor, constant: -7),
        ])
        tipArrow.fillColor = Self.accent.cgColor
        tipArrow.opacity = 0
        layer.addSublayer(tipArrow)
        addSubview(tipBubble)

        accessibilityLabel = L.t("drawer_help_edge_title")
    }

    required init?(coder: NSCoder) { fatalError() }

    func configure(rightEdge: Bool, yFraction: Double, actions: [RadialAction]) {
        let clampedY = CGFloat(min(max(yFraction, Double(Self.minY)), Double(Self.maxY)))
        if state != .reposition {
            self.rightEdge = rightEdge
            self.yFraction = clampedY
        }
        self.actions = actions.count == 3 ? actions : [.disconnect, .keyboard, .privacy]
        updateGeometry()
    }

    func setSafeArea(_ insets: UIEdgeInsets, bottomExtra: CGFloat = 0) {
        safeInsets = insets
        bottomExtraInset = bottomExtra
        updateGeometry()
    }

    func setHandleVisible(_ visible: Bool) {
        guard handleVisible != visible else { return }
        handleVisible = visible
        handleView.isHidden = !visible
        if !visible {
            cancelActive()
            dismissTip()
        }
    }

    func showTip() {
        guard !tipVisible, handleVisible else { return }
        tipVisible = true
        updateGeometry()
        UIView.animate(withDuration: 0.25) {
            self.tipBubble.alpha = 1
        }
        tipArrow.opacity = 1
        tipHideWork?.cancel()
        let w = DispatchWorkItem { [weak self] in self?.dismissTip() }
        tipHideWork = w
        DispatchQueue.main.asyncAfter(deadline: .now() + 4.0, execute: w)
    }

    func dismissTip() {
        tipHideWork?.cancel()
        tipHideWork = nil
        guard tipVisible else { return }
        tipVisible = false
        UIView.animate(withDuration: 0.2) {
            self.tipBubble.alpha = 0
        }
        tipArrow.opacity = 0
        onTipDismissed()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        scrimLayer.frame = bounds
        updateGeometry()
    }

    private func updateGeometry() {
        guard bounds.width > 0, bounds.height > 0 else { return }
        let topBound = safeInsets.top + 16
        let bottomBound = max(topBound + Self.hitH, bounds.height - safeInsets.bottom - bottomExtraInset - 16)
        let cy = topBound + (bottomBound - topBound) * min(max(yFraction, Self.minY), Self.maxY)

        let hLeft: CGFloat
        let hitLeft: CGFloat
        if rightEdge {
            let edgeRight = bounds.width - safeInsets.right
            hLeft = edgeRight - Self.edgeGap - Self.handleW
            hitLeft = edgeRight - Self.hitW
        } else {
            let edgeLeft = safeInsets.left
            hLeft = edgeLeft + Self.edgeGap
            hitLeft = edgeLeft
        }
        handleFrame = CGRect(x: hLeft, y: cy - Self.handleH * 0.5, width: Self.handleW, height: Self.handleH)
        hitFrame = CGRect(x: hitLeft, y: cy - Self.hitH * 0.5, width: Self.hitW, height: Self.hitH)
        handleView.frame = handleFrame

        // 引导气泡定位
        let size = tipBubble.systemLayoutSizeFitting(UIView.layoutFittingCompressedSize)
        let arrowLen: CGFloat = 6
        let arrowHalf: CGFloat = 5
        let gap: CGFloat = 8
        let tipCy = min(max(cy, safeInsets.top + size.height * 0.5 + 8), max(safeInsets.top + size.height * 0.5 + 8, bounds.height - safeInsets.bottom - bottomExtraInset - size.height * 0.5 - 8))
        let bubbleX: CGFloat
        let arrowPath = UIBezierPath()
        if rightEdge {
            bubbleX = max(safeInsets.left + 8, handleFrame.minX - gap - arrowLen - size.width)
            let rightEdgeX = bubbleX + size.width
            arrowPath.move(to: CGPoint(x: rightEdgeX, y: tipCy - arrowHalf))
            arrowPath.addLine(to: CGPoint(x: rightEdgeX + arrowLen, y: tipCy))
            arrowPath.addLine(to: CGPoint(x: rightEdgeX, y: tipCy + arrowHalf))
        } else {
            bubbleX = min(bounds.width - safeInsets.right - 8 - size.width, handleFrame.maxX + gap + arrowLen)
            arrowPath.move(to: CGPoint(x: bubbleX, y: tipCy - arrowHalf))
            arrowPath.addLine(to: CGPoint(x: bubbleX - arrowLen, y: tipCy))
            arrowPath.addLine(to: CGPoint(x: bubbleX, y: tipCy + arrowHalf))
        }
        arrowPath.close()
        tipBubble.frame = CGRect(x: bubbleX, y: tipCy - size.height * 0.5, width: size.width, height: size.height)
        tipArrow.path = arrowPath.cgPath
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        guard handleVisible else { return false }
        if state == .radial || state == .reposition { return true }
        return hitFrame.contains(point)
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard handleVisible, let t = touches.first else { return }
        if tipVisible { dismissTip() }
        let p = t.location(in: self)
        downPoint = p
        state = .pending
        selectedSector = -1
        lastTouchInArc = false
        setHandleHighlighted(true)

        longPressWork?.cancel()
        let w = DispatchWorkItem { [weak self] in
            guard let self, self.state == .pending else { return }
            self.state = .reposition
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
            self.setHandleRepositioning(true)
        }
        longPressWork = w
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.28, execute: w)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let t = touches.first else { return }
        let p = t.location(in: self)
        let dx = p.x - downPoint.x
        let dy = p.y - downPoint.y
        let inwardDx = rightEdge ? -dx : dx

        switch state {
        case .pending:
            if inwardDx >= Self.inwardThreshold {
                longPressWork?.cancel()
                longPressWork = nil
                state = .radial
                let minX = safeInsets.left + Self.outerR + 8
                let maxX = bounds.width - safeInsets.right - Self.outerR - 8
                origin.x = rightEdge
                    ? max(minX, handleFrame.minX - 6)
                    : min(maxX, handleFrame.maxX + 6)
                let minY = safeInsets.top + Self.outerR + 12
                let maxY = max(minY, bounds.height - safeInsets.bottom - bottomExtraInset - Self.outerR - 12)
                origin.y = min(max(handleFrame.midY, minY), maxY)
                UISelectionFeedbackGenerator().selectionChanged()
                showRadialArc(visible: true)
                updateRadialSelection(p)
            } else if hypot(dx, dy) >= Self.inwardThreshold * 1.4 && inwardDx < Self.inwardThreshold {
                longPressWork?.cancel()
                longPressWork = nil
            }
        case .radial:
            updateRadialSelection(p)
        case .reposition:
            let topBound = safeInsets.top + 16
            let bottomBound = max(topBound + Self.hitH, bounds.height - safeInsets.bottom - bottomExtraInset - 16)
            yFraction = min(max((p.y - topBound) / max(1, bottomBound - topBound), Self.minY), Self.maxY)
            let nextRight = p.x >= bounds.width * 0.5
            if nextRight != rightEdge {
                rightEdge = nextRight
                UISelectionFeedbackGenerator().selectionChanged()
            }
            updateGeometry()
        case .idle: break
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        longPressWork?.cancel()
        longPressWork = nil
        let prev = state
        let picked = selectedSector
        state = .idle
        selectedSector = -1
        setHandleHighlighted(false)
        setHandleRepositioning(false)
        showRadialArc(visible: false)

        switch prev {
        case .pending:
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
            onOpenDrawer()
        case .radial:
            if (0..<3).contains(picked) {
                let act = actions[picked]
                if isActionEnabled(act) {
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    onAction(act)
                } else {
                    onUnavailableAction(act)
                }
            }
        case .reposition:
            onPositionChanged(rightEdge, Double(yFraction))
        case .idle: break
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        cancelActive()
    }

    private func cancelActive() {
        longPressWork?.cancel()
        longPressWork = nil
        let wasReposition = state == .reposition
        state = .idle
        selectedSector = -1
        setHandleHighlighted(false)
        setHandleRepositioning(false)
        showRadialArc(visible: false)
        if wasReposition { onPositionChanged(rightEdge, Double(yFraction)) }
    }

    private func setHandleHighlighted(_ on: Bool) {
        UIView.animate(withDuration: 0.14, delay: 0, usingSpringWithDamping: 0.78, initialSpringVelocity: 0.4) {
            self.handleView.transform = on ? CGAffineTransform(scaleX: 1.35, y: 1.08) : .identity
            if self.state != .reposition {
                self.handleView.backgroundColor = on ? Self.accent : UIColor(white: 0.93, alpha: 0.85)
                self.handleView.layer.borderColor = (on ? UIColor.white : UIColor(white: 0.05, alpha: 0.6)).cgColor
            }
        }
    }

    private func setHandleRepositioning(_ on: Bool) {
        if on {
            handleView.backgroundColor = Self.accent
            handleView.layer.borderColor = UIColor.white.cgColor
        } else {
            handleView.backgroundColor = UIColor(white: 0.93, alpha: 0.85)
            handleView.layer.borderColor = UIColor(white: 0.05, alpha: 0.6).cgColor
        }
    }

    private func updateRadialSelection(_ p: CGPoint) {
        let dist = hypot(p.x - origin.x, p.y - origin.y)
        let next: Int
        if dist < Self.cancelRadius {
            next = -1
        } else {
            let dir: CGFloat = rightEdge ? -1 : 1
            let dxIn = (p.x - origin.x) * dir
            let dy = p.y - origin.y
            if dxIn < -16 {
                next = -1
            } else {
                let deg = atan2(dy, max(0.01, dxIn)) * 180 / .pi
                if deg < -Self.sectorSpanDeg * 0.5 { next = 0 }
                else if deg > Self.sectorSpanDeg * 0.5 { next = 2 }
                else { next = 1 }
            }
        }
        lastTouchInArc = dist >= Self.cancelRadius
        if next != selectedSector {
            selectedSector = next
            if next >= 0 { UISelectionFeedbackGenerator().selectionChanged() }
            renderRadialArc()
        } else {
            cancelHint.alpha = (selectedSector < 0 && lastTouchInArc) ? 0.9 : 0
        }
    }

    private func showRadialArc(visible: Bool) {
        CATransaction.begin()
        CATransaction.setAnimationDuration(visible ? 0.2 : 0.14)
        scrimLayer.opacity = visible ? 1 : 0
        for i in 0..<3 {
            sectorLayers[i].opacity = visible ? 1 : 0
        }
        CATransaction.commit()

        UIView.animate(withDuration: visible ? 0.2 : 0.14) {
            let a: CGFloat = visible ? 1 : 0
            for i in 0..<3 {
                self.sectorIcons[i].alpha = a
                self.sectorLabels[i].alpha = a
            }
            self.cancelCircle.alpha = a
            self.cancelHint.alpha = visible && self.selectedSector < 0 && self.lastTouchInArc ? 0.9 : 0
        }
        if visible { renderRadialArc() }
    }

    private func renderRadialArc() {
        let gapDeg: CGFloat = 3.2
        let baseStart: CGFloat = rightEdge ? (180 - Self.totalArcDeg * 0.5) : (-Self.totalArcDeg * 0.5)

        for i in 0..<3 {
            let logicalIdx = rightEdge ? (2 - i) : i
            let act = actions[logicalIdx]
            let enabled = isActionEnabled(act)
            let isSelected = selectedSector == logicalIdx
            let rIn = Self.innerR + (isSelected ? 4 : 0)
            let rOut = Self.outerR + (isSelected ? 10 : 0)
            let startDeg = baseStart + CGFloat(i) * Self.sectorSpanDeg + gapDeg * 0.5
            let endDeg = startDeg + Self.sectorSpanDeg - gapDeg
            let startRad = startDeg * .pi / 180
            let endRad = endDeg * .pi / 180

            let path = UIBezierPath()
            path.addArc(withCenter: origin, radius: rOut, startAngle: startRad, endAngle: endRad, clockwise: true)
            path.addArc(withCenter: origin, radius: rIn, startAngle: endRad, endAngle: startRad, clockwise: false)
            path.close()

            let sl = sectorLayers[logicalIdx]
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            sl.path = path.cgPath
            if !enabled {
                sl.fillColor = Self.bgDark.withAlphaComponent(0.9).cgColor
                sl.strokeColor = Self.border.withAlphaComponent(0.55).cgColor
            } else if isSelected && act == .disconnect {
                sl.fillColor = Self.danger.cgColor
                sl.strokeColor = UIColor.white.withAlphaComponent(0.45).cgColor
            } else if isSelected {
                sl.fillColor = Self.accent.cgColor
                sl.strokeColor = UIColor.white.withAlphaComponent(0.45).cgColor
            } else {
                sl.fillColor = Self.surfaceBg.cgColor
                sl.strokeColor = Self.border.cgColor
            }
            CATransaction.commit()

            let midRad = (startRad + endRad) * 0.5
            let labelR = (rIn + rOut) * 0.5
            let lx = origin.x + cos(midRad) * labelR
            let ly = origin.y + sin(midRad) * labelR
            let fg: UIColor = {
                if !enabled { return Self.muted.withAlphaComponent(0.45) }
                if isSelected { return .white }
                if act == .disconnect { return UIColor(red: 252 / 255, green: 165 / 255, blue: 165 / 255, alpha: 1) }
                return .white
            }()
            let iv = sectorIcons[logicalIdx]
            iv.image = UIImage(systemName: act.symbolName, withConfiguration: UIImage.SymbolConfiguration(pointSize: isSelected ? 21 : 19, weight: .semibold))
            iv.tintColor = fg
            iv.frame = CGRect(x: lx - 12, y: ly - 18, width: 24, height: 24)

            let lb = sectorLabels[logicalIdx]
            let txt = L.t(act.labelKey)
            lb.text = txt.count > 8 ? String(txt.prefix(7)) + "…" : txt
            lb.textColor = fg
            lb.frame = CGRect(x: lx - 38, y: ly + 6, width: 76, height: 16)
        }

        cancelCircle.frame = CGRect(x: origin.x - Self.cancelRadius, y: origin.y - Self.cancelRadius, width: Self.cancelRadius * 2, height: Self.cancelRadius * 2)
        cancelCircle.backgroundColor = selectedSector < 0 ? Self.raisedBg : Self.bgDark
        cancelCircle.layer.borderColor = (selectedSector < 0 ? UIColor.white : Self.border).cgColor
        cancelIcon.tintColor = selectedSector < 0 ? .white : Self.muted
        cancelIcon.frame = cancelCircle.bounds.insetBy(dx: 16, dy: 16)
        cancelHint.frame = CGRect(x: origin.x - 70, y: origin.y + Self.cancelRadius + 6, width: 140, height: 18)
        cancelHint.alpha = (state == .radial && selectedSector < 0 && lastTouchInArc) ? 0.9 : 0
    }
}

/// 远程画面：画面、手势、键盘、鼠标、游戏按键、贴边扇形把手、双栏镜像抽屉、OSD 与虚拟鼠标栏
final class SessionController: UIViewController, Gestures.Out, UIPointerInteractionDelegate, UIGestureRecognizerDelegate,
    UIAdaptivePresentationControllerDelegate {
    let app: AppModel
    let session: RemoteSession
    private let canvas = SessionCanvas()
    private let video = VideoView()
    private let cursorOverlay = CursorOverlayView()
    private let gestures = Gestures(slop: 8)
    private let keyField = KeyField()
    private let keyboard = KeyboardState()
    private let game = GameLayerView()
    private let edgeMenu = EdgeRadialMenuView()
    private let statsHud = StatsHudView()
    private let zoomPill = ZoomPillView()
    private let virtualMouseBar = VirtualMouseBarView()
    private let panelBlocker = TouchBlockerView()
    private var drawerView: SessionDrawerContainerView!
    private var overlayHost: UIHostingController<SessionOverlay>!
    private var bannerHost: UIHostingController<SessionBanner>!
    private var navHost: UIHostingController<NavKeysBar>?
    private var panelHost: UIHostingController<KeyboardBottomPanel>!
    private var recorderHost: UIHostingController<ShortcutRecorderView>?

    private var zoom: CGFloat = 1
    private var offset: CGPoint = .zero
    private var keyboardHeight: CGFloat = 0
    private var touchIds: [ObjectIdentifier: Int] = [:]
    private var nextTouchId = 0
    private var activeTouches: [ObjectIdentifier: UITouch] = [:]
    private var deltaRemainder = CGPoint.zero
    private var pressed: Set<String> = []
    private var escDownAt: Double?
    private var hoverPoint: CGPoint?
    private var lockSuspended = false
    private var mice: [GCMouse] = []
    private var mouseButtonDown: String?
    private var orientationPortrait: Bool?
    let ui = SessionUIState()

    init(app: AppModel, session: RemoteSession) {
        self.app = app
        self.session = session
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .fullScreen
    }

    required init?(coder: NSCoder) { fatalError() }

    override var prefersStatusBarHidden: Bool { true }
    override var prefersHomeIndicatorAutoHidden: Bool { true }
    override var preferredScreenEdgesDeferringSystemGestures: UIRectEdge { .all }
    override var canBecomeFirstResponder: Bool { true }

    override var supportedInterfaceOrientations: UIInterfaceOrientationMask {
        guard UIDevice.current.userInterfaceIdiom == .phone else { return .all }
        switch SessionOrientationMode.of(app.settings.sessionOrientation) {
        case .portrait: return .portrait
        case .landscape: return .landscape
        case .auto:
            if let p = orientationPortrait { return p ? .portrait : .landscape }
            return .all
        }
    }

    /// 被控端的光标隐藏了（游戏里转视角）或者锁定了鼠标：发相对移动
    private var relative: Bool {
        guard !session.os.isPhone else { return false }
        if session.mouseLock { return true }
        return !session.cursor.visible && !session.cursor.inFrame && !lockSuspended
    }

    override var prefersPointerLocked: Bool { relative && !mice.isEmpty }

    // ───────────────────────────── 视图 ─────────────────────────────

    override func loadView() {
        canvas.controller = self
        view = canvas
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.addSubview(video)
        view.addSubview(cursorOverlay)

        game.os = session.os
        game.output.send = { [weak self] e in self?.session.input(e) }
        game.output.look = { [weak self] dx, dy in self?.look(dx, dy) }
        view.addSubview(game)

        keyField.frame = CGRect(x: -100, y: -100, width: 10, height: 10)
        keyboard.send = { [weak self] e in self?.session.input(e) }
        keyField.onText = { [weak self] t in self?.keyboard.text(t) }
        keyField.onBackspace = { [weak self] in self?.keyboard.press("Backspace") }
        keyField.onEnter = { [weak self] in self?.keyboard.press("Enter") }
        keyField.onComposing = { [weak self] s in self?.keyboard.composing = s }
        keyField.onPresses = { [weak self] p, down in self?.hardwareKeys(p, down) ?? false }
        view.addSubview(keyField)

        // OSD & Zoom pill
        view.addSubview(statsHud)
        zoomPill.onReset = { [weak self] in self?.fitScreen() }
        view.addSubview(zoomPill)

        // 可选底部虚拟鼠标胶囊栏（默认关闭，#351）
        virtualMouseBar.onButton = { [weak self] b, down in
            guard let self, self.session.canControl else { return }
            self.session.input([Input.button(b, down)])
        }
        virtualMouseBar.onWheel = { [weak self] dx, dy in
            guard let self, self.session.canControl else { return }
            if dy != 0 { self.cursorOverlay.notifyScroll(dy: dy) }
            self.session.input([Input.wheel(dx, dy)], now: false)
        }
        virtualMouseBar.onHeldChanged = { [weak self] held in
            self?.gestures.virtualButtonHeld = held
            self?.updateCursorOverlay(moved: false)
        }
        virtualMouseBar.onRipple = { [weak self] kind in
            self?.cursorOverlay.addRippleAtCursor(kind: kind)
        }
        view.addSubview(virtualMouseBar)

        // 底部键盘面板包裹在 TouchBlockerView 中，彻底阻断按键缝隙透传到底层鼠标
        panelHost = UIHostingController(rootView: KeyboardBottomPanel(
            app: app,
            session: session,
            ui: ui,
            keyboard: keyboard,
            onSelectMode: { [weak self] next in self?.setKeyboardMode(next) },
            onClose: { [weak self] in self?.setKeyboardMode(.closed) },
            onToggleTranslucent: { [weak self] _ in self?.view.setNeedsLayout() },
        ))
        panelHost.view.backgroundColor = .clear
        panelHost.sizingOptions = [.intrinsicContentSize]
        panelBlocker.isHidden = true
        panelBlocker.backgroundColor = UIColor(red: 14 / 255, green: 15 / 255, blue: 17 / 255, alpha: 1)
        addChild(panelHost)
        panelBlocker.addSubview(panelHost.view)
        view.addSubview(panelBlocker)
        panelHost.didMove(toParent: self)

        bannerHost = UIHostingController(rootView: SessionBanner(session: session, app: app))
        bannerHost.view.backgroundColor = .clear
        bannerHost.sizingOptions = [.intrinsicContentSize]
        addChild(bannerHost)
        view.addSubview(bannerHost.view)
        bannerHost.didMove(toParent: self)

        overlayHost = UIHostingController(rootView: SessionOverlay(session: session, ui: ui, close: { [weak self] in self?.disconnect(confirm: false) }))
        overlayHost.view.backgroundColor = .clear
        addChild(overlayHost)
        view.addSubview(overlayHost.view)
        overlayHost.didMove(toParent: self)

        // 贴边细线把手 + 3 扇区扇形选择盘
        edgeMenu.onOpenDrawer = { [weak self] in self?.openDrawer() }
        edgeMenu.onAction = { [weak self] act in self?.executeRadialAction(act) }
        edgeMenu.onPositionChanged = { [weak self] rightEdge, yFrac in
            guard let self else { return }
            self.app.settings.edgeHandleSide = rightEdge ? "right" : "left"
            self.app.settings.edgeHandleY = yFrac
            self.drawerView.updateSide(rightEdge)
        }
        edgeMenu.isActionEnabled = { [weak self] act in self?.isRadialActionEnabled(act) ?? false }
        edgeMenu.onUnavailableAction = { [weak self] act in self?.showUnavailableRadialHint(act) }
        edgeMenu.onTipDismissed = { [weak self] in
            self?.app.settings.edgeGuideShown = true
        }
        view.addSubview(edgeMenu)

        // 双栏镜像侧滑控制抽屉
        drawerView = SessionDrawerContainerView(
            parent: self,
            app: app,
            session: session,
            ui: ui,
            actions: SessionMenuActions(
                keyboard: { [weak self] mode in self?.setKeyboardMode(mode) },
                fit: { [weak self] in self?.fitScreen() },
                rotate: UIDevice.current.userInterfaceIdiom == .phone ? { [weak self] in self?.toggleOrientation() } : nil,
                selectOrientation: { [weak self] mode in self?.setOrientationMode(mode) },
                files: { [weak self] in self?.pickFiles() },
                mode: { [weak self] m in self?.setMode(m) },
                openGame: { [weak self] in self?.openGamePage() },
                editGame: { [weak self] l in self?.editGame(l) },
                openShortcutEditor: { [weak self] item in self?.openShortcutEditor(item) },
                sendCombo: { [weak self] keys in self?.session.input(Input.chord(keys)) },
                reconnect: { [weak self] in self?.session.retryNow() },
                tips: { [weak self] in self?.showTips() },
                disconnect: { [weak self] in self?.disconnect(confirm: true) },
                minimize: { [weak self] in self?.app.showingSession = false },
            ),
        )
        drawerView.onClose = { [weak self] in
            self?.updateEdgeVisibility()
            self?.updateVirtualMouseVisibility()
            self?.restoreFocus()
        }
        view.addSubview(drawerView)

        gestures.out = self
        session.decoder.onFirstFrame = { [weak self] in
            DispatchQueue.main.async {
                self?.ui.hasVideo = true
                self?.updateOverlay()
            }
        }
        session.onCursor = { [weak self] c in self?.cursorChanged(c) }

        let hover = UIHoverGestureRecognizer(target: self, action: #selector(hover(_:)))
        view.addGestureRecognizer(hover)
        let scroll = UIPanGestureRecognizer(target: self, action: #selector(scroll(_:)))
        scroll.allowedScrollTypesMask = .all
        scroll.allowedTouchTypes = []
        scroll.cancelsTouchesInView = false
        scroll.delegate = self
        view.addGestureRecognizer(scroll)
        view.addInteraction(UIPointerInteraction(delegate: self))

        NotificationCenter.default.addObserver(self, selector: #selector(keyboardFrame(_:)), name: UIResponder.keyboardWillChangeFrameNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(keyboardFrame(_:)), name: UIResponder.keyboardWillHideNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(mouseConnected(_:)), name: .GCMouseDidConnect, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(mouseDisconnected(_:)), name: .GCMouseDidDisconnect, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(resignActive), name: UIApplication.willResignActiveNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(didEnterBackground), name: UIApplication.didEnterBackgroundNotification, object: nil)
        NotificationCenter.default.addObserver(self, selector: #selector(didBecomeActive), name: UIApplication.didBecomeActiveNotification, object: nil)
        GCMouse.mice().forEach(setupMouse)

        observe { [weak self] in self?.sessionChanged() }
        observe { [weak self] in self?.gameChanged() }
        observe { [weak self] in self?.settingsChanged() }
        applyOrientationPreference()
        cursorChanged(session.cursor)
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        session.decoder.setLayer(video.displayLayer)
        restoreFocus()
        #if DEBUG
        if UserDefaults.standard.bool(forKey: "AirhandNoTips") {
            app.settings.tipsShown = true
            app.settings.edgeGuideShown = true
        }
        if UserDefaults.standard.bool(forKey: "AirhandOpenMenu") { DispatchQueue.main.asyncAfter(deadline: .now() + 2) { self.openDrawer() } }
        if UserDefaults.standard.bool(forKey: "AirhandGame") { app.games.setEnabled(session.code, true) }
        if UserDefaults.standard.bool(forKey: "AirhandKeyboard") { DispatchQueue.main.asyncAfter(deadline: .now() + 2) { self.setKeyboard(true) } }
        #endif
        if !app.settings.edgeGuideShown {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { [weak self] in
                guard let self, self.session.phase == .live, !self.app.settings.edgeGuideShown else { return }
                self.edgeMenu.showTip()
            }
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        releaseAllInputs()
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        session.decoder.setLayer(nil)
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    private func observe(_ apply: @escaping () -> Void) {
        withObservationTracking(apply) { [weak self] in
            DispatchQueue.main.async { [weak self] in self?.observe(apply) }
        }
    }

    private func sessionChanged() {
        _ = session.phase
        _ = session.videoSize
        _ = session.mouseLock
        _ = session.hello
        _ = session.hostControlAllowed
        _ = session.stats
        _ = session.encoder
        _ = app.settings.navKeys
        if !session.canControl, ui.keyboardMode != .closed {
            setKeyboardMode(.closed)
        }
        updateMode()
        updateOrientation()
        updateNavBar()
        updateOverlay()
        updateStatsHud()
        updateVirtualMouseVisibility()
        view.setNeedsLayout()
        if session.phase != .live {
            releaseAllInputs()
        }
    }

    private func settingsChanged() {
        _ = app.settings.osdLevel
        _ = app.settings.virtualMouseBar
        _ = app.settings.edgeHandleSide
        _ = app.settings.edgeHandleY
        _ = app.settings.radialActions
        _ = app.settings.sessionOrientation
        _ = app.settings.localCursor
        _ = app.settings.touchMode
        _ = app.settings.shortcuts
        edgeMenu.configure(
            rightEdge: app.settings.edgeHandleSide != "left",
            yFraction: app.settings.edgeHandleY,
            actions: app.settings.resolvedRadialActions,
        )
        drawerView.updateSide(app.settings.edgeHandleSide != "left")
        updateStatsHud()
        updateVirtualMouseVisibility()
        updateCursorOverlay(moved: false)
        view.setNeedsLayout()
    }

    private func gameChanged() {
        let l = session.os.isPhone ? nil : app.games.active(session.code)
        game.apply(l)
        gestures.lookGain = l.map { CGFloat($0.lookSpeed) }
    }

    private func updateOverlay() {
        let live = session.phase == .live
        let hide = live && ui.hasVideo
        overlayHost.view.isHidden = hide
        updateEdgeVisibility()
    }

    private func updateEdgeVisibility() {
        let live = session.phase == .live
        let show = live && !drawerView.isDrawerOpen && recorderHost == nil
        edgeMenu.setHandleVisible(show)
    }

    private func updateStatsHud() {
        statsHud.update(
            level: app.settings.osdLevel,
            stats: session.stats,
            encoder: session.encoder,
            decodeMs: session.decoder.decodeMs,
            videoSize: session.videoSize,
            allowed: session.phase == .live,
        )
    }

    private func updateVirtualMouseVisibility() {
        let show = app.settings.virtualMouseBar
            && session.phase == .live
            && session.canControl
            && ui.keyboardMode == .closed
            && recorderHost == nil
            && !drawerView.isDrawerOpen
        if !show { virtualMouseBar.releaseAll() }
        virtualMouseBar.isHidden = !show
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let b = view.bounds
        let safe = view.safeAreaInsets
        let landscape = b.width > b.height
        if ui.isLandscape != landscape {
            DispatchQueue.main.async { [weak self] in self?.ui.isLandscape = landscape }
        }

        cursorOverlay.frame = b
        overlayHost.view.frame = b
        recorderHost?.view.frame = b

        // 左上角 OSD
        let hudSize = statsHud.systemLayoutSizeFitting(UIView.layoutFittingCompressedSize)
        statsHud.frame = CGRect(x: safe.left + 10, y: safe.top + 8, width: hudSize.width, height: hudSize.height)

        // 右上角缩放复位胶囊
        let pillSize = zoomPill.systemLayoutSizeFitting(UIView.layoutFittingCompressedSize)
        zoomPill.frame = CGRect(x: b.width - safe.right - pillSize.width - 36, y: safe.top + 8, width: pillSize.width, height: max(30, pillSize.height))

        // 底部键盘面板（完全消费触摸）
        ui.viewportSize = b.size
        if ui.keyboardMode == .closed {
            panelBlocker.isHidden = true
        } else {
            panelBlocker.isHidden = false
            let isPcMode = ui.keyboardMode == .pcKeyboard || ui.keyboardMode == .shortcuts
            let bgAlpha: CGFloat = (isPcMode && app.settings.keyboardTranslucent) ? 0.80 : 1.0
            panelBlocker.backgroundColor = UIColor(red: 14 / 255, green: 15 / 255, blue: 17 / 255, alpha: bgAlpha)
            let bottomOffset = ui.keyboardMode == .ime ? keyboardHeight : 0
            let expectedPcH = PcKeyboardLayout.panelHeight(
                width: b.width,
                height: b.height,
                landscape: landscape,
                hasShortcuts: !app.settings.shortcuts.isEmpty
            )
            let fit = panelHost.view.sizeThatFits(CGSize(width: b.width, height: b.height))
            let panelH = isPcMode ? max(expectedPcH, fit.height) : max(fit.height, landscape ? 44 : 46)
            let bottomPad = ui.keyboardMode == .ime && keyboardHeight > 0 ? 0 : safe.bottom
            panelBlocker.frame = CGRect(x: 0, y: b.height - bottomOffset - panelH - bottomPad, width: b.width, height: panelH + bottomPad)
            panelHost.view.frame = CGRect(x: 0, y: 0, width: b.width, height: panelH)
        }

        // 底部可选虚拟鼠标胶囊
        let vSize = virtualMouseBar.systemLayoutSizeFitting(UIView.layoutFittingCompressedSize)
        virtualMouseBar.bounds = CGRect(x: 0, y: 0, width: min(b.width - 24, vSize.width), height: max(48, vSize.height))
        virtualMouseBar.center = CGPoint(x: b.midX, y: b.height - safe.bottom - virtualMouseBar.bounds.height * 0.5 - 12)

        game.frame = availableRect()
        game.setNeedsLayout()

        let bannerSize = bannerHost.view.intrinsicContentSize
        let w = min(b.width - 32, max(bannerSize.width, 10))
        bannerHost.view.frame = CGRect(x: (b.width - w) / 2, y: safe.top + 8, width: w, height: max(bannerSize.height, 0))

        if let nav = navHost {
            let hideNav = ui.keyboardMode != .closed || recorderHost != nil
            nav.view.isHidden = hideNav
            let h: CGFloat = 52 + safe.bottom
            nav.view.frame = CGRect(x: 0, y: b.height - h - keyboardHeight, width: b.width, height: h)
        }

        edgeMenu.frame = b
        edgeMenu.setSafeArea(safe, bottomExtra: currentBottomInset())
        drawerView.frame = b
        drawerView.updateSafeArea(safe)

        layoutVideo()
    }

    private func currentBottomInset() -> CGFloat {
        let landscape = view.bounds.width > view.bounds.height
        let barH: CGFloat = landscape ? 44 : 46
        let contentH = PcKeyboardLayout.panelHeight(
            width: view.bounds.width,
            height: view.bounds.height,
            landscape: landscape,
            hasShortcuts: !app.settings.shortcuts.isEmpty
        )
        switch ui.keyboardMode {
        case .closed:
            if let nav = navHost, !nav.view.isHidden {
                return 52 + (keyboardHeight > 0 ? 0 : view.safeAreaInsets.bottom) + keyboardHeight
            }
            return keyboardHeight
        case .ime:
            if keyboardHeight > 0 { return keyboardHeight + barH }
            return barH + 30 + view.safeAreaInsets.bottom
        case .shortcuts, .pcKeyboard:
            return contentH + view.safeAreaInsets.bottom
        }
    }

    private func availableRect() -> CGRect {
        var r = view.bounds
        r.size.height -= currentBottomInset()
        return r
    }

    private func fittedRect() -> CGRect {
        let avail = availableRect()
        guard let vs = session.videoSize, vs.width > 0, vs.height > 0 else { return avail }
        let s = min(avail.width / vs.width, avail.height / vs.height)
        let size = CGSize(width: vs.width * s, height: vs.height * s)
        return CGRect(x: avail.midX - size.width / 2, y: avail.midY - size.height / 2, width: size.width, height: size.height)
    }

    private var contentRect: CGRect {
        let fit = fittedRect()
        let size = CGSize(width: fit.width * zoom, height: fit.height * zoom)
        return CGRect(x: fit.midX - size.width / 2 + offset.x, y: fit.midY - size.height / 2 + offset.y, width: size.width, height: size.height)
    }

    private func clampOffset() {
        let avail = availableRect()
        let fit = fittedRect()
        let size = CGSize(width: fit.width * zoom, height: fit.height * zoom)
        func clamp(_ o: CGFloat, _ content: CGFloat, _ space: CGFloat, _ fitMid: CGFloat, _ availMin: CGFloat) -> CGFloat {
            if content <= space { return (availMin + space / 2) - fitMid }
            let minO = availMin + space - (fitMid + content / 2)
            let maxO = availMin - (fitMid - content / 2)
            return min(max(o, minO), maxO)
        }
        offset.x = clamp(offset.x, size.width, avail.width, fit.midX, avail.minX)
        offset.y = clamp(offset.y, size.height, avail.height, fit.midY, avail.minY)
    }

    private func layoutVideo() {
        clampOffset()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        video.frame = contentRect.integral
        CATransaction.commit()
        updateCursorOverlay(moved: false)
    }

    // ───────────────────────────── 方向（#153）、模式 ─────────────────────────────

    private func updateOrientation() {
        guard UIDevice.current.userInterfaceIdiom == .phone else { return }
        guard SessionOrientationMode.of(app.settings.sessionOrientation) == .auto else { return }
        if let vs = session.videoSize, vs.width > 0, vs.height > 0 {
            applyAutoOrientation(vs.height > vs.width)
        } else if orientationPortrait == nil, session.os.isPhone {
            applyAutoOrientation(true)
        }
    }

    private func applyAutoOrientation(_ portrait: Bool) {
        if orientationPortrait == portrait { return }
        orientationPortrait = portrait
        applyOrientationMask(portrait ? .portrait : .landscape)
    }

    private func applyOrientationPreference() {
        guard UIDevice.current.userInterfaceIdiom == .phone else { return }
        switch SessionOrientationMode.of(app.settings.sessionOrientation) {
        case .portrait:
            orientationPortrait = true
            applyOrientationMask(.portrait)
        case .landscape:
            orientationPortrait = false
            applyOrientationMask(.landscape)
        case .auto:
            orientationPortrait = nil
            updateOrientation()
            if orientationPortrait == nil {
                applyOrientationMask(.all)
            }
        }
    }

    private func applyOrientationMask(_ mask: UIInterfaceOrientationMask) {
        AppDelegate.orientationLock = mask
        setNeedsUpdateOfSupportedInterfaceOrientations()
        view.window?.windowScene?.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in }
    }

    func setOrientationMode(_ mode: SessionOrientationMode) {
        app.settings.sessionOrientation = mode.rawValue
        applyOrientationPreference()
    }

    func toggleOrientation() {
        let isCurrentlyPortrait = view.bounds.height > view.bounds.width
        setOrientationMode(isCurrentlyPortrait ? .landscape : .portrait)
    }

    private func updateMode() {
        let os = session.os
        if os.isPhone {
            gestures.mode = (session.hello?.touch ?? false) ? .multitouch : .passthrough
        } else {
            let m = ui.mode ?? (app.settings.touchMode == "touch" ? "touch" : "trackpad")
            gestures.mode = m == "touch" ? .touch : .trackpad
        }
        gestures.relative = relative
        ui.effectiveMode = gestures.mode == .touch ? "touch" : (gestures.mode == .trackpad ? "trackpad" : "phone")
        setNeedsUpdateOfPrefersPointerLocked()
        updateCursorOverlay(moved: false)
    }

    func setMode(_ m: String) {
        ui.mode = m
        updateMode()
    }

    private func updateNavBar() {
        let show = session.os.isPhone && session.os != .ios && app.settings.navKeys
            && (session.hello?.actions.contains(.back) ?? false)
        if show, navHost == nil {
            let h = UIHostingController(rootView: NavKeysBar(action: { [weak self] a in
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                self?.session.system(a)
            }))
            h.view.backgroundColor = .clear
            addChild(h)
            view.insertSubview(h.view, belowSubview: panelBlocker)
            h.didMove(toParent: self)
            navHost = h
            view.setNeedsLayout()
        } else if !show, let h = navHost {
            h.willMove(toParent: nil)
            h.view.removeFromSuperview()
            h.removeFromParent()
            navHost = nil
        }
    }

    // ───────────────────────────── 光标 & 波纹 & 滚动提示 ─────────────────────────────

    private func cursorChanged(_ c: CursorState) {
        let was = gestures.relative
        gestures.relative = relative
        if was != gestures.relative {
            deltaRemainder = .zero
            if !gestures.relative { lockSuspended = false }
            setNeedsUpdateOfPrefersPointerLocked()
        }
        updateCursorOverlay(moved: false)
    }

    private func updateCursorOverlay(moved: Bool) {
        let c = session.cursor
        let mouse = hoverPoint != nil
        let show = session.phase == .live && !session.os.isPhone && !relative && c.visible
            && (gestures.mode == .trackpad || mouse) && (!c.inFrame || app.settings.localCursor)
        guard show else {
            cursorOverlay.updateCursor(visible: false, point: .zero, image: nil, size: .zero, hot: .zero, moved: false, dragging: false)
            return
        }
        let rect = contentRect
        let p = hoverPoint ?? CGPoint(x: rect.minX + rect.width * gestures.cursorX, y: rect.minY + rect.height * gestures.cursorY)
        var size = CGSize(width: 18, height: 26)
        var hot = CGPoint(x: 1, y: 1)
        if let custom = c.image {
            let d = session.displays.first { $0.index == session.currentDisplay }
            let srcW = CGFloat(d?.width ?? Int(session.videoSize?.width ?? CGFloat(custom.width)))
            let scale = max(0.5, min(rect.width / max(srcW, 1), 2.5))
            size = CGSize(width: CGFloat(custom.width) * scale, height: CGFloat(custom.height) * scale)
            hot = CGPoint(x: CGFloat(c.hotX) * scale, y: CGFloat(c.hotY) * scale)
        }
        let dragging = gestures.pressing || gestures.virtualButtonHeld || mouseButtonDown != nil
        cursorOverlay.updateCursor(visible: true, point: p, image: c.image, size: size, hot: hot, moved: moved, dragging: dragging)
    }

    // ───────────────────────────── 触摸 ─────────────────────────────

    func touches(_ set: Set<UITouch>, _ event: UIEvent?, _ phase: UITouch.Phase) {
        guard session.phase == .live else { return }
        var fingers: [UITouch] = []
        for t in set {
            if t.type == .indirectPointer {
                mouseTouch(t, event, phase)
            } else {
                fingers.append(t)
            }
        }
        guard !fingers.isEmpty else { return }
        let ms = (fingers.first?.timestamp ?? 0) * 1000
        func p(_ t: UITouch) -> Gestures.P {
            let id = touchIds[ObjectIdentifier(t)] ?? 0
            let l = t.location(in: view)
            return Gestures.P(id: id, x: l.x, y: l.y)
        }
        switch phase {
        case .began:
            for t in fingers {
                touchIds[ObjectIdentifier(t)] = nextTouchId
                nextTouchId += 1
                let first = activeTouches.isEmpty
                activeTouches[ObjectIdentifier(t)] = t
                if first {
                    gestures.down(p(t), ms)
                } else {
                    gestures.pointerDown(p(t), activeTouches.values.map(p), ms)
                }
            }
        case .moved:
            gestures.move(activeTouches.values.map(p), ms)
        case .ended:
            for t in fingers {
                activeTouches[ObjectIdentifier(t)] = nil
                let remaining = activeTouches.count
                if remaining == 0 { gestures.up(p(t), ms) } else { gestures.pointerUp(p(t), remaining: remaining, ms) }
                touchIds[ObjectIdentifier(t)] = nil
            }
        default:
            for t in fingers {
                activeTouches[ObjectIdentifier(t)] = nil
                touchIds[ObjectIdentifier(t)] = nil
            }
            if activeTouches.isEmpty { gestures.cancel() }
        }
        if activeTouches.isEmpty { touchIds.removeAll() }
    }

    // ── Gestures.Out ──

    func toRemote(_ p: CGPoint) -> CGPoint? {
        guard session.videoSize != nil else { return nil }
        let r = contentRect
        guard r.width > 0, r.height > 0 else { return nil }
        return CGPoint(x: min(max((p.x - r.minX) / r.width, 0), 1), y: min(max((p.y - r.minY) / r.height, 0), 1))
    }

    func contentSize() -> CGSize { contentRect.size }

    func move(_ nx: CGFloat, _ ny: CGFloat) {
        guard session.canControl else { return }
        session.input([Input.move(Double(nx), Double(ny))], now: false)
        if hoverPoint == nil { updateCursorOverlay(moved: true) }
    }

    func delta(_ nx: CGFloat, _ ny: CGFloat) {
        guard session.canControl else { return }
        let d = session.displays.first { $0.index == session.currentDisplay }
        let w = CGFloat(d?.width ?? Int(session.videoSize?.width ?? 1920))
        let h = CGFloat(d?.height ?? Int(session.videoSize?.height ?? 1080))
        sendDelta(nx * w, ny * h)
    }

    private func sendDelta(_ dx: CGFloat, _ dy: CGFloat) {
        guard session.canControl else { return }
        deltaRemainder.x += dx
        deltaRemainder.y += dy
        let ix = Int(deltaRemainder.x.rounded(.towardZero)), iy = Int(deltaRemainder.y.rounded(.towardZero))
        guard ix != 0 || iy != 0 else { return }
        deltaRemainder.x -= CGFloat(ix)
        deltaRemainder.y -= CGFloat(iy)
        session.input([Input.delta(ix, iy)], now: false)
    }

    private func look(_ dx: CGFloat, _ dy: CGFloat) {
        guard session.canControl, relative else { return }
        let size = contentRect.size
        guard size.width > 0, size.height > 0 else { return }
        let g = gestures.lookGain ?? 1
        delta(dx / size.width * g, dy / size.height * g)
    }

    func button(_ b: String, _ down: Bool) {
        guard session.canControl else { return }
        if down {
            switch b {
            case "middle": cursorOverlay.addRippleAtCursor(kind: .middle)
            case "right": cursorOverlay.addRippleAtCursor(kind: .right)
            case "left": if gestures.mode == .trackpad { cursorOverlay.addRippleAtCursor(kind: .left) }
            default: break
            }
        }
        session.input([Input.button(b, down)])
        updateCursorOverlay(moved: false)
    }

    func wheel(_ dx: Int, _ dy: Int) {
        guard session.canControl else { return }
        if dy != 0 { cursorOverlay.notifyScroll(dy: dy) }
        session.input([Input.wheel(dx, dy)], now: false)
    }

    func zoom(_ factor: CGFloat, _ focus: CGPoint) {
        let old = zoom
        zoom = min(max(zoom * factor, 1), 6)
        let f = zoom / old
        let r = contentRect
        let cx = r.midX, cy = r.midY
        offset.x += (focus.x - cx) * (1 - f)
        offset.y += (focus.y - cy) * (1 - f)
        layoutVideo()
        zoomChanged()
    }

    func pan(_ dx: CGFloat, _ dy: CGFloat) {
        guard zoom > 1 else { return }
        offset.x += dx
        offset.y += dy
        layoutVideo()
    }

    func follow() {
        guard zoom > 1 else { updateCursorOverlay(moved: true); return }
        let r = contentRect
        let avail = availableRect().insetBy(dx: 40, dy: 40)
        let p = CGPoint(x: r.minX + r.width * gestures.cursorX, y: r.minY + r.height * gestures.cursorY)
        if p.x < avail.minX { offset.x += avail.minX - p.x }
        if p.x > avail.maxX { offset.x -= p.x - avail.maxX }
        if p.y < avail.minY { offset.y += avail.minY - p.y }
        if p.y > avail.maxY { offset.y -= p.y - avail.maxY }
        layoutVideo()
    }

    private func zoomChanged() {
        ui.zoomRatio = zoom
        zoomPill.showZoom(zoom)
        let r = contentRect
        let s = view.window?.screen.scale ?? UIScreen.main.scale
        session.setZoom(zoom > 1.05, shown: CGSize(width: r.width * s, height: r.height * s))
    }

    func fitScreen() {
        zoom = 1
        offset = .zero
        layoutVideo()
        zoomChanged()
    }

    func haptic() {
        guard session.canControl else { return }
        UIImpactFeedbackGenerator(style: .medium).impactOccurred()
    }

    func ripple(_ p: CGPoint) {
        guard session.canControl else { return }
        cursorOverlay.addRipple(at: p, kind: .left)
    }

    func toggleKeyboard() {
        guard session.canControl else { return }
        setKeyboard(ui.keyboardMode == .closed)
    }

    func touch(_ id: Int, _ phase: String, _ nx: CGFloat, _ ny: CGFloat) {
        guard session.canControl else { return }
        session.input([Input.touch(id, phase, Double(nx), Double(ny))], now: phase != "move")
    }

    // ───────────────────────────── 键盘 & 焦点边界修复（#179/#180/#272） ─────────────────────────────

    func setKeyboard(_ on: Bool) {
        setKeyboardMode(on ? .ime : .closed)
    }

    func setKeyboardMode(_ mode: KeyboardPanelMode) {
        guard session.canControl || mode == .closed else { return }
        if mode != .ime { keyboard.resetTransient() }
        ui.keyboardMode = mode
        switch mode {
        case .ime:
            game.releaseAll()
            virtualMouseBar.releaseAll()
            keyField.becomeFirstResponder()
        case .shortcuts, .pcKeyboard:
            game.releaseAll()
            virtualMouseBar.releaseAll()
            keyField.resignFirstResponder()
            becomeFirstResponder()
        case .closed:
            keyField.resignFirstResponder()
            becomeFirstResponder()
        }
        game.isHidden = mode != .closed || recorderHost != nil || keyboardHeight > 0
        updateVirtualMouseVisibility()
        view.setNeedsLayout()
    }

    private func restoreFocus() {
        guard presentedViewController == nil, !drawerView.isDrawerOpen, recorderHost == nil else { return }
        if ui.keyboardMode == .ime {
            if !keyField.isFirstResponder { keyField.becomeFirstResponder() }
        } else {
            if !isFirstResponder { becomeFirstResponder() }
        }
    }

    private func openShortcutEditor(_ existing: ShortcutItem?) {
        guard session.canControl else { return }
        releaseAllInputs()
        keyField.resignFirstResponder()
        let h = UIHostingController(rootView: ShortcutRecorderView(
            os: session.os,
            existing: existing,
            onCancel: { [weak self] in self?.closeShortcutEditor() },
            onSave: { [weak self] item in
                guard let self else { return }
                var list = self.app.settings.shortcuts
                if let idx = list.firstIndex(where: { $0.id == item.id }) {
                    list[idx] = item
                } else {
                    list.append(item)
                }
                self.app.settings.shortcuts = list
                self.app.show(L.t("shortcuts_saved"))
                self.closeShortcutEditor()
            },
        ))
        h.view.backgroundColor = UIColor(red: 14 / 255, green: 15 / 255, blue: 17 / 255, alpha: 1)
        h.overrideUserInterfaceStyle = .dark
        addChild(h)
        h.view.frame = view.bounds
        h.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(h.view)
        h.didMove(toParent: self)
        recorderHost = h
        game.isHidden = true
        updateEdgeVisibility()
        updateVirtualMouseVisibility()
        view.setNeedsLayout()
    }

    private func closeShortcutEditor() {
        guard let h = recorderHost else { return }
        h.willMove(toParent: nil)
        h.view.removeFromSuperview()
        h.removeFromParent()
        recorderHost = nil
        game.isHidden = ui.keyboardMode != .closed || keyboardHeight > 0
        updateEdgeVisibility()
        updateVirtualMouseVisibility()
        restoreFocus()
        view.setNeedsLayout()
    }

    @objc private func keyboardFrame(_ n: Notification) {
        if recorderHost != nil { return }
        var h: CGFloat = 0
        if n.name != UIResponder.keyboardWillHideNotification, let f = n.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect {
            let local = view.convert(f, from: nil)
            h = max(0, view.bounds.maxY - local.minY)
        }
        if h == keyboardHeight { return }
        keyboardHeight = h
        ui.imeKeyboardHeight = h
        game.isHidden = h > 0 || ui.keyboardMode != .closed || recorderHost != nil
        UIView.animate(withDuration: 0.25) {
            self.view.setNeedsLayout()
            self.view.layoutIfNeeded()
        }
    }

    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        if !hardwareKeys(presses, true) { super.pressesBegan(presses, with: event) }
    }

    override func pressesEnded(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        if !hardwareKeys(presses, false) { super.pressesEnded(presses, with: event) }
    }

    override func pressesCancelled(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        if !hardwareKeys(presses, false) { super.pressesCancelled(presses, with: event) }
    }

    private func hardwareKeys(_ presses: Set<UIPress>, _ down: Bool) -> Bool {
        guard session.phase == .live, session.canControl else { return false }
        var handled = false
        for p in presses {
            guard let key = p.key, let code = KeyMap.code(hid: key.keyCode.rawValue) else { continue }
            handled = true
            if down {
                if pressed.contains(code) { continue }
                pressed.insert(code)
            } else {
                guard pressed.remove(code) != nil else { continue }
            }
            session.input([Input.key(code, down)])
            if code == "Escape" {
                if down {
                    escDownAt = CACurrentMediaTime()
                } else if let t = escDownAt, CACurrentMediaTime() - t > 0.6, relative {
                    releasePointer()
                }
            }
        }
        return handled
    }

    private func releaseKeys() {
        if !pressed.isEmpty {
            session.input(pressed.map { Input.key($0, false) })
            pressed.removeAll()
        }
        escDownAt = nil
    }

    private func releaseAllInputs() {
        game.releaseAll()
        virtualMouseBar.releaseAll()
        gestures.cancel()
        activeTouches.removeAll()
        touchIds.removeAll()
        if let b = mouseButtonDown {
            session.input([Input.button(b, false)])
            mouseButtonDown = nil
        }
        deltaRemainder = .zero
        keyboard.resetTransient()
        releaseKeys()
        if session.phase == .live && session.canControl {
            session.input([Input.releaseAll()])
        }
    }

    private func releasePointer() {
        session.mouseLock = false
        lockSuspended = true
        gestures.relative = relative
        setNeedsUpdateOfPrefersPointerLocked()
        updateCursorOverlay(moved: false)
    }

    @objc private func resignActive() {
        releaseAllInputs()
    }

    @objc private func didEnterBackground() {
        releaseAllInputs()
    }

    @objc private func didBecomeActive() {
        restoreFocus()
    }

    // ───────────────────────────── 鼠标 ─────────────────────────────

    @objc private func mouseConnected(_ n: Notification) {
        if let m = n.object as? GCMouse { setupMouse(m) }
    }

    @objc private func mouseDisconnected(_ n: Notification) {
        mice.removeAll { $0 === n.object as? GCMouse }
        setNeedsUpdateOfPrefersPointerLocked()
    }

    private func setupMouse(_ m: GCMouse) {
        guard !mice.contains(where: { $0 === m }), let input = m.mouseInput else { return }
        mice.append(m)
        input.mouseMovedHandler = { [weak self] _, dx, dy in
            guard let self, self.session.phase == .live, self.relative else { return }
            self.sendDelta(CGFloat(dx), CGFloat(-dy))
        }
        let buttons: [(GCControllerButtonInput?, String)] = [
            (input.leftButton, "left"), (input.rightButton, "right"), (input.middleButton, "middle"),
            (input.auxiliaryButtons?.first, "back"), (input.auxiliaryButtons?.dropFirst().first, "forward"),
        ]
        for (b, name) in buttons {
            b?.pressedChangedHandler = { [weak self] _, _, down in
                guard let self, self.session.phase == .live, self.session.canControl else { return }
                if down { self.lockSuspended = false; self.setNeedsUpdateOfPrefersPointerLocked() }
                if !self.relative, let p = self.hoverPoint, let r = self.toRemote(p) { self.session.input([Input.move(r.x, r.y)]) }
                self.session.input([Input.button(name, down)])
            }
        }
        setNeedsUpdateOfPrefersPointerLocked()
    }

    private func mouseTouch(_ t: UITouch, _ e: UIEvent?, _ phase: UITouch.Phase) {
        let p = t.location(in: view)
        hoverPoint = p
        if !relative, let r = toRemote(p) { session.input([Input.move(r.x, r.y)], now: phase != .moved) }
        updateCursorOverlay(moved: phase == .moved)
        guard mice.isEmpty, session.canControl else { return }
        switch phase {
        case .began:
            let b = (e?.buttonMask.contains(.secondary) ?? false) ? "right" : "left"
            mouseButtonDown = b
            session.input([Input.button(b, true)])
        case .ended, .cancelled:
            if let b = mouseButtonDown { session.input([Input.button(b, false)]) }
            mouseButtonDown = nil
        default: break
        }
    }

    @objc private func hover(_ g: UIHoverGestureRecognizer) {
        switch g.state {
        case .began, .changed:
            let p = g.location(in: view)
            hoverPoint = p
            if session.phase == .live, !relative, session.canControl, let r = toRemote(p) {
                session.input([Input.move(r.x, r.y)], now: false)
            }
            updateCursorOverlay(moved: true)
        default:
            hoverPoint = nil
            updateCursorOverlay(moved: false)
        }
    }

    @objc private func scroll(_ g: UIPanGestureRecognizer) {
        guard session.phase == .live, session.canControl else { return }
        let t = g.translation(in: view)
        g.setTranslation(.zero, in: view)
        let dx = Int(-t.x * Gestures.wheelPerPx), dy = Int(t.y * Gestures.wheelPerPx)
        if dx != 0 || dy != 0 {
            if dy != 0 { cursorOverlay.notifyScroll(dy: dy) }
            session.input([Input.wheel(dx, dy)], now: false)
        }
    }

    func gestureRecognizer(_ g: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }

    func pointerInteraction(_ interaction: UIPointerInteraction, styleFor region: UIPointerRegion) -> UIPointerStyle? {
        session.phase == .live && !session.os.isPhone ? .hidden() : nil
    }

    // ───────────────────────────── 抽屉 & 扇形盘动作 ─────────────────────────────

    private func openDrawer() {
        releaseAllInputs()
        drawerView.open()
        updateEdgeVisibility()
        updateVirtualMouseVisibility()
    }

    private func isRadialActionEnabled(_ action: RadialAction) -> Bool {
        switch action {
        case .disconnect, .audio: return true
        case .keyboard, .pcKeyboard, .virtualMouse, .touchMode, .middleClick: return session.canControl
        case .privacy: return session.canControl && (session.privacyState?.usable == true)
        case .resetZoom: return zoom > 1.05
        }
    }

    private func showUnavailableRadialHint(_ action: RadialAction) {
        let key: String
        switch action {
        case .privacy: key = session.canControl ? "radial_unavailable_privacy" : "radial_unavailable_view_only"
        case .resetZoom: key = "radial_unavailable_zoom"
        default: key = "radial_unavailable_view_only"
        }
        app.show(L.t(key))
    }

    private func executeRadialAction(_ action: RadialAction) {
        switch action {
        case .disconnect:
            disconnect(confirm: true)
        case .keyboard:
            setKeyboardMode(ui.keyboardMode == .ime ? .closed : .ime)
        case .pcKeyboard:
            setKeyboardMode(ui.keyboardMode == .pcKeyboard ? .closed : .pcKeyboard)
        case .privacy:
            if let st = session.privacyState, st.usable, session.canControl {
                session.setPrivacy(!st.active)
            } else {
                showUnavailableRadialHint(action)
            }
        case .virtualMouse:
            app.settings.virtualMouseBar.toggle()
        case .touchMode:
            setMode(ui.effectiveMode == "touch" ? "trackpad" : "touch")
        case .audio:
            session.setAudio(!session.audioOn)
        case .resetZoom:
            fitScreen()
        case .middleClick:
            if session.canControl {
                cursorOverlay.addRippleAtCursor(kind: .middle)
                session.input([Input.button("middle", true), Input.button("middle", false)])
            } else {
                showUnavailableRadialHint(action)
            }
        }
    }

    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
        restoreFocus()
    }

    private func pickFiles() {
        releaseAllInputs()
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.item], asCopy: true)
        picker.allowsMultipleSelection = true
        picker.delegate = filePickerDelegate
        picker.presentationController?.delegate = self
        present(picker, animated: true)
    }

    private lazy var filePickerDelegate = FilePickerDelegate { [weak self] urls in
        guard let self else { return }
        ClipFiles.offer(urls, to: self.session)
    }

    private func openGamePage() {
        releaseAllInputs()
        let nav = UINavigationController(rootViewController: UIHostingController(
            rootView: GamePage(app: app, session: session, edit: { [weak self] l in
                self?.dismiss(animated: true) {
                    self?.editGame(l)
                }
            })
        ))
        nav.overrideUserInterfaceStyle = .dark
        nav.presentationController?.delegate = self
        present(nav, animated: true)
    }

    private func editGame(_ layout: GameLayout) {
        releaseAllInputs()
        game.isHidden = true
        let editor = GameEditor(app: app, original: layout, os: session.os, done: { [weak self] in
            guard let self else { return }
            self.dismiss(animated: true) {
                self.game.isHidden = self.keyboardHeight > 0 || self.ui.keyboardMode != .closed
                self.restoreFocus()
            }
        })
        let host = UIHostingController(rootView: editor)
        host.modalPresentationStyle = .overFullScreen
        host.view.backgroundColor = .clear
        host.overrideUserInterfaceStyle = .dark
        present(host, animated: true)
    }

    private func showTips() {
        releaseAllInputs()
        let mode: Gestures.Mode = gestures.mode
        let host = UIHostingController(rootView: GestureTips(mode: mode, os: session.os))
        host.overrideUserInterfaceStyle = .dark
        if let sheet = host.sheetPresentationController {
            sheet.detents = [.large()]
            sheet.prefersGrabberVisible = true
        }
        host.presentationController?.delegate = self
        present(host, animated: true)
    }

    func disconnect(confirm: Bool) {
        releaseAllInputs()
        guard confirm, session.phase == .live else {
            close()
            return
        }
        let a = UIAlertController(title: L.t("disconnect_title"), message: L.t("disconnect_text", session.hostName), preferredStyle: .alert)
        a.addAction(UIAlertAction(title: L.t("cancel"), style: .cancel) { [weak self] _ in self?.restoreFocus() })
        a.addAction(UIAlertAction(title: L.t("disconnect"), style: .destructive) { [weak self] _ in self?.close() })
        present(a, animated: true)
    }

    private func close() {
        releaseAllInputs()
        AppDelegate.orientationLock = .all
        app.closeSession()
    }
}

/// 底部键盘面板模式
enum KeyboardPanelMode: Equatable {
    case closed, ime, shortcuts, pcKeyboard
}

/// 远程画面上界面层的状态（SwiftUI 部分观察）
@Observable
final class SessionUIState {
    var hasVideo = false
    /// 菜单里选的操作方式（电脑）：trackpad / touch；nil = 按设置
    var mode: String?
    var effectiveMode = "trackpad"
    var keyboardMode: KeyboardPanelMode = .closed
    var isLandscape = false
    var imeKeyboardHeight: CGFloat = 0
    var zoomRatio: CGFloat = 1
    var viewportSize: CGSize = .zero
}

final class FilePickerDelegate: NSObject, UIDocumentPickerDelegate {
    let picked: ([URL]) -> Void
    init(_ f: @escaping ([URL]) -> Void) { picked = f }
    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) { picked(urls) }
}

/// 把远程画面（UIKit）全屏推出来、收回去（AppModel.showingSession 改了就调用）
enum SessionPresenter {
    static func sync(_ app: AppModel) {
        guard let root = UIApplication.shared.connectedScenes.compactMap({ ($0 as? UIWindowScene)?.keyWindow }).first?.rootViewController else { return }
        let current = findSession(root)
        if app.showingSession, let s = app.session {
            if current?.session === s { return }
            if let current { current.dismiss(animated: false) }
            let vc = SessionController(app: app, session: s)
            var host = root
            while let p = host.presentedViewController, !(p is SessionController) { host = p }
            host.present(vc, animated: true)
        } else if let current, !current.isBeingDismissed {
            current.presentingViewController?.dismiss(animated: true) {
                AppDelegate.orientationLock = .all
                UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first?.requestGeometryUpdate(.iOS(interfaceOrientations: .all)) { _ in }
            }
        }
    }

    private static func findSession(_ root: UIViewController) -> SessionController? {
        var v: UIViewController? = root
        while let c = v {
            if let s = c as? SessionController { return s }
            v = c.presentedViewController
        }
        return nil
    }
}
