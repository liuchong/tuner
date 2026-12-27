import SwiftUI

/// 管乐型号控件：调性 / 尺寸下拉 + 孔制分段（仅洞箫有两种孔制）。
struct WindVariantControls: View {
    @Environment(\.lumen) private var palette
    @ObservedObject var vm: InstrumentViewModel
    @ObservedObject private var entitlement = EntitlementStore.shared

    var body: some View {
        let unlocked = entitlement.isFeatureUnlocked(.windFullLibrary)
        HStack(spacing: Lumen.Spacing.sm) {
            if vm.windFigure.vessel {
                Text(vm.keyName).font(.headline)
                Spacer(minLength: 4)
                Text("● 按   ○ 放").font(.caption).foregroundStyle(.secondary)
                Text("● 背孔").font(.caption).foregroundStyle(palette.figureInk.back)
            } else {
                Menu {
                    ForEach(vm.keyNames, id: \.self) { name in
                        let targetId = vm.windVariantId(keyName: name, holeSystem: vm.holeSystem) ?? ""
                        let locked = !unlocked && !targetId.isEmpty && entitlement.isWindVariantPro(instrumentId: vm.instrumentId, variantId: targetId)
                        Button {
                            if !locked || entitlement.requireOrPrompt(.windFullLibrary) {
                                vm.selectKey(name)
                            }
                        } label: {
                            let title = locked ? "\(name) · PRO" : name
                            if name == vm.keyName {
                                Label(title, systemImage: "checkmark")
                            } else {
                                Text(title)
                            }
                        }
                    }
                } label: {
                    RoundedControlLabel(title: vm.keyName)
                }
                .accessibilityLabel("\(vm.windFigure.displayName)型号，\(vm.keyName)")
            }
            if !vm.windFigure.vessel { Spacer(minLength: 0) }
            if vm.holeSystems.count > 1 {
                LumenSegmented(
                    options: vm.holeSystems,
                    selected: vm.holeSystem,
                    title: { sys in
                        let targetId = vm.windVariantId(keyName: vm.keyName, holeSystem: sys) ?? ""
                        let locked = !unlocked && !targetId.isEmpty && entitlement.isWindVariantPro(instrumentId: vm.instrumentId, variantId: targetId)
                        return locked ? "\(sys) · PRO" : sys
                    },
                    onSelect: { sys in
                        let targetId = vm.windVariantId(keyName: vm.keyName, holeSystem: sys) ?? ""
                        let locked = !targetId.isEmpty && entitlement.isWindVariantPro(instrumentId: vm.instrumentId, variantId: targetId)
                        if !locked || entitlement.requireOrPrompt(.windFullLibrary) {
                            vm.selectHoleSystem(sys)
                        }
                    }
                )
                .accessibilityLabel("\(vm.windFigure.displayName)孔制")
            }
        }
    }
}

/// 管乐主指法表卡片；十二音完整表在全屏详情中显示，不替换主表。
struct WindFingeringPanel: View {
    @Environment(\.lumen) private var palette
    @ObservedObject var vm: InstrumentViewModel
    @ObservedObject private var entitlement = EntitlementStore.shared
    @State private var showingDetail = false

    var body: some View {
        WindFingeringTable(
            vm: vm,
            notes: vm.scaleNotes,
            scope: .scale,
            title: vm.keyDisplay,
            metrics: .phone,
            ink: palette.figureInk,
            onOpenDetail: vm.supportsChromatic ? {
                if entitlement.requireOrPrompt(.windFullLibrary) {
                    showingDetail = true
                }
            } : nil
        )
        .padding(.horizontal, Lumen.Spacing.sm)
        .padding(.bottom, Lumen.Spacing.sm)
        .background(palette.bgSurface, in: RoundedRectangle(cornerRadius: 16))
        .overlay(RoundedRectangle(cornerRadius: 16).stroke(palette.lineSubtle, lineWidth: 1))
        .fullScreenCover(isPresented: $showingDetail) {
            WindChromaticDetail(vm: vm)
        }
    }
}

private struct WindChromaticDetail: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.lumen) private var palette
    @ObservedObject var vm: InstrumentViewModel

    var body: some View {
        NavigationStack {
            AuroraBackground(tuneCents: vm.centsToTarget) {
                WindFingeringTable(
                    vm: vm,
                    notes: vm.chromaticNotes,
                    scope: .chromatic,
                    title: vm.windFigure.vessel ? vm.detailKeyDisplay : "\(vm.detailKeyDisplay) · 十二孔位三音区",
                    metrics: .phone,
                    ink: palette.figureInk,
                    onOpenDetail: nil
                )
                .padding(.horizontal, Lumen.Spacing.sm)
                .padding(.bottom, Lumen.Spacing.sm)
                .background(palette.bgSurface, in: RoundedRectangle(cornerRadius: 16))
                .overlay(RoundedRectangle(cornerRadius: 16).stroke(palette.lineSubtle, lineWidth: 1))
                .padding(Lumen.Spacing.page)
            }
            .navigationTitle("\(vm.windFigure.displayName)完整指法")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("关闭") { dismiss() }
                        .foregroundStyle(palette.accent)
                        .accessibilityHint("返回主表并保留转调和滚动位置")
                }
            }
        }
        .onAppear { vm.setChromaticDetailPresented(true) }
        .onDisappear { vm.setChromaticDetailPresented(false) }
    }
}
