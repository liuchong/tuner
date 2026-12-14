package com.liuchong.tunar.commercial

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liuchong.tunar.ui.theme.LocalLumenColors
import com.liuchong.tunar.ui.theme.TunarTypography

/** 底部非侵入横幅广告位；仅在免费版且商业广告提供方启用时渲染，Pro/试用期完全折叠。 */
@Composable
fun AdBannerSlot(
    store: EntitlementStore,
    isEnglish: Boolean,
    modifier: Modifier = Modifier,
) {
    val state by store.state.collectAsStateWithLifecycle()
    if (!state.adsEnabled || !store.bannerProvider.isEnabled) return

    val colors = LocalLumenColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.bgSurface,
        border = BorderStroke(1.dp, colors.lineSubtle),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .heightIn(min = 48.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = store.bannerProvider.label.ifBlank {
                    CommercialStrings.text(isEnglish, "广告位 · 开通 Pro 永久去广告", "Ad · Upgrade to Pro to remove ads")
                },
                style = TunarTypography.caption,
                color = colors.inkSecondary,
            )
            TextButton(onClick = { store.openUpgrade(null) }) {
                Text(CommercialStrings.text(isEnglish, "去广告", "Remove Ads"))
            }
        }
    }
}
