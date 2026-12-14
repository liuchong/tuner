package com.liuchong.tunar.commercial

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.liuchong.tunar.audio.CaptureHub
import com.liuchong.tunar.audio.ReferenceToneActivity
import com.liuchong.tunar.corebinding.EntitlementCoreApi
import com.liuchong.tunar.corebinding.TunarCore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import uniffi.tunar_core.EntitlementState
import uniffi.tunar_core.EntitlementTier
import uniffi.tunar_core.ProFeature
import uniffi.tunar_core.ProFeatureSpec

private val Context.entitlementDataStore by preferencesDataStore(name = "entitlement")

/** 权益持久化记录。 */
data class StoredEntitlement(
    val lifetimeUnlocked: Boolean = false,
    val trialExpiresAtEpochSecs: Long? = null,
)

/** 权益存储抽象（便于 JVM 单测注入内存实现）。 */
interface EntitlementPersistence {
    val flow: Flow<StoredEntitlement>
    suspend fun setLifetimeUnlocked(unlocked: Boolean)
    suspend fun setTrialExpiresAt(epochSecs: Long?)
}

class DataStoreEntitlementPersistence(
    private val dataStore: DataStore<Preferences>,
) : EntitlementPersistence {
    constructor(context: Context) : this(context.applicationContext.entitlementDataStore)

    private object Keys {
        val LIFETIME = booleanPreferencesKey("lifetime_unlocked")
        val TRIAL_EXPIRES_AT = longPreferencesKey("trial_expires_at_epoch_secs")
    }

    override val flow: Flow<StoredEntitlement> = dataStore.data.map { prefs ->
        StoredEntitlement(
            lifetimeUnlocked = prefs[Keys.LIFETIME] ?: false,
            trialExpiresAtEpochSecs = prefs[Keys.TRIAL_EXPIRES_AT]?.takeIf { it > 0L },
        )
    }

    override suspend fun setLifetimeUnlocked(unlocked: Boolean) {
        dataStore.edit { it[Keys.LIFETIME] = unlocked }
    }

    override suspend fun setTrialExpiresAt(epochSecs: Long?) {
        dataStore.edit { prefs ->
            if (epochSecs == null || epochSecs <= 0L) {
                prefs.remove(Keys.TRIAL_EXPIRES_AT)
            } else {
                prefs[Keys.TRIAL_EXPIRES_AT] = epochSecs
            }
        }
    }
}

/** 应用级商业化权益与升级弹窗控制器。 */
class EntitlementStore(
    private val persistence: EntitlementPersistence,
    private val core: EntitlementCoreApi = TunarCore,
    private val billingProvider: ProBillingProvider = OpenProBillingProvider(),
    private val rewardedAdProvider: RewardedAdProvider = OpenRewardedAdProvider(),
    val bannerProvider: AdBannerProvider = OpenAdBannerProvider(),
    private val clockEpochSecs: () -> ULong = { (System.currentTimeMillis() / 1000L).coerceAtLeast(0L).toULong() },
    private val prepareAudioSilence: () -> Unit = {
        ReferenceToneActivity.stopAll()
        CaptureHub.setAdPaused(true)
    },
    private val restoreAudioAfterAd: () -> Unit = {
        CaptureHub.setAdPaused(false)
    },
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val _state = MutableStateFlow(
        EntitlementState(
            tier = EntitlementTier.FREE,
            lifetimeUnlocked = false,
            trialExpiresAtEpochSecs = null,
            remainingTrialSeconds = 0uL,
            adsEnabled = true,
        ),
    )
    val state: StateFlow<EntitlementState> = _state.asStateFlow()

    private val _upgradePromptFeature = MutableStateFlow<ProFeature?>(null)
    val upgradePromptFeature: StateFlow<ProFeature?> = _upgradePromptFeature.asStateFlow()

    private val _isSheetVisible = MutableStateFlow(false)
    val isSheetVisible: StateFlow<Boolean> = _isSheetVisible.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private var latestStored = StoredEntitlement()

    val priceLabel: String get() = billingProvider.productPriceLabel
    val isLiveCommercialChannel: Boolean get() = billingProvider.isLiveCommercialChannel

    init {
        scope.launch {
            persistence.flow.collect { stored ->
                latestStored = stored
                refreshWith(stored)
            }
        }
    }

    fun refresh() {
        refreshWith(latestStored)
    }

    private fun refreshWith(stored: StoredEntitlement) {
        _state.value = core.evaluateEntitlement(
            lifetimeUnlocked = stored.lifetimeUnlocked,
            trialExpiresAtEpochSecs = stored.trialExpiresAtEpochSecs?.toULong(),
            nowEpochSecs = clockEpochSecs(),
        )
    }

    fun isUnlocked(feature: ProFeature): Boolean {
        refresh()
        return core.isFeatureUnlocked(_state.value, feature)
    }

    /** Compose 渲染期间可安全调用的非变异权限读取。 */
    fun isFeatureUnlocked(feature: ProFeature): Boolean =
        core.isFeatureUnlocked(_state.value, feature)

    fun isStringTuningPro(instrumentId: String, tuningId: String): Boolean =
        core.isStringTuningPro(instrumentId, tuningId)

    fun isWindVariantPro(instrumentId: String, variantId: String): Boolean =
        core.isWindVariantPro(instrumentId, variantId)

    fun isMetronomeSoundPro(soundId: String): Boolean =
        core.isMetronomeSoundPro(soundId)

    fun proFeatures(): List<ProFeatureSpec> = core.listProFeatures()

    fun requireOrPrompt(feature: ProFeature): Boolean {
        if (isUnlocked(feature)) return true
        openUpgrade(feature)
        return false
    }

    fun requireOrPrompt(feature: ProFeature, onUnlocked: () -> Unit) {
        if (isUnlocked(feature)) {
            onUnlocked()
        } else {
            openUpgrade(feature)
        }
    }

    fun openUpgrade(feature: ProFeature? = null) {
        _statusMessage.value = null
        _upgradePromptFeature.value = feature
        _isSheetVisible.value = true
    }

    fun dismissUpgrade() {
        _isSheetVisible.value = false
    }

    suspend fun watchAdFor24hTrial(isEnglish: Boolean = false): Boolean {
        if (_isBusy.value) return false
        if (!rewardedAdProvider.isAvailable) {
            _statusMessage.value = CommercialStrings.text(
                isEnglish,
                "广告通道暂未就绪，请稍后再试",
                "Rewarded ad is unavailable right now",
            )
            return false
        }
        _isBusy.value = true
        return try {
            val completed = rewardedAdProvider.presentRewardedAd(prepareAudioSilence)
            if (completed) {
                val current = persistence.flow.first()
                val now = clockEpochSecs()
                val nextExpires = core.grantRewardedTrial(
                    currentExpiresAtEpochSecs = current.trialExpiresAtEpochSecs?.toULong(),
                    nowEpochSecs = now,
                    durationSecs = 86_400uL,
                )
                persistence.setTrialExpiresAt(nextExpires.toLong())
                latestStored = current.copy(trialExpiresAtEpochSecs = nextExpires.toLong())
                refreshWith(latestStored)
                _isSheetVisible.value = false
                true
            } else {
                _statusMessage.value = CommercialStrings.text(
                    isEnglish,
                    "未完成激励观看，未发放试用",
                    "Ad not completed; trial was not granted",
                )
                false
            }
        } finally {
            restoreAudioAfterAd()
            _isBusy.value = false
        }
    }

    suspend fun purchaseLifetime(isEnglish: Boolean = false): Boolean {
        if (_isBusy.value) return false
        _isBusy.value = true
        return try {
            when (val result = billingProvider.purchaseLifetime()) {
                ProPurchaseOutcome.Purchased -> {
                    persistence.setLifetimeUnlocked(true)
                    latestStored = latestStored.copy(lifetimeUnlocked = true)
                    refreshWith(latestStored)
                    _isSheetVisible.value = false
                    true
                }
                ProPurchaseOutcome.Cancelled -> {
                    _statusMessage.value = CommercialStrings.text(
                        isEnglish,
                        "已取消购买",
                        "Purchase cancelled",
                    )
                    false
                }
                is ProPurchaseOutcome.Failed -> {
                    _statusMessage.value = result.message
                    false
                }
            }
        } finally {
            restoreAudioAfterAd()
            _isBusy.value = false
        }
    }

    suspend fun restorePurchases(isEnglish: Boolean = false): Boolean {
        if (_isBusy.value) return false
        _isBusy.value = true
        return try {
            val restored = billingProvider.restorePurchases()
            if (restored) {
                persistence.setLifetimeUnlocked(true)
                latestStored = latestStored.copy(lifetimeUnlocked = true)
                refreshWith(latestStored)
                _isSheetVisible.value = false
                true
            } else {
                _statusMessage.value = CommercialStrings.text(
                    isEnglish,
                    "未找到可恢复的 Pro 买断记录",
                    "No lifetime Pro purchase found to restore",
                )
                false
            }
        } finally {
            restoreAudioAfterAd()
            _isBusy.value = false
        }
    }

    companion object {
        @Volatile
        private var instance: EntitlementStore? = null

        fun shared(context: Context): EntitlementStore =
            instance ?: synchronized(this) {
                instance ?: EntitlementStore(
                    persistence = DataStoreEntitlementPersistence(context),
                ).also { instance = it }
            }
    }
}
