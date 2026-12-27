//! 商业化 Pro 权益目录、归属判定与 24 小时激励试用评估。
//!
//! 所有端（Android / iOS / macOS）共用同一套权益规则，原生层不重复编码。

/// 受 Pro 门控的功能模块。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, uniffi::Enum)]
pub enum ProFeature {
    /// 19 / 24 / 31 平均律与律制偏差读数。
    MicrotonalTemperament,
    /// 宫商角徵羽传统五声唱名体系。
    ChineseSolfege,
    /// 高级环境输入档位、响应模式、断音保持与环境校准。
    AdvancedInputPolicy,
    /// 弦乐器进阶变体定弦（Drop D/C、Open G/D、紧五弦、慢角、清商等）。
    AlternateStringTunings,
    /// 管乐器进阶调性、孔制切换、十二音详情与全档筒音转调。
    WindFullLibrary,
    /// 完整练音测量会话、逐帧回看、选区统计与 JSON/CSV 导入导出。
    PracticeWorkspace,
    /// 全频宽谱与最多 8 组命名频谱快照叠加对比。
    ProfessionalSpectrum,
    /// 节拍器全部 12 种程序化合成音色。
    MetronomeFullSounds,
    /// 节拍器自定义预设保存与管理。
    MetronomePresets,
    /// 参考音柔和泛音音色、独立音量调节与纯律/三分损益音程比例。
    ReferenceTonePro,
}

/// 当前用户的商业化权益等级。
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum EntitlementTier {
    /// 免费版（含克制广告，核心调音/基础乐器/基础节拍器可用）。
    Free,
    /// 24 小时激励广告解锁的完整 Pro 试用期。
    Trial,
    /// 一次性买断永久 Pro。
    LifetimePro,
}

/// 实时计算得到的用户权益状态快照。
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct EntitlementState {
    /// 当前等级。
    pub tier: EntitlementTier,
    /// 是否已买断永久 Pro。
    pub lifetime_unlocked: bool,
    /// 试用过期时间戳（Unix epoch 秒）。
    pub trial_expires_at_epoch_secs: Option<u64>,
    /// 距试用到期的剩余秒数（仅 `Trial` 时 > 0）。
    pub remaining_trial_seconds: u64,
    /// 是否允许展示商业广告（仅 `Free` 时为 true）。
    pub ads_enabled: bool,
}

/// 单项 Pro 权益的中英双语说明目录项。
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct ProFeatureSpec {
    /// 对应枚举。
    pub feature: ProFeature,
    /// 稳定字符串标识。
    pub id: String,
    /// 所属模块分类 id。
    pub category: String,
    /// 中文标题。
    pub title_zh: String,
    /// 英文标题。
    pub title_en: String,
    /// 免费版边界中文说明。
    pub free_summary_zh: String,
    /// 免费版边界英文说明。
    pub free_summary_en: String,
    /// Pro 版权益中文说明。
    pub pro_summary_zh: String,
    /// Pro 版权益英文说明。
    pub pro_summary_en: String,
}

/// 单次激励视频解锁的试用时长（24 小时 = 86,400 秒）。
pub const REWARDED_TRIAL_DURATION_SECS: u64 = 86_400;

/// 连续续期允许的最长试用提前窗口（7 天 = 604,800 秒）。
pub const MAX_TRIAL_WINDOW_SECS: u64 = 7 * REWARDED_TRIAL_DURATION_SECS;

/// 全部 Pro 权益条目按推荐展示顺序排列。
pub const ALL_PRO_FEATURES: [ProFeature; 10] = [
    ProFeature::PracticeWorkspace,
    ProFeature::ProfessionalSpectrum,
    ProFeature::WindFullLibrary,
    ProFeature::AlternateStringTunings,
    ProFeature::ReferenceTonePro,
    ProFeature::MetronomePresets,
    ProFeature::MetronomeFullSounds,
    ProFeature::MicrotonalTemperament,
    ProFeature::ChineseSolfege,
    ProFeature::AdvancedInputPolicy,
];

/// 根据永久买断标记、试用过期时间戳和当前时间评估权益状态。
pub fn evaluate_entitlement(
    lifetime_unlocked: bool,
    trial_expires_at_epoch_secs: Option<u64>,
    now_epoch_secs: u64,
) -> EntitlementState {
    if lifetime_unlocked {
        return EntitlementState {
            tier: EntitlementTier::LifetimePro,
            lifetime_unlocked: true,
            trial_expires_at_epoch_secs,
            remaining_trial_seconds: 0,
            ads_enabled: false,
        };
    }

    if let Some(expires_at) = trial_expires_at_epoch_secs
        && expires_at > now_epoch_secs
    {
        let remaining = expires_at
            .saturating_sub(now_epoch_secs)
            .min(MAX_TRIAL_WINDOW_SECS);
        return EntitlementState {
            tier: EntitlementTier::Trial,
            lifetime_unlocked: false,
            trial_expires_at_epoch_secs: Some(expires_at),
            remaining_trial_seconds: remaining,
            ads_enabled: false,
        };
    }

    EntitlementState {
        tier: EntitlementTier::Free,
        lifetime_unlocked: false,
        trial_expires_at_epoch_secs,
        remaining_trial_seconds: 0,
        ads_enabled: true,
    }
}

/// 计算授予一次激励试用后的新过期时间戳（Unix epoch 秒）。
///
/// - 传入 `duration_secs == 0` 时默认取 `REWARDED_TRIAL_DURATION_SECS`（24 小时）；
/// - 有效单次增量被限制在 `1..=REWARDED_TRIAL_DURATION_SECS`；
/// - 续期从 `max(now, current_expires_at)` 开始顺延，且封顶 `now + MAX_TRIAL_WINDOW_SECS`（7 天）。
pub fn grant_rewarded_trial(
    current_expires_at_epoch_secs: Option<u64>,
    now_epoch_secs: u64,
    duration_secs: u64,
) -> u64 {
    let step = if duration_secs == 0 {
        REWARDED_TRIAL_DURATION_SECS
    } else {
        duration_secs.min(REWARDED_TRIAL_DURATION_SECS)
    };
    let base = match current_expires_at_epoch_secs {
        Some(existing) if existing > now_epoch_secs => existing,
        _ => now_epoch_secs,
    };
    let cap = now_epoch_secs.saturating_add(MAX_TRIAL_WINDOW_SECS);
    base.saturating_add(step).min(cap)
}

/// 判断给定权益状态是否解锁指定功能。
pub fn is_feature_unlocked(state: EntitlementState, _feature: ProFeature) -> bool {
    state.tier != EntitlementTier::Free
}

/// 判定弦乐器定弦是否属于 Pro 权益。
///
/// 免费版仅开放吉他标准调弦、尤克里里标准定弦、古琴正调。
pub fn is_string_tuning_pro(instrument_id: &str, tuning_id: &str) -> bool {
    !matches!(
        (instrument_id, tuning_id),
        ("guitar", "standard") | ("ukulele", "standard") | ("guqin", "zhengdiao")
    )
}

/// 判定管乐器型号/孔制是否属于 Pro 权益。
///
/// 免费版仅开放洞箫 G 调 8 孔、竹笛 D 调曲笛、尺八 1.8 寸。
pub fn is_wind_variant_pro(instrument_id: &str, variant_id: &str) -> bool {
    !matches!(
        (instrument_id, variant_id),
        ("dongxiao", "g_xiao_x8")
            | ("zhudi", "d_qudi_d6")
            | ("shakuhachi", "shaku_1_8")
            | ("ocarina", "ocarina_ac")
            | ("xun", "xun_ad")
    )
}

/// 判定节拍器音色是否属于 Pro 权益。
///
/// 免费版开放 4 种最常用基础音色：`click`、`bell`、`wood_block`、`beep`（大小写与驼峰/下划线兼容）。
pub fn is_metronome_sound_pro(sound_id: &str) -> bool {
    let mut normalized = String::with_capacity(sound_id.len());
    for ch in sound_id.trim().chars() {
        if ch != '_' && ch != '-' && !ch.is_whitespace() {
            for lower in ch.to_lowercase() {
                normalized.push(lower);
            }
        }
    }
    !matches!(normalized.as_str(), "click" | "bell" | "woodblock" | "beep")
}

/// 返回指定 `ProFeature` 的双语目录条目。
pub fn feature_spec(feature: ProFeature) -> ProFeatureSpec {
    match feature {
        ProFeature::PracticeWorkspace => ProFeatureSpec {
            feature,
            id: "practice_workspace".to_string(),
            category: "practice".to_string(),
            title_zh: "练音测量工作站".to_string(),
            title_en: "Practice Measurement Workspace".to_string(),
            free_summary_zh: "实时目标锁定与当前读数".to_string(),
            free_summary_en: "Live target locking and readout".to_string(),
            pro_summary_zh: "完整长音轨迹录制、逐帧回看、准音率统计与 JSON/CSV 导出".to_string(),
            pro_summary_en: "Full session recording, frame review, interval stats, and JSON/CSV export".to_string(),
        },
        ProFeature::ProfessionalSpectrum => ProFeatureSpec {
            feature,
            id: "professional_spectrum".to_string(),
            category: "analysis".to_string(),
            title_zh: "专业频谱快照与全频宽谱".to_string(),
            title_en: "Spectrum Snapshots & Wide-Band View".to_string(),
            free_summary_zh: "乐音频段（60–2400Hz）实时分析".to_string(),
            free_summary_en: "Live musical spectrum (60–2400 Hz)".to_string(),
            pro_summary_zh: "20Hz–20kHz 全频分析与最多 8 组命名频谱快照叠加对比".to_string(),
            pro_summary_en: "20 Hz–20 kHz wide-band view and up to 8 named comparison snapshots".to_string(),
        },
        ProFeature::WindFullLibrary => ProFeatureSpec {
            feature,
            id: "wind_full_library".to_string(),
            category: "instruments".to_string(),
            title_zh: "管乐全调性、十二音与转调".to_string(),
            title_en: "Full Wind Keys, Chromatic & Transposition".to_string(),
            free_summary_zh: "洞箫 G 调 8 孔 / D 调曲笛 / 尺八 1.8 寸基础七声".to_string(),
            free_summary_en: "G 8-hole Xiao, D Qudi, and 1.8 Shakuhachi diatonic chart".to_string(),
            pro_summary_zh: "6/8 孔切换、五调竹笛、尺八全尺寸、十二音详情与全档筒音转调".to_string(),
            pro_summary_en: "6/8-hole switches, all Zhudi/Shakuhachi keys, 12-tone detail, and full tube transposition".to_string(),
        },
        ProFeature::AlternateStringTunings => ProFeatureSpec {
            feature,
            id: "alternate_string_tunings".to_string(),
            category: "instruments".to_string(),
            title_zh: "弦乐进阶变体与古琴外调".to_string(),
            title_en: "Alternate String & Guqin Tunings".to_string(),
            free_summary_zh: "吉他 / 尤克里里标准调弦与古琴正调".to_string(),
            free_summary_en: "Standard Guitar/Ukulele and Guqin Orthodox tuning".to_string(),
            pro_summary_zh: "Drop D/C、Open G/D、DADGAD 及古琴紧五弦/慢角/清商/无射/慢商等全套定弦".to_string(),
            pro_summary_en: "Drop D/C, Open G/D, DADGAD, and full traditional Guqin alternate tunings".to_string(),
        },
        ProFeature::ReferenceTonePro => ProFeatureSpec {
            feature,
            id: "reference_tone_pro".to_string(),
            category: "tuner".to_string(),
            title_zh: "音叉音色、音量与纯律音程".to_string(),
            title_en: "Reference Timbre, Volume & Interval Ratios".to_string(),
            free_summary_zh: "纯正弦音叉（默认固定音量）".to_string(),
            free_summary_en: "Pure sine tuning fork at default volume".to_string(),
            pro_summary_zh: "柔和泛音音色、独立音量调节与纯律/三分损益音程比例参考".to_string(),
            pro_summary_en: "Warm-harmonic timbre, volume slider, and Just Intonation / Pythagorean intervals".to_string(),
        },
        ProFeature::MetronomePresets => ProFeatureSpec {
            feature,
            id: "metronome_presets".to_string(),
            category: "metronome".to_string(),
            title_zh: "节拍器自定义预设库".to_string(),
            title_en: "Custom Metronome Presets".to_string(),
            free_summary_zh: "单次节拍参数调节与内置模板预览".to_string(),
            free_summary_en: "Manual tempo/meter control and built-in template preview".to_string(),
            pro_summary_zh: "保存、应用与管理最多 32 组自定义节拍曲目预设".to_string(),
            pro_summary_en: "Save, apply, and manage up to 32 custom metronome presets".to_string(),
        },
        ProFeature::MetronomeFullSounds => ProFeatureSpec {
            feature,
            id: "metronome_full_sounds".to_string(),
            category: "metronome".to_string(),
            title_zh: "节拍器全套 12 种音色".to_string(),
            title_en: "All 12 Metronome Timbres".to_string(),
            free_summary_zh: "4 种基础常用音色（机械节拍/铃声/木块/电子滴声）".to_string(),
            free_summary_en: "4 core timbres (Mechanical, Bell, Wood Block, Beep)".to_string(),
            pro_summary_zh: "解锁拍板、边鼓、小鼓、牛铃、踩镲、拍手、沙锤、低鼓全部音色".to_string(),
            pro_summary_en: "Unlock Claves, Rimshot, Snare, Cowbell, Hi-hat, Clap, Shaker, and Kick".to_string(),
        },
        ProFeature::MicrotonalTemperament => ProFeatureSpec {
            feature,
            id: "microtonal_temperament".to_string(),
            category: "tuner".to_string(),
            title_zh: "微分音律制（19/24/31-TET）".to_string(),
            title_en: "Microtonal Temperaments (19/24/31-TET)".to_string(),
            free_summary_zh: "标准 12 平均律".to_string(),
            free_summary_en: "Standard 12-TET".to_string(),
            pro_summary_zh: "启用 19 / 24 / 31 平均律与实时律制偏差读数".to_string(),
            pro_summary_en: "Enable 19 / 24 / 31 equal temperaments with live step deviation".to_string(),
        },
        ProFeature::ChineseSolfege => ProFeatureSpec {
            feature,
            id: "chinese_solfege".to_string(),
            category: "tuner".to_string(),
            title_zh: "宫商角徵羽传统唱名".to_string(),
            title_en: "Traditional Chinese Pentatonic Solfège".to_string(),
            free_summary_zh: "固定 Do / 首调 Do / 简谱数字".to_string(),
            free_summary_en: "Fixed Do / Movable Do / Numbered".to_string(),
            pro_summary_zh: "完整宫商角徵羽唱名及偏音标注（清角/变宫/闰等）".to_string(),
            pro_summary_en: "Full Gong/Shang/Jue/Zhi/Yu naming with traditional chromatic annotations".to_string(),
        },
        ProFeature::AdvancedInputPolicy => ProFeatureSpec {
            feature,
            id: "advanced_input_policy".to_string(),
            category: "settings".to_string(),
            title_zh: "高级输入门限与环境校准".to_string(),
            title_en: "Advanced Input Gate & Ambient Calibration".to_string(),
            free_summary_zh: "默认通用均衡识别策略".to_string(),
            free_summary_en: "Default General / Balanced input policy".to_string(),
            pro_summary_zh: "轻声/较吵场景、迅速/平稳响应、保持时长、手动门限与一键环境底噪测量".to_string(),
            pro_summary_en: "Soft/Noisy profiles, Fast/Steady smoothing, hold duration, manual gate, and ambient calibration".to_string(),
        },
    }
}

/// 列出全部 10 项 Pro 权益双语目录。
pub fn list_pro_features() -> Vec<ProFeatureSpec> {
    ALL_PRO_FEATURES.iter().copied().map(feature_spec).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn entitlement_transitions_cover_free_trial_and_lifetime() {
        let free = evaluate_entitlement(false, None, 1_000);
        assert_eq!(free.tier, EntitlementTier::Free);
        assert!(free.ads_enabled);
        assert_eq!(free.remaining_trial_seconds, 0);
        assert!(!is_feature_unlocked(free, ProFeature::PracticeWorkspace));

        let expires = grant_rewarded_trial(None, 1_000, REWARDED_TRIAL_DURATION_SECS);
        assert_eq!(expires, 87_400);
        let trial = evaluate_entitlement(false, Some(expires), 2_000);
        assert_eq!(trial.tier, EntitlementTier::Trial);
        assert!(!trial.ads_enabled);
        assert_eq!(trial.remaining_trial_seconds, 85_400);
        assert!(is_feature_unlocked(trial, ProFeature::PracticeWorkspace));

        let expired = evaluate_entitlement(false, Some(expires), 87_400);
        assert_eq!(expired.tier, EntitlementTier::Free);
        assert!(expired.ads_enabled);

        let lifetime = evaluate_entitlement(true, Some(expires), 999_999);
        assert_eq!(lifetime.tier, EntitlementTier::LifetimePro);
        assert!(!lifetime.ads_enabled);
        assert_eq!(lifetime.remaining_trial_seconds, 0);
        assert!(is_feature_unlocked(lifetime, ProFeature::MetronomePresets));
    }

    #[test]
    fn grant_rewarded_trial_stacks_and_caps_at_seven_days() {
        let mut exp = grant_rewarded_trial(None, 1_000, 0);
        assert_eq!(exp, 1_000 + REWARDED_TRIAL_DURATION_SECS);

        for _ in 0..10 {
            exp = grant_rewarded_trial(Some(exp), 1_000, REWARDED_TRIAL_DURATION_SECS);
        }
        assert_eq!(exp, 1_000 + MAX_TRIAL_WINDOW_SECS);
    }

    #[test]
    fn gating_helpers_match_free_defaults() {
        assert!(!is_string_tuning_pro("guitar", "standard"));
        assert!(is_string_tuning_pro("guitar", "drop_d"));
        assert!(!is_string_tuning_pro("guqin", "zhengdiao"));
        assert!(is_string_tuning_pro("guqin", "qingshang"));

        assert!(!is_wind_variant_pro("dongxiao", "g_xiao_x8"));
        assert!(is_wind_variant_pro("dongxiao", "g_xiao_x6"));
        assert!(!is_wind_variant_pro("zhudi", "d_qudi_d6"));
        assert!(is_wind_variant_pro("zhudi", "g_bangdi_d6"));
        assert!(!is_wind_variant_pro("shakuhachi", "shaku_1_8"));
        assert!(is_wind_variant_pro("shakuhachi", "shaku_2_4"));

        assert!(!is_metronome_sound_pro("bell"));
        assert!(!is_metronome_sound_pro("click"));
        assert!(!is_metronome_sound_pro("woodBlock"));
        assert!(!is_metronome_sound_pro("WOOD_BLOCK"));
        assert!(!is_metronome_sound_pro("beep"));
        assert!(is_metronome_sound_pro("cowbell"));
        assert!(is_metronome_sound_pro("rimshot"));
    }

    #[test]
    fn pro_feature_catalog_contains_all_ten_unique_items() {
        let list = list_pro_features();
        assert_eq!(list.len(), 10);
        for (i, item) in list.iter().enumerate() {
            assert!(!item.id.is_empty());
            assert!(!item.title_zh.is_empty());
            assert!(!item.title_en.is_empty());
            assert!(list[i + 1..].iter().all(|other| other.id != item.id));
        }
    }
}
