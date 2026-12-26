package com.liuchong.tunar.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.liuchong.tunar.ui.theme.LumenFieldShape
import com.liuchong.tunar.BuildConfig
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.liuchong.tunar.audio.CaptureHub
import com.liuchong.tunar.commercial.AppLanguage
import com.liuchong.tunar.commercial.CommercialStrings
import com.liuchong.tunar.commercial.EntitlementStore
import com.liuchong.tunar.corebinding.TunarCore
import com.liuchong.tunar.data.DataStoreSettingsRepository
import com.liuchong.tunar.data.SettingsRepository
import com.liuchong.tunar.data.ThemeMode
import java.util.Locale
import uniffi.tunar_core.EntitlementTier
import uniffi.tunar_core.KeyMode
import uniffi.tunar_core.ModeKind
import uniffi.tunar_core.ProFeature
import uniffi.tunar_core.SolfegeSystem

/** 设置页（spec-ui §4）。与 MainActivity 共享 activity 作用域 ViewModel。 */
@Composable
fun SettingsScreen(
    onOpenTools: () -> Unit = {},
    viewModel: SettingsViewModel = run {
        val owner = LocalContext.current as androidx.activity.ComponentActivity
        val appContext = owner.applicationContext
        viewModel(
            viewModelStoreOwner = owner,
            initializer = {
                SettingsViewModel(
                    repo = DataStoreSettingsRepository(appContext),
                    configSink = CaptureHub,
                )
            },
        )
    },
) {
    val s by viewModel.settings.collectAsStateWithLifecycle()
    val appContext = LocalContext.current.applicationContext
    val entitlementStore = remember(appContext) { EntitlementStore.shared(appContext) }
    val entitlement by entitlementStore.state.collectAsStateWithLifecycle()
    val isEnglish = s.language.resolvesToEnglish()
    val proUnlocked = entitlement.tier != EntitlementTier.FREE
    val toolsSummary = remember {
        TunarCore.toolTones().joinToString("、") { "${it.displayName}（${it.summary}）" }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Section(title = CommercialStrings.text(isEnglish, "吐呐 Pro 会员", "TUNAR Pro")) {
            val statusLabel = when (entitlement.tier) {
                EntitlementTier.LIFETIME_PRO -> CommercialStrings.text(isEnglish, "已永久解锁 Pro · 零广告", "Lifetime Pro Unlocked · Ad-Free")
                EntitlementTier.TRIAL -> CommercialStrings.formatRemainingTrial(entitlement.remainingTrialSeconds, isEnglish)
                EntitlementTier.FREE -> CommercialStrings.text(isEnglish, "当前为免费版（含克制广告）", "Free Plan (Ad-Supported)")
            }
            Text(statusLabel, style = MaterialTheme.typography.bodyMedium)
            if (entitlement.tier != EntitlementTier.LIFETIME_PRO) {
                Button(
                    onClick = { entitlementStore.openUpgrade(null) },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Text(
                        CommercialStrings.text(
                            isEnglish,
                            "升级永久 Pro / 看广告试用 24 小时",
                            "Upgrade Lifetime Pro / Try 24h via Ad",
                        ),
                    )
                }
            }
        }

        Section(title = "小工具") {
            Surface(
                onClick = onOpenTools,
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("辅助音频", style = MaterialTheme.typography.titleMedium)
                        Text(
                            toolsSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // A4 校准（415–466，步进 1Hz，显示 0.1）
        Section(title = "A4 校准") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { viewModel.setA4(s.a4Hz - 1) }) { Text("-1") }
                Slider(
                    value = s.a4Hz.toFloat(),
                    onValueChange = { viewModel.setA4(it.toDouble()) },
                    valueRange = 415f..466f,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                OutlinedButton(onClick = { viewModel.setA4(s.a4Hz + 1) }) { Text("+1") }
            }
            Text(
                text = String.format(Locale.US, "%.1f Hz", s.a4Hz),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        // 唱名体系（下拉：「宫商角徵羽」长文在分段按钮中放不下）
        Section(title = "唱名体系") {
            SimpleDropdown(
                label = "唱名体系",
                value = SettingsRepository.solfegeLabel(s.solfege),
                options = SolfegeSystem.entries.map {
                    if (it == SolfegeSystem.CHINESE && !proUnlocked) {
                        "${SettingsRepository.solfegeLabel(it)} · PRO"
                    } else {
                        SettingsRepository.solfegeLabel(it)
                    }
                },
                enabled = true,
                onSelect = { label ->
                    val clean = label.removeSuffix(" · PRO")
                    val selected = SolfegeSystem.entries.first {
                        SettingsRepository.solfegeLabel(it) == clean
                    }
                    if (selected == SolfegeSystem.CHINESE && !proUnlocked) {
                        entitlementStore.openUpgrade(ProFeature.CHINESE_SOLFEGE)
                    } else {
                        viewModel.setSolfege(selected)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 调式（固定 Do 时禁用）
        val keyEnabled = s.solfege != SolfegeSystem.FIXED_DO
        Section(title = "调式" + if (keyEnabled) "" else "（固定 Do 时无需设置）") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SimpleDropdown(
                    label = "主音",
                    value = SettingsRepository.TONIC_LABELS[s.key.tonicPc.toInt()],
                    options = SettingsRepository.TONIC_LABELS,
                    enabled = keyEnabled,
                    onSelect = { label ->
                        viewModel.setKey(
                            KeyMode(
                                tonicPc = SettingsRepository.TONIC_LABELS.indexOf(label).toUByte(),
                                mode = s.key.mode,
                            ),
                        )
                    },
                    modifier = Modifier.weight(1f),
                )
                SimpleDropdown(
                    label = "调式类别",
                    value = SettingsRepository.modeLabel(s.key.mode),
                    options = ModeKind.entries.map {
                        val isPentatonic = it != ModeKind.MAJOR && it != ModeKind.MINOR
                        if (isPentatonic && !proUnlocked) "${SettingsRepository.modeLabel(it)} · PRO"
                        else SettingsRepository.modeLabel(it)
                    },
                    enabled = keyEnabled,
                    onSelect = { label ->
                        val clean = label.removeSuffix(" · PRO")
                        val mode = ModeKind.entries.first {
                            SettingsRepository.modeLabel(it) == clean
                        }
                        if (mode != ModeKind.MAJOR && mode != ModeKind.MINOR && !proUnlocked) {
                            entitlementStore.openUpgrade(ProFeature.CHINESE_SOLFEGE)
                        } else {
                            viewModel.setKey(
                                KeyMode(
                                    tonicPc = s.key.tonicPc,
                                    mode = mode,
                                ),
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Section(title="输入设置") {
            com.liuchong.tunar.ui.practice.CaptureInputControls(
                s.inputPolicy,
                { policy ->
                    if (!proUnlocked) {
                        entitlementStore.openUpgrade(ProFeature.ADVANCED_INPUT_POLICY)
                    } else {
                        viewModel.setInputPolicy(policy)
                    }
                },
            )
        }

        // 专业版模式（PRO 角标，与通用面板同源）
        Section(title = "专业版模式") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "PRO（律制选择 / 频谱分析增强）",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Switch(
                    checked = s.proMode && proUnlocked,
                    onCheckedChange = { enabled ->
                        if (enabled && !proUnlocked) {
                            entitlementStore.openUpgrade(ProFeature.MICROTONAL_TEMPERAMENT)
                        } else {
                            viewModel.setProMode(enabled)
                        }
                    },
                )
            }
        }

        // 律制（PRO 开启时可见）
        if (s.proMode && proUnlocked) {
            Section(title = "律制") {
                SimpleDropdown(
                    label = "平均律",
                    value = "${s.temperament}-TET",
                    options = SettingsRepository.TEMPERAMENT_DIVISIONS.map { "$it-TET" },
                    enabled = true,
                    onSelect = { label ->
                        viewModel.setTemperament(label.removeSuffix("-TET").toInt())
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // 触觉反馈（默认开，design-system §8）
        Section(title = "触觉反馈") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "准音震动提示（进入准音区 / 准音保持）",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Switch(
                    checked = s.hapticsEnabled,
                    onCheckedChange = { viewModel.setHapticsEnabled(it) },
                )
            }
        }

        // 语言 / Language
        Section(title = CommercialStrings.text(isEnglish, "语言 / Language", "Language / 语言")) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                AppLanguage.entries.forEachIndexed { i, lang ->
                    SegmentedButton(
                        selected = s.language == lang,
                        onClick = { viewModel.setLanguage(lang) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = i,
                            count = AppLanguage.entries.size,
                        ),
                    ) {
                        Text(CommercialStrings.languageLabel(lang, isEnglish))
                    }
                }
            }
        }

        // 主题
        Section(title = "主题") {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ThemeMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = s.theme == mode,
                        onClick = { viewModel.setTheme(mode) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = i,
                            count = ThemeMode.entries.size,
                        ),
                    ) {
                        Text(mode.label)
                    }
                }
            }
        }

        Section(title = CommercialStrings.text(isEnglish, "应用版本", "App version")) {
            val channel = if (BuildConfig.DEBUG) {
                CommercialStrings.text(isEnglish, " · 测试开发版", " · Development build")
            } else ""
            Text(
                text = BuildConfig.VERSION_NAME + channel,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 隐私与合规说明
        Section(title = CommercialStrings.text(isEnglish, "隐私与声学说明", "Privacy & Compliance")) {
            Text(
                text = CommercialStrings.text(
                    isEnglish,
                    "麦克风音频仅在本地设备内存实时分析，不保存或上传原始录音文件。工具音仅提供固定频率声学测试参考。",
                    "Microphone audio is analyzed strictly in real-time on device; raw recordings are never stored or uploaded. Tool tones are acoustic test references only.",
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimpleDropdown(
    label: String,
    value: String,
    options: List<String>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { expanded = it && enabled },
        modifier = modifier,
    ) {
        OutlinedTextField(
            shape = LumenFieldShape,
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && enabled) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}
