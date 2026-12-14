import SwiftUI

private enum DesktopAnalysisMode: String, CaseIterable {
    case spectrum = "频谱"
    case pitch = "音高轨迹"
    case waveform = "波形"
}

private enum DesktopSpectrumRange: String, CaseIterable {
    case musical = "乐音"
    case full = "全频"
}

private struct FrozenDesktopAnalysisSnapshot {
    let reading: TunerReading?
    let partials: [Partial]
    let chord: String?
    let inputLevelDbfs: Float
    let wideMaxHz: Double
    let sampleRateHz: Double
}

struct DesktopAnalysisView: View {
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var vm = TunerViewModel(useRawEvents: true)
    @StateObject private var history = SpectrumHistoryBuffer()
    @StateObject private var access = MacMicrophoneAccess()
    @ObservedObject private var entitlement = EntitlementStore.shared
    @State private var mode = DesktopAnalysisMode.spectrum
    @State private var range = DesktopSpectrumRange.musical
    @State private var frozenSnapshot: FrozenDesktopAnalysisSnapshot?

    private var reading: TunerReading? {
        guard case .active(let value) = vm.signal else { return nil }
        return value
    }

    private var displayedReading: TunerReading? {
        history.isPaused ? frozenSnapshot?.reading : reading
    }

    private var displayedPartials: [Partial] {
        history.isPaused ? (frozenSnapshot?.partials ?? []) : vm.partials
    }

    private var displayedChord: String? {
        history.isPaused ? frozenSnapshot?.chord : vm.chord
    }

    private var displayedInputLevelDbfs: Float {
        history.isPaused ? (frozenSnapshot?.inputLevelDbfs ?? -80) : vm.inputLevelDbfs
    }

    private var displayedWideMaxHz: Double {
        history.isPaused ? (frozenSnapshot?.wideMaxHz ?? vm.wideSpectrumMaxHz) : vm.wideSpectrumMaxHz
    }

    private var metrics: ProfessionalSpectrumMetrics {
        professionalSpectrumMetrics(
            reading: displayedReading,
            inputLevelDbfs: displayedInputLevelDbfs,
            partials: displayedPartials,
            chord: displayedChord
        )
    }

    var body: some View {
        MacPageBackground {
            GeometryReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        header
                        MicrophoneStatusBanner(access: access, onRetry: retryCapture)
                        if DesktopLayout.columns(for: proxy.size.width) == 2 {
                            HStack(alignment: .top, spacing: 16) {
                                VStack(spacing: 16) {
                                    analysisCard
                                    metricsGrid
                                }
                                waterfallCard
                            }
                        } else {
                            analysisCard
                            metricsGrid
                            waterfallCard
                        }
                        peaksCard
                    }
                    .padding(24)
                }
            }
        }
        .onAppear {
            applyCaptureLifecycle(scenePhase)
        }
        .onDisappear { vm.releaseCapture() }
        .onChange(of: scenePhase) { _, phase in
            applyCaptureLifecycle(phase)
        }
        .onChange(of: vm.samplePosition) { _, _ in
            history.acceptAnalysis(
                spectrumDb: vm.spectrumDb,
                wideSpectrumDb: vm.wideSpectrumDb,
                waveformMin: vm.waveformMin,
                waveformMax: vm.waveformMax,
                samplePosition: vm.samplePosition,
                sampleRateHz: vm.sampleRateHz,
                trackingMidi: vm.signalState == .tracking && !vm.isHeld
                    ? reading.map { Float(Double($0.midi) + $0.centsOff / 100.0) }
                    : nil
            )
        }
    }

    private func togglePause() {
        if history.isPaused {
            frozenSnapshot = nil
            history.isPaused = false
        } else {
            frozenSnapshot = FrozenDesktopAnalysisSnapshot(
                reading: reading,
                partials: vm.partials,
                chord: vm.chord,
                inputLevelDbfs: vm.inputLevelDbfs,
                wideMaxHz: vm.wideSpectrumMaxHz,
                sampleRateHz: vm.sampleRateHz
            )
            history.isPaused = true
        }
    }

    private func applyCaptureLifecycle(_ phase: ScenePhase) {
        switch DesktopCaptureLifecycle.action(isWindowActive: phase == .active) {
        case .acquire:
            access.request {
                vm.startCapture()
            }
        case .release:
            vm.releaseCapture()
        }
    }

    private func retryCapture() {
        guard scenePhase == .active else { return }
        access.request { vm.startCapture(); CaptureHub.shared.retryCapture() }
    }

    private var header: some View {
        HStack {
            VStack(alignment: .leading, spacing: 3) {
                Text("专业声音分析")
                    .font(.largeTitle.bold())
                Text("实时频谱、音高轨迹、波形与连续时间图谱来自同一分析帧")
                    .foregroundStyle(.secondary)
            }
            Spacer()
            Button {
                history.resetPeakHold()
            } label: {
                Label("重置峰值", systemImage: "arrow.counterclockwise")
            }
            Button {
                togglePause()
            } label: {
                Label(
                    history.isPaused ? "继续" : "暂停",
                    systemImage: history.isPaused ? "play.fill" : "pause.fill"
                )
            }
            .buttonStyle(.borderedProminent)
        }
    }

    private var analysisCard: some View {
        MacCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Picker("视图", selection: $mode) {
                        ForEach(DesktopAnalysisMode.allCases, id: \.self) {
                            Text($0.rawValue).tag($0)
                        }
                    }
                    .pickerStyle(.segmented)
                    if mode == .spectrum {
                        let spectrumUnlocked = entitlement.isFeatureUnlocked(.professionalSpectrum)
                        Picker(
                            "范围",
                            selection: Binding(
                                get: { spectrumUnlocked ? range : .musical },
                                set: { next in
                                    if next == .full && !entitlement.requireOrPrompt(.professionalSpectrum) {
                                        return
                                    }
                                    range = next
                                }
                            )
                        ) {
                            ForEach(DesktopSpectrumRange.allCases, id: \.self) { item in
                                Text(item == .full && !spectrumUnlocked ? "\(item.rawValue) · PRO" : item.rawValue)
                                    .tag(item)
                            }
                        }
                        .pickerStyle(.segmented)
                        .frame(width: 210)
                    }
                }
                HStack {
                    Label(
                        history.isPaused ? "已冻结" : "实时刷新",
                        systemImage: history.isPaused ? "pause.circle" : "waveform"
                    )
                    .foregroundStyle(history.isPaused ? .secondary : MacTheme.accent)
                    Spacer()
                    Text(String(format: "输入 %.1f dBFS", displayedInputLevelDbfs))
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                }
                .font(.caption)
                analysisChart
                    .frame(minHeight: 330)
            }
        }
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder
    private var analysisChart: some View {
        switch mode {
        case .spectrum:
            let full = entitlement.isFeatureUnlocked(.professionalSpectrum) && range == .full
            DesktopSpectrumChart(
                live: full ? history.currentWideSpectrum : history.currentSpectrum,
                peak: full ? history.peakWideSpectrum : history.peakSpectrum,
                partials: displayedPartials,
                minHz: full ? professionalWideSpectrumMinHz : professionalSpectrumMinHz,
                maxHz: full ? displayedWideMaxHz : professionalSpectrumMaxHz,
                ticks: full
                    ? professionalWideFrequencyTicks(maxHz: displayedWideMaxHz)
                    : professionalFrequencyTicks()
            )
        case .pitch:
            DesktopPitchTraceChart(trace: history.pitchTrace)
        case .waveform:
            DesktopWaveformChart(
                minimum: history.waveformMin,
                maximum: history.waveformMax
            )
        }
    }

    private var metricsGrid: some View {
        LazyVGrid(
            columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3),
            spacing: 10
        ) {
            MetricPill(title: "音名", value: metrics.note)
            MetricPill(title: "基频", value: metrics.fundamental)
            MetricPill(title: "音分", value: metrics.cents)
            MetricPill(title: "输入", value: metrics.inputLevel)
            MetricPill(title: "最高峰", value: metrics.strongestPeak)
            MetricPill(title: "和弦", value: metrics.chord)
        }
    }

    private var waterfallCard: some View {
        MacCard {
            VStack(alignment: .leading, spacing: 10) {
                Text("连续时间图谱")
                    .font(.title3.bold())
                Text("最新声音在顶部 · 约 12 秒历史 · 颜色表示 dBFS 强度")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                DesktopWaterfallChart(
                    rows: history.rowsNewestFirst(),
                    columnCount: history.waterfallBinCount
                )
                .frame(minHeight: 430)
            }
        }
        .frame(maxWidth: .infinity)
    }

    private var peaksCard: some View {
        MacCard {
            VStack(alignment: .leading, spacing: 8) {
                Text("实际峰值")
                    .font(.title3.bold())
                if displayedPartials.isEmpty {
                    Text("等待可识别的频谱峰")
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(Array(displayedPartials.enumerated()), id: \.offset) { _, partial in
                        HStack {
                            Text(
                                partial.harmonicIndex > 0
                                    ? "H\(partial.harmonicIndex)"
                                    : partial.noteName.replacingOccurrences(of: "#", with: "♯")
                            )
                            .frame(width: 64, alignment: .leading)
                            Text(String(format: "%.1f Hz", partial.freqHz))
                                .monospacedDigit()
                            Spacer()
                            Text(String(format: "%.1f dB", partial.magnitudeDb))
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        Divider()
                    }
                }
            }
        }
    }
}

private struct DesktopSpectrumChart: View {
    let live: [Float]
    let peak: [Float]
    let partials: [Partial]
    let minHz: Double
    let maxHz: Double
    let ticks: [SpectrumAxisTick]
    @State private var hoverFraction: CGFloat?
    @State private var pinnedFraction: CGFloat?

    private var activeFraction: CGFloat? { pinnedFraction ?? hoverFraction }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            GeometryReader { proxy in
                let plot = CGRect(
                    x: 54,
                    y: 8,
                    width: max(1, proxy.size.width - 66),
                    height: max(1, proxy.size.height - 34)
                )
                Canvas { context, size in
                    for tick in professionalDbTicks() {
                        let y = plot.minY + plot.height * tick.fraction
                        var line = Path()
                        line.move(to: CGPoint(x: plot.minX, y: y))
                        line.addLine(to: CGPoint(x: plot.maxX, y: y))
                        context.stroke(line, with: .color(.secondary.opacity(0.16)), lineWidth: 1)
                        context.draw(
                            Text(tick.label).font(.caption2).foregroundStyle(.secondary),
                            at: CGPoint(x: plot.minX - 7, y: y),
                            anchor: .trailing
                        )
                    }
                    for tick in ticks {
                        let x = plot.minX + plot.width * tick.fraction
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: plot.minY))
                        line.addLine(to: CGPoint(x: x, y: plot.maxY))
                        context.stroke(line, with: .color(.secondary.opacity(0.12)), lineWidth: 1)
                        context.draw(
                            Text(tick.label).font(.caption2).foregroundStyle(.secondary),
                            at: CGPoint(x: x, y: plot.maxY + 7),
                            anchor: .top
                        )
                    }
                    drawSpectrum(
                        values: peak,
                        in: plot,
                        color: MacTheme.tuneOff.opacity(0.65),
                        context: &context
                    )
                    drawSpectrum(
                        values: live,
                        in: plot,
                        color: MacTheme.accent,
                        context: &context
                    )
                    let visiblePartials = partials
                        .filter { $0.freqHz >= minHz && $0.freqHz <= maxHz }
                        .sorted { $0.freqHz < $1.freqHz }
                    var lastLabelRight: CGFloat = -.infinity
                    for partial in visiblePartials {
                        let x = plot.minX + plot.width * frequencyFraction(
                            partial.freqHz,
                            minHz: minHz,
                            maxHz: maxHz
                        )
                        let y = plot.minY + plot.height
                            * Double((-partial.magnitudeDb / 80).clamped(to: 0...1))
                        let isFundamental = partial.harmonicIndex == 1
                        context.fill(
                            Path(ellipseIn: CGRect(x: x - 3, y: y - 3, width: 6, height: 6)),
                            with: .color(isFundamental ? MacTheme.accent : .primary)
                        )
                        let tag = partial.harmonicIndex > 0
                            ? "H\(partial.harmonicIndex)"
                            : (partial.noteName.isEmpty
                                ? String(format: "%.0f", partial.freqHz)
                                : partial.noteName.replacingOccurrences(of: "#", with: "♯"))
                        let labelText = Text(String(format: "%@ %.1f", tag, partial.freqHz))
                            .font(.system(size: 10, weight: isFundamental ? .semibold : .regular))
                            .foregroundStyle(isFundamental ? MacTheme.accent : .secondary)
                        let resolved = context.resolve(labelText)
                        let labelSize = resolved.measure(in: size)
                        let halfW = labelSize.width / 2
                        let centerX = min(
                            max(x, plot.minX + halfW + 2),
                            max(plot.minX + halfW + 2, plot.maxX - halfW - 2)
                        )
                        let left = centerX - halfW
                        if left >= lastLabelRight + 6 {
                            let labelY = max(plot.minY + labelSize.height / 2 + 2, y - 11)
                            context.draw(resolved, at: CGPoint(x: centerX, y: labelY), anchor: .center)
                            lastLabelRight = centerX + halfW
                        }
                    }
                    if let activeFraction {
                        let x = plot.minX + plot.width * activeFraction
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: plot.minY))
                        line.addLine(to: CGPoint(x: x, y: plot.maxY))
                        context.stroke(line, with: .color(.primary.opacity(0.7)), lineWidth: 1)
                    }
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            let raw = (value.location.x - plot.minX) / plot.width
                            pinnedFraction = min(1, max(0, raw))
                        }
                )
                .onContinuousHover { phase in
                    switch phase {
                    case .active(let location):
                        guard plot.contains(location) else {
                            hoverFraction = nil
                            return
                        }
                        hoverFraction = min(1, max(0, (location.x - plot.minX) / plot.width))
                    case .ended:
                        hoverFraction = nil
                    }
                }
            }

            if let activeFraction, !live.isEmpty {
                HStack {
                    Text(cursorLabel(activeFraction))
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(MacTheme.accent)
                    Spacer()
                    if pinnedFraction != nil {
                        Button("清除游标") { pinnedFraction = nil }
                            .buttonStyle(.borderless)
                            .font(.caption)
                    }
                }
            }
        }
    }

    private func cursorLabel(_ fraction: CGFloat) -> String {
        let frequency = minHz * pow(maxHz / minHz, Double(fraction))
        let index = min(live.count - 1, max(0, Int(fraction * CGFloat(live.count - 1))))
        let nearest = partials.min {
            abs(log($0.freqHz / frequency)) < abs(log($1.freqHz / frequency))
        }
        let note: String
        if let nearest, abs(log(nearest.freqHz / frequency)) < 0.04, !nearest.noteName.isEmpty {
            note = nearest.noteName.replacingOccurrences(of: "#", with: "♯")
        } else {
            note = "—"
        }
        return String(format: "游标  %.1f Hz   %.1f dB   %@", frequency, live[index], note)
    }

    private func drawSpectrum(
        values: [Float],
        in plot: CGRect,
        color: Color,
        context: inout GraphicsContext
    ) {
        guard values.count > 1 else { return }
        var path = Path()
        for (index, value) in values.enumerated() {
            let x = plot.minX + plot.width * Double(index) / Double(values.count - 1)
            let y = plot.minY + plot.height
                * Double((-value / 80).clamped(to: 0...1))
            if index == 0 { path.move(to: CGPoint(x: x, y: y)) }
            else { path.addLine(to: CGPoint(x: x, y: y)) }
        }
        context.stroke(path, with: .color(color), lineWidth: 1.8)
    }
}

private struct DesktopPitchTraceChart: View {
    let trace: [SpectrumHistoryBuffer.PitchTracePoint]

    var body: some View {
        GeometryReader { proxy in
            let plot = CGRect(
                x: 48,
                y: 8,
                width: max(1, proxy.size.width - 60),
                height: max(1, proxy.size.height - 34)
            )
            let bounds = pitchDisplayBounds(trace.map(\.midi))
            Canvas { context, _ in
                for fraction in stride(from: 0.0, through: 1.0, by: 0.25) {
                    let y = plot.minY + plot.height * fraction
                    var grid = Path()
                    grid.move(to: CGPoint(x: plot.minX, y: y))
                    grid.addLine(to: CGPoint(x: plot.maxX, y: y))
                    context.stroke(grid, with: .color(.secondary.opacity(0.16)), lineWidth: 1)
                    let midi = bounds.maximum - (bounds.maximum - bounds.minimum) * fraction
                    context.draw(
                        Text(String(format: "%.0f", midi)).font(.caption2).foregroundStyle(.secondary),
                        at: CGPoint(x: plot.minX - 7, y: y),
                        anchor: .trailing
                    )
                }
                guard let now = trace.last?.timeSeconds else { return }
                var path = Path()
                var previousSegment: Int?
                for point in trace {
                    let x = plot.minX + plot.width
                        * ((point.timeSeconds - (now - 12)) / 12).clamped(to: 0...1)
                    let fraction = (
                        (Double(point.midi) - bounds.minimum)
                            / (bounds.maximum - bounds.minimum)
                    ).clamped(to: 0...1)
                    let y = plot.maxY - plot.height * fraction
                    if previousSegment == point.segment {
                        path.addLine(to: CGPoint(x: x, y: y))
                    } else {
                        path.move(to: CGPoint(x: x, y: y))
                    }
                    previousSegment = point.segment
                }
                context.stroke(path, with: .color(MacTheme.tuneIn), lineWidth: 2)
                for (fraction, label) in [(0.0, "-12秒"), (0.5, "-6秒"), (1.0, "现在")] {
                    context.draw(
                        Text(label).font(.caption2).foregroundStyle(.secondary),
                        at: CGPoint(x: plot.minX + plot.width * fraction, y: plot.maxY + 7),
                        anchor: .top
                    )
                }
            }
        }
    }
}

private struct DesktopWaveformChart: View {
    let minimum: [Float]
    let maximum: [Float]

    var body: some View {
        GeometryReader { proxy in
            let plot = CGRect(
                x: 48,
                y: 8,
                width: max(1, proxy.size.width - 60),
                height: max(1, proxy.size.height - 34)
            )
            Canvas { context, _ in
                for (fraction, label) in [(0.0, "+1"), (0.5, "0"), (1.0, "-1")] {
                    let y = plot.minY + plot.height * fraction
                    var line = Path()
                    line.move(to: CGPoint(x: plot.minX, y: y))
                    line.addLine(to: CGPoint(x: plot.maxX, y: y))
                    context.stroke(line, with: .color(.secondary.opacity(0.16)), lineWidth: 1)
                    context.draw(
                        Text(label).font(.caption2).foregroundStyle(.secondary),
                        at: CGPoint(x: plot.minX - 7, y: y),
                        anchor: .trailing
                    )
                }
                guard minimum.count == maximum.count, minimum.count > 1 else { return }
                var area = Path()
                for index in minimum.indices {
                    let x = plot.minX + plot.width * Double(index) / Double(minimum.count - 1)
                    let y = plot.midY - plot.height * Double(maximum[index].clamped(to: -1...1)) / 2
                    if index == minimum.startIndex { area.move(to: CGPoint(x: x, y: y)) }
                    else { area.addLine(to: CGPoint(x: x, y: y)) }
                }
                for index in minimum.indices.reversed() {
                    let x = plot.minX + plot.width * Double(index) / Double(minimum.count - 1)
                    let y = plot.midY - plot.height * Double(minimum[index].clamped(to: -1...1)) / 2
                    area.addLine(to: CGPoint(x: x, y: y))
                }
                area.closeSubpath()
                context.fill(area, with: .color(MacTheme.accent.opacity(0.28)))
                context.stroke(area, with: .color(MacTheme.accent), lineWidth: 1)
            }
        }
    }
}

private struct DesktopWaterfallChart: View {
    let rows: [[Float]]
    let columnCount: Int

    var body: some View {
        GeometryReader { proxy in
            let plot = CGRect(
                x: 52,
                y: 8,
                width: max(1, proxy.size.width - 112),
                height: max(1, proxy.size.height - 34)
            )
            Canvas { context, _ in
                context.fill(Path(plot), with: .color(MacTheme.heatColor(-80)))
                context.drawLayer { layer in
                    layer.clip(to: Path(plot))
                    let rowHeight = plot.height / Double(max(rows.count, 256))
                    let columnWidth = plot.width / Double(max(columnCount, 1))
                    for (rowIndex, row) in rows.enumerated() {
                        for (column, value) in row.enumerated() {
                            layer.fill(
                                Path(
                                    CGRect(
                                        x: plot.minX + Double(column) * columnWidth,
                                        y: plot.minY + Double(rowIndex) * rowHeight,
                                        width: columnWidth + 0.5,
                                        height: rowHeight + 0.5
                                    )
                                ),
                                with: .color(MacTheme.heatColor(value))
                            )
                        }
                    }
                    for tick in professionalFrequencyTicks() {
                        let x = plot.minX + plot.width * tick.fraction
                        var line = Path()
                        line.move(to: CGPoint(x: x, y: plot.minY))
                        line.addLine(to: CGPoint(x: x, y: plot.maxY))
                        layer.stroke(line, with: .color(.white.opacity(0.14)), lineWidth: 0.75)
                    }
                    for tick in professionalTimeTicks() {
                        let y = plot.minY + plot.height * tick.fraction
                        var line = Path()
                        line.move(to: CGPoint(x: plot.minX, y: y))
                        line.addLine(to: CGPoint(x: plot.maxX, y: y))
                        layer.stroke(line, with: .color(.white.opacity(0.14)), lineWidth: 0.75)
                    }
                }
                context.stroke(Path(plot), with: .color(.secondary.opacity(0.25)), lineWidth: 1)

                for tick in professionalTimeTicks() {
                    let y = plot.minY + plot.height * tick.fraction
                    context.draw(
                        Text(tick.label).font(.caption2).foregroundStyle(.secondary),
                        at: CGPoint(x: plot.minX - 7, y: y),
                        anchor: .trailing
                    )
                }
                for tick in professionalFrequencyTicks() {
                    context.draw(
                        Text(tick.label).font(.caption2).foregroundStyle(.secondary),
                        at: CGPoint(
                            x: plot.minX + plot.width * tick.fraction,
                            y: plot.maxY + 7
                        ),
                        anchor: .top
                    )
                }

                let legendRect = CGRect(
                    x: plot.maxX + 12,
                    y: plot.minY,
                    width: 12,
                    height: plot.height
                )
                context.fill(
                    Path(legendRect),
                    with: .linearGradient(
                        Gradient(colors: [
                            MacTheme.heatColor(0),
                            MacTheme.heatColor(-20),
                            MacTheme.heatColor(-40),
                            MacTheme.heatColor(-60),
                            MacTheme.heatColor(-80),
                        ]),
                        startPoint: CGPoint(x: legendRect.midX, y: legendRect.minY),
                        endPoint: CGPoint(x: legendRect.midX, y: legendRect.maxY)
                    )
                )
                context.stroke(Path(legendRect), with: .color(.secondary.opacity(0.25)), lineWidth: 0.5)

                let dbTicks = professionalDbTicks()
                for (index, tick) in dbTicks.enumerated() {
                    let y = legendRect.minY + legendRect.height * tick.fraction
                    let anchor: UnitPoint = index == 0
                        ? .topLeading
                        : (index == dbTicks.count - 1 ? .bottomLeading : .leading)
                    context.draw(
                        Text(tick.label).font(.system(size: 9)).foregroundStyle(.secondary),
                        at: CGPoint(x: legendRect.maxX + 5, y: y),
                        anchor: anchor
                    )
                }
            }
        }
    }
}
