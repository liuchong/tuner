import Foundation
// 生成的 tunar_core.swift 直接编译进 App target，类型无需 import。

private func coreCentsBetween(freq: Double, target: Double) -> Double? {
    centsBetween(freqHz: freq, targetHz: target)
}

private func coreMidiToFreq(midi: Int32, a4Hz: Double) -> Double {
    midiToFreq(midi: midi, a4Hz: a4Hz)
}

private func coreWindFingeringChart(
    variantId: String,
    tongyinDegree: UInt8,
    scope: FingeringScope
) -> WindChart? {
    windFingeringChart(variantId: variantId, tongyinDegree: tongyinDegree, scope: scope)
}

private func coreEvaluateEntitlement(
    lifetimeUnlocked: Bool,
    trialExpiresAtEpochSecs: UInt64?,
    nowEpochSecs: UInt64
) -> EntitlementState {
    evaluateEntitlement(
        lifetimeUnlocked: lifetimeUnlocked,
        trialExpiresAtEpochSecs: trialExpiresAtEpochSecs,
        nowEpochSecs: nowEpochSecs
    )
}

private func coreGrantRewardedTrial(
    currentExpiresAtEpochSecs: UInt64?,
    nowEpochSecs: UInt64,
    durationSecs: UInt64
) -> UInt64 {
    grantRewardedTrial(
        currentExpiresAtEpochSecs: currentExpiresAtEpochSecs,
        nowEpochSecs: nowEpochSecs,
        durationSecs: durationSecs
    )
}

private func coreIsFeatureUnlocked(state: EntitlementState, feature: ProFeature) -> Bool {
    isFeatureUnlocked(state: state, feature: feature)
}

private func coreIsStringTuningPro(instrumentId: String, tuningId: String) -> Bool {
    isStringTuningPro(instrumentId: instrumentId, tuningId: tuningId)
}

private func coreIsWindVariantPro(instrumentId: String, variantId: String) -> Bool {
    isWindVariantPro(instrumentId: instrumentId, variantId: variantId)
}

private func coreIsMetronomeSoundPro(soundId: String) -> Bool {
    isMetronomeSoundPro(soundId: soundId)
}

private func coreListProFeatures() -> [ProFeatureSpec] { listProFeatures() }
private func coreDefaultMetronomePresets() -> [MetronomePreset] { defaultMetronomePresets() }
private func coreValidateMetronomePreset(_ preset: MetronomePreset) throws -> MetronomePreset {
    try validateMetronomePreset(preset: preset)
}
private func coreEncodeMetronomePresetsJson(_ presets: [MetronomePreset]) throws -> String {
    try encodeMetronomePresetsJson(presets: presets)
}
private func coreDecodeMetronomePresetsJson(_ json: String) throws -> [MetronomePreset] {
    try decodeMetronomePresetsJson(json: json)
}
private func coreReferenceToneProfile(
    frequencyHz: Double,
    sampleRate: Double,
    timbre: ReferenceTimbre,
    volume: Float
) -> ReferenceToneProfile {
    referenceToneProfile(
        frequencyHz: frequencyHz,
        sampleRate: sampleRate,
        timbre: timbre,
        volume: volume
    )
}
private func coreListIntervalReferences(
    rootHz: Double,
    a4Hz: Double,
    ratioSet: IntervalRatioSet
) -> [IntervalReference] {
    listIntervalReferences(rootHz: rootHz, a4Hz: a4Hz, ratioSet: ratioSet)
}

/// 引擎门面协议（业务逻辑全在 Rust core；协议化便于 XCTest mock）。

protocol PitchEngine {
    func feed(pcm: [Float]) -> TunarEvent?
    func analyze(pcm: [Float]) -> AnalysisFrame
    func analyzeInput(pcm: [Float], context: InputFrameContext) throws -> AnalysisFrame
    func setInputPolicy(_ policy: InputPolicy) throws
    func inputStatus() -> InputStatus
    func presentationFrame() -> AnalysisFrame?
    func beginNoiseCalibration(outputActive: Bool) throws
    func confirmNoiseEnvironment() throws
    func cancelNoiseCalibration()
    func resetInputContext()
    func listReferenceTones() -> [ReferenceTone]
    func setA4(hz: Double)
    func setSolfege(system: SolfegeSystem, key: KeyMode)
    func setNoiseGate(dbfs: Float)
    func setTemperament(divisions: UInt8)
}

extension PitchEngine {
    func analyzeInput(pcm: [Float], context: InputFrameContext) throws -> AnalysisFrame { var frame=analyze(pcm:pcm);frame.samplePosition=context.samplePosition;return frame }
    func setInputPolicy(_ policy: InputPolicy) throws { }
    func inputStatus() -> InputStatus { defaultInputStatus() }
    func presentationFrame() -> AnalysisFrame? { nil }
    func beginNoiseCalibration(outputActive: Bool) throws { throw InputPolicyError.InvalidFrame }
    func confirmNoiseEnvironment() throws { throw InputPolicyError.NoCalibration }
    func cancelNoiseCalibration() { }
    func resetInputContext() { }
}

protocol MetronomeEngine {
    func render(frames: UInt32) -> RenderFrame
    func setBpm(bpm: Double)
    func setTimeSignature(beats: UInt8, unit: UInt8)
    func setAccents(accents: [TickAccent])
    func setClickSamples(accent: [Float], normal: [Float])
    func tap(timestampSamples: UInt64) -> Double
    func start(atSample: UInt64)
    func stop()
    func isRunning() -> Bool
}

protocol MetronomeEngineFactory {
    func create(config: MetronomeConfig) -> MetronomeEngine
}

protocol PitchEngineFactory {
    func create(config: TunarConfig) -> PitchEngine
}

// MARK: - UniFFI 实装

final class UniffiPitchEngine: PitchEngine {
    private let inner: TunarEngine
    init(config: TunarConfig) { inner = TunarEngine(config: config) }
    func feed(pcm: [Float]) -> TunarEvent? { inner.feed(pcm: pcm) }
    func analyze(pcm: [Float]) -> AnalysisFrame { inner.analyze(pcm: pcm) }
    func analyzeInput(pcm:[Float],context:InputFrameContext) throws -> AnalysisFrame {try inner.analyzeInput(pcm:pcm,context:context)}
    func setInputPolicy(_ policy:InputPolicy) throws {try inner.setInputPolicy(policy:policy)}
    func inputStatus()->InputStatus {inner.inputStatus()}
    func presentationFrame()->AnalysisFrame? {inner.presentationFrame()}
    func beginNoiseCalibration(outputActive:Bool) throws {try inner.beginNoiseCalibration(outputActive:outputActive)}
    func confirmNoiseEnvironment() throws {try inner.confirmNoiseEnvironment()}
    func cancelNoiseCalibration(){inner.cancelNoiseCalibration()}
    func resetInputContext(){inner.resetInputContext()}
    func listReferenceTones() -> [ReferenceTone] { inner.listReferenceTones() }
    func setA4(hz: Double) { inner.setA4(hz: hz) }
    func setSolfege(system: SolfegeSystem, key: KeyMode) { inner.setSolfege(system: system, key: key) }
    func setNoiseGate(dbfs: Float) { inner.setNoiseGate(dbfs: dbfs) }
    func setTemperament(divisions: UInt8) { inner.setTemperament(divisions: divisions) }
}

final class UniffiMetronomeEngine: MetronomeEngine {
    private let inner: Metronome
    init(config: MetronomeConfig) { inner = Metronome(config: config) }
    func render(frames: UInt32) -> RenderFrame { inner.render(frames: frames) }
    func setBpm(bpm: Double) { inner.setBpm(bpm: bpm) }
    func setTimeSignature(beats: UInt8, unit: UInt8) { inner.setTimeSignature(beats: beats, unit: unit) }
    func setAccents(accents: [TickAccent]) { inner.setAccents(accents: accents) }
    func setClickSamples(accent: [Float], normal: [Float]) { inner.setClickSamples(accent: accent, normal: normal) }
    func tap(timestampSamples: UInt64) -> Double { inner.tap(timestampSamples: timestampSamples) }
    func start(atSample: UInt64) { inner.start(atSample: atSample) }
    func stop() { inner.stop() }
    func isRunning() -> Bool { inner.isRunning() }
}

struct UniffiFactories {
    nonisolated(unsafe) static let pitch: any PitchEngineFactory = PitchFactory()
    nonisolated(unsafe) static let metronome: any MetronomeEngineFactory = MetronomeFactory()

    struct PitchFactory: PitchEngineFactory {
        func create(config: TunarConfig) -> PitchEngine { UniffiPitchEngine(config: config) }
    }
    struct MetronomeFactory: MetronomeEngineFactory {
        func create(config: MetronomeConfig) -> MetronomeEngine { UniffiMetronomeEngine(config: config) }
    }
}

// MARK: - 全局查询（core 预设，UI 不做业务计算）

enum CorePresets {
    static func instruments() -> [Instrument] { listInstruments() }
    static func tunings(instrumentId: String) -> [Tuning] { listTunings(instrumentId: instrumentId) }
    static func windVariants(instrumentId: String) -> [WindVariant] {
        listWindVariants(instrumentId: instrumentId)
    }
    static func windFingeringChart(
        variantId: String,
        tongyinDegree: UInt8,
        scope: FingeringScope
    ) -> WindChart? {
        coreWindFingeringChart(
            variantId: variantId, tongyinDegree: tongyinDegree, scope: scope
        )
    }
    static func centsBetween(freq: Double, target: Double) -> Double? {
        coreCentsBetween(freq: freq, target: target)
    }
    static func midiToFreq(midi: Int32, a4Hz: Double) -> Double {
        coreMidiToFreq(midi: midi, a4Hz: a4Hz)
    }
    static func referenceTones(config: TunarConfig) -> [ReferenceTone] {
        UniffiPitchEngine(config: config).listReferenceTones()
    }
    static func toolTones() -> [ToolTone] { listToolTones() }

    static func evaluateEntitlement(
        lifetimeUnlocked: Bool,
        trialExpiresAtEpochSecs: UInt64?,
        nowEpochSecs: UInt64
    ) -> EntitlementState {
        coreEvaluateEntitlement(
            lifetimeUnlocked: lifetimeUnlocked,
            trialExpiresAtEpochSecs: trialExpiresAtEpochSecs,
            nowEpochSecs: nowEpochSecs
        )
    }

    static func grantRewardedTrial(
        currentExpiresAtEpochSecs: UInt64?,
        nowEpochSecs: UInt64,
        durationSecs: UInt64
    ) -> UInt64 {
        coreGrantRewardedTrial(
            currentExpiresAtEpochSecs: currentExpiresAtEpochSecs,
            nowEpochSecs: nowEpochSecs,
            durationSecs: durationSecs
        )
    }

    static func isFeatureUnlocked(state: EntitlementState, feature: ProFeature) -> Bool {
        coreIsFeatureUnlocked(state: state, feature: feature)
    }

    static func isStringTuningPro(instrumentId: String, tuningId: String) -> Bool {
        coreIsStringTuningPro(instrumentId: instrumentId, tuningId: tuningId)
    }

    static func isWindVariantPro(instrumentId: String, variantId: String) -> Bool {
        coreIsWindVariantPro(instrumentId: instrumentId, variantId: variantId)
    }

    static func isMetronomeSoundPro(soundId: String) -> Bool {
        coreIsMetronomeSoundPro(soundId: soundId)
    }

    static func proFeatures() -> [ProFeatureSpec] { coreListProFeatures() }
    static func defaultMetronomePresets() -> [MetronomePreset] { coreDefaultMetronomePresets() }

    static func validateMetronomePreset(_ preset: MetronomePreset) throws -> MetronomePreset {
        try coreValidateMetronomePreset(preset)
    }

    static func encodeMetronomePresetsJson(_ presets: [MetronomePreset]) throws -> String {
        try coreEncodeMetronomePresetsJson(presets)
    }

    static func decodeMetronomePresetsJson(_ json: String) throws -> [MetronomePreset] {
        try coreDecodeMetronomePresetsJson(json)
    }

    static func referenceToneProfile(
        frequencyHz: Double,
        sampleRate: Double,
        timbre: ReferenceTimbre,
        volume: Float
    ) -> ReferenceToneProfile {
        coreReferenceToneProfile(
            frequencyHz: frequencyHz,
            sampleRate: sampleRate,
            timbre: timbre,
            volume: volume
        )
    }

    static func intervalReferences(
        rootHz: Double,
        a4Hz: Double,
        ratioSet: IntervalRatioSet
    ) -> [IntervalReference] {
        coreListIntervalReferences(rootHz: rootHz, a4Hz: a4Hz, ratioSet: ratioSet)
    }
}

/// 默认调音器配置（C 大调、简谱、A4=440、-45dBFS、12-TET）。
func defaultTunarConfig(sampleRate: Double = 44100.0) -> TunarConfig {
    TunarConfig(
        sampleRate: sampleRate,
        frameHopSamples: 1_024,
        a4Hz: 440.0,
        noiseGateDbfs: -45.0,
        solfege: .numbered,
        key: KeyMode(tonicPc: 0, mode: .major),
        temperament: 12
    )
}
