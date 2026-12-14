//! 节拍器自定义预设：校验、默认模板与 JSON 编解码。
//!
//! 本模块不读写文件，也不维护内部版本号（遵守无历史包袱原则），
//! 仅负责参数边界验证与跨端统一的序列化格式。

use std::collections::HashSet;

use serde::{Deserialize, Serialize};

use crate::api::TickAccent;

/// 允许保存的自定义节拍预设数量上限。
pub const MAX_METRONOME_PRESETS: usize = 32;

/// 预设名称修剪后的最大字符数（按 Unicode 标量值计）。
pub const MAX_PRESET_NAME_CHARS: usize = 40;

/// 一条可保存的节拍器预设。
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct MetronomePreset {
    /// 稳定标识（非空且在列表内唯一）。
    pub id: String,
    /// 显示名称（1–40 字符）。
    pub name: String,
    /// 速度（30–250 BPM）。
    pub bpm: f64,
    /// 每小节拍数（1–12）。
    pub beats_per_bar: u8,
    /// 音符分母（2 | 4 | 8）。
    pub beat_unit: u8,
    /// 各拍重音型（自动对齐 `beats_per_bar`）。
    pub accents: Vec<TickAccent>,
    /// 重拍音色 id。
    pub accent_sound_id: String,
    /// 弱拍音色 id。
    pub normal_sound_id: String,
}

/// 节拍器预设校验或编解码错误。
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Error)]
pub enum MetronomePresetError {
    /// 名称为空或仅空白。
    EmptyName,
    /// 名称超过上限。
    NameTooLong,
    /// BPM 超出 30–250 或非有限数值。
    InvalidBpm,
    /// 每小节拍数不在 1–12。
    InvalidBeatsPerBar,
    /// 拍分母不是 2/4/8。
    InvalidBeatUnit,
    /// 预设条目超过 32 条上限。
    TooManyPresets,
    /// 存在空 id 或重复 id。
    DuplicateId,
    /// JSON 解析失败或结构无效。
    InvalidJson,
}

impl std::fmt::Display for MetronomePresetError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::EmptyName => write!(f, "预设名称不能为空"),
            Self::NameTooLong => write!(f, "预设名称不能超过 {MAX_PRESET_NAME_CHARS} 个字符"),
            Self::InvalidBpm => write!(f, "BPM 必须为 30–250 的有限数值"),
            Self::InvalidBeatsPerBar => write!(f, "每小节拍数必须为 1–12"),
            Self::InvalidBeatUnit => write!(f, "拍分母必须为 2、4 或 8"),
            Self::TooManyPresets => write!(f, "预设数量不能超过 {MAX_METRONOME_PRESETS} 条"),
            Self::DuplicateId => write!(f, "预设标识不能为空或重复"),
            Self::InvalidJson => write!(f, "节拍器预设 JSON 无效"),
        }
    }
}

impl std::error::Error for MetronomePresetError {}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
enum StoredAccent {
    Accent,
    Normal,
    Muted,
}

impl From<TickAccent> for StoredAccent {
    fn from(value: TickAccent) -> Self {
        match value {
            TickAccent::Accent => Self::Accent,
            TickAccent::Normal => Self::Normal,
            TickAccent::Muted => Self::Muted,
        }
    }
}

impl From<StoredAccent> for TickAccent {
    fn from(value: StoredAccent) -> Self {
        match value {
            StoredAccent::Accent => TickAccent::Accent,
            StoredAccent::Normal => TickAccent::Normal,
            StoredAccent::Muted => TickAccent::Muted,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct StoredPreset {
    id: String,
    name: String,
    bpm: f64,
    beats_per_bar: u8,
    beat_unit: u8,
    accents: Vec<StoredAccent>,
    accent_sound_id: String,
    normal_sound_id: String,
}

/// 返回 4 条实用默认节拍器预设模板。
pub fn default_metronome_presets() -> Vec<MetronomePreset> {
    vec![
        MetronomePreset {
            id: "slow_long_tone".to_string(),
            name: "长音基础 60".to_string(),
            bpm: 60.0,
            beats_per_bar: 4,
            beat_unit: 4,
            accents: vec![
                TickAccent::Accent,
                TickAccent::Normal,
                TickAccent::Normal,
                TickAccent::Normal,
            ],
            accent_sound_id: "wood_block".to_string(),
            normal_sound_id: "click".to_string(),
        },
        MetronomePreset {
            id: "waltz_96".to_string(),
            name: "三拍律动 96".to_string(),
            bpm: 96.0,
            beats_per_bar: 3,
            beat_unit: 4,
            accents: vec![TickAccent::Accent, TickAccent::Normal, TickAccent::Normal],
            accent_sound_id: "bell".to_string(),
            normal_sound_id: "click".to_string(),
        },
        MetronomePreset {
            id: "folk_6_8".to_string(),
            name: "复合六拍 108".to_string(),
            bpm: 108.0,
            beats_per_bar: 6,
            beat_unit: 8,
            accents: vec![
                TickAccent::Accent,
                TickAccent::Normal,
                TickAccent::Normal,
                TickAccent::Accent,
                TickAccent::Normal,
                TickAccent::Normal,
            ],
            accent_sound_id: "bell".to_string(),
            normal_sound_id: "wood_block".to_string(),
        },
        MetronomePreset {
            id: "allegro_132".to_string(),
            name: "快板练习 132".to_string(),
            bpm: 132.0,
            beats_per_bar: 4,
            beat_unit: 4,
            accents: vec![
                TickAccent::Accent,
                TickAccent::Normal,
                TickAccent::Normal,
                TickAccent::Normal,
            ],
            accent_sound_id: "click".to_string(),
            normal_sound_id: "beep".to_string(),
        },
    ]
}

/// 校验并规范化单条预设。
pub fn validate_metronome_preset(
    preset: MetronomePreset,
) -> Result<MetronomePreset, MetronomePresetError> {
    let id = preset.id.trim().to_string();
    if id.is_empty() {
        return Err(MetronomePresetError::DuplicateId);
    }
    let name = preset.name.trim().to_string();
    if name.is_empty() {
        return Err(MetronomePresetError::EmptyName);
    }
    if name.chars().count() > MAX_PRESET_NAME_CHARS {
        return Err(MetronomePresetError::NameTooLong);
    }
    if !preset.bpm.is_finite() || !(30.0..=250.0).contains(&preset.bpm) {
        return Err(MetronomePresetError::InvalidBpm);
    }
    if !(1..=12).contains(&preset.beats_per_bar) {
        return Err(MetronomePresetError::InvalidBeatsPerBar);
    }
    if !matches!(preset.beat_unit, 2 | 4 | 8) {
        return Err(MetronomePresetError::InvalidBeatUnit);
    }

    let target_len = preset.beats_per_bar as usize;
    let mut accents = if preset.accents.is_empty() {
        (0..target_len)
            .map(|i| {
                if i == 0 {
                    TickAccent::Accent
                } else {
                    TickAccent::Normal
                }
            })
            .collect::<Vec<_>>()
    } else {
        preset.accents
    };
    accents.resize(target_len, TickAccent::Normal);

    let accent_sound_id = if preset.accent_sound_id.trim().is_empty() {
        "bell".to_string()
    } else {
        preset.accent_sound_id.trim().to_string()
    };
    let normal_sound_id = if preset.normal_sound_id.trim().is_empty() {
        "click".to_string()
    } else {
        preset.normal_sound_id.trim().to_string()
    };

    Ok(MetronomePreset {
        id,
        name,
        bpm: preset.bpm,
        beats_per_bar: preset.beats_per_bar,
        beat_unit: preset.beat_unit,
        accents,
        accent_sound_id,
        normal_sound_id,
    })
}

fn validate_list(
    presets: Vec<MetronomePreset>,
) -> Result<Vec<MetronomePreset>, MetronomePresetError> {
    if presets.len() > MAX_METRONOME_PRESETS {
        return Err(MetronomePresetError::TooManyPresets);
    }
    let mut seen = HashSet::with_capacity(presets.len());
    let mut normalized = Vec::with_capacity(presets.len());
    for item in presets {
        let clean = validate_metronome_preset(item)?;
        if !seen.insert(clean.id.clone()) {
            return Err(MetronomePresetError::DuplicateId);
        }
        normalized.push(clean);
    }
    Ok(normalized)
}

/// 校验整套预设列表并编码为紧凑 UTF-8 JSON。
pub fn encode_metronome_presets_json(
    presets: Vec<MetronomePreset>,
) -> Result<String, MetronomePresetError> {
    let clean = validate_list(presets)?;
    let stored: Vec<StoredPreset> = clean
        .into_iter()
        .map(|p| StoredPreset {
            id: p.id,
            name: p.name,
            bpm: p.bpm,
            beats_per_bar: p.beats_per_bar,
            beat_unit: p.beat_unit,
            accents: p.accents.into_iter().map(StoredAccent::from).collect(),
            accent_sound_id: p.accent_sound_id,
            normal_sound_id: p.normal_sound_id,
        })
        .collect();
    serde_json::to_string(&stored).map_err(|_| MetronomePresetError::InvalidJson)
}

/// 解析并严格校验预设列表 JSON。
pub fn decode_metronome_presets_json(
    json: &str,
) -> Result<Vec<MetronomePreset>, MetronomePresetError> {
    let parsed: Vec<StoredPreset> =
        serde_json::from_str(json).map_err(|_| MetronomePresetError::InvalidJson)?;
    let converted = parsed
        .into_iter()
        .map(|s| MetronomePreset {
            id: s.id,
            name: s.name,
            bpm: s.bpm,
            beats_per_bar: s.beats_per_bar,
            beat_unit: s.beat_unit,
            accents: s.accents.into_iter().map(TickAccent::from).collect(),
            accent_sound_id: s.accent_sound_id,
            normal_sound_id: s.normal_sound_id,
        })
        .collect();
    validate_list(converted)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defaults_encode_and_decode_roundtrip() {
        let defaults = default_metronome_presets();
        assert_eq!(defaults.len(), 4);
        let json = encode_metronome_presets_json(defaults.clone()).unwrap();
        let decoded = decode_metronome_presets_json(&json).unwrap();
        assert_eq!(decoded, defaults);
    }

    #[test]
    fn rejects_invalid_fields_duplicates_and_overflow() {
        let mut p = default_metronome_presets().remove(0);
        p.name = "   ".to_string();
        assert_eq!(
            validate_metronome_preset(p.clone()),
            Err(MetronomePresetError::EmptyName)
        );

        p.name = "a".repeat(MAX_PRESET_NAME_CHARS + 1);
        assert_eq!(
            validate_metronome_preset(p.clone()),
            Err(MetronomePresetError::NameTooLong)
        );

        p.name = "有效".to_string();
        p.bpm = 29.0;
        assert_eq!(
            validate_metronome_preset(p.clone()),
            Err(MetronomePresetError::InvalidBpm)
        );

        p.bpm = 120.0;
        p.beat_unit = 16;
        assert_eq!(
            validate_metronome_preset(p.clone()),
            Err(MetronomePresetError::InvalidBeatUnit)
        );

        p.beat_unit = 4;
        assert_eq!(
            encode_metronome_presets_json(vec![p.clone(), p.clone()]),
            Err(MetronomePresetError::DuplicateId)
        );

        let too_many: Vec<MetronomePreset> = (0..=MAX_METRONOME_PRESETS)
            .map(|i| MetronomePreset {
                id: format!("id_{i}"),
                ..p.clone()
            })
            .collect();
        assert_eq!(
            encode_metronome_presets_json(too_many),
            Err(MetronomePresetError::TooManyPresets)
        );
    }

    #[test]
    fn decode_rejects_corrupt_json_and_non_finite_bpm() {
        assert_eq!(
            decode_metronome_presets_json("not json"),
            Err(MetronomePresetError::InvalidJson)
        );
        let bad_bpm = r#"[{"id":"a","name":"Test","bpm":999,"beats_per_bar":4,"beat_unit":4,"accents":[],"accent_sound_id":"bell","normal_sound_id":"click"}]"#;
        assert_eq!(
            decode_metronome_presets_json(bad_bpm),
            Err(MetronomePresetError::InvalidBpm)
        );
    }
}
