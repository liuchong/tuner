package com.liuchong.tunar.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

object ReferenceToneActivity {
    private val players = java.util.concurrent.ConcurrentHashMap.newKeySet<Any>()
    fun set(player: Any, active: Boolean) { if (active) players.add(player) else players.remove(player) }
    val isActive: Boolean get() = players.isNotEmpty()
    fun stopAll() {
        players.toList().forEach {
            when (it) {
                is ReferenceTonePlayer -> it.stop()
                is InstrumentTonePlayer -> it.stop()
            }
        }
        MetronomeActivity.stopAll()
    }
}

/** 乐器页面单次点按试听播放器；频率由 Rust core 提供，自然衰减后自动停音。 */
interface InstrumentTonePlayer : AutoCloseable {
    fun playNote(frequencyHz: Double)
    fun stop()
    override fun close() = stop()
}

object NoOpInstrumentTonePlayer : InstrumentTonePlayer {
    override fun playNote(frequencyHz: Double) = Unit
    override fun stop() = Unit
}

/** 固定音高播放器；频率值由 Rust core 提供。 */
interface ReferenceTonePlayer : AutoCloseable {
    /** 播放或平滑切换到指定固定频率。 */
    fun play(frequencyHz: Double)

    /** 更新抗混叠归一化谐波增益向量（最多 4 项，由 Rust `referenceToneProfile` 提供）。 */
    fun setHarmonicProfile(gains: List<Float>) = Unit

    /** 约 20ms 淡出后停止发声。 */
    fun stop()

    override fun close()
}

/** AudioTrack 的最小可替换边界，确保 JVM 测试可验证惰性启动。 */
internal interface ReferenceToneOutput {
    fun play()
    fun write(buffer: FloatArray): Int
    fun pause()
    fun flush()
    fun release()
}

internal interface ReferenceToneAudioFocus {
    fun request(onLoss: () -> Unit): Boolean
    fun abandon()
}

private object NoOpReferenceToneAudioFocus : ReferenceToneAudioFocus {
    override fun request(onLoss: () -> Unit) = true
    override fun abandon() = Unit
}

private fun referenceToneAudioAttributes(): AudioAttributes =
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

private class AndroidReferenceToneAudioFocus(context: Context) : ReferenceToneAudioFocus {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var legacyListener: AudioManager.OnAudioFocusChangeListener? = null
    private var request: AudioFocusRequest? = null

    override fun request(onLoss: () -> Unit): Boolean {
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change != AudioManager.AUDIOFOCUS_GAIN) onLoss()
        }
        legacyListener = listener
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(referenceToneAudioAttributes())
                .setOnAudioFocusChangeListener(listener)
                .build()
            request = focusRequest
            manager.requestAudioFocus(focusRequest)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    override fun abandon() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            request?.let(manager::abandonAudioFocusRequest)
        } else {
            @Suppress("DEPRECATION")
            legacyListener?.let(manager::abandonAudioFocus)
        }
        request = null
        legacyListener = null
    }
}

private class AndroidReferenceToneOutput(
    private val track: AudioTrack,
) : ReferenceToneOutput {
    override fun play() = track.play()

    override fun write(buffer: FloatArray): Int =
        track.write(buffer, 0, buffer.size, AudioTrack.WRITE_BLOCKING)

    override fun pause() = track.pause()
    override fun flush() = track.flush()
    override fun release() = track.release()
}

/**
 * Android `AudioTrack` 正弦播放器。
 *
 * 首次点音高时才创建音轨和写线程；停止淡出完成后释放音轨，不在静置时持续写静音。
 * 音频写线程只复用预分配缓冲；换音时先淡出旧频率，再淡入新频率，避免爆音。
 */
class AudioTrackReferenceTonePlayer internal constructor(
    private val sampleRate: Int = 48_000,
    private val outputFactory: () -> ReferenceToneOutput = {
        AndroidReferenceToneOutput(buildTrack(sampleRate))
    },
    private val audioFocus: ReferenceToneAudioFocus = NoOpReferenceToneAudioFocus,
) : ReferenceTonePlayer {
    constructor(context: Context) : this(
        audioFocus = AndroidReferenceToneAudioFocus(context.applicationContext),
    )

    @Volatile
    private var requestedFrequencyHz = 0.0

    @Volatile
    private var harmonicG0 = MAX_GAIN

    @Volatile
    private var harmonicG1 = 0f

    @Volatile
    private var harmonicG2 = 0f

    @Volatile
    private var harmonicG3 = 0f

    @Volatile
    private var closed = false
    @Volatile
    private var focusHeld = false

    private val lifecycleLock = Any()
    private var thread: Thread? = null

    override fun setHarmonicProfile(gains: List<Float>) {
        if (gains.isEmpty()) {
            harmonicG0 = MAX_GAIN
            harmonicG1 = 0f
            harmonicG2 = 0f
            harmonicG3 = 0f
            return
        }
        harmonicG0 = gains.getOrNull(0)?.takeIf { it.isFinite() } ?: 0f
        harmonicG1 = gains.getOrNull(1)?.takeIf { it.isFinite() } ?: 0f
        harmonicG2 = gains.getOrNull(2)?.takeIf { it.isFinite() } ?: 0f
        harmonicG3 = gains.getOrNull(3)?.takeIf { it.isFinite() } ?: 0f
    }

    override fun play(frequencyHz: Double) {
        if (!frequencyHz.isFinite() || frequencyHz <= 0.0 || closed) return
        if (!focusHeld) {
            if (!audioFocus.request(::stop)) return
            focusHeld = true
        }
        ReferenceToneActivity.set(this, true)
        requestedFrequencyHz = frequencyHz
        ensureWorker()
    }

    override fun stop() {
        requestedFrequencyHz = 0.0
    }

    override fun close() {
        val activeThread = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            requestedFrequencyHz = 0.0
            thread
        }
        activeThread?.interrupt()
        runCatching { activeThread?.join(250) }
        abandonAudioFocus()
    }

    private fun writeLoop() {
        // 本机 JVM 单元测试没有 Android 线程优先级实现；真机上仍正常设置。
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val output = runCatching(outputFactory).getOrElse {
            requestedFrequencyHz = 0.0
            workerFinished()
            return
        }
        val buffer = FloatArray(BUFFER_SAMPLES)
        val fadeStep = 1f / (sampleRate * FADE_SECONDS).toFloat()
        var activeFrequency = 0.0
        var env = 0f
        var phase = 0.0
        try {
            output.play()
            while (!closed) {
                for (i in buffer.indices) {
                    val requested = requestedFrequencyHz
                    if (requested != activeFrequency) {
                        if (env > 0f) {
                            env = (env - fadeStep).coerceAtLeast(0f)
                        } else {
                            activeFrequency = requested
                            phase = 0.0
                        }
                    } else if (activeFrequency > 0.0) {
                        env = (env + fadeStep).coerceAtMost(1f)
                    } else {
                        env = 0f
                    }

                    buffer[i] = if (activeFrequency > 0.0 && env > 0f) {
                        val h0 = harmonicG0
                        val h1 = harmonicG1
                        val h2 = harmonicG2
                        val h3 = harmonicG3
                        var sample = sin(phase).toFloat() * h0
                        if (h1 > 0f) sample += sin(phase * 2.0).toFloat() * h1
                        if (h2 > 0f) sample += sin(phase * 3.0).toFloat() * h2
                        if (h3 > 0f) sample += sin(phase * 4.0).toFloat() * h3
                        phase += 2.0 * PI * activeFrequency / sampleRate
                        if (phase >= 2.0 * PI) phase -= 2.0 * PI
                        sample * env
                    } else {
                        0f
                    }
                }
                if (activeFrequency == 0.0 && env == 0f && requestedFrequencyHz == 0.0) {
                    break
                }
                if (output.write(buffer) < 0) {
                    requestedFrequencyHz = 0.0
                    break
                }
            }
        } finally {
            runCatching { output.pause() }
            runCatching { output.flush() }
            runCatching { output.release() }
            workerFinished()
        }
    }

    private fun ensureWorker() {
        synchronized(lifecycleLock) {
            if (closed || thread?.isAlive == true) return
            thread = Thread(::writeLoop, "Tunar-ReferenceTone").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun workerFinished() {
        ReferenceToneActivity.set(this, false)
        val restart = synchronized(lifecycleLock) {
            if (thread === Thread.currentThread()) thread = null
            !closed && requestedFrequencyHz > 0.0
        }
        if (restart) {
            ReferenceToneActivity.set(this, true)
            ensureWorker()
        } else {
            abandonAudioFocus()
        }
    }

    private fun abandonAudioFocus() {
        if (!focusHeld) return
        focusHeld = false
        audioFocus.abandon()
    }

    private companion object {
        fun buildTrack(sampleRate: Int): AudioTrack {
            val minBytes = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
            )
            val bufferBytes = maxOf(minBytes, BUFFER_SAMPLES * Float.SIZE_BYTES * 2)
            return AudioTrack.Builder()
                .setAudioAttributes(
                    referenceToneAudioAttributes(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
                .build()
        }

        const val BUFFER_SAMPLES = 512
        const val FADE_SECONDS = 0.020
        const val MAX_GAIN = 0.65f
    }
}

/** 仅标记本机输出，不把整段跟拍判为无效。 */
object MetronomeActivity {
    private val players=java.util.concurrent.ConcurrentHashMap<Any,()->Unit>()
    fun set(owner:Any,active:Boolean,stop:()->Unit={}){if(active)players[owner]=stop else players.remove(owner)}
    val isActive:Boolean get()=players.isNotEmpty()
    fun stopAll(){players.values.toList().forEach{it()}}
}

private class AndroidTransientAudioFocus(context: Context) : ReferenceToneAudioFocus {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var legacyListener: AudioManager.OnAudioFocusChangeListener? = null
    private var request: AudioFocusRequest? = null

    override fun request(onLoss: () -> Unit): Boolean {
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                onLoss()
            }
        }
        legacyListener = listener
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(referenceToneAudioAttributes())
                .setOnAudioFocusChangeListener(listener)
                .build()
            request = focusRequest
            manager.requestAudioFocus(focusRequest)
        } else {
            @Suppress("DEPRECATION")
            manager.requestAudioFocus(
                listener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            )
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    override fun abandon() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            request?.let(manager::abandonAudioFocusRequest)
        } else {
            @Suppress("DEPRECATION")
            legacyListener?.let(manager::abandonAudioFocus)
        }
        request = null
        legacyListener = null
    }
}

/**
 * 乐器音高按钮短音试听播放器（~1.25 秒自然拨弦衰减包络）。
 *
 * 含温和泛音以保证吉他 E2 / 古琴 C3 等低音在手机扬声器上同样清晰可辨；
 * 重复点击同一音高会无爆音重新起振，自然衰减结束后释放音轨和音频焦点。
 */
class AudioTrackInstrumentTonePlayer internal constructor(
    private val sampleRate: Int = 48_000,
    private val outputFactory: () -> ReferenceToneOutput = {
        AndroidReferenceToneOutput(buildPreviewTrack(sampleRate))
    },
    private val audioFocus: ReferenceToneAudioFocus = NoOpReferenceToneAudioFocus,
) : InstrumentTonePlayer {
    constructor(context: Context) : this(
        audioFocus = AndroidTransientAudioFocus(context.applicationContext),
    )

    private val stateLock = Any()
    private var closed = false
    private var focusHeld = false
    private var thread: Thread? = null
    private var pendingFrequencyHz: Double? = null
    private var triggerEpoch = 0L
    private var stopRequested = false

    override fun playNote(frequencyHz: Double) {
        if (!frequencyHz.isFinite() || frequencyHz <= 0.0) return
        val shouldStart = synchronized(stateLock) {
            if (closed) return
            if (!focusHeld) {
                if (!audioFocus.request(::stop)) return
                focusHeld = true
            }
            pendingFrequencyHz = frequencyHz
            triggerEpoch++
            stopRequested = false
            ReferenceToneActivity.set(this, true)
            thread?.isAlive != true
        }
        if (shouldStart) ensureWorker()
    }

    override fun stop() {
        synchronized(stateLock) {
            pendingFrequencyHz = null
            stopRequested = true
            if (thread?.isAlive != true) {
                ReferenceToneActivity.set(this, false)
                abandonAudioFocusLocked()
            }
        }
    }

    override fun close() {
        val activeThread = synchronized(stateLock) {
            if (closed) return
            closed = true
            pendingFrequencyHz = null
            stopRequested = true
            thread
        }
        activeThread?.interrupt()
        runCatching { activeThread?.join(250) }
        synchronized(stateLock) {
            abandonAudioFocusLocked()
        }
        ReferenceToneActivity.set(this, false)
    }

    private fun ensureWorker() {
        synchronized(stateLock) {
            if (closed || thread?.isAlive == true) return
            thread = Thread(::writeLoop, "Tunar-InstrumentPreview").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun writeLoop() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        val output = runCatching(outputFactory).getOrElse {
            workerFinished()
            return
        }
        val buffer = FloatArray(BUFFER_SAMPLES)
        val totalSamples = (sampleRate * DURATION_SECONDS).toInt()
        val attackSamples = (sampleRate * ATTACK_SECONDS).toInt().coerceAtLeast(1)
        val releaseSamples = (sampleRate * RELEASE_SECONDS).toInt().coerceAtLeast(1)
        val releaseStart = (totalSamples - releaseSamples).coerceAtLeast(attackSamples)
        val quickFadeStep = 1.0 / (sampleRate * QUICK_FADE_SECONDS).coerceAtLeast(1.0)
        val stopFadeStep = 1.0 / (sampleRate * STOP_FADE_SECONDS).coerceAtLeast(1.0)

        var activeFreq = 0.0
        var activeEpoch = 0L
        var phase = 0.0
        var sampleIndex = 0
        var fadeGain = 0.0
        var fadingForRetrigger = false
        var fadingForStop = false
        var nextFreq: Double? = null
        var nextEpoch = 0L

        try {
            output.play()
            while (true) {
                var isClosed = false
                synchronized(stateLock) {
                    isClosed = closed
                    if (stopRequested) {
                        nextFreq = null
                        if (activeFreq > 0.0 && fadeGain > 0.0) {
                            fadingForStop = true
                            fadingForRetrigger = false
                        } else {
                            activeFreq = 0.0
                            fadeGain = 0.0
                        }
                    } else {
                        val pending = pendingFrequencyHz
                        if (pending != null && triggerEpoch != activeEpoch) {
                            nextFreq = pending
                            nextEpoch = triggerEpoch
                            pendingFrequencyHz = null
                            fadingForStop = false
                            if (activeFreq > 0.0 && fadeGain > 0.0) {
                                fadingForRetrigger = true
                            } else {
                                activeFreq = pending
                                activeEpoch = nextEpoch
                                nextFreq = null
                                phase = 0.0
                                sampleIndex = 0
                                fadeGain = 1.0
                                fadingForRetrigger = false
                            }
                        }
                    }
                }
                if (isClosed) break

                val nyquistLimit = sampleRate * 0.45
                for (i in buffer.indices) {
                    if (fadingForRetrigger) {
                        fadeGain = (fadeGain - quickFadeStep).coerceAtLeast(0.0)
                        if (fadeGain <= 0.0) {
                            val nf = nextFreq
                            if (nf != null) {
                                activeFreq = nf
                                activeEpoch = nextEpoch
                                nextFreq = null
                                phase = 0.0
                                sampleIndex = 0
                                fadeGain = 1.0
                            } else {
                                activeFreq = 0.0
                            }
                            fadingForRetrigger = false
                        }
                    } else if (fadingForStop) {
                        fadeGain = (fadeGain - stopFadeStep).coerceAtLeast(0.0)
                        if (fadeGain <= 0.0) {
                            activeFreq = 0.0
                            fadingForStop = false
                        }
                    }

                    if (activeFreq > 0.0 && sampleIndex < totalSamples && fadeGain > 0.0) {
                        val t = sampleIndex.toDouble() / sampleRate
                        val attack = if (sampleIndex < attackSamples) {
                            0.5 * (1.0 - cos(PI * sampleIndex.toDouble() / attackSamples))
                        } else {
                            1.0
                        }
                        val tail = if (sampleIndex >= releaseStart) {
                            ((totalSamples - sampleIndex).toDouble() / releaseSamples).coerceIn(0.0, 1.0)
                        } else {
                            1.0
                        }
                        var wave = 0.0
                        var norm = 0.0
                        for (h in HARMONIC_WEIGHTS.indices) {
                            val mult = h + 1
                            val hf = activeFreq * mult
                            if (hf >= nyquistLimit) break
                            val w = HARMONIC_WEIGHTS[h]
                            val decay = exp(-t / (DECAY_TAU_SECONDS / mult))
                            wave += w * decay * sin(phase * mult)
                            norm += w
                        }
                        val sample = if (norm > 0.0) (wave / norm) * attack * tail * fadeGain * PEAK_GAIN else 0.0
                        buffer[i] = sample.toFloat()
                        phase += 2.0 * PI * activeFreq / sampleRate
                        if (phase >= 2.0 * PI) phase -= 2.0 * PI
                        sampleIndex++
                        if (sampleIndex >= totalSamples) {
                            activeFreq = 0.0
                            fadeGain = 0.0
                        }
                    } else {
                        buffer[i] = 0f
                    }
                }

                if (output.write(buffer) < 0) break

                val done = activeFreq == 0.0 && nextFreq == null && fadeGain <= 0.0
                if (done) {
                    var restarted = false
                    for (drain in 0 until DRAIN_BUFFERS) {
                        val interrupted = synchronized(stateLock) {
                            closed || (!stopRequested && pendingFrequencyHz != null && triggerEpoch != activeEpoch)
                        }
                        if (interrupted) {
                            restarted = true
                            break
                        }
                        buffer.fill(0f)
                        if (output.write(buffer) < 0) break
                    }
                    val hasNewTrigger = restarted || synchronized(stateLock) {
                        !closed && !stopRequested && pendingFrequencyHz != null && triggerEpoch != activeEpoch
                    }
                    if (!hasNewTrigger) break
                }
            }
        } finally {
            runCatching { output.pause() }
            runCatching { output.flush() }
            runCatching { output.release() }
            workerFinished()
        }
    }

    private fun workerFinished() {
        val restart = synchronized(stateLock) {
            if (thread === Thread.currentThread()) thread = null
            val hasPending = !closed && !stopRequested && pendingFrequencyHz != null
            if (!hasPending) {
                ReferenceToneActivity.set(this, false)
                abandonAudioFocusLocked()
            }
            hasPending
        }
        if (restart) ensureWorker()
    }

    private fun abandonAudioFocusLocked() {
        if (!focusHeld) return
        focusHeld = false
        audioFocus.abandon()
    }

    private companion object {
        fun buildPreviewTrack(sampleRate: Int): AudioTrack {
            val minBytes = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
            )
            val bufferBytes = maxOf(minBytes, BUFFER_SAMPLES * Float.SIZE_BYTES * 2)
            return AudioTrack.Builder()
                .setAudioAttributes(referenceToneAudioAttributes())
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(bufferBytes)
                .build()
        }

        const val BUFFER_SAMPLES = 512
        const val DRAIN_BUFFERS = 3
        const val DURATION_SECONDS = 1.25
        const val ATTACK_SECONDS = 0.010
        const val RELEASE_SECONDS = 0.050
        const val DECAY_TAU_SECONDS = 0.50
        const val QUICK_FADE_SECONDS = 0.006
        const val STOP_FADE_SECONDS = 0.015
        const val PEAK_GAIN = 0.72
        val HARMONIC_WEIGHTS = doubleArrayOf(1.0, 0.45, 0.20, 0.08)
    }
}
