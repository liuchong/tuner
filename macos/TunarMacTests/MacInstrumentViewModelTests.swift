import Combine
import SwiftUI
import XCTest
@testable import TunarMac

final class MacInstrumentViewModelTests: XCTestCase {
    func testDongxiaoOwnsFixedScaleAndChromaticLists() {
        let subject = PassthroughSubject<AnalysisFrame, Never>()
        let vm = InstrumentViewModel(events: subject.eraseToAnyPublisher())
        vm.selectInstrument("dongxiao")

        XCTAssertEqual(vm.windFigure, .xiao)
        XCTAssertTrue(vm.supportsTongyin)
        XCTAssertEqual(vm.holeSystem, "8孔")
        // 三音区按实测孔位展开，指法图未覆盖的高音格留空。
        XCTAssertEqual(vm.scaleNotes.count, 19)
        XCTAssertEqual(vm.chromaticNotes.count, 32)
        XCTAssertEqual(Set(vm.scaleNotes.map(\.register)), [.low, .middle, .high])

        let chromaticNames = vm.chromaticNotes.map(\.noteName)
        vm.selectTongyin(9)
        XCTAssertEqual(
            Set(vm.scaleNotes.filter { $0.register == .low }.map(\.solfege)),
            Set(["1", "2", "3", "4", "5", "6", "7"])
        )
        XCTAssertEqual(vm.chromaticNotes.map(\.noteName), chromaticNames)
        XCTAssertEqual(vm.tongyinDegree, 9)
        vm.selectTongyin(8)
        XCTAssertEqual(vm.tongyinDegree, 9)
        vm.selectDetailTongyin(8)
        XCTAssertEqual(vm.detailTongyinDegree, 8)
        XCTAssertEqual(vm.tongyinDegree, 9)
    }

    func testMainAndDetailKeepIndependentDiagramPreviews() {
        let subject = PassthroughSubject<AnalysisFrame, Never>()
        let vm = InstrumentViewModel(events: subject.eraseToAnyPublisher())
        vm.selectInstrument("dongxiao")

        XCTAssertEqual(vm.scaleDiagramNote?.id, 0)
        XCTAssertEqual(vm.scaleDiagramNote?.holes, Array(repeating: .closed, count: 8))
        vm.selectFingeringPreview(7, scope: .scale)
        vm.selectFingeringPreview(1, scope: .chromatic)
        XCTAssertEqual(vm.scaleDiagramNote?.id, 7)
        XCTAssertEqual(vm.chromaticDiagramNote?.id, 1)

        vm.selectHoleSystem("6孔")
        XCTAssertEqual(vm.scaleDiagramNote?.holes.count, 6)
        XCTAssertEqual(vm.chromaticDiagramNote?.holes.count, 6)
    }

    func testRowsGroupThreeRegistersAtCoreAnchors() {
        let subject = PassthroughSubject<AnalysisFrame, Never>()
        let vm = InstrumentViewModel(events: subject.eraseToAnyPublisher())
        vm.selectInstrument("dongxiao")

        let rows = XiaoFingeringLayout.rows(for: vm.chromaticNotes)
        XCTAssertEqual(rows.count, 12)
        let outlet = rows.first { $0.baseSemitones == 0 }
        XCTAssertNil(outlet?.anchorHole)
        XCTAssertEqual(outlet?.notes.map(\.id), [0, 12, 24])
        XCTAssertEqual(rows.first { $0.baseSemitones == 1 }?.anchorHole, 0)
        XCTAssertEqual(rows.first { $0.baseSemitones == 10 }?.anchorHole, 7)
    }

    @MainActor
    func testWindFiguresRenderAtCompactWidth() throws {
        let subject = PassthroughSubject<AnalysisFrame, Never>()
        let vm = InstrumentViewModel(events: subject.eraseToAnyPublisher())
        for id in ["zhudi", "dongxiao", "shakuhachi", "ocarina", "xun"] {
            vm.selectInstrument(id)
            let chart = WindFingeringTable(
                vm: vm, notes: vm.scaleNotes, scope: .scale, title: vm.keyDisplay,
                metrics: .phone, ink: MacTheme.figureInk, onOpenDetail: nil
            )
            .frame(width: 320, height: 280)
            .padding(12)
            .background(Color(nsColor: .windowBackgroundColor))
            let renderer = ImageRenderer(content: chart)
            renderer.scale = 3
            let image = try XCTUnwrap(renderer.nsImage)
            XCTAssertEqual(image.size.width, 344)
            let preview = XCTAttachment(image: image)
            preview.name = id
            preview.lifetime = .keepAlways
            add(preview)
        }
    }

    func testFixedKeyVesselsUseTwoThumbHolesAndChromaticCharts() {
        let subject = PassthroughSubject<AnalysisFrame, Never>()
        let vm = InstrumentViewModel(events: subject.eraseToAnyPublisher())
        vm.selectInstrument("ocarina")
        XCTAssertEqual(vm.windFigure, .ocarina)
        XCTAssertFalse(vm.supportsTongyin)
        XCTAssertTrue(vm.supportsChromatic)
        XCTAssertEqual(vm.backHoleCount, 2)
        XCTAssertEqual(vm.scaleNotes.count, 13)
        XCTAssertEqual(vm.chromaticNotes.count, 21)
        XCTAssertEqual(vm.chromaticNotes.first?.midi, 69)
        XCTAssertEqual(vm.chromaticNotes.last?.holes, Array(repeating: .open, count: 12))
        vm.selectInstrument("xun")
        XCTAssertEqual(vm.windFigure, .xun)
        XCTAssertEqual(vm.backHoleCount, 2)
        XCTAssertEqual(vm.scaleNotes.count, 11)
        XCTAssertEqual(vm.chromaticNotes.count, 18)
        XCTAssertEqual(vm.chromaticNotes.first?.midi, 62)
        XCTAssertEqual(vm.chromaticNotes.dropFirst().first?.holes[4], .half)
        XCTAssertTrue(vm.chromaticNotes.allSatisfy { $0.holes.count == 10 })
    }

    func testZhudiAndShakuhachiShareTheAnchoredChart() {
        let subject = PassthroughSubject<AnalysisFrame, Never>()
        let vm = InstrumentViewModel(events: subject.eraseToAnyPublisher())

        vm.selectInstrument("zhudi")
        XCTAssertEqual(vm.windFigure, .dizi)
        XCTAssertTrue(vm.supportsTongyin)
        XCTAssertEqual(vm.holeCount, 6)
        XCTAssertEqual(Set(vm.scaleNotes.map(\.register)), [.low, .middle, .high])
        XCTAssertFalse(vm.chromaticNotes.isEmpty)

        vm.selectInstrument("shakuhachi")
        XCTAssertEqual(vm.windFigure, .shakuhachi)
        XCTAssertFalse(vm.supportsTongyin)
        XCTAssertEqual(vm.holeCount, 5)
        XCTAssertEqual(vm.backHoleCount, 1)
        XCTAssertEqual(vm.scaleNotes.count, 11)
        XCTAssertTrue(vm.chromaticNotes.isEmpty)
    }

    func testHeadstockStyleSwitchesGuitarFigure() {
        let suite = "MacInstrumentViewModelTests.headstock"
        let defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)
        defer { defaults.removePersistentDomain(forName: suite) }
        let subject = PassthroughSubject<AnalysisFrame, Never>()
        let vm = InstrumentViewModel(events: subject.eraseToAnyPublisher(), defaults: defaults)

        vm.selectInstrument("guitar")
        XCTAssertEqual(vm.stringFigure, .headstock(.inline6))
        vm.selectHeadstockStyle(.threePlusThree)
        XCTAssertEqual(vm.stringFigure, .headstock(.threePlusThree))
        vm.selectInstrument("guqin")
        XCTAssertEqual(vm.stringFigure, .guqin)
    }

    func testA4CalibrationRecalibratesStringAndWindTargetsAndPreviewTitle() {
        let events = PassthroughSubject<AnalysisFrame, Never>()
        let a4 = CurrentValueSubject<Double, Never>(440.0)
        let vm = InstrumentViewModel(
            events: events.eraseToAnyPublisher(),
            a4Publisher: a4.eraseToAnyPublisher(),
            initialA4Hz: 440.0
        )
        vm.selectInstrument("guitar")
        let a2Before = vm.strings.first { $0.midi == 45 }!.freqHz
        XCTAssertEqual(a2Before, 110.0, accuracy: 0.05)

        a4.send(442.0)
        let exp = expectation(description: "A4 recalibration delivered on main")
        DispatchQueue.main.async {
            let a2After = vm.strings.first { $0.midi == 45 }!.freqHz
            XCTAssertEqual(a2After, 110.5, accuracy: 0.05)

            vm.selectInstrument("dongxiao")
            let preview = vm.previewKeyDisplay(scope: .scale, steps: -3)
            XCTAssertNotNil(preview)
            XCTAssertNotEqual(preview, vm.keyDisplay)
            exp.fulfill()
        }
        wait(for: [exp], timeout: 2.0)
    }

    func testTappingStringAndWindCellsTriggersPreviewToneAndStopsOnLifecycleChange() {
        final class FakePreviewPlayer: InstrumentTonePlaying {
            var played: [Double] = []
            var stopCount = 0
            func playNote(frequencyHz: Double) { played.append(frequencyHz) }
            func stop() { stopCount += 1 }
        }

        let player = FakePreviewPlayer()
        let events = PassthroughSubject<AnalysisFrame, Never>()
        let vm = InstrumentViewModel(
            events: events.eraseToAnyPublisher(),
            initialA4Hz: 442.0,
            tonePlayer: player
        )
        vm.selectInstrument("guitar")
        vm.selectString(4) // A2 @ A4=442 -> 110.5Hz
        XCTAssertEqual(player.played.last ?? 0, 110.5, accuracy: 0.05)

        vm.selectInstrument("dongxiao")
        let chromaticNote = vm.chromaticNotes.first { $0.baseSemitones == 1 }!
        vm.selectFingeringPreview(chromaticNote.id, scope: .chromatic)
        XCTAssertEqual(player.played.last ?? 0, chromaticNote.freqHz, accuracy: 0.05)

        let stopsBeforeRelease = player.stopCount
        vm.releaseCapture()
        XCTAssertGreaterThan(player.stopCount, stopsBeforeRelease)
    }
}
