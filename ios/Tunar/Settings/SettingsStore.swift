import Foundation
import SwiftUI
#if os(iOS)
import UIKit
#elseif os(macOS)
import AppKit
#endif

struct LumenTextFieldStyle: TextFieldStyle {
    func _body(configuration: TextField<Self._Label>) -> some View {
        configuration
            .textFieldStyle(.plain)
            .padding(.horizontal, 14)
            .frame(minHeight: 44)
            .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 18))
            .overlay(RoundedRectangle(cornerRadius: 18).stroke(.secondary.opacity(0.25)))
    }
}

enum AppBuild {
    static let label: String = {
        let info = Bundle.main.infoDictionary
        let base = info?["CFBundleShortVersionString"] as? String ?? "0.0.0"
        #if DEBUG
        // Packaged builds supply CURRENT_PROJECT_VERSION. Xcode also embeds the
        // preprocessing clock for local builds started directly in the IDE.
        if let build = info?["CFBundleVersion"] as? String, build != "1" {
            return "\(base)+\(build) · 测试开发版"
        }
        let clock = (info?["TunarBuildClock"] as? String ?? "").replacingOccurrences(of: "\"", with: "")
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "MMM d yyyy HH:mm:ss"
        guard let date = formatter.date(from: clock) else { return "\(base) · 测试开发版" }
        return "\(base)+\(Int(date.timeIntervalSince1970)) · 测试开发版"
        #else
        return base
        #endif
    }()
}

/// 主题模式。
enum ThemeMode: String, CaseIterable {
    case system, light, dark
    var label: String {
        switch self {
        case .system: return "跟随系统"
        case .light: return "浅色"
        case .dark: return "深色"
        }
    }
}

/// 设置存储（UserDefaults 持久化，与引擎即时同步）。
@MainActor
final class SettingsStore: ObservableObject {
    static let shared = SettingsStore()

    @Published var a4Hz: Double { didSet { save("a4Hz", a4Hz); applyToEngine() } }
    @Published var solfegeSystem: SolfegeSystem {
        didSet { save("solfegeSystem", solfegeSystem.index); applyToEngine() }
    }
    @Published var keyTonicPc: Int { didSet { save("keyTonicPc", keyTonicPc); applyToEngine() } }
    @Published var keyMode: ModeKind {
        didSet { save("keyMode", keyMode.index); applyToEngine() }
    }
    @Published var noiseGateDbfs: Double {
        didSet {
            save("noiseGateDbfs", noiseGateDbfs)
            if !suppressApply { gateMode = .manual; applyToEngine() }
        }
    }
    @Published var themeMode: ThemeMode {
        didSet { save("themeMode", themeMode.rawValue); objectWillChange.send() }
    }
    @Published var hapticsEnabled: Bool {
        didSet { save("hapticsEnabled", hapticsEnabled); TunarHaptics.shared.enabled = hapticsEnabled }
    }
    @Published var proMode: Bool { didSet { save("proMode", proMode) } }
    @Published var temperament: Int {
        didSet { save("temperament", temperament); applyToEngine() }
    }
    @Published var language: AppLanguage {
        didSet { save("appLanguage", language.rawValue) }
    }

    @Published var gateMode: GateMode { didSet { save("input.gateMode", InputPolicyChoices.gates.firstIndex(of:gateMode) ?? 0);applyToEngine() } }
    @Published var inputProfile: InputProfile { didSet { save("input.profile",InputPolicyChoices.profiles.firstIndex(of:inputProfile) ?? 1);applyToEngine() } }
    @Published var responseMode: ResponseMode { didSet { save("input.response",InputPolicyChoices.responses.firstIndex(of:responseMode) ?? 1);applyToEngine() } }
    @Published var holdMode: HoldMode { didSet { save("input.hold",InputPolicyChoices.holds.firstIndex(of:holdMode) ?? 3);applyToEngine() } }
    @Published var gateHysteresisDb: Double { didSet {save("input.hysteresis",gateHysteresisDb);applyToEngine()} }
    private let defaults: UserDefaults
    private let synchronizeEngine: Bool
    private var suppressApply = false
    var inputPolicy: InputPolicy {InputPolicy(gateMode:gateMode,profile:inputProfile,manualOpenDbfs:Float(noiseGateDbfs),manualHysteresisDb:Float(gateHysteresisDb),response:responseMode,hold:holdMode)}
    func restoreInputDefaults(){
        suppressApply = true
        noiseGateDbfs = -45
        gateHysteresisDb = 3
        inputProfile = .general
        responseMode = .balanced
        holdMode = .untilNext
        gateMode = .auto
        suppressApply = false
        applyToEngine()
    }


    init(defaults: UserDefaults = .standard, synchronizeEngine: Bool = true) {
        self.defaults=defaults;self.synchronizeEngine=synchronizeEngine
        let d = defaults
        func choice<T>(_ key:String,_ values:[T],_ fallback:Int)->T {let index=d.object(forKey:key) as? Int ?? fallback;return values.indices.contains(index) ? values[index] : values[fallback]}
        gateMode=choice("input.gateMode",InputPolicyChoices.gates,d.object(forKey:"noiseGateDbfs") == nil ? 0 : 1)
        inputProfile=choice("input.profile",InputPolicyChoices.profiles,1)
        responseMode=choice("input.response",InputPolicyChoices.responses,1)
        holdMode=choice("input.hold",InputPolicyChoices.holds,3)
        gateHysteresisDb=d.object(forKey:"input.hysteresis") as? Double ?? 3

        a4Hz = d.object(forKey: "a4Hz") as? Double ?? 440.0
        solfegeSystem = SolfegeSystem.from(index: d.object(forKey: "solfegeSystem") as? Int ?? 2)
        keyTonicPc = d.object(forKey: "keyTonicPc") as? Int ?? 0
        keyMode = ModeKind.from(index: d.object(forKey: "keyMode") as? Int ?? 5)
        noiseGateDbfs = d.object(forKey: "noiseGateDbfs") as? Double ?? -45.0
        themeMode = ThemeMode(rawValue: d.string(forKey: "themeMode") ?? "") ?? .system
        hapticsEnabled = d.object(forKey: "hapticsEnabled") as? Bool ?? true
        proMode = d.object(forKey: "proMode") as? Bool ?? false
        temperament = d.object(forKey: "temperament") as? Int ?? 12
        language = AppLanguage(rawValue: d.string(forKey: "appLanguage") ?? "") ?? .system
        TunarHaptics.shared.enabled = hapticsEnabled
    }

    private func save(_ key: String, _ value: Any) {
        defaults.set(value, forKey: key)
    }

    var key: KeyMode {
        get { KeyMode(tonicPc: UInt8(keyTonicPc), mode: keyMode) }
        set {
            keyTonicPc = Int(newValue.tonicPc)
            keyMode = newValue.mode
        }
    }

    var effectiveDarkScheme: Bool {
        switch themeMode {
        case .system:
            #if os(iOS)
            return UITraitCollection.current.userInterfaceStyle == .dark
            #else
            return NSApp.effectiveAppearance.bestMatch(
                from: [.darkAqua, .aqua]
            ) == .darkAqua
            #endif
        case .light: return false
        case .dark: return true
        }
    }

    func toTunarConfig() -> TunarConfig {
        TunarConfig(
            sampleRate: CaptureHub.shared.config.sampleRate,
            frameHopSamples: CaptureHub.shared.config.frameHopSamples,
            a4Hz: a4Hz,
            noiseGateDbfs: Float(noiseGateDbfs),
            solfege: solfegeSystem,
            key: key,
            temperament: UInt8(temperament)
        )
    }

    func effectiveDarkScheme(system: ColorScheme) -> Bool {
        switch themeMode {
        case .system: return system == .dark
        case .light: return false
        case .dark: return true
        }
    }

    /// 应用设置到运行中的引擎（即时生效）。
    func applyToEngine() {
        guard synchronizeEngine, !suppressApply else { return }
        CaptureHub.shared.applyConfig(toTunarConfig())
        CaptureHub.shared.applyInputPolicy(inputPolicy)
    }
}

extension SolfegeSystem {
    var index: Int {
        switch self {
        case .fixedDo: return 0
        case .movableDo: return 1
        case .numbered: return 2
        case .chinese: return 3
        }
    }

    static func from(index: Int) -> SolfegeSystem {
        switch index {
        case 0: return .fixedDo
        case 1: return .movableDo
        case 2: return .numbered
        default: return .chinese
        }
    }

    var label: String {
        switch self {
        case .fixedDo: return "固定 Do"
        case .movableDo: return "首调 Do"
        case .numbered: return "简谱数字"
        case .chinese: return "宫商角徵羽"
        }
    }
}

extension ModeKind {
    var index: Int {
        switch self {
        case .gong: return 0
        case .shang: return 1
        case .jue: return 2
        case .zhi: return 3
        case .yu: return 4
        case .major: return 5
        case .minor: return 6
        }
    }

    static func from(index: Int) -> ModeKind {
        switch index {
        case 0: return .gong
        case 1: return .shang
        case 2: return .jue
        case 3: return .zhi
        case 4: return .yu
        case 5: return .major
        default: return .minor
        }
    }

    var label: String {
        switch self {
        case .gong: return "宫"
        case .shang: return "商"
        case .jue: return "角"
        case .zhi: return "徵"
        case .yu: return "羽"
        case .major: return "大调"
        case .minor: return "小调"
        }
    }
}

enum Tonic {
    static let labels = ["C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B"]
}
