import SwiftUI

struct DesktopInstrumentView: View {
    var onPractice: (Int32, String, String, Int32?) -> Void = { _, _, _, _ in }
    @Environment(\.scenePhase) private var scenePhase
    @StateObject private var vm = InstrumentViewModel(tonePlayer: InstrumentTonePlayer())
    @StateObject private var access = MacMicrophoneAccess()
    @ObservedObject private var entitlement = EntitlementStore.shared

    var body: some View {
        MacPageBackground {
            GeometryReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        HStack(alignment: .firstTextBaseline) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("乐器调音")
                                    .font(.largeTitle.bold())
                                Text("定弦和指法来自共享 Rust 预设")
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button("设为练习目标，打开练音") {
                                vm.stopPreviewTone()
                                if vm.kind == .wind, let note = vm.scaleDiagramNote {
                                    onPractice(note.midi, vm.instrumentId, vm.variantId, note.id)
                                } else if let item = vm.strings.first(where: { $0.index - 1 == vm.selectedStringIndex })
                                    ?? vm.strings.first(where: \.active)
                                    ?? vm.strings.first {
                                    onPractice(item.midi, vm.instrumentId, vm.tuningId, nil)
                                }
                            }.buttonStyle(.borderedProminent)
                        }
                        MicrophoneStatusBanner(access: access, onRetry: retryCapture)
                        MacCard {
                            VStack(alignment: .leading, spacing: 14) {
                                MacInstrumentSwitcher(
                                    instruments: vm.instruments,
                                    selectedId: vm.instrumentId,
                                    onSelect: vm.selectInstrument
                                )
                                controls
                            }
                        }
                        if proxy.size.width >= 860 {
                            HStack(alignment: .top, spacing: 16) {
                                figure
                                    .frame(maxWidth: .infinity)
                                gauge
                                    .frame(width: 340)
                            }
                        } else {
                            VStack(spacing: 16) {
                                figure
                                    .frame(maxWidth: .infinity)
                                gauge
                                    .frame(maxWidth: .infinity)
                            }
                        }
                    }
                    .padding(24)
                }
            }
        }
        .onAppear {
            applyCaptureLifecycle(scenePhase)
        }
        .onDisappear {
            vm.stopPreviewTone()
            vm.releaseCapture()
        }
        .onChange(of: scenePhase) { _, phase in
            applyCaptureLifecycle(phase)
        }
    }

    private func applyCaptureLifecycle(_ phase: ScenePhase) {
        switch DesktopCaptureLifecycle.action(isWindowActive: phase == .active) {
        case .acquire:
            access.request {
                vm.startCapture()
            }
        case .release:
            vm.stopPreviewTone()
            vm.releaseCapture()
        }
    }

    private func retryCapture() {
        guard scenePhase == .active else { return }
        access.request { vm.startCapture(); CaptureHub.shared.retryCapture() }
    }

    @ViewBuilder
    private var controls: some View {
        if vm.kind == .string {
            let tuningUnlocked = entitlement.isFeatureUnlocked(.alternateStringTunings)
            let tuningPicker = Picker("定弦", selection: Binding(
                get: { vm.tuningId },
                set: { value in
                    let locked = entitlement.isStringTuningPro(instrumentId: vm.instrumentId, tuningId: value)
                    if !locked || entitlement.requireOrPrompt(.alternateStringTunings) {
                        vm.selectTuning(value)
                    }
                }
            )) {
                ForEach(vm.tunings, id: \.id) { tuning in
                    let locked = !tuningUnlocked && entitlement.isStringTuningPro(instrumentId: vm.instrumentId, tuningId: tuning.id)
                    Text(locked ? "\(tuning.displayName) · PRO" : tuning.displayName).tag(tuning.id)
                }
            }
            .frame(maxWidth: 260)

            let modePicker = Picker("识别", selection: Binding(
                get: { vm.mode },
                set: { value in vm.selectMode(value) }
            )) {
                Text("自动").tag(SelectionMode.auto)
                Text("手动").tag(SelectionMode.manual)
            }
            .pickerStyle(.segmented)
            .frame(width: 160)

            ViewThatFits(in: .horizontal) {
                HStack(spacing: 16) {
                    tuningPicker
                    headstockControl
                    Spacer()
                    modePicker
                }
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 12) {
                        tuningPicker
                        Spacer()
                        modePicker
                    }
                    headstockControl
                }
            }
        } else {
            let windUnlocked = entitlement.isFeatureUnlocked(.windFullLibrary)
            HStack(spacing: 16) {
                if vm.windFigure.vessel {
                    Text(vm.keyName).font(.headline)
                    Spacer(minLength: 4)
                    Text("● 按   ○ 放").font(.caption).foregroundStyle(.secondary)
                    Text("● 背孔").font(.caption).foregroundStyle(MacTheme.figureInk.back)
                } else {
                    Picker("调性/型号", selection: Binding(
                        get: { vm.keyName },
                        set: { name in
                            let targetId = vm.windVariantId(keyName: name, holeSystem: vm.holeSystem) ?? ""
                            let locked = !targetId.isEmpty && entitlement.isWindVariantPro(instrumentId: vm.instrumentId, variantId: targetId)
                            if !locked || entitlement.requireOrPrompt(.windFullLibrary) {
                                vm.selectKey(name)
                            }
                        }
                    )) {
                        ForEach(vm.keyNames, id: \.self) { name in
                            let targetId = vm.windVariantId(keyName: name, holeSystem: vm.holeSystem) ?? ""
                            let locked = !windUnlocked && !targetId.isEmpty && entitlement.isWindVariantPro(instrumentId: vm.instrumentId, variantId: targetId)
                            Text(locked ? "\(name) · PRO" : name).tag(name)
                        }
                    }
                    .frame(maxWidth: 280)
                }
                if vm.holeSystems.count > 1 {
                    Picker("孔制", selection: Binding(
                        get: { vm.holeSystem },
                        set: { sys in
                            let targetId = vm.windVariantId(keyName: vm.keyName, holeSystem: sys) ?? ""
                            let locked = !targetId.isEmpty && entitlement.isWindVariantPro(instrumentId: vm.instrumentId, variantId: targetId)
                            if !locked || entitlement.requireOrPrompt(.windFullLibrary) {
                                vm.selectHoleSystem(sys)
                            }
                        }
                    )) {
                        ForEach(vm.holeSystems, id: \.self) { sys in
                            let targetId = vm.windVariantId(keyName: vm.keyName, holeSystem: sys) ?? ""
                            let locked = !windUnlocked && !targetId.isEmpty && entitlement.isWindVariantPro(instrumentId: vm.instrumentId, variantId: targetId)
                            Text(locked ? "\(sys) · PRO" : sys).tag(sys)
                        }
                    }
                    .pickerStyle(.segmented)
                    .frame(width: 200)
                }
                Spacer()
            }
        }
    }

    @ViewBuilder
    private var headstockControl: some View {
        if case .headstock(let style) = vm.stringFigure {
            Picker("琴头", selection: Binding(
                get: { style },
                set: { vm.selectHeadstockStyle($0) }
            )) {
                ForEach(HeadstockStyle.allCases, id: \.self) {
                    Text($0.displayName).tag($0)
                }
            }
            .pickerStyle(.segmented)
            .frame(width: 200)
            .help("Fender 式六联排 / Gibson 式三加三")
        }
    }

    @ViewBuilder
    private var figure: some View {
        if vm.kind == .wind {
            MacWindFingeringCard(vm: vm)
        } else {
            MacCard {
                switch vm.stringFigure {
                case .guqin:
                    VStack(spacing: 18) {
                        HStack(spacing: 8) {
                            ForEach(vm.strings) { item in
                                MacStringButton(
                                    item: item,
                                    selected: vm.selectedStringIndex == item.index - 1,
                                    compact: true
                                ) { vm.selectString(item.index - 1) }
                                .frame(height: 64)
                            }
                        }
                        GuqinFigure(
                            strings: vm.strings,
                            selectedIndex: vm.selectedStringIndex,
                            ink: MacTheme.figureInk,
                            onSelect: vm.selectString
                        )
                        .aspectRatio(
                            GuqinGeometry.design.width / GuqinGeometry.design.height,
                            contentMode: .fit
                        )
                    }
                    .frame(minHeight: 400)
                case .headstock, .ukuleleHeadstock:
                    if let layout = HeadstockLayout.layout(for: vm.stringFigure) {
                        HeadstockPanel(
                            layout: layout,
                            strings: vm.strings,
                            selectedIndex: vm.selectedStringIndex,
                            ink: MacTheme.figureInk,
                            buttonSize: CGSize(width: 110, height: 52),
                            onSelect: vm.selectString
                        ) { item in
                            MacStringButton(
                                item: item,
                                selected: vm.selectedStringIndex == item.index - 1,
                                compact: false
                            ) { vm.selectString(item.index - 1) }
                        }
                        .frame(height: 400)
                    }
                case .none:
                    EmptyView()
                }
            }
        }
    }

    private var gauge: some View {
        MacCard {
            VStack(spacing: 10) {
                Text("目标")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Text(
                    readoutTarget.map { $0.replacingOccurrences(of: "#", with: "♯") }
                        ?? (vm.kind == .wind ? "按指法吹奏" : "自动识别")
                )
                .font(readoutTarget == nil ? .title3.weight(.semibold) : .largeTitle.bold())
                .foregroundStyle(
                    readoutTarget == nil
                        ? .secondary
                        : MacTheme.tuneColor(vm.centsToTarget.map { Double($0) })
                )
                .frame(height: 40)
                DesktopPitchGauge(cents: vm.needleCents.map { Double($0) }, measuredCents: vm.centsToTarget.map { Double($0) })
                    .frame(height: 250)
                Text(vm.centsToTarget.map { String(format: "%+.1f cents", $0) } ?? "请发声")
                    .font(.title3.monospacedDigit())
                    .foregroundStyle(MacTheme.tuneColor(vm.centsToTarget.map { Double($0) }))
            }
            .frame(maxWidth: .infinity)
        }
    }

    private var readoutTarget: String? {
        if let name = vm.targetNoteName { return name }
        guard vm.kind == .string, let index = vm.selectedStringIndex else { return nil }
        return vm.strings[safe: index]?.noteName
    }
}

/// 六种乐器等宽平铺，每个乐器一枚线稿图标。
private struct MacInstrumentSwitcher: View {
    let instruments: [Instrument]
    let selectedId: String
    let onSelect: (String) -> Void

    var body: some View {
        HStack(spacing: 8) {
            ForEach(instruments, id: \.id) { inst in
                let selected = inst.id == selectedId
                Button { onSelect(inst.id) } label: {
                    VStack(spacing: 1) {
                        InstrumentGlyph(
                            instrumentId: inst.id,
                            color: selected ? MacTheme.accent : .secondary
                        )
                        .frame(width: 22, height: 22)
                        Text(inst.displayName)
                            .font(.system(size: 11, weight: selected ? .semibold : .regular))
                            .foregroundStyle(selected ? MacTheme.accent : .primary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity)
                    .frame(height: 44)
                    .background(
                        selected ? MacTheme.accent.opacity(0.12) : Color.primary.opacity(0.04),
                        in: RoundedRectangle(cornerRadius: 12)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(
                                selected ? MacTheme.accent : Color.primary.opacity(0.1),
                                lineWidth: selected ? 1.5 : 1
                            )
                    )
                    .contentShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(inst.displayName)
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
    }
}

/// 弦按钮：弦号徽标 + 音名 + 唱名；古琴一排时竖排。
private struct MacStringButton: View {
    let item: StringItemUi
    let selected: Bool
    let compact: Bool
    let onClick: () -> Void

    var body: some View {
        let highlighted = item.active || selected
        let tint = item.inTune && highlighted ? MacTheme.tuneIn : (highlighted ? MacTheme.accent : Color.secondary)
        Button(action: onClick) {
            Group {
                if compact {
                    VStack(spacing: 2) {
                        badge(tint: tint)
                        noteName
                        solfege
                    }
                } else {
                    HStack(spacing: 8) {
                        badge(tint: tint)
                        VStack(alignment: .leading, spacing: 0) {
                            noteName
                            solfege
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(.horizontal, 10)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(
                highlighted ? tint.opacity(0.14) : Color.primary.opacity(0.04),
                in: RoundedRectangle(cornerRadius: 12)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .stroke(highlighted ? tint : Color.primary.opacity(0.1), lineWidth: highlighted ? 1.5 : 1)
            )
            .contentShape(RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(item.index) 弦 \(item.noteName)，唱名 \(item.solfege)")
        .accessibilityValue(item.inTune ? "已调准" : (highlighted ? "当前弦" : "未选中"))
    }

    private func badge(tint: Color) -> some View {
        ZStack {
            Circle().stroke(tint, lineWidth: 1.2)
            if item.inTune {
                Image(systemName: "checkmark").font(.system(size: 9, weight: .bold))
            } else {
                Text("\(item.index)").font(.system(size: 11, weight: .semibold).monospacedDigit())
            }
        }
        .foregroundStyle(tint)
        .frame(width: 20, height: 20)
    }

    private var noteName: some View {
        Text(item.noteName.replacingOccurrences(of: "#", with: "♯"))
            .font(.system(size: 16, weight: .bold).monospacedDigit())
            .lineLimit(1)
    }

    private var solfege: some View {
        Text(item.solfege)
            .font(.system(size: 11))
            .foregroundStyle(.secondary)
    }
}
