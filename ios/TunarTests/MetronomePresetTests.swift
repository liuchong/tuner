import XCTest
#if os(macOS)
@testable import TunarMac
#else
@testable import Tunar
#endif

private final class DummyMetronomeEngine: MetronomeEngine {
    func render(frames: UInt32) -> RenderFrame { RenderFrame(samples: [Float](repeating: 0, count: Int(frames)), ticks: []) }
    func setBpm(bpm: Double) {}
    func setTimeSignature(beats: UInt8, unit: UInt8) {}
    func setAccents(accents: [TickAccent]) {}
    func setClickSamples(accent: [Float], normal: [Float]) {}
    func tap(timestampSamples: UInt64) -> Double { 120 }
    func start(atSample: UInt64) {}
    func stop() {}
    func isRunning() -> Bool { false }
}

private final class DummyMetronomeFactory: MetronomeEngineFactory {
    func create(config: MetronomeConfig) -> MetronomeEngine { DummyMetronomeEngine() }
}

@MainActor
final class MetronomePresetTests: XCTestCase {
    func testPresetLifecyclePersistsAndValidatesViaRustCore() {
        let suite = "MetronomePresetTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!

        let vm = MetronomeViewModel(
            factory: DummyMetronomeFactory(),
            player: MetronomePlayer(),
            sounds: [.click: [0.1], .bell: [0.2]],
            defaults: defaults
        )
        XCTAssertEqual(vm.presets.count, 4)

        vm.setBpm(108)
        vm.setTimeSignature(beats: 3, unit: 4)
        XCTAssertTrue(vm.saveCurrentAsPreset(name: "圆舞曲练习", id: "waltz_test"))
        XCTAssertEqual(vm.presets.count, 5)
        XCTAssertEqual(vm.activePresetId, "waltz_test")

        XCTAssertFalse(vm.saveCurrentAsPreset(name: "   "))
        XCTAssertNotNil(vm.presetError)

        XCTAssertTrue(vm.renamePreset(id: "waltz_test", newName: "维也纳圆舞曲"))
        XCTAssertEqual(vm.presets.last?.name, "维也纳圆舞曲")

        // 重新实例化验证持久化恢复
        let reloaded = MetronomeViewModel(
            factory: DummyMetronomeFactory(),
            player: MetronomePlayer(),
            sounds: [.click: [0.1], .bell: [0.2]],
            defaults: defaults
        )
        XCTAssertEqual(reloaded.presets.count, 5)
        reloaded.applyPreset(reloaded.presets[4])
        XCTAssertEqual(reloaded.bpm, 108, accuracy: 0.01)
        XCTAssertEqual(reloaded.beatsPerBar, 3)

        reloaded.deletePreset(id: "waltz_test")
        XCTAssertEqual(reloaded.presets.count, 4)
    }
}
