package com.liuchong.tunar.ui.metronome

import androidx.lifecycle.SavedStateHandle
import com.liuchong.tunar.audio.MetronomePlayer
import com.liuchong.tunar.audio.TickEvent
import com.liuchong.tunar.corebinding.MetronomeEngine
import com.liuchong.tunar.corebinding.MetronomeEngineFactory
import com.liuchong.tunar.corebinding.MetronomePresetCoreApi
import com.liuchong.tunar.corebinding.TickSoundKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uniffi.tunar_core.MetronomeConfig
import uniffi.tunar_core.MetronomePreset
import uniffi.tunar_core.MetronomePresetException
import uniffi.tunar_core.RenderFrame
import uniffi.tunar_core.TickAccent

private class PresetFakeEngine : MetronomeEngine {
    var recordedBpm = 120.0
    var beats = 4
    var unit = 4
    var recordedAccents: List<TickAccent> = emptyList()

    override fun render(frames: Int): RenderFrame = RenderFrame(emptyList(), emptyList())
    override fun setBpm(bpm: Double) { recordedBpm = bpm }
    override fun setTimeSignature(beats: Int, unit: Int) {
        this.beats = beats
        this.unit = unit
    }
    override fun setAccents(accents: List<TickAccent>) { this.recordedAccents = accents }
    override fun setClickSamples(accent: List<Float>, normal: List<Float>) {}
    override fun tap(timestampSamples: Long): Double = 120.0
    override fun start(atSample: Long) {}
    override fun stop() {}
    override fun isRunning(): Boolean = false
    override fun close() {}
}

private class PresetFakePlayer : MetronomePlayer {
    override val ticks: StateFlow<TickEvent?> = MutableStateFlow(null)
    override fun startLoop(engine: MetronomeEngine) {}
    override fun stopLoop() {}
}

private class InMemoryPresetPersistence : MetronomePresetPersistence {
    var rawJson: String? = null
    override fun loadJson(): String? = rawJson
    override fun saveJson(json: String) { rawJson = json }
}

private class FakeMetronomePresetCore : MetronomePresetCoreApi {
    private fun seed() = listOf(
        MetronomePreset(
            id = "basic_4_4",
            name = "标准 4/4",
            bpm = 120.0,
            beatsPerBar = 4u,
            beatUnit = 4u,
            accents = defaultAccents(4),
            accentSoundId = "bell",
            normalSoundId = "click",
        ),
    )

    override fun defaultPresets(): List<MetronomePreset> = seed()

    override fun validatePreset(preset: MetronomePreset): MetronomePreset {
        val trimmed = preset.name.trim()
        if (trimmed.isEmpty()) throw MetronomePresetException.EmptyName()
        if (preset.bpm !in 30.0..250.0) throw MetronomePresetException.InvalidBpm()
        return preset.copy(name = trimmed)
    }

    override fun encodePresetsJson(presets: List<MetronomePreset>): String =
        presets.joinToString(";") { "${it.id}|${it.name}|${it.bpm}|${it.beatsPerBar}|${it.beatUnit}" }

    override fun decodePresetsJson(json: String): List<MetronomePreset> {
        if (json.isBlank()) throw MetronomePresetException.InvalidJson()
        return json.split(";").filter { it.isNotBlank() }.map { row ->
            val parts = row.split("|")
            if (parts.size != 5) throw MetronomePresetException.InvalidJson()
            MetronomePreset(
                id = parts[0],
                name = parts[1],
                bpm = parts[2].toDouble(),
                beatsPerBar = parts[3].toUByte(),
                beatUnit = parts[4].toUByte(),
                accents = defaultAccents(parts[3].toInt()),
                accentSoundId = "bell",
                normalSoundId = "click",
            )
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MetronomePresetViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun makeVm(
        persistence: InMemoryPresetPersistence = InMemoryPresetPersistence(),
        engine: PresetFakeEngine = PresetFakeEngine(),
    ) = MetronomeViewModel(
        engineFactory = MetronomeEngineFactory { engine },
        player = PresetFakePlayer(),
        sounds = mapOf(
            TickSoundKind.BELL to listOf(0.2f),
            TickSoundKind.CLICK to listOf(0.1f),
        ),
        savedState = SavedStateHandle(),
        presetCore = FakeMetronomePresetCore(),
        presetPersistence = persistence,
    )

    @Test
    fun `保存应用重命名删除节拍预设并持久恢复`() {
        val persistence = InMemoryPresetPersistence()
        val engine = PresetFakeEngine()
        val vm = makeVm(persistence, engine)

        assertEquals(1, vm.uiState.value.presets.size)
        vm.setBpm(108.0)
        vm.setTimeSignature(3, 4)

        assertTrue(vm.saveCurrentAsPreset(" 圆舞曲慢练 ", id = "waltz_1"))
        assertEquals(2, vm.uiState.value.presets.size)
        assertEquals("圆舞曲慢练", vm.uiState.value.presets.last().name)
        assertNotNull(persistence.rawJson)

        assertFalse(vm.saveCurrentAsPreset("   "))
        assertNotNull(vm.uiState.value.presetError)

        assertTrue(vm.renamePreset("waltz_1", "新圆舞曲"))
        assertEquals("新圆舞曲", vm.uiState.value.presets.last().name)

        // 重建 ViewModel 应从持久化恢复预设
        val reloaded = makeVm(persistence)
        assertEquals(2, reloaded.uiState.value.presets.size)
        reloaded.applyPreset(reloaded.uiState.value.presets.last())
        assertEquals(108.0, reloaded.uiState.value.bpm, 1e-6)
        assertEquals(3, reloaded.uiState.value.beatsPerBar)
        assertEquals("waltz_1", reloaded.uiState.value.activePresetId)

        reloaded.deletePreset("waltz_1")
        assertEquals(1, reloaded.uiState.value.presets.size)
        assertNull(reloaded.uiState.value.activePresetId)
    }
}
