# Commercialization Architecture and Entitlement Boundaries

This document defines TUNAR's layered commercialization architecture, Pro entitlement model, 24-hour rewarded trial state machine, bilingual localization foundation, and audio-safe ad interruption contract. All business calculations and state rules live in `core/` (Rust); native layers own UI, persistence, permissions, audio hardware, and pluggable commercial SDK adapters.

## 1. Open-Source Core vs. Commercial Distribution Layer

The codebase separates core product logic from commercial distribution via dependency inversion:

```text
┌───────────────────────────────────────────────────────────┐
│ Native UI & Feature Layer (Android Compose / SwiftUI)     │
│  ├─ Tuner / Instruments / Spectrum / Metronome / Practice │
│  └─ EntitlementStore (state, persistence, and gating)     │
├─────────────────────────┬─────────────────────────────────┤
│ UniFFI Bindings         │ Pluggable Commercial Interfaces │
│  `tunar-core` (Rust)    │  ProBillingProvider             │
│  - Entitlement eval     │  RewardedAdProvider             │
│  - 24h trial windowing  │  AdBannerProvider               │
│  - Metronome presets    │                                 │
│  - Timbre & intervals   ├─────────────────────────────────┤
│                         │ Open Stubs / Commercial Adapter │
└─────────────────────────┴─────────────────────────────────┘
```

- **Open-source builds** inject offline, ad-free default adapters without bundling any commercial secrets or third-party ad SDK binaries.
- **Commercial distribution builds** inject StoreKit 2 / direct mobile payment verifiers and ad-mediation adapters through build flavors or private modules without modifying `core/` or UI gating rules.

## 2. Pro Entitlement Model (`ProFeature`)

| Feature enum | Free tier | Pro tier (Trial / LifetimePro) |
|---|---|---|
| `MicrotonalTemperament` | 12-TET | 19 / 24 / 31-TET and microtonal deviation readout |
| `ChineseSolfege` | Fixed Do / Movable Do / Numbered | Traditional Chinese Gong/Shang/Jue/Zhi/Yu naming |
| `AdvancedInputPolicy` | Default General / Balanced / UntilNext input policy | Soft/Noisy profiles, Fast/Steady smoothing, hold duration, manual gate, and ambient calibration |
| `AlternateStringTunings` | Guitar Standard, Ukulele Standard, Guqin Orthodox | All alternate tunings (Drop D/C, Open G/D, DADGAD, Guqin Jinwuxian/Manjiao/Qingshang/Wuyi/Manshang, etc.) |
| `WindFullLibrary` | G 8-hole Dongxiao, D Qudi Zhudi, 1.8 Shakuhachi diatonic chart | F/6-hole Dongxiao, all 5 Zhudi keys, all Shakuhachi lengths, 12-tone detail, and full tube-note transposition |
| `PracticeWorkspace` | Workspace view and live locked-target readout | Full measurement recording, frame review, interval statistics, and JSON/CSV import & export |
| `ProfessionalSpectrum` | Musical 60–2400 Hz live spectrum | Full-range 20 Hz–max spectrum and up to 8 named spectral snapshots for overlay comparison |
| `MetronomeFullSounds` | 4 core timbres (`click`, `bell`, `wood_block`, `beep`) | All 12 synthesized metronome timbres |
| `MetronomePresets` | 4 built-in templates preview and manual setup | Save, apply, rename, and delete up to 32 custom metronome presets |
| `ReferenceTonePro` | Pure sine tuning fork at default volume | Warm-harmonic timbre, independent volume control, and Just Intonation / Pythagorean interval references |

## 3. Entitlement State Machine and 24-Hour Rewarded Trial

Evaluated deterministically in Rust via `evaluate_entitlement` and `grant_rewarded_trial`:

1. **Three-tier model (`EntitlementTier`)**:
   - `LifetimePro`: permanent unlock, all features active, `ads_enabled = false`.
   - `Trial`: active rewarded trial window (`trial_expires_at > now`), all features active, `ads_enabled = false`, exposing remaining seconds.
   - `Free`: neither purchased nor in active trial, `ads_enabled = true`.
2. **Trial stacking and cap**:
   - Each completed rewarded ad grants 24 hours (`86,400` seconds);
   - Stacking extends from `max(now, current_expires_at)` and is capped at 7 days (`604,800` seconds) ahead of `now` using saturating arithmetic.

## 4. Audio-Safe Ad Interruption and Compliance Baseline

- **Mutual exclusion before ad playback**: Before presenting a rewarded ad, commercial adapters pause capture (without auto-resuming measurement recording) and stop any active reference tones, instrument audition chimes, or metronome playback.
- **Non-intrusive placement**: Interstitials and auto-playing audio ads are forbidden during active tuning, recording, or metronome playback. The bottom banner slot collapses completely when `ads_enabled == false`.
- **Consent & neutral tools**: Third-party ad SDK initialization waits for explicit privacy consent. Tools presets provide strictly neutral acoustic test tones (`100 Hz` low-frequency sine and `1 kHz` reference sine) with no medical claims.

## 5. Bilingual Language Support

- Supports runtime switching between System / Simplified Chinese / English with local persistence.
- Commercialization, Pro gating, preset management, and reference-tone extension strings resolve through unified bilingual tables keyed independently from core IDs to enable straightforward localization to additional languages.
