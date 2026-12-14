//! 当前 A4 校准和平均律对应的固定音高表、双音色与音程比例参考。

use crate::note;

/// 固定音高下限（Hz）。
pub const MIN_FREQUENCY_HZ: f64 = 80.0;
/// 固定音高上限（Hz）。
pub const MAX_FREQUENCY_HZ: f64 = 1500.0;

/// 参考音发声音色。
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum ReferenceTimbre {
    /// 纯正弦波（标准校音）。
    PureSine,
    /// 柔和泛音（增强手机扬声器低音可听度）。
    WarmHarmonic,
}

/// 计算后的参考音抗混叠谐波增益配置。
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ReferenceToneProfile {
    /// 目标基频（Hz）。
    pub frequency_hz: f64,
    /// 音色类别。
    pub timbre: ReferenceTimbre,
    /// 钳制后的用户音量（0.05..=1.0）。
    pub volume: f32,
    /// 归一化并过滤混叠后的各次谐波增益（索引 0 为基频）。
    pub harmonic_gains: Vec<f32>,
}

/// 音程比例体系。
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum IntervalRatioSet {
    /// 纯律（Just Intonation）。
    JustIntonation,
    /// 三分损益五声音阶。
    PythagoreanPentatonic,
}

/// 一条音程比例参考项。
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct IntervalReference {
    /// 稳定 id。
    pub id: String,
    /// 中文音程名。
    pub label_zh: String,
    /// 英文音程名。
    pub label_en: String,
    /// 比例字符串（如 `"3:2"`）。
    pub ratio_label: String,
    /// 分子。
    pub numerator: u32,
    /// 分母。
    pub denominator: u32,
    /// 实际目标频率（Hz）。
    pub frequency_hz: f64,
    /// 最近 12-TET 音名。
    pub nearest_note_name: String,
    /// 相对十二平均律的音分差（正为偏高、负为偏低）。
    pub cents_vs_12tet: f64,
}

/// core 内部固定音高数据。
#[derive(Debug, Clone, PartialEq)]
pub struct ReferenceToneInfo {
    /// 相对 A4 的平均律步数。
    pub step_from_a4: i32,
    /// 固定频率（Hz）。
    pub frequency_hz: f64,
    /// 平均律等分数。
    pub temperament: u8,
    /// 最近 12 平均律音名。
    pub note_name: String,
    /// 相对最近 12 平均律音名的音分差。
    pub cents_from_note: f64,
}

/// 生成 80–1500Hz 内、按频率升序的固定音高表。
pub fn list(a4_hz: f64, temperament: u8) -> Vec<ReferenceToneInfo> {
    let a4 = a4_hz.clamp(note::A4_MIN, note::A4_MAX);
    let divisions = note::temperament_or_default(temperament);
    let div = f64::from(divisions);
    let first = (div * (MIN_FREQUENCY_HZ / a4).log2()).ceil() as i32;
    let last = (div * (MAX_FREQUENCY_HZ / a4).log2()).floor() as i32;
    let capacity = last.saturating_sub(first).saturating_add(1) as usize;
    let mut tones = Vec::with_capacity(capacity);
    for step in first..=last {
        let frequency_hz = a4 * 2.0_f64.powf(f64::from(step) / div);
        let Some(info) = note::analyze(frequency_hz, a4) else {
            continue;
        };
        tones.push(ReferenceToneInfo {
            step_from_a4: step,
            frequency_hz,
            temperament: divisions,
            note_name: info.name().to_string(),
            cents_from_note: info.cents_off,
        });
    }
    tones
}

/// 按音色、采样率与音量计算安全无削波的参考音谐波增益向量。
pub fn reference_tone_profile(
    frequency_hz: f64,
    sample_rate: f64,
    timbre: ReferenceTimbre,
    volume: f32,
) -> ReferenceToneProfile {
    let clamped_volume = if volume.is_finite() {
        volume.clamp(0.05, 1.0)
    } else {
        0.65
    };
    if !frequency_hz.is_finite()
        || frequency_hz <= 0.0
        || !sample_rate.is_finite()
        || sample_rate <= 0.0
    {
        return ReferenceToneProfile {
            frequency_hz: 0.0,
            timbre,
            volume: clamped_volume,
            harmonic_gains: Vec::new(),
        };
    }

    const PEAK_LIMIT: f64 = 0.72;
    const WARM_WEIGHTS: [f64; 4] = [1.0, 0.42, 0.20, 0.08];
    let nyquist_limit = sample_rate * 0.45;
    let base_weights: &[f64] = match timbre {
        ReferenceTimbre::PureSine => &[1.0],
        ReferenceTimbre::WarmHarmonic => &WARM_WEIGHTS,
    };

    let mut kept = Vec::with_capacity(base_weights.len());
    for (idx, &weight) in base_weights.iter().enumerate() {
        let harmonic = (idx + 1) as f64;
        if frequency_hz * harmonic < nyquist_limit {
            kept.push(weight);
        }
    }
    if kept.is_empty() && frequency_hz < nyquist_limit {
        kept.push(1.0);
    }

    let weight_sum: f64 = kept.iter().sum();
    let scale = if weight_sum > 0.0 {
        (PEAK_LIMIT * f64::from(clamped_volume)) / weight_sum
    } else {
        0.0
    };
    let harmonic_gains = kept.into_iter().map(|w| (w * scale) as f32).collect();

    ReferenceToneProfile {
        frequency_hz,
        timbre,
        volume: clamped_volume,
        harmonic_gains,
    }
}

struct IntervalSpec {
    id: &'static str,
    label_zh: &'static str,
    label_en: &'static str,
    numerator: u32,
    denominator: u32,
}

const JUST_INTERVALS: [IntervalSpec; 9] = [
    IntervalSpec {
        id: "unison",
        label_zh: "同度 (主音)",
        label_en: "Unison",
        numerator: 1,
        denominator: 1,
    },
    IntervalSpec {
        id: "major_second",
        label_zh: "大二度",
        label_en: "Major 2nd",
        numerator: 9,
        denominator: 8,
    },
    IntervalSpec {
        id: "minor_third",
        label_zh: "小三度",
        label_en: "Minor 3rd",
        numerator: 6,
        denominator: 5,
    },
    IntervalSpec {
        id: "major_third",
        label_zh: "纯律大三度",
        label_en: "Just Major 3rd",
        numerator: 5,
        denominator: 4,
    },
    IntervalSpec {
        id: "perfect_fourth",
        label_zh: "纯四度",
        label_en: "Perfect 4th",
        numerator: 4,
        denominator: 3,
    },
    IntervalSpec {
        id: "perfect_fifth",
        label_zh: "纯五度",
        label_en: "Perfect 5th",
        numerator: 3,
        denominator: 2,
    },
    IntervalSpec {
        id: "major_sixth",
        label_zh: "纯律大六度",
        label_en: "Just Major 6th",
        numerator: 5,
        denominator: 3,
    },
    IntervalSpec {
        id: "major_seventh",
        label_zh: "纯律大七度",
        label_en: "Just Major 7th",
        numerator: 15,
        denominator: 8,
    },
    IntervalSpec {
        id: "octave",
        label_zh: "纯八度",
        label_en: "Octave",
        numerator: 2,
        denominator: 1,
    },
];

const PYTHAGOREAN_PENTATONIC_INTERVALS: [IntervalSpec; 6] = [
    IntervalSpec {
        id: "gong",
        label_zh: "宫 (主音)",
        label_en: "Gong (1)",
        numerator: 1,
        denominator: 1,
    },
    IntervalSpec {
        id: "shang",
        label_zh: "商 (三分损益)",
        label_en: "Shang (2)",
        numerator: 9,
        denominator: 8,
    },
    IntervalSpec {
        id: "jue",
        label_zh: "角 (三分损益)",
        label_en: "Jue (3)",
        numerator: 81,
        denominator: 64,
    },
    IntervalSpec {
        id: "zhi",
        label_zh: "徵 (三分损益)",
        label_en: "Zhi (5)",
        numerator: 3,
        denominator: 2,
    },
    IntervalSpec {
        id: "yu",
        label_zh: "羽 (三分损益)",
        label_en: "Yu (6)",
        numerator: 27,
        denominator: 16,
    },
    IntervalSpec {
        id: "qing_gong",
        label_zh: "清宫 (高八度)",
        label_en: "Octave (1')",
        numerator: 2,
        denominator: 1,
    },
];

/// 根据根音频率与音程比例体系生成音程参考表。
pub fn list_interval_references(
    root_hz: f64,
    a4_hz: f64,
    ratio_set: IntervalRatioSet,
) -> Vec<IntervalReference> {
    if !root_hz.is_finite() || !(40.0..=2000.0).contains(&root_hz) {
        return Vec::new();
    }
    let a4 = if a4_hz.is_finite() {
        a4_hz.clamp(note::A4_MIN, note::A4_MAX)
    } else {
        note::A4_DEFAULT
    };
    let specs: &[IntervalSpec] = match ratio_set {
        IntervalRatioSet::JustIntonation => &JUST_INTERVALS,
        IntervalRatioSet::PythagoreanPentatonic => &PYTHAGOREAN_PENTATONIC_INTERVALS,
    };

    specs
        .iter()
        .map(|spec| {
            let ratio = f64::from(spec.numerator) / f64::from(spec.denominator);
            let frequency_hz = root_hz * ratio;
            let interval_cents = 1200.0 * ratio.log2();
            let nearest_semitones = (interval_cents / 100.0).round();
            let cents_vs_12tet = interval_cents - nearest_semitones * 100.0;
            let nearest_note_name = note::analyze(frequency_hz, a4)
                .map(|info| info.name().to_string())
                .unwrap_or_default();
            IntervalReference {
                id: spec.id.to_string(),
                label_zh: spec.label_zh.to_string(),
                label_en: spec.label_en.to_string(),
                ratio_label: format!("{}:{}", spec.numerator, spec.denominator),
                numerator: spec.numerator,
                denominator: spec.denominator,
                frequency_hz,
                nearest_note_name,
                cents_vs_12tet,
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_supported_temperament_is_sorted_and_bounded() {
        for temperament in note::TEMPERAMENT_DIVISIONS {
            let tones = list(440.0, temperament);
            assert!(!tones.is_empty());
            assert!(tones.iter().all(|tone| {
                (MIN_FREQUENCY_HZ..=MAX_FREQUENCY_HZ).contains(&tone.frequency_hz)
                    && tone.temperament == temperament
            }));
            assert!(
                tones
                    .windows(2)
                    .all(|pair| pair[0].frequency_hz < pair[1].frequency_hz)
            );
        }
    }

    #[test]
    fn reference_tone_profile_prevents_aliasing_and_clipping() {
        let warm = reference_tone_profile(440.0, 44_100.0, ReferenceTimbre::WarmHarmonic, 1.0);
        assert_eq!(warm.harmonic_gains.len(), 4);
        let peak_sum: f32 = warm.harmonic_gains.iter().sum();
        assert!(peak_sum <= 0.721);

        let high = reference_tone_profile(8_000.0, 44_100.0, ReferenceTimbre::WarmHarmonic, 1.0);
        // 8000*2 = 16000 < 19845, 8000*3 = 24000 >= 19845
        assert_eq!(high.harmonic_gains.len(), 2);
        let high_sum: f32 = high.harmonic_gains.iter().sum();
        assert!(high_sum <= 0.721);

        let low_vol = reference_tone_profile(440.0, 48_000.0, ReferenceTimbre::PureSine, -5.0);
        assert!((low_vol.volume - 0.05).abs() < 1e-6);
    }

    #[test]
    fn interval_references_match_acoustic_ratios_and_cents_vs_12tet() {
        let just = list_interval_references(440.0, 440.0, IntervalRatioSet::JustIntonation);
        assert_eq!(just.len(), 9);
        let m3 = just.iter().find(|r| r.id == "major_third").unwrap();
        assert!((m3.frequency_hz - 550.0).abs() < 1e-9);
        // 纯律大三度 5:4 比十二平均律低约 13.686 cents
        assert!((m3.cents_vs_12tet + 13.686).abs() < 0.01);

        let p5 = just.iter().find(|r| r.id == "perfect_fifth").unwrap();
        assert!((p5.frequency_hz - 660.0).abs() < 1e-9);
        // 纯五度 3:2 比十二平均律高约 1.955 cents
        assert!((p5.cents_vs_12tet - 1.955).abs() < 0.01);

        let pyth =
            list_interval_references(261.6256, 440.0, IntervalRatioSet::PythagoreanPentatonic);
        assert_eq!(pyth.len(), 6);
        let jue = pyth.iter().find(|r| r.id == "jue").unwrap();
        // 三分损益角（81:64）比十二平均律大三度高约 7.820 cents
        assert!((jue.cents_vs_12tet - 7.820).abs() < 0.01);

        assert!(list_interval_references(10.0, 440.0, IntervalRatioSet::JustIntonation).is_empty());
    }
}
