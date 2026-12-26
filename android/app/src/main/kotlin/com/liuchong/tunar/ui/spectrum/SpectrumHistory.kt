package com.liuchong.tunar.ui.spectrum

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.tunar_core.Partial

/**
 * 专业频谱的固定容量展示历史。
 *
 * 这是平台展示状态，不参与音高判断。实时历史按音频时间分行，
 * 最新行绘制在瀑布图顶部。显示列由真实频谱桶插值得到，只用于细化色块。
 */
data class SpectrumHistoryState(
    val currentSpectrum: FloatArray = FloatArray(0),
    val peakSpectrum: FloatArray = FloatArray(0),
    val currentWideSpectrum: FloatArray = FloatArray(0),
    val peakWideSpectrum: FloatArray = FloatArray(0),
    val waveformMin: FloatArray = FloatArray(0),
    val waveformMax: FloatArray = FloatArray(0),
    val pitchTrace: List<PitchTracePoint> = emptyList(),
    val waterfall: FloatArray = FloatArray(0),
    val waterfallBinCount: Int = 0,
    val maxRows: Int = 0,
    val nextRow: Int = 0,
    val rowCount: Int = 0,
    val isPaused: Boolean = false,
)

data class PitchTracePoint(
    val timeSeconds: Double,
    val midi: Float,
    val segment: Int,
)

class SpectrumHistory(
    private val binCount: Int = 64,
    private val wideBinCount: Int = 128,
    private val waveformColumns: Int = 256,
    private val waterfallBinCount: Int = 96,
    private val maxRows: Int = 256,
    private val frameStride: Int = 2,
) : ViewModel() {
    private val waterfall = FloatArray(waterfallBinCount * maxRows)
    private val live = FloatArray(binCount) { DB_FLOOR }
    private val peak = FloatArray(binCount) { DB_FLOOR }
    private val wideLive = FloatArray(wideBinCount) { DB_FLOOR }
    private val widePeak = FloatArray(wideBinCount) { DB_FLOOR }
    private val waveformLow = FloatArray(waveformColumns)
    private val waveformHigh = FloatArray(waveformColumns)
    private val trace = ArrayDeque<PitchTracePoint>()
    private var nextRow = 0
    private var rowCount = 0
    private var frameCount = 0
    private var previousRate = 0.0
    private var lastRowTime: Long? = null
    private var traceSegment = 0
    private var needsTraceBreak = false
    private var lastSamplePosition: ULong? = null

    private val _state = MutableStateFlow(SpectrumHistoryState())
    val state: StateFlow<SpectrumHistoryState> = _state.asStateFlow()

    var isPaused: Boolean = false
        set(value) {
            if (field && !value) needsTraceBreak = true
            field = value
            publish()
        }

    fun accept(spectrumDb: List<Float>) {
        if (isPaused || spectrumDb.size != binCount) return
        acceptSpectrum(spectrumDb)
        advanceWaterfall()
        publish(waterfallChanged = frameCount % frameStride == 0)
    }

    fun acceptAnalysis(
        spectrumDb: List<Float>,
        wideSpectrumDb: List<Float>,
        waveformMin: List<Float>,
        waveformMax: List<Float>,
        samplePosition: ULong,
        sampleRateHz: Double,
        trackingMidi: Float?,
    ) {
        if (
            isPaused ||
            spectrumDb.size != binCount ||
            wideSpectrumDb.size != wideBinCount ||
            waveformMin.size != waveformColumns ||
            waveformMax.size != waveformColumns
        ) {
            return
        }
        acceptSpectrum(spectrumDb)
        for (index in 0 until wideBinCount) {
            val value = wideSpectrumDb[index].coerceIn(DB_FLOOR, 0f)
            wideLive[index] = value
            widePeak[index] = maxOf(value, widePeak[index])
        }
        for (index in 0 until waveformColumns) {
            waveformLow[index] = waveformMin[index].takeIf(Float::isFinite) ?: 0f
            waveformHigh[index] = waveformMax[index].takeIf(Float::isFinite) ?: 0f
        }
        if (!sampleRateHz.isFinite() || sampleRateHz <= 0) return
        if (sampleRateHz != previousRate || samplePosition < (lastSamplePosition ?: 0uL)) {
            previousRate = sampleRateHz
            trace.clear()
            lastSamplePosition = null
            lastRowTime = null
            rowCount = 0
            nextRow = 0
            waterfall.fill(DB_FLOOR)
        }
        val bucket = (samplePosition.toDouble() / sampleRateHz * maxRows / TRACE_SECONDS).toLong()
        val elapsed = lastRowTime?.let { (bucket - it).coerceIn(0, maxRows.toLong()).toInt() } ?: 1
        if (elapsed > 1) needsTraceBreak = true
        acceptPitch(samplePosition, sampleRateHz, trackingMidi)
        if (elapsed > 0) {
            // 跳帧处不复制前一个频谱，长时间离开后最多推进一圈。
            repeat(elapsed - 1) { appendRow(empty = true) }
            appendRow()
            lastRowTime = bucket
        }
        publish(waterfallChanged = elapsed > 0)
    }

    private fun acceptSpectrum(spectrumDb: List<Float>) {
        for (index in 0 until binCount) {
            val value = spectrumDb[index].coerceIn(DB_FLOOR, 0f)
            live[index] = value
            peak[index] = maxOf(value, peak[index])
        }
    }

    private fun advanceWaterfall() {
        frameCount++
        if (frameCount % frameStride == 0) appendRow()
    }

    private fun appendRow(empty: Boolean = false) {
        val offset = nextRow * waterfallBinCount
        if (empty) waterfall.fill(DB_FLOOR, offset, offset + waterfallBinCount)
        else writeInterpolatedRow(offset)
        nextRow = (nextRow + 1) % maxRows
        rowCount = minOf(rowCount + 1, maxRows)
    }

    private fun acceptPitch(samplePosition: ULong, sampleRateHz: Double, trackingMidi: Float?) {
        val validRate = sampleRateHz.takeIf { it.isFinite() && it > 0.0 } ?: return
        lastSamplePosition = samplePosition
        if (trackingMidi == null || !trackingMidi.isFinite()) {
            needsTraceBreak = true
            return
        }
        if (needsTraceBreak) {
            traceSegment++
            needsTraceBreak = false
        }
        val timeSeconds = samplePosition.toDouble() / validRate
        trace.addLast(PitchTracePoint(timeSeconds, trackingMidi, traceSegment))
        val cutoff = timeSeconds - TRACE_SECONDS
        while (trace.firstOrNull()?.timeSeconds?.let { it < cutoff } == true) {
            trace.removeFirst()
        }
    }

    fun currentSpectrum(): List<Float> = live.toList()

    fun peakSpectrum(): List<Float> = peak.toList()

    /** 只清空峰值保持；实时频谱、瀑布图和暂停状态均保留。 */
    fun resetPeakHold() {
        peak.fill(DB_FLOOR)
        widePeak.fill(DB_FLOOR)
        publish()
    }

    fun rowsNewestFirst(): List<List<Float>> = List(rowCount) { age ->
        val row = (nextRow - 1 - age + maxRows) % maxRows
        val offset = row * waterfallBinCount
        waterfall.copyOfRange(offset, offset + waterfallBinCount).toList()
    }

    private fun writeInterpolatedRow(destinationOffset: Int) {
        if (waterfallBinCount == 1 || binCount == 1) {
            waterfall[destinationOffset] = live[0]
            return
        }
        val sourceSpan = (binCount - 1).toFloat()
        val destinationSpan = (waterfallBinCount - 1).toFloat()
        for (column in 0 until waterfallBinCount) {
            val sourcePosition = column * sourceSpan / destinationSpan
            val lower = sourcePosition.toInt().coerceAtMost(binCount - 1)
            val upper = (lower + 1).coerceAtMost(binCount - 1)
            val fraction = sourcePosition - lower
            waterfall[destinationOffset + column] =
                live[lower] + (live[upper] - live[lower]) * fraction
        }
    }

    private fun publish(waterfallChanged: Boolean = false) {
        val previous = _state.value
        _state.value = SpectrumHistoryState(
            currentSpectrum = live.copyOf(),
            peakSpectrum = peak.copyOf(),
            currentWideSpectrum = wideLive.copyOf(),
            peakWideSpectrum = widePeak.copyOf(),
            waveformMin = waveformLow.copyOf(),
            waveformMax = waveformHigh.copyOf(),
            pitchTrace = trace.toList(),
            waterfall = if (waterfallChanged) waterfall.copyOf() else previous.waterfall,
            waterfallBinCount = waterfallBinCount,
            maxRows = maxRows,
            nextRow = nextRow,
            rowCount = rowCount,
            isPaused = isPaused,
        )
    }

    private companion object {
        const val DB_FLOOR = -80f
        const val TRACE_SECONDS = 12.0
    }
}

/** Android 列表的防御性唯一行标识，绝不以频率本身作为 Compose key。 */
data class ProfessionalSpectrumRow(
    val id: Int,
    val partial: Partial,
)

fun professionalSpectrumRows(partials: List<Partial>): List<ProfessionalSpectrumRow> =
    partials.mapIndexed { index, partial ->
        ProfessionalSpectrumRow(id = index, partial = partial)
    }
