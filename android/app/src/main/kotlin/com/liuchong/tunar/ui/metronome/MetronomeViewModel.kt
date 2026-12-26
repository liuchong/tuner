package com.liuchong.tunar.ui.metronome

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liuchong.tunar.audio.MetronomeActivity
import com.liuchong.tunar.audio.MetronomePlayer
import com.liuchong.tunar.audio.TickEvent
import com.liuchong.tunar.corebinding.MetronomeEngine
import com.liuchong.tunar.corebinding.MetronomeEngineFactory
import com.liuchong.tunar.corebinding.MetronomePresetCoreApi
import com.liuchong.tunar.corebinding.TickSoundKind
import com.liuchong.tunar.corebinding.TickSounds
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.tunar_core.MetronomeConfig
import uniffi.tunar_core.MetronomePreset
import uniffi.tunar_core.MetronomePresetException
import uniffi.tunar_core.TickAccent

/** 节拍器预设本地持久化抽象。 */
interface MetronomePresetPersistence {
    fun loadJson(): String?
    fun saveJson(json: String)
}

class SharedPreferencesMetronomePresetPersistence(
    context: Context,
) : MetronomePresetPersistence {
    private val prefs = context.applicationContext.getSharedPreferences("metronome_presets", Context.MODE_PRIVATE)
    override fun loadJson(): String? = prefs.getString("presets_json", null)
    override fun saveJson(json: String) {
        prefs.edit().putString("presets_json", json).apply()
    }
}

/** 节拍器面板 UI 状态。 */
data class MetronomeUiState(
    val bpm: Double = 120.0,
    val beatsPerBar: Int = 4,
    val beatUnit: Int = 4,
    val accents: List<TickAccent> = defaultAccents(4),
    val accentSound: TickSoundKind = TickSoundKind.BELL,
    val normalSound: TickSoundKind = TickSoundKind.CLICK,
    val playing: Boolean = false,
    /** 当前闪拍（-1 = 无）；flashSeq 用于触发一次性动画。 */
    val currentBeat: Int = -1,
    val flashSeq: Long = 0L,
    val swing: BeatSwing? = null,
    val presets: List<MetronomePreset> = emptyList(),
    val activePresetId: String? = null,
    val presetError: String? = null,
)

/** 默认重音型：首拍重拍，其余弱拍。 */
fun defaultAccents(beats: Int): List<TickAccent> =
    List(beats) { if (it == 0) TickAccent.ACCENT else TickAccent.NORMAL }

/** 常用拍号集（spec-ui §3：1/4–12/8）。 */
val COMMON_TIME_SIGNATURES: List<Pair<Int, Int>> = listOf(
    1 to 4, 2 to 4, 3 to 4, 4 to 4, 5 to 4, 6 to 4,
    3 to 8, 6 to 8, 9 to 8, 12 to 8,
)

/**
 * 节拍器面板 ViewModel。节奏调度全在 Rust core 引擎；
 * 本类只做参数映射、选择状态、自定义预设管理与闪拍事件转发。
 */
class MetronomeViewModel(
    private val engineFactory: MetronomeEngineFactory,
    private val player: MetronomePlayer,
    private val sounds: Map<TickSoundKind, List<Float>>,
    private val savedState: SavedStateHandle,
    private val clock: () -> Long = { android.os.SystemClock.uptimeMillis() },
    private val presetCore: MetronomePresetCoreApi? = null,
    private val presetPersistence: MetronomePresetPersistence? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(restoreState())
    val uiState: StateFlow<MetronomeUiState> = _uiState.asStateFlow()

    private var engine: MetronomeEngine? = null
    private var playEpoch = 0L

    init {
        // 引擎常驻（tap tempo 在未播放时也要工作）
        engine = engineFactory.create(currentConfig()).also { e ->
            applySounds(e, _uiState.value.accentSound, _uiState.value.normalSound)
        }
        loadPresets()
        // 闪拍事件：按独立协程延时到呈现时刻，不阻塞后续拍点且停止后不误闪
        viewModelScope.launch {
            player.ticks.collect { ev: TickEvent? ->
                if (ev != null) {
                    val epoch = playEpoch
                    val tempo = _uiState.value
                    viewModelScope.launch {
                        val wait = ev.atMs - clock()
                        if (wait > 0) delay(wait)
                        if (!_uiState.value.playing || playEpoch != epoch) return@launch
                        _uiState.update {
                            val swing = BeatSwing(ev.atMs, 240_000.0 / tempo.bpm / tempo.beatUnit,
                                -(it.swing?.direction ?: -1))
                            it.copy(currentBeat = ev.beatIndex, flashSeq = it.flashSeq + 1, swing = swing)
                        }
                    }
                }
            }
        }
    }

    private fun restoreState(): MetronomeUiState {
        val beats = savedState.get<Int>(KEY_BEATS) ?: 4
        val accents = savedState.get<Array<String>>(KEY_ACCENTS)
            ?.map { TickAccent.valueOf(it) }
            ?.takeIf { it.size == beats }
            ?: defaultAccents(beats)
        return MetronomeUiState(
            bpm = (savedState.get<Double>(KEY_BPM) ?: 120.0).coerceIn(BPM_MIN, BPM_MAX),
            beatsPerBar = beats,
            beatUnit = savedState.get<Int>(KEY_UNIT) ?: 4,
            accents = accents,
            accentSound = restoreSound(KEY_ACCENT_SOUND, TickSoundKind.BELL),
            normalSound = restoreSound(KEY_NORMAL_SOUND, TickSoundKind.CLICK),
        )
    }

    private fun restoreSound(key: String, fallback: TickSoundKind): TickSoundKind {
        val savedName = savedState.get<String>(key) ?: return fallback
        return TickSoundKind.entries.firstOrNull { it.name == savedName } ?: fallback
    }

    private fun loadPresets() {
        val core = presetCore ?: return
        val raw = presetPersistence?.loadJson()
        val loaded = if (!raw.isNullOrBlank()) {
            runCatching { core.decodePresetsJson(raw) }.getOrElse { core.defaultPresets() }
        } else {
            core.defaultPresets()
        }
        _uiState.update { it.copy(presets = loaded) }
    }

    fun clearPresetError() {
        _uiState.update { it.copy(presetError = null) }
    }

    fun applyPreset(preset: MetronomePreset) {
        val s = preset
        val accents = if (s.accents.size == s.beatsPerBar.toInt()) {
            s.accents
        } else {
            defaultAccents(s.beatsPerBar.toInt())
        }
        val accentSound = soundFromId(s.accentSoundId, TickSoundKind.BELL)
        val normalSound = soundFromId(s.normalSoundId, TickSoundKind.CLICK)
        val clampedBpm = s.bpm.coerceIn(BPM_MIN, BPM_MAX)
        val beats = s.beatsPerBar.toInt()
        val unit = s.beatUnit.toInt()

        savedState[KEY_BPM] = clampedBpm
        savedState[KEY_BEATS] = beats
        savedState[KEY_UNIT] = unit
        savedState[KEY_ACCENTS] = accents.map { it.name }.toTypedArray()
        savedState[KEY_ACCENT_SOUND] = accentSound.name
        savedState[KEY_NORMAL_SOUND] = normalSound.name

        _uiState.update {
            it.copy(
                bpm = clampedBpm,
                beatsPerBar = beats,
                beatUnit = unit,
                accents = accents,
                accentSound = accentSound,
                normalSound = normalSound,
                activePresetId = s.id,
                presetError = null,
            )
        }
        engine?.setBpm(clampedBpm)
        engine?.setTimeSignature(beats, unit)
        engine?.setAccents(accents)
        engine?.let { applySounds(it, accentSound, normalSound) }
    }

    fun saveCurrentAsPreset(name: String, id: String = UUID.randomUUID().toString()): Boolean {
        val core = presetCore ?: return false
        val s = _uiState.value
        return try {
            val candidate = core.validatePreset(
                MetronomePreset(
                    id = id,
                    name = name,
                    bpm = s.bpm,
                    beatsPerBar = s.beatsPerBar.toUByte(),
                    beatUnit = s.beatUnit.toUByte(),
                    accents = s.accents,
                    accentSoundId = s.accentSound.name.lowercase(),
                    normalSoundId = s.normalSound.name.lowercase(),
                ),
            )
            val updated = s.presets + candidate
            val json = core.encodePresetsJson(updated)
            presetPersistence?.saveJson(json)
            _uiState.update {
                it.copy(presets = updated, activePresetId = candidate.id, presetError = null)
            }
            true
        } catch (e: MetronomePresetException) {
            _uiState.update { it.copy(presetError = e.message ?: "无法保存预设") }
            false
        }
    }

    fun renamePreset(id: String, newName: String): Boolean {
        val core = presetCore ?: return false
        val s = _uiState.value
        val idx = s.presets.indexOfFirst { it.id == id }
        if (idx < 0) return false
        return try {
            val validated = core.validatePreset(s.presets[idx].copy(name = newName))
            val updated = s.presets.toMutableList().apply { set(idx, validated) }
            val json = core.encodePresetsJson(updated)
            presetPersistence?.saveJson(json)
            _uiState.update { it.copy(presets = updated, presetError = null) }
            true
        } catch (e: MetronomePresetException) {
            _uiState.update { it.copy(presetError = e.message ?: "无法重命名预设") }
            false
        }
    }

    fun deletePreset(id: String) {
        val core = presetCore ?: return
        val s = _uiState.value
        val updated = s.presets.filterNot { it.id == id }
        runCatching { core.encodePresetsJson(updated) }.onSuccess { json ->
            presetPersistence?.saveJson(json)
            _uiState.update {
                it.copy(
                    presets = updated,
                    activePresetId = if (it.activePresetId == id) null else it.activePresetId,
                    presetError = null,
                )
            }
        }
    }

    private fun soundFromId(raw: String, fallback: TickSoundKind): TickSoundKind {
        val normalized = raw.trim().lowercase().replace("_", "").replace("-", "")
        return TickSoundKind.entries.firstOrNull {
            it.name.lowercase().replace("_", "") == normalized
        } ?: fallback
    }

    private fun currentConfig() = _uiState.value.let {
        MetronomeConfig(
            sampleRate = TickSounds.SAMPLE_RATE,
            bpm = it.bpm,
            beatsPerBar = it.beatsPerBar.toUByte(),
            beatUnit = it.beatUnit.toUByte(),
            accents = it.accents,
        )
    }

    /** 设置 BPM（钳制 30–250），引擎即时生效。 */
    fun setBpm(bpm: Double) {
        val clamped = bpm.coerceIn(BPM_MIN, BPM_MAX)
        savedState[KEY_BPM] = clamped
        _uiState.update { it.copy(bpm = clamped) }
        engine?.setBpm(clamped)
    }

    /** 步进调整。 */
    fun adjustBpm(delta: Int) = setBpm(_uiState.value.bpm + delta)

    /** tap tempo（≥2 次生效；core 取最近 ≤4 间隔中位数）。 */
    fun tap() {
        val tsSamples = (clock() * TickSounds.SAMPLE_RATE / 1000.0).toLong()
        engine?.let { e -> setBpm(e.tap(tsSamples)) }
    }

    /** 设置拍号；重音型重置为默认（首拍重拍）。 */
    fun setTimeSignature(beats: Int, unit: Int) {
        val accents = defaultAccents(beats)
        savedState[KEY_BEATS] = beats
        savedState[KEY_UNIT] = unit
        savedState[KEY_ACCENTS] = accents.map { it.name }.toTypedArray()
        _uiState.update { it.copy(beatsPerBar = beats, beatUnit = unit, accents = accents) }
        engine?.setTimeSignature(beats, unit)
        engine?.setAccents(accents)
    }

    /** 点击某拍圆点：重拍 → 普通 → 静音 循环。 */
    fun cycleAccent(index: Int) {
        val current = _uiState.value.accents
        if (index !in current.indices) return
        val next = current.mapIndexed { i, a ->
            if (i == index) {
                when (a) {
                    TickAccent.ACCENT -> TickAccent.NORMAL
                    TickAccent.NORMAL -> TickAccent.MUTED
                    TickAccent.MUTED -> TickAccent.ACCENT
                }
            } else {
                a
            }
        }
        savedState[KEY_ACCENTS] = next.map { it.name }.toTypedArray()
        _uiState.update { it.copy(accents = next) }
        engine?.setAccents(next)
    }

    /** 重拍音色。 */
    fun setAccentSound(kind: TickSoundKind) {
        savedState[KEY_ACCENT_SOUND] = kind.name
        _uiState.update { it.copy(accentSound = kind) }
        engine?.let { e -> applySounds(e, kind, _uiState.value.normalSound) }
    }

    /** 弱拍音色。 */
    fun setNormalSound(kind: TickSoundKind) {
        savedState[KEY_NORMAL_SOUND] = kind.name
        _uiState.update { it.copy(normalSound = kind) }
        engine?.let { e -> applySounds(e, _uiState.value.accentSound, kind) }
    }

    private fun applySounds(e: MetronomeEngine, accent: TickSoundKind, normal: TickSoundKind) {
        val a = sounds[accent] ?: TickSounds.synthesize(accent)
        val n = sounds[normal] ?: TickSounds.synthesize(normal)
        e.setClickSamples(a, n)
    }

    /** 播放/停止切换。返回 true 表示开始播放（供 UI 启动保活 Service）。 */
    fun togglePlay(): Boolean = if (_uiState.value.playing) {
        pause()
        false
    } else {
        play()
        true
    }

    fun play() {
        if (_uiState.value.playing) return
        playEpoch++
        MetronomeActivity.set(this, true) { viewModelScope.launch { pause() } }
        engine?.start(0)
        _uiState.update { it.copy(playing = true, currentBeat = -1, swing = null) }
        engine?.let { player.startLoop(it) }
    }

    fun pause() {
        MetronomeActivity.set(this, false) {}
        if (!_uiState.value.playing) return
        playEpoch++
        player.stopLoop()
        engine?.stop()
        _uiState.update { it.copy(playing = false, currentBeat = -1, swing = null) }
    }

    override fun onCleared() {
        MetronomeActivity.set(this, false) {}
        player.stopLoop()
        engine?.close()
        engine = null
    }

    companion object {
        const val BPM_MIN = 30.0
        const val BPM_MAX = 250.0
        private const val KEY_BPM = "bpm"
        private const val KEY_BEATS = "beats"
        private const val KEY_UNIT = "unit"
        private const val KEY_ACCENTS = "accents"
        private const val KEY_ACCENT_SOUND = "accentSound"
        private const val KEY_NORMAL_SOUND = "normalSound"
    }
}
