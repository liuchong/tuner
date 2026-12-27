package com.liuchong.tunar.ui.practice

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.liuchong.tunar.ui.theme.tuneColorOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import com.liuchong.tunar.ui.instrument.LumenSegmented
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.liuchong.tunar.commercial.EntitlementStore
import com.liuchong.tunar.corebinding.TunarCore
import com.liuchong.tunar.audio.CaptureHub
import com.liuchong.tunar.ui.common.AudioPermissionGate
import com.liuchong.tunar.ui.instrument.FigureInk
import com.liuchong.tunar.ui.instrument.WindFigureKind
import com.liuchong.tunar.ui.instrument.WindTubeFigure
import com.liuchong.tunar.ui.theme.LumenFieldShape
import com.liuchong.tunar.ui.theme.LocalLumenColors
import uniffi.tunar_core.*
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.liuchong.tunar.data.DataStoreSettingsRepository

private fun number(value: Double?, suffix: String = "", digits: Int = 1): String =
    value?.let { String.format(Locale.ROOT, "%.${digits}f%s", it, suffix) } ?: "—"

private fun formatNote(text: String): String = text.replace("#", "♯")

/** 三种任务共用一个Rust游标；屏幕仅做排版、导航与系统文件交互。 */
@Composable
fun PracticeWorkspaceScreen(model: PracticeWorkspaceViewModel, onBack: () -> Unit, onAnalysis: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appContext = context.applicationContext
    val entitlementStore = remember(appContext) { EntitlementStore.shared(appContext) }
    val entitlement by entitlementStore.state.collectAsStateWithLifecycle()
    val practiceUnlocked = entitlement.tier != EntitlementTier.FREE
    val spectrumUnlocked = entitlement.tier != EntitlementTier.FREE
    val resolver = context.contentResolver
    val settingsRepository = remember(context) { DataStoreSettingsRepository(context.applicationContext) }
    val loadedSettings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val inputStatus by CaptureHub.inputStatus.collectAsStateWithLifecycle()
    val hasSelection = state.status.selectionStartId != null && state.status.selectionEndId != null
    var exportCsv by remember { mutableStateOf(false) }
    var exportSelected by remember { mutableStateOf(false) }
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { model.exportFile(resolver, it, false, false) }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let { model.exportFile(resolver, it, exportCsv, exportSelected) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { model.importFile(resolver, it) } }
    var showInputControls by remember { mutableStateOf(false) }
    var displayRange by remember { mutableDoubleStateOf(50.0) }
    var clear by remember { mutableStateOf(false) }
    var fileMenu by remember { mutableStateOf(false) }
    // 历史和文件操作不依赖麦克风授权；只有实时采集通过权限门。
    com.liuchong.tunar.ui.common.AuroraBackground(null) {
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 840.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onBack) { Text("返回") }
                Text("练音工作区", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(12.dp))
                Box {
                    TextButton(onClick = { fileMenu = true }) { Text("文件") }
                    DropdownMenu(expanded = fileMenu, onDismissRequest = { fileMenu = false }) {
                        DropdownMenuItem(text = { Text("打开测量 JSON") }, onClick = {
                            fileMenu = false
                            entitlementStore.requireOrPrompt(ProFeature.PRACTICE_WORKSPACE) {
                                open.launch(arrayOf("application/json", "application/octet-stream"))
                            }
                        })
                        DropdownMenuItem(text = { Text(if (practiceUnlocked) "保存完整测量" else "保存完整测量 · PRO") }, onClick = {
                            fileMenu = false
                            entitlementStore.requireOrPrompt(ProFeature.PRACTICE_WORKSPACE) {
                                saveJson.launch("TUNAR-measurement.json")
                            }
                        })
                        DropdownMenuItem(text = { Text(if (practiceUnlocked) "导出全部 CSV" else "导出全部 CSV · PRO") }, onClick = {
                            fileMenu = false
                            entitlementStore.requireOrPrompt(ProFeature.PRACTICE_WORKSPACE) {
                                exportCsv = true; exportSelected = false; saveCsv.launch("TUNAR-measurement.csv")
                            }
                        })
                        DropdownMenuItem(
                            text = { Text(if (hasSelection) "导出选区 CSV" else "导出选区 CSV（请先统计选区）") },
                            enabled = hasSelection,
                            onClick = {
                                fileMenu = false
                                entitlementStore.requireOrPrompt(ProFeature.PRACTICE_WORKSPACE) {
                                    exportCsv = true; exportSelected = true; saveCsv.launch("TUNAR-selection.csv")
                                }
                            },
                        )
                        DropdownMenuItem(text = { Text("实时专业分析工具") }, onClick = { fileMenu = false; onAnalysis() })
                        DropdownMenuItem(text = { Text("清空本次测量") }, onClick = { fileMenu = false; clear = true })
                    }
                }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LumenSegmented(
                    options = listOf("调音", "练音", "分析"),
                    selected = state.task,
                    title = { it },
                    onSelect = { model.task(it) },
                    horizontalPadding = 24.dp,
                    equalWidths = true,
                )
            }
            state.fileMessage?.let { Text(it, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 16.dp)) }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.status.reviewId == null) {
                    AudioPermissionGate(onGranted = model::acquire) {
                        if (!state.captureRunning) Row { Text("采集未就绪，请检查输入设备"); TextButton(onClick = model::retryCapture) { Text("重试") } }
                    }
                }
                PitchReadout(state, displayRange)
                if (state.task == "练音") {
                    val trace = if (state.status.reviewId == null && state.status.count == 0u) state.liveTrace else state.trace
                    PracticeCard("音准轨迹  ·  ±${state.displayConfig.toleranceCents.toInt()}¢") {
                        TracePlot(trace, state.displayConfig.toleranceCents, state.point?.timeSeconds, false, displayRange)
                        TracePlot(trace, 0.0, state.point?.timeSeconds, true)
                    }
                }
                LiveInputStatus(inputStatus, compact = true)
                if (state.task == "分析") AnalysisPanel(
                    state = state,
                    model = model,
                    spectrumUnlocked = spectrumUnlocked,
                    onRequireSpectrumPro = { entitlementStore.openUpgrade(ProFeature.PROFESSIONAL_SPECTRUM) },
                )
                MeasurementDetails(state)
                TargetFingering(state.displayConfig)
                PracticeCard("目标与响应", collapsible = true) {
                    TargetControls(state, model)
                    if (state.task != "分析") {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(50.0, 100.0).forEach { range ->
                                FilterChip(selected = displayRange == range, onClick = { displayRange = range },
                                    label = { Text("量程 ±${range.toInt()}¢") })
                            }
                        }
                    }
                    TextButton(onClick = { showInputControls = !showInputControls }) {
                        Text(if (showInputControls) "收起输入设置" else "输入与响应设置")
                    }
                    if (showInputControls) loadedSettings?.let { currentSettings ->
                        CaptureInputControls(
                            currentSettings.inputPolicy,
                            { policy ->
                                CaptureHub.applyInputPolicy(policy)
                                scope.launch { settingsRepository.setInputPolicy(policy) }
                            },
                            model::pause,
                        )
                    }
                }
                SnapshotPanel(
                    state = state,
                    model = model,
                    spectrumUnlocked = spectrumUnlocked,
                    onRequireSpectrumPro = { entitlementStore.openUpgrade(ProFeature.PROFESSIONAL_SPECTRUM) },
                )
                if (state.task != "调音" && state.trace.size > 1) StatisticsPanel(state, model)
            }
            HorizontalDivider(color = LocalLumenColors.current.lineSubtle)
            SessionControls(
                state = state,
                model = model,
                practiceUnlocked = practiceUnlocked,
                onRequirePracticePro = { entitlementStore.openUpgrade(ProFeature.PRACTICE_WORKSPACE) },
            )
        }
    }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("清空本次测量？") },
        text = { Text("清除时间轴和统计，独立命名样本继续保留。") },
        confirmButton = { TextButton(onClick = { model.clear(); clear = false }) { Text("清空") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("取消") } })
    state.error?.let { error -> AlertDialog(onDismissRequest = { model.error(null) }, title = { Text("操作未完成") }, text = { Text(error) },
        confirmButton = { TextButton(onClick = { model.error(null) }) { Text("知道了") } }) }
}

@Composable
private fun SessionControls(
    state: PracticeUiState,
    model: PracticeWorkspaceViewModel,
    practiceUnlocked: Boolean = true,
    onRequirePracticePro: () -> Unit = {},
) {
    val index = state.trace.indexOfFirst { it.id == state.status.reviewId }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = state.status.state != PracticeRecordingState.COMPLETE && (state.captureRunning || state.status.state == PracticeRecordingState.RECORDING), onClick = {
                if (state.status.state == PracticeRecordingState.RECORDING) {
                    model.pause()
                } else if (!practiceUnlocked) {
                    onRequirePracticePro()
                } else {
                    model.start()
                }
            }) {
                Icon(if (state.status.state == PracticeRecordingState.RECORDING) Icons.Filled.Pause else Icons.Filled.FiberManualRecord,
                    contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (state.status.state == PracticeRecordingState.RECORDING) "暂停记录"
                    else if (practiceUnlocked) "开始 / 继续"
                    else "开始记录 · PRO",
                )
            }
            if (state.status.count > 0u) TextButton(onClick = model::finish) { Text("完成") }
            if (state.status.reviewId != null) TextButton(onClick = model::live) { Text("返回实时") }
        }
        Text("${if (state.status.reviewId == null) "实时" else "回看"} · ${state.status.count} 点 · ${PracticePresentation.time(state.point?.timeSeconds ?: 0.0)} · ${state.status.reason}", style = MaterialTheme.typography.labelSmall)
        if (state.trace.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    state.trace.getOrNull(if (index < 0) state.trace.lastIndex else index - 1)?.let { model.review(it.id) }
                }, enabled = index != 0) { Text("上一帧") }
                if (state.trace.size > 1) {
                    Slider(
                        value = if (index < 0) state.trace.lastIndex.toFloat() else index.toFloat(),
                        onValueChange = { state.trace.getOrNull(it.roundToInt())?.let { point -> model.review(point.id) } },
                        valueRange = 0f..state.trace.lastIndex.toFloat(),
                        modifier = Modifier.weight(1f),
                    )
                } else Spacer(Modifier.weight(1f))
                TextButton(onClick = { state.trace.getOrNull(index + 1)?.let { model.review(it.id) } },
                    enabled = index >= 0 && index < state.trace.lastIndex) { Text("下一帧") }
            }
        }
    }
}

@Composable
private fun TargetControls(state: PracticeUiState, model: PracticeWorkspaceViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val config by CaptureHub.config.collectAsStateWithLifecycle()
    val tones = remember(config.a4Hz, config.temperament) { TunarCore.referenceTones(config) }
    Column {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                OutlinedButton(onClick = { expanded = true }) { Text(if (state.targetFrequency == null) "选择锁定目标" else "目标 ${number(state.targetFrequency, " Hz")}") }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    tones.forEach { tone -> DropdownMenuItem(text = { Text("${formatNote(tone.noteName)} · ${number(tone.frequencyHz, " Hz")}") }, onClick = { model.lockReference(tone.stepFromA4); expanded = false }) }
                }
            }
            TextButton(onClick = model::unlock, enabled = state.targetFrequency != null) { Text("自动目标") }
            TextButton(onClick = model::toggleReference, enabled = state.targetFrequency != null && state.status.reviewId == null) { Text(if (state.referencePlaying) "停止参考音" else "播放参考音") }
        }
        if (state.task == "练音") FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(2.0, 5.0, 10.0, 20.0).forEach { value -> FilterChip(selected = state.config.toleranceCents == value, onClick = { model.tolerance(value) }, label = { Text("±${value.toInt()}¢") }) }
        }
    }
}

@Composable
private fun PitchReadout(state: PracticeUiState, range: Double) {
    val point = state.point
    val cents = point?.cents
    val presentation = state.presentation
    val displayCents = presentation?.displayCents ?: cents
    val colors = LocalLumenColors.current
    val tint = cents?.let { tuneColorOf(it.toFloat(), colors) } ?: colors.inkSecondary
    val title = when (presentation?.source) {
        PresentationSource.HELD -> "上次测量 · ${number(presentation.heldAgeSeconds, " 秒前")}"
        PresentationSource.REVIEW -> "回看 · 使用当时配置"
        else -> "实时读数"
    }
    PracticeCard(title) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(point?.targetName?.takeIf { it.isNotEmpty() }?.let(::formatNote) ?: "—",
                modifier = Modifier.weight(1f), fontSize = 42.sp, lineHeight = 48.sp,
                fontWeight = FontWeight.Bold, color = tint)
            Column(horizontalAlignment = Alignment.End) {
                val arrow = when {
                    cents == null -> ""
                    cents < -range -> "← "
                    cents > range -> "→ "
                    else -> ""
                }
                Text(if (cents == null) "请发声" else arrow + number(cents, " ¢", 1),
                    color = tint, style = MaterialTheme.typography.headlineSmall)
                Text(number(point?.frame?.measuredFreqHz ?: point?.frame?.tuner?.freqHz, " Hz", 1),
                    color = colors.inkSecondary, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (state.task != "分析") Canvas(Modifier.fillMaxWidth().height(24.dp).semantics {
            contentDescription = "真实偏差 ${number(cents)} 音分，表盘量程正负${range.toInt()}音分"
        }) {
            val y = size.height / 2
            val pad = 6.dp.toPx()
            val span = size.width - pad * 2
            val halfBand = (span * state.displayConfig.toleranceCents / (2 * range)).toFloat()
            drawLine(colors.lineSubtle, Offset(pad, y), Offset(size.width - pad, y), 5.dp.toPx(), StrokeCap.Round)
            drawLine(colors.tuneIn.copy(alpha = 0.55f), Offset(center.x - halfBand, y),
                Offset(center.x + halfBand, y), 5.dp.toPx(), StrokeCap.Round)
            repeat(21) { i ->
                val x = pad + i * span / 20
                val tick = (if (i % 5 == 0) 7 else 3).dp.toPx()
                drawLine(colors.inkFaint, Offset(x, y - tick), Offset(x, y + tick), 1.dp.toPx())
            }
            displayCents?.let {
                val x = pad + ((it.coerceIn(-range, range) + range) / (range * 2) * span).toFloat()
                drawCircle(tint.copy(alpha = 0.18f), 11.dp.toPx(), Offset(x, y))
                drawCircle(tint, 6.dp.toPx(), Offset(x, y))
            }
        }
        if (point?.referenceActive == true) Text("参考音区间 · 不计入统计", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun MeasurementDetails(state: PracticeUiState) {
    val point = state.point
    val presentation = state.presentation
    PracticeCard("测量详情", collapsible = true) {
        Text("输入 ${number(point?.frame?.inputLevelDbfs?.toDouble(), " dBFS")} · A4 ${number(state.displayConfig.a4Hz, " Hz")} · ${state.displayConfig.temperament}平均律", style = MaterialTheme.typography.bodySmall)
        if (presentation?.source == PresentationSource.HELD) {
            Text("保持结果 · 不计入演奏统计")
            val summary=presentation.summary
            Text(if(summary==null) "短音，未形成摘要" else "停吹前摘要 · 中位 ${number(summary.medianCents,"¢")} · P10/P90 ${number(summary.lowCents)} / ${number(summary.highCents)}¢ · 有效 ${number(summary.validSeconds,"秒")}")
        }
        presentation?.previousMeasurement?.let { Text("前一条件结果 · ${formatNote(it.targetName)} · ${number(it.frame.measuredFreqHz ?: it.frame.tuner?.freqHz," Hz")} · ${number(it.cents,"¢")}",style=MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun PracticeCard(title: String, collapsible: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalLumenColors.current
    var expanded by remember { mutableStateOf(!collapsible) }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = colors.bgSurface, contentColor = colors.inkPrimary) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().then(if (collapsible) Modifier.clickable { expanded = !expanded }.heightIn(min = 44.dp) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = colors.inkSecondary)
                if (collapsible) Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开", tint = colors.accent)
            }
            if (expanded) content()
        }
    }
}

@Composable
private fun TracePlot(points: List<PracticeTracePoint>, tolerance: Double, cursor: Double?, level: Boolean, range: Double = 50.0) {
    val colors = LocalLumenColors.current
    val start = points.firstOrNull()?.timeSeconds ?: 0.0
    val end = maxOf(start + 0.1, points.lastOrNull()?.timeSeconds ?: 12.0)
    val labels = if (level) listOf("dBFS", "−80") else listOf("+${range.toInt()}¢", "0", "−${range.toInt()}¢")
    Row(Modifier.fillMaxWidth().height(if (level) 52.dp else 152.dp)) {
        Column(Modifier.width(44.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            labels.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary) }
        }
        Canvas(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(colors.bgCanvas)
            .semantics { contentDescription = if (level) "输入电平，0 至负 80 dBFS" else "音准曲线，容差正负 ${tolerance.toInt()} 音分" }) {
            val inset = 6.dp.toPx()
            fun x(time: Double) = ((time - start) / (end - start) * size.width).toFloat()
            fun y(value: Double): Float {
                val fraction = if (level) -value.coerceIn(-80.0, 0.0) / 80 else (range - value.coerceIn(-range, range)) / (range * 2)
                return inset + fraction.toFloat() * (size.height - 2 * inset)
            }
            if (!level) drawRect(colors.tuneIn.copy(alpha = 0.16f), Offset(0f, y(tolerance)),
                androidx.compose.ui.geometry.Size(size.width, y(-tolerance) - y(tolerance)))
            for (i in 1..5) {
                val gridX = size.width * i / 6
                drawLine(colors.lineSubtle, Offset(gridX, 0f), Offset(gridX, size.height))
            }
            if (!level) {
                for (i in -2..2) {
                    val gridY = y(i * range / 2)
                    drawLine(if (i == 0) colors.tuneIn else colors.lineSubtle, Offset(0f, gridY), Offset(size.width, gridY))
                }
            }
            val path = Path()
            var previous: PracticeTracePoint? = null
            var last: Offset? = null
            points.forEach { point ->
                val value = if (level) point.inputDbfs.toDouble() else point.cents
                if (value == null || !value.isFinite() || (!level && !point.valid)) {
                    previous = null
                } else {
                    val pos = Offset(x(point.timeSeconds), y(value))
                    val old = previous
                    if (level) drawLine(colors.accent.copy(alpha = 0.20f), pos, Offset(pos.x, size.height), 2.dp.toPx())
                    if (old != null && old.segmentId == point.segmentId && point.timeSeconds - old.timeSeconds <= .250001) {
                        path.lineTo(pos.x, pos.y)
                    } else {
                        path.moveTo(pos.x, pos.y)
                        drawCircle(colors.accent, 1.5.dp.toPx(), pos)
                    }
                    previous = point
                    last = pos
                }
            }
            drawPath(path, colors.accent, style = Stroke((if (level) 1.5f else 2.5f).dp.toPx(), cap = StrokeCap.Round))
            if (!level) last?.let { drawCircle(colors.accent, 4.dp.toPx(), it) }
            cursor?.takeIf { it in start..end }?.let {
                drawLine(colors.inkSecondary, Offset(x(it), 0f), Offset(x(it), size.height),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
            }
        }
    }
    if (level) Row(Modifier.fillMaxWidth().padding(start = 44.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(start, (start + end) / 2, end).forEach {
            Text(number(it, " s"), style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
        }
    }
}

@Composable
private fun AnalysisPanel(
    state: PracticeUiState,
    model: PracticeWorkspaceViewModel,
    spectrumUnlocked: Boolean = true,
    onRequireSpectrumPro: () -> Unit = {},
) {
    PracticeCard("频谱比较 · 实线当前 / 虚线基准") {
        Row {
            TextButton(enabled = state.status.baselineId != null, onClick = { model.normalize(!state.normalized) }) {
                Text(if (state.normalized && state.status.baselineId != null) "相对峰值" else "绝对 dBFS")
            }
            TextButton(onClick = {
                if (!state.wide && !spectrumUnlocked) {
                    onRequireSpectrumPro()
                } else {
                    model.wide(!state.wide)
                }
            }) { Text(if (state.wide) "宽频" else if (spectrumUnlocked) "主频段" else "宽频 · PRO") }
        }
        state.comparisonError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val bins = state.comparison?.current ?: if (state.wide) state.point?.frame?.wideSpectrumDb.orEmpty() else state.point?.frame?.spectrumDb.orEmpty()
        SpectrumPlot(bins, state.comparison?.reference)
        Text(if (state.wide) "20 Hz — ${number(state.point?.frame?.wideSpectrumMaxHz, " Hz")} · 对数坐标" else "60 Hz — 2400 Hz · 对数坐标", style = MaterialTheme.typography.labelSmall)
        Text(if (state.normalized && state.comparison != null) "纵轴相对峰值 −80…0 dB" else "纵轴 −80…0 dBFS", style = MaterialTheme.typography.labelSmall)
        Text("当前分析窗口包络（−1…+1）")
        state.point?.frame?.let { Envelope(it.waveformMin, it.waveformMax) }
        state.snapshots.firstOrNull { it.id == state.status.baselineId }?.point?.frame?.let { Text("基准分析窗口包络（−1…+1）"); Envelope(it.waveformMin, it.waveformMax) }
        state.point?.frame?.partials?.forEach { partial ->
            val label = if (partial.harmonicIndex > 0u) "H${partial.harmonicIndex}" else formatNote(partial.noteName.ifBlank { "独立峰" })
            Text("$label  ${number(partial.freqHz, " Hz")}  ${number(partial.magnitudeDb.toDouble(), " dBFS")}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SpectrumPlot(current: List<Float>, reference: List<Float>?) {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(170.dp)) {
        listOfNotNull(current, reference).forEachIndexed { series, values ->
            if (values.size > 1) {
                val path = Path()
                values.forEachIndexed { index, db -> val x = index.toFloat() / (values.size - 1) * size.width; val y = -db.coerceIn(-80f, 0f) / 80 * size.height
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y) }
                drawPath(path, if (series == 0) accent else Color.Gray, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), pathEffect = if (series == 0) null else PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
            }
        }
    }
}

@Composable
private fun Envelope(minimum: List<Float>, maximum: List<Float>) {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(80.dp)) {
        val count = minOf(minimum.size, maximum.size)
        if (count > 1) for (index in 0 until count) {
            val x = index.toFloat() / (count - 1) * size.width
            drawLine(accent, Offset(x, (1 - maximum[index]) / 2 * size.height), Offset(x, (1 - minimum[index]) / 2 * size.height))
        }
    }
}

@Composable
private fun SnapshotPanel(
    state: PracticeUiState,
    model: PracticeWorkspaceViewModel,
    spectrumUnlocked: Boolean = true,
    onRequireSpectrumPro: () -> Unit = {},
) {
    var name by remember { mutableStateOf("") }
    PracticeCard("比较样本 · ${state.snapshots.size}/8", collapsible = true) {
        OutlinedTextField(shape = LumenFieldShape, value = name, onValueChange = { name = it.take(80) }, label = { Text("样本名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        TextButton(
            onClick = {
                if (!spectrumUnlocked) {
                    onRequireSpectrumPro()
                } else {
                    model.snapshot(name)
                    name = ""
                }
            },
            enabled = name.isNotBlank() && state.snapshots.size < 8 && state.point != null,
        ) { Text(if (spectrumUnlocked) "保存当前帧" else "保存当前帧 · PRO") }
        state.snapshots.forEach { snapshot -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(modifier = Modifier.weight(1f), onClick = { model.baseline(if (state.status.baselineId == snapshot.id) null else snapshot.id) }) { Text("${if (state.status.baselineId == snapshot.id) "✓ " else ""}${snapshot.name}") }
            TextButton(onClick = { model.removeSnapshot(snapshot.id) }) { Text("删除") }
        } }
    }
}

@Composable
private fun StatisticsPanel(state: PracticeUiState, model: PracticeWorkspaceViewModel) {
    var from by remember { mutableFloatStateOf(0f) }; var to by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(state.status.selectionStartId, state.status.selectionEndId, state.trace.size) {
        if (state.trace.size > 1) {
            val start = state.trace.indexOfFirst { it.id == state.status.selectionStartId }
            val end = state.trace.indexOfFirst { it.id == state.status.selectionEndId }
            if (start >= 0 && end >= 0) { from = start.toFloat() / state.trace.lastIndex; to = end.toFloat() / state.trace.lastIndex }
        }
    }
    PracticeCard("选区统计", collapsible = true) {
        if (state.trace.size < 2) Text("记录后选择起止点；有效时间不足1秒或5点时不评分。") else {
            val last = state.trace.lastIndex
            val a = state.trace[(from * last).roundToInt().coerceIn(0, last)]
            val b = state.trace[(to * last).roundToInt().coerceIn(0, last)]
            Text("${PracticePresentation.time(a.timeSeconds)} — ${PracticePresentation.time(b.timeSeconds)}")
            Slider(value = from, onValueChange = { from = it.coerceAtMost(to) }, onValueChangeFinished = { model.summarize(a.id, b.id) })
            Slider(value = to, onValueChange = { to = it.coerceAtLeast(from) }, onValueChangeFinished = { model.summarize(a.id, b.id) })
            TextButton(onClick = { model.summarize(a.id, b.id) }) { Text("统计此选区") }
        }
        state.summaries.forEach { summary ->
            Text("段 ${summary.segmentId} · 覆盖 ${number(summary.coverage * 100, "%")} · 有效 ${number(summary.validSeconds, " s")}")
            Text(if (summary.insufficient) "有效数据不足，不评分" else "准音率 ${number(summary.accuracy?.times(100), "%")} · 中位 ${number(summary.medianCents, "¢")} · P10/P90 ${number(summary.lowCents)} / ${number(summary.highCents)}¢")
        }
    }
}

@Composable
private fun TargetFingering(config: PracticeConfig) {
    val variant = remember(config.instrumentId, config.variantId) { listWindVariants(config.instrumentId).firstOrNull { it.id == config.variantId } }
    val fingering = remember(config.variantId, config.fingeringId) {
        variant?.let { windFingeringChart(it.id, it.defaultTongyinDegree, (if (it.supportsChromatic) FingeringScope.CHROMATIC else FingeringScope.SCALE))?.notes?.firstOrNull { note -> note.fingeringId == config.fingeringId } }
    }
    if (variant != null && fingering != null) PracticeCard("目标指法示范 · ${variant.displayName}") {
        Text(fingering.label)
        WindTubeFigure(WindFigureKind.of(config.instrumentId), fingering.holes, variant.backHoleCount.toInt(), true,
            FigureInk.from(LocalLumenColors.current), Modifier.align(Alignment.CenterHorizontally).fillMaxWidth()
                .height(if (config.instrumentId == "zhudi") 90.dp else 230.dp))
        Text("示范所选目标指法，不代表实际按法识别。", style = MaterialTheme.typography.labelSmall)
    }
}
