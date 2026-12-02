import AVFoundation
import Foundation

/// 固定音高播放器；频率由 Rust core 提供，原生层用连续 Double 相位合成无接缝正弦波。
@MainActor
protocol ReferenceTonePlaying: AnyObject {
    func play(frequencyHz: Double)
    func stop()
}

/// 渲染线程与主线程共享的振荡器状态（锁持有极短，仅读写标量）。
private final class OscillatorState: @unchecked Sendable {
    private let lock = NSLock()
    private var phase: Double = 0
    private var frequencyHz: Double = 440
    private var currentGain: Double = 0
    private var targetGain: Double = 0

    func setTarget(frequencyHz: Double?, gain: Double) {
        lock.lock()
        if let frequencyHz { self.frequencyHz = frequencyHz }
        targetGain = gain
        lock.unlock()
    }

    func reset() {
        lock.lock()
        phase = 0
        currentGain = 0
        targetGain = 0
        lock.unlock()
    }

    func render(frameCount: Int, sampleRate: Double, buffer: UnsafeMutablePointer<Float>) {
        lock.lock()
        var ph = phase
        let freq = frequencyHz
        var g = currentGain
        let target = targetGain
        lock.unlock()

        let phaseStep = 2.0 * Double.pi * freq / sampleRate
        // 20ms 线性淡入/淡出步长
        let rampStep = 1.0 / max(1.0, sampleRate * 0.02)
        for i in 0..<frameCount {
            if g < target {
                g = min(target, g + rampStep)
            } else if g > target {
                g = max(target, g - rampStep)
            }
            buffer[i] = Float(sin(ph) * g)
            ph += phaseStep
            if ph >= 2.0 * Double.pi { ph -= 2.0 * Double.pi }
        }

        lock.lock()
        phase = ph
        currentGain = g
        lock.unlock()
    }
}

@MainActor
final class ReferenceTonePlayer: ReferenceTonePlaying {
    var onExternalStop: (@MainActor () -> Void)?

    private let audioEngine = AVAudioEngine()
    private let osc = OscillatorState()
    private let sampleRate = 48_000.0
    private let gain = 0.65
    private var changeToken = 0
    private var sourceNode: AVAudioSourceNode?

    init() {
        let state = osc
        let sr = sampleRate
        let format = AVAudioFormat(standardFormatWithSampleRate: sampleRate, channels: 1)!
        let node = AVAudioSourceNode(format: format) { _, _, frameCount, audioBufferList -> OSStatus in
            let abl = UnsafeMutableAudioBufferListPointer(audioBufferList)
            if let mData = abl.first?.mData {
                let ptr = mData.assumingMemoryBound(to: Float.self)
                state.render(frameCount: Int(frameCount), sampleRate: sr, buffer: ptr)
            }
            return noErr
        }
        sourceNode = node
        audioEngine.attach(node)
        audioEngine.connect(node, to: audioEngine.mainMixerNode, format: format)
    }

    func play(frequencyHz: Double) {
        ReferenceToneActivity.shared.register(self) { [weak self] in
            self?.stop(notifyExternal: true)
        }
        guard frequencyHz.isFinite, frequencyHz > 0 else { return }
        changeToken += 1
        let token = changeToken

        #if os(iOS)
        do {
            let session = AVAudioSession.sharedInstance()
            if CaptureHub.shared.running {
                try session.setCategory(.playAndRecord, mode: .measurement, options: [.defaultToSpeaker, .mixWithOthers])
            } else {
                try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
            }
            try session.setActive(true)
        } catch {
            ReferenceToneActivity.shared.set(self, active: false)
            return
        }
        #endif

        do {
            if !audioEngine.isRunning {
                osc.reset()
                try audioEngine.start()
            }
            osc.setTarget(frequencyHz: frequencyHz, gain: gain)
            ReferenceToneActivity.shared.set(self, active: true)
            _ = token
        } catch {
            ReferenceToneActivity.shared.set(self, active: false)
            audioEngine.stop()
        }
    }

    func stop() {
        stop(notifyExternal: false)
    }

    private func stop(notifyExternal: Bool) {
        changeToken += 1
        let token = changeToken
        osc.setTarget(frequencyHz: nil, gain: 0)
        if notifyExternal { onExternalStop?() }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.03) { [weak self] in
            guard let self, token == self.changeToken else { return }
            self.audioEngine.stop()
            self.osc.reset()
            ReferenceToneActivity.shared.set(self, active: false)
        }
    }

    deinit {
        ReferenceToneActivity.shared.set(self, active: false)
    }
}
