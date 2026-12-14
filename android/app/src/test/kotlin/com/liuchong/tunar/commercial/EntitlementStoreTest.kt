package com.liuchong.tunar.commercial

import com.liuchong.tunar.corebinding.EntitlementCoreApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uniffi.tunar_core.EntitlementState
import uniffi.tunar_core.EntitlementTier
import uniffi.tunar_core.ProFeature
import uniffi.tunar_core.ProFeatureSpec
import kotlin.math.min

private class InMemoryEntitlementPersistence(
    initial: StoredEntitlement = StoredEntitlement(),
) : EntitlementPersistence {
    private val state = MutableStateFlow(initial)
    override val flow: Flow<StoredEntitlement> = state

    override suspend fun setLifetimeUnlocked(unlocked: Boolean) {
        state.value = state.value.copy(lifetimeUnlocked = unlocked)
    }

    override suspend fun setTrialExpiresAt(epochSecs: Long?) {
        state.value = state.value.copy(trialExpiresAtEpochSecs = epochSecs)
    }
}

private class FakeEntitlementCore : EntitlementCoreApi {
    override fun evaluateEntitlement(
        lifetimeUnlocked: Boolean,
        trialExpiresAtEpochSecs: ULong?,
        nowEpochSecs: ULong,
    ): EntitlementState {
        if (lifetimeUnlocked) {
            return EntitlementState(
                tier = EntitlementTier.LIFETIME_PRO,
                lifetimeUnlocked = true,
                trialExpiresAtEpochSecs = trialExpiresAtEpochSecs,
                remainingTrialSeconds = 0uL,
                adsEnabled = false,
            )
        }
        val expires = trialExpiresAtEpochSecs
        if (expires != null && expires > nowEpochSecs) {
            return EntitlementState(
                tier = EntitlementTier.TRIAL,
                lifetimeUnlocked = false,
                trialExpiresAtEpochSecs = expires,
                remainingTrialSeconds = expires - nowEpochSecs,
                adsEnabled = false,
            )
        }
        return EntitlementState(
            tier = EntitlementTier.FREE,
            lifetimeUnlocked = false,
            trialExpiresAtEpochSecs = expires,
            remainingTrialSeconds = 0uL,
            adsEnabled = true,
        )
    }

    override fun grantRewardedTrial(
        currentExpiresAtEpochSecs: ULong?,
        nowEpochSecs: ULong,
        durationSecs: ULong,
    ): ULong {
        val base = maxOf(currentExpiresAtEpochSecs ?: 0uL, nowEpochSecs)
        val cap = nowEpochSecs + 604_800uL
        return min(base + durationSecs, cap)
    }

    override fun isFeatureUnlocked(state: EntitlementState, feature: ProFeature): Boolean =
        state.tier != EntitlementTier.FREE

    override fun isStringTuningPro(instrumentId: String, tuningId: String): Boolean =
        tuningId != "standard"

    override fun isWindVariantPro(instrumentId: String, variantId: String): Boolean =
        variantId != "d_qudi_d6"

    override fun isMetronomeSoundPro(soundId: String): Boolean =
        soundId !in setOf("click", "bell", "wood_block", "woodBlock", "beep")

    override fun listProFeatures(): List<ProFeatureSpec> = emptyList()
}

private class FakeRewardedAd(var complete: Boolean = true, var available: Boolean = true) : RewardedAdProvider {
    override val isAvailable: Boolean get() = available
    var preparedCount = 0

    override suspend fun presentRewardedAd(onPrepareAudioSilence: () -> Unit): Boolean {
        onPrepareAudioSilence()
        preparedCount++
        return complete
    }
}

private class FakeBilling(
    var outcome: ProPurchaseOutcome = ProPurchaseOutcome.Purchased,
    var restored: Boolean = false,
) : ProBillingProvider {
    override val productPriceLabel: String = "¥48"
    override val isLiveCommercialChannel: Boolean = true
    override suspend fun purchaseLifetime(): ProPurchaseOutcome = outcome
    override suspend fun restorePurchases(): Boolean = restored
}

@OptIn(ExperimentalCoroutinesApi::class)
class EntitlementStoreTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `免费拦截弹出升级页，激励试用播前静音并在结束后恢复采集`() = runTest {
        var now = 1_700_000_000uL
        var silenceCalls = 0
        var restoreCalls = 0
        val ad = FakeRewardedAd()
        val store = EntitlementStore(
            persistence = InMemoryEntitlementPersistence(),
            core = FakeEntitlementCore(),
            billingProvider = FakeBilling(),
            rewardedAdProvider = ad,
            clockEpochSecs = { now },
            prepareAudioSilence = { silenceCalls++ },
            restoreAudioAfterAd = { restoreCalls++ },
            scope = backgroundScope,
        )

        assertFalse(store.requireOrPrompt(ProFeature.MICROTONAL_TEMPERAMENT))
        assertTrue(store.isSheetVisible.value)
        assertEquals(ProFeature.MICROTONAL_TEMPERAMENT, store.upgradePromptFeature.value)

        assertTrue(store.watchAdFor24hTrial(isEnglish = false))
        assertEquals(1, ad.preparedCount)
        assertEquals(1, silenceCalls)
        assertEquals(1, restoreCalls)
        assertEquals(EntitlementTier.TRIAL, store.state.value.tier)
        assertFalse(store.state.value.adsEnabled)
        assertTrue(store.isFeatureUnlocked(ProFeature.MICROTONAL_TEMPERAMENT))

        now += 86_401uL
        store.refresh()
        assertEquals(EntitlementTier.FREE, store.state.value.tier)
        assertFalse(store.isFeatureUnlocked(ProFeature.MICROTONAL_TEMPERAMENT))
    }

    @Test
    fun `永久买断与恢复购买解锁全部权益且广告关闭`() = runTest {
        val billing = FakeBilling(outcome = ProPurchaseOutcome.Cancelled, restored = false)
        val store = EntitlementStore(
            persistence = InMemoryEntitlementPersistence(),
            core = FakeEntitlementCore(),
            billingProvider = billing,
            rewardedAdProvider = FakeRewardedAd(),
            prepareAudioSilence = {},
            restoreAudioAfterAd = {},
            scope = backgroundScope,
        )

        assertFalse(store.purchaseLifetime(isEnglish = true))
        assertEquals("Purchase cancelled", store.statusMessage.value)
        assertFalse(store.restorePurchases(isEnglish = true))

        billing.restored = true
        assertTrue(store.restorePurchases(isEnglish = true))
        assertEquals(EntitlementTier.LIFETIME_PRO, store.state.value.tier)
        assertFalse(store.state.value.adsEnabled)
        assertTrue(store.isFeatureUnlocked(ProFeature.REFERENCE_TONE_PRO))
    }
}
