# REPORT.md — OpenFileManager 0.8.8-debugged

## Fix-plan revision (2026-12-25, current)

Phase 1 (critical bugs H1-H6) is DONE: all six fixes compiled (L2), `./gradlew detekt`
passes with NO baseline expansion (L1), and the new external test package runs
16 regression tests with 0 failures (L2). Old 706-test suite BLOCKED (TEST-4).
Phase 2 is DONE except three UNCONFIRMED items (M10 player, M11 MediaLibrary,
M18 ZipModel name validation — no defect found in this revision); Phase 3 (UI/a11y)
and Phase 4 are described below. No device this session: dialog/binder/lifecycle
behavior is NOT device verified.

| Unit | Scope | Status |
|---|---|---|
| P1 | H1 staging-root jail (BUG-16) | DONE — L2 |
| P1 | H2 direct-placement conflict resolver (BUG-17) | DONE — L2 |
| P1 | H4 recovery acknowledgement gate (BUG-18) | DONE — L2 |
| P1 | H3 PDF search/scan delivery (BUG-19) | DONE — L2 |
| P1 | H6 clip grant window (BUG-20) | DONE — L2 |
| P1 | H5 timeout settle + INTERRUPTED fallback (BUG-21) | DONE — L2 |
| P0 | baseline: compile, detekt, test package | DONE (old suite BLOCKED — TEST-4) |
| P2 | M1, M2, M3, M4, M13, M15, M17 operations | DONE — L2 (M2/M17 L0+compile; M1/M3/M4 tested) |
| P2 | M5, M6, M7, M9 files | DONE — L2 (L0+compile) |
| P2 | M12, M16 memory | DONE — L2 (L0+compile) |
| P2 | M8 HomeScreen cleanup | DONE — L2 (dead code removed; no defect found) |
| P2 | M10 player, M11 MediaLibrary, M18 ZipModel names | UNCONFIRMED — no defect found in this revision |
| P2 | M14 pull-to-refresh retract | DONE — L2 (L0+compile) |
| P3 | progress strip, selection bars, settings, snackbar backlog, a11y | OPEN — not attempted this session |
| P4 | H7 KDoc corrected; H8 duplicate IDs renumbered, REPORT contradictions fixed, PITFALLS orphan line removed | DONE |
| Final | old test suite | BLOCKED (TEST-4); new package 20 tests PASS |

## UX remediation (2026-12-25)

WU-1 to WU-7 are IMPLEMENTED at source level; earlier passes could not compile them
(repositories blocked). In THIS session the full tree — which includes these changes —
compiles (all six modules), `detekt` passes with no new baseline entry, and the new
external suite runs 20 regression tests green. NOT seen on a device. See CHANGES.md
for scope and VERIFICATION.md for the checks that ran.

## Calm Blue redesign (2026-12-24)

Batches 1-8 are IMPLEMENTED; the current tree (which includes them) compiles and
detekt passes this session, but they remain **not device-verified** (ISSUES.md UI-17).
The sections below describe the earlier Editorial Dark tree.

## Current state

Phase: **Editorial Dark redesign** (v0.8.8-debugged), completed 2026-12-23/24: the
`:ui` design system replaced Material 3 (all six modules compiled, suite + detekt green
at the time), a debug APK was device-checked on an Android 16 phone for the main
browsing screens, and four defect/polish passes fixed the external reviews' findings
(drawer RTL, dialog scrim, slider RTL/brush, pull-to-refresh, sheet drag, home layout,
POST_NOTIFICATIONS at first operation, provider fail-closed, apostrophe-safe
redaction, DOCX WebView background, theme tokens). Details: `VERIFICATION.md`
("Static-review defect pass", "Second static-review pass", "Final polish pass") and
`ISSUES.md` (BUG-22…SEC-8).

## True as of the 2026-12-23/24 passes (historical)

- Final polish pass: `:ui`/`:imageedit`/`:app` compile, `./gradlew detekt` passes for all
  six modules with no new baseline entry, `verify_manifest.py` passes, the external
  suite has 706 tests / 0 failures, and `:app:assembleDebug` produced a
  79,235,430-byte APK (`0ce46452…`) installed on the phone.
- One open finding from the device pass: the landscape sort sheet clips its bottom chip
  row (ISSUES.md BUG-15).

- `:core`, `:ops`, `:ui`, `:reader`, `:imageedit`, `:app` all compile
  (`compileDebugKotlin`/`compileKotlin` — BUILD SUCCESSFUL, 0 errors).
- `:app`'s 256 redesign compile errors in 12 files are fixed. M3 `Scaffold`/`TopAppBar`,
  `AlertDialog`, `PullToRefreshBox`, `SmallFloatingActionButton`, `OutlinedTextField`,
  `Card`/`CardDefaults` and `OfmProgress { }` lambdas are replaced by the OFM API.
- Material 3 is gone: no `androidx.compose.material3` import in any `.kt` file and no
  `compose-material3` entry in `gradle/libs.versions.toml` or the four build files.
  The four modules now declare `compose-ui`, `compose-foundation` and `compose-animation`
  explicitly, because M3 used to supply them transitively.
- Phase 0 polish done: single row divider in the browser, folder colour tokens
  `#C5F36A`/`#172100`, monospace meta text only for LTR parts, Editorial Dark tokens in
  `reader/src/main/assets/docx/reader.css`.
- `python3 Tests/verify_manifest.py .` — PASS after hashing the changed build files.
- `bash Tests/run-tests.sh . --all` — BUILD SUCCESSFUL, **706 tests, 0 failures,
  0 errors** (latest run; the 703 figure belongs to the redesign pass).
- `./gradlew detekt` — BUILD SUCCESSFUL for all six modules, also after the
  static-review fixes; no baseline entry was added for new code.
- Static-review pass: `:ui`/`:imageedit`/`:app` compile, `detekt` and
  `Tests/run-tests.sh . --all` (exit 0) pass; a new debug APK was installed and the RTL
  home, drawer drag-to-close and the dialog outside tap were seen on the phone.
- Second static-review pass: all four Android modules compile, `./gradlew detekt` passes
  for all six modules with no new baseline entry, `verify_manifest.py` passes, the
  external suite runs 706 tests with 0 failures, and `:app:assembleDebug` produces a
  79,046,633-byte APK (`b6c0e057…`) that was installed on the phone.
- Second pass device rows: POST_NOTIFICATIONS prompt + denial path, Arabic home, Arabic
  drawer (insets, background hidden from the accessibility tree), English home and
  Settings, and the Theme `SingleChoiceDialog` in portrait.
- `styles.xml` uses the Material Components XML theme (`libs.material`), not Compose M3;
  that dependency stays on purpose.

## Not true / unverified (carries over until a device pass)

- **Final polish pass not verified:** TalkBack activation of Compare (keyboard Enter was
  verified instead), the pixel-level face of the Arabic file-size part, and every
  earlier unverified item below.
- **Seen on a phone in earlier passes:** permission gate, home, drawer, file list/grid,
  search, sort sheet, selection bar, settings, text editor, image viewer, and in Arabic
  (RTL) the home screen, the drawer open/close and a confirm dialog. Still not seen:
  media/library, player, readers, sliders, colour pickers, keyboard-open dialogs,
  TalkBack, the English pass, the file-conflict dialog itself and the mini-player
  divider (ISSUES.md UI-1, BUG-22…UI-4).
- **Still unverified on a device:** TalkBack for Compare, colour/HSV sliders, the
  landscape single-choice dialog, keyboard-open dialogs, sheet drag-to-dismiss, the
  file-conflict dialog and the night palette after the colour change.
- **Debug APK only.** `app/build/outputs/apk/debug/app-debug.apk` was built for the device
  test at the user's request; no release build, R8 or signing was run (L5 not verified).
- L4 device behaviour is unverified: content-URI permissions, Coil/ExoPlayer, SAF flows
  (ISSUES.md DEV-1).
- L5 release/R8, lint, packaging and instrumentation tests were not run.
- `app`, `reader` and `ui` now carry detekt baselines that record pre-existing style debt
  (ISSUES.md DTK-4); those findings are suppressed, not fixed.
- Cache dedupe (RISK-1) and the archive/reader cache fallback (DEBT-1) are still open.

## Work units — Editorial Dark redesign

| ID | Scope | Status |
|---|---|---|
| R1 | Fix the 256 `:app` compile errors (12 files) | DONE — L2 compile verified |
| R2 | Phase 0 polish (divider, folder tokens, meta font, reader CSS, styles.xml) | DONE — L0/L2 verified |
| R3 | Remove Material 3 and declare the Compose dependencies it hid | DONE — L1 grep = 0, L2 compile verified |
| R4 | Refresh `Tests/manifest.json` build-file hashes | DONE — L1 verifier PASS |
| R5 | Make detekt green in all six modules | DONE — L1 detekt PASS (DTK-4 baselines) |
| R6 | Update the report set | DONE |
| R7 | Visual check of the key screens | PARTIAL — L4 on an Android 16 phone; one defect found and fixed (UI-2), other flows unopened (UI-1) |

Earlier campaigns (URI-first, hardening, image editor, debugging) are condensed in
`HISTORY.md`; their open items stay in `ISSUES.md`.

## Top blockers

1. TEST-4: the original 706-test package is missing from the archive (BLOCKED); the
   recreated package covers the fix-plan items only.
2. UI-1: the redesign is only partly seen on a device; player, readers, image editor,
   media/library, archive dialogs and RTL layout still need a phone.
3. DEV-1: no device/emulator for provider, playback and save behaviour — also gates
   the H2 conflict dialog and H6 binder grant.
4. RISK-1: repeated materialisations of one URI are not deduplicated.

Evidence: `VERIFICATION.md` · per-item status: `ISSUES.md` · decisions:
`ARCHITECTURE.md` · changed files: `CHANGES.md` · chronology: `HISTORY.md` ·
reminders: `PITFALLS.md`.
