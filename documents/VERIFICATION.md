# VERIFICATION.md — environment log and authoritative results

Superseded rows from earlier campaigns were removed; their chronology is in
`HISTORY.md`, and the final status of each item is in `ISSUES.md`.

## Fix-plan revision, Phase 2 + Phase 4 (2026-12-25)

Same session environment as Phase 1 below. Full-suite runs after EACH phase used the
same commands; rows are the post-Phase-2/4 state.

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-25 | `./gradlew :core:compileKotlin :ops:compileKotlin :ui:compileDebugKotlin :reader:compileDebugKotlin :imageedit:compileDebugKotlin :app:compileDebugKotlin detekt --no-daemon` (after all Phase 2 + Phase 4 edits) | L2/L1 | **PASS** — BUILD SUCCESSFUL, detekt clean, NO baseline expansion (new findings from my own code were fixed in code: wrapped lines, split helpers, explicit `@Suppress` on three refactor-renamed functions carrying inherited debt) |
| 2026-12-25 | `bash Tests/run-tests.sh . core ops reader app` (full new package after Phase 2) | L2 | **PASS** — 20 tests, 0 failures, 0 errors |
| 2026-12-25 | `python3 Tests/verify_manifest.py .` | L1 | **PASS** — 13 build-file hashes match |
| 2026-12-25 | M2/M17/M5/M6/M7/M9/M15/M13/M12/M16/M14/M8/H7/H8 | L0 | Source review done, per-entry in ISSUES.md (M1/M3/M4/M16 have the 5 new tests above; the rest are compile-verified only) |
| 2026-12-25 | Device matrix for Phase 2/4 fixes | L4 | **NOT RUN** — no device this session |

## Fix-plan revision, Phase 1 (2026-12-25)

Environment this session (differs from the earlier blocked rows): Linux sandbox,
~4 GB RAM, 8 GB free disk. Corretto JDK 21 (`/home/z/my-project/jdk`, full JDK with
`javac`; the preinstalled `java-21-openjdk-amd64` is a JRE without one). Android SDK
`/home/z/my-project/android-sdk` (cmdline-tools + `platforms;android-36`,
`build-tools;35.0.0`, licenses accepted). Unlike the earlier passes,
`services.gradle.org`, `dl.google.com` and `repo.maven.apache.org` were all REACHABLE
(curl 200 on artifact paths), so the Gradle wrapper and dependencies downloaded
normally. `local.properties` (git-ignored) points at the SDK.

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-25 | `./gradlew :core:compileKotlin :ops:compileKotlin :ui:compileDebugKotlin :reader:compileDebugKotlin :imageedit:compileDebugKotlin :app:compileDebugKotlin --no-daemon` (before Phase 1 edits, baseline) | L2 | **PASS** — BUILD SUCCESSFUL, all six modules |
| 2026-12-25 | `./gradlew detekt --no-daemon` (baseline, before Phase 1 edits) | L1 | **PASS** — all six modules, no new baseline entry |
| 2026-12-25 | `./gradlew <same compile tasks> detekt --no-daemon` (after all six H fixes) | L2/L1 | **PASS** — BUILD SUCCESSFUL; detekt clean with NO baseline expansion (2 transient new findings in my own code were fixed by wrapping a line and splitting a helper; signatures changed by H2/H3 woke three previously baselined suppressions, now explicit `@Suppress` annotations in code) |
| 2026-12-25 | `bash Tests/run-tests.sh . app` (H1, H6) | L2 | **PASS** — 5 tests, 0 failures, 0 errors |
| 2026-12-25 | `bash Tests/run-tests.sh . core` (H2) | L2 | **PASS** — 5 tests, 0 failures, 0 errors |
| 2026-12-25 | `bash Tests/run-tests.sh . ops` (H4, H5) | L2 | **PASS** — 5 tests, 0 failures, 0 errors |
| 2026-12-25 | `bash Tests/run-tests.sh . reader` (H3) | L2 | **PASS** — 1 test, 0 failures, 0 errors (real one-page PDF parsed by the :core parser) |
| 2026-12-25 | `bash Tests/run-tests.sh . core ops reader app` (full new package) | L2 | **PASS** — 16 tests, 0 failures, 0 errors |
| 2026-12-25 | `python3 Tests/verify_manifest.py .` | L1 | **PASS** — 13 build-file hashes match |
| 2026-12-25 | Original external test package (706 tests) | L2 | **BLOCKED** — not in the supplied archive (ISSUES.md TEST-4) |
| 2026-12-25 | Device/emulator matrix for the H fixes | L4 | **NOT RUN** — no device this session |

## UX remediation WU-2 to WU-7 (2026-12-25)

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-25 | detekt-cli 1.23.8, `app ui reader imageedit core`, repo config and existing baselines | L1 | 0 findings |
| 2026-12-25 | kotlinc 2.0.21 without Android classpath, filtered to syntax errors | L1 | None; types NOT checked |
| 2026-12-25 | Scripts: missing imports (heuristic), string keys ar/en, theme token names | L1 | One missing import found and fixed |
| 2026-12-25 | Gradle compile, `Tests/` suite (not in archive), device matrix | L2/L4 | BLOCKED / NOT RUN |

## Calm Blue batches 2-8 (2026-12-24)

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-24 | kotlinc 2.0.21 without Android classpath | L1 | No syntax errors; types NOT checked |
| 2026-12-24 | detekt-cli 1.23.8 (`app`, `ui`, `reader`, `imageedit`), compared with batch 1 | L1 | No new findings |
| 2026-12-24 | Gradle compile, tests, device rendering | L2/L4 | BLOCKED / NOT RUN |

## Calm Blue batch 1 (2026-12-24)

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-24 | Source diff review of the changed files | L0 | Done |
| 2026-12-24 | Contrast script over both palettes (41 pairs each, 4.5:1 text, 3:1 control borders) | L1 | PASS |
| 2026-12-24 | grep for the old accent/canvas/palette names in `*.kt`, `*.xml`, `*.css` | L1 | 0 matches |
| 2026-12-24 | Gradle compile, `detekt` | L1/L2 | BLOCKED: `services.gradle.org`, `dl.google.com`, `repo1.maven.org` refused by the sandbox network policy |
| 2026-12-24 | External test package | L2 | BLOCKED: `Tests/` is not in the supplied archive |
| 2026-12-24 | Device rendering | L4 | NOT RUN |

## Environment

- Sandbox: Linux, 2 cores. RAM changed during the redesign pass from ~4 GB to 8 GB when
  the VM was replaced; all commands below are single-process runs with `--no-daemon`.
- JDK 17 (Temurin, downloaded to `/tmp/tools/jdk17`), Android SDK
  `/tmp/tools/sdk` (`platforms;android-36`, `build-tools;36.0.0` and `35.0.0`,
  `platform-tools`); Gradle wrapper 8.11.1. Both live outside the workspace and must be
  reinstalled after a checkpoint restore (ENV-4).
- On the 4 GB machine the default Gradle + Kotlin daemon pair was killed by the OOM
  killer. Guard used for every command:
  `--no-daemon --max-workers=1 -Dkotlin.compiler.execution.strategy=in-process`.
- Detekt baseline: the root `build.gradle.kts` wires `<module>/config/detekt/baseline.xml`.
  `core`, `ops` had a baseline only for `core` before this pass; `app`, `reader` and `ui`
  received a baseline in this pass (DTK-4).

## Editorial Dark redesign pass (2026-12-23) — authoritative for this tree

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-23 | `./gradlew :app:compileDebugKotlin` (after the 12-file fix, M3 still on the classpath) | L2 | FAIL → 3 errors (missing `dp` import, `LocalOpenDrawer` read inside a lambda, missing `roles` import); all three fixed |
| 2026-12-23 | `grep -rn "androidx.compose.material3" --include=*.kt .` | L1 | 0 matches |
| 2026-12-23 | `./gradlew :core:compileKotlin :ops:compileKotlin :reader:compileDebugKotlin :imageedit:compileDebugKotlin :ui:compileDebugKotlin :app:compileDebugKotlin` | L2 | **PASS — BUILD SUCCESSFUL, 0 errors** (with M3 removed and the three Compose deps added) |
| 2026-12-23 | `python3 Tests/verify_manifest.py .` | L1 | **PASS — "source tree matches OpenFileManager 0.8.8-debugged"** |
| 2026-12-23 | `bash Tests/run-tests.sh . --all` | L2 | **PASS — BUILD SUCCESSFUL, 703 tests, 0 failures, 0 errors** (core 231, ops 137, app 296, reader 5, imageedit 30, ui 4; counts read from `build/test-results` XML) |
| 2026-12-23 | `./gradlew detekt` | L1 | **PASS — BUILD SUCCESSFUL**, 0 reported issues in `core`, `ops`, `imageedit`, `app`, `reader`, `ui` |
| 2026-12-23 | `find */src/test -maxdepth 0` after the suite | L1 | PASS — no output (the runner restored every source module) |

### Findings and fixes during this pass

| Check | Result |
|---|---|
| First `:app` compile with M3 removed | 677 errors, almost all in `:ui`: `Unresolved reference 'foundation'`, `'animation'`, `Box`, `Column`. Cause: `:ui` never declared Compose Foundation/UI/Animation; M3 supplied them transitively. Fixed by adding `compose-ui`, `compose-foundation`, `compose-animation` to the catalog and to `app`, `ui`, `reader`, `imageedit`. |
| First `./gradlew detekt` | `:app:detekt` failed with 153 style findings (MaxLineLength 58, MagicNumber 24, FunctionNaming 16, CyclomaticComplexMethod 15, LongMethod 11, others). `:app` never had a baseline. |
| Second `./gradlew detekt` | `:core:detekt` failed with 3 findings that were hidden by an up-to-date task before: `TooManyFunctions` on `OpRecovery`, `ReturnCount` in `recoverRename`, one `MaxLineLength`. Two were fixed in code, `TooManyFunctions` got a justified `@Suppress`. |
| Third `./gradlew detekt` | `:imageedit:detekt` failed with 14 `MaxLineLength` findings from the redesign migration; all 14 lines were wrapped in code. |
| Fourth `./gradlew detekt` | `:reader:detekt` failed (~100 findings) and `:ui:detekt` was next in line. Both modules never had a baseline; a baseline was generated for each (DTK-4). |
| Final `./gradlew detekt` | PASS. `app`, `reader` and `ui` pass through their baselines; `core`, `ops`, `imageedit` pass on code. |
| Test run interrupted by the user on the 4 GB VM | The runner left `Tests/.backup`, a stale `Tests/.run.lock` and staged `*/src/test` trees. The next run reclaimed the lock, recovered the backups before manifest verification, and passed; no test tree remained afterwards. |

## Final polish pass (2026-12-23, late)

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-23 | `./gradlew :ui:compileDebugKotlin :imageedit:compileDebugKotlin :app:compileDebugKotlin detekt` | L1/L2 | FAIL twice, then **PASS** — `:app:detekt` first reported `TooManyFunctions` (12) and `ReturnCount` (3) in `OfmActivity`; both were removed in code (the prompt logic is a property lambda), not baselined |
| 2026-12-23 | `bash Tests/run-tests.sh . --all` | L2 | **PASS** — exit 0, BUILD SUCCESSFUL; 706 tests, 0 failures, 0 errors, 0 skipped (107 result XML files; `core`/`ops` were up-to-date, the four Android modules re-ran) |
| 2026-12-23 | `python3 Tests/verify_manifest.py .` | L1 | **PASS** — "source tree matches OpenFileManager 0.8.8-debugged" |
| 2026-12-23 | `./gradlew :app:assembleDebug` | L2 | **PASS** — 79,235,430 bytes, SHA-256 `0ce46452…`, `versionCode` 25; installed on `phone-bold-panther` |
| 2026-12-23 | Long folder (60 files), scroll to `file_24`, open and close the drawer | L4 | **PASS** — the same rows (`file_24`…`file_32`) are at the same place in the screenshots before and after; the drawer closed from the scrim |
| 2026-12-23 | Image editor Compare: tap, tap again | L4 | **PASS** — tap 1 showed the unrotated original with the accent tint, tap 2 returned to the rotated image |
| 2026-12-23 | Image editor Compare: hold 1.5 s | L4 | **PASS** — the original is shown while held (pressed indication visible) and the sticky state is unchanged after release |
| 2026-12-23 | Image editor Compare: Tab to the button + Enter | L4 | **PASS** — keyboard activation toggled compare on (accent tint, original shown) |
| 2026-12-23 | Image editor Compare with TalkBack | L4 | **NOT RUN** — TalkBack speech was not enabled in this pass |
| 2026-12-23 | Sheets: file action sheet, save sheet (portrait), sort sheet in landscape | L4 | **PASS with a finding** — portrait sheets sit above the navigation bar and start below the status bar; the landscape sort sheet starts at y=96 under the status bar. In landscape its ascending/descending chip row is clipped at the bottom (BUG-15) |
| 2026-12-23 | Home after relaunch | L4 | **PASS** — the used/free sentence renders in the proportional body face |
| 2026-12-23 | POST_NOTIFICATIONS: clear `user-set`/`user-fixed`, relaunch, then delete one file | L4 | **PASS** — no prompt at launch; the system dialog appeared when the delete was confirmed; "Don't allow" was chosen and the delete still finished (59 files left, the target gone) |
| 2026-12-23 | `logcat -d -t 400 *:E` after the pass | L4 | **PASS** — no `FATAL` and no `org.openfilemanager` error lines |
| 2026-12-23 | Archive `ofm3.zip` rebuilt with `*/.gradle/*` and `*/.kotlin/*` excluded | L0 | **PASS** — `unzip -t` clean, 0 entries under any `build/` directory, no `build-logic/.gradle` or `build-logic/.kotlin` entries |

## Static-review defect pass (2026-12-23, evening)

| Date | Check | Level | Result |
|---|---|---|---|
| 2026-12-23 | `./gradlew :ui:compileDebugKotlin :imageedit:compileDebugKotlin :app:compileDebugKotlin` | L2 | **PASS** — BUILD SUCCESSFUL, 0 errors (after the detekt-driven `OfmSlider` and `HomeScreen` refactors) |
| 2026-12-23 | `./gradlew :ui:compileDebugKotlin :app:compileDebugKotlin detekt` | L1 | **PASS** — all six modules; `:ui:detekt` ran again after the slider refactor. No new baseline entries were added. |
| 2026-12-23 | `python3 Tests/verify_manifest.py .` | L1 | **PASS** — "source tree matches OpenFileManager 0.8.8-debugged" (no build file changed) |
| 2026-12-23 | `bash Tests/run-tests.sh . --all` | L2 | **PASS** — BUILD SUCCESSFUL, exit code 0 |
| 2026-12-23 | `./gradlew :app:assembleDebug` | L2 | **PASS** — debug APK 80,562,230 bytes, SHA-256 `30a196af…`, `versionCode` 25 |
| 2026-12-23 | Install, app locale `ar-SA`, system dark mode, launch | L4 | **PASS** — home renders RTL, quick-access cards start from the reading-start (right) edge, no crash |
| 2026-12-23 | Drawer: open from the menu, drag right to close | L4 | **PASS** — in RTL the panel sits on the right with its divider on the inner (left) edge; a rightward drag closed it |
| 2026-12-23 | Delete confirm dialog: tap outside at (40,700) | L4 | **PASS** — the dialog stayed open (before the fix any outside tap answered the dialog as SKIP) |
| 2026-12-23 | File list: pull down, release | L4 | **PASS (smoke)** — list intact, no pointer-stuck indicator node, no crash |
| 2026-12-23 | `logcat -d -t 400 *:E` after the pass | L4 | **PASS** — no `FATAL`/`AndroidRuntime` lines |

### Not device-checked in this pass

Sliders and color pickers (image editor / text editor), keyboard-open dialogs, TalkBack,
the English pass, the file-conflict dialog itself (only a generic confirm dialog was
used for the outside-tap check), pull-to-refresh with a real refresh, sheet drag-dismiss,
and the `MiniPlayer`/`ActionBar` divider (no playback was started).

## Second static-review pass (2026-12-23, late)

Source review of `ofm2` findings; every item was confirmed in the code before editing.
Commands below ran in this tree on 2026-12-23 (JDK 17 in `/tmp/tools/jdk17`, SDK in
`/tmp/tools/sdk`).

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-23 | `:ui:compileDebugKotlin :reader:compileDebugKotlin :imageedit:compileDebugKotlin :app:compileDebugKotlin` | L2 | **PASS** — BUILD SUCCESSFUL (three attempts: fixed a `stringResource` call inside a semantics lambda, two missing imports) |
| 2026-12-23 | `./gradlew detekt` (all six modules) | L1 | **PASS** — after fixing new findings in code (MagicNumber, MaxLineLength, LongMethod/TooManyFunctions in `TextEditorPanels`, CyclomaticComplexMethod 16 in `OfmIconButton`); the two stale `OfmTheme.kt` MagicNumber entries were removed from `ui/config/detekt/baseline.xml`; the existing `OfmIconButton` (`ui`) and `leafVisibleInsideRoots` (`app`) entry texts were refreshed after their signatures changed |
| 2026-12-23 | `python3 Tests/verify_manifest.py .` | L1 | **PASS** — `source tree matches OpenFileManager 0.8.8-debugged` |
| 2026-12-23 | `bash Tests/run-tests.sh . --all` | L2 | **PASS** — exit 0, 706 tests, 0 failures, 0 errors (sum of the module XML reports). The first run failed one new test (`LeafVisibilityTest.unresolvable parent path fails closed`): the assumption that a symlink loop makes `canonicalPath` throw was wrong. The provider function now takes an injectable `canonicalParentOf` mapper so the fail-closed path is tested directly; rerun green |
| 2026-12-23 | `./gradlew :app:assembleDebug` (user-authorized in this request) | L2/L3 | **PASS** — final APK `app/build/outputs/apk/debug/app-debug.apk`, 79,235,430 bytes, SHA-256 `4b923513dd564d964876ebc48fe4ecb518eb21fe3d3e28243e5c9fff65b66019`, versionCode 25. An earlier build of the same pass (`b6c0e057…`, 79,046,633 bytes) is the one installed on the phone; the only later source change was the provider null-check refactor |

### Device pass (Android 16 phone `phone-bold-panther`, 720x1440, dark)

| Check | Level | Result |
|---|---|---|
| Fresh install, Arabic (`ar-SA`), launch | L4 | **PASS** — the new POST_NOTIFICATIONS prompt appears before any file operation; tapping **Don't allow** left the app running and the home screen usable |
| Arabic home | L4 | **PASS** — used/free line now uses the monospace style with Latin digits in an RTL layout; quick-access grid rows render |
| Arabic drawer | L4 | **PASS** — title and items start below the status bar while the panel background stays edge to edge; the accessibility tree while open contains only drawer items (background content hidden) |
| English (`en`) home and Settings | L4 | **PASS** |
| `SingleChoiceDialog` (Settings → Theme), portrait | L4 | **PASS** — all three options plus Cancel visible; the options column scrolls if the list grows |
| Rotation to landscape while the dialog was open | L4 | **NOT RUN as intended** — the activity recreation dismissed the dialog before the screenshot; the landscape dialog was not seen |
| TalkBack on the open drawer | L4 | **INCONCLUSIVE** — TalkBack reported `Checking info…` (Play services overlay) and returned no speech; not a pass |
| Compare hold/tap, colour sliders, keyboard-open dialogs, sheet drag, conflict dialog | L4 | **NOT RUN** — no reachable path was opened in the time available |

NOT VERIFIED: L5 release/R8/signing, lint, instrumentation tests, and every device row
listed as not run above.

## Historical result — 2026-12-23 pass before the redesign (superseded)

Compile of the five non-UI modules passed; `python3 Tests/verify_manifest.py .` passed;
the external suite reported 703 tests / 0 failures; `:core:detekt :ops:detekt
:imageedit:detekt` reported 0 issues. Those rows describe the pre-redesign tree.

## Device pass on an Android 16 phone (2026-12-23, user-authorized)

Environment: cloud Android phone (Emuly, `phone-bold-panther`, API 36, 360x720 dp).
The APKs below are **debug** builds, unsigned for release and not distributed.

| Date | Command / check | Level | Result |
|---|---|---|---|
| 2026-12-23 | `./gradlew :app:assembleDebug` | L2/L5-debug | **PASS** — `app/build/outputs/apk/debug/app-debug.apk`, 78,997,245 bytes (first) / 79,833,794 bytes (final), `versionCode` 25 |
| 2026-12-23 | install `app-debug.apk` on the phone (`install -r`) | L4 | **PASS** — `stage: succeeded`, package `org.openfilemanager.app`, SHA-256 `d9572bfe…` for the installed build |
| 2026-12-23 | Grant all-files access, system dark mode on, open app | L4 | **PASS** — Editorial Dark palette renders (black canvas, lime accent); the light palette is used when the system is light |
| 2026-12-23 | Browse: home, drawer, `Download` list, grid mode, search, sort sheet, long-press selection, settings, `notes.txt` in the text editor, image viewer, back navigation | L4 | **PASS** — all screens rendered, no crash, no ANR in `app-events` |
| 2026-12-23 | Meta line on a 360 dp screen | L4 | **FAIL then PASS** — first build showed `29 B · TXT · Dec 23, …` (UI-2); after the `MetaLine` fix the row shows `29 B · TXT · Dec 23, 2026`, and a 2-line name wraps inside its grid cell |
| 2026-12-23 | `./gradlew :ui:detekt :app:detekt` | L1 | **PASS** after wrapping the one long line the `NoticeLine` refactor introduced; `:app:detekt` clean, `:ui:detekt` clean |

### Device checks that were NOT done

- Media/library, player, PDF/DOCX/PPTX readers, image editor, recovery center, operation
  history, conflict/recovery dialogs and the archive screens were not opened.
- Arabic (RTL) layout, TalkBack/accessibility, rotation, and process-death restore were
  not exercised.
- The final APK (with the wrapped line only) was built but not reinstalled; the phone ran
  the build that contains every behavioural change.

## NOT VERIFIED

- The screens and flows listed under "Device checks that were NOT done" above (UI-1).
- **L5 release**: no release build, no R8/minification run, no signing. Only a debug APK
  was built, at the user's request, for the device test.
- **Lint and instrumentation tests** were not run.
