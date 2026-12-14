package com.liuchong.tunar.ui.tuner

import com.liuchong.tunar.audio.ReferenceTonePlayer
import com.liuchong.tunar.audio.TunarEventStream
import com.liuchong.tunar.corebinding.ReferenceToneCoreApi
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
import uniffi.tunar_core.IntervalRatioSet
import uniffi.tunar_core.IntervalReference
import uniffi.tunar_core.KeyMode
import uniffi.tunar_core.ModeKind
import uniffi.tunar_core.ReferenceTimbre
import uniffi.tunar_core.ReferenceTone
import uniffi.tunar_core.ReferenceToneProfile
import uniffi.tunar_core.SolfegeSystem
import uniffi.tunar_core.TunarConfig

private class SpyForkPlayer : ReferenceTonePlayer {
    val played = mutableListOf<Double>()
    val profiles = mutableListOf<List<Float>>()
    var stopCount = 0

    override fun play(frequencyHz: Double) { played += frequencyHz }
    override fun setHarmonicProfile(harmonicGains: List<Float>) { profiles += harmonicGains }
    override fun stop() { stopCount++ }
    override fun close() = stop()
}

private class FakeForkStream : TunarEventStream {
    override val events: StateFlow<AnalysisFrame?> = MutableStateFlow(null)
    override val running: StateFlow<Boolean> = MutableStateFlow(false)
    override val config: StateFlow<TunarConfig> = MutableStateFlow(
        TunarConfig(
            sampleRate = 48_000.0,
            frameHopSamples = 1024u,
            a4Hz = 440.0,
            noiseGateDbfs = -54f,
            solfege = SolfegeSystem.FIXED_DO,
            key = KeyMode(0u, ModeKind.MAJOR),
            temperament = 12u,
        ),
    )

    override fun acquire() {}
    override fun release() {}
}

private class FakeReferenceCore : ReferenceToneCoreApi {
    override fun referenceToneProfile(
        frequencyHz: Double,
        sampleRate: Double,
        timbre: ReferenceTimbre,
        volume: Float,
    ): ReferenceToneProfile {
        val gains = when (timbre) {
            ReferenceTimbre.PURE_SINE -> listOf(0.72f * volume)
            ReferenceTimbre.WARM_HARMONIC -> listOf(
                0.42f * volume,
                0.18f * volume,
                0.08f * volume,
                0.04f * volume,
            )
        }
        return ReferenceToneProfile(frequencyHz, timbre, volume, gains)
    }

    override fun listIntervalReferences(
        rootHz: Double,
        a4Hz: Double,
        ratioSet: IntervalRatioSet,
    ): List<IntervalReference> = when (ratioSet) {
        IntervalRatioSet.JUST_INTONATION -> listOf(
            IntervalReference(
                id = "perfect_fifth",
                labelZh = "纯五度",
                labelEn = "Perfect 5th",
                ratioLabel = "3:2",
                numerator = 3u,
                denominator = 2u,
                frequencyHz = rootHz * 1.5,
                nearestNoteName = "E5",
                centsVs12tet = 1.955,
            ),
        )
        IntervalRatioSet.PYTHAGOREAN_PENTATONIC -> listOf(
            IntervalReference(
                id = "zhi",
                labelZh = "徵 (5)",
                labelEn = "Zhi (5)",
                ratioLabel = "3:2",
                numerator = 3u,
                denominator = 2u,
                frequencyHz = rootHz * 1.5,
                nearestNoteName = "E5",
                centsVs12tet = 1.955,
            ),
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReferenceToneProTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `音叉音量钳制双音色泛音下发与音程试听联动正常`() {
        val player = SpyForkPlayer()
        val vm = TuningForkViewModel(
            stream = FakeForkStream(),
            toneProvider = { cfg ->
                listOf(ReferenceTone(0, cfg.a4Hz, cfg.temperament, "A4", 0.0))
            },
            player = player,
            referenceCore = FakeReferenceCore(),
        )

        vm.toggle(vm.uiState.value.tones.first())
        assertEquals(1, player.profiles.last().size)
        assertEquals(440.0, player.played.last(), 1e-6)

        vm.setVolume(0.01f)
        assertEquals(0.10f, vm.uiState.value.volume, 1e-6f)
        vm.setTimbre(ReferenceTimbre.WARM_HARMONIC)
        assertEquals(4, player.profiles.last().size)
        assertTrue(player.profiles.last().sum() < 0.10f)

        vm.setIntervalRatioSet(IntervalRatioSet.PYTHAGOREAN_PENTATONIC)
        assertEquals("zhi", vm.uiState.value.intervals.first().id)

        vm.setIntervalRatioSet(IntervalRatioSet.JUST_INTONATION)
        val fifth = vm.uiState.value.intervals.first()
        vm.playInterval(fifth)
        assertEquals("perfect_fifth", vm.uiState.value.playingIntervalId)
        assertEquals(660.0, player.played.last(), 1e-6)
    }
}
