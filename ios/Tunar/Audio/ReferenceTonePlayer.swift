import AVFoundation
import Foundation

/// 固定音高播放器；频率由 Rust core 提供，原生层用连续 Double 相位合成无接缝声波。
@MainActor
protocol ReferenceTonePlaying: AnyObject {
    func play(frequencyHz: Double)
    func setHarmonicProfile(_ gains: [Float])
    func stop()
}

extension ReferenceTonePlaying {
    func setHarmonicProfile(_ gains: [Float]) {}
}

/// 渲染线程与主线程共享的振荡器状态（锁持有极短，仅读写标量，回调零分配）。
private final class OscillatorState: @unchecked Sendable {
    private let lock = NSLock()
    private var phase: Double = 0
    private var frequencyHz: Double = 440
    private var currentGain: Double = 0
    private var targetGain: Double = 0
    private var g0: Double = 0.65
    private var g1: Double = 0
    private var g2: Double = 0
    private var g3: Double = 0

    func setTarget(frequencyHz: Double?, gain: Double) {
        lock.lock()
        if let frequencyHz { self.frequencyHz = frequencyHz }
        targetGain = gain
        lock.unlock()
    }

    func setHarmonicGains(_ gains: [Float]) {
        lock.lock()
        if gains.isEmpty {
            g0 = 0.65
            g1 = 0
            g2 = 0
            g3 = 0
        } else {
            g0 = gains.indices.contains(0) && gains[0].isFinite ? Double(gains[0]) : 0
            g1 = gains.indices.contains(1) && gains[1].isFinite ? Double(gains[1]) : 0
            g2 = gains.indices.contains(2) && gains[2].isFinite ? Double(gains[2]) : 0
            g3 = gains.indices.contains(3) && gains[3].isFinite ? Double(gains[3]) : 0
        }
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
        let h0 = g0
        let h1 = g1
        let h2 = g2
        let h3 = g3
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
            var sample = sin(ph) * h0
            if h1 > 0 { sample += sin(ph * 2.0) * h1 }
            if h2 > 0 { sample += sin(ph * 3.0) * h2 }
            if h3 > 0 { sample += sin(ph * 4.0) * h3 }
            buffer[i] = Float(sample * g)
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
    private var changeToken = 0
    private var sourceNode: AVAudioSourceNode?

    func setHarmonicProfile(_ gains: [Float]) {
        osc.setHarmonicGains(gains)
    }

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
            osc.setTarget(frequencyHz: frequencyHz, gain: 1.0)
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

/// 乐器音高按钮单次点按试听协议；频率由 Rust core 提供，自然衰减后自动停音。
protocol InstrumentTonePlaying: AnyObject {
    func playNote(frequencyHz: Double)
    func stop()
}

final class NoOpInstrumentTonePlayer: InstrumentTonePlaying {
    func playNote(frequencyHz: Double) {}
    func stop() {}
}

/// 乐器短音拨弦振荡器状态（渲染线程零分配，锁仅读写标量）。
private final class PluckOscillatorState: @unchecked Sendable {
    private let lock = NSLock()
    private var activeFreq: Double = 0
    private var phase: Double = 0
    private var sampleIndex: Int = 0
    private var fadeGain: Double = 0
    private var fadingForRetrigger = false
    private var fadingForStop = false
    private var nextFreq: Double?
    private var stateRevision: UInt64 = 0

    private static let durationSeconds = 1.25
    private static let attackSeconds = 0.010
    private static let releaseSeconds = 0.050
    private static let decayTauSeconds = 0.50
    private static let quickFadeSeconds = 0.006
    private static let stopFadeSeconds = 0.015
    private static let peakGain = 0.72
    private static let harmonicWeights: [Double] = [1.0, 0.45, 0.20, 0.08]

    func trigger(frequencyHz: Double) {
        lock.lock()
        stateRevision &+= 1
        fadingForStop = false
        if activeFreq > 0 && fadeGain > 0 {
            nextFreq = frequencyHz
            fadingForRetrigger = true
        } else {
            activeFreq = frequencyHz
            nextFreq = nil
            phase = 0
            sampleIndex = 0
            fadeGain = 1.0
            fadingForRetrigger = false
        }
        lock.unlock()
    }

    func requestStop() {
        lock.lock()
        stateRevision &+= 1
        nextFreq = nil
        fadingForRetrigger = false
        if activeFreq > 0 && fadeGain > 0 {
            fadingForStop = true
        } else {
            activeFreq = 0
            fadeGain = 0
            fadingForStop = false
        }
        lock.unlock()
    }

    func reset() {
        lock.lock()
        stateRevision &+= 1
        activeFreq = 0
        phase = 0
        sampleIndex = 0
        fadeGain = 0
        fadingForRetrigger = false
        fadingForStop = false
        nextFreq = nil
        lock.unlock()
    }

    /// 渲染一段单声道短音采样；返回是否仍有发声或待起振音。
    func render(frameCount: Int, sampleRate: Double, buffer: UnsafeMutablePointer<Float>) -> Bool {
        let totalSamples = Int(sampleRate * Self.durationSeconds)
        let attackSamples = max(1, Int(sampleRate * Self.attackSeconds))
        let releaseSamples = max(1, Int(sampleRate * Self.releaseSeconds))
        let releaseStart = max(attackSamples, totalSamples - releaseSamples)
        let quickFadeStep = 1.0 / max(1.0, sampleRate * Self.quickFadeSeconds)
        let stopFadeStep = 1.0 / max(1.0, sampleRate * Self.stopFadeSeconds)
        let nyquistLimit = sampleRate * 0.45

        lock.lock()
        let rev = stateRevision
        var freq = activeFreq
        var ph = phase
        var idx = sampleIndex
        var gain = fadeGain
        var retriggering = fadingForRetrigger
        var stopping = fadingForStop
        var queued = nextFreq
        lock.unlock()

        for i in 0..<frameCount {
            if retriggering {
                gain = max(0.0, gain - quickFadeStep)
                if gain <= 0.0 {
                    if let nf = queued {
                        freq = nf
                        queued = nil
                        ph = 0
                        idx = 0
                        gain = 1.0
                    } else {
                        freq = 0
                    }
                    retriggering = false
                }
            } else if stopping {
                gain = max(0.0, gain - stopFadeStep)
                if gain <= 0.0 {
                    freq = 0
                    stopping = false
                }
            }

            if freq > 0 && idx < totalSamples && gain > 0 {
                let t = Double(idx) / sampleRate
                let attack = idx < attackSamples
                    ? 0.5 * (1.0 - cos(.pi * Double(idx) / Double(attackSamples)))
                    : 1.0
                let tail = idx >= releaseStart
                    ? min(1.0, max(0.0, Double(totalSamples - idx) / Double(releaseSamples)))
                    : 1.0
                var wave = 0.0
                var norm = 0.0
                for (hIndex, weight) in Self.harmonicWeights.enumerated() {
                    let mult = Double(hIndex + 1)
                    if freq * mult >= nyquistLimit { break }
                    let decay = exp(-t / (Self.decayTauSeconds / mult))
                    wave += weight * decay * sin(ph * mult)
                    norm += weight
                }
                let sample = norm > 0 ? (wave / norm) * attack * tail * gain * Self.peakGain : 0.0
                buffer[i] = Float(sample)
                ph += 2.0 * Double.pi * freq / sampleRate
                if ph >= 2.0 * Double.pi { ph -= 2.0 * Double.pi }
                idx += 1
                if idx >= totalSamples {
                    freq = 0
                    gain = 0
                }
            } else {
                buffer[i] = 0
            }
        }

        lock.lock()
        if stateRevision == rev {
            activeFreq = freq
            phase = ph
            sampleIndex = idx
            fadeGain = gain
            fadingForRetrigger = retriggering
            fadingForStop = stopping
            nextFreq = queued
        }
        let stillActive = activeFreq > 0 || nextFreq != nil || fadeGain > 0
        lock.unlock()
        return stillActive
    }
}

/// 乐器音高按钮短音试听播放器（iOS / macOS 共用，自然衰减后自动停机释放资源）。
final class InstrumentTonePlayer: InstrumentTonePlaying, @unchecked Sendable {
    private let queue = DispatchQueue(label: "com.liuchong.tunar.instrument-preview")
    private let osc = PluckOscillatorState()
    private let sampleRate = 48_000.0
    private var audioEngine: AVAudioEngine?
    private var sourceNode: AVAudioSourceNode?
    private var stopWorkItem: DispatchWorkItem?
    private var generation: UInt64 = 0

    func playNote(frequencyHz: Double) {
        guard frequencyHz.isFinite, frequencyHz > 0 else { return }
        #if os(iOS)
        let isCapturing = Thread.isMainThread
            ? CaptureHub.shared.running
            : (AVAudioSession.sharedInstance().category == .playAndRecord)
        #endif
        queue.async { [self] in
            generation &+= 1
            let token = generation
            stopWorkItem?.cancel()
            stopWorkItem = nil

            ReferenceToneActivity.shared.register(self) { [weak self] in
                self?.stop()
            }

            #if os(iOS)
            do {
                let session = AVAudioSession.sharedInstance()
                if isCapturing {
                    try session.setCategory(
                        .playAndRecord,
                        mode: .measurement,
                        options: [.defaultToSpeaker, .mixWithOthers]
                    )
                } else {
                    try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
                }
                try session.setActive(true)
            } catch {
                ReferenceToneActivity.shared.set(self, active: false)
                return
            }
            #endif

            let engine = ensureEngineLocked()
            osc.trigger(frequencyHz: frequencyHz)
            if !engine.isRunning {
                do {
                    try engine.start()
                } catch {
                    osc.reset()
                    ReferenceToneActivity.shared.set(self, active: false)
                    return
                }
            }
            ReferenceToneActivity.shared.set(self, active: true)
            scheduleIdleStopLocked(after: 1.32, token: token)
        }
    }

    func stop() {
        queue.async { [self] in
            generation &+= 1
            let token = generation
            stopWorkItem?.cancel()
            stopWorkItem = nil
            osc.requestStop()
            scheduleIdleStopLocked(after: 0.03, token: token)
        }
    }

    private func ensureEngineLocked() -> AVAudioEngine {
        if let engine = audioEngine { return engine }
        let engine = AVAudioEngine()
        let state = osc
        let sr = sampleRate
        let format = AVAudioFormat(standardFormatWithSampleRate: sr, channels: 1)!
        let node = AVAudioSourceNode(format: format) { _, _, frameCount, audioBufferList -> OSStatus in
            let abl = UnsafeMutableAudioBufferListPointer(audioBufferList)
            if let mData = abl.first?.mData {
                let ptr = mData.assumingMemoryBound(to: Float.self)
                _ = state.render(frameCount: Int(frameCount), sampleRate: sr, buffer: ptr)
            }
            return noErr
        }
        engine.attach(node)
        engine.connect(node, to: engine.mainMixerNode, format: format)
        audioEngine = engine
        sourceNode = node
        return engine
    }

    private func scheduleIdleStopLocked(after seconds: TimeInterval, token: UInt64) {
        let work = DispatchWorkItem { [weak self] in
            guard let self, self.generation == token else { return }
            self.audioEngine?.stop()
            self.osc.reset()
            ReferenceToneActivity.shared.set(self, active: false)
        }
        stopWorkItem = work
        queue.asyncAfter(deadline: .now() + seconds, execute: work)
    }

    deinit {
        stopWorkItem?.cancel()
        audioEngine?.stop()
        ReferenceToneActivity.shared.set(self, active: false)
    }
}
