package com.liuchong.tunar.ui.tuner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liuchong.tunar.audio.ReferenceTonePlayer
import com.liuchong.tunar.audio.TunarEventStream
import com.liuchong.tunar.corebinding.ReferenceToneCoreApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uniffi.tunar_core.IntervalRatioSet
import uniffi.tunar_core.IntervalReference
import uniffi.tunar_core.ReferenceTimbre
import uniffi.tunar_core.ReferenceTone
import uniffi.tunar_core.TunarConfig

/** 音叉浮窗状态（含独立音量、双音色与纯律/三分损益音程参考）。 */
data class TuningForkUiState(
    val isOpen: Boolean = false,
    val tones: List<ReferenceTone> = emptyList(),
    /** 最近一次由用户选择的音级；停止后保留，便于快捷恢复。 */
    val selectedStep: Int? = null,
    val playingStep: Int? = null,
    val timbre: ReferenceTimbre = ReferenceTimbre.PURE_SINE,
    val volume: Float = 0.90f,
    val ratioSet: IntervalRatioSet = IntervalRatioSet.JUST_INTONATION,
    val intervalRootStep: Int? = null,
    val intervals: List<IntervalReference> = emptyList(),
    val playingIntervalId: String? = null,
)

/**
 * 音叉浮窗控制器。只控制浮窗和平台播放器，不 acquire/release 麦克风采集。
 */
class TuningForkViewModel(
    private val stream: TunarEventStream,
    private val toneProvider: (TunarConfig) -> List<ReferenceTone>,
    private val player: ReferenceTonePlayer,
    private val referenceCore: ReferenceToneCoreApi? = null,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        TuningForkUiState(tones = toneProvider(stream.config.value)),
    )
    val uiState: StateFlow<TuningForkUiState> = _uiState.asStateFlow()

    private var lastScaleKey: Pair<Double, UByte> =
        stream.config.value.a4Hz to stream.config.value.temperament

    init {
        viewModelScope.launch {
            stream.config.collect { config ->
                val scaleKey = config.a4Hz to config.temperament
                if (scaleKey == lastScaleKey) return@collect
                lastScaleKey = scaleKey
                val tones = toneProvider(config)
                if (_uiState.value.playingStep != null || _uiState.value.playingIntervalId != null) {
                    player.stop()
                }
                _uiState.update {
                    it.copy(
                        tones = tones,
                        selectedStep = null,
                        playingStep = null,
                        intervalRootStep = null,
                        intervals = emptyList(),
                        playingIntervalId = null,
                    )
                }
            }
        }
    }

    fun open() {
        _uiState.update { it.copy(isOpen = true) }
    }

    fun close() {
        _uiState.update { it.copy(isOpen = false) }
    }

    fun setTimbre(timbre: ReferenceTimbre) {
        _uiState.update { it.copy(timbre = timbre) }
        applyActiveProfile()
    }

    fun setVolume(volume: Float) {
        val clamped = if (volume.isFinite()) volume.coerceIn(0.10f, 1.0f) else 0.90f
        _uiState.update { it.copy(volume = clamped) }
        applyActiveProfile()
    }

    fun setIntervalRatioSet(ratioSet: IntervalRatioSet) {
        _uiState.update { it.copy(ratioSet = ratioSet) }
        refreshIntervals()
    }

    fun selectIntervalRoot(tone: ReferenceTone?) {
        _uiState.update { it.copy(intervalRootStep = tone?.stepFromA4, playingIntervalId = null) }
        refreshIntervals()
    }

    fun playInterval(interval: IntervalReference) {
        val state = _uiState.value
        if (state.playingIntervalId == interval.id) {
            player.stop()
            _uiState.update { it.copy(playingIntervalId = null) }
        } else {
            applyProfileFor(interval.frequencyHz)
            player.play(interval.frequencyHz)
            _uiState.update {
                it.copy(playingStep = null, playingIntervalId = interval.id)
            }
        }
    }

    fun toggle(tone: ReferenceTone) {
        if (_uiState.value.playingStep == tone.stepFromA4) {
            player.stop()
            _uiState.update { it.copy(selectedStep = tone.stepFromA4, playingStep = null) }
        } else {
            applyProfileFor(tone.frequencyHz)
            player.play(tone.frequencyHz)
            _uiState.update {
                it.copy(
                    selectedStep = tone.stepFromA4,
                    playingStep = tone.stepFromA4,
                    intervalRootStep = tone.stepFromA4,
                    playingIntervalId = null,
                )
            }
            refreshIntervals()
        }
    }

    /** 快捷停止或恢复最近一次选择的固定音高。 */
    fun toggleSelected() {
        val state = _uiState.value
        val selectedStep = state.selectedStep ?: return
        if (state.playingStep != null) {
            player.stop()
            _uiState.update { it.copy(playingStep = null) }
            return
        }
        val tone = state.tones.firstOrNull { it.stepFromA4 == selectedStep } ?: return
        applyProfileFor(tone.frequencyHz)
        player.play(tone.frequencyHz)
        _uiState.update { it.copy(playingStep = selectedStep, playingIntervalId = null) }
    }

    fun stopForBackground() {
        player.stop()
        _uiState.update { it.copy(playingStep = null, playingIntervalId = null) }
    }

    private fun refreshIntervals() {
        val core = referenceCore ?: return
        val state = _uiState.value
        val root = state.intervalRootStep
            ?.let { step -> state.tones.firstOrNull { it.stepFromA4 == step } }
            ?: state.tones.firstOrNull { it.stepFromA4 == 0 }
            ?: state.tones.firstOrNull()
        val list = root?.let {
            core.listIntervalReferences(
                rootHz = it.frequencyHz,
                a4Hz = stream.config.value.a4Hz,
                ratioSet = state.ratioSet,
            )
        }.orEmpty()
        _uiState.update { it.copy(intervalRootStep = root?.stepFromA4, intervals = list) }
    }

    private fun applyActiveProfile() {
        val state = _uiState.value
        val activeFreq = state.playingStep?.let { step ->
            state.tones.firstOrNull { it.stepFromA4 == step }?.frequencyHz
        } ?: state.playingIntervalId?.let { id ->
            state.intervals.firstOrNull { it.id == id }?.frequencyHz
        } ?: return
        applyProfileFor(activeFreq)
    }

    private fun applyProfileFor(frequencyHz: Double) {
        val core = referenceCore ?: return
        val state = _uiState.value
        val profile = core.referenceToneProfile(
            frequencyHz = frequencyHz,
            sampleRate = 48_000.0,
            timbre = state.timbre,
            volume = state.volume,
        )
        player.setHarmonicProfile(profile.harmonicGains)
    }

    override fun onCleared() {
        player.close()
    }
}
