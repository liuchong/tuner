package com.liuchong.tunar.corebinding

import uniffi.tunar_core.*

import uniffi.tunar_core.AnalysisFrame
import uniffi.tunar_core.FingeringScope
import uniffi.tunar_core.Instrument
import uniffi.tunar_core.KeyMode
import uniffi.tunar_core.MetronomeConfig
import uniffi.tunar_core.ModeKind
import uniffi.tunar_core.ReferenceTone
import uniffi.tunar_core.SolfegeSystem
import uniffi.tunar_core.ToolTone
import uniffi.tunar_core.TunarConfig
import uniffi.tunar_core.TunarEngine
import uniffi.tunar_core.TunarEvent
import uniffi.tunar_core.Tuning
import uniffi.tunar_core.WindChart
import uniffi.tunar_core.WindVariant
import uniffi.tunar_core.listInstruments
import uniffi.tunar_core.listToolTones
import uniffi.tunar_core.listTunings
import uniffi.tunar_core.listWindVariants as uniffiListWindVariants
import uniffi.tunar_core.windFingeringChart as uniffiWindFingeringChart

/**
 * 调音引擎门面接口（便于 JVM 单测 mock；业务实现全在 Rust core）。
 */
interface PitchEngine : AutoCloseable {
    /** 输入一帧 PCM（长度 ≥ 2048），返回音高事件；无效输入返回 null。 */
    fun feed(pcm: List<Float>): TunarEvent?

    /** 完整分析帧：feed 事件 + 频谱 + 泛音 + 和弦（v4）。 */
    fun analyze(pcm: List<Float>): AnalysisFrame

    fun analyzeInput(pcm: List<Float>, context: InputFrameContext): AnalysisFrame = analyze(pcm).copy(samplePosition=context.samplePosition)
    fun setInputPolicy(policy: InputPolicy) = Unit
    fun inputStatus(): InputStatus = emptyInputStatus()
    fun presentationFrame(): AnalysisFrame? = null
    fun beginNoiseCalibration(outputActive: Boolean): Unit = error("此引擎不支持环境测量")
    fun confirmNoiseEnvironment(): Unit = error("没有待确认的环境测量")
    fun cancelNoiseCalibration() = Unit
    fun resetInputContext() = Unit

    /** 设置 A4 校准（415–466Hz）。 */
    fun setA4(hz: Double)

    /** 设置唱名体系与调式。 */
    fun setSolfege(system: SolfegeSystem, key: KeyMode)

    /** 设置噪声门限（dBFS）。 */
    fun setNoiseGate(dbfs: Float)

    /** 设置律制（12/19/24/31，v4）。 */
    fun setTemperament(divisions: Int)

    override fun close()
}

/** 引擎工厂（app 注入真实实现，测试注入 fake）。 */
fun interface PitchEngineFactory {
    fun create(config: TunarConfig): PitchEngine
}

/**
 * core 全局函数门面（乐器预设查询、cents/唱名换算）。
 * 业务逻辑全在 Rust core；接口化便于 JVM 单测 fake。
 */
interface TunarCoreApi {
    fun instruments(): List<Instrument>

    fun tunings(instrumentId: String): List<Tuning>

    fun windVariants(instrumentId: String): List<WindVariant>

    fun windFingeringChart(
        variantId: String,
        tongyinDegree: UByte,
        scope: FingeringScope,
    ): WindChart?

    /** 两频率间的音分差 1200·log2(freq/target)；无效输入返回 null。 */
    fun centsBetween(freqHz: Double, targetHz: Double): Double?

    /** 按当前 A4 校准换算 MIDI 音高频率（Hz）。 */
    fun midiToFreq(midi: Int, a4Hz: Double): Double
}

/** 商业化权益与 Pro 门控 core 接口（便于 JVM 单测注入纯 Kotlin 替身，避免触发 JNI）。 */
interface EntitlementCoreApi {
    fun evaluateEntitlement(
        lifetimeUnlocked: Boolean,
        trialExpiresAtEpochSecs: ULong?,
        nowEpochSecs: ULong,
    ): EntitlementState

    fun grantRewardedTrial(
        currentExpiresAtEpochSecs: ULong?,
        nowEpochSecs: ULong,
        durationSecs: ULong,
    ): ULong

    fun isFeatureUnlocked(state: EntitlementState, feature: ProFeature): Boolean
    fun isStringTuningPro(instrumentId: String, tuningId: String): Boolean
    fun isWindVariantPro(instrumentId: String, variantId: String): Boolean
    fun isMetronomeSoundPro(soundId: String): Boolean
    fun listProFeatures(): List<ProFeatureSpec>
}

/** 节拍器预设校验与 JSON 编解码接口。 */
interface MetronomePresetCoreApi {
    fun defaultPresets(): List<MetronomePreset>
    fun validatePreset(preset: MetronomePreset): MetronomePreset
    fun encodePresetsJson(presets: List<MetronomePreset>): String
    fun decodePresetsJson(json: String): List<MetronomePreset>
}

/** 参考音双音色配置与纯律/三分损益音程比例接口。 */
interface ReferenceToneCoreApi {
    fun referenceToneProfile(
        frequencyHz: Double,
        sampleRate: Double,
        timbre: ReferenceTimbre,
        volume: Float,
    ): ReferenceToneProfile

    fun listIntervalReferences(
        rootHz: Double,
        a4Hz: Double,
        ratioSet: IntervalRatioSet,
    ): List<IntervalReference>
}

/** UniFFI 绑定之上的对外门面。 */
object TunarCore : TunarCoreApi, EntitlementCoreApi, MetronomePresetCoreApi, ReferenceToneCoreApi {
    /** 真实引擎工厂。 */
    val engineFactory = PitchEngineFactory { config ->
        object : PitchEngine {
            private val inner = TunarEngine(config)

            override fun feed(pcm: List<Float>): TunarEvent? = inner.feed(pcm)
            override fun analyze(pcm: List<Float>) = inner.analyze(pcm)
            override fun analyzeInput(pcm:List<Float>,context:InputFrameContext)=inner.analyzeInput(pcm,context)
            override fun setInputPolicy(policy:InputPolicy)=inner.setInputPolicy(policy)
            override fun inputStatus()=inner.inputStatus()
            override fun presentationFrame()=inner.presentationFrame()
            override fun beginNoiseCalibration(outputActive:Boolean)=inner.beginNoiseCalibration(outputActive)
            override fun confirmNoiseEnvironment()=inner.confirmNoiseEnvironment()
            override fun cancelNoiseCalibration()=inner.cancelNoiseCalibration()
            override fun resetInputContext()=inner.resetInputContext()
            override fun setA4(hz: Double) = inner.setA4(hz)
            override fun setSolfege(system: SolfegeSystem, key: KeyMode) =
                inner.setSolfege(system, key)

            override fun setNoiseGate(dbfs: Float) = inner.setNoiseGate(dbfs)
            override fun setTemperament(divisions: Int) =
                inner.setTemperament(divisions.toUByte())

            override fun close() = inner.close()
        }
    }

    /** 默认调音器配置（C 大调、简谱、A4=440、-45dBFS、12-TET）。 */
    fun defaultConfig(sampleRate: Double = 44100.0): TunarConfig =
        TunarConfig(
            sampleRate = sampleRate,
            frameHopSamples = 1024u,
            a4Hz = 440.0,
            noiseGateDbfs = -45.0f,
            solfege = SolfegeSystem.NUMBERED,
            key = KeyMode(tonicPc = 0u, mode = ModeKind.MAJOR),
            temperament = 12u,
        )

    /** 根据当前 A4 与律制从 Rust core 获取 80–1500Hz 固定音高表。 */
    fun referenceTones(config: TunarConfig): List<ReferenceTone> {
        val engine = TunarEngine(config)
        return try {
            engine.listReferenceTones()
        } finally {
            engine.close()
        }
    }

    override fun instruments(): List<Instrument> = listInstruments()

    override fun tunings(instrumentId: String): List<Tuning> = listTunings(instrumentId)

    override fun windVariants(instrumentId: String): List<WindVariant> =
        uniffiListWindVariants(instrumentId)

    override fun windFingeringChart(
        variantId: String,
        tongyinDegree: UByte,
        scope: FingeringScope,
    ): WindChart? = uniffiWindFingeringChart(variantId, tongyinDegree, scope)

    override fun centsBetween(freqHz: Double, targetHz: Double): Double? =
        uniffi.tunar_core.centsBetween(freqHz, targetHz)

    override fun midiToFreq(midi: Int, a4Hz: Double): Double =
        uniffi.tunar_core.midiToFreq(midi, a4Hz)

    /** 小工具页的固定频率声学参考音，按展示顺序。 */
    fun toolTones(): List<ToolTone> = listToolTones()

    /** 创建节拍器引擎（见 MetronomeEngine.kt 门面）。 */
    fun createMetronome(config: MetronomeConfig): MetronomeEngine =
        uniffiMetronomeFactory.create(config)

    override fun evaluateEntitlement(
        lifetimeUnlocked: Boolean,
        trialExpiresAtEpochSecs: ULong?,
        nowEpochSecs: ULong,
    ): EntitlementState = uniffi.tunar_core.evaluateEntitlement(
        lifetimeUnlocked,
        trialExpiresAtEpochSecs,
        nowEpochSecs,
    )

    override fun grantRewardedTrial(
        currentExpiresAtEpochSecs: ULong?,
        nowEpochSecs: ULong,
        durationSecs: ULong,
    ): ULong = uniffi.tunar_core.grantRewardedTrial(
        currentExpiresAtEpochSecs,
        nowEpochSecs,
        durationSecs,
    )

    override fun isFeatureUnlocked(state: EntitlementState, feature: ProFeature): Boolean =
        uniffi.tunar_core.isFeatureUnlocked(state, feature)

    override fun isStringTuningPro(instrumentId: String, tuningId: String): Boolean =
        uniffi.tunar_core.isStringTuningPro(instrumentId, tuningId)

    override fun isWindVariantPro(instrumentId: String, variantId: String): Boolean =
        uniffi.tunar_core.isWindVariantPro(instrumentId, variantId)

    override fun isMetronomeSoundPro(soundId: String): Boolean =
        uniffi.tunar_core.isMetronomeSoundPro(soundId)

    override fun listProFeatures(): List<ProFeatureSpec> =
        uniffi.tunar_core.listProFeatures()

    override fun defaultPresets(): List<MetronomePreset> =
        uniffi.tunar_core.defaultMetronomePresets()

    override fun validatePreset(preset: MetronomePreset): MetronomePreset =
        uniffi.tunar_core.validateMetronomePreset(preset)

    override fun encodePresetsJson(presets: List<MetronomePreset>): String =
        uniffi.tunar_core.encodeMetronomePresetsJson(presets)

    override fun decodePresetsJson(json: String): List<MetronomePreset> =
        uniffi.tunar_core.decodeMetronomePresetsJson(json)

    override fun referenceToneProfile(
        frequencyHz: Double,
        sampleRate: Double,
        timbre: ReferenceTimbre,
        volume: Float,
    ): ReferenceToneProfile = uniffi.tunar_core.referenceToneProfile(
        frequencyHz,
        sampleRate,
        timbre,
        volume,
    )

    override fun listIntervalReferences(
        rootHz: Double,
        a4Hz: Double,
        ratioSet: IntervalRatioSet,
    ): List<IntervalReference> = uniffi.tunar_core.listIntervalReferences(
        rootHz,
        a4Hz,
        ratioSet,
    )
}

/** 纯数据初始状态；JVM替身不需要加载JNI。 */
fun emptyInputStatus()=InputStatus(false,-120f,null,CalibrationStatus(CalibrationState.IDLE,null,0.0,"尚未按环境测量"),false)
fun initialInputPolicy()=InputPolicy(GateMode.AUTO,InputProfile.GENERAL,-45f,3f,ResponseMode.BALANCED,HoldMode.UNTIL_NEXT)
