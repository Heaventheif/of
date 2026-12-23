# VERIFICATION.md — environment log and authoritative results

Superseded check rows from earlier campaigns were removed. Their chronology is in
`HISTORY.md`; the final status of each item is in `ISSUES.md`.

## Environment

- Sandbox: Linux, 2 cores, ~4 GB RAM. One Gradle command at a time, `--no-daemon`.
- JDK 17 (Temurin 17.0.21.1, `JAVA_HOME=$HOME/.local/jdk`); Android SDK
  `platforms;android-36` + `build-tools;35.0.0`; Gradle wrapper 8.11.1.
  `local.properties` is git-ignored and excluded from the source archive.
- Compile and detekt commands use
  `-Dorg.gradle.workers.max=1 -Dkotlin.compiler.execution.strategy=in-process` to fit
  the 4 GB sandbox. Tests run through the official runner (`Tests/run-tests.sh`).
- Detekt baseline: the root `build.gradle.kts` wires
  `<module>/config/detekt/baseline.xml`. Only `core` has a baseline file
  (`core/config/detekt/baseline.xml`). The baseline was not edited in this pass.

## Final pass (2026-12-23) — authoritative for this tree

Environment: Temurin JDK 17.0.21.1+1, Android SDK platform 36 + build-tools 35.0.0,
Gradle 8.11.1 (see Environment above).

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-23 | `./gradlew --no-daemon -Dorg.gradle.workers.max=1 -Dkotlin.compiler.execution.strategy=in-process :core:compileKotlin :ops:compileKotlin :reader:compileDebugKotlin :imageedit:compileDebugKotlin :app:compileDebugKotlin` | L2 | PASS — BUILD SUCCESSFUL |
| 2026-12-23 | `python3 Tests/verify_manifest.py .` | L1 | PASS — "source tree matches OpenFileManager 0.8.8-debugged" |
| 2026-12-23 | `bash Tests/run-tests.sh . --all` | L2 | **PASS — BUILD SUCCESSFUL, 703 tests, 0 failures, 0 errors** (core 231, ops 137, app 296, reader 5, imageedit 30, ui 4; per-module counts from `build/test-results` XML after the run) |
| 2026-12-23 | `./gradlew --no-daemon -Dorg.gradle.workers.max=1 -Dkotlin.compiler.execution.strategy=in-process --continue :core:detekt :ops:detekt :imageedit:detekt` | L2 | **PASS — BUILD SUCCESSFUL**, 0 issues in all three modules; baseline unchanged |
| 2026-12-23 | `find Tests/suites -name '*.kt' \| wc -l` | L1 | 105 files, matching `Tests/manifest.json` (app 50, core 35, imageedit 5, ops 13, reader 1, ui 1) |
| 2026-12-23 | `find app core imageedit ops reader ui -type d \( -name test -o -name androidTest \) -path "*/src/*"` | L1 | PASS — no output (no test tree in any source module) |

### Test runs during the 2026-12-23 pass

| Check | Result |
|---|---|
| First full run after the fixes | 4 core failures: `ResumeRecoverabilityTest` (3) and `TerminalStateGuardTest` (1) still requested folder-on-folder `REPLACE` merge, which the fix intentionally changed to safe replacement. Those tests now use `ConflictPolicy.MERGE` for the merge-enumeration paths. |
| Second full run | 2 imageedit failures in the new `CutSmoothingSessionTest`: float rounding from crop-session clamping and an auto-straighten crop retained at zero rotation. Fixed `applyFreeRotation` to recognize an auto-straighten crop and updated the assertion to compare within 0.05 px. |
| First detekt run | 11 core + 7 imageedit findings (new complexity/long-parameter/magic-number items). Fixed/suppressed in code; baseline not edited. |
| Final full run + final detekt | PASS — 703 tests, 0 failures, 0 errors; detekt 0 issues |

## Historical result — 2026-12-22 pass (superseded by 2026-12-23 above)

The rows below are historical results from the previous pass, recorded with that pass's
environment (including its stated build-tools version):

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-22 | `./gradlew --no-daemon -Dorg.gradle.workers.max=1 -Dkotlin.compiler.execution.strategy=in-process :core:compileKotlin :ops:compileKotlin :reader:compileDebugKotlin :imageedit:compileDebugKotlin :app:compileDebugKotlin` | L2 | PASS — BUILD SUCCESSFUL |
| 2026-12-22 | `python3 Tests/verify_manifest.py .` | L1 | PASS — "source tree matches OpenFileManager 0.8.8-debugged" |
| 2026-12-22 | `bash -n Tests/run-tests.sh` | L1 | PASS |
| 2026-12-22 | `bash Tests/run-tests.sh . --all` | L2 | **PASS — BUILD SUCCESSFUL, 687 tests, 0 failures, 0 errors** (core 223, ops 135, app 293, reader 5, imageedit 27, ui 4; 102 `.kt` files in `Tests/suites`). Per-module counts read from `build/test-results` XML after the run. |
| 2026-12-22 | `./gradlew --no-daemon -Dorg.gradle.workers.max=1 -Dkotlin.compiler.execution.strategy=in-process --continue :core:detekt :ops:detekt :imageedit:detekt` | L2 | **PASS — BUILD SUCCESSFUL**, 0 issues in all three modules (previous run failed with 23 core + 4 imageedit findings; fixed/suppressed in code, baseline unchanged) |
| 2026-12-22 | `find app core imageedit ops reader ui -type d \( -name test -o -name androidTest \) -path "*/src/*"` | L1 | PASS — no output (no test tree in any source module) |
| 2026-12-22 | `find Tests/suites -name '*.kt' \| wc -l` | L1 | 102 files, matching `Tests/manifest.json` (app 49, core 34, imageedit 4, ops 13, reader 1, ui 1) |

### Test runs during this pass (before the final green run)

| Check | Result |
|---|---|
| First full run after adding the WU-F tests | 1 failure: the new timeout test first expected `INTERRUPTED` with the conflict pending; the engine finished normally. Test reshaped with a third source so cancellation fires between items. |
| Second full run | 1 failure: `journal.op(...).ok` was 0 while the outcome was `ok=1`. This exposed a real L17 gap: `FileOpEngine.batch` journaled the cancelled state with 0/0/0 before the orchestrator's timeout recount, and the L12 "same state is final" guard dropped the recount. Fixed in `FileOpEngine` to journal the item-derived `done/failed/skipped` counts. |
| Final full run (row above) | PASS — 687 tests, 0 failures, 0 errors |

### Detekt detail (final run)

- All findings reported by the earlier failing run (23 weighted in `:core:detekt`,
  4 in `:imageedit:detekt`, 0 in `:ops:detekt`) were fixed with line wrapping,
  small refactors, or targeted `@Suppress` annotations with justification; no
  behavior change. `:core:detekt`, `:ops:detekt` and `:imageedit:detekt` now pass.
- `Arithmetic`/app/reader/ui detekt tasks were not run; lint was not run.

## NOT VERIFIED

- **L4 device/emulator**: content-URI permissions, Coil/ExoPlayer, editor UI (loupe,
  banner, sliders, dialog buttons), Home/Recent/Browser scroll behavior, media
  playback and provider create behavior were never run on a device.
- **L5 release/R8**: no release build or R8/minification run; keep rules are
  source-level only (`ProguardEnumKeepTest` is an L1 source scan).
- Packaging (`assembleDebug`/`assembleRelease`), lint, instrumentation tests, and
  detekt on `app`, `reader`, `ui` were not run.
