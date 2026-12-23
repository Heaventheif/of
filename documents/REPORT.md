# REPORT.md — OpenFileManager document-source campaign

## Current state

Phase: URI-first file access (**Direct URI First, Cache Fallback**).
Work units WU-5..WU-8 are implemented in this tree and verified at JVM level. Archive,
reader and multi-file workflows deliberately keep the cache fallback. No device is
available, so runtime provider/permission behavior is unverified.

The earlier 0.8.8 hardening items (SEC-1/2, BUG-2/3, MEM-1..4, BLD-2, TEST-2) keep
their recorded statuses in `ISSUES.md`; release readiness is still NOT VERIFIED.

## True now

- The image-editor branch compiles for the first time and the external suite passes:
  **687 tests, 0 failures** (app 293, core 223, ops 135, reader 5, imageedit 27, ui 4).
  Editor status detail: `ISSUES.md` "Image editor verification pass (2026-12-22)".
- Unit A of the editor plan (mask cleanup, colour decontamination, wand Contiguous/Whole
  image, invert, cut backdrop, 1024/2048 slider quality) is implemented; the algorithm
  parts are JVM-verified, the UI parts are compile-verified only.
- Incoming single image, audio, text and code files stay URI-backed: no staging copy
  and no cache-size prompt.
- Image viewer, text editor and audio player accept content URIs. Detail rows separate
  the source URI, the provable full path and a cache working copy.
- Persistable URI grants are taken only when the intent offered one.
- Archives and multi-file batches still stage to cache; the archive engine and
  browser need `Path`/random access.
- `:app` compiles and the full external JVM suite passes: 687 tests, 0 failures.

## Not true / unverified

- No device/emulator run: content-URI permission lifetime, Coil decoding, ExoPlayer
  content playback, editor URI saves and provider quirks are NOT device verified
  (`ISSUES.md` DEV-1).
- Cache dedupe/refcount across repeated materializations is not implemented
  (`ISSUES.md` RISK-1).
- Provider-backed delete/edit in the image viewer is unavailable (`ISSUES.md` DEBT-2).
- Editor units B (lasso, cut preview, Replace/Add/Subtract, trim toggle, loupe,
  straighten, pinch centre) and C (live point buffer, export transparency choice,
  export cancellation, reused Paint/Path) are IMPLEMENTED and compile + JVM verified
  (`ISSUES.md` EDIT-B, EDIT-C); their UI behaviour was never viewed on a device.
- No editor UI was viewed: the cut backdrop, invert button, wand mode chips, shape
  opacity layer and slabs are compile-verified only.
- Detekt: `:core:detekt`, `:ops:detekt` and `:imageedit:detekt` pass with 0 issues in the
  final run (`VERIFICATION.md`); the baseline was not changed. Detekt on `app`/`reader`/`ui`,
  lint, release/R8, packaging and instrumentation tests were not run in this environment.

## Work units

| ID | Scope | Status |
|---|---|---|
| WU-5 | `FileSource` foundation (core contract, `UriFileSource`, `FileLocations`) | DONE — JVM VERIFIED |
| WU-6 | Incoming URI-first routing + conditional persistable grants | DONE for single direct kinds — JVM VERIFIED |
| WU-7 | Image viewer and file-details URI support | DONE — JVM VERIFIED |
| WU-8 | Text editor URI read/save with pre-write backup and rollback | DONE — JVM VERIFIED |
| WU-9 | Central cache dedupe/refcount policy | OPEN (RISK-1) |
| WU-10 | Archive/reader direct access where technically possible | OPEN (DEBT-1) |
| WU-11 | Device verification of all URI flows | BLOCKED (DEV-1, no device) |

## Top blockers

1. DEV-1: no device/emulator; provider, permission, playback and save behavior is
   unverified at runtime.
2. RISK-1: repeated materializations of one URI are not deduplicated.
3. DEBT-1: archive and reader workflows still require a cache copy.

Evidence: `VERIFICATION.md` · per-item status: `ISSUES.md` · decisions:
`ARCHITECTURE.md` · changed files: `CHANGES.md`.

## Debugging campaign addendum (2026-12-22)

Implemented every code change from the external review plan
(`Pasted Content_1797899689982.txt`, "Code Review & Debugging Plan"):

- **High**: REV-H1 (copy missing-parent), REV-H2 (incoming reader routing + doc drift),
  REV-H3 (R8 enum keep rules + source-level guard test), REV-H4 (archive move-out guard
  before disk mutation).
- **Medium/Low** (as feasible at JVM level): REV-M1/M2 (off-main Compose state),
  REV-M3 (journal poison + idempotency), REV-M4 (stale search/outline), REV-M5
  (refreshQueued drain), REV-M6 (density-scaled handles), REV-M7 (off-main I/O),
  REV-M10 (atomic submit), REV-L2 (bounded saveLayer), REV-L3 (CancellationException,
  onCleared capture).
- **Rejected after inspection** (recorded in ISSUES.md): REV-L1 in-place stroke buffer
  (thread-safety vs render loop), REV-L4 (no actual bug — no delete after REPLACE_EXISTING),
  PdfEngine.trimMemory wiring (needs weak-ref registry — DEV-2 OPEN).

Verification at that point: 608 tests / 0 failures across all six modules (JVM level).
The stale detekt statement from that pass is superseded by the final run below.
Device, R8/release, lint: NOT VERIFIED.

Deliverables: updated source tree zip + updated external test package zip + this report,
under `download/`.

## Final bug-fix, concurrency, security and hygiene pass (WU-A..WU-G, 2026-12-22)

All earlier counts and detekt statements in this file and `VERIFICATION.md` are historical;
the authoritative final results of this pass are:

- Compile: `:core:compileKotlin :ops:compileKotlin :reader:compileDebugKotlin
  :imageedit:compileDebugKotlin :app:compileDebugKotlin` — BUILD SUCCESSFUL.
- `python3 Tests/verify_manifest.py .` — PASS (build files unchanged).
- `bash Tests/run-tests.sh . --all` — **BUILD SUCCESSFUL, 687 tests, 0 failures,
  0 errors** (core 223, ops 135, app 293, reader 5, imageedit 27, ui 4; 102 test files).
- Detekt (single source: `VERIFICATION.md` "Final pass"): `:core:detekt`, `:ops:detekt`
  and `:imageedit:detekt` — **BUILD SUCCESSFUL, 0 issues** (the earlier 23 core + 4
  imageedit findings were fixed or suppressed; baseline unchanged).
- `imageedit/src/test/` removed; no `src/test` or `src/androidTest` remains in source
  modules.
- NOT VERIFIED: device/emulator behavior (L4), release/R8 execution (L5), lint, packaging.

Per-WU changes: `CHANGES.md`; per-item status: `ISSUES.md`; chronology: `HISTORY.md`.

## Image editor pass (2026-12-22)

Step 1 of the requested plan is complete: the editor branch compiles and the whole external
suite is green. One real compile defect (EDIT-1, missing import) and three risky spots were
fixed (EDIT-2 shape opacity layer, EDIT-3 explicit auto-crop in draft v4, EDIT-4 overlay
prune protection). Units A, B, C and D of Step 2 are implemented and verified as recorded
in `ISSUES.md` and the table below; editor UI behaviour was not viewed on a device.

| Unit | Status |
|---|---|
| Step 1 compile + tests + risky spots | DONE — compile + JVM verified |
| A. Background removal (6 items) | IMPLEMENTED — algorithms JVM verified, UI not viewed |
| B. Cutting/cropping (7 items) | IMPLEMENTED — compile + JVM verified (UI not viewed) |
| C. Reliability/performance (4 items) | IMPLEMENTED — compile + JVM verified |
| D. Tests (`CutAlgorithmsTest`, `EditorDraftCodecTest`) | DONE — 12 new tests, green |
| D. `largestInscribedRect` tests | DONE — `ImageGeometryTest` (8 tests) |

## Targeted hardening pass (2026-12-23)

Seventeen specified fixes were applied in five change units: archive outcome race and result
flagging; `OpAdmissions`/`FileOperationService` orphan tagging and `@Volatile wakeLock`;
folder conflict policies, `ZipRewriter` ratio basis, `ArchiveExtractor` backup registration and
direct-placement classification, `SplitZip` forwarding and ancestor free-space check; editor
straighten session sync, cut-shape smoothing, density/zoom touch radii, opacity and arrow
bounds; `IncomingFiles` staged-name bounds and metadata timeouts, `PdfFile` xref/object-stream
overflow guards, `MusicPlaybackService` start generations, atomic font replacement, SAF tree
children URIs, `NameDialog strictFat`, and low-severity hygiene fixes.

Final results of this pass (authoritative; details in `VERIFICATION.md`):

- Compile (five modules) — BUILD SUCCESSFUL.
- `python3 Tests/verify_manifest.py .` — PASS.
- Full external suite — BUILD SUCCESSFUL, 703 tests, 0 failures, 0 errors
  (core 231, ops 137, app 296, reader 5, imageedit 30, ui 4; 105 files).
- Detekt (`:core:detekt :ops:detekt :imageedit:detekt`) — BUILD SUCCESSFUL, 0 issues;
  baselines unchanged.
- NOT VERIFIED: device/emulator UI behaviour (`L4`), release/R8 execution (`L5`), lint and
  packaging. The new UI/touch/render changes were not viewed on a device.

Per-file changes: `CHANGES.md`; per-item status: `ISSUES.md`.
