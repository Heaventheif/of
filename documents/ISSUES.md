# ISSUES.md — OpenFileManager 0.8.8 hardening campaign

All statuses use the L0–L5 verification levels of AGENT.md §12.
New findings first get an ID here, then a fix, then the strongest verification that can
actually run in this environment (this session: Gradle compile + detekt + JVM unit tests
all run; repositories were reachable — see VERIFICATION.md).

## Fix-plan revision, Phase 2 reliability + Phase 4 docs (2026-12-25)

The M-numbers are the user's plan units, not issue IDs; each maps to the ID below.

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| BUG-25 | M | `app/.../archive/ArchiveCoordinator.kt` | M1: an EMPTY_ARCHIVE extract surfaced the generic "could not extract" error. | **FIXED + L2** — dedicated `archive_empty` message (values + values-en); disposition-based branch. L0+compile (no JVM test: coordinator needs the ops harness) |
| BUG-26 | M | `app/.../archive/ArchiveCoordinator.kt` | M2: pre-engine exceptions (unsupported format, replace-backup move, unique-name failure) left NO terminal journal record. | **FIXED + L2** — runExtract wraps runExtractInner; journals FAILED before rethrow when no record exists. L0+compile |
| BUG-27 | M | `core/.../OpMessage.kt`, `ops/.../FileOpOrchestrator.kt`, `app/.../CoreMessageResolver.kt` | M3: the timeout reason was persisted as a LOCALIZED string in the journal, breaking the typed-code contract. | **FIXED + L2** — new `OpMessage.Timeout` typed code written to the journal; resolver maps it to `op_timeout_journal`. 2 regression tests (`Tests/src/core/.../OpMessageTimeoutTest.kt`) PASS |
| BUG-28 | M | `ops/.../OpResultInbox.kt` | M4: outcomes awaiting their result message were evicted past 8, so the result later rendered as a SUCCESS snackbar. | **FIXED + L2** — no eviction; map drains on result publish. 2 regression tests (`Tests/src/ops/.../OpResultInboxOutcomeRetentionTest.kt`) PASS |
| BUG-29 | M | `app/.../browser/{BrowserClipboardOps,BulkRenameController,BrowserViewModel}.kt` | M13: the SINGLE rename bypassed the journal and the op lock: an interrupted rename left `.fm-ren-*` unrecoverable, and renames could interleave with queued operations. | **FIXED + L2** — single/bulk/undo renames run through RenameCoordinator under `opsCenter.withOpLock`. L0+compile |
| BUG-30 | M | `app/.../ops/FileOperationService.kt` | M17: a request rejected by `orchestrator.submit` (duplicate) leaked its admission, later refusing look-alike ops as duplicates. | **FIXED + L2** — decodeIntent releases the admission on submit rejection. L0+compile |
| BUG-31 | M | `core/.../{NameRules,FileKind}.kt`, `app` (5 call sites) | M5: a leading-dot name (".mp3", ".gitignore") got a bogus extension, routing ".mp3" to the player and showing MP3 badges; the playback title for such files became empty. | **FIXED + L2** — `NameRules.extensionOf` (dot<=0 = no extension) used by FileKinds, list sorting, meta badge, MIME map, font picker, player title. L0+compile |
| BUG-32 | M | `app/.../browser/{BrowserViewModel,BrowserDialogState}.kt` | M6: `SavedStateHandle` reads (restored dir, dialog restore) ran on the IO dispatcher inside init. | **FIXED + L2** — values snapshotted on Main (`readSavedDialog`), disk probes stay on IO. L0+compile |
| BUG-33 | M | `app/.../browser/BrowserViewModel.kt` | M7: sorting a TRUNCATED listing re-sorted the partial subset in place and presented it as a complete "sorted" view. | **FIXED + L2** — setSort triggers a reload when the listing was truncated. L0+compile |
| BUG-34 | M | `app/.../platform/OfmDocumentsProvider.kt` | M9: addRow canonicalized the parent and rebuilt the root-path set for every directory row. | **FIXED + L2** — the listed path is already canonical-parent + raw leaf; the set is computed once per listing. L0+compile |
| BUG-35 | M | `app/.../platform/IncomingFiles.kt` | M15: every provider metadata query created and destroyed its own single-thread executor. | **FIXED + L2** — one shared daemon lane with timeout-aware replacement. L0+compile |
| BUG-36 | M | `imageedit/.../engine/ImageExporter.kt` | M12: base, cutBase and the render result coexisted (~3x cap-sized bitmaps). | **FIXED + L2** — the pre-cut bitmap is recycled as soon as the cut exists. L0+compile |
| BUG-37 | M | `reader/.../PdfEngine.kt`, `app/.../App.kt` | M16 (ex-DEV-2 deferral): `PdfEngine.trimMemory` was never wired to onTrimMemory. | **FIXED + L2** — weak live-engine registry; `App.onTrimMemory` trims readers on screen. L0+compile |
| BUG-38 | L | `ui/.../layout/OfmPullToRefresh.kt` | M14: the retract lived in onPostScroll, so an upward drag was consumed by the list first and the indicator stayed stuck until the list hit its top edge. | **FIXED + L2** — retract moved to onPreScroll (consumes the upward drag first). L0+compile |
| — | — | `app/.../feature/home/HomeScreen.kt` | M8: no functional defect found; a dead `usedFraction` computation was removed. | CLEANUP — L0 |
| — | — | player / MediaLibrary / ZipModel | M10, M11, M18: no defect located in this revision (lifecycle, advance/focus, teardown, queries, validation all inspected); the review's baseline text is not available to narrow them. | **UNCONFIRMED** |
| DOC-2 | L | `app/.../ops/FileOperationService.kt` KDoc | H7: the `foregroundNotification` KDoc said the app asks for no notification permission, while `enqueue` deliberately requests POST_NOTIFICATIONS (device-verified in an earlier pass). | **FIXED** — KDoc corrected to describe the real behavior; README made no such claim, unchanged |
| DOC-3 | L | `documents/` set | H8: duplicate IDs (BUG-2/3/4, UI-5, DTK-2 reused by newer passes), stale "not compiled/not tested" claims in REPORT.md, an orphaned header fragment in PITFALLS.md. | **FIXED** — renumbered to BUG-22/23/24, UI-17, DTK-4 with cross-references updated; REPORT statements now match this session's verification; orphan line removed |

## Fix-plan revision, Phase 1 critical bugs (2026-12-25)

The H-numbers are the user's plan units, not issue IDs; each maps to the ID below.

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| BUG-16 | H | `app/.../browser/{BrowserViewModel,BrowserScreenParts,BrowserScreen,BrowserJail}.kt` | H1: the staging root could be listed (its children are the other import batches): the jail-root breadcrumb crumb was clickable and called `openDir(stagingRoot)`; `navigate()` and the saved-dir restore accepted `Location.Dir(stagingRoot)`. | **FIXED + L2** — `navigate()`/restore reject the staging root via `BrowserJail.isStagingRoot`; the jail-root crumb is display-only (`Crumb.onClick` nullable). 5 regression tests (`Tests/src/app/.../BrowserJailTest.kt`) PASS |
| BUG-17 | H | `core/.../ArchiveExtractor.kt`, `core/.../ArchiveOpEngine.kt`, `core/.../SplitZip.kt`, `app/.../archive/ArchiveCoordinator.kt` | H2: direct archive placement treated ASK like SKIP — items skipped silently, no UI hook. | **FIXED + L2** — `ConflictResolver` per-item hook through the whole chain; :app bridges it to the existing conflict dialog (apply-to-all honoured, file/folder answers cached apart); resolver cancel or a stop request aborts and rolls back placed items. 5 regression tests (`Tests/src/core/.../PlaceDirectlyConflictTest.kt`) PASS. Device/dialog interaction NOT verified |
| BUG-18 | H | `ops/.../OpRecoveryActions.kt` | H4: rename recovery acknowledged its delivered result unconditionally, so a failed/stranded recovery's result was acknowledged away instead of staying visible. | **FIXED + L2** — acknowledgement only when `error == null` AND journal state FINISHED. 3 regression tests (`Tests/src/ops/.../OpRecoveryAcknowledgeTest.kt`) PASS |
| BUG-19 | H | `reader/.../{PdfReaderState,PdfEngine,PdfTextIndex}.kt` | H3: search/size-scan callbacks delivered main-thread updates with fire-and-forget `launch(main)` whose liveness guard raced the job's own completion — a fast one-page search never applied its hits. | **FIXED + L2** — callbacks are `suspend` and deliver with `withContext(main)` (generation checks kept). 1 regression test (`Tests/src/reader/.../PdfSearchDeliveryTest.kt`) PASS on a real one-page PDF |
| BUG-20 | H | `app/.../media/MusicPlaybackLauncher.kt` | H6: the ClipData URI grant window took the FIRST 64 content URIs; a track deep in a long playlist (e.g. index 150 of 200) had no grant and could not play. | **FIXED + L2** — the window starts at the selected track (`clipGrantWindow`). 4 regression tests (`Tests/src/app/.../ClipGrantWindowTest.kt`) PASS. Binder grant itself is device behavior (DEV) |
| BUG-21 | H | `app/.../ops/FileOperationService.kt`, `ops/.../FileOpOrchestrator.kt` | H5: `onTimeout` waited up to 5 s for the op to settle and then `stopSelf()` even when it had NOT settled, leaving the journal record RUNNING after scope cancellation (no INTERRUPTED saved). | **FIXED + L2** — wait reduced to 2.5 s; when not settled, `markUnsettledInterrupted(activeOps())` persists INTERRUPTED first. 2 regression tests (`Tests/src/ops/.../TimeoutInterruptedFallbackTest.kt`) PASS |
| TEST-4 | M | `Tests/` | The original external test package is not in the supplied archive; its 706-test suite cannot run (BLOCKED). A new `Tests/` package (runner + manifest verifier + regression tests for the fixes above) was created; the runner injects sources for the Gradle run and removes them afterwards. | Old suite BLOCKED; new package JVM VERIFIED (16 tests, 0 failures) |


## UX remediation plan (2026-12-25)

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| UX-1 | M | all UI modules | Plan units WU-2 to WU-7. Items listed as not done in CHANGES.md stay open. | IMPLEMENTED (not compiled) |
| UX-2 | M | WU-8 | Gradle compile, unit tests and the device matrix. | OPEN (BLOCKED here) |

## Calm Blue redesign (2026-12-24)

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| UI-17 | M | `:ui` theme, `KindStyle.kt`, `reader.css`, colour XML | Batches 1-8 change colours, type, corners and tile size. Not compiled, tested or seen on a device (see VERIFICATION.md). | IMPLEMENTED |

## Editorial Dark redesign (2026-12-23)

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| UI-1 | H | every redesigned screen (`browser`, `home`, `library`, `settings`, `texteditor`, `player`, readers, image editor) | The redesign compiles and its logic is covered by the suite. Device rendering was checked on an Android 16 phone for: permission gate, home, drawer, file list, grid, search, sort sheet, selection bar, settings, text editor and image viewer. Not yet opened on a device: media/library, player, PDF/DOCX readers, image editor, recovery center/history, operation dialogs, and RTL (Arabic) layout. | **PARTIALLY DEVICE VERIFIED (L4)** — see VERIFICATION.md 2026-12-23 device rows |
| UI-2 | M | `app/.../ui/components/FileViews.kt` `MetaLine` | Every part of the meta line (size, kind, date/path) used `Modifier.weight(1f, fill = false)`, so each got an equal share of the row and the date was cut to `Dec 23, …` on a 360 dp screen. | **FIXED + DEVICE VERIFIED** — only the last part takes the leftover width; the row now shows `29 B · TXT · Dec 23, 2026` on the phone |
| DTK-4 | M | `app`, `reader`, `ui` detekt | These modules were never checked by detekt before this pass and carry pre-existing style debt: `:app` 153 findings (MaxLineLength 58, MagicNumber 24, FunctionNaming 16, CyclomaticComplexMethod 15, LongMethod 11, rest small), `:reader` and `:ui` similar long-line/naming findings. Baselines were added (`<module>/config/detekt/baseline.xml`) instead of a 300-line style-only rewrite. Nothing new is hidden: `core`, `ops` and `imageedit` pass on code, and the `imageedit` redesign lines were fixed rather than baselined. | ACCEPTED (baseline) — cleanup OPEN, see DTK-3 |
| DTK-3 | L | `app`/`reader`/`ui` UI composables | The baselined findings are mostly long composables and magic numbers in code the redesign touched. Splitting those screens is a separate, behaviour-risking task and was not done here. | OPEN |
| ENV-4 | — | build environment | JDK 17 and the Android SDK live in `/tmp/tools` (outside the workspace) and do not survive a checkpoint restore; they must be reinstalled before any build. | RESOLVED for this pass (reinstall step recorded in VERIFICATION.md) |

## Static-review defect pass (2026-12-23, evening)

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| BUG-22 | H | `ui/.../layout/OfmNavigationDrawer.kt` | Drag-to-close used the wrong delta sign and anchored the panel to `CenterEnd` in RTL while also mirroring the offset, so the panel could move off the wrong edge; the edge swipe consumed every change near the edge, which broke taps and vertical scrolling there, and there was no drag-cancel settle. | **FIXED + PARTIALLY DEVICE VERIFIED (L4)** — RTL open and rightward drag-to-close seen on the phone; edge-swipe-open, drag cancel and the LTR direction are not device-checked. See VERIFICATION.md |
| BUG-23 | H | `ui/.../components/OfmDialog.kt` | The scrim always called `onDismiss`, so an outside tap on the file-conflict dialog answered it as SKIP. No insets, and an unbounded text area could push the buttons off screen. | **FIXED + DEVICE VERIFIED (L4)** for the outside tap (a delete confirm stayed open); the conflict dialog itself was not triggered, and the IME/keyboard case was not tested |
| BUG-24 | M | `ui/.../components/OfmSlider.kt` | In RTL the active track was drawn from the left edge, the touch x was mapped over the full width, `setProgress` neither clamped nor snapped, and there was no brush track. | **IMPLEMENTED** — L1/L2 only; not device-checked (no reachable slider was exercised) |
| BUG-5 | M | `ui/.../layout/OfmPullToRefresh.kt` | `onPreFling` left `pull` non-zero when a short pull was released without downward velocity, so the indicator could stick. | **IMPLEMENTED** — smoke check on the phone (no stuck node); the failing case was not reproduced |
| BUG-6 | L | `ui/.../components/Sheets.kt` | Drag-to-dismiss used a per-event 24 px delta instead of the total drag. | **IMPLEMENTED** — not device-checked |
| UI-3 | M | `ui/.../components/{OfmControls,OfmButton,OfmProgress}.kt`, `Sheets.kt` | Switch track was squeezed into a 48 dp box with asymmetric thumb insets, disabled switch/radio/button had no clear disabled look, chips were 40 dp high and forced `Role.Tab`, the linear progress had no range semantics and did not mirror in RTL. | **IMPLEMENTED** — L1/L2; TalkBack and the RTL progress fill were not checked on the device |
| UI-4 | L | `MiniPlayer`, `ActionBar`, `HomeScreen`, `FileViews` | Missing top dividers, secondary volumes sat under the quick-access title with no progress bar, the category grid had a hard-coded height, and the meta line chose monospace by script instead of by part type. | **PARTIALLY DEVICE VERIFIED (L4)** — RTL home and the category rows seen; the dividers and a secondary-volume card were not seen (the phone has one volume) |
| CLN-1 | L | `ui/.../theme/OfmTheme.kt`, `app/src/main/res`, `imageedit/config/detekt/baseline.xml` | Unused `BrandGreen`/`BrandGreenDark`, unused `ui_dynamic_color*` strings, a night `ofm_primary` that did not match the dark accent, and two stale Material 3 baseline entries. | **FIXED** — compile and detekt pass; the night theme colour was not viewed on the device |

## Second static-review pass (2026-12-23, late)

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| BUG-7 | H | `ui/.../components/OfmSlider.kt` `drawOfmSlider` | The `trackBrush` gradient track was drawn at `Offset.Zero` (top edge, away from the thumb) and ignored the disabled alpha. | **FIXED + DEVICE VERIFIED (L4)** for the normal LTR track in the Settings pass; the HSV brush track in the image editor was not opened |
| BUG-8 | M | `OfmSlider.kt` `pointerInput` | The gesture captured a `SliderSpec` built with the `valueRange` of the first composition; a range change left stale mapping. `valueRange` is now a key. | FIXED — L1/L2 |
| BUG-9 | H | `ui/.../components/OfmIconButton.kt`, `ImageEditorScreen` | `interactionSource` was ignored, so press-to-compare never worked; a long press also fired `onClick` and left the sticky compare on. The source is now passed to `clickable`, and a hold of ≥500 ms no longer toggles. | IMPLEMENTED — L1/L2; not device-checked |
| BUG-10 | H | `ui/.../components/OfmDialog.kt` `SingleChoiceDialog` | The option list had no scroll, so a long list in landscape or with a large font was clipped. The options column scrolls now; `OfmDialog` still does not scroll globally. | **PARTIALLY DEVICE VERIFIED (L4)** — dialog shown in portrait with three options; landscape instance dismissed by rotation |
| BUG-11 | M | `app/.../ui/components/FileViews.kt` | Dates and parent names were always monospace, including Arabic text. Monospace is now used only for parts without RTL characters. | **DEVICE VERIFIED (L4)** — Arabic home meta line uses the sans face for Arabic and the mono face for figures |
| BUG-12 | M | `app/.../ui/shell/AppDrawer.kt` | No status/navigation bar padding on the drawer content (edge-to-edge overlap). | **DEVICE VERIFIED (L4)** — Arabic drawer on the phone |
| UI-5 | M | `TextEditorPanels`, `ReaderChrome`, `CutToolPanel`, `TextToolPanel` | Chip and button rows could overflow on 360 dp or a large font. The weight chips, theme chips, wand/align chips and the reader error buttons now use `FlowRow`. | IMPLEMENTED — L1/L2; 360 dp / 1.5x font not device-checked |
| UI-6 | L | chip rows | Single-choice chips announced `Tab`. `Role.RadioButton` is passed for the weight, theme, wand, shape, backdrop and combine chips. | IMPLEMENTED — L1/L2 |
| UI-7 | L | `OfmCheckbox`, `OfmChip` | Checked/selected controls kept full brightness when disabled. Both dim to 0.38. | IMPLEMENTED — L1/L2 |
| UI-8 | M | `OfmNavigationDrawer` | TalkBack could reach the screen behind the drawer; no pane title and no accessible way to close from the scrim. The background is hidden with `clearAndSetSemantics`, the panel has a `paneTitle`, and the scrim exposes a close description and click action. | **PARTIALLY VERIFIED** — the accessibility tree behind the open drawer is empty (L4); the TalkBack run itself was inconclusive |
| UI-9 | M | `Sheets.kt` `OfmBottomSheet` | Dismiss fired on every drag event past the threshold, the sheet did not follow the finger, there was no status-bar padding, and a border was drawn on all four sides. The sheet now drags with an `Animatable`, dismisses once on drag end, pads the status bar and draws only a top border. | IMPLEMENTED — L1/L2; drag not device-checked |
| UI-10 | M | `BrowserScreenParts.kt` `SearchField` | 44 dp tall, no interactive border, no clear button, focus requested with a raw `LaunchedEffect`. Now 48 dp, bordered, with a clear button and `FocusOnReady`. | IMPLEMENTED — L1/L2 |
| UI-11 | M | `TextEditorScreen` | Content ignored the navigation bar when the keyboard was closed. `navigationBarsPadding()` runs before `imePadding()`, so the bar inset is consumed and not doubled. | IMPLEMENTED — L1/L2; not device-checked |
| UI-12 | L | `TextEditorPanels` | A rejected low-contrast colour did nothing. A localized message now explains why. | IMPLEMENTED — L1/L2 |
| SEC-4 | M | `AndroidManifest.xml`, `OfmActivity` | Missing POST_NOTIFICATIONS; file-operation progress could be invisible on Android 13+. The permission is declared and requested at start; a denial is ignored so operations continue. | **DEVICE VERIFIED (L4)** for the prompt and the denial path; the ops strip with a real operation was not run after denial |
| SEC-5 | M | `OfmDocumentsProvider.leafVisibleInsideRoots` | Canonicalization failure fell back to the raw parent path (fail-open). It now returns false; the mapper is injectable for the JVM test. | **JVM VERIFIED** — `LeafVisibilityTest` 6/6 |
| SEC-6 | M | `core/.../PathRedactor.kt` | A path containing `'` was redacted only up to the apostrophe. Apostrophes are no longer treated as path terminators. | **JVM VERIFIED** — `PathRedactorTest` 10/10 |
| SEC-7 | L | `Intents.uriFor`, `OfmActivity.finishPick` | Audit of the only two `FileProvider.getUriForFile` call sites against `file_paths.xml`. Both pass real user or staged files; paths outside the configured roots make `FileProvider` throw and both callers already use `runCatching`. No change made; the broad `external-path` root stays deliberate for a file manager. | AUDITED (L0) — no code change |
| UI-13 | L | `DocxReaderScreen` | Dark WebView background was pure black, so the page flashed before CSS loaded. Now `#101110`. | IMPLEMENTED — L1/L2; not device-checked |
| CLN-2 | L | `values-night/colors.xml`, `ImageEditorScreen`, `ui/.../baseline.xml`, `OfmTypography` | Night `ofm_on_primary` was `#00391D` (now `#172100`); the hardcoded 12 dp corner in the image editor tool row uses `OfmTheme.shapes.xl`; two stale baseline entries removed; `mono`/`monoSmall` carry `tnum` and are used for the storage figures, the player clock/counter and the viewer counter. | IMPLEMENTED — L1/L2; night palette not viewed after the change |

## Final polish pass (2026-12-23, late)

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| BUG-13 | H | `ui/.../layout/OfmNavigationDrawer.kt` | `content()` was called from two `if/else` branches, so every drawer open or close rebuilt the screen and reset its scroll position. It now has one call site with a conditional modifier. | **FIXED + DEVICE VERIFIED (L4)** — a long folder kept `file_24` at the top through open and close (VERIFICATION.md) |
| BUG-14 | H | `imageedit/.../ui/ImageEditorScreen.kt`, `ui/.../components/OfmIconButton.kt` | Compare decided "hold" by comparing `SystemClock.uptimeMillis()` with a stored press start, so a slow tap or keyboard/TalkBack activation could be read as a hold. `OfmIconButton` now takes `onLongClick`; Compare passes a no-op long press and toggles in `onClick`. | **FIXED, PARTIALLY DEVICE VERIFIED (L4)** — tap, hold and Enter/Enter-key activation seen; TalkBack activation NOT RUN |
| BUG-15 | M | `ui/.../components/Sheets.kt` `OfmBottomSheet` callers | In landscape the sort sheet is taller than the viewport and its bottom chip row is clipped; the sheet `Column` has no height bound, so the inner `verticalScroll` does not receive a bounded height. Pre-existing; not caused by the inset move. | **OPEN** — found during the L4 sheet check in this pass |
| UI-14 | M | `ui/.../components/Sheets.kt` | `statusBarsPadding()` was on the sheet `Column`, so only the sheet body was padded. It is now on the outer scrim `Box` after the background. | **FIXED + DEVICE VERIFIED (L4)** — portrait sheets and the landscape sort sheet start below the status bar |
| UI-15 | L | `app/.../ui/components/FileViews.kt` | The file size part was always monospace, so an Arabic size string was forced into the mono face. It now uses `monoSafe()`. | **IMPLEMENTED** — L1/L2; the Arabic size row was seen but the face change was not compared pixel by pixel |
| UI-16 | L | `app/.../ui/feature/home/HomeScreen.kt` | The used/free sentence used `typography.mono` (added in the earlier pass). Back to `typography.body` on both storage cards. | **FIXED + DEVICE VERIFIED (L4)** — the Arabic home card shows the sentence in the proportional face |
| SEC-8 | M | `app/.../ui/shell/OfmActivity.kt`, `AppContainer.kt`, `FileOperationService.kt` | POST_NOTIFICATIONS was requested in `onCreate`, before the user did anything. The request now runs from `FileOperationService.enqueue` for the first non-resume request, through a slot the activity sets in `onCreate` and clears in `onStop`. SEC-4 stays the manifest declaration. | **FIXED + DEVICE VERIFIED (L4)** — no prompt at launch; the dialog appeared at the first delete; a denial still let the delete finish |

## Security

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| SEC-1 | H | `MusicPlaybackService.onStartCommand` | Exported-service custom actions previously lacked caller authentication. The current implementation adds a per-process capability token, validates the custom-action allowlist, and filters playable URI schemes. | IMPLEMENTED — code reviewed; external-app/device integration still unverified |
| SEC-2 | M | same surface | Unauthenticated starts now follow the service foreground-start rejection path before stopping, preventing the previously identified foreground-service timeout scenario by code inspection. | IMPLEMENTED — runtime/device verification pending |
| SEC-3 | L | `IncomingFiles.declaredTotalBytesLocal` | Untrusted provider sizes could overflow before `coerceAtMost`. Fixed with `saturatingDeclaredSizeTotal`, which clamps operands and checks remaining headroom before addition. Regression tests cover `Long.MAX_VALUE`, negative values, ordinary sums, and the cap boundary. | FIXED — regression tests added; execution status recorded in VERIFICATION.md |

## Functional

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| BUG-1 | H | `IncomingFiles.BatchBudget` / `copyOneToStaging` | Fixed by clamping each reservation to the remaining batch budget and using a one-byte EOF probe at the exact cap. | FIXED — existing boundary regression tests; see VERIFICATION.md |
| BUG-2 | M | `IncomingFiles.enforceTotalBudget` / `stage` | Fixed with a process-wide staging guard, per-batch liveness tracking, shared reservations, and disk-based re-anchoring. | IMPLEMENTED — unit coverage exists; concurrent device/runtime behavior not independently exercised here |
| BUG-3 | L | `IncomingFiles.purgeStale` | Stale cleanup now skips registered live batches. | IMPLEMENTED — code and unit-level liveness coverage; runtime verification pending |

## Memory

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| MEM-1 | M | `imageedit LayerOperations.bakeOverlayUpright` | Uses the existing bounded preview decoder instead of an unbounded full-resolution decode for overlay baking. | IMPLEMENTED — source reviewed; large-device stress test pending |
| MEM-2 | M | `imageedit ImageEditHistory` (60 entries) | Adds a retained-bitmap byte budget while preserving at least one undo step. | IMPLEMENTED — unit coverage exists; device memory profiling pending |
| MEM-3 | M | `imageedit RenderPipeline` / `ImageRenderer.render` / `CutEngine.apply` | Adds frame pacing and a reusable live-cut scratch bitmap while keeping published bitmaps immutable. | IMPLEMENTED — source reviewed; interactive stress test pending |
| MEM-4 | L | `imageedit CutEngine` (process-static `pixelCache`) | Replaces the process-static strong bitmap reference with a weak reference. | IMPLEMENTED — source reviewed; lifecycle profiling pending |

## Build

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| BLD-1 | L | AGP 8.10.1 + `compileSdk 36` | NOT a confirmed incompatibility. The official matrix (developer.android.com/build/releases/about-agp) sets the minimum AGP for API level 36 at **8.9.1**, so 8.10.1 is officially supported; `android.suppressUnsupportedCompileSdk=36` only silences AGP's "tested up to compileSdk 35" recommendation. Bumping to AGP 8.11.2 (first line whose release notes declare max API 36) requires Gradle 8.13, which exceeds Kotlin Gradle Plugin 2.0.21's fully-supported Gradle range (7.6.3–8.8\*), cascading into a Kotlin + Compose plugin upgrade — disproportionate to a cosmetic warning and against the no-indiscriminate-upgrade rule. Toolchain kept; suppression documented. | WONT FIX (evidence recorded) |
| BLD-2 | M | `app/proguard-rules.pro` | Adds keep-name rules for the four enums persisted/restored by name (`LibraryTab`, `SortFieldCore`, `SortDirectionCore`, `ReaderTheme`). | IMPLEMENTED — release/R8 execution still pending |
| BLD-3 | L | `app/proguard-rules.pro` | Redundant `AndroidViewModel` keep rule (subclass of the already-kept `ViewModel` pattern). Harmless; documented, not changed (Rule E). | ACCEPTED (no change) |

## Test-runner safety

| ID | Sev | Finding | Status |
|---|---|---|---|
| TEST-2 | M | `Tests/run-tests.sh` previously deleted `.backup` at startup and could discard the only copy of original module tests after an interrupted staging run. The runner now serializes runs, records recovery intent before modifying source trees, commits backups via temporary directories, and restores a prior interrupted run before manifest verification. | FIXED — shell syntax and recovery scenarios pending/recorded in VERIFICATION.md |

## URI-first campaign (2026-12-22)

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| DEV-1 | H | incoming/viewer/editor/player URI flows | Content-URI opening, share/SAF grants, Coil decoding, ExoPlayer content playback and URI editor saves are compiled and JVM-tested only. Permission lifetime, provider quirks and lifecycle behavior need a real device. | BLOCKED — no device/emulator in this environment |
| RISK-1 | M | `IncomingFiles.stage` materializations | Each staging call creates a fresh batch; the same URI opened twice can be copied twice. Existing 2 GiB pool, 24 h TTL and live-batch protection still bound space and protect in-use copies, but dedupe/refcount is not implemented. | OPEN |
| DEBT-1 | M | archive/reader/multi-file incoming workflows | These still stage to cache because `ZipFile`, split-ZIP checks, PDF `ParcelFileDescriptor.open` and the browser require `Path`/random access. Deliberate fallback; a streaming archive library was not added. | ACCEPTED (fallback), optimization OPEN |
| DEBT-2 | L | `ImageViewerScreen` provider URIs | Delete and image-editor actions are hidden for content URIs because no path exists; provider-backed delete could use DocumentsContract later. | OPEN |
| TEST-3 | M | external test package | Final full suite passed (core 223, ops 135, app 293, reader 5, imageedit 27, ui 4; 687 total, 0 failures, 0 errors; 102 files). No instrumentation coverage exists for provider behavior. | JVM VERIFIED (see VERIFICATION.md, Final pass) |

## Environment / process

| ID | Sev | Finding | Status |
|---|---|---|---|
| ENV-1 | — | No Android SDK at audit time; installed under `work/android-sdk` (licenses, android-36, build-tools 35.0.0) for Stage 6. | RESOLVED |
| ENV-2 | — | 2 cores / 4.1 GB RAM: one Gradle process at a time; the stock full-suite run OOM-killed the Gradle daemon (see VERIFICATION.md). Mitigation: chunked runs + lowered JVM args + in-process Kotlin compiler. | MITIGATED |
| ENV-3 | — | System JDK 21 is JRE-only (no `javac`); full Temurin 21 provisioned in the workspace. | RESOLVED |
| TEST-1 | M | Pre-existing test-package defect (proven by control run on the PRISTINE tree: same 2 failures): `TempCleanupTest` called `cleanupReplacedBackups` directly expecting registered-record cleanup that lives in `ReplaceBackupRecovery.reconcile` (production always runs reconcile → sweep). Fixed both tests to drive the production order; the orphan case uses the recoverable-op scenario because the sweep deliberately only runs where store records survive (unregistered backups elsewhere may be the only copy of user data). | JVM VERIFIED (rerun green) |
| BUG-4 | H | **Pre-existing compile defect in the shipped 0.8.8 sources**, proven by control run on the PRISTINE tree: `app/ui/shell/Navigation.kt` uses `by mutableStateOf(...)` var delegates without importing `androidx.compose.runtime.getValue/setValue` — `:app` does not compile at all. Fixed by adding the two imports. | COMPILE VERIFIED (`:app:compileDebugKotlin :ui:compileDebugKotlin :reader:compileDebugKotlin :imageedit:compileDebugKotlin` — BUILD SUCCESSFUL) |

## Verified clean (this campaign, L0 evidence in VERIFICATION.md)

- `ArchiveExtractor`/`SafeResolve`/`SplitZip`/`ZipCentralDirectoryCheck`/`ZipCreator`/`ArchiveInspector`: Zip-Slip, absolute/Windows paths, symlink & special entries skipped, per-entry + cumulative decompression-ratio guards with saturated math, entry-count + central-directory caps, duplicate-entry detection, CRC/size verification, streaming limits enforced during reads (not metadata-only). 7z is not a supported format (rejected honestly).
- `AtomicIO`: atomic temp+rename with fallback, fsync-with-warning, verified cross-volume moves, source-change detection keeps newer source on conflict.
- `OpJournal`/`FileOpJournal`: append-only, terminal fsync, EOL healing, corruption counting, idempotent finish, streaming touches/overlaps.
- `OfmDocumentsProvider`: docId leaf validation, canonical-parent/raw-leaf identity, symlink-as-link contract, protected `Android/data|obb` paths with TOCTOU re-checks, bounded listings, fail-closed active-op guards, tree-grant blocking, open-mode allowlist.
- `StorageRepository`: NOFOLLOW scans, bounded selection, cooperative cancellation, honest incomplete-listing errors, lstat-based same-volume decision.
- Manifest: every permission justified by code (MANAGE_EXTERNAL_STORAGE is the deliberate product core; REQUEST_INSTALL_PACKAGES backs the APK-open feature; media FGS types match the two services). No INTERNET permission, no cleartext config needed. `allowBackup=false` + full data-extraction exclusions.
- Media pipeline (PlaylistLoader cover sampling, MediaMetadataRetriever `.use`, bounded caches) and readers (PDF/DOCX/PPTX budgeted decode, page cache weight-bounded, WebView cleanup) audited clean by the memory sweep.

## Debugging campaign (2026-12-22, review file `Pasted Content_1797899689982.txt`)

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| REV-H1 | H | `OpTransferExecutor.copyOne` | Parent-guard ran before `createDirectories`: copy/move into a not-yet-created destination folder failed with misleading `DESTINATION_IS_FILE`. | **FIXED — JVM VERIFIED** (`CopyMissingParentTest` 4/4) |
| REV-H2 | H | `IncomingFiles` routing | pdf/docx/pptx/doc incoming docs never staged and never opened in the built-in readers — bounced to external apps via `openUriWithSystem`; README claimed cache copy. | **FIXED — JVM VERIFIED** (routing test; README line corrected) |
| REV-H3 | H | `app/proguard-rules.pro` | 8 by-name enums lacked keep rules; R8 renaming would corrupt drafts/history or crash SaveDialog on restore. | **FIXED (source level) — `ProguardEnumKeepTest` 2/2; R8/release NOT VERIFIED (build not authorized)** |
| REV-H4 | H | `ArchiveBrowserController.pasteArchiveToDisk` | Archive move-out deleted entries without re-validating session identity BEFORE the disk mutation — could clobber dirty session edits. | **FIXED — JVM VERIFIED** (`mayDeleteMovedEntries` + `ArchivePasteGuardTest` 5/5) |
| REV-M1 | M | `LegacyDocScreen` | Compose `text`/`error` state written on the IO dispatcher. | FIXED — compile + suite green |
| REV-M2 | M | `EditorStyle.migrateLegacyTextEditorFont` | `size` (mutableIntStateOf) written on IO during one-time migration. | FIXED — compile green |
| REV-M3 | M | `FileOpJournal` | (a) IOException left `appendBuf` dirty ⇒ every later append fails (poisoned journal); (b) cold `opStateCache` allowed duplicate terminal `F` lines after restart. | **FIXED — JVM VERIFIED** (core suite 182/0) |
| REV-M4 | M | `PdfReaderState` | `showHit` applied stale band/scroll after search closed; `outline` published by a slower older load could overwrite a newer load's. | FIXED — reader suite green |
| REV-M5 | M | `MediaViewModel` | `refreshQueued` stranded when set during `reloadLoadedPages`. | FIXED — app suite green |
| REV-M6 | M | `EditorCanvas` | Handle/rotate hit targets raw 48f px (~12–16dp on 3x screens). | FIXED — density-scaled; touch feel NOT device VERIFIED |
| REV-M7 | M | `FileOperationService` | `PendingRequestStore.hold` disk I/O on the service main thread. | FIXED — moved to service scope |
| REV-M10 | M | `FileOpOrchestrator.submit` | Flag-reset and `inFlight.add` not atomic. | FIXED — ops suite 133/0 |
| REV-L1 | L | `LiveGestures` stroke lists | O(n²) copies while drawing long strokes. | **FIXED** in editor unit C: `LiveGestures` appends into a `strokeBuffer` and publishes `liveStroke` snapshots at `STROKE_PUBLISH_MS = 16 ms` (compile + JVM verified; touch feel NOT device verified) |
| REV-L2 | L | PiP shadow | `saveLayer(null,null)` allocated a full-canvas layer each frame. | FIXED — bounded saveLayer rect |
| REV-L3 | L | `ImageEditorViewModel.load` | `CancellationException` swallowed into failed state; `RenderPipeline.onCleared` could drop the captured `basePreview`. | FIXED (both) |
| REV-L4 | L | `OverlayBaking.onReplaced` | Review claimed `(moved, moved)` masks a failed delete. | NOT AN ISSUE — after `Files.move(REPLACE_EXISTING)` there is no separate delete; call is effectively `(true, moved)`. Comment added. |
| REV-L7 | L | `App.onTrimMemory` | PdfEngine page caches not trimmed under memory pressure. | OPEN (DEV-2): `PdfEngine.trimMemory` is an instance method; needs a weak-ref registry to reach from App |
| DTK-1 | L | `:core:detekt` | Pre-existing core findings / baseline drift (ArchiveOpEngine, OpTransferExecutor, ZipModel, OpRecovery, OpJournal, BatchRename, ZipConflicts, PdfTextDocument, ImageGeometry, CutAlgorithms). | **FIXED — `:core:detekt` BUILD SUCCESSFUL, 0 issues** (targeted `@Suppress` with justification, line wraps; no behavior change; baseline unchanged; final run in VERIFICATION.md) |
| DEV-2 | — | device verification | Reader staging UX (REV-H2), PiP/handle touch feel (REV-M6/L2), archive session guard under rotation, MediaViewModel refresh. | **NOT VERIFIED — no device/emulator** |

Full-suite result after the campaign: **608 tests, 0 failures** (core 182, ops 133, app 272, reader 4, ui 4, imageedit 13).

## 2026-12-22 — four UI issues reported from device screenshots (superseded by the verification pass below)
- Extraction strip had no progress/count: extract published itemCount=0 and bytesTotal=0. ZIP now reports N/total; other formats report the processed count.
- Library had no pull-to-refresh: added; lists return to the top after refreshing.
- Shapes had no outline: added optional outline colour; draft format VERSION 2 (still reads 1).
- PiP frame offset from image: drawImageLayer translated by -half size twice.
- Open: ShapeRenderer sets paint.color after paintFor(opacity), which likely overrides shape opacity.

## 2026-12-22 — editor forgot tool settings between images (superseded by the verification pass below)
- Added ToolPrefs: draw, shape, text and PiP styling persist; crop, rotate, cut and adjust do not.

## 2026-12-22 — editor colours and sliders (superseded by the verification pass below)
- Thin sliders with value readout (also fixes PiP sliders not following the finger); two-row palette with custom mixer first; smaller selection handles.

## 2026-12-22 — zoomed image covered the editor top bar (superseded by the verification pass below)
- Canvas area is now clipped to its bounds.

## 2026-12-22 — editor plan, part of Phase 0 (superseded by the verification pass below)
- Fixed: live brush width, one-tap cut, mosaic over erased pixels, cut prefix cache, crop-drag renders, shape opacity, PiP shadow clipping and frame opacity, outline ratio guard.
- Open: Restore hardness, resetCut auto-crop, owned bitmap release, density-scaled handles, off-main prefs warm-up.

## 2026-12-22 — rest of Phase 0 (superseded by the verification pass below)
- Restore follows hardness; removing a Keep cut reverts its auto-crop; handles and crop badge scale with density.
- Not changed on purpose: basePreview recycle (crash risk outweighs gain; GC reclaims it) and prefs warm-up (tiny file).

## 2026-12-22 — Phase 1, first part (superseded by the verification pass below)
- soften: symmetric ramp, no more erosion of the removal mask; byte buffers instead of float arrays.
- colorDistance2: redmean weighting, same overall scale. No existing tests cover either.

## 2026-12-22 — Phase 1: edge shift for wand and auto background (superseded by the verification pass below)
- New choke value (-8..8), draft VERSION 3 (reads 1 and 2).

## 2026-12-22 — plan batch (superseded by the verification pass below)
- Two-tone backgrounds (extra colour from top row), RDP + one smoothing pass, area validity, feather padding on auto-crop, overlay copies in filesDir.

## Image editor verification pass (2026-12-22) — current status of the editor items

Environment for this pass: Temurin JDK 21.0.13.1+2, Android SDK platform 36 + build-tools
35.0.0, Gradle 8.11.1, one Gradle process at a time. Commands and counts: `VERIFICATION.md`.

### Fixed or verified in this pass

| ID | Sev | Component | Finding | Status |
|---|---|---|---|---|
| EDIT-1 | H | `imageedit LiveGestures.setCutTuning` | `withChoke` was called without an import, so `:imageedit` did not compile at all — every editor item below was unreachable. Import added. | **FIXED — COMPILE VERIFIED** |
| EDIT-2 | M | `ShapeRenderer.drawShapeLayer` | With opacity below 100 % the wider outline showed through the stroke drawn over it. Outline and shape now render into one `saveLayerAlpha` around the shape bounds, so opacity composites once. | **FIXED — COMPILE VERIFIED**; visual result NOT viewed |
| EDIT-3 | M | `LiveGestures.withoutAutoCrop` / `CutOp.Keep` | The auto-crop was inferred from the drawn bounds, so a manual crop of the same extents could be reverted by mistake. `CutOp.Keep.autoCrop` now stores the exact crop. Draft `VERSION 4` writes it; v1–v3 decode it as `null`, so an old draft keeps its crop when the cut is removed. | **IMPLEMENTED — JVM VERIFIED** (`EditorDraftCodecTest`) |
| EDIT-4 | M | `LayerOperations.copyOverlaySource` | Overlay copies under `filesDir/overlays` were pruned by age only, so an old draft could lose the copy it restores from. Pruning now skips every path referenced by the open editor or by any stored draft; `EditorDraftStore.DIR_NAME` is the single source for the directory name. | **IMPLEMENTED — code reviewed**; device run pending |
| EDIT-5 | H | `imageedit editor (all items listed in the previous sections of this file)` | The whole editor branch was never compiled. It now compiles (`:core :ops :imageedit :app`) and the external suite passes. | **COMPILE + JVM VERIFIED** |

### Unit A — background removal (implemented in this pass)

| ID | Sev | Component | Finding / change | Status |
|---|---|---|---|---|
| CUT-A1 | M | `CutAlgorithms.cleanMask` + `CutEngine.eraseMask` | Mask cleanup now runs before the edge shift: one 3x3 open (drops specks) and one 3x3 close (fills pinholes). | **JVM VERIFIED** (`CutAlgorithmsTest`) |
| CUT-A2 | M | `CutAlgorithms.decontaminate` + `CutEngine.decontaminateEdges` | Partly transparent pixels are pulled toward the nearest fully opaque colour, in 128-row tiles, only when feather > 0. Removes the backdrop halo. | **JVM VERIFIED** (unit test of the blend); end-to-end halo NOT viewed |
| CUT-A3 | M | `CutOp.Wand.global`, `CutAlgorithms.floodGlobal`, `CutToolPanel` | Wand has Contiguous (default) and Whole image modes. Draft v4 stores the flag; v1–v3 decode `false`. | **JVM VERIFIED** (`floodGlobal` test, codec round trip) |
| CUT-A4 | M | `CutOp.Invert`, `CutEngine.invertAlpha`, `CutToolPanel` | "Invert transparency" button flips the alpha of the cut result, in 128-row tiles. | IMPLEMENTED — compile verified; behaviour NOT viewed |
| CUT-A5 | L | `CutBackdrop`, `EditorUiState.cutBackdrop`, `EditorCanvasDrawing`, `CutToolPanel` | Backdrop behind the image while the cut tool is active: checkerboard, white, black, red. Preview only; the export path never reads it. | IMPLEMENTED — compile verified; NOT viewed |
| CUT-A6 | M | `CutEngine.apply/applyInPlace(workMax)`, `RenderPipeline.fastCut`, `ImageEditorViewModel` slider commit | Cut masks are built at 1024 px while a slider moves and recomputed at 2048 px on release. The cut caches are dropped when the mode changes. | IMPLEMENTED — compile verified; frame cost NOT measured |

### Still open in the editor

| ID | Sev | Item | Status |
|---|---|---|---|
| EDIT-B | M | Cutting/cropping unit B: polygonal lasso (tap to add corners, undo point, close on first point), preview with draggable corners and Apply/Cancel, Replace/Add/Subtract combine modes, explicit "trim to cutout" toggle (disabled when the frame is rotated/flipped/cropped), magnifier loupe, `largestInscribedRect` straighten, pinch zoom anchored at the fingers' centre | **IMPLEMENTED — COMPILE + JVM VERIFIED** (UI behaviour NOT viewed on a device) |
| EDIT-C | M | Reliability/performance unit C: 16 ms live point buffer for strokes, export transparency choice (PNG transparent/white/black; JPEG/WebP fill white instead of black), `onCleared` cancels a running export, loupe + reused drawing paths | **IMPLEMENTED — COMPILE + JVM VERIFIED** |
| EDIT-D2 | L | `largestInscribedRect` + `CutShapes.closesPolygon/nearestPoint` tests (unit D) | **JVM VERIFIED** (`ImageGeometryTest`, 8 tests) |
| EDIT-R1 | L | `withoutAutoCrop` cannot revert the crop of a v1–v3 draft (no recorded crop value). The user can re-crop by hand. | ACCEPTED (documented degradation) |
| DTK-2 | L | `:core:detekt` / `:imageedit:detekt`: new CutAlgorithms/ImageGeometry findings and the 4 imageedit findings (LiveGestures, ImageEditorViewModel). | **FIXED — `:core:detekt`, `:ops:detekt`, `:imageedit:detekt` all BUILD SUCCESSFUL, 0 issues** in the final run (`VERIFICATION.md`); no behavior change |

## Final bug-fix, concurrency, security and hygiene pass (WU-A..WU-G, 2026-12-22)

IDs are the review-plan item IDs. Status is the strongest verification actually run;
device/UI behaviour was not viewed.

| ID | Sev | Component | Change | Status |
|---|---|---|---|---|
| H1 | H | `ArchiveBrowserController` | Move-out `mayDelete` decision re-checked on Main before disk mutation; false result aborts the flow. | FIXED — JVM test (`ArchivePasteGuardTest`) |
| M5 | M | `ArchiveBrowserController.planMoveOut` | Directory entries delete only when every file under them is proven DONE; partial deletes proven files only. | FIXED — JVM tests (5) |
| M6 | M | `ArchiveBrowserController.saveArchive` | Archive reload moved off Main. | FIXED — compile verified |
| H4 | H | `OfmApp` / `TextEditorScreen` / `BrowserViewModel` | Orphaned zip-entry edit opens read-only with a notice; `editArchive` refuses without a live model. | FIXED — compile verified; UI not viewed |
| H2 | H | `LiveGestures` / `EditorModels` | Wand and AutoBg always SUBTRACT. | FIXED — JVM test |
| M8 | M | `EditorModels.replaceCutOps` / `LiveGestures` | REPLACE keeps strokes, Invert and Pixelate. | FIXED — JVM tests |
| M1 | M | `EditorCanvas` / `EditorCanvasDrawing` | Loupe only for CUT tool; constant-size source rect; offset above finger. | FIXED — compile verified; UI not viewed |
| M7 | M | `ImageEditorViewModel.load` | State/history/draft restore on Main, `loading=false` last. Reviewed: decode stays on IO; cancellation rethrows; thumbnail/history/state publish on `mainImmediate`. | IMPLEMENTED — compile verified; UI not viewed |
| H3 | H | `OfmDocumentsProvider.createDocument` | `createParentAllowed` refuses symlink/non-directory/protected parents. | FIXED — JVM test |
| M2 | M | `OfmDocumentsProvider.query` | `parseChildrenUriPath` accepts `document/<id>/children` and SAF `tree/<treeId>/document/<id>/children` (returns the parent id). | FIXED — JVM test (`DocumentsProviderContractTest`) |
| WU-D | H/M | `FileKind`, `IncomingFiles`, `Navigation`, `OfmActivity` | MIME-aware `FileKinds.of`; sanitized/bounded staged names with inferred extensions; budget under lock + re-anchor; provenance cleanup; contained watchdog; zero-read probe. | FIXED — JVM tests; device provider behaviour not verified |
| WU-E | M | `MusicPlaybackLauncher/Service`, `MediaLibrary`, `MediaScreen/ViewModel` | ClipData bound (64); shared stopped report; non-custom intents reach media3; pending playlist consumed off Main; NULL `DATA` rows kept; URI-only media selections kept; shell path guards. Fallbacks reviewed; `MediaDeletePlan.ofPairs` covered by `MediaDeletePlanTest` (skips URI-only rows, never deletes them). | IMPLEMENTED — JVM tests/compile; not device verified |
| M17 | M | `FileOpOrchestrator` | Queued state published before enqueue; deferred recovery reported REJECTED. | FIXED — JVM test (`FileOpOrchestratorTest`, updated) |
| M13 | M | `OpAdmissions` | Ticket ceiling bounds orphan tagging. | FIXED — JVM test |
| L12 | L | `OpJournal.finishOp`, `FileOpEngine` | Terminal FINISHED/FAILED/CANCELLED states are final; timeout journals INTERRUPTED via `cancelledState`, with item-derived done/failed/skipped counts (L17 follow-up). | FIXED — JVM tests (fixtures + `TerminalStateGuardTest`, `ServiceQueuePersistenceTest`, `FileOpOrchestratorTest` timeout test) |
| L13 | L | `OpPathValidation` | Dangling symlinks resolved with a 16-hop cap. | FIXED — JVM tests (`WufHardeningTest`: resolve, target-inside-source guard, hop cap) |
| L14 | L | `ArchiveExtractor`, `ArchiveOpEngine`, `ArchiveCoordinator` | Direct-placement REPLACE backups registered for recovery. | FIXED — JVM tests (`WufHardeningTest`: registered backup kept with old content; unregistered backup removed) |
| L15 | L | `ZipRewriter.extractOne` | Unix symlink entries refused. | FIXED — JVM test (`WufHardeningTest`: symlink refused, normal entry extracted) |
| L16 | L | `PdfFile.parseIndirectAt` | Stream length arithmetic bounded and overflow-safe. | FIXED — JVM tests (`ParserRobustnessTest`: `Int.MAX_VALUE` and negative `/Length` fall back to endstream scan) |
| L17 | L | `FileOpOrchestrator.publishAbortOutcome`, `FileOpEngine` | Timeout/fatal outcomes carry the `ok` count; the cancelled/timeout journal finish now writes item-derived `done/failed/skipped` counts (found by the new test; the L12 guard had dropped the orchestrator's recount). | FIXED — JVM test (`FileOpOrchestratorTest`: timeout abort outcome `ok=1`, journal `INTERRUPTED` `ok=1`) |
| M11 | M | `TextEditorState` | `draftGeneration` stops a stale autosave from resurrecting a draft after save. | FIXED — JVM test |
| M12 | M | `EditorStorage` | Recovery `.bak` copies older than 7 days pruned. | FIXED — JVM tests (`EditorRecoveryTest`: old pruned, recent and non-bak kept, missing dir no-op) |
| L18 | L | `EditorStorage` | Shared `readBounded` for path and URI storage. | FIXED — JVM tests (`EditorRecoveryTest`: exact limit accepted, limit+1 throws `EditorTooLargeException`) |
| M10 | M | `TreeSize` | Iterator-level `DirectoryIteratorException` marks incomplete; injectable `openDirectory` seam. | FIXED — JVM test |
| M15 | M | `BrowserScreen` | Settled scroll positions persisted via `snapshotFlow`. | IMPLEMENTED — compile verified; UI not viewed |
| M16 | M | `app/proguard-rules.pro` | `ReaderFormat` keep rule added. | FIXED (source level) — R8 NOT VERIFIED |
| L2 | L | `FileViews` | Locale-keyed date formatter. | IMPLEMENTED — compile verified |
| L3 | L | `AppLog` | Shared formatter constants; drop count restored on failed offer. | FIXED — JVM test (`AppLogDropCountTest`) |
| L4 | L | `LastOpenedRegistry` | Initial parse off Main. | IMPLEMENTED — compile verified |
| L6 | L | `Hosts.RecoveryHost` | Dialog actions disabled while busy. | IMPLEMENTED — compile verified; UI not viewed |
| L7 | L | `HomeScreen` | Downloads hidden under limited media access; storage cards keyed/refreshed. | IMPLEMENTED — compile verified; UI not viewed |
| L8 | L | `PdfReaderState` | Stale index load returns null after close. | IMPLEMENTED — compile verified |
| L9 | L | `PptxReaderScreen` | Closing search clears the query. | IMPLEMENTED — compile verified |
| L10 | L | `LayerOperations` | Replaced bitmap recycled when the layer vanished. | IMPLEMENTED — compile verified |
| L11 | L | `ColorPickers` | Custom sliders keyed on `selected`. | IMPLEMENTED — compile verified |
| L19 | L | `RecentScreen` | Rows reload on resume. | IMPLEMENTED — compile verified; UI not viewed |
| WU-G | L | repository hygiene | Removed duplicate `imageedit/src/test`; reconciled docs; new `HISTORY.md`; updated test manifest/README. | DONE — L0/L1 |

## Targeted hardening pass (2026-12-23)

Status uses the strongest verification actually run in this pass (compile, JVM tests, detekt);
device UI/behaviour was not viewed.

| ID | Sev | Component | Change | Status |
|---|---|---|---|---|
| TS-1 | H | `ArchiveBrowserController` | `OpOutcomeWaiter` subscribes to outcomes before enqueue (no replay loss) with journal terminal fallback; fallback `ZipModel.load` uses `charsetUsed`; `saveArchive` re-checks session identity on Main before `setZipLoad` and side effects. | FIXED — JVM test (`ArchiveOutcomeRaceTest`); UI flow not device-tested |
| TS-2 | H | `FileOpOrchestrator`, `OpResultInbox` | Outcomes publish before results; normal results set `isError = failed > 0`, abort/error paths set `isError = true`; an early outcome is kept until its result arrives. | FIXED — JVM tests (`FileOpOrchestratorTest`, `ResultDeliveryBoardTest`) |
| TS-3 | H | `OpAdmissions`, `OpsCenter`, `FileOperationService` | `markOrphaned(opIds)` tags only admissions consumed by the dying service instance; `onDestroy` passes its own op ids (including recovered entries); `wakeLock` is `@Volatile`. | FIXED — compile/detekt verified; service lifecycle not device-tested |
| TS-4 | H | `OpTransferExecutor` | Folder conflict decisions apply to all direct policies (`SKIP`/`KEEP_BOTH`/`REPLACE`/`MERGE`), not `ASK` only; tree move merges only for `MERGE`/resumed merge, safe replace otherwise; cancelled copy keeps/restores the replaced backup. | FIXED — JVM tests (`FolderConflictTest`, updated merge-policy fixtures) |
| TS-5 | M | `ZipRewriter.extractOne` | Ratio basis uses the smaller of declared and actually read compressed bytes via a counting byte channel. | FIXED — compile/detekt verified; extraction suite green |
| TS-6 | M | `ArchiveExtractor`, `SplitZip`, `ArchiveOpEngine` | Direct-placement REPLACE backups use `prepare`/`markBackedUp`, rollback removes the record after restore; classification uses explicit `dirsPlaced`; split extract forwards backup store/op id and checks free space at the nearest existing ancestor. | FIXED — JVM tests (`ExtractDispositionTest`, `SplitZipExtractTest`) |
| TS-7 | H | `CropTransformOps` | `applyFreeRotation` syncs `cropSession.frame` with the straighten crop (and resets to full frame when returning to zero with no user crop), so `applyCropSession` keeps it. | FIXED — JVM test (`CutSmoothingSessionTest`) |
| TS-8 | M | `LiveGestures` | Only `CutShape.FREE` paths are smoothed (`shouldSmoothCutShape`); `RECT`/`SQUARE`/ellipse keep sharp corners. | FIXED — JVM test (`CutSmoothingSessionTest`) |
| TS-9 | M | `EditorCanvas`, `LiveGestures`, `ImageRenderer`, `ShapeRenderer` | Cut point radii are density/zoom aware; layer handle radius reduced to 24dp; `applyCutEdit` uses the preview's combine; border/shadow alpha multiply by layer opacity; layered arrow bounds include full arrow-head length. | IMPLEMENTED — compile/detekt verified; visuals NOT viewed |
| TS-10 | M | `IncomingFiles` | Staged names truncate huge suffixes and on Unicode code-point boundaries within 120 chars/200 UTF-8 bytes and never end with dot/space; cache eviction forgets provenance; metadata queries use a 3 s daemon timeout. | FIXED — JVM tests (`DocumentsProviderContractTest`); provider hang not device-tested |
| TS-11 | H | `PdfFile` | `objectFromStream`, `readXrefTable`, `readXrefStream` use Long arithmetic, Int range checks and xref entry iteration caps. | FIXED — JVM tests (`PdfOverflowTest`) |
| TS-12 | M | `MusicPlaybackService` | `startGeneration` invalidates stale token playlist consumption; `openCurrent` re-checks playlist/index after off-Main item building. | FIXED — compile verified; playback not device-tested |
| TS-13 | L | `EditorFontManager` | Imported font replaced with atomic move (`REPLACE_EXISTING`+`ATOMIC_MOVE`, fallback only when unsupported); cache evicted only after success. | FIXED — compile verified |
| TS-14 | M | `OfmDocumentsProvider` | `parseChildrenUriPath` accepts SAF `tree/<treeId>/document/<id>/children` and returns the parent id. | FIXED — JVM test (`DocumentsProviderContractTest`) |
| TS-15 | L | `BrowserScreenParts`, `BrowserScreen` | `NameDialog` takes `strictFat` (`true` in directories, `false` in archives), matching clipboard validation. | IMPLEMENTED — compile verified; UI not viewed |
| TS-16 | L | `OfmApp`, `BrowserViewModel`, `PdfReaderState`, `OpJournal`, `ZipCreator`, `PlaylistLoader` | Coil invalidation snapshots keys; stale listing failures do not show an error; root initializer avoids synchronous external-storage lookup; PDF reader cancels zoom/anchor jobs on close; empty-path `overlaps` returns false and `opStateOf` scans headers; zip creator fsyncs destination parent; `.lrc` decoded via `TextFile.decode`. | FIXED/IMPLEMENTED — compile + detekt verified; JVM suite green |
| TS-17 | L | docs / manifest | Updated `Tests/README.md` (105 files), `Tests/manifest.json` suite counts, removed the contradictory editor sentence in `REPORT.md`, unified environment labels, marked old rows historical and logged changes. | DONE — L1 |
