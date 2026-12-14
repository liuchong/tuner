package com.liuchong.tunar.commercial

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liuchong.tunar.ui.theme.LocalLumenColors
import com.liuchong.tunar.ui.theme.TunarSpacing
import com.liuchong.tunar.ui.theme.TunarTypography
import kotlinx.coroutines.launch
import uniffi.tunar_core.EntitlementTier

/** 统一 Pro 升级与 24 小时激励试用弹窗。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProUpgradeSheet(
    store: EntitlementStore,
    isEnglish: Boolean,
) {
    val visible by store.isSheetVisible.collectAsStateWithLifecycle()
    if (!visible) return

    val state by store.state.collectAsStateWithLifecycle()
    val highlighted by store.upgradePromptFeature.collectAsStateWithLifecycle()
    val message by store.statusMessage.collectAsStateWithLifecycle()
    val busy by store.isBusy.collectAsStateWithLifecycle()
    val features = remember(store) { store.proFeatures() }
    val colors = LocalLumenColors.current
    val scope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = store::dismissUpgrade,
        containerColor = colors.bgSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = TunarSpacing.lg, vertical = TunarSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = CommercialStrings.text(isEnglish, "吐呐 Pro · 专业声学与民乐练音", "TUNAR Pro · Acoustic & Practice Suite"),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.inkPrimary,
            )
            val statusLine = when (state.tier) {
                EntitlementTier.LIFETIME_PRO -> CommercialStrings.text(isEnglish, "已永久解锁 Pro", "Lifetime Pro Unlocked")
                EntitlementTier.TRIAL -> CommercialStrings.formatRemainingTrial(state.remainingTrialSeconds, isEnglish)
                EntitlementTier.FREE -> CommercialStrings.text(isEnglish, "免费版（含克制广告）", "Free Plan (Ad-Supported)")
            }
            Text(text = statusLine, style = TunarTypography.label, color = colors.accent)

            if (!store.isLiveCommercialChannel) {
                Text(
                    text = CommercialStrings.text(
                        isEnglish,
                        "当前为开源核心构建：可直接本地体验 24h 试用与买断解锁流程；商业发行版接入商店与支付通道。",
                        "Open-source core build: try 24h trial and lifetime unlock locally; commercial releases bind store billing & ad SDKs.",
                    ),
                    style = TunarTypography.caption,
                    color = colors.inkFaint,
                )
            }

            if (state.tier != EntitlementTier.LIFETIME_PRO) {
                Button(
                    onClick = { scope.launch { store.purchaseLifetime(isEnglish) } },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        CommercialStrings.text(
                            isEnglish,
                            "一次性买断永久 Pro (${store.priceLabel}) · 永久去广告",
                            "Unlock Lifetime Pro (${store.priceLabel}) · Ad-Free Forever",
                        ),
                    )
                }

                OutlinedButton(
                    onClick = { scope.launch { store.watchAdFor24hTrial(isEnglish) } },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        CommercialStrings.text(
                            isEnglish,
                            "观看 1 次激励广告 · 免费解锁 24 小时完整 Pro",
                            "Watch 1 Rewarded Ad · Unlock 24h Full Pro",
                        ),
                    )
                }

                TextButton(
                    onClick = { scope.launch { store.restorePurchases(isEnglish) } },
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(CommercialStrings.text(isEnglish, "恢复购买", "Restore Purchase"))
                }
            }

            message?.let {
                Text(text = it, style = TunarTypography.caption, color = colors.tuneNear)
            }

            features.forEach { item ->
                val isTarget = item.feature == highlighted
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isTarget) colors.accent.copy(alpha = 0.12f) else colors.bgCanvas,
                    border = BorderStroke(1.dp, if (isTarget) colors.accent else colors.lineSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isEnglish) item.titleEn else item.titleZh,
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.inkPrimary,
                            )
                            Text(
                                text = "PRO",
                                style = TunarTypography.caption,
                                color = colors.accent,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            text = if (isEnglish) "Free: ${item.freeSummaryEn}" else "免费：${item.freeSummaryZh}",
                            style = TunarTypography.caption,
                            color = colors.inkSecondary,
                        )
                        Text(
                            text = if (isEnglish) "Pro: ${item.proSummaryEn}" else "Pro：${item.proSummaryZh}",
                            style = TunarTypography.caption,
                            color = colors.inkPrimary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
