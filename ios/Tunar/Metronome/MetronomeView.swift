import SwiftUI

/// BPM 环（design-system §6.7）：大字居中 + 外圈 240° 刻度环（当前位亮点）。
struct BpmRing: View {
    @Environment(\.lumen) private var palette
    var bpm: Double
    var onDrag: (Double) -> Void

    @State private var lastTranslationY: CGFloat?
    @State private var dragRemainder: CGFloat = 0

    private let bpmMin = 30.0
    private let bpmMax = 250.0

    var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let pad: CGFloat = 12
            // 240° 弧（150°→390°）顶部在 center.y - r，底端在 center.y + 0.5*r，总高 1.5*r。
            let radius = max(1, min((w - pad * 2) / 2, (h - pad * 2) / 1.5))
            let center = CGPoint(x: w / 2, y: pad + radius)

            func polar(_ angleDeg: Double, _ r: Double) -> CGPoint {
                let rad = angleDeg * .pi / 180
                return CGPoint(
                    x: center.x + r * cos(rad),
                    y: center.y + r * sin(rad)
                )
            }

            func bpmToAngle(_ v: Double) -> Double {
                150 + (v.clamped(to: bpmMin...bpmMax) - bpmMin) / (bpmMax - bpmMin) * 240
            }

            var track = Path()
            track.addArc(
                center: center, radius: radius,
                startAngle: Angle(degrees: 150), endAngle: Angle(degrees: 390),
                clockwise: false
            )
            ctx.stroke(track, with: .color(palette.lineSubtle), lineWidth: 1.5)

            var mark = bpmMin
            while mark <= bpmMax {
                let a = bpmToAngle(mark)
                var seg = Path()
                seg.move(to: polar(a, radius - 6))
                seg.addLine(to: polar(a, radius))
                ctx.stroke(seg, with: .color(palette.inkFaint), lineWidth: 1)
                mark += 10
            }

            let p = polar(bpmToAngle(bpm), radius)
            ctx.fill(
                Path(ellipseIn: CGRect(x: p.x - 9, y: p.y - 9, width: 18, height: 18)),
                with: .color(palette.accent.opacity(0.3))
            )
            ctx.fill(
                Path(ellipseIn: CGRect(x: p.x - 5, y: p.y - 5, width: 10, height: 10)),
                with: .color(palette.accent)
            )
        }
        .contentShape(Rectangle())
        .gesture(
            DragGesture()
                .onChanged { value in
                    let deltaY = value.translation.height - (lastTranslationY ?? 0)
                    lastTranslationY = value.translation.height
                    dragRemainder += -deltaY / 10.0
                    let steps = dragRemainder.rounded(.towardZero)
                    if steps != 0 {
                        dragRemainder -= steps
                        onDrag(Double(steps))
                    }
                }
                .onEnded { _ in
                    lastTranslationY = nil
                    dragRemainder = 0
                }
        )
    }
}

/// 摆锤（design-system §6.7）：倒三角摆杆随拍相位正弦摆动、端点微顿、停止归中。
struct Pendulum: View {
    @Environment(\.lumen) private var palette
    var playing: Bool
    var bpm: Double
    var beatUnit: Int

    @State private var restingAngle: Double = 0
    @State private var phaseAnchorTime = Date()
    @State private var phaseAnchorRadians: Double = 0
    @State private var anchorBeatSec: Double = 0.5

    private let maxAngle = 26.0
    private var beatSec: Double {
        max(0.05, 60.0 / max(bpm, 1.0) * (4.0 / Double(max(beatUnit, 1))))
    }

    private func phase(at date: Date) -> Double {
        let elapsed = max(0, date.timeIntervalSince(phaseAnchorTime))
        // 一个完整正弦周期含左右两个端点，对应 2 拍（每拍到达一侧端点）
        return phaseAnchorRadians + .pi * elapsed / anchorBeatSec
    }

    var body: some View {
        Group {
            if playing {
                TimelineView(.animation) { timeline in
                    canvasBody(angle: maxAngle * sin(phase(at: timeline.date)))
                }
            } else {
                canvasBody(angle: restingAngle)
            }
        }
        .onAppear {
            anchorBeatSec = beatSec
            phaseAnchorTime = Date()
        }
        .onChange(of: playing) { _, newValue in
            let now = Date()
            if newValue {
                anchorBeatSec = beatSec
                phaseAnchorTime = now
                phaseAnchorRadians = 0
                restingAngle = 0
            } else {
                restingAngle = maxAngle * sin(phase(at: now))
                withAnimation(.easeOut(duration: 0.3)) {
                    restingAngle = 0
                }
            }
        }
        .onChange(of: bpm) { _, _ in
            let now = Date()
            if playing {
                phaseAnchorRadians = phase(at: now)
                phaseAnchorTime = now
            }
            anchorBeatSec = beatSec
        }
        .onChange(of: beatUnit) { _, _ in
            let now = Date()
            if playing {
                phaseAnchorRadians = phase(at: now)
                phaseAnchorTime = now
            }
            anchorBeatSec = beatSec
        }
    }

    private func canvasBody(angle: Double) -> some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            let pivot = CGPoint(x: w / 2, y: 8)
            let rodLen = h * 0.72

            // 摆幅参考弧
            var refArc = Path()
            refArc.addArc(
                center: pivot, radius: rodLen,
                startAngle: Angle(degrees: 90 - maxAngle),
                endAngle: Angle(degrees: 90 + maxAngle),
                clockwise: false
            )
            ctx.stroke(refArc, with: .color(palette.lineSubtle), lineWidth: 1)

            let rad = angle * .pi / 180
            let dirX = sin(rad)
            let dirY = cos(rad)
            let bob = CGPoint(x: pivot.x + dirX * rodLen, y: pivot.y + dirY * rodLen)

            let rodColor = playing ? palette.accent : palette.inkFaint
            // 倒三角摆杆
            let baseW: Double = 3
            let perpX = dirY
            let perpY = -dirX
            var path = Path()
            path.move(to: bob)
            path.addLine(to: CGPoint(x: pivot.x + perpX * baseW, y: pivot.y + perpY * baseW))
            path.addLine(to: CGPoint(x: pivot.x - perpX * baseW, y: pivot.y - perpY * baseW))
            path.closeSubpath()
            ctx.fill(path, with: .color(rodColor))
            // 摆锤球
            ctx.fill(
                Path(ellipseIn: CGRect(x: bob.x - 7, y: bob.y - 7, width: 14, height: 14)),
                with: .color(rodColor)
            )
            // 支点
            ctx.fill(
                Path(ellipseIn: CGRect(x: pivot.x - 3, y: pivot.y - 3, width: 6, height: 6)),
                with: .color(palette.inkSecondary)
            )
        }
    }
}
