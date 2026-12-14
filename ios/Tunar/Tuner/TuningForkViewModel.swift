import Foundation

protocol ReferenceToneCoreProviding {
    func referenceToneProfile(
        frequencyHz: Double,
        sampleRate: Double,
        timbre: ReferenceTimbre,
        volume: Float
    ) -> ReferenceToneProfile

    func intervalReferences(
        rootHz: Double,
        a4Hz: Double,
        ratioSet: IntervalRatioSet
    ) -> [IntervalReference]
}

struct RustReferenceToneCoreProvider: ReferenceToneCoreProviding {
    func referenceToneProfile(
        frequencyHz: Double,
        sampleRate: Double,
        timbre: ReferenceTimbre,
        volume: Float
    ) -> ReferenceToneProfile {
        CorePresets.referenceToneProfile(
            frequencyHz: frequencyHz,
            sampleRate: sampleRate,
            timbre: timbre,
            volume: volume
        )
    }

    func intervalReferences(
        rootHz: Double,
        a4Hz: Double,
        ratioSet: IntervalRatioSet
    ) -> [IntervalReference] {
        CorePresets.intervalReferences(rootHz: rootHz, a4Hz: a4Hz, ratioSet: ratioSet)
    }
}

/// 音叉浮窗状态。打开浮窗不会接管或停止麦克风采集。
@MainActor
final class TuningForkViewModel: ObservableObject {
    @Published private(set) var isOpen = false
    @Published private(set) var tones: [ReferenceTone]
    @Published private(set) var selectedStep: Int32?
    @Published private(set) var playingStep: Int32?
    @Published var timbre: ReferenceTimbre = .pureSine {
        didSet { applyActiveProfile() }
    }
    @Published var volume: Float = 0.90 {
        didSet {
            let clamped = volume.isFinite ? min(max(volume, 0.10), 1.0) : 0.90
            if clamped != volume {
                volume = clamped
                return
            }
            applyActiveProfile()
        }
    }
    @Published var ratioSet: IntervalRatioSet = .justIntonation {
        didSet { refreshIntervals() }
    }
    @Published private(set) var intervalRootStep: Int32?
    @Published private(set) var intervals: [IntervalReference] = []
    @Published private(set) var playingIntervalId: String?

    private let toneProvider: (TunarConfig) -> [ReferenceTone]
    private let player: ReferenceTonePlaying
    private let referenceCore: ReferenceToneCoreProviding
    private var lastA4Hz: Double
    private var lastTemperament: UInt8

    init(
        initialConfig: TunarConfig,
        toneProvider: @escaping (TunarConfig) -> [ReferenceTone] = CorePresets.referenceTones,
        player: ReferenceTonePlaying = ReferenceTonePlayer(),
        referenceCore: ReferenceToneCoreProviding = RustReferenceToneCoreProvider()
    ) {
        tones = toneProvider(initialConfig)
        lastA4Hz = initialConfig.a4Hz
        lastTemperament = initialConfig.temperament
        self.toneProvider = toneProvider
        self.player = player
        self.referenceCore = referenceCore
        if let real = player as? ReferenceTonePlayer {
            real.onExternalStop = { [weak self] in
                self?.playingStep = nil
                self?.playingIntervalId = nil
            }
        }
        refreshIntervals()
    }

    func open() {
        isOpen = true
        refreshIntervals()
    }

    func toggle(_ tone: ReferenceTone) {
        if playingStep == tone.stepFromA4 {
            player.stop()
            playingStep = nil
            selectedStep = tone.stepFromA4
        } else {
            applyProfileFor(frequencyHz: tone.frequencyHz)
            player.play(frequencyHz: tone.frequencyHz)
            selectedStep = tone.stepFromA4
            playingStep = tone.stepFromA4
            playingIntervalId = nil
            intervalRootStep = tone.stepFromA4
            refreshIntervals()
        }
    }

    func selectIntervalRoot(_ tone: ReferenceTone?) {
        intervalRootStep = tone?.stepFromA4
        playingIntervalId = nil
        refreshIntervals()
    }

    func playInterval(_ interval: IntervalReference) {
        if playingIntervalId == interval.id {
            player.stop()
            playingIntervalId = nil
        } else {
            applyProfileFor(frequencyHz: interval.frequencyHz)
            player.play(frequencyHz: interval.frequencyHz)
            playingStep = nil
            playingIntervalId = interval.id
        }
    }

    func refresh(_ config: TunarConfig) {
        lastA4Hz = config.a4Hz
        lastTemperament = config.temperament
        player.stop()
        selectedStep = nil
        playingStep = nil
        playingIntervalId = nil
        intervalRootStep = nil
        tones = toneProvider(config)
        refreshIntervals()
    }

    /// 仅在 A4 或平均律实际变化时刷新，避免切 Tab 回来误清空上次选择。
    func refreshIfScaleChanged(_ config: TunarConfig) {
        guard config.a4Hz != lastA4Hz || config.temperament != lastTemperament else { return }
        refresh(config)
    }

    func close() {
        isOpen = false
    }

    func toggleSelected() {
        guard let selectedStep else { return }
        if playingStep != nil {
            player.stop()
            playingStep = nil
            return
        }
        guard let tone = tones.first(where: { $0.stepFromA4 == selectedStep }) else { return }
        applyProfileFor(frequencyHz: tone.frequencyHz)
        player.play(frequencyHz: tone.frequencyHz)
        playingStep = selectedStep
        playingIntervalId = nil
    }

    func stopForBackground() {
        player.stop()
        playingStep = nil
        playingIntervalId = nil
    }

    private func refreshIntervals() {
        let root = intervalRootStep.flatMap { step in tones.first(where: { $0.stepFromA4 == step }) }
            ?? tones.first(where: { $0.stepFromA4 == 0 })
            ?? tones.first
        intervalRootStep = root?.stepFromA4
        guard let root else {
            intervals = []
            return
        }
        intervals = referenceCore.intervalReferences(
            rootHz: root.frequencyHz,
            a4Hz: lastA4Hz,
            ratioSet: ratioSet
        )
    }

    private func applyActiveProfile() {
        if let step = playingStep, let tone = tones.first(where: { $0.stepFromA4 == step }) {
            applyProfileFor(frequencyHz: tone.frequencyHz)
        } else if let id = playingIntervalId, let item = intervals.first(where: { $0.id == id }) {
            applyProfileFor(frequencyHz: item.frequencyHz)
        }
    }

    private func applyProfileFor(frequencyHz: Double) {
        let profile = referenceCore.referenceToneProfile(
            frequencyHz: frequencyHz,
            sampleRate: 48_000.0,
            timbre: timbre,
            volume: volume
        )
        player.setHarmonicProfile(profile.harmonicGains)
    }
}
