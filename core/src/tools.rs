//! 小工具页的固定音频预设。
//!
//! 与音叉不同，这些音频不随 A4 校准或平均律变化：频率是工具本身的定义。

/// 一条小工具音频预设（纯正弦波）。
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ToolToneInfo {
    /// 稳定 id，客户端用于持久化与埋点。
    pub id: &'static str,
    /// 显示名。
    pub display_name: &'static str,
    /// 一行说明。
    pub summary: &'static str,
    /// 正弦波频率（Hz）。
    pub frequency_hz: f64,
}

/// 100Hz 低频纯音：固定声学测试信号。
pub const ACOUSTIC_100HZ: ToolToneInfo = ToolToneInfo {
    id: "acoustic_100hz",
    display_name: "100Hz 低频纯音",
    summary: "100Hz 固定纯正弦声学测试音",
    frequency_hz: 100.0,
};

/// 1kHz 声学基准音：固定声学测试信号。
pub const ACOUSTIC_1000HZ: ToolToneInfo = ToolToneInfo {
    id: "acoustic_1000hz",
    display_name: "1kHz 声学基准音",
    summary: "1000Hz 固定纯正弦测试音",
    frequency_hz: 1000.0,
};

/// 按展示顺序排列的全部小工具音频。
pub const TOOL_TONES: [ToolToneInfo; 2] = [ACOUSTIC_100HZ, ACOUSTIC_1000HZ];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn acoustic_tool_tones_are_neutral_fixed_sines() {
        assert_eq!(TOOL_TONES[0].id, "acoustic_100hz");
        assert_eq!(TOOL_TONES[0].display_name, "100Hz 低频纯音");
        assert_eq!(TOOL_TONES[0].frequency_hz, 100.0);
        assert_eq!(TOOL_TONES[1].id, "acoustic_1000hz");
        assert_eq!(TOOL_TONES[1].display_name, "1kHz 声学基准音");
        assert_eq!(TOOL_TONES[1].frequency_hz, 1000.0);
    }

    #[test]
    fn ids_are_unique_and_frequencies_audible() {
        for (i, tone) in TOOL_TONES.iter().enumerate() {
            assert!((20.0..=20_000.0).contains(&tone.frequency_hz));
            assert!(TOOL_TONES[i + 1..].iter().all(|other| other.id != tone.id));
        }
    }
}
