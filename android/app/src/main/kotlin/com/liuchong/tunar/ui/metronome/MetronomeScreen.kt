package com.liuchong.tunar.ui.metronome

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.liuchong.tunar.ui.theme.LumenFieldShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.liuchong.tunar.audio.AudioTrackMetronomePlayer
import com.liuchong.tunar.audio.MetronomeService
import com.liuchong.tunar.commercial.EntitlementStore
import com.liuchong.tunar.corebinding.TickSoundKind
import com.liuchong.tunar.corebinding.TickSounds
import com.liuchong.tunar.corebinding.TunarCore
import com.liuchong.tunar.corebinding.uniffiMetronomeFactory
import com.liuchong.tunar.ui.common.AuroraBackground
import com.liuchong.tunar.ui.theme.LocalLumenColors
import com.liuchong.tunar.ui.theme.TunarTypography
import uniffi.tunar_core.EntitlementTier
import uniffi.tunar_core.ProFeature
import uniffi.tunar_core.TickAccent

/** 节拍器面板（spec-ui §3）。 */
@Composable
fun MetronomeScreen(
    viewModel: MetronomeViewModel = run {
        val appContext = LocalContext.current.applicationContext
        viewModel(initializer = {
            MetronomeViewModel(
                engineFactory = uniffiMetronomeFactory,
                player = AudioTrackMetronomePlayer(),
                sounds = TickSounds.buildAll(),
                savedState = createSavedStateHandle(),
                presetCore = TunarCore,
                presetPersistence = SharedPreferencesMetronomePresetPersistence(appContext),
            )
        })
    },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val appContext = context.applicationContext
    val entitlementStore = remember(appContext) { EntitlementStore.shared(appContext) }
    val entitlement by entitlementStore.state.collectAsStateWithLifecycle()
    val soundsUnlocked = entitlement.tier != EntitlementTier.FREE
    val presetsUnlocked = entitlement.tier != EntitlementTier.FREE
    var showPresetManager by remember { mutableStateOf(false) }

    LaunchedEffect(state.playing) { if (!state.playing) MetronomeService.stop(context) }
    LaunchedEffect(state.playing, state.bpm) {
        if (state.playing) MetronomeService.updateBpm(context, state.bpm)
    }

    // 通知栏停止按钮 → 停止播放
    DisposableEffect(Unit) {
        MetronomeService.onStopRequested = { viewModel.pause() }
        onDispose { MetronomeService.onStopRequested = null }
    }

    // Android 13+ 通知权限（拒绝时播放不受影响，仅通知栏不显示）
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    fun onPlayToggle() {
        val starting = viewModel.togglePlay()
        if (starting) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            MetronomeService.start(context, viewModel.uiState.value.bpm)
        } else {
            MetronomeService.stop(context)
        }
    }

    AuroraBackground(tuneCents = null) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 预设快捷栏与管理入口
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                state.presets.forEach { preset ->
                    FilterChip(
                        selected = state.activePresetId == preset.id,
                        onClick = { viewModel.applyPreset(preset) },
                        label = { Text("${preset.name} (${preset.bpm.toInt()})") },
                    )
                }
            }
            OutlinedButton(
                onClick = {
                    if (!presetsUnlocked) {
                        entitlementStore.openUpgrade(ProFeature.METRONOME_PRESETS)
                    } else {
                        showPresetManager = true
                    }
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) { Text(if (presetsUnlocked) "预设" else "预设 · PRO") }
        }
        Spacer(modifier = Modifier.height(6.dp))
        // BPM 环 + 垂直拨轮（design-system §6.5）
        var dragAccum by remember { mutableDoubleStateOf(0.0) }
        Box(
            modifier = Modifier.pointerInput(Unit) {
                detectVerticalDragGestures { change, dragAmount ->
                    change.consume()
                    dragAccum += -dragAmount
                    while (dragAccum >= 16.0) {
                        viewModel.adjustBpm(1)
                        dragAccum -= 16.0
                    }
                    while (dragAccum <= -16.0) {
                        viewModel.adjustBpm(-1)
                        dragAccum += 16.0
                    }
                }
            },
        ) {
            BpmRing(bpm = state.bpm) {
                Text(
                    text = "BPM（上下拖动调节）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 摆锤（播放时摆动，停止归中）
        Pendulum(
            playing = state.playing,
            swing = state.swing,
        )

        // 滑杆 + 步进 + tap（紧凑内边距，保证窄屏 Slider 有充足拖动空间）
        val stepPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedButton(
                onClick = { viewModel.adjustBpm(-5) },
                contentPadding = stepPadding,
                modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 36.dp),
            ) { Text("-5") }
            OutlinedButton(
                onClick = { viewModel.adjustBpm(-1) },
                contentPadding = stepPadding,
                modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 36.dp),
            ) { Text("-1") }
            Slider(
                value = state.bpm.toFloat(),
                onValueChange = { viewModel.setBpm(it.toDouble()) },
                valueRange = 30f..250f,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { viewModel.adjustBpm(1) },
                contentPadding = stepPadding,
                modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 36.dp),
            ) { Text("+1") }
            OutlinedButton(
                onClick = { viewModel.adjustBpm(5) },
                contentPadding = stepPadding,
                modifier = Modifier.defaultMinSize(minWidth = 40.dp, minHeight = 36.dp),
            ) { Text("+5") }
        }
        OutlinedButton(onClick = { viewModel.tap() }) { Text("TAP 测速") }

        Spacer(modifier = Modifier.height(8.dp))

        // 拍号选择
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            COMMON_TIME_SIGNATURES.forEach { (beats, unit) ->
                FilterChip(
                    selected = state.beatsPerBar == beats && state.beatUnit == unit,
                    onClick = { viewModel.setTimeSignature(beats, unit) },
                    label = { Text("$beats/$unit") },
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // 重音圆点行（>6 拍分两行防窄屏溢出，单点保留 40dp 触控热区）
        val beatRows = if (state.accents.size > 6) {
            val split = (state.accents.size + 1) / 2
            listOf(0 until split, split until state.accents.size)
        } else {
            listOf(state.accents.indices)
        }
        val dotColors = LocalLumenColors.current
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            beatRows.forEach { indices ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    indices.forEach { i ->
                        val accent = state.accents[i]
                        val isCurrent = state.playing && state.currentBeat == i
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { viewModel.cycleAccent(i) },
                        ) {
                            val dotModifier = Modifier
                                .size(if (isCurrent) 18.dp else 12.dp)
                                .clip(CircleShape)
                            when (accent) {
                                TickAccent.ACCENT -> Box(
                                    dotModifier.background(
                                        if (isCurrent) dotColors.accent else dotColors.inkPrimary,
                                    ),
                                )
                                TickAccent.NORMAL -> Box(
                                    dotModifier.background(
                                        (if (isCurrent) dotColors.accent else dotColors.inkPrimary)
                                            .copy(alpha = 0.4f),
                                    ),
                                )
                                TickAccent.MUTED -> Box(
                                    dotModifier.border(
                                        1.5.dp,
                                        if (isCurrent) dotColors.accent else dotColors.inkSecondary,
                                        CircleShape,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
        // 小节进度
        LinearProgressIndicator(
            progress = {
                if (state.playing && state.currentBeat >= 0) {
                    (state.currentBeat + 1).toFloat() / state.beatsPerBar
                } else {
                    0f
                }
            },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )

        // 音色选择（重拍/弱拍）
        Row(modifier = Modifier.fillMaxWidth()) {
            SoundDropdown(
                label = "重拍音色",
                value = state.accentSound,
                soundsUnlocked = soundsUnlocked,
                isSoundPro = { entitlementStore.isMetronomeSoundPro(it.name) },
                onRequirePro = { entitlementStore.openUpgrade(ProFeature.METRONOME_FULL_SOUNDS) },
                onSelect = viewModel::setAccentSound,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            SoundDropdown(
                label = "弱拍音色",
                value = state.normalSound,
                soundsUnlocked = soundsUnlocked,
                isSoundPro = { entitlementStore.isMetronomeSoundPro(it.name) },
                onRequirePro = { entitlementStore.openUpgrade(ProFeature.METRONOME_FULL_SOUNDS) },
                onSelect = viewModel::setNormalSound,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 播放/停止大按钮（design-system §6.4：全宽 72dp、圆角 28dp，播放中 tune/off 红）
        Button(
            onClick = { onPlayToggle() },
            modifier = Modifier.fillMaxWidth().height(72.dp),
            shape = RoundedCornerShape(28.dp),
            colors = if (state.playing) {
                ButtonDefaults.buttonColors(containerColor = LocalLumenColors.current.tuneOff)
            } else {
                ButtonDefaults.buttonColors()
            },
        ) {
            Text(
                text = if (state.playing) "停止" else "播放",
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
    }
    if (showPresetManager) {
        var newName by remember { mutableStateOf("") }
        var renameId by remember { mutableStateOf<String?>(null) }
        var renameText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPresetManager = false; viewModel.clearPresetError() },
            title = { Text("节拍器自定义预设 (${state.presets.size}/32)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        shape = LumenFieldShape,
                        value = newName,
                        onValueChange = { newName = it.take(40) },
                        label = { Text("将当前 ${state.bpm.toInt()} BPM ${state.beatsPerBar}/${state.beatUnit} 存为新预设") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (viewModel.saveCurrentAsPreset(newName)) newName = ""
                        },
                        enabled = newName.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("保存当前参数为预设") }
                    state.presetError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth().height(200.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        state.presets.forEach { preset ->
                            if (renameId == preset.id) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedTextField(
                                        shape = LumenFieldShape,
                                        value = renameText,
                                        onValueChange = { renameText = it.take(40) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = {
                                        if (viewModel.renamePreset(preset.id, renameText)) renameId = null
                                    }) { Text("确定") }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    TextButton(
                                        onClick = {
                                            viewModel.applyPreset(preset)
                                            showPresetManager = false
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("${preset.name} · ${preset.bpm.toInt()}BPM") }
                                    TextButton(onClick = {
                                        renameId = preset.id
                                        renameText = preset.name
                                    }) { Text("改名") }
                                    TextButton(onClick = { viewModel.deletePreset(preset.id) }) { Text("删除") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPresetManager = false; viewModel.clearPresetError() }) {
                    Text("关闭")
                }
            },
        )
    }
}

/** 音色下拉。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoundDropdown(
    label: String,
    value: TickSoundKind,
    soundsUnlocked: Boolean = true,
    isSoundPro: (TickSoundKind) -> Boolean = { false },
    onRequirePro: () -> Unit = {},
    onSelect: (TickSoundKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = modifier,
    ) {
        OutlinedTextField(
            shape = LumenFieldShape,
            value = value.label,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            TickSoundKind.entries.forEach { kind ->
                val locked = isSoundPro(kind) && !soundsUnlocked
                DropdownMenuItem(
                    text = { Text(if (locked) "${kind.label} · PRO" else kind.label) },
                    onClick = {
                        expanded = false
                        if (locked) onRequirePro() else onSelect(kind)
                    },
                )
            }
        }
    }
}
