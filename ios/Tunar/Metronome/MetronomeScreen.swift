import SwiftUI

/// 节拍器面板（design-system §6.7）。
struct MetronomeView: View {
    @Environment(\.lumen) private var palette
    @StateObject private var vm = MetronomeViewModel()
    @ObservedObject private var entitlement = EntitlementStore.shared
    @State private var showingPresets = false

    var body: some View {
        let presetsUnlocked = entitlement.isFeatureUnlocked(.metronomePresets)
        AuroraBackground(tuneCents: nil) {
            VStack(spacing: Lumen.Spacing.md) {
                ScrollView(showsIndicators: false) {
                    VStack(spacing: Lumen.Spacing.md) {
                        HStack {
                            Text(presetsUnlocked ? "节拍预设" : "节拍预设 · PRO")
                                .font(Lumen.caption.weight(.semibold))
                                .foregroundStyle(palette.inkSecondary)
                            Spacer()
                            Button("保存 / 管理") {
                                if entitlement.requireOrPrompt(.metronomePresets) {
                                    showingPresets = true
                                }
                            }
                            .font(Lumen.caption.weight(.semibold))
                            .foregroundStyle(palette.accent)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(vm.presets, id: \.id) { preset in
                                    let selected = vm.activePresetId == preset.id
                                    Button {
                                        if entitlement.requireOrPrompt(.metronomePresets) {
                                            vm.applyPreset(preset)
                                        }
                                    } label: {
                                        Text("\(preset.name) · \(Int(preset.bpm))")
                                            .font(Lumen.caption)
                                            .foregroundStyle(selected ? palette.bgCanvas : palette.inkPrimary)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 7)
                                            .background(selected ? palette.accent : palette.bgSurface, in: Capsule())
                                    }
                                }
                            }
                        }

                        // BPM 环 + 垂直拨轮
                        BpmRing(bpm: vm.bpm) { delta in
                            vm.adjustBpm(delta.rounded())
                        }
                        .frame(height: 220)
                        .overlay(alignment: .center) {
                            VStack {
                                Text("\(Int(vm.bpm))")
                                    .font(Lumen.displayBpm)
                                    .foregroundStyle(palette.accent)
                                Text("BPM（上下拖动调节）")
                                    .font(Lumen.caption)
                                    .foregroundStyle(palette.inkSecondary)
                            }
                        }

                        // 摆锤
                        Pendulum(playing: vm.playing, swing: vm.swing)
                            .frame(height: 96)

                        // 滑杆 + 步进 + tap
                        HStack(spacing: 6) {
                            StepButton("-5") { vm.adjustBpm(-5) }
                            StepButton("-1") { vm.adjustBpm(-1) }
                            Slider(value: Binding(
                                get: { vm.bpm },
                                set: { vm.setBpm($0) }
                            ), in: 30...250)
                            StepButton("+1") { vm.adjustBpm(1) }
                            StepButton("+5") { vm.adjustBpm(5) }
                        }
                        Button("TAP 测速") { vm.tap() }
                            .font(Lumen.label)
                            .foregroundStyle(palette.accent)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 8)
                            .background(palette.bgSurface, in: Capsule())

                        // 拍号选择
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(Array(MetronomeViewModel.commonTimeSignatures.enumerated()), id: \.offset) { _, sig in
                                    let selected = vm.beatsPerBar == sig.0 && vm.beatUnit == sig.1
                                    Button { vm.setTimeSignature(beats: sig.0, unit: sig.1) } label: {
                                        Text("\(sig.0)/\(sig.1)")
                                            .font(Lumen.label)
                                            .foregroundStyle(selected ? palette.bgCanvas : palette.inkPrimary)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 8)
                                            .background(selected ? palette.accent : palette.bgSurface, in: Capsule())
                                    }
                                }
                            }
                        }

                        // 重音圆点行（超过 6 拍自动分两行，避免 9/8、12/8 横向溢出）
                        let beatRows: [Range<Int>] = vm.accents.count > 6
                            ? {
                                let split = (vm.accents.count + 1) / 2
                                return [0..<split, split..<vm.accents.count]
                            }()
                            : [0..<vm.accents.count]
                        VStack(spacing: 6) {
                            ForEach(Array(beatRows.enumerated()), id: \.offset) { _, range in
                                HStack(spacing: 6) {
                                    ForEach(range, id: \.self) { i in
                                        let isCurrent = vm.playing && vm.currentBeat == i
                                        BeatDot(
                                            accent: vm.accents[i],
                                            current: isCurrent
                                        ) { vm.cycleAccent(i) }
                                    }
                                }
                            }
                        }
                        // 小节进度
                        ProgressView(value: vm.playing && vm.currentBeat >= 0
                            ? Double(vm.currentBeat + 1) / Double(vm.beatsPerBar)
                            : 0)
                            .tint(palette.accent)

                        // 音色选择（重拍/弱拍）
                        HStack(spacing: Lumen.Spacing.sm) {
                            SoundPicker(label: "重拍音色", selection: $vm.accentSound)
                            SoundPicker(label: "弱拍音色", selection: $vm.normalSound)
                        }
                    }
                }

                // 播放/停止大按钮（全宽 72dp，播放中 tune/off 红）
                Button {
                    vm.togglePlay()
                } label: {
                    Text(vm.playing ? "停止" : "播放")
                        .font(.title3.bold())
                        .foregroundStyle(.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 72)
                        .background(
                            vm.playing ? palette.tuneOff : palette.accent,
                            in: RoundedRectangle(cornerRadius: 28)
                        )
                }
            }
            .padding(Lumen.Spacing.page)
            .sheet(isPresented: $showingPresets) {
                MetronomePresetSheet(vm: vm)
            }
        }
    }
}

struct MetronomePresetSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.lumen) private var palette
    @ObservedObject var vm: MetronomeViewModel
    @State private var newName = ""
    @State private var editingId: String?
    @State private var renameText = ""

    var body: some View {
        NavigationStack {
            List {
                Section("保存当前拍号与 BPM 为新预设") {
                    HStack {
                        TextField("输入预设名称", text: $newName)
                            .textFieldStyle(LumenTextFieldStyle())
                        Button("保存") {
                            if vm.saveCurrentAsPreset(name: newName) {
                                newName = ""
                            }
                        }
                        .disabled(newName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                    if let err = vm.presetError {
                        Text(err)
                            .font(Lumen.caption)
                            .foregroundStyle(.red)
                    }
                }
                Section("全部预设（\(vm.presets.count)/32）") {
                    ForEach(vm.presets, id: \.id) { preset in
                        VStack(alignment: .leading, spacing: 6) {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(preset.name)
                                        .font(Lumen.label.weight(.semibold))
                                    Text("\(Int(preset.bpm)) BPM · \(preset.beatsPerBar)/\(preset.beatUnit)")
                                        .font(Lumen.caption)
                                        .foregroundStyle(palette.inkSecondary)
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
                        .swipeActions {
                            Button("删除", role: .destructive) {
                                vm.deletePreset(id: preset.id)
                            }
                        }
                    }
                }
            }
            .navigationTitle("节拍预设管理")
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

/// 拍点（重拍实心/普通半透/静音空心）。
struct BeatDot: View {
    @Environment(\.lumen) private var palette
    var accent: TickAccent
    var current: Bool
    var onClick: () -> Void

    var body: some View {
        Button(action: onClick) {
            Group {
                switch accent {
                case .accent:
                    Circle().fill(current ? palette.accent : palette.inkPrimary)
                case .normal:
                    Circle().fill((current ? palette.accent : palette.inkPrimary).opacity(0.4))
                case .muted:
                    Circle().stroke(current ? palette.accent : palette.inkSecondary, lineWidth: 1.5)
                }
            }
            .frame(width: current ? 18 : 12, height: current ? 18 : 12)
            .frame(width: 34, height: 34)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// 步进按钮。
struct StepButton: View {
    @Environment(\.lumen) private var palette
    var text: String
    var action: () -> Void

    init(_ text: String, action: @escaping () -> Void) {
        self.text = text
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Text(text)
                .font(Lumen.label)
                .lineLimit(1)
                .fixedSize()
                .foregroundStyle(palette.accent)
                .padding(.horizontal, 10)
                .padding(.vertical, 8)
                .background(palette.bgSurface, in: Capsule())
                .overlay(Capsule().stroke(palette.lineSubtle, lineWidth: 1))
        }
    }
}

/// 音色选择器。
struct SoundPicker: View {
    @Environment(\.lumen) private var palette
    var label: String
    @Binding var selection: TickSoundKind
    @ObservedObject private var entitlement = EntitlementStore.shared

    var body: some View {
        let unlocked = entitlement.isFeatureUnlocked(.metronomeFullSounds)
        Menu {
            ForEach(TickSoundKind.allCases, id: \.self) { kind in
                let locked = !unlocked && entitlement.isMetronomeSoundPro(soundId: kind.rawValue)
                Button {
                    if !locked || entitlement.requireOrPrompt(.metronomeFullSounds) {
                        selection = kind
                    }
                } label: {
                    let title = locked ? "\(kind.label) · PRO" : kind.label
                    if kind == selection {
                        Label(title, systemImage: "checkmark")
                    } else {
                        Text(title)
                    }
                }
            }
        } label: {
            VStack(alignment: .leading, spacing: 4) {
                Text(label)
                    .font(Lumen.caption)
                    .foregroundStyle(palette.inkSecondary)
                HStack {
                    Text(selection.label)
                        .font(Lumen.label)
                        .foregroundStyle(palette.inkPrimary)
                    Image(systemName: "chevron.down")
                        .font(.caption2)
                        .foregroundStyle(palette.inkSecondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(palette.bgSurface, in: RoundedRectangle(cornerRadius: 12))
        }
    }
}
