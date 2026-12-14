import Foundation

/// 应用语言偏好（支持跟随系统、简体中文、英文运行时切换）。
enum AppLanguage: String, CaseIterable {
    case system
    case zhCN = "zh-CN"
    case en

    func resolvesToEnglish(preferredLanguages: [String] = Locale.preferredLanguages) -> Bool {
        switch self {
        case .system:
            guard let first = preferredLanguages.first?.lowercased() else { return false }
            return !first.hasPrefix("zh")
        case .zhCN:
            return false
        case .en:
            return true
        }
    }

    func label(isEnglish: Bool) -> String {
        switch self {
        case .system: return CommercialStrings.text(isEnglish, zh: "跟随系统", en: "System Default")
        case .zhCN: return "简体中文"
        case .en: return "English"
        }
    }
}

enum CommercialStrings {
    static func text(_ isEnglish: Bool, zh: String, en: String) -> String {
        isEnglish ? en : zh
    }

    static func formatRemainingTrial(_ seconds: UInt64, isEnglish: Bool) -> String {
        let hours = seconds / 3600
        let minutes = (seconds % 3600) / 60
        return isEnglish
            ? "24h Pro Trial · \(hours)h \(minutes)m left"
            : "Pro 试用中 · 剩余 \(hours) 小时 \(minutes) 分钟"
    }
}
