# TUNAR documentation / 吐呐文档

The English and Simplified Chinese documents describe the same product contract. Code
changes that alter behavior must update both versions in the same commit.

英文与简体中文文档描述同一份产品合同。任何改变行为的代码提交，都必须同步更新两种语言。

| Topic | English | 简体中文 |
|---|---|---|
| Shared core and UniFFI contract | [spec-core](en/spec-core.md) | [spec-core](spec-core.md) |
| Instruments and tunings | [spec-instruments](en/spec-instruments.md) | [spec-instruments](spec-instruments.md) |
| UI behavior | [spec-ui](en/spec-ui.md) | [spec-ui](spec-ui.md) |
| Audio pipeline | [spec-audio](en/spec-audio.md) | [spec-audio](spec-audio.md) |
| Aurora design system | [design-system](en/design-system.md) | [design-system](design-system.md) |
| Native macOS app | [macos-native](en/macos-native.md) | [macos-native](macos-native.md) |
| Practice workspace | [practice-workspace](en/practice-workspace.md) | [练音工作区](practice-workspace.md) |
| Real-world input behavior | [Input behavior](en/input-behavior.md) | [真实环境输入设计](input-behavior.md) |
| Commercial architecture | [commercial-architecture](en/commercial-architecture.md) | [商业化架构](commercial-architecture.md) |
| Roadmap | [roadmap](en/roadmap.md) | [roadmap](roadmap.md) |

Brand rule: the product is **TUNAR** in English and **吐呐** in Simplified Chinese.
Technical identifiers (crate `tunar-core`, package `com.liuchong.tunar`, iOS target `Tunar`,
bindings `tunar_core`) have been fully migrated to the TUNAR brand. Feature names such as
`TunerView` refer to the tuning feature and are kept.

- 练音施工与验收：[简体中文](practice-implementation.md) · [English](en/practice-implementation.md)

- 练音验收报告：[简体中文](verification/practice-workspace/report.md) · [English](en/practice-verification.md)

- 输入施工与验收： [简体中文](input-implementation.md) · [English](en/input-implementation.md)
- 输入验收报告： [简体中文](verification/input-behavior/report.md) · [English](en/input-verification.md)
