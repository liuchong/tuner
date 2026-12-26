package com.liuchong.tunar.ui.tuner

import com.liuchong.tunar.audio.TunarEventStream
import com.liuchong.tunar.corebinding.TunarCore
import com.liuchong.tunar.corebinding.TunarCoreApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uniffi.tunar_core.AnalysisFrame
import uniffi.tunar_core.SignalState
import uniffi.tunar_core.TunarConfig
import uniffi.tunar_core.TunarEvent

/** 假事件流：手动注入分析帧，记录 acquire/release。 */
class FakeStream(config: TunarConfig = TunarCore.defaultConfig()) : TunarEventStream {
    private val eventsFlow = MutableStateFlow<AnalysisFrame?>(null)
    override val events: StateFlow<AnalysisFrame?> = eventsFlow
    override val running = MutableStateFlow(false)
    override val config = MutableStateFlow(config)
    var acquireCount = 0
        private set
    var releaseCount = 0
        private set

    override fun acquire() {
        acquireCount++
        running.value = true
    }

    override fun release() {
        releaseCount++
        running.value = false
    }

    fun emit(frame: AnalysisFrame?) {
        eventsFlow.value = frame
    }

    /** 便捷：注入只有音高事件的帧。 */
    fun emitEvent(
        ev: TunarEvent?,
        signalState: SignalState = if (ev == null) SignalState.QUIET else SignalState.TRACKING,
        displayStrength: Float = if (ev == null) 0f else 1f,
        isHeld: Boolean = false,
        measured: Double? = null,
    ) {
        emit(
            AnalysisFrame(
                tuner = ev,
                spectrumDb = FloatArray(64).toList(),
                wideSpectrumDb = FloatArray(128).toList(),
                wideSpectrumMaxHz = 20_000.0,
                waveformMin = FloatArray(256).toList(),
                waveformMax = FloatArray(256).toList(),
                samplePosition = 1_024uL,
                sampleRateHz = 48_000.0,
                partials = emptyList(),
                chord = null,
                signalState = signalState,
                inputLevelDbfs = if (ev == null) -120f else -24f,
                displayStrength = displayStrength,
                isHeld = isHeld,
                inputDiagnostics = null,
                measuredFreqHz = measured,
            ),
        )
    }
}

private fun a4Event() = TunarEvent(
    freqHz = 440.0,
    noteName = "A4",
    midi = 69,
    centsOff = -2.5,
    clarity = 0.95f,
    solfege = "6",
    temperament = 12u,
    temperamentStep = 0,
    temperamentCents = -2.5,
)

@OptIn(ExperimentalCoroutinesApi::class)
class TunerViewModelTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `读数按校准基准使用实测值并在断音后保持`() {
        val stream = FakeStream(TunarCore.defaultConfig().copy(a4Hz = 442.0))
        val core = object : TunarCoreApi by TunarCore {
            override fun midiToFreq(midi: Int, a4Hz: Double): Double {
                assertEquals(69, midi)
                return a4Hz
            }

            override fun centsBetween(freqHz: Double, targetHz: Double): Double {
                assertEquals(445.0, freqHz, 0.0)
                assertEquals(442.0, targetHz, 0.0)
                return 11.71
            }
        }
        val vm = TunerViewModel(stream, core = core)
        stream.emitEvent(a4Event(), measured = 445.0)
        val reading = (vm.uiState.value.signal as TunerSignal.Active).reading
        assertEquals(445.0, reading.freqHz, 0.0)
        assertEquals(11.71, reading.centsOff, 0.0)
        assertEquals(-2.5, reading.needleCents, 0.0)
        stream.emitEvent(a4Event(), signalState = SignalState.HOLDING, isHeld = true)
        assertEquals(reading, (vm.uiState.value.signal as TunerSignal.Active).reading)
    }

    @Test
    fun `授权后接入采集，事件映射为 Active 状态`() {
        val stream = FakeStream()
        val vm = TunerViewModel(stream = stream)

        assertEquals(0, stream.acquireCount)
        vm.startCapture()
        assertEquals(1, stream.acquireCount)

        stream.emitEvent(a4Event())
        val signal = vm.uiState.value.signal
        assertTrue(signal is TunerSignal.Active)
        val reading = (signal as TunerSignal.Active).reading
        assertEquals("A4", reading.noteName)
        assertEquals(440.0, reading.freqHz, 1e-9)
        assertEquals(-2.5, reading.centsOff, 1e-9)
        assertEquals(69, reading.midi)
        assertEquals("6", reading.solfege)
    }

    @Test
    fun `保持与清空完全服从 core 状态，不使用本地超时`() {
        val stream = FakeStream()
        val vm = TunerViewModel(stream = stream)

        vm.startCapture()
        stream.emitEvent(a4Event())
        assertTrue(vm.uiState.value.signal is TunerSignal.Active)

        stream.emitEvent(
            a4Event(),
            signalState = SignalState.HOLDING,
            displayStrength = 0.4f,
            isHeld = true,
        )
        assertTrue(vm.uiState.value.signal is TunerSignal.Active)
        assertEquals(0.4f, vm.uiState.value.displayStrength, 1e-6f)
        assertTrue(vm.uiState.value.isHeld)

        stream.emitEvent(null, signalState = SignalState.QUIET)
        assertEquals(TunerSignal.Listening, vm.uiState.value.signal)
        assertEquals(0f, vm.uiState.value.displayStrength, 1e-6f)
    }

    @Test
    fun `无效帧（null 事件）不改变状态`() {
        val stream = FakeStream()
        val vm = TunerViewModel(stream = stream)

        vm.startCapture()
        stream.emitEvent(null)
        assertEquals(TunerSignal.Listening, vm.uiState.value.signal)
    }

    @Test
    fun `分析帧映射频谱泛音和弦状态`() {
        val stream = FakeStream()
        val vm = TunerViewModel(stream = stream)
        vm.startCapture()
        val partial = uniffi.tunar_core.Partial(
            freqHz = 880.0,
            magnitudeDb = -12f,
            harmonicIndex = 2u,
            noteName = "",
            centsOff = 0.0,
        )
        val spectrum = FloatArray(64) { -40f }.toList()
        val wideSpectrum = FloatArray(128) { -55f }.toList()
        val waveformMin = FloatArray(256) { -0.25f }.toList()
        val waveformMax = FloatArray(256) { 0.5f }.toList()
        stream.emit(
            AnalysisFrame(
                tuner = a4Event(),
                spectrumDb = spectrum,
                wideSpectrumDb = wideSpectrum,
                wideSpectrumMaxHz = 20_000.0,
                waveformMin = waveformMin,
                waveformMax = waveformMax,
                samplePosition = 12_288uL,
                sampleRateHz = 48_000.0,
                partials = listOf(partial),
                chord = "Amaj",
                signalState = SignalState.TRACKING,
                inputLevelDbfs = -18f,
                displayStrength = 1f,
                isHeld = false,
            inputDiagnostics = null, measuredFreqHz = null
        ),
        )
        val s = vm.uiState.value
        assertTrue(s.signal is TunerSignal.Active)
        assertEquals(64, s.spectrumDb.size)
        assertEquals(-40f, s.spectrumDb[0], 1e-6f)
        assertEquals(1, s.partials.size)
        assertEquals(2, s.partials[0].harmonicIndex.toInt())
        assertEquals("Amaj", s.chord)
        assertEquals(-40f, s.displaySpectrumDb[0], 1e-6f)
        assertEquals(1, s.displayPartials.size)
        assertEquals("Amaj", s.displayChord)
        assertEquals(-18f, s.inputLevelDbfs, 1e-6f)
        assertEquals(128, s.wideSpectrumDb.size)
        assertEquals(-55f, s.wideSpectrumDb[0], 1e-6f)
        assertEquals(20_000.0, s.wideSpectrumMaxHz, 1e-9)
        assertEquals(-0.25f, s.waveformMin[0], 1e-6f)
        assertEquals(0.5f, s.waveformMax[0], 1e-6f)
        assertEquals(12_288uL, s.samplePosition)
        assertEquals(48_000.0, s.sampleRateHz, 1e-9)

        // Holding 帧继续更新专业页原始频谱，但主调音频谱锁存上一次确认帧。
        val holdingSpectrum = FloatArray(64) { -75f }.toList()
        stream.emit(
            AnalysisFrame(
                tuner = a4Event(),
                spectrumDb = holdingSpectrum,
                wideSpectrumDb = FloatArray(128) { -78f }.toList(),
                wideSpectrumMaxHz = 20_000.0,
                waveformMin = FloatArray(256).toList(),
                waveformMax = FloatArray(256).toList(),
                samplePosition = 13_312uL,
                sampleRateHz = 48_000.0,
                partials = emptyList(),
                chord = null,
                signalState = SignalState.HOLDING,
                inputLevelDbfs = -75f,
                displayStrength = 1f,
                isHeld = true,
            inputDiagnostics = null, measuredFreqHz = null
        ),
        )
        assertTrue(vm.uiState.value.signal is TunerSignal.Active)
        assertEquals(64, vm.uiState.value.spectrumDb.size)
        assertTrue(vm.uiState.value.partials.isEmpty())
        assertEquals(null, vm.uiState.value.chord)
        assertEquals(-75f, vm.uiState.value.spectrumDb[0], 1e-6f)
        assertEquals(-40f, vm.uiState.value.displaySpectrumDb[0], 1e-6f)
        assertEquals(1, vm.uiState.value.displayPartials.size)
        assertEquals("Amaj", vm.uiState.value.displayChord)
    }

    @Test
    fun `onCleared 释放采集`() {
        val stream = FakeStream()
        val vm = TunerViewModel(stream = stream)

        vm.startCapture()
        assertEquals(1, stream.acquireCount)
        // 重复 startCapture 不重复 acquire
        vm.startCapture()
        assertEquals(1, stream.acquireCount)

        vm.releaseCapture()
        assertEquals(1, stream.releaseCount)
    }
}

class TunerDialPresentationTest {

    @Test
    fun `快速连续更新始终只呈现当前一根指针`() {
        assertEquals(listOf(-32f), needleRenderCents(-32f))
        assertEquals(listOf(28f), needleRenderCents(28f))
        assertEquals(listOf(7f), needleRenderCents(7f))
        assertTrue(needleRenderCents(null).isEmpty())
    }

    @Test
    fun `指针目标限制在表盘范围内`() {
        assertEquals(listOf(-50f), needleRenderCents(-80f))
        assertEquals(listOf(50f), needleRenderCents(80f))
    }
}
