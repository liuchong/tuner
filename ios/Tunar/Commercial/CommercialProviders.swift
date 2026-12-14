import Foundation

enum ProPurchaseOutcome: Equatable {
    case purchased
    case cancelled
    case failed(String)
}

@MainActor
protocol ProBillingProvider: AnyObject {
    var productPriceLabel: String { get }
    var isLiveCommercialChannel: Bool { get }
    func purchaseLifetime() async -> ProPurchaseOutcome
    func restorePurchases() async -> Bool
}

@MainActor
protocol RewardedAdProvider: AnyObject {
    var isAvailable: Bool { get }
    func presentRewardedAd(onPrepareAudioSilence: @MainActor () -> Void) async -> Bool
}

@MainActor
protocol AdBannerProvider: AnyObject {
    var isEnabled: Bool { get }
    var label: String { get }
}

@MainActor
final class OpenProBillingProvider: ProBillingProvider {
    let productPriceLabel: String
    let isLiveCommercialChannel = false

    init(productPriceLabel: String = "¥48 / $9.99") {
        self.productPriceLabel = productPriceLabel
    }

    func purchaseLifetime() async -> ProPurchaseOutcome { .purchased }
    func restorePurchases() async -> Bool { false }
}

@MainActor
final class OpenRewardedAdProvider: RewardedAdProvider {
    let isAvailable = true

    func presentRewardedAd(onPrepareAudioSilence: @MainActor () -> Void) async -> Bool {
        onPrepareAudioSilence()
        return true
    }
}

@MainActor
final class OpenAdBannerProvider: AdBannerProvider {
    let isEnabled = false
    let label = ""
}
