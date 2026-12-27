<p align="center">
  <img src="android/design/playstore-icon.png" width="128" height="128" alt="TUNAR">
</p>

<h1 align="center">TUNAR · 吐呐</h1>

<p align="center">
  Breathe with sound. Tune with confidence. · Shared Rust core × native apps
</p>

<p align="center">
  <img alt="license" src="https://img.shields.io/badge/license-0PL-blue">
  <img alt="rust" src="https://img.shields.io/badge/core-Rust-orange">
  <img alt="platforms" src="https://img.shields.io/badge/platform-Android%20%E2%80%A2%20iOS%20%E2%80%A2%20macOS-green">
</p>

<p align="center">
  <strong>English</strong> · <a href="README.zh-CN.md">简体中文</a>
</p>

---

## Features

**Universal tuner**

- Pitch accuracy within ±0.5 cent using YIN plus harmonic-model refinement.
- Adjustable noise gate, two-frame confirmation, hysteresis, and persistent last reading.
- Aurora dial with a single responsive needle and no historical ghost needles.
- Fixed Do, movable Do, numbered notation, and Chinese gongche-style scale naming.
- Integrated professional analysis with musical/full-range FFT, 12-second pitch trace,
  live waveform envelope, measured peak labels, waterfall history, and chord detection.
- Reference-tone generator for 12, 19, 24, and 31 equal divisions of the octave.
- Pro temperament mode with configurable A4 calibration.

**Practice workspace**

- Locked targets and full-precision cents traces with a separate input-level timeline.
- Bounded measurement sessions, synchronized frame review, eight named comparison samples and time-weighted selection statistics.
- Versioned JSON save/open and scalar CSV export; no PCM recording or audio playback.
- Native desktop tasks for tuning, practice and analysis, with a responsive inspector and keyboard navigation.
- Verification status: [implementation and acceptance](docs/en/practice-implementation.md).

**Instrument tuning**

- Guitar, ukulele, and guqin tunings.
- Fingering charts for zhudi, dongxiao, shakuhachi, 12-hole alto C ocarina and 10-hole alto D xun.
- Automatic target matching or manually locked strings/notes.

**Metronome**

- 30–250 BPM, tap tempo, time signatures, and per-beat accents.
- Twelve common synthesized click sounds with separate strong/weak beat choices.
- Sample-accurate scheduling and native background playback.

Native binary libraries are generated locally and excluded from Git. Run the core build script before building a fresh checkout; generated Swift/Kotlin text bindings remain reviewable in Git.

## Architecture

```text
android/  Kotlin + Jetpack Compose
ios/      SwiftUI
macos/    SwiftUI for macOS 14+
    │     UniFFI-generated native bindings
core/     Rust: pitch, notation, presets, metronome, spectrum, chords, temperaments
```

All business and DSP rules live in the Rust core. Native layers handle only UI, audio
devices, permissions, playback, and lifecycle. The public cross-language contract is
documented in [docs/en/spec-core.md](docs/en/spec-core.md).

## Build

Before the first release, the base version is `0.0.0`. Debug packages show
`0.0.0+<Unix seconds>` and a development label in settings. Android uses the same
timestamp for versionCode and retains the application ID. Apple package builds can pass the same timestamp to xcodebuild as
`CURRENT_PROJECT_VERSION`. Local Xcode builds use the compile clock. Release
builds display only the base version.

```bash
# Shared core
cd core && cargo test

# Android bindings, app, and tests
scripts/build-core-android.sh
cd android && ./gradlew assembleDebug testDebugUnitTest

# Apple bindings and universal iOS/macOS XCFramework
# Required before any Xcode build: the XCFramework is a build artifact and is not tracked
# in git (its static libraries are 35–70 MB each), so a fresh clone has to generate it.
scripts/build-core-ios.sh

# iOS generated project and simulator tests
cd ios && xcodegen generate
xcodebuild -scheme Tunar -destination 'platform=iOS Simulator,name=<simulator>' test

# macOS native app and tests
cd ../macos && xcodegen generate
xcodebuild -project TunarMac.xcodeproj -scheme TunarMac \
  -destination 'platform=macOS,arch=arm64' test
xcodebuild -project TunarMac.xcodeproj -scheme TunarMac \
  -destination 'platform=macOS,arch=x86_64' build
```

## Documentation

Use the [documentation language index](docs/README.md) to open the complete English or
Simplified Chinese specifications.

| English document | Scope |
|---|---|
| [Core specification](docs/en/spec-core.md) | DSP, state machines, and UniFFI contract |
| [Instrument specification](docs/en/spec-instruments.md) | Tunings and fingering data |
| [UI specification](docs/en/spec-ui.md) | User-visible behavior and navigation |
| [Audio specification](docs/en/spec-audio.md) | Capture, playback, and real-time rules |
| [Aurora design system](docs/en/design-system.md) | Visual, motion, and accessibility rules |
| [Native macOS app](docs/en/macos-native.md) | Desktop layout, lifecycle, and build contract |
| [Roadmap](docs/en/roadmap.md) | Delivery milestones |

## Brand and upgrade compatibility

The Chinese product name is **吐呐** and the English name is **TUNAR**. User-visible app
names are localized. Existing technical identifiers—including the repository, Rust crate,
Java package, Xcode target/scheme, bundle ID, and persisted setting keys—remain unchanged
so installed versions can upgrade in place without losing settings.

## License

[0PL (Zero Public License)](https://license.pub/0pl/) — see [LICENSE](LICENSE).

Environment-aware input controls, raw measurements independent of pointer response, coherent retained results and explicit Live/Held/Review sources are available on Android, iOS and macOS. See [input behavior](docs/en/input-behavior.md).
