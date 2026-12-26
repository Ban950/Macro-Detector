<div align="center">

<img src="resources/assets/macro-detector/icon.png" width="128" alt="Macro Detector icon">

# Macro Detector

**Client-side behavioral macro detection for Minecraft 26.2 (Fabric).**
Packet-level telemetry, 15 behavioral checks, and real-time chat, HUD, and ESP alerts.

[![CI](https://github.com/Ban950/Macro-Detector/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/Ban950/Macro-Detector/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/Ban950/Macro-Detector?include_prereleases)](https://github.com/Ban950/Macro-Detector/releases/latest)
[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Minecraft](https://img.shields.io/badge/Minecraft-26.2-62b47a.svg)](https://www.minecraft.net/)
[![Fabric](https://img.shields.io/badge/Fabric-0.19.5-dbbd7a.svg)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-25-orange.svg)](https://adoptium.net/)

</div>

## Overview

Macro Detector watches other players on your server and scores their behavior for signs of automation. It hooks the raw packets Minecraft receives, runs a 10-minute rolling event window through 15 behavioral checks, and flags players who cross the alert threshold — with chat warnings, through-walls ESP boxes, tracers, and a live HUD.

Everything runs client-side. No server plugins, no extra setup.

## Features

### Raw packet telemetry (MC 26.2 mixins)

- Bypasses Minecraft's 3-tick remote-player interpolation smear (`LivingEntityAccessor` + `ClientPacketListenerMixin`) to read raw server-tick head yaw, pitch, and teleport packets.
- Captures pre-throttle 1-tick and 2-tick swing packets before `LivingEntity.swing()` drops rapid swings.
- Automatically adapts angular tolerances for `1.40625°` remote-player packet quantization and heals 1-tick dropped or coalesced rotation packets.

### Behavioral checks (10-minute rolling window)

| Group | Checks | What it looks for |
| --- | --- | --- |
| **Rotation** | `Rotation`, `SmoothAim` | Acceleration-envelope correlation, dual-axis ratio stability, cross-turn session gain constancy, mouse GCD conformity, symmetric ease-in-out curves |
| **Farming & anti-AFK** | `FarmingLane`, `FarmingCadence`, `MouseWiggle`, `AntiAFK`, `Realignment` | Circular yaw/pitch stability (`±180°`-safe), reflecting-barrier micro-wiggles, slow two-stage realignments, alternating lateral nudges, turnaround dwell regularity |
| **Etherwarp & movement** | `Etherwarp`, `AutoHeal`, `UniformDelay` | Continuous-sneak teleport chains, collinear teleport cadence, look-down heal/burst snaps, tick-quantized uniform delay distributions |
| **Fishing, combat & mining** | `Fishing`, `CombatCadence`, `SneakTiming`, `MiningVeinHop`, `TargetLock` | Bite-to-reel reaction spans (`!!!` armor stand + settled bobber dip fallback), balanced swing-edge cadence, target aim-point height clamping, quantized sneak intervals, vein-hop mining cadence |

### Visuals, alerts & configuration

- **Chat alerts** — prints `[+] Player <name> might be macroing (<FLAG>)` when a player crosses the configured alert threshold.
- **Through-walls ESP & tracers** — native MC 26.2 `Gizmos` bounding boxes, center-camera tracers, and floating score labels for flagged and watched players.
- **HUD & watch panel** — live flagged-player summary in any of 4 screen corners, plus a pinned `/md watch <player>` telemetry panel.
- **Mod Menu integration** — native settings screen from **Mod Menu → Configure** or `/md config`, persisted to `config/macro-detector/config.json`.
- **Telemetry export** — `/md export` writes a JSON report to `config/macro-detector/reports/`.

## Requirements

| Requirement | Version |
| --- | --- |
| Minecraft | `26.2` |
| Fabric Loader | `>= 0.19.0` |
| Fabric API | `0.161.0+26.2` (or compatible `26.2` build) |
| Java | `25+` |
| Mod Menu *(optional, recommended)* | `20.0.4` — enables the in-game settings screen |

## Installation

> [!NOTE]
> Macro Detector is a **client-side** mod (`environment: client`). You do not need to install it on a server.

1. Download `macro-detector-1.1.0+mc26.2.jar` from the [latest release](https://github.com/Ban950/Macro-Detector/releases/latest).
2. Drop the jar into your `.minecraft/mods` folder alongside Fabric API and (optionally) Mod Menu.
3. Launch Minecraft 26.2 with the Fabric profile.

## Usage

### Commands

| Command | Description |
| --- | --- |
| `/md config` | Open the native settings screen |
| `/md status` | Show engine status and currently flagged players |
| `/md top` | List the top 10 tracked players by score |
| `/md watch <player \| off>` | Pin a player to the live HUD telemetry panel |
| `/md inspect <player>` | Print a detailed per-check breakdown for a player |
| `/md alert <20-99>` | Set the chat alert threshold (%) |
| `/md hud` / `/md esp` / `/md tracer` | Toggle HUD, ESP boxes, or tracer lines |
| `/md self <on \| off>` | Toggle self-tracking for testing |
| `/md toggle` | Enable or disable the detection engine |
| `/md reset [player]` | Clear telemetry for one player or all players |
| `/md save` / `/md reload` | Save or reload `config/macro-detector/config.json` |
| `/md export` | Export a JSON telemetry report to `config/macro-detector/reports/` |

### Keybinds

| Key | Action | Notes |
| --- | --- | --- |
| `M` | Toggle the HUD overlay | Rebindable in Minecraft → Controls |

## Building from source

### Gradle (recommended, used by CI)

Requires JDK 25. The Gradle wrapper downloads everything else.

```bash
git clone https://github.com/Ban950/Macro-Detector.git
cd Macro-Detector
./gradlew build
```

The mod jar is written to `build/libs/macro-detector-1.1.0+mc26.2.jar`. `./gradlew build` also runs:

- `selfTest` — 34 behavioral unit tests (`DetectorSelfTest`)
- `monteCarloTest` — 2,000-session Monte-Carlo true-positive/false-positive calibration suite

Run either suite on its own with `./gradlew selfTest` or `./gradlew monteCarloTest`.

### Local script (`build.sh`)

If you already have a Gradle/Loom cache with the Minecraft 26.2 dependencies, the repo also ships a dependency-free javac pipeline:

```bash
./build.sh
```

`build.sh` compiles with JDK 25, packages the jar, verifies every mixin target against `minecraft-merged-deobf-26.2.jar` (`scripts/verify_mixins.sh`), and runs both test suites.

> [!TIP]
> `build.sh` reads Minecraft/Fabric jars from `~/.gradle/caches`. If they are missing, run `./gradlew build` once (or a Loom-based 26.2 project) to populate the cache.

## Project structure

```
├── .github/workflows/       CI and release workflows
├── gradle/wrapper/          Gradle 9.9.3 wrapper
├── resources/
│   ├── fabric.mod.json      Mod metadata and entrypoints
│   ├── macro-detector.mixins.json
│   └── assets/macro-detector/
├── scripts/verify_mixins.sh Mixin target verifier (javap against MC 26.2)
├── src/net/macrodetector/
│   ├── detectors/           15 behavioral checks + math utilities
│   ├── engine/              Detection engine and config model
│   ├── mixin/               Packet-level telemetry mixins
│   ├── model/               Assessment and sample types
│   ├── telemetry/           Trackers and rolling event window
│   ├── ui/                  Commands, HUD, ESP, Mod Menu screen
│   └── MacroDetectorMod.java
├── test/net/macrodetector/  Self-tests and Monte-Carlo suite
├── build.gradle             Fabric Loom build
├── build.sh                 Local javac build pipeline
└── CHANGELOG.md
```

## Contributing

Issues and pull requests are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md) for the build/test workflow and conventions. Release history lives in [CHANGELOG.md](CHANGELOG.md).

## License

Licensed under the [MIT License](LICENSE). Built by [xv_shadyxv](https://github.com/Ban950).
