//! 节拍器引擎：lookahead 调度 + 采样级精确 tick 混音（规则见 `docs/spec-core.md` §7）。
//!
//! 内核 `MetronomeCore` 操作调用方提供的 `&mut [f32]` 与固定容量 tick 缓冲，
//! render 路径零分配、零锁、无 panic。tick 间隔用 f64 相位累加并对 tick k 按
//! `start + k·interval` 重定基准，保证连续渲染累计误差不随 tick 数线性增长。

/// 拍重音型。
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub enum Accent {
    /// 重拍。
    #[default]
    Accent,
    /// 弱拍。
    Normal,
    /// 静音拍（跳过发声，仍产生事件）。
    Muted,
}

/// 一次 tick 事件（内核侧，固定大小）。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TickEvent {
    /// 相对本次 render 缓冲起点的采样偏移。
    pub sample_offset: u64,
    /// 小节内拍序号（0 起）。
    pub beat_index: u32,
    /// 重音型。
    pub accent: Accent,
}

/// tick 事件固定容量缓冲（单缓冲内 tick 数上限）。
pub const MAX_TICKS_PER_RENDER: usize = 64;

/// tick 事件列表（栈上固定容量）。
pub struct TickList {
    /// 存储。
    pub events: [TickEvent; MAX_TICKS_PER_RENDER],
    /// 有效个数。
    pub len: usize,
}

impl Default for TickList {
    fn default() -> Self {
        Self {
            events: [TickEvent {
                sample_offset: 0,
                beat_index: 0,
                accent: Accent::Normal,
            }; MAX_TICKS_PER_RENDER],
            len: 0,
        }
    }
}

impl TickList {
    /// 追加一个事件；超出容量时丢弃（不 panic）。
    pub fn push(&mut self, ev: TickEvent) {
        if self.len < MAX_TICKS_PER_RENDER {
            self.events[self.len] = ev;
            self.len += 1;
        }
    }
    /// 清空。
    pub fn clear(&mut self) {
        self.len = 0;
    }
    /// 有效切片。
    pub fn as_slice(&self) -> &[TickEvent] {
        &self.events[..self.len]
    }
}

/// 默认合成 click 长度（采样）。
const DEFAULT_CLICK_LEN: usize = 2048;
/// 注入 click 采样上限（防止 API 层传入过长采样撑爆内存）。
pub const MAX_CLICK_LEN: usize = 48000;
/// 同时发声的 click 数上限。音色最长 MAX_CLICK_LEN，最短 tick 间隔出现在
/// 250BPM + 八分音符（44100Hz 下 5292 采样），最多叠 10 个，取 12 留余量。
const MAX_VOICES: usize = 12;

/// 一个正在发声的 click。音色长度可以超过一次渲染的缓冲长度，
/// 甚至超过 tick 间隔，因此发声位置必须跨 `render_into` 保留。
#[derive(Clone, Copy, Default)]
struct ClickVoice {
    /// 是否占用。
    active: bool,
    /// 用重拍音色（false 为弱拍音色）。
    accent: bool,
    /// 已放出的采样数，即下次从音色的第几个采样接着放。
    pos: usize,
    /// 本次渲染在缓冲内的起点：本缓冲新起的 tick 为其偏移，续放的尾巴恒为 0。
    start: usize,
}

/// 节拍器内核。单线程使用，内部无锁。
pub struct MetronomeCore {
    sample_rate: f64,
    bpm: f64,
    beats_per_bar: u8,
    beat_unit: u8,
    accents: Vec<Accent>,
    /// 重拍音色。
    click_accent: Vec<f32>,
    /// 弱拍音色。
    click_normal: Vec<f32>,
    running: bool,
    /// 当前拍在小节内的序号。
    beat_index: u32,
    /// 当前 tick 的绝对采样序号（f64 相位，渲染时 round）。
    tick_pos: f64,
    /// 当前 tick 间隔（采样）。
    interval: f64,
    /// 全局采样游标（已渲染采样数）。
    cursor: u64,
    /// 发声体池（固定长度，热路径零分配）。
    voices: [ClickVoice; MAX_VOICES],
    /// tap 时间戳环形缓冲（最近 5 次 → 4 个间隔）。
    taps: [u64; 5],
    /// tap 写入数（饱和到 5）。
    tap_count: usize,
    /// tap 环形写指针。
    tap_head: usize,
}

impl MetronomeCore {
    /// 构造。参数越界时收敛到合法范围（构造期，不在热路径）。
    pub fn new(
        sample_rate: f64,
        bpm: f64,
        beats_per_bar: u8,
        beat_unit: u8,
        accents: &[Accent],
    ) -> Self {
        let sample_rate = if sample_rate > 0.0 {
            sample_rate
        } else {
            44100.0
        };
        let bpm = bpm.clamp(30.0, 250.0);
        let beats_per_bar = beats_per_bar.clamp(1, 12);
        let beat_unit = match beat_unit {
            2 | 4 | 8 => beat_unit,
            _ => 4,
        };
        let mut accents_vec = vec![Accent::Normal; beats_per_bar as usize];
        for (i, a) in accents.iter().take(beats_per_bar as usize).enumerate() {
            accents_vec[i] = *a;
        }
        let mut m = Self {
            sample_rate,
            bpm,
            beats_per_bar,
            beat_unit,
            accents: accents_vec,
            click_accent: Vec::new(),
            click_normal: Vec::new(),
            running: false,
            beat_index: 0,
            tick_pos: 0.0,
            interval: 0.0,
            cursor: 0,
            voices: [ClickVoice::default(); MAX_VOICES],
            taps: [0; 5],
            tap_count: 0,
            tap_head: 0,
        };
        m.interval = m.compute_interval();
        // 默认音色：重拍 1600Hz、弱拍 1100Hz 衰减正弦
        let accent = synth_click(1600.0, sample_rate);
        let normal = synth_click(1100.0, sample_rate);
        m.click_accent = accent;
        m.click_normal = normal;
        m
    }

    /// 每拍采样间隔：拍长 = 60/bpm 秒 × (4/beat_unit)（以四分音符为 BPM 基准）。
    fn compute_interval(&self) -> f64 {
        self.sample_rate * 60.0 / self.bpm * (4.0 / self.beat_unit as f64)
    }

    /// 设置 BPM（30–250），下一采样生效。
    pub fn set_bpm(&mut self, bpm: f64) {
        self.bpm = bpm.clamp(30.0, 250.0);
        self.interval = self.compute_interval();
    }

    /// 当前 BPM。
    pub fn bpm(&self) -> f64 {
        self.bpm
    }

    /// 设置拍号。accents 长度不足时补 Normal，超出截断。
    pub fn set_time_signature(&mut self, beats: u8, unit: u8) {
        self.beats_per_bar = beats.clamp(1, 12);
        self.beat_unit = match unit {
            2 | 4 | 8 => unit,
            _ => self.beat_unit,
        };
        self.accents
            .resize(self.beats_per_bar as usize, Accent::Normal);
        self.beat_index %= self.beats_per_bar as u32;
        self.interval = self.compute_interval();
    }

    /// 设置重音型（长度应为 beats_per_bar；不足补 Normal，超出截断）。
    pub fn set_accents(&mut self, accents: &[Accent]) {
        let n = self.beats_per_bar as usize;
        self.accents.resize(n, Accent::Normal);
        for (i, a) in accents.iter().take(n).enumerate() {
            self.accents[i] = *a;
        }
    }

    /// 注入 tick 音色（空切片则恢复内置合成音色）。
    pub fn set_click_samples(&mut self, accent: &[f32], normal: &[f32]) {
        if accent.is_empty() {
            self.click_accent = synth_click(1600.0, self.sample_rate);
        } else {
            self.click_accent = accent[..accent.len().min(MAX_CLICK_LEN)].to_vec();
        }
        if normal.is_empty() {
            self.click_normal = synth_click(1100.0, self.sample_rate);
        } else {
            self.click_normal = normal[..normal.len().min(MAX_CLICK_LEN)].to_vec();
        }
    }

    /// 从 `at_sample` 开始运行（重置拍序号、相位与全部发声体）。
    pub fn start(&mut self, at_sample: u64) {
        self.running = true;
        self.beat_index = 0;
        self.cursor = at_sample;
        self.tick_pos = at_sample as f64;
        self.voices = [ClickVoice::default(); MAX_VOICES];
    }

    /// 停止。停止即静音：未放完的尾巴一并丢弃，
    /// 与平台侧 pause 会丢掉已排队缓冲的行为保持一致。
    pub fn stop(&mut self) {
        self.running = false;
        self.voices = [ClickVoice::default(); MAX_VOICES];
    }

    /// 是否运行中。
    pub fn is_running(&self) -> bool {
        self.running
    }

    /// tap tempo：记录一次 tap 的采样时间戳，取最近 ≤4 个间隔的中位数换算 BPM。
    /// 返回当前 BPM。间隔必须在 30–250 BPM 对应范围内才参与计算，否则重置序列。
    pub fn tap(&mut self, timestamp_samples: u64) -> f64 {
        // 环形写入
        self.taps[self.tap_head] = timestamp_samples;
        self.tap_head = (self.tap_head + 1) % 5;
        self.tap_count = (self.tap_count + 1).min(5);
        if self.tap_count < 2 {
            return self.bpm;
        }
        // 取最近 ≤4 个间隔
        let n_intervals = self.tap_count - 1;
        let mut intervals = [0u64; 4];
        for (i, slot) in intervals.iter_mut().enumerate().take(n_intervals) {
            // 从新到旧：head-1 是最新
            let newer = (self.tap_head + 5 - 1 - i) % 5;
            let older = (self.tap_head + 5 - 2 - i) % 5;
            *slot = self.taps[newer].saturating_sub(self.taps[older]);
        }
        // 合法性：间隔对应 BPM 在 [30,250] → 间隔 ∈ [sr*60/250, sr*60/30]
        let min_d = self.sample_rate * 60.0 / 250.0;
        let max_d = self.sample_rate * 60.0 / 30.0;
        let newest_d = intervals[0] as f64;
        if newest_d < min_d || newest_d > max_d {
            // 最新一拍距离上一拍已越界（例如停顿后再打）：开启新序列，仅保留当前拍
            self.tap_count = 1;
            return self.bpm;
        }
        let mut valid = [0u64; 4];
        let mut n_valid = 0;
        for &d in intervals.iter().take(n_intervals) {
            if (d as f64) >= min_d && (d as f64) <= max_d {
                valid[n_valid] = d;
                n_valid += 1;
            } else {
                // 遇到停顿断层即止，不混入旧序列的历史间隔
                break;
            }
        }
        if n_valid == 0 {
            self.tap_count = 1;
            return self.bpm;
        }
        let slice = &mut valid[..n_valid];
        slice.sort_unstable();
        let median = if n_valid % 2 == 1 {
            slice[n_valid / 2] as f64
        } else {
            (slice[n_valid / 2 - 1] as f64 + slice[n_valid / 2] as f64) / 2.0
        };
        // 间隔对应「拍」长：BPM = 60·sr/median（tap 以拍为单位）
        let bpm = (60.0 * self.sample_rate / median).clamp(30.0, 250.0);
        self.bpm = bpm;
        self.interval = self.compute_interval();
        bpm
    }

    /// 渲染 `frames` 个采样到 `out`（累加混入，调用方负责清零或传入静音缓冲），
    /// tick 事件写入 `ticks`。零分配、零锁、无 panic。
    ///
    /// 音色长度普遍超过一次渲染的缓冲长度（如 250ms 的铃声 11025 采样，
    /// 而 Apple 侧每次只泵 1024 帧），所以发声不能裁在本缓冲内：
    /// 每个 tick 登记成发声体，尾巴由后续渲染接着放，直到音色放完。
    pub fn render_into(&mut self, out: &mut [f32], frames: usize, ticks: &mut TickList) {
        ticks.clear();
        let n = frames.min(out.len());
        let end = self.cursor + n as u64;
        if self.running {
            while self.tick_pos < end as f64 {
                let pos = self.tick_pos.round() as u64;
                if pos >= end {
                    // round 越过缓冲末尾：留给下一次 render 的缓冲起点
                    break;
                }
                if pos >= self.cursor {
                    let offset = pos - self.cursor;
                    let accent = self.accents[self.beat_index as usize];
                    ticks.push(TickEvent {
                        sample_offset: offset,
                        beat_index: self.beat_index,
                        accent,
                    });
                    if accent != Accent::Muted {
                        self.start_voice(accent == Accent::Accent, offset as usize);
                    }
                }
                // 推进到下一拍。tick_pos 保持 f64 精确累加（舍入误差 ~1e-16/tick，
                // 不会线性增长为可闻误差；渲染时 round 到采样，误差恒 < 0.5 采样）
                self.beat_index = (self.beat_index + 1) % self.beats_per_bar as u32;
                self.tick_pos += self.interval;
            }
        }
        self.mix_voices(out, n);
        self.cursor = end;
    }

    /// 起一个发声体。有空槽用空槽；池满时抢占衰减最久（`pos` 最大）的那个，
    /// 因为它残余能量最小，抢占最不可闻。
    fn start_voice(&mut self, accent: bool, offset: usize) {
        let slot = match self.voices.iter().position(|v| !v.active) {
            Some(i) => i,
            None => {
                let mut worst = 0usize;
                for i in 1..MAX_VOICES {
                    if self.voices[i].pos > self.voices[worst].pos {
                        worst = i;
                    }
                }
                worst
            }
        };
        self.voices[slot] = ClickVoice {
            active: true,
            accent,
            pos: 0,
            start: offset,
        };
    }

    /// 把全部发声体混入本缓冲：续放的从缓冲头开始，本缓冲新起的从各自偏移开始。
    /// 放完音色的发声体释放回池；音色被 `set_click_samples` 换短时同样按放完处理。
    fn mix_voices(&mut self, out: &mut [f32], n: usize) {
        let Self {
            voices,
            click_accent,
            click_normal,
            ..
        } = self;
        for v in voices.iter_mut() {
            if !v.active {
                continue;
            }
            let click: &[f32] = if v.accent {
                &click_accent[..]
            } else {
                &click_normal[..]
            };
            let start = v.start.min(n);
            v.start = 0;
            if v.pos >= click.len() {
                *v = ClickVoice::default();
                continue;
            }
            let len = (click.len() - v.pos).min(n - start);
            for (k, &s) in click[v.pos..v.pos + len].iter().enumerate() {
                out[start + k] += s;
            }
            v.pos += len;
            if v.pos >= click.len() {
                *v = ClickVoice::default();
            }
        }
    }
}

/// 内置合成 click：指数衰减正弦（长度 DEFAULT_CLICK_LEN，上限 2048 采样）。
fn synth_click(freq: f64, sample_rate: f64) -> Vec<f32> {
    let len = DEFAULT_CLICK_LEN.min((sample_rate * 0.05) as usize).max(64);
    let tau = len as f64 / 5.0; // 5 个时间常数衰减到 ~0
    let mut out = Vec::with_capacity(len);
    for i in 0..len {
        let t = i as f64 / sample_rate;
        let env = (-(i as f64) / tau).exp();
        out.push((0.9 * env * (2.0 * core::f64::consts::PI * freq * t).sin()) as f32);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make(bpm: f64) -> MetronomeCore {
        let mut m = MetronomeCore::new(44100.0, bpm, 4, 4, &[Accent::Accent]);
        m.start(0);
        m
    }

    #[test]
    fn tick_positions_sample_accurate_over_1000_ticks() {
        // 连续渲染 1000 个 tick，位置误差 < 1 采样（不随 tick 数线性增长）
        let sr = 44100.0;
        let bpm = 123.0; // 非整数间隔，检验误差累积
        let interval = sr * 60.0 / bpm;
        let mut m = MetronomeCore::new(sr, bpm, 4, 4, &[Accent::Accent]);
        m.start(0);
        let mut buf = vec![0.0f32; 256];
        let mut ticks = TickList::default();
        let mut seen = 0usize;
        while seen < 1000 {
            m.render_into(&mut buf, 256, &mut ticks);
            for t in ticks.as_slice() {
                let abs = m.cursor - 256 + t.sample_offset;
                let k = seen as f64;
                let theoretical = k * interval;
                let err = (abs as f64 - theoretical).abs();
                assert!(
                    err < 1.0,
                    "tick {seen}: 位置 {abs} 理论 {theoretical} 误差 {err}"
                );
                seen += 1;
            }
        }
    }

    #[test]
    fn set_bpm_immediate() {
        let mut m = make(120.0); // 间隔 22050
        let mut buf = vec![0.0f32; 44100];
        let mut ticks = TickList::default();
        // 先渲染 1/4 秒：只有 0 处一个 tick，下一 tick 排在 22050
        m.render_into(&mut buf, 11025, &mut ticks);
        assert_eq!(ticks.len, 1);
        assert_eq!(ticks.events[0].sample_offset, 0);
        // 立即改为 60BPM（间隔 44100）：已排程的 22050 处 tick 照常发声，
        // 其后间隔按新 tempo → 下一 tick 在 22050+44100=66150
        m.set_bpm(60.0);
        m.render_into(&mut buf, 44100, &mut ticks); // [11025, 55125)
        assert_eq!(ticks.len, 1);
        assert_eq!(ticks.events[0].sample_offset, 11025); // 22050
        // 再渲染：tick 在 66150，即偏移 66150-55125=11025
        m.render_into(&mut buf, 44100, &mut ticks);
        assert_eq!(ticks.len, 1);
        assert_eq!(ticks.events[0].sample_offset, 11025);
    }

    #[test]
    fn tap_tempo_median() {
        let mut m = make(120.0);
        // 以 100BPM 节奏 tap：间隔 = 44100*60/100 = 26460
        let d = 26460u64;
        let mut ts = 0u64;
        for _ in 0..4 {
            ts += d;
            m.tap(ts);
        }
        assert!((m.bpm() - 100.0).abs() < 0.5);
        // 混入一个越界间隔（过快），应被丢弃而不拉偏中位数
        m.tap(ts + 100);
        m.tap(ts + 100 + d);
        let b = m.bpm();
        assert!((b - 100.0).abs() < 1.0, "bpm={b}");
    }

    #[test]
    fn accent_pattern() {
        let mut m = MetronomeCore::new(
            44100.0,
            240.0, // 间隔 11025，1 秒 4 拍
            4,
            4,
            &[
                Accent::Accent,
                Accent::Normal,
                Accent::Muted,
                Accent::Normal,
            ],
        );
        m.start(0);
        let mut buf = vec![0.0f32; 44100];
        let mut ticks = TickList::default();
        m.render_into(&mut buf, 44100, &mut ticks);
        assert_eq!(ticks.len, 4);
        assert_eq!(ticks.events[0].accent, Accent::Accent);
        assert_eq!(ticks.events[1].accent, Accent::Normal);
        assert_eq!(ticks.events[2].accent, Accent::Muted);
        assert_eq!(ticks.events[3].accent, Accent::Normal);
        assert_eq!(ticks.events[0].beat_index, 0);
        assert_eq!(ticks.events[3].beat_index, 3);
        // Muted 拍不发声：其位置处缓冲应为 0
        let muted_pos = ticks.events[2].sample_offset as usize;
        assert_eq!(buf[muted_pos], 0.0);
        // Accent 拍发声：非零
        assert!(buf[0] != 0.0 || buf[1] != 0.0);
    }

    #[test]
    fn click_mixed_sample_accurately() {
        let mut m = MetronomeCore::new(44100.0, 120.0, 4, 4, &[Accent::Accent]);
        let click = [0.5f32, -0.5, 0.25];
        m.set_click_samples(&click, &click);
        m.start(100); // 从非零位置开始
        let mut buf = vec![0.0f32; 8];
        let mut ticks = TickList::default();
        m.render_into(&mut buf, 8, &mut ticks);
        assert_eq!(ticks.len, 1);
        assert_eq!(ticks.events[0].sample_offset, 0);
        assert_eq!(&buf[..3], &click);
    }

    #[test]
    fn long_click_survives_small_render_chunks() {
        // 音色 11025 采样（250ms 铃声），Apple 侧每次只泵 1024 帧：
        // 必须跨缓冲续放完整，不能被裁在单个缓冲里。
        let click: Vec<f32> = (0..11025).map(|i| 1.0 - i as f32 / 11025.0).collect();
        let mut m = MetronomeCore::new(44100.0, 60.0, 4, 4, &[Accent::Accent]);
        m.set_click_samples(&click, &click);
        m.start(0);
        let mut buf = vec![0.0f32; 1024];
        let mut ticks = TickList::default();
        // 连续渲染 11 块共 11264 采样，拼回来应与音色逐采样一致（tick 在 0 处）
        let mut played = Vec::new();
        for _ in 0..11 {
            buf.iter_mut().for_each(|s| *s = 0.0);
            m.render_into(&mut buf, 1024, &mut ticks);
            played.extend_from_slice(&buf);
        }
        for (i, &want) in click.iter().enumerate() {
            assert!(
                (played[i] - want).abs() < 1e-6,
                "第 {i} 个采样被截断：{} != {want}",
                played[i]
            );
        }
        // 音色放完后归静音，不无限拖尾
        assert!(played[11025..].iter().all(|&v| v == 0.0));
    }

    #[test]
    fn long_click_tail_overlaps_next_tick() {
        // 音色比 tick 间隔长时两拍叠放，尾巴不被下一拍顶掉。
        let click = vec![1.0f32; 30000];
        let mut m = MetronomeCore::new(44100.0, 240.0, 4, 4, &[Accent::Normal]);
        m.set_click_samples(&click, &click);
        m.start(0);
        let mut buf = vec![0.0f32; 44100];
        let mut ticks = TickList::default();
        m.render_into(&mut buf, 44100, &mut ticks);
        // 240BPM 间隔 11025：第二拍起（11025）两个发声体叠加，第三拍起三个
        assert_eq!(ticks.len, 4);
        assert!((buf[0] - 1.0).abs() < 1e-6);
        assert!((buf[11025] - 2.0).abs() < 1e-6);
        assert!((buf[22050] - 3.0).abs() < 1e-6);
        // 第一拍在 30000 处放完，第四拍在 33075 才起：此刻只剩第二、三拍在响
        assert!((buf[29999] - 3.0).abs() < 1e-6);
        assert!((buf[30001] - 2.0).abs() < 1e-6);
    }

    #[test]
    fn stop_clears_ringing_tail() {
        // 停止即静音：未放完的尾巴不能在下次渲染里冒出来。
        let click = vec![1.0f32; 20000];
        let mut m = MetronomeCore::new(44100.0, 60.0, 4, 4, &[Accent::Accent]);
        m.set_click_samples(&click, &click);
        m.start(0);
        let mut buf = vec![0.0f32; 1024];
        let mut ticks = TickList::default();
        m.render_into(&mut buf, 1024, &mut ticks);
        assert!(buf.iter().all(|&v| (v - 1.0).abs() < 1e-6));
        m.stop();
        buf.iter_mut().for_each(|s| *s = 0.0);
        m.render_into(&mut buf, 1024, &mut ticks);
        assert!(buf.iter().all(|&v| v == 0.0));
    }

    #[test]
    fn voice_pool_never_overflows() {
        // 最短间隔 + 最长音色：发声体池满后抢占最旧的，不 panic 也不漏音。
        let click = vec![0.25f32; MAX_CLICK_LEN];
        let mut m = MetronomeCore::new(44100.0, 250.0, 4, 8, &[Accent::Normal]);
        m.set_click_samples(&click, &click);
        m.start(0);
        let mut buf = vec![0.0f32; 512];
        let mut ticks = TickList::default();
        for _ in 0..400 {
            buf.iter_mut().for_each(|s| *s = 0.0);
            m.render_into(&mut buf, 512, &mut ticks);
            assert!(buf.iter().all(|v| v.is_finite()));
        }
        // 稳态下每个采样都在发声（叠加值 > 单个音色幅度）
        assert!(buf[0] > 0.25);
    }

    #[test]
    fn stop_and_restart() {
        let mut m = make(120.0);
        let mut buf = vec![0.0f32; 44100];
        let mut ticks = TickList::default();
        m.stop();
        m.render_into(&mut buf, 44100, &mut ticks);
        assert_eq!(ticks.len, 0);
        assert!(buf.iter().all(|&v| v == 0.0));
        assert!(!m.is_running());
        m.start(0);
        m.render_into(&mut buf, 44100, &mut ticks);
        assert_eq!(ticks.len, 2);
        assert!(m.is_running());
    }

    #[test]
    fn set_time_signature_immediate() {
        let mut m = make(240.0); // 4分音符间隔 11025
        m.set_time_signature(3, 8); // 8分音符：间隔 = 11025/2
        let mut buf = vec![0.0f32; 22050];
        let mut ticks = TickList::default();
        m.render_into(&mut buf, 22050, &mut ticks);
        // 理论位置 k*5512.5，允许 < 1 采样误差
        assert_eq!(ticks.len, 4);
        for (k, t) in ticks.as_slice().iter().enumerate() {
            let theoretical = k as f64 * 5512.5;
            assert!((t.sample_offset as f64 - theoretical).abs() < 1.0);
        }
        assert_eq!(ticks.events[0].sample_offset, 0);
    }

    #[test]
    fn default_click_used_when_not_injected() {
        let mut m = make(120.0);
        let mut buf = vec![0.0f32; 64];
        let mut ticks = TickList::default();
        m.render_into(&mut buf, 64, &mut ticks);
        assert!(buf.iter().any(|&v| v != 0.0));
    }

    #[test]
    fn tap_after_long_pause_resets_without_stale_interval_pollution() {
        let mut m = make(120.0);
        // 先以 120 BPM（22050 采样间隔）连敲 3 次
        m.tap(0);
        m.tap(22_050);
        let fast = m.tap(44_100);
        assert!((fast - 120.0).abs() < 0.5);

        // 停顿 4 秒（超出 30 BPM 上限 2 秒）后改按 60 BPM（44100 采样）敲击
        let paused = m.tap(44_100 + 176_400);
        assert!((paused - 120.0).abs() < 0.5);
        let slow = m.tap(44_100 + 176_400 + 44_100);
        assert!(
            (slow - 60.0).abs() < 0.5,
            "长停顿后不应混入旧 120 BPM 间隔，实测 {slow}"
        );
    }
}
