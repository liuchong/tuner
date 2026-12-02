import Foundation

/// 音叉浮窗状态。打开浮窗不会接管或停止麦克风采集。
@MainActor
final class TuningForkViewModel: ObservableObject {
    @Published private(set) var isOpen = false
    @Published private(set) var tones: [ReferenceTone]
    @Published private(set) var selectedStep: Int32?
    @Published private(set) var playingStep: Int32?

    private let toneProvider: (TunarConfig) -> [ReferenceTone]
    private let player: ReferenceTonePlaying
    private var lastA4Hz: Double
    private var lastTemperament: UInt8

    init(
        initialConfig: TunarConfig,
        toneProvider: @escaping (TunarConfig) -> [ReferenceTone] = CorePresets.referenceTones,
        player: ReferenceTonePlaying = ReferenceTonePlayer()
    ) {
        tones = toneProvider(initialConfig)
        lastA4Hz = initialConfig.a4Hz
        lastTemperament = initialConfig.temperament
        self.toneProvider = toneProvider
        self.player = player
        if let real = player as? ReferenceTonePlayer {
            real.onExternalStop = { [weak self] in self?.playingStep = nil }
        }
    }

    func open() {
        isOpen = true
    }

    func toggle(_ tone: ReferenceTone) {
        if playingStep == tone.stepFromA4 {
            player.stop()
            playingStep = nil
            selectedStep = tone.stepFromA4
        } else {
            player.play(frequencyHz: tone.frequencyHz)
            selectedStep = tone.stepFromA4
            playingStep = tone.stepFromA4
        }
    }

    func refresh(_ config: TunarConfig) {
        lastA4Hz = config.a4Hz
        lastTemperament = config.temperament
        player.stop()
        selectedStep = nil
        playingStep = nil
        tones = toneProvider(config)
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
        player.play(frequencyHz: tone.frequencyHz)
        playingStep = selectedStep
    }

    func stopForBackground() {
        player.stop()
        playingStep = nil
    }
}
