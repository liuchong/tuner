package com.liuchong.tunar.ui.tuner

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.liuchong.tunar.data.SettingsRepository
import com.liuchong.tunar.ui.theme.LocalLumenColors
import com.liuchong.tunar.ui.theme.TunarSpacing
import com.liuchong.tunar.ui.theme.TunarTypography
import uniffi.tunar_core.KeyMode
import uniffi.tunar_core.ModeKind

/**
 * 调性选择面板内容（design-system v4 §6.3 浮动展开面板的内容部分）：
 * 标题 + 12 主音两行六列网格 + 调式 chips（大调/小调/宫/商/角/徵/羽）。
 */
@Composable
fun KeySelectorPanel(
    currentKey: KeyMode,
    onSelect: (KeyMode) -> Unit,
    chineseModesUnlocked: Boolean = true,
    onRequireChinesePro: () -> Unit = {},
) {
    val colors = LocalLumenColors.current
    Column(modifier = Modifier.padding(TunarSpacing.lg)) {
        Text(
            "调性",
            style = MaterialTheme.typography.titleLarge,
            color = colors.inkPrimary,
        )
        Text(
            "相同音名在不同调性下显示不同唱名",
            style = TunarTypography.caption,
            color = colors.inkSecondary,
        )
        Spacer(modifier = Modifier.height(TunarSpacing.md))

        // 主音网格：6 × 2
        val tonicPc = currentKey.tonicPc.toInt()
        for (row in 0..1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(TunarSpacing.sm),
            ) {
                for (col in 0..5) {
                    val pc = row * 6 + col
                    val selected = pc == tonicPc
                    Surface(
                        onClick = { onSelect(KeyMode(pc.toUByte(), currentKey.mode)) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) colors.accent else colors.bgSurface,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = SettingsRepository.TONIC_LABELS[pc],
                            style = TunarTypography.label,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) colors.bgCanvas else colors.inkPrimary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(TunarSpacing.sm))
        }

        Spacer(modifier = Modifier.height(TunarSpacing.xs))

        // 调式行（design-system §6.3 顺序）
        val modeOrder = listOf(
            ModeKind.MAJOR, ModeKind.MINOR,
            ModeKind.GONG, ModeKind.SHANG, ModeKind.JUE,
            ModeKind.ZHI, ModeKind.YU,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(TunarSpacing.sm),
        ) {
            modeOrder.forEach { mode ->
                val isPentatonic = mode != ModeKind.MAJOR && mode != ModeKind.MINOR
                val locked = isPentatonic && !chineseModesUnlocked
                FilterChip(
                    selected = mode == currentKey.mode,
                    onClick = {
                        if (locked) onRequireChinesePro()
                        else onSelect(KeyMode(currentKey.tonicPc, mode))
                    },
                    label = {
                        Text(
                            if (locked) "${SettingsRepository.modeLabel(mode)} · PRO"
                            else SettingsRepository.modeLabel(mode),
                        )
                    },
                )
            }
        }
        Spacer(modifier = Modifier.height(TunarSpacing.xs))
    }
}

/**
 * 律制选择面板内容（PRO 模式，design-system §6.9）：12 / 19 / 24 / 31 平均律。
 */
@Composable
fun TemperamentSelectorPanel(
    current: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = LocalLumenColors.current
    Column(modifier = Modifier.padding(TunarSpacing.lg)) {
        Text(
            "律制",
            style = MaterialTheme.typography.titleLarge,
            color = colors.inkPrimary,
        )
        Text(
            "N 平均律（以 A4 为参考的级进网格）",
            style = TunarTypography.caption,
            color = colors.inkSecondary,
        )
        Spacer(modifier = Modifier.height(TunarSpacing.md))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(TunarSpacing.sm),
        ) {
            SettingsRepository.TEMPERAMENT_DIVISIONS.forEach { n ->
                val selected = n == current
                Surface(
                    onClick = { onSelect(n) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) colors.accent else colors.bgSurface,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "$n-TET",
                        style = TunarTypography.label,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) colors.bgCanvas else colors.inkPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(TunarSpacing.xs))
    }
}
