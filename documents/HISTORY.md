# HISTORY.md — how this tree got here

## 3. Editorial Dark redesign (2026-12-23)

- `:ui` gained a Material-free design system (theme, components, layout) and 48
  M3-importing files were migrated by script; `:reader` and `:imageedit` were migrated by
  hand and compiled clean.
- The 256 remaining `:app` compile errors in 12 files were rewritten by hand: M3
  `Scaffold`/`TopAppBar` became `OfmScaffold`/`OfmTopBar`, `AlertDialog` became
  `OfmDialog`, `PullToRefreshBox` became `OfmPullToRefresh`, dialogs and text fields moved
  to their OFM counterparts, and progress bars take plain Floats.
- Removing Material 3 exposed that `:ui` never declared Compose Foundation, UI or
  Animation; M3 had supplied them transitively. All four UI modules now declare the three
  dependencies explicitly (a real dependency-graph defect, not a stylistic one).
- Phase 0 polish landed: one divider per file row, accent folder tokens, monospace meta
  text only for LTR parts, Editorial Dark tokens in the reader CSS.
- Detekt was run on all six modules for the first time: `:core` (2 code fixes + 1 justified
  suppress), `:imageedit` (14 long lines wrapped), `:app`/`:reader`/`:ui` (pre-existing
  style debt, baselined as DTK-2).
- Verification: all six modules compile, `grep androidx.compose.material3` = 0, manifest
  verifier PASS, 703 tests / 0 failures / 0 errors, detekt PASS. The redesign was not
  rendered on a device (UI-1), and release/R8/lint were not run.
- Archived issue: the 256-error `:app` breakage was closed by the per-file rewrite above
  (compile evidence in `VERIFICATION.md`).

Chronological record of the campaigns that produced OpenFileManager 0.8.8-debugged.
Status details live in `ISSUES.md`; commands and counts in `VERIFICATION.md`; per-file
changes in `CHANGES.md`.

## 1. 0.8.8 hardening campaign (WU-1..WU-4)

- **WU-1 (SEC-1/SEC-2)**: exported `MusicPlaybackService` custom actions are
  authenticated with a per-process capability token; unauthenticated starts honour the
  `startForegroundService` contract before stopping; playlist entries are filtered by
  playable scheme; ClipData grants read access to every content URI (bounded at 64).
- **WU-2 (BUG-1..BUG-3, SEC-3)**: incoming import uses a clamped chunk reservation with
  a zero-length-aware one-byte EOF probe, a process-wide staging guard re-anchored from
  disk, live-batch protection, and saturating declared-size arithmetic.
- **WU-3 (MEM-1..MEM-4)**: bounded overlay bake, byte-budgeted undo history, 16 ms frame
  pacing with a reusable live-cut scratch, weak `pixelCache` reference.
- **WU-4 (BLD-1/BLD-2)**: R8 keep rules for by-name-persisted enums. BLD-1 (AGP 8.10.1 vs
  compileSdk 36 warning) was assessed against the official AGP matrix and closed as
  **WONT FIX**: AGP 8.9.1+ officially supports API 36; the suppression only silences the
  "tested up to 35" warning. `ARCHITECTURE.md` D4 is superseded by this decision.

## 2. URI-first file access (WU-5..WU-11)

- `core.FileSource`, `app.platform.UriFileSource`, `FileLocations`, `EditorStorage` and
  the location-aware viewer/editor/player routes were added so single images, audio,
  text and code files stay URI-backed instead of being staged to cache.
- Archives, readers and multi-file batches deliberately keep the cache fallback
  (`ISSUES.md` DEBT-1).
- Device verification remains blocked (DEV-1); cache dedupe remains open (RISK-1).

## 3. Code-review debugging campaign (REV-*)

- Fixed REV-H1 (copy into a missing parent), REV-H2 (incoming built-in reader routing),
  REV-H3 (enum keep rules + source guard test), REV-H4 (archive move-out re-validates
  session identity before disk mutation), and the REV-M/L items listed in `ISSUES.md`.
- REV-L1 (O(n²) stroke list copies) was **deferred** at the time as a thread-safety risk.
  It was later **implemented** in editor unit C: `LiveGestures` now appends into a
  `strokeBuffer` and publishes `liveStroke` copies at `STROKE_PUBLISH_MS = 16 ms`.
- REV-L4 was **not a bug** (after `Files.move(REPLACE_EXISTING)` there is no separate
  delete); REV-L7 stays open as DEV-2 (needs a weak-ref `PdfEngine` registry).

## 4. Image editor passes

- First successful compilation of the `:imageedit` branch (EDIT-1 missing import).
- Unit A: background-removal quality (mask cleanup, decontamination, wand
  Contiguous/Whole image, invert transparency, cut backdrop, 1024/2048 slider quality).
- Units B and C: lasso, cut preview + Replace/Add/Subtract, trim toggle, loupe,
  largest-inscribed-rect straighten, pinch anchor; live stroke buffer, export
  transparency choice, export cancellation.
- Unit D: `CutAlgorithmsTest`, `EditorDraftCodecTest` (v1–v4), `ImageGeometryTest`
  (8 tests).
- **EDIT-B and EDIT-C are IMPLEMENTED** (compile + JVM verified); their UI behaviour was
  never viewed on a device.
- Draft format is now `VERSION = 5` (combine mode stored; v1–v4 still decode).

## 5. Final bug-fix, concurrency, security and hygiene pass (WU-A..WU-G, 2026-12-22)

- **WU-A**: archive edit/move-out guards (H1, M5, M6, H4) — a move-out deletes a
  directory only when every file under it is proven DONE; archive writes are serialized
  and reloaded off Main; an orphaned zip-entry editor opens read-only with a notice
  instead of claiming a save.
- **WU-B**: editor cut correctness (H2, M8, M1, M7) — Wand/AutoBg always SUBTRACT;
  REPLACE keeps strokes/Invert/Pixelate; the loupe only shows for the cut tool with a
  constant-size source square; `load()` publishes state and restores drafts on Main.
- **WU-C**: documents provider (H3, M2) — create-parent must be a real non-symlink
  directory inside the roots and outside protected subtrees; children URIs are parsed
  as `document/<id>/children`.
- **WU-D**: extension-less routing and staging hygiene — shared `FileKinds.of(name,
  mime)`; staging names strip control/BiDi/path characters, infer an extension from
  MIME, and are bounded to 120 chars / 200 UTF-8 bytes; staging budget uses only the
  streaming cap, runs under the pool lock and re-anchors from disk; the stream watchdog
  is a contained daemon scheduler; evicted dirs drop their provenance entries; a
  zero-length read at the cap is retried as a probe.
- **WU-E**: media/playback — ClipData bounded at 64 URIs; stopped-state report shared by
  both `command()` overloads; non-custom intents reach media3; `ACTION_START` consumes
  its pending playlist off Main; `DOCUMENTS_SELECTION` keeps NULL `DATA` rows while
  excluding Android/data|obb; media selections keep URI-only rows; shell callbacks guard
  local-path usage; `refreshLoaded` reuses the loading/queued path.
- **WU-F**: operation engine — queued state is published before enqueue (M17); orphan
  reclaim uses admission ticket ceilings (M13); terminal journal states are final (L12);
  dangling symlinks resolve with a hop cap (L13); direct-placement REPLACE backups are
  registered for recovery (L14); `ZipRewriter.extractOne` refuses symlink entries (L15);
  PDF stream length arithmetic is overflow-safe (L16); timeout/fatal abort outcomes keep
  the `ok` count (L17); editor autosave cannot resurrect a draft after save (M11);
  provider-write recovery copies are pruned after 7 days (M12); both storage backends
  share the bounded reader (L18); directory-iterator failures mark tree size incomplete
  (M10); browser scroll save observes settled positions (M15); `ReaderFormat` gets an
  R8 keep rule (M16); locale-keyed date format (L2); log drop counter preserved on
  offer failure (L3); recent registry parsed off Main (L4); recovery dialog actions
  disabled while busy (L6); Home hides Downloads under limited access and keys storage
  cards (L7); stale PDF index loads return null (L8); PPTX search closes clears the
  query (L9); replaced overlay bitmap recycled when its layer vanished (L10); custom
  colour sliders re-seed per selection (L11); Recent reloads on resume (L19).
- **WU-G**: removed the duplicated `imageedit/src/test` tree; reconciled the document
  set (`EDIT-B/C` status, `REV-L1`, `ARCHITECTURE.md` D4, single detekt result source,
  `ImageGeometryTest` = 8 tests); updated `Tests/manifest.json` and `Tests/README.md`;
  added this file.

Deferred or accepted, not fixed: BLD-1, BLD-3, RISK-1, DEBT-1, DEBT-2, REV-L7/DEV-2,
and all device verification (DEV-1). Release/R8 execution remains NOT VERIFIED.

## 6. Final fix and verification pass (2026-12-22)

- Detekt: all findings in `:core:detekt` and `:imageedit:detekt` (the earlier run
  failed with 23 core and 4 imageedit issues) were fixed or suppressed; `:ops:detekt`
  stayed clean. The baseline file (`core/config/detekt/baseline.xml`) was not edited.
- L17: the new timeout test found that the journal kept `0` done items for an
  interrupted op; `FileOpEngine` now journals item-derived counts.
- New JVM tests cover the WU-F changes that had only compile verification:
  `WufHardeningTest` (L13/L14/L15), `ParserRobustnessTest` (L16),
  `FileOpOrchestratorTest` (L17), `EditorRecoveryTest` (M12/L18),
  `AppLogDropCountTest` (L3) and `MediaDeletePlanTest` (WU-E fallback).
- Final suite: 687 tests, 0 failures, 0 errors across six modules; 102 test files.
- Documents were cleaned of superseded rows and now match the final runs
  (`VERIFICATION.md`).

## 2026-12-25 — fix-plan revision (Phase 0/1/2/4)

- BUG-16 (H1 staging-root jail): navigate/restore now reject the staging root; jail-root
  crumb display-only — fixed, 5 JVM tests (BrowserJailTest).
- BUG-17 (H2 direct-placement conflicts): per-item ConflictResolver through
  core→coordinator, apply-to-all, cancel rollback — fixed, 5 JVM tests.
- BUG-18 (H4 recovery ack): acknowledge only when FINISHED and error==null — fixed,
  3 JVM tests.
- BUG-19 (H3 PDF delivery): suspend callbacks deliver via withContext(main) — fixed,
  1 JVM test on a real one-page PDF.
- BUG-20 (H6 clip window): 64-URI grant starts at the selected track — fixed, 4 tests.
- BUG-21 (H5 timeout settle): 2.5 s wait + markUnsettledInterrupted persists
  INTERRUPTED — fixed, 2 tests.
- BUG-25..38 (M1-M9, M12-M17): empty-archive message, pre-engine terminal record,
  typed timeout code, no outcome eviction, journaled+locked renames, admission leak,
  leading-dot names, Main-thread savedState, truncated-sort reload, provider row cost,
  shared metadata lane, export bitmap recycling, reader trim wiring, PTR retract — fixed;
  M10/M11/M18 UNCONFIRMED (no defect found).
- DOC-2/DOC-3 (H7/H8): notification KDoc corrected; duplicate issue IDs renumbered,
  REPORT contradictions removed, PITFALLS orphan line removed.
- Environment: repositories reachable this session (unlike earlier passes); Corretto JDK
  21 + Android SDK (platform-36, build-tools 35.0.0) installed under the workspace.
  Baseline: all six modules compile, detekt green (no baseline expansion), new external
  test package 20 tests / 0 failures (old 706-test suite BLOCKED — TEST-4). Phase 3
  (UI/a11y) not attempted — OPEN in REPORT.md.
