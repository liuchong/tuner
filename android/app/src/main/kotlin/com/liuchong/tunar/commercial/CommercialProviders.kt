package com.liuchong.tunar.commercial

/** 买断交易结果。 */
sealed class ProPurchaseOutcome {
    data object Purchased : ProPurchaseOutcome()
    data object Cancelled : ProPurchaseOutcome()
    data class Failed(val message: String) : ProPurchaseOutcome()
}

/** 商业化支付适配器边界（开源构建使用离线桩，商业发行层替换为微信/支付宝或商店内购）。 */
interface ProBillingProvider {
    val productPriceLabel: String
    val isLiveCommercialChannel: Boolean
    suspend fun purchaseLifetime(): ProPurchaseOutcome
    suspend fun restorePurchases(): Boolean
}

/** 激励视频广告适配器边界（播放前必须先暂停采集与输出音频）。 */
interface RewardedAdProvider {
    val isAvailable: Boolean
    suspend fun presentRewardedAd(onPrepareAudioSilence: () -> Unit): Boolean
}

/** 底部非侵入广告横幅适配器边界。 */
interface AdBannerProvider {
    val isEnabled: Boolean
    val label: String
}

/** 开源核心构建默认买断适配器（无第三方支付依赖）。 */
class OpenProBillingProvider(
    override val productPriceLabel: String = "¥48 / $9.99",
) : ProBillingProvider {
    override val isLiveCommercialChannel: Boolean = false
    override suspend fun purchaseLifetime(): ProPurchaseOutcome = ProPurchaseOutcome.Purchased
    override suspend fun restorePurchases(): Boolean = false
}

/** 开源核心构建默认激励试用适配器（播前执行音频安全暂停）。 */
class OpenRewardedAdProvider : RewardedAdProvider {
    override val isAvailable: Boolean = true
    override suspend fun presentRewardedAd(onPrepareAudioSilence: () -> Unit): Boolean {
        onPrepareAudioSilence()
        return true
    }
}

/** 开源核心构建默认横幅适配器（关闭商业广告位占位）。 */
class OpenAdBannerProvider : AdBannerProvider {
    override val isEnabled: Boolean = false
    override val label: String = ""
}
