import SwiftUI

/// Apple 双端共享 Pro 升级与 24 小时激励试用弹窗。
struct ProUpgradeSheet: View {
    @ObservedObject var store: EntitlementStore
    let isEnglish: Bool

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(CommercialStrings.text(isEnglish, zh: "吐呐 Pro · 专业声学与民乐练音", en: "TUNAR Pro · Acoustic & Practice Suite"))
                        .font(.title2.bold())

                    Text(statusLine)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(Color.accentColor)

                    if !store.isLiveCommercialChannel {
                        Text(
                            CommercialStrings.text(
                                isEnglish,
                                zh: "当前为开源核心构建：可直接本地体验 24h 试用与买断解锁流程；商业发行版接入商店与支付通道。",
                                en: "Open-source core build: test 24h trial and lifetime unlock locally; commercial releases bind StoreKit 2 & ad SDKs."
                            )
                        )
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }

                    if store.state.tier != .lifetimePro {
                        Button {
                            Task { await store.purchaseLifetime(isEnglish: isEnglish) }
                        } label: {
                            Text(
                                CommercialStrings.text(
                                    isEnglish,
                                    zh: "一次性买断永久 Pro (\(store.priceLabel)) · 永久去广告",
                                    en: "Unlock Lifetime Pro (\(store.priceLabel)) · Ad-Free Forever"
                                )
                            )
                            .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(store.isBusy)

                        Button {
                            Task { await store.watchAdFor24hTrial(isEnglish: isEnglish) }
                        } label: {
                            Text(
                                CommercialStrings.text(
                                    isEnglish,
                                    zh: "观看 1 次激励广告 · 免费解锁 24 小时完整 Pro",
                                    en: "Watch 1 Rewarded Ad · Unlock 24h Full Pro"
                                )
                            )
                            .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                        .disabled(store.isBusy)

                        HStack {
                            Spacer()
                            Button(CommercialStrings.text(isEnglish, zh: "恢复购买", en: "Restore Purchase")) {
                                Task { await store.restorePurchases(isEnglish: isEnglish) }
                            }
                            .font(.footnote)
                            .disabled(store.isBusy)
                        }
                    }

                    if let message = store.statusMessage {
                        Text(message)
                            .font(.caption)
                            .foregroundStyle(.orange)
                    }

                    ForEach(store.proFeatures(), id: \.id) { item in
                        let isHighlighted = item.feature == store.highlightedFeature
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                Text(isEnglish ? item.titleEn : item.titleZh)
                                    .font(.headline)
                                Spacer()
                                Text("PRO")
                                    .font(.caption.bold())
                                    .foregroundStyle(Color.accentColor)
                            }
                            Text(isEnglish ? "Free: \(item.freeSummaryEn)" : "免费：\(item.freeSummaryZh)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Text(isEnglish ? "Pro: \(item.proSummaryEn)" : "Pro：\(item.proSummaryZh)")
                                .font(.caption)
                        }
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(
                            isHighlighted ? Color.accentColor.opacity(0.12) : Color.secondary.opacity(0.08),
                            in: RoundedRectangle(cornerRadius: 14)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 14)
                                .stroke(isHighlighted ? Color.accentColor : Color.secondary.opacity(0.25), lineWidth: 1)
                        )
                    }
                }
                .padding(20)
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(CommercialStrings.text(isEnglish, zh: "关闭", en: "Close")) {
                        store.dismissUpgrade()
                    }
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 520, minHeight: 560)
        #endif
    }

    private var statusLine: String {
        switch store.state.tier {
        case .lifetimePro:
            return CommercialStrings.text(isEnglish, zh: "已永久解锁 Pro", en: "Lifetime Pro Unlocked")
        case .trial:
            return CommercialStrings.formatRemainingTrial(store.state.remainingTrialSeconds, isEnglish: isEnglish)
        case .free:
            return CommercialStrings.text(isEnglish, zh: "免费版（含克制广告）", en: "Free Plan (Ad-Supported)")
        }
    }
}
