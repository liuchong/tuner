import SwiftUI

struct DesktopMetronomeView: View {
    @StateObject private var vm = MetronomeViewModel()
    @ObservedObject private var entitlement = EntitlementStore.shared
    @State private var showingPresets = false

    var body: some View {
        let presetsUnlocked = entitlement.isFeatureUnlocked(.metronomePresets)
        MacPageBackground {
            GeometryReader { proxy in
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        HStack(alignment: .firstTextBaseline) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("节拍器")
                                    .font(.largeTitle.bold())
                                Text("节奏和采样位置由共享 Rust 核心调度")
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button(presetsUnlocked ? "管理预设" : "管理预设 · PRO") {
                                if entitlement.requireOrPrompt(.metronomePresets) {
                                    showingPresets = true
                                }
                            }
                            .buttonStyle(.bordered)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(vm.presets, id: \.id) { preset in
                                    let selected = vm.activePresetId == preset.id
                                    Button("\(preset.name) · \(Int(preset.bpm))") {
                                        if entitlement.requireOrPrompt(.metronomePresets) {
                                            vm.applyPreset(preset)
                                        }
                                    }
                                    .buttonStyle(.bordered)
                                    .tint(selected ? MacTheme.accent : nil)
                                }
                            }
                        }
                        if DesktopLayout.columns(for: proxy.size.width) == 2 {
                            HStack(alignment: .top, spacing: 16) {
                                tempoCard
                                soundCard
                            }
                        } else {
                            tempoCard
                            soundCard
                        }
                    }
                    .padding(24)
                }
            }
        }
        .onDisappear { vm.pause() }
        .sheet(isPresented: $showingPresets) {
            MacMetronomePresetSheet(vm: vm)
                .frame(minWidth: 480, minHeight: 460)
        }
    }

    private var tempoCard: some View {
        MacCard {
            VStack(spacing: 18) {
                HStack {
                    Button { vm.adjustBpm(-1) } label: {
                        Image(systemName: "minus")
                    }
                    Text(String(format: "%.0f", vm.bpm))
                        .font(.system(size: 74, weight: .semibold, design: .rounded))
                        .monospacedDigit()
                        .frame(minWidth: 160)
                    Button { vm.adjustBpm(1) } label: {
                        Image(systemName: "plus")
                    }
                }
                Text("BPM").foregroundStyle(.secondary)
                Slider(
                    value: Binding(
                        get: { vm.bpm },
                        set: { value in vm.setBpm(value) }
                    ),
                    in: MetronomeViewModel.bpmMin...MetronomeViewModel.bpmMax,
                    step: 1
                )
                Picker(
                    "拍号",
                    selection: Binding(
                        get: { "\(vm.beatsPerBar)/\(vm.beatUnit)" },
                        set: { value in
                            let parts = value.split(separator: "/").compactMap { Int($0) }
                            if parts.count == 2 {
                                vm.setTimeSignature(beats: parts[0], unit: parts[1])
                            }
                        }
                    )
                ) {
                    ForEach(
                        Array(MetronomeViewModel.commonTimeSignatures.enumerated()),
                        id: \.offset
                    ) { _, signature in
                        let (beats, unit) = signature
                        Text("\(beats)/\(unit)").tag("\(beats)/\(unit)")
                    }
                }
                LazyVGrid(
                    columns: [GridItem(.adaptive(minimum: 44, maximum: 56), spacing: 8)],
                    spacing: 8
                ) {
                    ForEach(vm.accents.indices, id: \.self) { index in
                        Button {
                            vm.cycleAccent(index)
                        } label: {
                            VStack(spacing: 5) {
                                Circle()
                                    .fill(
                                        index == vm.currentBeat
                                            ? MacTheme.accent
                                            : vm.accents[index].color
                                    )
                                    .frame(width: 22, height: 22)
                                Text("\(index + 1)")
                                    .font(.caption.monospacedDigit())
                            }
                            .frame(minWidth: 42, minHeight: 48)
                        }
                        .buttonStyle(.plain)
                    }
                }
                HStack {
                    Button("Tap", action: vm.tap)
                    Button {
                        vm.togglePlay()
                    } label: {
                        Label(
                            vm.playing ? "停止" : "开始",
                            systemImage: vm.playing ? "stop.fill" : "play.fill"
                        )
                        .frame(minWidth: 110)
                    }
                    .buttonStyle(.borderedProminent)
                }
            }
        }
        .frame(maxWidth: .infinity)
    }

    private var soundCard: some View {
        let soundsUnlocked = entitlement.isFeatureUnlocked(.metronomeFullSounds)
        return MacCard {
            VStack(alignment: .leading, spacing: 16) {
                Text("音色")
                    .font(.title2.bold())
                Picker(
                    "强拍",
                    selection: Binding(
                        get: { vm.accentSound },
                        set: { next in
                            let locked = entitlement.isMetronomeSoundPro(soundId: next.rawValue)
                            if !locked || entitlement.requireOrPrompt(.metronomeFullSounds) {
                                vm.accentSound = next
                            }
                        }
                    )
                ) {
                    ForEach(TickSoundKind.allCases, id: \.self) { kind in
                        let locked = !soundsUnlocked && entitlement.isMetronomeSoundPro(soundId: kind.rawValue)
                        Text(locked ? "\(kind.label) · PRO" : kind.label).tag(kind)
                    }
                }
                Picker(
                    "普通拍",
                    selection: Binding(
                        get: { vm.normalSound },
                        set: { next in
                            let locked = entitlement.isMetronomeSoundPro(soundId: next.rawValue)
                            if !locked || entitlement.requireOrPrompt(.metronomeFullSounds) {
                                vm.normalSound = next
                            }
                        }
                    )
                ) {
                    ForEach(TickSoundKind.allCases, id: \.self) { kind in
                        let locked = !soundsUnlocked && entitlement.isMetronomeSoundPro(soundId: kind.rawValue)
                        Text(locked ? "\(kind.label) · PRO" : kind.label).tag(kind)
                    }
                }
                Divider()
                Label("点击圆点循环设置强拍、普通拍和静音。", systemImage: "info.circle")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Label("离开节拍器页面后自动停止播放。", systemImage: "stop.circle")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity)
    }
}

private struct MacMetronomePresetSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var vm: MetronomeViewModel
    @State private var newName = ""
    @State private var editingId: String?
    @State private var renameText = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack {
                Text("节拍预设管理")
                    .font(.title2.bold())
                Spacer()
                Button("完成") { dismiss() }
                    .keyboardShortcut(.cancelAction)
            }
            HStack {
                TextField("输入预设名称", text: $newName)
                    .textFieldStyle(LumenTextFieldStyle())
                Button("保存当前") {
                    if vm.saveCurrentAsPreset(name: newName) {
                        newName = ""
                    }
                }
                .buttonStyle(.borderedProminent)
                .disabled(newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            if let err = vm.presetError {
                Text(err)
                    .font(.caption)
                    .foregroundStyle(.red)
            }
            List {
                ForEach(vm.presets, id: \.id) { preset in
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(preset.name)
                                    .font(.headline)
                                Text("\(Int(preset.bpm)) BPM · \(preset.beatsPerBar)/\(preset.beatUnit)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button("应用") {
                                vm.applyPreset(preset)
                                dismiss()
                            }
                            Button("重命名") {
                                editingId = preset.id
                                renameText = preset.name
                            }
                            Button("删除", role: .destructive) {
                                vm.deletePreset(id: preset.id)
                            }
                        }
                        if editingId == preset.id {
                            HStack {
                                TextField("新名称", text: $renameText)
                                    .textFieldStyle(LumenTextFieldStyle())
                                Button("确定") {
                                    if vm.renamePreset(id: preset.id, newName: renameText) {
                                        editingId = nil
                                    }
                                }
                                Button("取消") { editingId = nil }
                            }
                        }
                    }
                }
            }
        }
        .padding(20)
    }
}

private extension TickAccent {
    var color: Color {
        switch self {
        case .accent: MacTheme.tuneOff
        case .normal: Color.secondary.opacity(0.55)
        case .muted: Color.secondary.opacity(0.15)
        }
    }
}
