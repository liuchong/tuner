import Combine
import Foundation

protocol MetronomePresetCoreProviding {
    func defaultPresets() -> [MetronomePreset]
    func validatePreset(_ preset: MetronomePreset) throws -> MetronomePreset
    func encodePresetsJson(_ presets: [MetronomePreset]) throws -> String
    func decodePresetsJson(_ json: String) throws -> [MetronomePreset]
}

struct RustMetronomePresetCoreProvider: MetronomePresetCoreProviding {
    func defaultPresets() -> [MetronomePreset] { CorePresets.defaultMetronomePresets() }
    func validatePreset(_ preset: MetronomePreset) throws -> MetronomePreset {
        try CorePresets.validateMetronomePreset(preset)
    }
    func encodePresetsJson(_ presets: [MetronomePreset]) throws -> String {
        try CorePresets.encodeMetronomePresetsJson(presets)
    }
    func decodePresetsJson(_ json: String) throws -> [MetronomePreset] {
        try CorePresets.decodeMetronomePresetsJson(json)
    }
}

extension TickAccent {
    var persistName: String {
        switch self {
        case .accent: return "accent"
        case .normal: return "normal"
        case .muted: return "muted"
        }
    }

    static func from(persistName: String) -> TickAccent {
        switch persistName {
        case "accent": return .accent
        case "muted": return .muted
        default: return .normal
        }
    }
}

/// 节拍器面板 ViewModel（与 Android MetronomeViewModel 同构；节奏调度全在 core）。
@MainActor
final class MetronomeViewModel: ObservableObject {
    struct BeatSwing: Equatable {
        let atMs: UInt64
        let durationMs: Double
        let direction: Double

        func angle(at uptime: TimeInterval) -> Double {
            let progress = min(1, max(0, (uptime * 1000 - Double(atMs)) / durationMs))
            return direction * 26 * cos(.pi * progress)
        }
    }

    @Published private(set) var swing: BeatSwing?
    static let bpmMin = 30.0
    static let bpmMax = 250.0
    private static let presetsStorageKey = "metronome_presets_json"
    private var isRestoring = false

    @Published var bpm: Double = 120.0 {
        didSet {
            guard !isRestoring else { return }
            apply { $0.setBpm(bpm: bpm) }
            save()
        }
    }
    @Published var beatsPerBar: Int = 4 {
        didSet { if !isRestoring { save() } }
    }
    @Published var beatUnit: Int = 4 {
        didSet { if !isRestoring { save() } }
    }
    @Published var accents: [TickAccent] = MetronomeViewModel.defaultAccents(4) {
        didSet {
            guard !isRestoring else { return }
            apply { $0.setAccents(accents: accents) }
            save()
        }
    }
    @Published var accentSound: TickSoundKind = .bell {
        didSet {
            guard !isRestoring else { return }
            applySounds()
            save()
        }
    }
    @Published var normalSound: TickSoundKind = .click {
        didSet {
            guard !isRestoring else { return }
            applySounds()
            save()
        }
    }
    @Published private(set) var playing = false
    @Published private(set) var currentBeat = -1
    @Published private(set) var flashSeq: Int = 0
    @Published private(set) var presets: [MetronomePreset] = []
    @Published private(set) var activePresetId: String?
    @Published var presetError: String?

    private let factory: MetronomeEngineFactory
    private let player: MetronomePlayer
    private let sounds: [TickSoundKind: [Float]]
    private let clock: () -> UInt64
    private let defaults: UserDefaults
    private let presetCore: MetronomePresetCoreProviding
    private var engine: MetronomeEngine?
    private var playEpoch: UInt64 = 0
    private var cancellables = Set<AnyCancellable>()

    init(
        factory: MetronomeEngineFactory = UniffiFactories.metronome,
        player: MetronomePlayer = MetronomePlayer(),
        sounds: [TickSoundKind: [Float]] = TickSounds.buildAll(),
        clock: @escaping () -> UInt64 = {
            UInt64(ProcessInfo.processInfo.systemUptime * 1000)
        },
        defaults: UserDefaults = .standard,
        presetCore: MetronomePresetCoreProviding = RustMetronomePresetCoreProvider()
    ) {
        self.factory = factory
        self.player = player
        self.sounds = sounds
        self.clock = clock
        self.defaults = defaults
        self.presetCore = presetCore
        isRestoring = true
        restore()
        isRestoring = false
        loadPresets()
        engine = factory.create(config: currentConfig())
        applySounds()

        player.ticks
            .receive(on: DispatchQueue.main)
            .sink { [weak self] ev in
                guard let self, self.playing else { return }
                let epoch = self.playEpoch
                let duration = 240_000 / self.bpm / Double(self.beatUnit)
                let waitMs = Int64(ev.atMs) - Int64(self.clock())
                if waitMs > 0 {
                    Task { @MainActor [weak self] in
                        try? await Task.sleep(nanoseconds: UInt64(waitMs) * 1_000_000)
                        guard let self, self.playing, self.playEpoch == epoch else { return }
                        self.present(ev, duration: duration)
                    }
                } else {
                    self.present(ev, duration: duration)
                }
            }
            .store(in: &cancellables)
    }

    private func present(_ event: TickEvent, duration: Double) {
        swing = BeatSwing(atMs: event.atMs, durationMs: duration, direction: -(swing?.direction ?? -1))
        currentBeat = event.beatIndex
        flashSeq += 1
    }

    static func defaultAccents(_ beats: Int) -> [TickAccent] {
        (0..<beats).map { $0 == 0 ? TickAccent.accent : TickAccent.normal }
    }

    static let commonTimeSignatures: [(Int, Int)] = [
        (1, 4), (2, 4), (3, 4), (4, 4), (5, 4), (6, 4),
        (3, 8), (6, 8), (9, 8), (12, 8),
    ]

    private func loadPresets() {
        if let raw = defaults.string(forKey: Self.presetsStorageKey),
           !raw.isEmpty,
           let decoded = try? presetCore.decodePresetsJson(raw) {
            presets = decoded
        } else {
            presets = presetCore.defaultPresets()
        }
    }

    func applyPreset(_ preset: MetronomePreset) {
        let clampedBpm = preset.bpm.clamped(to: Self.bpmMin...Self.bpmMax)
        let beats = Int(preset.beatsPerBar)
        let unit = Int(preset.beatUnit)
        let resolvedAccents = preset.accents.count == beats ? preset.accents : Self.defaultAccents(beats)
        let resolvedAccentSound = soundFromId(preset.accentSoundId, fallback: .bell)
        let resolvedNormalSound = soundFromId(preset.normalSoundId, fallback: .click)

        isRestoring = true
        bpm = clampedBpm
        beatsPerBar = beats
        beatUnit = unit
        accents = resolvedAccents
        accentSound = resolvedAccentSound
        normalSound = resolvedNormalSound
        isRestoring = false

        activePresetId = preset.id
        presetError = nil
        apply {
            $0.setBpm(bpm: clampedBpm)
            $0.setTimeSignature(beats: UInt8(beats), unit: UInt8(unit))
            $0.setAccents(accents: resolvedAccents)
        }
        applySounds()
        save()
    }

    @discardableResult
    func saveCurrentAsPreset(name: String, id: String = UUID().uuidString) -> Bool {
        do {
            let candidate = try presetCore.validatePreset(
                MetronomePreset(
                    id: id,
                    name: name,
                    bpm: bpm,
                    beatsPerBar: UInt8(beatsPerBar),
                    beatUnit: UInt8(beatUnit),
                    accents: accents,
                    accentSoundId: accentSound.rawValue,
                    normalSoundId: normalSound.rawValue
                )
            )
            let updated = presets + [candidate]
            let json = try presetCore.encodePresetsJson(updated)
            defaults.set(json, forKey: Self.presetsStorageKey)
            presets = updated
            activePresetId = candidate.id
            presetError = nil
            return true
        } catch {
            presetError = error.localizedDescription
            return false
        }
    }

    @discardableResult
    func renamePreset(id: String, newName: String) -> Bool {
        guard let index = presets.firstIndex(where: { $0.id == id }) else { return false }
        var item = presets[index]
        item.name = newName
        do {
            let validated = try presetCore.validatePreset(item)
            var updated = presets
            updated[index] = validated
            let json = try presetCore.encodePresetsJson(updated)
            defaults.set(json, forKey: Self.presetsStorageKey)
            presets = updated
            presetError = nil
            return true
        } catch {
            presetError = error.localizedDescription
            return false
        }
    }

    func deletePreset(id: String) {
        let updated = presets.filter { $0.id != id }
        if let json = try? presetCore.encodePresetsJson(updated) {
            defaults.set(json, forKey: Self.presetsStorageKey)
            presets = updated
            if activePresetId == id { activePresetId = nil }
            presetError = nil
        }
    }

    private func soundFromId(_ raw: String, fallback: TickSoundKind) -> TickSoundKind {
        let normalized = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .replacingOccurrences(of: "_", with: "")
            .replacingOccurrences(of: "-", with: "")
        return TickSoundKind.allCases.first {
            $0.rawValue.lowercased().replacingOccurrences(of: "_", with: "") == normalized
        } ?? fallback
    }

    private func currentConfig() -> MetronomeConfig {
        MetronomeConfig(
            sampleRate: TickSounds.sampleRate,
            bpm: bpm,
            beatsPerBar: UInt8(beatsPerBar),
            beatUnit: UInt8(beatUnit),
            accents: accents
        )
    }

    private func apply(_ f: (MetronomeEngine) -> Void) {
        engine.map(f)
    }

    private func applySounds() {
        apply {
            $0.setClickSamples(
                accent: sounds[accentSound] ?? TickSounds.synthesize(accentSound),
                normal: sounds[normalSound] ?? TickSounds.synthesize(normalSound)
            )
        }
    }

    func setBpm(_ v: Double) {
        bpm = v.clamped(to: Self.bpmMin...Self.bpmMax)
    }

    func adjustBpm(_ delta: Double) { setBpm(bpm + delta) }

    func tap() {
        let tsSamples = UInt64(Double(clock()) * TickSounds.sampleRate / 1000.0)
        engine.map { setBpm($0.tap(timestampSamples: tsSamples)) }
    }

    func setTimeSignature(beats: Int, unit: Int) {
        beatsPerBar = beats
        beatUnit = unit
        accents = Self.defaultAccents(beats)
        apply { $0.setTimeSignature(beats: UInt8(beats), unit: UInt8(unit)) }
    }

    func cycleAccent(_ index: Int) {
        guard accents.indices.contains(index) else { return }
        accents[index] = switch accents[index] {
        case .accent: .normal
        case .normal: .muted
        case .muted: .accent
        }
    }

    func togglePlay() {
        if playing { pause() } else { play() }
    }

    func play() {
        guard !playing else { return }
        playEpoch &+= 1
        engine.map { $0.start(atSample: 0) }
        engine.map { player.start(engine: $0) }
        playing = true
        ReferenceToneActivity.shared.register(self){ [weak self] in self?.pause() }
    }

    func pause() {
        guard playing else { return }
        playEpoch &+= 1
        player.stop()
        engine.map { $0.stop() }
        playing = false
        swing = nil
        ReferenceToneActivity.shared.set(self,active:false)
        currentBeat = -1
    }

    // MARK: 持久化（UserDefaults）

    private func save() {
        let d = defaults
        d.set(bpm, forKey: "metro_bpm")
        d.set(beatsPerBar, forKey: "metro_beats")
        d.set(beatUnit, forKey: "metro_unit")
        d.set(accents.map(\.persistName), forKey: "metro_accents")
        d.set(accentSound.rawValue, forKey: "metro_accent_sound")
        d.set(normalSound.rawValue, forKey: "metro_normal_sound")
    }

    private func restore() {
        let d = defaults
        bpm = (d.object(forKey: "metro_bpm") as? Double ?? 120.0).clamped(to: Self.bpmMin...Self.bpmMax)
        beatsPerBar = d.object(forKey: "metro_beats") as? Int ?? 4
        beatUnit = d.object(forKey: "metro_unit") as? Int ?? 4
        if let raw = d.array(forKey: "metro_accents") as? [String] {
            let a = raw.map(TickAccent.from(persistName:))
            accents = a.count == beatsPerBar ? a : Self.defaultAccents(beatsPerBar)
        } else {
            accents = Self.defaultAccents(beatsPerBar)
        }
        accentSound = TickSoundKind(rawValue: d.string(forKey: "metro_accent_sound") ?? "") ?? .bell
        normalSound = TickSoundKind(rawValue: d.string(forKey: "metro_normal_sound") ?? "") ?? .click
    }
}
