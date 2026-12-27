import SwiftUI

extension GraphicsContext {
    /// 表针轴心与节拍配重的共用光源，保留状态色。
    func dialHub(at center: CGPoint, radius: CGFloat, tint: Color, opacity: Double = 1) {
        let disc = Path(ellipseIn: CGRect(x: center.x - radius, y: center.y - radius,
                                         width: radius * 2, height: radius * 2))
        fill(disc, with: .color(tint.opacity(opacity)))
        let light = CGPoint(x: center.x - radius * 0.33, y: center.y - radius * 0.4)
        let colors: [Color] = [.white.opacity(0.56 * opacity), .clear, .black.opacity(0.24 * opacity)]
        fill(disc, with: .radialGradient(Gradient(colors: colors), center: light, startRadius: 0, endRadius: radius * 1.45))
    }
}

// 材质局限在物体内，状态色与整套调音界面共用。
private enum Finish {
    case rosewood, koa, lacquer, goldBamboo, purpleBamboo, rootBamboo, steel
    static let pearl = rgb(0xFFE8BD)
    static let recess = rgb(0x28191E)

    static func rgb(_ hex: UInt32) -> Color {
        Color(red: Double(hex >> 16) / 255, green: Double((hex >> 8) & 255) / 255, blue: Double(hex & 255) / 255)
    }

    var colors: [UInt32] {
        switch self {
        case .rosewood: [0x41202A, 0x87422F, 0xA95D3E, 0x76352A, 0x54232A, 0x341C23]
        case .koa: [0x66331D, 0xB15D28, 0xE3984E, 0xBA642F, 0x8D4224, 0x532619]
        case .lacquer: [0x341D21, 0x72342F, 0x462329, 0x241922, 0x17141C, 0x532625]
        case .goldBamboo: [0x855022, 0xD99745, 0xFFE298, 0xEAB359, 0xBD752C, 0x72411B]
        case .purpleBamboo: [0x261925, 0x573440, 0x976060, 0x5D3440, 0x402433, 0x211725]
        case .rootBamboo: [0x6F391E, 0xC07F40, 0xF0C783, 0xCC9456, 0xAD6435, 0x5C301E]
        case .steel: [0x565368, 0xFFF8DD, 0xC8CBD3, 0x686C80, 0xF6EEE2, 0x787684]
        }
    }
}

private extension GraphicsContext {
    func material(_ shape: Path, _ finish: Finish, grain: Int = 0) {
        let b = shape.boundingRect
        let horizontal = finish == .lacquer
        let end = CGPoint(x: horizontal ? b.minX : b.maxX, y: horizontal || finish == .steel ? b.maxY : b.minY)
        fill(shape.offsetBy(dx: 0.7, dy: 1.5), with: .color(.black.opacity(0.19)))
        fill(shape, with: .linearGradient(Gradient(colors: finish.colors.map(Finish.rgb)), startPoint: b.origin, endPoint: end))
        guard grain > 0 else { return }
        var clipped = self
        clipped.clip(to: shape)
        func point(_ across: CGFloat, _ along: CGFloat) -> CGPoint {
            CGPoint(x: b.minX + b.width * (horizontal ? along : across),
                    y: b.minY + b.height * (horizontal ? across : along))
        }
        for i in 1...grain {
            let u = (CGFloat(i) + 0.32 * sin(CGFloat(i) * 3.7)) / CGFloat(grain + 1)
            let bend = 0.034 * sin(CGFloat(i) * 1.8)
            var fiber = Path()
            fiber.move(to: point(u, 0))
            fiber.addCurve(to: point(u + bend * 0.5, 1), control1: point(u + bend, 0.32), control2: point(u - bend, 0.67))
            clipped.stroke(fiber, with: .color(i % 3 == 0 ? Color.white.opacity(0.14) : .black.opacity(0.12)),
                           lineWidth: i % 4 == 0 ? 0.8 : 0.38)
        }
        clipped.stroke(shape, with: .color(Finish.pearl.opacity(0.42)), lineWidth: 3.4)
    }
}

private let pearl = Finish.pearl
private let recess = Finish.recess

/// 轮廓、引导与指法配色。
struct FigureInk {
    /// 线稿主描边。
    var line: Color
    /// 辅助线（对齐线、品丝、徽位）。
    var lineFaint: Color
    /// 墨色（闭孔、琴弦）。
    var ink: Color
    /// 弱墨色（未选中的琴弦、刻字）。
    var inkFaint: Color
    /// 线稿填充。
    var surface: Color
    /// 选中 / 实时命中。
    var accent: Color
    /// 已调准。
    var tuneIn: Color
    /// 背孔。
    var back: Color
}

/// 设计坐标 → 视图坐标的等比变换（居中放置）。
struct FigureTransform {
    let scale: CGFloat
    let origin: CGPoint

    init(fitting design: CGSize, in rect: CGRect) {
        scale = max(min(rect.width / design.width, rect.height / design.height), 0.01)
        origin = CGPoint(
            x: rect.minX + (rect.width - design.width * scale) / 2,
            y: rect.minY + (rect.height - design.height * scale) / 2
        )
    }

    func point(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
        CGPoint(x: origin.x + x * scale, y: origin.y + y * scale)
    }

    func point(_ p: CGPoint) -> CGPoint { point(p.x, p.y) }

    func design(_ p: CGPoint) -> CGPoint {
        CGPoint(x: (p.x - origin.x) / scale, y: (p.y - origin.y) / scale)
    }

    func path(_ build: (inout Path) -> Void) -> Path {
        var design = Path()
        build(&design)
        return design.applying(
            CGAffineTransform(translationX: origin.x, y: origin.y).scaledBy(x: scale, y: scale)
        )
    }
}

/// 弦的显示状态：已调准 > 实时命中 / 手动选中 > 常态。
enum FigureStringState {
    case idle
    case emphasized
    case inTune

    init(item: StringItemUi, selected: Bool) {
        if item.inTune && (item.active || selected) {
            self = .inTune
        } else if item.active || selected {
            self = .emphasized
        } else {
            self = .idle
        }
    }

    func color(_ ink: FigureInk) -> Color {
        switch self {
        case .idle: ink.inkFaint
        case .emphasized: ink.accent
        case .inTune: ink.tuneIn
        }
    }

    var isHighlighted: Bool { self != .idle }
}

// MARK: - 琴头

enum HeadstockSide: Sendable { case left, right }

struct HeadstockPeg: Identifiable, Sendable {
    /// 弦号（1 = 最细弦）。
    let stringNumber: Int
    /// 弦轴柱中心（设计坐标）。
    let post: CGPoint
    /// 旋钮所在侧；音高按钮与旋钮同侧，按弦轴自上而下的顺序排列。
    let keySide: HeadstockSide

    var id: Int { stringNumber }
}

/// 琴头线稿几何（设计坐标 100 × 160，琴枕在下、琴头朝上，正面视角）。
///
/// 弦从琴枕出发绕到弦轴柱内侧，同侧越靠近琴枕的弦轴接越外侧的弦，保证琴弦不交叉。
struct HeadstockLayout: Sendable {
    static let design = CGSize(width: 100, height: 160)
    static let nutY: CGFloat = 125
    static let postRadius: CGFloat = 2.6
    static let bushingRadius: CGFloat = 4.6
    static let leftKeyX: CGFloat = 6.5
    static let rightKeyX: CGFloat = 93.5
    static let keyHalfWidth: CGFloat = 4

    let pegs: [HeadstockPeg]
    /// 琴枕处各弦 x（自左向右，对应弦号 N…1）。
    let nutXs: [CGFloat]
    let neckHalfWidth: CGFloat
    let outline: @Sendable (inout Path) -> Void

    var stringCount: Int { nutXs.count }

    func nutX(stringNumber: Int) -> CGFloat {
        nutXs[stringCount - stringNumber]
    }

    func peg(stringNumber: Int) -> HeadstockPeg? {
        pegs.first { $0.stringNumber == stringNumber }
    }

    /// 弦绕上弦轴柱的位置：在弦轴柱朝向琴头中线的一侧。
    func attachPoint(_ peg: HeadstockPeg) -> CGPoint {
        let inward: CGFloat = peg.post.x < 50 ? 1 : -1
        return CGPoint(x: peg.post.x + inward * Self.postRadius, y: peg.post.y)
    }

    func keyCenter(_ peg: HeadstockPeg) -> CGPoint {
        CGPoint(x: peg.keySide == .left ? Self.leftKeyX : Self.rightKeyX, y: peg.post.y)
    }

    /// 旋钮朝外一侧的边缘中点：引线终点，贴在旋钮上。
    func keyOuterEdge(_ peg: HeadstockPeg) -> CGPoint {
        let center = keyCenter(peg)
        let outward: CGFloat = peg.keySide == .left ? -1 : 1
        return CGPoint(x: center.x + outward * Self.keyHalfWidth, y: center.y)
    }

    /// 点中弦轴、旋钮或琴弦时返回弦号。
    func hitString(at p: CGPoint) -> Int? {
        var best: (number: Int, distance: CGFloat)?
        func consider(_ number: Int, _ distance: CGFloat, limit: CGFloat) {
            guard distance <= limit else { return }
            if best == nil || distance < best!.distance { best = (number, distance) }
        }
        for peg in pegs {
            consider(peg.stringNumber, hypot(p.x - peg.post.x, p.y - peg.post.y), limit: 9)
            let key = keyCenter(peg)
            consider(peg.stringNumber, hypot(p.x - key.x, p.y - key.y), limit: 9)
            let nut = CGPoint(x: nutX(stringNumber: peg.stringNumber), y: Self.nutY)
            consider(
                peg.stringNumber,
                Self.distance(from: p, to: nut, attachPoint(peg)),
                limit: 3
            )
            if p.y > Self.nutY {
                consider(peg.stringNumber, abs(p.x - nut.x), limit: 2)
            }
        }
        return best?.number
    }

    private static func distance(from p: CGPoint, to a: CGPoint, _ b: CGPoint) -> CGFloat {
        let dx = b.x - a.x
        let dy = b.y - a.y
        let lengthSquared = dx * dx + dy * dy
        guard lengthSquared > 0 else { return hypot(p.x - a.x, p.y - a.y) }
        let t = min(max(((p.x - a.x) * dx + (p.y - a.y) * dy) / lengthSquared, 0), 1)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    private static func evenNut(count: Int, from: CGFloat, to: CGFloat) -> [CGFloat] {
        (0..<count).map { from + (to - from) * CGFloat($0) / CGFloat(count - 1) }
    }

    /// Gibson 式 3+3：低音侧自琴枕向上接 6、5、4 弦，高音侧接 1、2、3 弦。
    static let threePlusThree = HeadstockLayout(
        pegs: [
            HeadstockPeg(stringNumber: 6, post: CGPoint(x: 30, y: 96), keySide: .left),
            HeadstockPeg(stringNumber: 5, post: CGPoint(x: 30, y: 68), keySide: .left),
            HeadstockPeg(stringNumber: 4, post: CGPoint(x: 30, y: 40), keySide: .left),
            HeadstockPeg(stringNumber: 1, post: CGPoint(x: 70, y: 96), keySide: .right),
            HeadstockPeg(stringNumber: 2, post: CGPoint(x: 70, y: 68), keySide: .right),
            HeadstockPeg(stringNumber: 3, post: CGPoint(x: 70, y: 40), keySide: .right),
        ],
        nutXs: evenNut(count: 6, from: 40.5, to: 59.5),
        neckHalfWidth: 12,
        outline: { path in
            path.move(to: CGPoint(x: 37, y: 125))
            path.addCurve(to: CGPoint(x: 21, y: 106), control1: CGPoint(x: 35, y: 114), control2: CGPoint(x: 25, y: 112))
            path.addCurve(to: CGPoint(x: 20, y: 65), control1: CGPoint(x: 17, y: 101), control2: CGPoint(x: 20, y: 86))
            path.addLine(to: CGPoint(x: 15, y: 24))
            path.addQuadCurve(to: CGPoint(x: 16, y: 13), control: CGPoint(x: 12, y: 18))
            path.addCurve(to: CGPoint(x: 50, y: 6), control1: CGPoint(x: 27, y: 19), control2: CGPoint(x: 37, y: 10))
            path.addCurve(to: CGPoint(x: 84, y: 13), control1: CGPoint(x: 63, y: 10), control2: CGPoint(x: 73, y: 19))
            path.addQuadCurve(to: CGPoint(x: 85, y: 24), control: CGPoint(x: 88, y: 18))
            path.addLine(to: CGPoint(x: 80, y: 65))
            path.addCurve(to: CGPoint(x: 79, y: 106), control1: CGPoint(x: 80, y: 86), control2: CGPoint(x: 83, y: 101))
            path.addCurve(to: CGPoint(x: 63, y: 125), control1: CGPoint(x: 75, y: 112), control2: CGPoint(x: 65, y: 114))
            path.closeSubpath()
        }
    )

    /// Fender 式 6-in-line：弦轴全部在低音侧一列，6 弦最靠近琴枕，1 弦在最上方；
    /// 按钮同侧一列、与旋钮顺序一致。
    static let inline6 = HeadstockLayout(
        pegs: [6, 5, 4, 3, 2, 1].enumerated().map { offset, number in
            HeadstockPeg(
                stringNumber: number,
                post: CGPoint(x: 30, y: 112 - CGFloat(offset) * 18),
                keySide: .left
            )
        },
        nutXs: evenNut(count: 6, from: 40.5, to: 59.5),
        neckHalfWidth: 12,
        outline: { path in
            path.move(to: CGPoint(x: 37, y: 125))
            path.addQuadCurve(to: CGPoint(x: 20, y: 110), control: CGPoint(x: 21, y: 124))
            path.addLine(to: CGPoint(x: 20, y: 22))
            path.addQuadCurve(to: CGPoint(x: 35, y: 5), control: CGPoint(x: 20, y: 5))
            path.addCurve(to: CGPoint(x: 80, y: 28), control1: CGPoint(x: 52, y: 5), control2: CGPoint(x: 80, y: 10))
            path.addCurve(to: CGPoint(x: 56, y: 58), control1: CGPoint(x: 80, y: 47), control2: CGPoint(x: 58, y: 43))
            path.addCurve(to: CGPoint(x: 72, y: 93), control1: CGPoint(x: 54, y: 73), control2: CGPoint(x: 74, y: 81))
            path.addCurve(to: CGPoint(x: 63, y: 125), control1: CGPoint(x: 71, y: 104), control2: CGPoint(x: 61, y: 110))
            path.closeSubpath()
        }
    )

    /// 尤克里里 2+2：下排左 4 弦、右 1 弦，上排左 3 弦、右 2 弦。
    static let ukulele = HeadstockLayout(
        pegs: [
            HeadstockPeg(stringNumber: 4, post: CGPoint(x: 34, y: 96), keySide: .left),
            HeadstockPeg(stringNumber: 3, post: CGPoint(x: 34, y: 58), keySide: .left),
            HeadstockPeg(stringNumber: 1, post: CGPoint(x: 66, y: 96), keySide: .right),
            HeadstockPeg(stringNumber: 2, post: CGPoint(x: 66, y: 58), keySide: .right),
        ],
        nutXs: evenNut(count: 4, from: 43, to: 57),
        neckHalfWidth: 10,
        outline: { path in
            path.move(to: CGPoint(x: 39, y: 125))
            path.addCurve(to: CGPoint(x: 23, y: 95), control1: CGPoint(x: 36, y: 111), control2: CGPoint(x: 23, y: 113))
            path.addLine(to: CGPoint(x: 19, y: 43))
            path.addQuadCurve(to: CGPoint(x: 29, y: 32), control: CGPoint(x: 19, y: 32))
            path.addCurve(to: CGPoint(x: 50, y: 21), control1: CGPoint(x: 40, y: 32), control2: CGPoint(x: 40, y: 21))
            path.addCurve(to: CGPoint(x: 71, y: 32), control1: CGPoint(x: 60, y: 21), control2: CGPoint(x: 60, y: 32))
            path.addQuadCurve(to: CGPoint(x: 81, y: 43), control: CGPoint(x: 81, y: 32))
            path.addLine(to: CGPoint(x: 77, y: 95))
            path.addCurve(to: CGPoint(x: 61, y: 125), control1: CGPoint(x: 77, y: 113), control2: CGPoint(x: 64, y: 111))
            path.closeSubpath()
        }
    )

    static func layout(for figure: StringFigureKind) -> HeadstockLayout? {
        switch figure {
        case .headstock(.inline6): inline6
        case .headstock(.threePlusThree): threePlusThree
        case .ukuleleHeadstock: ukulele
        case .guqin, .none: nil
        }
    }
}

/// 琴头线稿：弦轴、旋钮与琴弦一一对应；点中弦轴、旋钮或琴弦即选中该弦。
struct HeadstockFigure: View {
    let layout: HeadstockLayout
    let strings: [StringItemUi]
    let selectedIndex: Int?
    let ink: FigureInk
    let transform: FigureTransform
    let onSelect: (Int) -> Void

    var body: some View {
        Canvas { ctx, _ in draw(ctx) }
            .contentShape(Rectangle())
            .gesture(
                SpatialTapGesture().onEnded { value in
                    if let number = layout.hitString(at: transform.design(value.location)) {
                        onSelect(number - 1)
                    }
                }
            )
            .accessibilityElement()
            .accessibilityLabel(accessibilityText)
    }

    private func state(of number: Int) -> FigureStringState {
        guard let item = strings[safe: number - 1] else { return .idle }
        return FigureStringState(item: item, selected: selectedIndex == number - 1)
    }

    private func draw(_ ctx: GraphicsContext) {
        let t = transform
        let s = t.scale
        let nutY = HeadstockLayout.nutY
        let neckLeft = 50 - layout.neckHalfWidth
        let neckRight = 50 + layout.neckHalfWidth
        let lineWidth = max(1.2, s * 0.8)

        let neck = t.path { p in
            p.addRect(CGRect(x: neckLeft, y: nutY, width: neckRight - neckLeft, height: 160 - nutY))
        }
        ctx.material(neck, .lacquer, grain: 10)
        ctx.stroke(neck, with: .color(ink.line), lineWidth: lineWidth)
        let fret = t.path { p in
            p.move(to: CGPoint(x: neckLeft, y: 148))
            p.addLine(to: CGPoint(x: neckRight, y: 148))
        }
        ctx.stroke(fret, with: .color(pearl.opacity(0.65)), lineWidth: max(1, s * 0.6))

        // 旋钮与轴杆先画，琴头填充会盖住轴杆在琴头内的部分。
        for peg in layout.pegs {
            let state = state(of: peg.stringNumber)
            let key = layout.keyCenter(peg)
            let side: CGFloat = peg.keySide == .left ? 1 : -1
            let shaft = t.path { p in
                p.addRoundedRect(in: CGRect(x: min(key.x, peg.post.x), y: key.y - 1.8,
                                            width: abs(key.x - peg.post.x), height: 3.6),
                                 cornerSize: CGSize(width: 0.9, height: 0.9))
                p.addRoundedRect(in: CGRect(x: key.x + side * 7 - 1.6, y: key.y - 3, width: 3.2, height: 6),
                                 cornerSize: CGSize(width: 0.7, height: 0.7))
            }
            ctx.material(shaft, .steel)
            let knob = t.path { p in
                func point(_ u: CGFloat, _ v: CGFloat) -> CGPoint { CGPoint(x: key.x + u * side, y: key.y + v) }
                p.move(to: point(-4, -5))
                p.addQuadCurve(to: point(3, -6), control: point(-3, -9))
                p.addQuadCurve(to: point(3, 6), control: point(6, 0))
                p.addQuadCurve(to: point(-4, 5), control: point(-3, 9))
                p.closeSubpath()
            }
            ctx.material(knob, .steel)
            ctx.stroke(
                knob,
                with: .color(state.isHighlighted ? state.color(ink) : ink.line),
                lineWidth: state.isHighlighted ? max(1.6, s * 1.1) : lineWidth
            )
        }

        let head = t.path(layout.outline)
        ctx.fill(head.offsetBy(dx: s * 0.8, dy: s * 2.4), with: .color(recess))
        ctx.material(head, layout.stringCount == 4 ? .koa : .rosewood, grain: 30)
        ctx.stroke(head, with: .color(recess), style: StrokeStyle(lineWidth: lineWidth * 0.65, lineJoin: .round))
        let y: CGFloat = layout.stringCount == 4 ? 44 : 26
        let x: CGFloat = layout.pegs.allSatisfy { $0.keySide == .left } ? 51 : 50
        let inlay = t.path { p in
            p.move(to: CGPoint(x: x, y: y - 5))
            p.addLine(to: CGPoint(x: x + 3, y: y))
            p.addLine(to: CGPoint(x: x, y: y + 5))
            p.addLine(to: CGPoint(x: x - 3, y: y))
            p.closeSubpath()
            p.addEllipse(in: CGRect(x: x - 7, y: y - 1, width: 2, height: 2))
            p.addEllipse(in: CGRect(x: x + 5, y: y - 1, width: 2, height: 2))
        }
        ctx.fill(inlay, with: .color(pearl))

        let nut = t.path { p in
            p.addRoundedRect(
                in: CGRect(x: neckLeft - 1, y: nutY - 3, width: neckRight - neckLeft + 2, height: 3),
                cornerSize: CGSize(width: 1, height: 1)
            )
        }
        ctx.fill(nut, with: .color(pearl))

        // 常态弦先画，高亮弦后画，避免被相邻弦压住。
        let ordered = layout.pegs.sorted { state(of: $0.stringNumber).isHighlighted == false && state(of: $1.stringNumber).isHighlighted }
        for peg in ordered {
            let state = state(of: peg.stringNumber)
            let x = layout.nutX(stringNumber: peg.stringNumber)
            let gauge = 0.7 + CGFloat(peg.stringNumber - 1) / CGFloat(max(layout.stringCount - 1, 1)) * 0.9
            let string = t.path { p in
                p.move(to: CGPoint(x: x, y: 160))
                p.addLine(to: CGPoint(x: x, y: nutY))
                p.addLine(to: layout.attachPoint(peg))
            }
            ctx.stroke(string, with: .color(.black.opacity(0.6)), lineWidth: gauge + 1)
            if state.isHighlighted {
                ctx.stroke(string, with: .color(state.color(ink).opacity(0.22)), lineWidth: gauge + 6)
            }
            ctx.stroke(
                string,
                with: .color(state.isHighlighted ? state.color(ink) : pearl),
                style: StrokeStyle(lineWidth: state.isHighlighted ? gauge + 1.4 : gauge, lineCap: .round, lineJoin: .round)
            )
        }

        for peg in layout.pegs {
            let state = state(of: peg.stringNumber)
            let r = HeadstockLayout.bushingRadius
            let bushing = t.path { p in
                p.addEllipse(in: CGRect(x: peg.post.x - r, y: peg.post.y - r, width: r * 2, height: r * 2))
            }
            ctx.material(bushing, .steel)
            ctx.stroke(bushing, with: .color(state.isHighlighted ? state.color(ink) : ink.line), lineWidth: lineWidth)
            let pr = HeadstockLayout.postRadius
            let post = t.path { p in
                p.addEllipse(in: CGRect(x: peg.post.x - pr, y: peg.post.y - pr, width: pr * 2, height: pr * 2))
            }
            ctx.fill(post, with: .color(state.isHighlighted ? state.color(ink) : recess))
            let glint = CGRect(x: peg.post.x - r * 0.31, y: peg.post.y - r * 0.36, width: r * 0.34, height: r * 0.34)
            ctx.fill(t.path { $0.addEllipse(in: glint) }, with: .color(.white.opacity(0.82)))
        }
    }

    private var accessibilityText: String {
        let parts = layout.pegs
            .sorted { $0.stringNumber < $1.stringNumber }
            .compactMap { peg -> String? in
                guard let item = strings[safe: peg.stringNumber - 1] else { return nil }
                let side = peg.keySide == .left ? "左侧" : "右侧"
                return "\(peg.stringNumber)弦\(item.noteName)在\(side)弦轴"
            }
        return "琴头弦轴对应，" + parts.joined(separator: "，")
    }
}

/// 同侧按钮的纵向中心：尽量贴近各自弦轴高度（`ideal`），相邻中心至少相隔 `spacing`。
/// 会相撞的按钮合并成簇并以簇内理想高度均值居中；整体限制在 `minY...maxY`，
/// 空间不足时均匀压缩间距。返回值与 `ideal` 顺序一致。
func spreadCenters(_ ideal: [CGFloat], spacing: CGFloat, minY: CGFloat, maxY: CGFloat) -> [CGFloat] {
    let n = ideal.count
    guard n > 0 else { return [] }
    let step = n > 1 ? max(0, min(spacing, (maxY - minY) / CGFloat(n - 1))) : 0
    let order = ideal.indices.sorted { ideal[$0] < ideal[$1] }

    var clusters: [(count: Int, sum: CGFloat)] = []
    func top(_ c: (count: Int, sum: CGFloat)) -> CGFloat {
        c.sum / CGFloat(c.count) - CGFloat(c.count - 1) * step / 2
    }
    for index in order {
        clusters.append((1, ideal[index]))
        while clusters.count >= 2 {
            let upper = clusters[clusters.count - 2]
            let lower = clusters[clusters.count - 1]
            if top(upper) + CGFloat(upper.count) * step <= top(lower) { break }
            clusters.removeLast()
            clusters[clusters.count - 1] = (upper.count + lower.count, upper.sum + lower.sum)
        }
    }

    var sorted: [CGFloat] = []
    sorted.reserveCapacity(n)
    for cluster in clusters {
        for j in 0..<cluster.count { sorted.append(top(cluster) + CGFloat(j) * step) }
    }
    for i in 0..<n {
        sorted[i] = max(sorted[i], i == 0 ? minY : sorted[i - 1] + step)
    }
    for i in stride(from: n - 1, through: 0, by: -1) {
        sorted[i] = min(sorted[i], i == n - 1 ? maxY : sorted[i + 1] - step)
    }

    var result = [CGFloat](repeating: 0, count: n)
    for (rank, index) in order.enumerated() { result[index] = sorted[rank] }
    return result
}

/// 选中按钮最上层，其次是自动识别到的弦；重叠时不会被相邻按钮遮住。
func headstockButtonZIndex(selected: Bool, active: Bool) -> Double {
    selected ? 2 : (active ? 1 : 0)
}

/// 琴头 + 音高按钮：按钮与旋钮同侧、顺序一致且互不重叠，虚线引到旋钮外缘并以圆点收尾；
/// 同侧按钮过多时自动压低按钮高度。
struct HeadstockPanel<StringButtonView: View>: View {
    let layout: HeadstockLayout
    let strings: [StringItemUi]
    let selectedIndex: Int?
    let ink: FigureInk
    let buttonSize: CGSize
    let onSelect: (Int) -> Void
    @ViewBuilder let button: (StringItemUi) -> StringButtonView

    private let gap: CGFloat = 6

    var body: some View {
        GeometryReader { geometry in
            let size = geometry.size
            let columnWidth = buttonSize.width + gap
            let hasLeft = layout.pegs.contains { $0.keySide == .left }
            let hasRight = layout.pegs.contains { $0.keySide == .right }
            let figureLeft = hasLeft ? columnWidth : 0
            let figureRight = hasRight ? size.width - columnWidth : size.width
            let figureRect = CGRect(
                x: figureLeft,
                y: 0,
                width: max(figureRight - figureLeft, 1),
                height: size.height
            )
            let buttonHeight = fittedButtonHeight(height: size.height)
            let t = FigureTransform(fitting: HeadstockLayout.design, in: figureRect)
            let leftX = max(buttonSize.width / 2, t.point(0, 0).x - gap - buttonSize.width / 2)
            let rightX = min(
                size.width - buttonSize.width / 2,
                t.point(HeadstockLayout.design.width, 0).x + gap + buttonSize.width / 2
            )
            let ys = buttonYs(t: t, height: size.height, buttonHeight: buttonHeight)

            ZStack(alignment: .topLeading) {
                guides(t: t, leftX: leftX, rightX: rightX, ys: ys)
                HeadstockFigure(
                    layout: layout,
                    strings: strings,
                    selectedIndex: selectedIndex,
                    ink: ink,
                    transform: t,
                    onSelect: onSelect
                )
                .frame(width: size.width, height: size.height)

                ForEach(layout.pegs) { peg in
                    if let item = strings[safe: peg.stringNumber - 1] {
                        button(item)
                            .frame(width: buttonSize.width, height: buttonHeight)
                            .position(
                                x: peg.keySide == .left ? leftX : rightX,
                                y: ys[peg.stringNumber] ?? t.point(peg.post).y
                            )
                            .zIndex(headstockButtonZIndex(
                                selected: selectedIndex == peg.stringNumber - 1,
                                active: item.active
                            ))
                    }
                }
            }
        }
    }

    /// 同侧按钮放不下时压低高度（不低于 30pt），保证一列按钮互不重叠。
    private func fittedButtonHeight(height: CGFloat) -> CGFloat {
        let perSide = max(
            layout.pegs.filter { $0.keySide == .left }.count,
            layout.pegs.filter { $0.keySide == .right }.count,
            1
        )
        let fit = (height - CGFloat(perSide - 1) * 4) / CGFloat(perSide)
        return max(min(buttonSize.height, fit), 30)
    }

    /// 弦号 → 按钮中心 y；左右两列各自排开。
    private func buttonYs(t: FigureTransform, height: CGFloat, buttonHeight: CGFloat) -> [Int: CGFloat] {
        var result: [Int: CGFloat] = [:]
        for side in [HeadstockSide.left, .right] {
            let pegs = layout.pegs.filter { $0.keySide == side }
            let ys = spreadCenters(
                pegs.map { t.point($0.post).y },
                spacing: buttonHeight + 4,
                minY: buttonHeight / 2,
                maxY: max(height - buttonHeight / 2, buttonHeight / 2)
            )
            for (peg, y) in zip(pegs, ys) { result[peg.stringNumber] = y }
        }
        return result
    }

    private func guides(t: FigureTransform, leftX: CGFloat, rightX: CGFloat, ys: [Int: CGFloat]) -> some View {
        Canvas { ctx, size in
            for peg in layout.pegs {
                guard let item = strings[safe: peg.stringNumber - 1] else { continue }
                let state = FigureStringState(item: item, selected: selectedIndex == peg.stringNumber - 1)
                let y = ys[peg.stringNumber] ?? t.point(peg.post).y
                let startX = peg.keySide == .left
                    ? leftX + buttonSize.width / 2
                    : rightX - buttonSize.width / 2
                let end = t.point(layout.keyOuterEdge(peg))
                let color = state.isHighlighted ? state.color(ink) : ink.line.opacity(0.55)
                var path = Path()
                path.move(to: CGPoint(x: startX, y: y))
                path.addLine(to: CGPoint(x: startX + (end.x - startX) * 0.35, y: y))
                path.addLine(to: end)
                ctx.stroke(
                    path,
                    with: .color(color),
                    style: StrokeStyle(lineWidth: state.isHighlighted ? 1.5 : 1, dash: [3, 2.5])
                )
                let r: CGFloat = state.isHighlighted ? 2.6 : 2
                ctx.fill(
                    Path(ellipseIn: CGRect(x: end.x - r, y: end.y - r, width: r * 2, height: r * 2)),
                    with: .color(color)
                )
            }
        }
        .allowsHitTesting(false)
    }
}

// MARK: - 古琴

/// 古琴俯视线稿几何（设计坐标 300 × 80）：琴首（岳山）在右、琴尾（龙龈）在左，
/// 一弦在上（离演奏者最远），徽位沿近身一侧。
enum GuqinGeometry {
    static let design = CGSize(width: 300, height: 80)
    static let bridgeX: CGFloat = 266
    static let tailX: CGFloat = 11
    /// 十三徽相对有效弦长（自岳山量起）的位置。
    static let huiFractions: [CGFloat] = [
        1.0 / 8, 1.0 / 6, 1.0 / 5, 1.0 / 4, 1.0 / 3, 2.0 / 5, 1.0 / 2,
        3.0 / 5, 2.0 / 3, 3.0 / 4, 4.0 / 5, 5.0 / 6, 7.0 / 8,
    ]

    static func stringY(_ index: Int, count: Int, x: CGFloat) -> CGFloat {
        let step = CGFloat(index) / CGFloat(max(count - 1, 1))
        let atBridge = 20 + 36 * step
        let atTail = 28 + 24 * step
        let progress = min(max((x - tailX) / (bridgeX - tailX), 0), 1)
        return atTail + (atBridge - atTail) * progress
    }

    static func huiX(_ fraction: CGFloat) -> CGFloat {
        bridgeX - fraction * (bridgeX - tailX)
    }

    static func huiY(x: CGFloat) -> CGFloat {
        x < 70 ? 62 + 5 * (x - 4) / 66 - 3.4 : 63.6
    }

    static func nearestString(to p: CGPoint, count: Int) -> Int? {
        guard count > 0, p.x >= 0, p.x <= design.width, p.y >= 0, p.y <= design.height else {
            return nil
        }
        return (0..<count).min {
            abs(stringY($0, count: count, x: p.x) - p.y) < abs(stringY($1, count: count, x: p.x) - p.y)
        }
    }

    /// 仲尼式：项、腰各有一处方折内收。
    static func outline(_ path: inout Path) {
        path.move(to: CGPoint(x: 5, y: 17))
        path.addLine(to: CGPoint(x: 62, y: 11))
        path.addQuadCurve(to: CGPoint(x: 69, y: 16), control: CGPoint(x: 67, y: 11))
        path.addLine(to: CGPoint(x: 86, y: 16))
        path.addLine(to: CGPoint(x: 88, y: 10))
        path.addLine(to: CGPoint(x: 233, y: 7))
        path.addQuadCurve(to: CGPoint(x: 248, y: 15), control: CGPoint(x: 244, y: 7))
        path.addLine(to: CGPoint(x: 257, y: 15))
        path.addLine(to: CGPoint(x: 261, y: 7))
        path.addLine(to: CGPoint(x: 290, y: 7))
        path.addQuadCurve(to: CGPoint(x: 298, y: 18), control: CGPoint(x: 298, y: 7))
        path.addLine(to: CGPoint(x: 298, y: 62))
        path.addQuadCurve(to: CGPoint(x: 290, y: 73), control: CGPoint(x: 298, y: 73))
        path.addLine(to: CGPoint(x: 261, y: 73))
        path.addLine(to: CGPoint(x: 257, y: 65))
        path.addLine(to: CGPoint(x: 248, y: 65))
        path.addQuadCurve(to: CGPoint(x: 233, y: 73), control: CGPoint(x: 244, y: 73))
        path.addLine(to: CGPoint(x: 88, y: 70))
        path.addLine(to: CGPoint(x: 86, y: 65))
        path.addLine(to: CGPoint(x: 69, y: 65))
        path.addQuadCurve(to: CGPoint(x: 62, y: 69), control: CGPoint(x: 67, y: 69))
        path.addLine(to: CGPoint(x: 5, y: 63))
        path.addQuadCurve(to: CGPoint(x: 1, y: 59), control: CGPoint(x: 1, y: 63))
        path.addLine(to: CGPoint(x: 1, y: 21))
        path.addQuadCurve(to: CGPoint(x: 5, y: 17), control: CGPoint(x: 1, y: 17))
        path.closeSubpath()
    }
}

/// 古琴图：当前弦加粗高亮；点按或沿琴面滑动即选中最近的弦。
struct GuqinFigure: View {
    let strings: [StringItemUi]
    let selectedIndex: Int?
    let ink: FigureInk
    let onSelect: (Int) -> Void
    @State private var dragIndex: Int?

    var body: some View {
        GeometryReader { geometry in
            let t = FigureTransform(
                fitting: GuqinGeometry.design,
                in: CGRect(origin: .zero, size: geometry.size)
            )
            Canvas { ctx, _ in draw(ctx, t: t) }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            guard let index = GuqinGeometry.nearestString(
                                to: t.design(value.location),
                                count: strings.count
                            ), index != dragIndex else { return }
                            dragIndex = index
                            onSelect(index)
                        }
                        .onEnded { _ in dragIndex = nil }
                )
        }
        .accessibilityElement()
        .accessibilityLabel("古琴七弦")
        .accessibilityValue(accessibilityValue)
        .accessibilityAdjustableAction { direction in
            let current = selectedIndex ?? strings.firstIndex(where: \.active) ?? 0
            let next = direction == .increment ? current + 1 : current - 1
            if strings.indices.contains(next) { onSelect(next) }
        }
    }

    private var accessibilityValue: String {
        guard let index = selectedIndex ?? strings.firstIndex(where: \.active),
              let item = strings[safe: index]
        else { return "未选中" }
        return "\(item.index)弦 \(item.noteName)"
    }

    private func draw(_ ctx: GraphicsContext, t: FigureTransform) {
        let s = t.scale
        let lineWidth = max(1.2, s * 1.0)
        let body = t.path(GuqinGeometry.outline)
        ctx.fill(body.offsetBy(dx: 0, dy: s * 4), with: .color(recess))
        ctx.material(body, .lacquer, grain: 19)
        var rim = ctx
        rim.clip(to: body)
        rim.stroke(body, with: .color(pearl.opacity(0.40)), lineWidth: s * 2.4)
        ctx.stroke(body, with: .color(ink.line), style: StrokeStyle(lineWidth: lineWidth * 1.2, lineJoin: .round))

        let bridge = t.path { p in
            p.move(to: CGPoint(x: 262, y: 11))
            p.addQuadCurve(to: CGPoint(x: 271, y: 13), control: CGPoint(x: 269, y: 7))
            p.addQuadCurve(to: CGPoint(x: 271, y: 67), control: CGPoint(x: 268, y: 40))
            p.addQuadCurve(to: CGPoint(x: 262, y: 69), control: CGPoint(x: 269, y: 73))
            p.addQuadCurve(to: CGPoint(x: 262, y: 11), control: CGPoint(x: 265, y: 40))
            p.closeSubpath()
        }
        ctx.material(bridge, .koa)
        ctx.stroke(bridge, with: .color(ink.line), lineWidth: lineWidth)
        let tail = t.path { p in
            p.addRoundedRect(
                in: CGRect(x: GuqinGeometry.tailX - 3, y: 23, width: 3.5, height: 34),
                cornerSize: CGSize(width: 1.5, height: 1.5)
            )
        }
        ctx.stroke(tail, with: .color(ink.line), lineWidth: lineWidth)

        for (index, fraction) in GuqinGeometry.huiFractions.enumerated() {
            let x = GuqinGeometry.huiX(fraction)
            let r: CGFloat = index == 6 ? 1.9 : 1.25
            let hui = t.path { p in
                p.addEllipse(in: CGRect(x: x - r, y: GuqinGeometry.huiY(x: x) - r, width: r * 2, height: r * 2))
            }
            ctx.fill(hui, with: .color(pearl))
        }

        let count = strings.count
        let states = strings.enumerated().map { index, item in
            FigureStringState(item: item, selected: selectedIndex == index)
        }
        let drawOrder = states.indices.sorted { !states[$0].isHighlighted && states[$1].isHighlighted }
        for index in drawOrder {
            let state = states[index]
            let gauge = 2.1 - CGFloat(index) * 0.19
            let from = CGPoint(x: GuqinGeometry.tailX, y: GuqinGeometry.stringY(index, count: count, x: GuqinGeometry.tailX))
            let to = CGPoint(x: GuqinGeometry.bridgeX + 7, y: GuqinGeometry.stringY(index, count: count, x: GuqinGeometry.bridgeX))
            let string = t.path { p in
                p.move(to: from)
                p.addLine(to: to)
            }
            if state.isHighlighted {
                ctx.stroke(string, with: .color(state.color(ink).opacity(0.2)), lineWidth: gauge + 7)
                ctx.stroke(string, with: .color(state.color(ink)), style: StrokeStyle(lineWidth: gauge + 1.8, lineCap: .round))
            } else {
                ctx.stroke(string, with: .color(pearl.opacity(0.86)), style: StrokeStyle(lineWidth: gauge, lineCap: .round))
            }
            let label = Text("\(index + 1)")
                .font(.system(size: max(8, 7 * s), weight: state.isHighlighted ? .bold : .medium))
                .foregroundColor(state.isHighlighted ? state.color(ink) : pearl)
            ctx.draw(label, at: t.point(283, to.y), anchor: .center)
        }
    }
}

// MARK: - 管乐

enum WindFigureGeometry {
    private static let shakuhachiHoles: [CGFloat] = [0.78, 0.68, 0.57, 0.47, 0.36]

    static func outletFraction(_ kind: WindFigureKind) -> CGFloat {
        switch kind {
        case .xiao: 0.93
        case .dizi: 0.91
        case .shakuhachi: 0.92
        case .ocarina, .xun: 0.5
        }
    }

    /// 孔心的归一化纵坐标；`holeIndex == nil` 表示筒音（出音口）。
    static func fraction(_ kind: WindFigureKind, holeIndex: Int?, holeCount: Int) -> CGFloat {
        guard let holeIndex, holeCount > 0 else { return outletFraction(kind) }
        let index = min(max(holeIndex, 0), holeCount - 1)
        switch kind {
        case .shakuhachi where holeCount == shakuhachiHoles.count:
            return shakuhachiHoles[index]
        default:
            guard holeCount > 1 else { return 0.5 }
            let progress = CGFloat(holeCount - 1 - index) / CGFloat(holeCount - 1)
            return 0.22 + (0.77 - 0.22) * progress
        }
    }

    static func centerY(_ kind: WindFigureKind, holeIndex: Int?, holeCount: Int, height: CGFloat) -> CGFloat {
        height * fraction(kind, holeIndex: holeIndex, holeCount: holeCount)
    }
}

/// 设计画布与指孔用同一变换。竖管的高度跟随指法表，横笛与容器笛等比缩放。
private struct WindArt {
    let kind: WindFigureKind
    let size: CGSize
    let sx: CGFloat
    let sy: CGFloat
    let origin: CGPoint

    init(_ kind: WindFigureKind, _ size: CGSize) {
        self.kind = kind
        self.size = size
        let design: CGSize = switch kind {
        case .ocarina: CGSize(width: 320, height: 263)
        case .xun: CGSize(width: 220, height: 275)
        case .dizi: CGSize(width: 640, height: 120)
        default: CGSize(width: 100, height: 400)
        }
        let fit = min(size.width / design.width, size.height / design.height)
        sx = kind == .shakuhachi ? min(fit * 0.88, size.width / 100) : fit
        sy = kind.wide ? fit : size.height / 400
        origin = CGPoint(x: (size.width - design.width * sx) / 2, y: (size.height - design.height * sy) / 2)
    }

    private var ports: [(CGFloat, CGFloat, CGFloat)] {
        switch kind {
        case .ocarina: [
            (34, 49, 9),
            (68, 42, 11),
            (101, 32, 11),
            (128, 68, 12),
            (74, 65, 6),
            (162, 65, 11),
            (193, 50, 10),
            (223, 39, 10),
            (255, 40, 8),
            (185, 29, 6),
            (106, 240, 11),
            (211, 240, 11),
        ]
        case .xun: [
            (82, 174, 11),
            (80, 144, 11),
            (68, 114, 11),
            (54, 86, 10),
            (138, 174, 11),
            (140, 144, 11),
            (152, 114, 11),
            (166, 86, 10),
            (80, 250, 10),
            (140, 250, 10),
        ]
        case .dizi: [
            (491, 41, 11),
            (457, 41, 11),
            (423, 41, 11),
            (355, 41, 11),
            (321, 41, 11),
            (287, 41, 10),
        ]
        default: []
        }
    }

    func port(_ index: Int, _ count: Int, _ back: Bool) -> (CGPoint, CGFloat)? {
        if kind.wide {
            let points = ports
            guard points.indices.contains(index) else { return nil }
            let (x, y, radius) = points[index]
            return (CGPoint(x: origin.x + x * sx, y: origin.y + y * sy), radius * sx)
        }
        let x: CGFloat = back ? 87 : (index == 0 && kind == .xiao ? 46 : 50)
        let y = WindFigureGeometry.centerY(kind, holeIndex: index, holeCount: count, height: size.height)
        return (CGPoint(x: origin.x + x * sx, y: y), 9 * sx)
    }

    func paint(_ canvas: GraphicsContext) {
        guard sx > 0, sy > 0 else { return }
        var ctx = canvas
        ctx.translateBy(x: origin.x, y: origin.y)
        ctx.scaleBy(x: sx, y: sy)
        WindSurface(ctx: ctx, kind: kind).paint()
    }
}

private struct WindSurface {
    let ctx: GraphicsContext
    let kind: WindFigureKind
    func paint() {
        switch kind {
        case .ocarina: ocarina()
        case .xun: xun()
        case .dizi: dizi()
        case .xiao: xiao()
        case .shakuhachi: shakuhachi()
        }
    }

    private let BAMBOO: [UInt32] = [0x743815, 0xDB852C, 0xFFDF89, 0xE6A348, 0xA54A19, 0x603117]
    private let BONE: [UInt32] = [0xB89668, 0xF5DFB1, 0xFFFFEC, 0xEBD2A7, 0xAA7954]
    private let BRONZE: [UInt32] = [0x562A15, 0xE39928, 0xFFF6AB, 0xBD742A, 0x643315]
    private let SILVER: [UInt32] = [0x584F4B, 0xEDEDEA, 0xA89889, 0xFFFFEE, 0x746564]
    private let HORN: [UInt32] = [0x130E14, 0x36242A, 0x705553, 0x2D1822, 0x0D0B13]
    private let PURPLE: [UInt32] = [0x1A111F, 0x54313E, 0x895348, 0x4B2937, 0x271A2A, 0x140F17]
    private let ROOT: [UInt32] = [0x5A2B12, 0xCA8540, 0xFDE1A0, 0xE0AD66, 0xA16530, 0x633520]

    private func contour(_ x: Int, _ y: Int, _ c: Int...) -> Path {
        var p = Path()
        p.move(to: CGPoint(x: x, y: y))
        for i in stride(from: 0, to: c.count, by: 6) {
            p.addCurve(to: CGPoint(x: c[i+4], y: c[i+5]), control1: CGPoint(x: c[i], y: c[i+1]),
                       control2: CGPoint(x: c[i+2], y: c[i+3]))
        }
        return p
    }

    private func stroke(_ path: Path, _ color: UInt32, _ width: Int) {
        ctx.stroke(path, with: .color(Finish.rgb(color)), style: StrokeStyle(lineWidth: CGFloat(width), lineCap: .round))
    }

    private func fill(_ path: Path, _ color: UInt32) {
        ctx.fill(path, with: .color(Finish.rgb(color)))
    }

    private func oval(_ x: Int, _ y: Int, _ rx: Int, _ ry: Int, _ color: UInt32) {
        fill(Path(ellipseIn: CGRect(x: x-rx, y: y-ry, width: rx*2, height: ry*2)), color)
    }

    private func line(_ x: Int, _ y: Int, _ u: Int, _ v: Int, _ color: UInt32, _ width: Int) {
        var p = Path()
        p.move(to: CGPoint(x: x, y: y))
        p.addLine(to: CGPoint(x: u, y: v))
        stroke(p, color, width)
    }

    private func band(_ x: Int, _ y: Int, _ w: Int, _ h: Int, _ stops: [UInt32]) {
        let rect = CGRect(x: x, y: y, width: w, height: h)
        let end = kind == .dizi ? CGPoint(x: x, y: y+h) : CGPoint(x: x+w, y: y)
        let path = Path(roundedRect: rect, cornerRadius: min(3, CGFloat(min(w,h)) / 2))
        let longTube = w > 300 || h > 300
        if longTube {
            ctx.fill(path.offsetBy(dx: 2, dy: 4), with: .color(Finish.recess.opacity(0.2)))
        }
        ctx.fill(path, with: .linearGradient(Gradient(colors: stops.map(Finish.rgb)), startPoint: rect.origin, endPoint: end))
        guard longTube else { return }
        func point(_ t: CGFloat, _ v: CGFloat) -> CGPoint {
            CGPoint(x: rect.minX + (w > h ? t : v), y: rect.minY + (w > h ? v : t))
        }
        for i in 1...23 {
            let u = CGFloat(i * min(w, h)) / 24
            let a = CGFloat(i * 59 % 190)
            let b = a + 120 + CGFloat(i * 79 % 60)
            var grain = Path()
            grain.move(to: point(a, u))
            grain.addLine(to: point(b, u + 0.7))
            let tint = i % 3 == 0 ? Finish.pearl.opacity(0.18) : Finish.recess.opacity(0.17)
            ctx.stroke(grain, with: .color(tint), lineWidth: 0.7)
        }
    }

    private func shell(_ path: Path, _ x: Int, _ y: Int, _ r: Int, _ colors: UInt32...) {
        let gradient = Gradient(colors: colors.map(Finish.rgb))
        ctx.fill(path.offsetBy(dx: 2, dy: 4), with: .color(Finish.recess.opacity(0.18)))
        ctx.fill(path, with: .radialGradient(gradient, center: CGPoint(x: x, y: y), startRadius: 0, endRadius: CGFloat(r)))
        var clipped = ctx
        clipped.clip(to: path)
        clipped.stroke(path, with: .color(Finish.pearl.opacity(0.32)), lineWidth: 5)
        if kind == .xun {
            for i in 1...520 {
                let dot = CGRect(x: i * 53 % 191, y: i * i % 223, width: 2, height: 2)
                let tint = i % 3 == 0 ? Finish.pearl.opacity(0.18) : Finish.recess.opacity(0.13)
                clipped.fill(Path(ellipseIn: dot), with: .color(tint))
            }
        }
    }

    private func cane(_ path: Path) {
        let gradient = Gradient(colors: ROOT.map(Finish.rgb))
        ctx.fill(path, with: .linearGradient(gradient, startPoint: CGPoint(x: 26, y: 0), endPoint: CGPoint(x: 74, y: 0)))
        var clipped = ctx
        clipped.clip(to: path)
        for i in 1...100 {
            let dot = CGRect(x: 27 + i * 11 % 45, y: i * i % 397, width: 2, height: 4)
            clipped.fill(Path(ellipseIn: dot), with: .color(Finish.recess.opacity(0.2)))
        }
    }

    private func wash(_ path: Path, _ x: Int, _ y: Int, _ u: Int, _ v: Int, _ colors: UInt32...) {
        ctx.fill(path, with: .linearGradient(Gradient(colors: colors.map(Finish.rgb)),
                                             startPoint: CGPoint(x: x, y: y), endPoint: CGPoint(x: u, y: v)))
    }

    private func porcelain(_ body: Path) {
        for i in 1...8 {
            ctx.fill(body.offsetBy(dx: CGFloat(i) * 0.35, dy: CGFloat(i)),
                     with: .color(Finish.rgb(0x1F395E).opacity(0.025)))
        }
        wash(body, 112, 9, 123, 133, 0x8EABC4, 0xEFF6F6, 0xFCFDF8, 0xCEDEE7, 0x93AEC6, 0x3A5F86)
    }

    private func glaze(_ body: Path) {
        var surface = ctx
        surface.clip(to: body)
        let light = Gradient(colors: [.white.opacity(0.28), .clear, .clear, Finish.rgb(0x0D2E5E).opacity(0.48)])
        surface.fill(body, with: .radialGradient(light, center: CGPoint(x: 145, y: 65), startRadius: 0, endRadius: 173))
        surface.stroke(body, with: .color(.white.opacity(0.36)), lineWidth: 5)
        surface.stroke(body, with: .color(Finish.rgb(0x193C66).opacity(0.54)), lineWidth: 2)
        let gleam = contour(31, 33, 55, 11, 156, 10, 202, 18, 152, 17, 67, 15, 31, 33)
        surface.fill(gleam, with: .color(.white.opacity(0.82)))
        surface.fill(contour(229, 20, 262, 21, 295, 27, 301, 32, 279, 27, 250, 26, 229, 20),
                     with: .color(.white.opacity(0.72)))
    }

    private func thumbLabels() {
        let textColor = Color.primary.opacity(0.68)
        for (x, label) in [(79, "左"), (238, "右")] {
            ctx.draw(Text(label).font(.system(size: 18, weight: .medium)).foregroundColor(textColor),
                     at: CGPoint(x: x, y: 240))
        }
        ctx.stroke(contour(142, 240, 150, 240, 166, 240, 175, 240),
                   with: .color(textColor.opacity(0.4)), lineWidth: 1.5)
    }

    private func ocarina() {
        // 演奏者俯视：左侧共鸣腔较宽，右端收尖。吹嘴两侧延续器腹的曲线。
        let body = contour(9, 54,
            10, 21, 51, 11, 108, 9,
            171, 6, 243, 15, 289, 22,
            307, 25, 314, 29, 310, 39,
            306, 48, 278, 53, 247, 64,
            184, 86, 143, 110, 121, 140,
            103, 164, 97, 184, 86, 203,
            83, 209, 56, 201, 53, 196,
            51, 191, 69, 166, 68, 140,
            67, 113, 55, 108, 33, 94,
            17, 84, 8, 71, 9, 54)
        porcelain(body)
        // 风道从肩部逐渐收窄，末端保留扁平的吹口。
        let neck = contour(68, 133,
            85, 139, 103, 136, 129, 130,
            108, 156, 98, 182, 86, 203,
            83, 209, 56, 201, 53, 196,
            51, 191, 71, 163, 68, 133)
        wash(neck, 61, 158, 107, 174, 0x6685A3, 0xABC8D9, 0xF2F9F6, 0xFFFFFF, 0xBED4DE, 0x587DA0)
        stroke(contour(59, 181, 65, 186, 82, 191, 92, 189), 0x265084, 4)
        stroke(contour(57, 186, 65, 191, 80, 195, 89, 194), 0xBB8D43, 2)
        let lip = contour(53, 195, 55, 189, 88, 198, 86, 204, 83, 211, 51, 201, 53, 195)
        wash(lip, 53, 195, 86, 204, 0x855733, 0xFDE5AD, 0xF7CA7B, 0x895431)
        fill(contour(58, 196, 60, 193, 83, 200, 82, 203, 80, 206, 57, 199, 58, 196), 0x182A40)

        // 釉下山水沿左肩展开，避开十个音孔。
        oval(98, 86, 11, 11, 0xDDA64D)
        let distant = contour(18, 76,
            32, 80, 38, 63, 48, 69,
            62, 81, 65, 89, 78, 84,
            90, 78, 96, 98, 109, 91,
            123, 86, 127, 77, 135, 85,
            146, 94, 155, 87, 172, 83,
            145, 112, 94, 143, 53, 104,
            34, 95, 24, 87, 18, 76)
        wash(distant, 90, 67, 90, 117, 0x4778A9, 0xA8CBDB, 0xF3FAF7)
        let ridge = contour(22, 83,
            36, 91, 48, 74, 57, 84,
            70, 98, 74, 87, 87, 93,
            101, 99, 109, 105, 127, 99,
            140, 95, 151, 90, 162, 96,
            121, 138, 80, 144, 53, 106,
            43, 100, 31, 94, 22, 83)
        wash(ridge, 95, 83, 95, 120, 0x184D8A, 0x639DC4, 0xD9ECF1)
        let shore = contour(41, 98,
            62, 109, 67, 94, 79, 102,
            99, 116, 103, 115, 132, 107,
            146, 102, 153, 99, 158, 99,
            141, 114, 128, 125, 119, 143,
            94, 151, 73, 145, 68, 137,
            66, 119, 58, 108, 41, 98)
        wash(shore, 102, 102, 91, 147, 0x346FA7, 0x153F77, 0x08234D)
        stroke(contour(70, 134, 78, 143, 101, 145, 119, 138), 0xEBD097, 2)
        stroke(contour(85, 104, 95, 105, 110, 104, 117, 103), 0xF8FAEB, 2)
        stroke(contour(136, 43, 140, 43, 143, 45, 145, 48,
            147, 43, 151, 41, 155, 41), 0x234772, 2)
        stroke(contour(148, 33, 151, 33, 153, 34, 155, 36,
            156, 33, 158, 31, 162, 30), 0x234772, 2)
        glaze(body)
        thumbLabels()
    }

    private func xun() {
        // 正面向上展示吹口，指序从足部向上。
        let body = contour(92, 12,
            100, 6, 120, 6, 128, 12,
            160, 36, 198, 90, 191, 156,
            188, 188, 172, 217, 150, 222,
            129, 227, 91, 227, 70, 222,
            48, 217, 32, 188, 29, 156,
            22, 90, 60, 36, 92, 12)
        shell(body, 77, 75, 152, 0xFFD196, 0xCF7542, 0x923D26, 0x401F1C)
        oval(110, 15, 19, 8, 0xEEAC6D)
        oval(110, 15, 14, 6, 0x371B1A)
        oval(109, 13, 11, 3, 0x170E11)
        stroke(contour(60, 53, 84, 63, 136, 63, 160, 53), 0x713423, 3)
        stroke(contour(57, 57, 89, 69, 131, 69, 163, 57), 0xF5BB7A, 2)
        stroke(contour(39, 186, 78, 204, 142, 204, 181, 186), 0x60261E, 4)
        stroke(contour(46, 197, 84, 213, 136, 213, 174, 197), 0xEFA967, 2)
        stroke(contour(52, 205, 78, 217, 142, 217, 168, 205), 0x53221C, 4)
        // 刻划菱纹。
        diamond(110, 94, 10, 17)
        diamond(110, 131, 15, 20)
        diamond(110, 169, 9, 13)
        oval(110, 131, 5, 7, 0x71341D)
        thumbRest(110, 250, 0x75331F, 0xD6804A)
    }

    private func thumbRest(_ x: Int, _ y: Int, _ edge: UInt32, _ glaze: UInt32) {
        oval(x, y, 58, 20, edge)
        oval(x, y - 2, 56, 17, glaze)
        stroke(contour(x - 35, y - 12, x - 19, y - 17, x + 19, y - 17, x + 35, y - 12), 0xFFE4B0, 2)
        diamond(x, y, 5, 8)
    }

    private func diamond(_ x: Int, _ y: Int, _ w: Int, _ h: Int) {
        line(x, y - h, x - w, y, 0x6B301F, 3)
        line(x, y - h, x + w, y, 0x6B301F, 3)
        line(x, y + h, x - w, y, 0xFFCE83, 2)
        line(x, y + h, x + w, y, 0xFFCE83, 2)
    }

    private func dizi() {
        band(8, 25, 624, 33, BAMBOO)
        line(18, 33, 624, 33, 0xFEE3A0, 2)
        line(18, 48, 624, 49, 0xB36D29, 1)
        band(5, 24, 51, 35, HORN)
        band(9, 24, 11, 35, BONE)
        band(50, 24, 9, 35, BONE)
        band(582, 24, 50, 35, HORN)
        band(583, 24, 8, 35, BONE)
        band(621, 24, 10, 35, BONE)
        for x in [69, 92, 145, 176, 226, 269, 300, 334, 373, 396, 437, 471, 507, 567] {
            band(x, 24, 7, 35, HORN)
            line(x + 2, 25, x + 2, 57, 0xBA5140, 1)
        }
        band(247, 23, 20, 37, BRONZE)
        band(252, 23, 10, 37, SILVER)
        line(257, 23, 257, 59, 0x48342D, 2)
        oval(122, 41, 12, 10, 0xFFD588)
        oval(122, 40, 11, 9, 0x241517)
        oval(205, 41, 12, 10, 0x8F5026)
        oval(205, 40, 11, 9, 0xFFF1C7)
        line(199, 38, 211, 38, 0xDCC597, 1)
        line(199, 42, 211, 42, 0xDCC597, 1)
        oval(541, 41, 6, 6, 0x291B1D)
        oval(558, 41, 5, 5, 0x291B1D)
        stroke(contour(600, 25, 596, 98, 561, 72, 544, 97), 0x94202A, 4)
        oval(541, 98, 10, 9, 0x145747)
        oval(538, 95, 4, 3, 0x72C7AA)
        fill(contour(532, 99, 515, 99, 492, 96, 466, 110, 487, 116, 520, 119, 532, 105), 0xA01E2C)
        stroke(contour(526, 103, 510, 105, 497, 104, 477, 109), 0xF4623A, 2)
        band(525, 95, 5, 15, BRONZE)
    }

    private func xiao() {
        band(36, 11, 28, 376, PURPLE)
        line(44, 19, 43, 380, 0xA67661, 1)
        line(56, 19, 57, 379, 0x42212A, 1)
        for y in [58, 132, 227, 325, 369] {
            band(34, y, 32, 6, PURPLE)
            line(35, y + 1, 65, y + 1, 0xCEA17A, 1)
        }
        oval(50, 12, 15, 6, 0xDEA767)
        oval(50, 12, 12, 4, 0x130E14)
        stroke(contour(43, 14, 45, 34, 55, 34, 57, 14), 0xF3C77F, 3)
        fill(contour(44, 12, 45, 31, 55, 31, 56, 12), 0x150F13)
        band(35, 37, 30, 8, HORN)
        band(35, 40, 30, 2, BRONZE)
        oval(44, 341, 3, 4, 0x10090B)
        oval(56, 341, 3, 4, 0x10090B)
        oval(50, 352, 3, 4, 0x10090B)
        band(35, 377, 30, 9, BONE)
        oval(50, 387, 15, 4, 0x372421)
        oval(50, 387, 11, 2, 0x170E12)
        stroke(contour(38, 326, 2, 305, 10, 339, 12, 344), 0x842031, 3)
        oval(12, 345, 7, 7, 0x247160)
        oval(10, 343, 3, 2, 0x9AD3AD)
        fill(contour(11, 351, 4, 363, 10, 374, 3, 390, 11, 393, 18, 391, 23, 390, 15, 378, 22, 360, 14, 351), 0x9F1F31)
        line(13, 354, 12, 388, 0xEF5D38, 2)
        band(7, 354, 12, 4, BRONZE)
    }

    private func shakuhachi() {
        let body = contour(28, 15,
            31, 103, 37, 244, 28, 327,
            27, 348, 19, 370, 12, 381,
            37, 393, 69, 396, 88, 381,
            72, 345, 67, 333, 68, 277,
            69, 218, 68, 106, 73, 15)
        cane(body)
        oval(50, 14, 23, 8, 0xE8BB74)
        oval(50, 14, 18, 6, 0x301718)
        fill(contour(29, 15, 39, 33, 61, 33, 72, 15, 69, 29, 60, 35, 50, 40, 38, 35, 34, 26, 29, 15), 0x231A1C)
        stroke(contour(31, 14, 40, 27, 60, 27, 70, 14), 0xFFF1BB, 2)
        node(64, 22)
        node(120, 21)
        band(29, 158, 42, 18, HORN)
        band(29, 159, 42, 3, BRONZE)
        band(29, 172, 42, 3, BRONZE)
        band(29, 166, 42, 2, SILVER)
        node(249, 20)
        node(290, 22)
        root(329, 24)
        root(346, 27)
        root(362, 32)
        root(377, 38)
        oval(50, 386, 36, 7, 0x794324)
        oval(50, 386, 24, 4, 0x28181A)
    }

    private func node(_ y: Int, _ w: Int) {
        band(50 - w, y, w * 2, 7, ROOT)
        stroke(contour(50 - w, y, 43, y + 4, 55, y + 5, 50 + w, y), 0x865028, 2)
        stroke(contour(50 - w, y + 1, 43, y + 6, 55, y + 7, 50 + w, y + 1), 0xFCD581, 1)
    }

    private func root(_ y: Int, _ w: Int) {
        node(y, w)
        for i in -2...2 {
            let x = 50 + i * (w - 3) / 2
            oval(x, y - 3, 4, 5, 0x764428)
            oval(x, y - 3, 3, 3, 0xC08341)
            oval(x, y - 4, 2, 2, 0x502B1B)
        }
    }
}

struct WindTubeFigure: View {
    let kind: WindFigureKind
    let holes: [HoleMark]
    let backHoleCount: Int
    var highlighted = false
    let ink: FigureInk

    var body: some View {
        GeometryReader { geometry in
            let art = WindArt(kind, geometry.size)
            ZStack {
                Canvas { ctx, _ in art.paint(ctx) }
                ForEach(Array(holes.enumerated()), id: \.offset) { index, mark in
                    let back = index >= holes.count - backHoleCount
                    if let (point, radius) = art.port(index, holes.count, back) {
                        fingerHole(mark: mark, isBack: back, diameter: radius * 2)
                            .position(point)
                    }
                }
            }
        }
        .accessibilityElement()
        .accessibilityLabel(accessibilityText)
    }

    @ViewBuilder
    private func fingerHole(mark: HoleMark, isBack: Bool, diameter: CGFloat) -> some View {
        let color = isBack ? ink.back : (highlighted ? ink.accent : ink.ink)
        ZStack {
            Circle().fill(recess.opacity(0.65)).padding(-diameter * 0.105).offset(y: 1)
            Circle().fill(pearl).padding(-diameter * 0.06)
            switch mark {
            case .closed:
                Circle().fill(color)
            case .open:
                Circle()
                    .fill(ink.surface)
                    .overlay(Circle().strokeBorder(color, lineWidth: diameter * 0.11))
            case .half:
                Circle()
                    .fill(ink.surface)
                    .overlay(Circle().strokeBorder(color, lineWidth: diameter * 0.11))
                Circle()
                    .fill(color)
                    .mask(alignment: .bottom) {
                        Rectangle().frame(height: diameter / 2)
                    }
            }
        }
        .frame(width: diameter, height: diameter)
    }

    private var accessibilityText: String {
        let parts = holes.enumerated().map { index, mark -> String in
            let name: String
            if index < holes.count - backHoleCount { name = "第\(index + 1)孔" }
            else if backHoleCount == 1 { name = "背孔" }
            else { name = index == holes.count - 1 ? "右背孔" : "左背孔" }
            switch mark {
            case .closed: return "\(name)闭"
            case .open: return "\(name)开"
            case .half: return "\(name)半开"
            }
        }
        return "\(holes.count)孔\(kind.displayName)，" + parts.joined(separator: "，")
    }
}

// MARK: - 乐器图标

/// 乐器切换条的线稿图标（设计坐标 24 × 24）。
struct InstrumentGlyph: View {
    let instrumentId: String
    var color: Color
    var lineWidth: CGFloat = 1.5

    var body: some View {
        Canvas { ctx, size in
            let t = FigureTransform(
                fitting: CGSize(width: 24, height: 24),
                in: CGRect(origin: .zero, size: size)
            )
            let stroke = StrokeStyle(lineWidth: lineWidth, lineCap: .round, lineJoin: .round)
            ctx.stroke(t.path(shape), with: .color(color), style: stroke)
            ctx.fill(t.path(dots), with: .color(color))
        }
        .accessibilityHidden(true)
    }

    private func shape(_ p: inout Path) {
        switch instrumentId {
        // 竖立正视：吉他细腰、下箱宽、长琴颈、3+3 弦轴；尤克里里圆胖、短琴颈、2+2 弦轴。
        case "guitar":
            body(&p, segments: [
                [(12, 22.6), (15.4, 22.6), (17.2, 21), (17.2, 18.6)],
                [(17.2, 18.6), (17.2, 16.6), (15, 16.4), (15, 14.8)],
                [(15, 14.8), (15, 13.6), (15.9, 13.6), (15.9, 12.3)],
                [(15.9, 12.3), (15.9, 10.9), (14.4, 10.2), (13, 10.2)],
            ])
            line(&p, (11, 10.2), (11, 5.2))
            line(&p, (13, 10.2), (13, 5.2))
            p.addRoundedRect(in: CGRect(x: 10.1, y: 0.8, width: 3.8, height: 4.4), cornerSize: CGSize(width: 1, height: 1))
            p.addEllipse(in: CGRect(x: 10.4, y: 13.1, width: 3.2, height: 3.2))
            line(&p, (9.8, 19.6), (14.2, 19.6))
        case "ukulele":
            // 整体约为吉他的 0.78 倍、与吉他同一底线，一眼能看出是小一号的琴；尺寸小，省去琴码免得糊成一团。
            body(&p, segments: [
                [(12, 22.4), (14.34, 22.4), (15.43, 21.31), (15.43, 19.9)],
                [(15.43, 19.9), (15.43, 18.66), (14.57, 18.42), (14.57, 17.56)],
                [(14.57, 17.56), (14.57, 16.78), (15.04, 16.63), (15.04, 15.93)],
                [(15.04, 15.93), (15.04, 14.99), (13.95, 14.44), (12.78, 14.44)],
            ])
            line(&p, (11.22, 14.44), (11.22, 10.7))
            line(&p, (12.78, 14.44), (12.78, 10.7))
            p.addRoundedRect(in: CGRect(x: 10.67, y: 8.2, width: 2.65, height: 2.5), cornerSize: CGSize(width: 0.8, height: 0.8))
            p.addEllipse(in: CGRect(x: 10.99, y: 16.24, width: 2.03, height: 2.03))
        case "guqin":
            p.move(to: CGPoint(x: 2, y: 10))
            p.addLine(to: CGPoint(x: 19, y: 8.5))
            p.addQuadCurve(to: CGPoint(x: 22.5, y: 12), control: CGPoint(x: 22.5, y: 8.5))
            p.addQuadCurve(to: CGPoint(x: 19, y: 15.5), control: CGPoint(x: 22.5, y: 15.5))
            p.addLine(to: CGPoint(x: 2, y: 14))
            p.closeSubpath()
            for y in [11.0, 12.3, 13.4] as [CGFloat] {
                p.move(to: CGPoint(x: 3.5, y: y - 0.4))
                p.addLine(to: CGPoint(x: 18.5, y: y))
            }
        case "ocarina":
            p.move(to: CGPoint(x: 2, y: 8))
            p.addCurve(to: CGPoint(x: 21, y: 5.5), control1: CGPoint(x: 2, y: 3), control2: CGPoint(x: 14, y: 4))
            p.addQuadCurve(to: CGPoint(x: 21, y: 8), control: CGPoint(x: 24, y: 6.5))
            p.addCurve(to: CGPoint(x: 8, y: 20), control1: CGPoint(x: 12, y: 11), control2: CGPoint(x: 11, y: 13))
            p.addLine(to: CGPoint(x: 5, y: 19))
            p.addCurve(to: CGPoint(x: 2, y: 8), control1: CGPoint(x: 9, y: 10), control2: CGPoint(x: 2, y: 13))
            p.closeSubpath()
        case "xun":
            p.move(to: CGPoint(x: 10, y: 3))
            p.addCurve(to: CGPoint(x: 12, y: 22), control1: CGPoint(x: 3, y: 8), control2: CGPoint(x: 1, y: 22))
            p.addCurve(to: CGPoint(x: 14, y: 3), control1: CGPoint(x: 23, y: 22), control2: CGPoint(x: 21, y: 8))
            p.closeSubpath()
        case "zhudi":
            p.move(to: CGPoint(x: 3, y: 19))
            p.addLine(to: CGPoint(x: 19, y: 3))
            p.move(to: CGPoint(x: 5, y: 21))
            p.addLine(to: CGPoint(x: 21, y: 5))
            p.move(to: CGPoint(x: 3, y: 19))
            p.addLine(to: CGPoint(x: 5, y: 21))
            p.move(to: CGPoint(x: 19, y: 3))
            p.addLine(to: CGPoint(x: 21, y: 5))
        case "dongxiao":
            p.addRoundedRect(in: CGRect(x: 9.5, y: 2.5, width: 5, height: 19.5), cornerSize: CGSize(width: 1.6, height: 1.6))
            p.move(to: CGPoint(x: 10.8, y: 2.6))
            p.addQuadCurve(to: CGPoint(x: 13.2, y: 2.6), control: CGPoint(x: 12, y: 5))
        default:
            p.move(to: CGPoint(x: 10, y: 2.5))
            p.addLine(to: CGPoint(x: 14, y: 2.5))
            p.addLine(to: CGPoint(x: 15, y: 18.5))
            p.addQuadCurve(to: CGPoint(x: 12, y: 22), control: CGPoint(x: 16.2, y: 22))
            p.addQuadCurve(to: CGPoint(x: 9, y: 18.5), control: CGPoint(x: 7.8, y: 22))
            p.closeSubpath()
            p.move(to: CGPoint(x: 9.6, y: 8.5))
            p.addLine(to: CGPoint(x: 14.4, y: 8.5))
            p.move(to: CGPoint(x: 9.3, y: 14.5))
            p.addLine(to: CGPoint(x: 14.7, y: 14.5))
        }
    }

    private typealias Pt = (CGFloat, CGFloat)

    private func line(_ p: inout Path, _ a: Pt, _ b: Pt) {
        p.move(to: CGPoint(x: a.0, y: a.1))
        p.addLine(to: CGPoint(x: b.0, y: b.1))
    }

    /// 以 x = 12 为轴左右对称的琴身：`segments` 为右半边自底部中点到琴颈接口的三次曲线，
    /// 左半边镜像生成。
    private func body(_ p: inout Path, segments: [[Pt]]) {
        func pt(_ v: Pt, mirrored: Bool = false) -> CGPoint {
            CGPoint(x: mirrored ? 24 - v.0 : v.0, y: v.1)
        }
        guard let first = segments.first?.first, let last = segments.last?.last else { return }
        p.move(to: pt(first))
        for seg in segments {
            p.addCurve(to: pt(seg[3]), control1: pt(seg[1]), control2: pt(seg[2]))
        }
        p.addLine(to: pt(last, mirrored: true))
        for seg in segments.reversed() {
            p.addCurve(
                to: pt(seg[0], mirrored: true),
                control1: pt(seg[2], mirrored: true),
                control2: pt(seg[1], mirrored: true)
            )
        }
        p.closeSubpath()
    }

    private func dots(_ p: inout Path) {
        func dot(_ x: CGFloat, _ y: CGFloat, _ r: CGFloat = 0.9) {
            p.addEllipse(in: CGRect(x: x - r, y: y - r, width: r * 2, height: r * 2))
        }
        switch instrumentId {
        case "guitar":
            for y in [1.7, 3.0, 4.3] as [CGFloat] {
                dot(8.6, y, 0.55)
                dot(15.4, y, 0.55)
            }
        case "ukulele":
            for y in [8.91, 10.0] as [CGFloat] {
                dot(9.58, y, 0.5)
                dot(14.42, y, 0.5)
            }
        case "zhudi":
            dot(16.6, 7.4)
            for step in 0..<3 { dot(12.6 - CGFloat(step) * 1.9, 11.4 + CGFloat(step) * 1.9, 0.75) }
        case "dongxiao":
            for step in 0..<4 { dot(12, 8.5 + CGFloat(step) * 3.2, 0.8) }
        case "ocarina":
            dot(5, 8, 0.9)
            dot(8, 7, 0.9)
            dot(11, 9, 0.9)
            dot(14, 7, 0.9)
        case "xun":
            for x in [9, 15] as [CGFloat] {
                dot(x, 11, 1)
                dot(x, 15, 1)
            }
        case "guqin", "shakuhachi": break
        default:
            dot(12, 11.5, 0.75)
            dot(12, 17, 0.75)
        }
    }
}
