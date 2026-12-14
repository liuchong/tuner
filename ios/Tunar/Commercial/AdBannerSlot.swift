import SwiftUI

/// 底部非侵入横幅广告位；仅在免费版且商业广告适配器启用时渲染，Pro/试用期完全折叠。
struct AdBannerSlot: View {
    @ObservedObject var store: EntitlementStore
    let isEnglish: Bool

    var body: some View {
        if store.state.adsEnabled && store.bannerProvider.isEnabled {
            HStack {
                Text(
                    store.bannerProvider.label.isEmpty
                        ? CommercialStrings.text(isEnglish, zh: "广告位 · 开通 Pro 永久去广告", en: "Ad · Upgrade to Pro to remove ads")
                        : store.bannerProvider.label
                )
                .font(.caption)
                .foregroundStyle(.secondary)
                Spacer()
                Button(CommercialStrings.text(isEnglish, zh: "去广告", en: "Remove Ads")) {
                    store.openUpgrade(nil)
                }
                .font(.caption.weight(.semibold))
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 12))
            .padding(.horizontal, 12)
            .padding(.bottom, 4)
        }
    }
}
