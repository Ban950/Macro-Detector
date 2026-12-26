# Contributing to Macro Detector

Thanks for taking the time to contribute. Bug reports, feature ideas, and pull requests are all welcome.

## Reporting issues

Open an issue at <https://github.com/Ban950/Macro-Detector/issues> and include:

- Minecraft version, Fabric Loader version, Fabric API version, and Java version
- Whether Mod Menu is installed
- Steps to reproduce, expected vs. actual behavior
- Relevant lines from `logs/latest.log` (and `config/macro-detector/` if applicable)

## Development setup

Requirements: **JDK 25** (the Gradle wrapper provides Gradle 9.9.3).

```bash
git clone https://github.com/Ban950/Macro-Detector.git
cd Macro-Detector
./gradlew build
```

`./gradlew build` compiles the mod, builds `build/libs/macro-detector-1.1.0+mc26.2.jar`, and runs both verification suites:

- `./gradlew selfTest` — 34 behavioral unit tests
- `./gradlew monteCarloTest` — 2,000-session Monte-Carlo TP/FP calibration suite

If you have a populated Minecraft 26.2 Gradle/Loom cache, `./build.sh` runs the same checks through a plain `javac` pipeline and additionally verifies mixin targets against `minecraft-merged-deobf-26.2.jar`.

## Pull request checklist

- [ ] `./gradlew build` passes locally
- [ ] New detection logic has a true-positive and a false-positive test in `test/net/macrodetector/`
- [ ] Mixin changes still pass `scripts/verify_mixins.sh`
- [ ] Public commands and config keys are documented in `README.md`
- [ ] `CHANGELOG.md` has an entry under `[Unreleased]`

## Commit messages

Use [Conventional Commits](https://www.conventionalcommits.org/):

```
feat(detectors): add auto-jump cadence check
fix(mixin): heal coalesced rotation packets
docs: clarify Mod Menu requirement
```

## Code style

- Java 25, no new third-party dependencies unless discussed in an issue first
- Bounded loops and explicit caps for anything driven by network input
- Keep detection checks deterministic and pure where possible so the test suites can exercise them directly
