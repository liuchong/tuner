import XCTest
#if os(macOS)
@testable import TunarMac
#else
@testable import Tunar
#endif

@MainActor
private final class MockBillingProvider: ProBillingProvider {
    let productPriceLabel = "¥48"
    let isLiveCommercialChannel = true
    var nextPurchaseOutcome: ProPurchaseOutcome = .purchased
    var restoreResult = false

    func purchaseLifetime() async -> ProPurchaseOutcome { nextPurchaseOutcome }
    func restorePurchases() async -> Bool { restoreResult }
}

@MainActor
private final class MockRewardedAdProvider: RewardedAdProvider {
    var isAvailable = true
    var shouldComplete = true
    var preparedSilenceCount = 0

    func presentRewardedAd(onPrepareAudioSilence: @MainActor () -> Void) async -> Bool {
        onPrepareAudioSilence()
        preparedSilenceCount += 1
        return shouldComplete
    }
}

@MainActor
final class EntitlementStoreTests: XCTestCase {
    private func makeStore(
        billing: MockBillingProvider = MockBillingProvider(),
        ad: MockRewardedAdProvider = MockRewardedAdProvider(),
        nowEpoch: @escaping () -> UInt64 = { 1_700_000_000 },
        onSilence: @escaping @MainActor () -> Void = {}
    ) -> EntitlementStore {
        let suite = "EntitlementStoreTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        return EntitlementStore(
            defaults: defaults,
            billingProvider: billing,
            rewardedAdProvider: ad,
            clockEpochSecs: nowEpoch,
            prepareAudioSilence: onSilence
        )
    }

    func testFreeStatePromptsUpgradeAndRewardedAdUnlocksTrialWithSilence() async {
        let ad = MockRewardedAdProvider()
        var silenceTriggered = 0
        var clock: UInt64 = 1_700_000_000
        let store = makeStore(ad: ad, nowEpoch: { clock }, onSilence: { silenceTriggered += 1 })

        XCTAssertEqual(store.tier, .free)
        XCTAssertTrue(store.state.adsEnabled)
        XCTAssertFalse(store.requireOrPrompt(.microtonalTemperament))
        XCTAssertTrue(store.isSheetVisible)
        XCTAssertEqual(store.highlightedFeature, .microtonalTemperament)

        let granted = await store.watchAdFor24hTrial(isEnglish: false)
        XCTAssertTrue(granted)
        XCTAssertEqual(silenceTriggered, 1)
        XCTAssertEqual(ad.preparedSilenceCount, 1)
        XCTAssertEqual(store.tier, .trial)
        XCTAssertFalse(store.state.adsEnabled)
        XCTAssertFalse(store.isSheetVisible)
        XCTAssertTrue(store.isFeatureUnlocked(.microtonalTemperament))

        clock += 86_401
        store.refresh()
        XCTAssertEqual(store.tier, .free)
        XCTAssertFalse(store.isFeatureUnlocked(.microtonalTemperament))
    }

    func testLifetimePurchaseAndRestoreUnlockAllFeaturesForever() async {
        let billing = MockBillingProvider()
        billing.nextPurchaseOutcome = .cancelled
        let store = makeStore(billing: billing)

        let cancelled = await store.purchaseLifetime(isEnglish: true)
        XCTAssertFalse(cancelled)
        XCTAssertEqual(store.tier, .free)
        XCTAssertEqual(store.statusMessage, "Purchase cancelled")

        billing.restoreResult = true
        let restored = await store.restorePurchases(isEnglish: true)
        XCTAssertTrue(restored)
        XCTAssertEqual(store.tier, .lifetimePro)
        XCTAssertFalse(store.state.adsEnabled)
        XCTAssertTrue(store.isFeatureUnlocked(.referenceTonePro))
    }
}
