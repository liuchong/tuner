# roadmap — milestones

| Milestone | Scope | Acceptance | Status |
|---|---|---|---|
| M0 | Project rules and specifications | Complete source-of-truth docs | ✅ |
| M1 | Rust pitch, notation, presets, and metronome | ±0.5 cent synthetic tests; core green | ✅ |
| M2 | Android shell, UniFFI, capture, tuner | Real-device live tuning | ✅ |
| M3 | Instrument presets and dedicated panels | Smooth string/fingering workflows | ✅ |
| M4 | Metronome playback and foreground lifetime | Stable background beat | ✅ |
| M5 | Smoothing, themes, and settings | Release candidate | ✅ |
| M6 | Native Apple UI sharing the Rust core | Platform behavior parity | ✅ iOS bottom navigation and macOS desktop sidebar both provide all five sections |
| M7 | Reference tones, measured Hz flags, professional spectrum, persistent reading, polished selectors | Rust/Android/iOS tests and real-device acceptance | ✅ |
| M8 | TUNAR / 吐呐 brand and bilingual documentation | Localized app name, upgrade-safe identifiers, complete English and Chinese documentation | ✅ Android/iOS builds and automated brand/document checks pass |
| M9 | Integrated professional sound views | Live spectrum, pitch trace, waveform, and waterfall without recording/export | ✅ One FFT feeds musical/full spectra and waveform envelope; Android/iOS regressions and iOS simulator visual acceptance pass |
| M10 | Native macOS 14+ app | Five complete sections, shared Rust core, desktop-responsive UI | ✅ Universal Apple Silicon/Intel core, macOS app build, and desktop tests pass |
| M11 | Locked targets, full-precision cents traces, measurement sessions, and desktop tasks | [Practice workspace](practice-workspace.md) A1–A7, A11–A12 | Implemented; automated/local native checks pass; device/environment gaps in [report](practice-verification.md) |
| M12 | Named snapshot comparison, selection statistics, local saving and export | [Practice workspace](practice-workspace.md) A5, A7–A10, A12 | Implemented; automated/local native checks pass; device/environment gaps in [report](practice-verification.md) |
| M13 | Environment gates, separate measurement/display, retained results and diagnostics | [Input behavior](input-behavior.md) A1–A12 | Implemented; 374 automated tests and local native checks pass; physical acceptance gaps in the [report](input-verification.md) |
| M14 | Pro feature parity and commercialization baseline (entitlement gating, 24h trial, metronome presets, reference timbres/intervals, extended tunings, bilingual switcher) | [Commercial architecture](commercial-architecture.md) | Implemented; Rust core 198 tests, Android debug build + 95 JVM tests, macOS 35 tests, and iOS Swift 6 full type-check pass (iOS Simulator test execution skipped on this Intel x86_64 host lacking Xcode 26.5 platform runtime) |

Fingering schools/alternates, reference timbres, and interval-ratio guides remain future candidates;
see practice workspace §6 and §8. M11/M12 add analysis-measurement saving/review/export without PCM recording or audio playback. No automatic goal is started.
