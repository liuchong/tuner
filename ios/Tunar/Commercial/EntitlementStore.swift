import Foundation

/// 权益读写与 Pro 门控核心抽象（全部业务归属委托 Rust CorePresets）。
protocol EntitlementEvaluating {
    func evaluateEntitlement(
        lifetimeUnlocked: Bool,
        trialExpiresAtEpochSecs: UInt64?,
        nowEpochSecs: UInt64
    ) -> EntitlementState

    func grantRewardedTrial(
        currentExpiresAtEpochSecs: UInt64?,
        nowEpochSecs: UInt64,
        durationSecs: UInt64
    ) -> UInt64

    func isFeatureUnlocked(state: EntitlementState, feature: ProFeature) -> Bool
    func isStringTuningPro(instrumentId: String, tuningId: String) -> Bool
    func isWindVariantPro(instrumentId: String, variantId: String) -> Bool
    func isMetronomeSoundPro(soundId: String) -> Bool
    func proFeatures() -> [ProFeatureSpec]
}

struct RustEntitlementEvaluator: EntitlementEvaluating {
    func evaluateEntitlement(
        lifetimeUnlocked: Bool,
        trialExpiresAtEpochSecs: UInt64?,
        nowEpochSecs: UInt64
    ) -> EntitlementState {
        CorePresets.evaluateEntitlement(
            lifetimeUnlocked: lifetimeUnlocked,
            trialExpiresAtEpochSecs: trialExpiresAtEpochSecs,
            nowEpochSecs: nowEpochSecs
        )
    }

    func grantRewardedTrial(
        currentExpiresAtEpochSecs: UInt64?,
        nowEpochSecs: UInt64,
        durationSecs: UInt64
    ) -> UInt64 {
        CorePresets.grantRewardedTrial(
            currentExpiresAtEpochSecs: currentExpiresAtEpochSecs,
            nowEpochSecs: nowEpochSecs,
            durationSecs: durationSecs
        )
    }

    func isFeatureUnlocked(state: EntitlementState, feature: ProFeature) -> Bool {
        CorePresets.isFeatureUnlocked(state: state, feature: feature)
    }

    func isStringTuningPro(instrumentId: String, tuningId: String) -> Bool {
        CorePresets.isStringTuningPro(instrumentId: instrumentId, tuningId: tuningId)
    }

    func isWindVariantPro(instrumentId: String, variantId: String) -> Bool {
        CorePresets.isWindVariantPro(instrumentId: instrumentId, variantId: variantId)
    }

    func isMetronomeSoundPro(soundId: String) -> Bool {
        CorePresets.isMetronomeSoundPro(soundId: soundId)
    }

    func proFeatures() -> [ProFeatureSpec] {
        CorePresets.proFeatures()
    }
}

/// Apple 双端共享商业化权益状态与升级弹窗控制器。
@MainActor
final class EntitlementStore: ObservableObject {
    static let shared = EntitlementStore()

    private static let lifetimeKey = "entitlement.lifetimeUnlocked"
    private static let trialExpiresKey = "entitlement.trialExpiresAtEpochSecs"

    @Published private(set) var state: EntitlementState
    @Published var isSheetVisible = false
    @Published private(set) var highlightedFeature: ProFeature?
    @Published private(set) var statusMessage: String?
    @Published private(set) var isBusy = false

    private let defaults: UserDefaults
    private let evaluator: EntitlementEvaluating
    private let billingProvider: ProBillingProvider
    private let rewardedAdProvider: RewardedAdProvider
    let bannerProvider: AdBannerProvider
    private let clockEpochSecs: () -> UInt64
    private let prepareAudioSilence: @MainActor () -> Void

    var priceLabel: String { billingProvider.productPriceLabel }
    var isLiveCommercialChannel: Bool { billingProvider.isLiveCommercialChannel }

    init(
        defaults: UserDefaults = .standard,
        evaluator: EntitlementEvaluating = RustEntitlementEvaluator(),
        billingProvider: ProBillingProvider? = nil,
        rewardedAdProvider: RewardedAdProvider? = nil,
        bannerProvider: AdBannerProvider? = nil,
        clockEpochSecs: @escaping () -> UInt64 = { UInt64(max(0, Date().timeIntervalSince1970)) },
        prepareAudioSilence: @escaping @MainActor () -> Void = {
            ReferenceToneActivity.shared.stopAll()
        }
    ) {
        self.defaults = defaults
        self.evaluator = evaluator
        self.billingProvider = billingProvider ?? OpenProBillingProvider()
        self.rewardedAdProvider = rewardedAdProvider ?? OpenRewardedAdProvider()
        self.bannerProvider = bannerProvider ?? OpenAdBannerProvider()
        self.clockEpochSecs = clockEpochSecs
        self.prepareAudioSilence = prepareAudioSilence

        let lifetime = defaults.bool(forKey: Self.lifetimeKey)
        let expiresRaw = defaults.object(forKey: Self.trialExpiresKey) as? UInt64
        self.state = evaluator.evaluateEntitlement(
            lifetimeUnlocked: lifetime,
            trialExpiresAtEpochSecs: expiresRaw,
            nowEpochSecs: clockEpochSecs()
        )
    }

    func refresh() {
        let lifetime = defaults.bool(forKey: Self.lifetimeKey)
        let expiresRaw = defaults.object(forKey: Self.trialExpiresKey) as? UInt64
        state = evaluator.evaluateEntitlement(
            lifetimeUnlocked: lifetime,
            trialExpiresAtEpochSecs: expiresRaw,
            nowEpochSecs: clockEpochSecs()
        )
    }

    var tier: EntitlementTier { state.tier }

    func isUnlocked(_ feature: ProFeature) -> Bool {
        evaluator.isFeatureUnlocked(state: state, feature: feature)
    }

    func isFeatureUnlocked(_ feature: ProFeature) -> Bool {
        evaluator.isFeatureUnlocked(state: state, feature: feature)
    }

    func statusSummary(isEnglish: Bool) -> String {
        switch state.tier {
        case .lifetimePro:
            return CommercialStrings.text(isEnglish, zh: "Pro 买断已永久解锁（含全功能与去广告）", en: "Pro Lifetime unlocked (all features & ad-free)")
        case .trial:
            let hours = max(1, (Int(state.remainingTrialSeconds) + 3599) / 3600)
            return CommercialStrings.text(isEnglish, zh: "Pro 试用中 · 剩余约 \(hours) 小时（去广告）", en: "Pro Trial active · ~\(hours)h left (ad-free)")
        case .free:
            return CommercialStrings.text(isEnglish, zh: "核心功能免费，高级音律/工作区等支持看广告试用或永久买断", en: "Core features free; watch an ad for 24h Pro trial or unlock Lifetime")
        }
    }

    func isStringTuningPro(instrumentId: String, tuningId: String) -> Bool {
        evaluator.isStringTuningPro(instrumentId: instrumentId, tuningId: tuningId)
    }

    func isWindVariantPro(instrumentId: String, variantId: String) -> Bool {
        evaluator.isWindVariantPro(instrumentId: instrumentId, variantId: variantId)
    }

    func isMetronomeSoundPro(soundId: String) -> Bool {
        evaluator.isMetronomeSoundPro(soundId: soundId)
    }

    func proFeatures() -> [ProFeatureSpec] {
        evaluator.proFeatures()
    }

    @discardableResult
    func requireOrPrompt(_ feature: ProFeature) -> Bool {
        refresh()
        if evaluator.isFeatureUnlocked(state: state, feature: feature) {
            return true
        }
        openUpgrade(feature)
        return false
    }

    func requireOrPrompt(_ feature: ProFeature, action: () -> Void) {
        if requireOrPrompt(feature) {
            action()
        }
    }

    func showUpgradeSheet(_ feature: ProFeature? = nil) {
        openUpgrade(feature)
    }

    func openUpgrade(_ feature: ProFeature? = nil) {
        statusMessage = nil
        highlightedFeature = feature
        isSheetVisible = true
    }

    func dismissUpgrade() {
        isSheetVisible = false
    }

    @discardableResult
    func watchAdFor24hTrial(isEnglish: Bool = false) async -> Bool {
        guard !isBusy else { return false }
        guard rewardedAdProvider.isAvailable else {
            statusMessage = CommercialStrings.text(
                isEnglish,
                zh: "广告通道暂未就绪，请稍后再试",
                en: "Rewarded ad is unavailable right now"
            )
            return false
        }
        isBusy = true
        defer { isBusy = false }

        let completed = await rewardedAdProvider.presentRewardedAd {
            self.prepareAudioSilence()
        }
        guard completed else {
            statusMessage = CommercialStrings.text(
                isEnglish,
                zh: "未完成激励观看，未发放试用",
                en: "Ad not completed; trial was not granted"
            )
            return false
        }

        let currentExpires = defaults.object(forKey: Self.trialExpiresKey) as? UInt64
        let nextExpires = evaluator.grantRewardedTrial(
            currentExpiresAtEpochSecs: currentExpires,
            nowEpochSecs: clockEpochSecs(),
            durationSecs: 86_400
        )
        defaults.set(nextExpires, forKey: Self.trialExpiresKey)
        refresh()
        isSheetVisible = false
        return true
    }

    @discardableResult
    func purchaseLifetime(isEnglish: Bool = false) async -> Bool {
        guard !isBusy else { return false }
        isBusy = true
        defer { isBusy = false }

        switch await billingProvider.purchaseLifetime() {
        case .purchased:
            defaults.set(true, forKey: Self.lifetimeKey)
            refresh()
            isSheetVisible = false
            return true
        case .cancelled:
            statusMessage = CommercialStrings.text(isEnglish, zh: "已取消购买", en: "Purchase cancelled")
            return false
        case .failed(let message):
            statusMessage = message
            return false
        }
    }

    @discardableResult
    func restorePurchases(isEnglish: Bool = false) async -> Bool {
        guard !isBusy else { return false }
        isBusy = true
        defer { isBusy = false }

        if await billingProvider.restorePurchases() {
            defaults.set(true, forKey: Self.lifetimeKey)
            refresh()
            isSheetVisible = false
            return true
        } else {
            statusMessage = CommercialStrings.text(
                isEnglish,
                zh: "未找到可恢复的 Pro 买断记录",
                en: "No lifetime Pro purchase found to restore"
            )
            return false
        }
    }
}
