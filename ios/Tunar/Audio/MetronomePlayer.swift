import AVFoundation
import Combine

/// 一次 tick 的 UI 事件（atMs 为预计呈现时刻，用于同步闪拍动画）。
struct TickEvent {
    let beatIndex: Int
    let accent: TickAccent
    let atMs: UInt64
}

/// 节拍器播放器：AVAudioEngine + PlayerNode，后台队列定时 render 填缓冲。
/// TickInfo 经 subject 驱动 UI 闪拍（与声音对齐：offset + 在途缓冲换算）。
final class MetronomePlayer: ObservableObject, @unchecked Sendable {
    let ticks = PassthroughSubject<TickEvent, Never>()

    private let stateLock = NSLock()
    private var engine: AVAudioEngine?
    private var player: AVAudioPlayerNode?
    private var renderEngine: MetronomeEngine?
    private var timer: DispatchSourceTimer?
    private let sampleRate = 44100.0
    private var scheduledSamples: UInt64 = 0
    private var playedSamples: UInt64 = 0
    private var lastRenderCursor: UInt64 = 0
    private var isPlaying = false

    func start(engine renderEngine: MetronomeEngine) {
        stateLock.lock()
        if isPlaying { stateLock.unlock(); return }
        isPlaying = true
        scheduledSamples = 0
        playedSamples = 0
        stateLock.unlock()

        ReferenceToneActivity.shared.setMetronome(self, active: true) { [weak self] in self?.stop() }
        self.renderEngine = renderEngine
        #if os(iOS)
        do {
            let session = AVAudioSession.sharedInstance()
            // 若麦克风采集正在运行，保持 .playAndRecord 避免打断调音/练音采集
            if CaptureHub.shared.running {
                try session.setCategory(.playAndRecord, mode: .measurement, options: [.defaultToSpeaker, .mixWithOthers])
            } else {
                try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
            }
            try session.setActive(true)
        } catch { stop(); return }
        #endif

        let av = AVAudioEngine()
        let node = AVAudioPlayerNode()
        let format = AVAudioFormat(standardFormatWithSampleRate: sampleRate, channels: 1)!
        av.attach(node)
        av.connect(node, to: av.mainMixerNode, format: format)
        do { try av.start() } catch { stop(); return }
        node.play()
        engine = av
        player = node

        // 后台队列：每 ~10ms 补缓冲（保持 ≥3 个在途）
        let timer = DispatchSource.makeTimerSource(queue: .global(qos: .userInitiated))
        timer.schedule(deadline: .now(), repeating: .milliseconds(10))
        timer.setEventHandler { [weak self] in self?.pump() }
        timer.resume()
        self.timer = timer
    }

    /// 已排队但尚未回放完的采样数（锁保护 + 饱和减法）。
    private func inFlightSamples() -> UInt64 {
        stateLock.lock()
        defer { stateLock.unlock() }
        return scheduledSamples > playedSamples ? scheduledSamples - playedSamples : 0
    }

    private func pump() {
        stateLock.lock()
        let active = isPlaying
        stateLock.unlock()
        guard active, let node = player, let re = renderEngine else { return }
        let chunk: UInt32 = 1024
        while inFlightSamples() < UInt64(chunk) * 3 {
            stateLock.lock()
            let stillActive = isPlaying
            stateLock.unlock()
            guard stillActive else { return }
            let frame = re.render(frames: chunk)
            let buf = AVAudioPCMBuffer(
                pcmFormat: AVAudioFormat(standardFormatWithSampleRate: sampleRate, channels: 1)!,
                frameCapacity: chunk
            )!
            buf.frameLength = chunk
            let dst = buf.floatChannelData![0]
            frame.samples.withUnsafeBufferPointer { ptr in
                if let base = ptr.baseAddress {
                    dst.update(from: base, count: Int(chunk))
                }
            }
            let nowMs = UInt64(ProcessInfo.processInfo.systemUptime * 1000)
            let queued = inFlightSamples()
            for tick in frame.ticks {
                let atMs = nowMs + UInt64(
                    max(0.0, Double(queued + tick.sampleOffset) / sampleRate * 1000.0)
                )
                ticks.send(
                    TickEvent(beatIndex: Int(tick.beatIndex), accent: tick.accent, atMs: atMs)
                )
            }
            let samplesThisBuffer = UInt64(chunk)
            stateLock.lock()
            scheduledSamples += samplesThisBuffer
            stateLock.unlock()
            node.scheduleBuffer(buf) { [weak self] in
                guard let self else { return }
                self.stateLock.lock()
                self.playedSamples += samplesThisBuffer
                self.stateLock.unlock()
            }
        }
    }

    func stop() {
        ReferenceToneActivity.shared.setMetronome(self, active: false) {}
        stateLock.lock()
        isPlaying = false
        stateLock.unlock()
        timer?.cancel()
        timer = nil
        player?.stop()
        engine?.stop()
        engine = nil
        player = nil
        renderEngine = nil
    }
}
