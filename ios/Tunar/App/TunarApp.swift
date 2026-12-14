import SwiftUI

@main
struct TunarApp: App {
    @StateObject private var settings = SettingsStore.shared

    var body: some Scene {
        WindowGroup {
            ThemedRootContainer(settings: settings)
        }
    }
}

private struct ThemedRootContainer: View {
    @ObservedObject var settings: SettingsStore
    @ObservedObject private var entitlement = EntitlementStore.shared
    @Environment(\.colorScheme) private var systemScheme

    var body: some View {
        let isDark = settings.effectiveDarkScheme(system: systemScheme)
        let isEnglish = settings.language.resolvesToEnglish()
        VStack(spacing: 0) {
            RootTabView()
            AdBannerSlot(store: entitlement, isEnglish: isEnglish)
        }
        .tunarTheme(darkScheme: isDark)
        .onAppear { settings.applyToEngine() }
        .sheet(isPresented: $entitlement.isSheetVisible) {
            ProUpgradeSheet(store: entitlement, isEnglish: isEnglish)
        }
    }
}

/// 底部 5 tab（design-system §6.8）
struct RootTabView: View {
    @Environment(\.lumen) private var palette
    @State private var selected = LaunchOverrides.initialTab
    @StateObject private var practice = PracticeWorkspaceModel()
    @Environment(\.scenePhase) private var scenePhase
    var body: some View {
        TabView(selection: $selected) {
            TunerView { selected = 2 }
                .tabItem { Label("调音", systemImage: "tuningfork") }.tag(0)
            InstrumentView()
                .tabItem { Label("乐器", systemImage: "pianokeys") }.tag(1)
            ProfessionalSpectrumView()
                .tabItem { Label("频谱", systemImage: "waveform.path.ecg") }.tag(2)
            MetronomeView()
                .tabItem { Label("节拍器", systemImage: "metronome") }.tag(3)
            SettingsView()
                .tabItem { Label("设置", systemImage: "gearshape") }.tag(4)
        }
        .tint(palette.accent)
        .environmentObject(practice)
        .onAppear { updateCapture() }
        .onChange(of: selected) { _, _ in updateCapture() }
        .onChange(of: scenePhase) { _, _ in updateCapture() }
        .onDisappear { practice.suspend() }
    }
    private func updateCapture() {
        if scenePhase == .active && selected <= 2 { practice.requestCapture() } else { practice.suspend() }
    }
}

/// 仅 DEBUG 生效的启动参数（`-TunarInitialTab 1 -TunarInitialInstrument guqin`），
/// 用于截图自动化直达指定页面；Release 构建恒为默认值。
enum LaunchOverrides {
    static var initialTab: Int {
        #if DEBUG
        return UserDefaults.standard.integer(forKey: "TunarInitialTab")
        #else
        return 0
        #endif
    }

    static var initialInstrument: String? {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "TunarInitialInstrument")
        #else
        return nil
        #endif
    }
}
