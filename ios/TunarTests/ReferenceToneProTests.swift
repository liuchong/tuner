import XCTest
#if os(macOS)
@testable import TunarMac
#else
@testable import Tunar
#endif

private final class SpyReferencePlayer: ReferenceTonePlaying {
    var played: [Double] = []
    var harmonicProfiles: [[Float]] = []
    var stopCount = 0

    func play(frequencyHz: Double) { played.append(frequencyHz) }
    func setHarmonicProfile(_ gains: [Float]) { harmonicProfiles.append(gains) }
    func stop() { stopCount += 1 }
}

@MainActor
final class ReferenceToneProTests: XCTestCase {
    func testTimbreVolumeAndIntervalsForwardToPlayer() throws {
        let player = SpyReferencePlayer()
        let vm = TuningForkViewModel(initialConfig: defaultTunarConfig(), player: player)

        let a4 = try XCTUnwrap(vm.tones.first(where: { $0.stepFromA4 == 0 }))
        vm.toggle(a4)
        XCTAssertEqual(player.played.last ?? 0, 440, accuracy: 0.01)
        XCTAssertEqual(player.harmonicProfiles.last?.count, 1)
        let pureGainSum = (player.harmonicProfiles.last ?? []).reduce(0, +)

        vm.timbre = .warmHarmonic
        vm.volume = 0.5
        XCTAssertGreaterThan(player.harmonicProfiles.count, 1)
        XCTAssertEqual(player.harmonicProfiles.last?.count, 4)
        let warmGainSum = (player.harmonicProfiles.last ?? []).reduce(0, +)
        XCTAssertLessThan(warmGainSum, pureGainSum)

        vm.ratioSet = .pythagoreanPentatonic
        XCTAssertEqual(vm.intervals.count, 6)
        vm.ratioSet = .justIntonation
        XCTAssertEqual(vm.intervals.count, 9)
        let fifth = try XCTUnwrap(vm.intervals.first(where: { $0.id == "perfect_fifth" }))
        vm.playInterval(fifth)
        XCTAssertEqual(vm.playingIntervalId, "perfect_fifth")
        XCTAssertEqual(player.played.last ?? 0, 660, accuracy: 0.01)
    }
}
