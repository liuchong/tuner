import SwiftUI

struct DesktopSettingsView: View {
    @StateObject private var settings = SettingsStore.shared
    @ObservedObject private var entitlement = EntitlementStore.shared

    var body: some View {
        let isEnglish = settings.language.resolvesToEnglish()
        let chineseUnlocked = entitlement.isFeatureUnlocked(.chineseSolfege)
        let proUnlocked = entitlement.isFeatureUnlocked(.microtonalTemperament)
        MacPageBackground {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text("设置")
                        .font(.largeTitle.bold())
                    Text("桌面端独立保存；分析参数即时下发共享引擎")
                        .foregroundStyle(.secondary)
                    MacCard {
                        VStack(alignment: .leading, spacing: 18) {
                            settingsRow(title: "吐呐 Pro") {
                                HStack {
                                    Text(entitlement.statusSummary(isEnglish: isEnglish))
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                    Button(entitlement.tier == .lifetimePro ? "查看权益" : "升级 / 解锁") {
                                        entitlement.showUpgradeSheet()
                                    }
                                    .buttonStyle(.bordered)
                                }
                            }
                            Divider()
                            settingsRow(title: "A4 校准") {
                                HStack {
                                    Slider(value: $settings.a4Hz, in: 415...466, step: 0.1)
                                    Text(String(format: "%.1f Hz", settings.a4Hz))
                                        .monospacedDigit()
                                        .frame(width: 88, alignment: .trailing)
                                }
                            }
                            Divider()
                            settingsRow(title: "唱名体系") {
                                Picker(
                                    "唱名体系",
                                    selection: Binding(
                                        get: { settings.solfegeSystem },
                                        set: { next in
                                            if next == .chinese && !entitlement.requireOrPrompt(.chineseSolfege) {
                                                return
                                            }
                                            settings.solfegeSystem = next
                                        }
                                    )
                                ) {
                                    ForEach(
                                        [
                                            SolfegeSystem.fixedDo,
                                            .movableDo,
                                            .numbered,
                                            .chinese,
                                        ],
                                        id: \.self
                                    ) { s in
                                        Text(s == .chinese && !chineseUnlocked ? "\(s.label) · PRO" : s.label).tag(s)
                                    }
                                }
                                .labelsHidden()
                            }
                            Divider()
                            settingsRow(title: "调式") {
                                HStack {
                                    Picker("主音", selection: $settings.keyTonicPc) {
                                        ForEach(0..<12, id: \.self) {
                                            Text(Tonic.labels[$0]).tag($0)
                                        }
                                    }
                                    Picker(
                                        "类别",
                                        selection: Binding(
                                            get: { settings.keyMode },
                                            set: { next in
                                                let isChinese = next != .major && next != .minor
                                                if isChinese && !entitlement.requireOrPrompt(.chineseSolfege) {
                                                    return
                                                }
                                                settings.keyMode = next
                                            }
                                        )
                                    ) {
                                        ForEach(
                                            [
                                                ModeKind.major,
                                                .minor,
                                                .gong,
                                                .shang,
                                                .jue,
                                                .zhi,
                                                .yu,
                                            ],
                                            id: \.self
                                        ) { m in
                                            let isChinese = m != .major && m != .minor
                                            Text(isChinese && !chineseUnlocked ? "\(m.label) · PRO" : m.label).tag(m)
                                        }
                                    }
                                }
                                .disabled(settings.solfegeSystem == .fixedDo)
                            }
                            Divider()
                            InputControlsView(settings: settings)
                            Divider()
                            settingsRow(title: "专业模式") {
                                Toggle(
                                    "启用律制选择和增强分析",
                                    isOn: Binding(
                                        get: { settings.proMode && proUnlocked },
                                        set: { enabled in
                                            if enabled && !entitlement.requireOrPrompt(.microtonalTemperament) {
                                                return
                                            }
                                            settings.proMode = enabled
                                        }
                                    )
                                )
                            }
                            if settings.proMode && proUnlocked {
                                Divider()
                                settingsRow(title: "律制") {
                                    Picker("律制", selection: $settings.temperament) {
                                        ForEach([12, 19, 24, 31], id: \.self) {
                                            Text("\($0)-TET").tag($0)
                                        }
                                    }
                                    .labelsHidden()
                                }
                            }
                            Divider()
                            settingsRow(title: "界面语言") {
                                Picker("界面语言", selection: $settings.language) {
                                    ForEach(AppLanguage.allCases, id: \.self) { lang in
                                        Text(lang.label(isEnglish: isEnglish)).tag(lang)
                                    }
                                }
                                .labelsHidden()
                            }
                            Divider()
                            settingsRow(title: "主题") {
                                Picker("主题", selection: $settings.themeMode) {
                                    ForEach(ThemeMode.allCases, id: \.self) {
                                        Text($0.label).tag($0)
                                    }
                                }
                                .pickerStyle(.segmented)
                                .labelsHidden()
                            }
                            Divider()
                            settingsRow(title: "触觉反馈") {
                                VStack(alignment: .leading) {
                                    Toggle("准音提示", isOn: $settings.hapticsEnabled)
                                    Text("macOS 无对应触觉硬件时静默不执行。")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            Divider()
                            settingsRow(title: "应用版本") {
                                Text(AppBuild.label).monospacedDigit()
                            }
                            Divider()
                            settingsRow(title: "隐私与声学说明") {
                                Text("麦克风拾音、音高分析与练习记录仅保存在本地设备；所有声学参考音仅作校准和教学演示用途。")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .padding(24)
            }
        }
    }

    private func settingsRow<Content: View>(
        title: String,
        @ViewBuilder content: () -> Content
    ) -> some View {
        HStack(alignment: .top, spacing: 24) {
            Text(title)
                .font(.headline)
                .frame(width: 130, alignment: .leading)
            content()
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
