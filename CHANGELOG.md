# Changelog

All notable changes to **Macro Detector** are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.1.0] - 2026-12-26

First public release, targeting Minecraft 26.2 (Fabric).

### Added

- **Packet-level telemetry** — MC 26.2 mixins (`LivingEntityAccessor`, `ClientPacketListenerMixin`, `LocalPlayerMixin`) to inspect raw server-tick rotation, teleport, and pre-throttle swing packets, with `1.40625°` packet quantization handling and 1-tick dropped/coalesced rotation healing.
- **Behavioral detection engine** — 10-minute rolling event window with 15 checks across rotation, farming/anti-AFK, etherwarp/movement, fishing, combat, and mining behaviors.
- **Chat alerts** — configurable threshold alerts for players that cross the configured score.
- **Through-walls ESP and tracers** — native MC 26.2 `Gizmos` boxes, center-camera tracers, and floating score labels for flagged and watched players.
- **HUD and watch panel** — live flagged-player summary in four configurable corners and a pinned `/md watch <player>` telemetry panel; `M` toggles the HUD (rebindable).
- **Mod Menu integration** — full native settings screen with persisted `config/macro-detector/config.json`.
- **Command suite** — `/md config`, `status`, `top`, `watch`, `inspect`, `alert`, `hud`, `esp`, `tracer`, `self`, `toggle`, `reset`, `save`, `reload`, `export`.
- **JSON telemetry export** — `/md export` writes reports to `config/macro-detector/reports/`.
- **Build and CI** — Fabric Loom Gradle build with 34 self-tests and a 2,000-session Monte-Carlo TP/FP calibration suite, plus GitHub Actions CI and release workflows.

[Unreleased]: https://github.com/Ban950/Macro-Detector/compare/v1.1.0...HEAD
[1.1.0]: https://github.com/Ban950/Macro-Detector/releases/tag/v1.1.0
