# CHANGES.md — current phase changes

## Fix-plan revision — Phase 2 reliability + Phase 4 docs (2026-12-25, compiled + tested)

- `app/.../archive/ArchiveCoordinator.kt`: runExtract wraps runExtractInner — pre-engine
  failures journal a FAILED record before rethrowing (M2); EMPTY_ARCHIVE shows the new
  `archive_empty` string (M1).
- `app/src/main/res/values/strings.xml`, `values-en/strings.xml`: `archive_empty`.
- `core/.../OpMessage.kt`: new `Timeout` typed code (+ decode) (M3).
- `ops/.../FileOpOrchestrator.kt`: timeout journal writes use the typed code; the
  `OpMessages.timeoutJournal` member was removed with its last implementer (M3).
- `app/.../CoreMessageResolver.kt`: `Timeout` -> `op_timeout_journal` (M3).
- `ops/.../OpResultInbox.kt`: pending outcomes are never evicted (M4).
- `app/.../browser/BrowserClipboardOps.kt`, `BulkRenameController.kt`,
  `BrowserViewModel.kt`: single rename routes through the journaled RenameCoordinator
  under `opsCenter.withOpLock`; bulk/undo also hold the lock (M13).
- `app/.../ops/FileOperationService.kt`: admission released on submit rejection (M17);
  KDoc of `foregroundNotification` corrected (H7).
- `core/.../NameRules.kt` + `FileKind.kt`: `extensionOf` — a leading-dot name has no
  extension (M5); applied in BrowserListLogic (2 sites), FileViews, FileFeatures,
  EditorFontManager, MusicPlaybackService titleOf, OfmDocumentsProvider.mimeOf.
- `app/.../browser/BrowserViewModel.kt`, `BrowserDialogState.kt`: SavedStateHandle reads
  snapshot on Main (`readSavedDialog`), disk probes on IO (M6); setSort reloads when the
  listing was truncated (M7).
- `app/.../platform/OfmDocumentsProvider.kt`: per-row canonicalization and root-path-set
  rebuild removed from addRow (M9).
- `app/.../platform/IncomingFiles.kt`: shared metadata executor lane with timeout-aware
  replacement (M15).
- `imageedit/.../engine/ImageExporter.kt`: the pre-cut bitmap is recycled immediately
  after the cut (M12).
- `reader/.../PdfEngine.kt`, `app/.../App.kt`: weak live-engine registry wired into
  onTrimMemory (M16, ex-DEV-2).
- `ui/.../layout/OfmPullToRefresh.kt`: retract moved from onPostScroll to onPreScroll (M14).
- `app/.../feature/home/HomeScreen.kt`: dead `usedFraction` removed (M8 cleanup).
- `documents/`: H8 — BUG-22/23/24, UI-17, DTK-4 renumbering + cross-references; REPORT
  stale claims corrected; PITFALLS orphan header fragment removed.
- New tests: `OpMessageTimeoutTest` (core), `OpResultInboxOutcomeRetentionTest` (ops).

## Fix-plan revision — Phase 1 critical bugs (2026-12-25, compiled + JVM tested)

- `app/.../browser/BrowserJail.kt`: new `isStagingRoot` decision (BUG-16).
- `app/.../browser/BrowserViewModel.kt`: `navigate()` rejects `Location.Dir(stagingRoot)`;
  `restoredStartLocation()` no longer restores the staging root.
- `app/.../browser/BrowserScreenParts.kt`: `Crumb.onClick` is nullable (jail-root crumb is
  display-only); `dirCrumbs` gains `rootClickable`.
- `app/.../browser/BrowserScreen.kt`: passes `rootClickable = !vm.isJailed(loc.dir)`.
- `core/.../FileOpEngine.kt`: new `ConflictResolver` fun interface (BUG-17).
- `core/.../ArchiveExtractor.kt`: `extract`/`placeDirectly` take `placeConflictResolver`;
  per-item ASK resolution with apply-to-all caches (file/folder apart, mirroring
  `RunContext`); placement loop checks cancellation between items.
- `core/.../ArchiveOpEngine.kt`, `core/.../SplitZip.kt`: resolver pass-through.
- `app/.../archive/ArchiveCoordinator.kt`: `DirectPlaceConflictResolver` bridges the hook to
  the suspending conflict dialog flow (stop/timeout noticed while waiting aborts).
- `ops/.../OpRecoveryActions.kt`: RENAME recovery acknowledges only a genuinely FINISHED
  result (BUG-18).
- `reader/.../PdfReaderState.kt`: scan and search callbacks deliver with
  `withContext(AppDispatchers.main)` instead of fire-and-forget `launch` (BUG-19).
- `reader/.../PdfEngine.kt`, `reader/.../PdfTextIndex.kt`: progress/search callbacks are
  `suspend`.
- `app/.../media/MusicPlaybackLauncher.kt`: ClipData grant window starts at the selected
  track; extracted `clipGrantWindow` (BUG-20).
- `ops/.../FileOpOrchestrator.kt`: new `markUnsettledInterrupted(opIds)` (BUG-21).
- `app/.../ops/FileOperationService.kt`: `TIMEOUT_SETTLE_MS` 5 s -> 2.5 s; unsettled ops
  get INTERRUPTED persisted before `stopSelf()`.
- `reader/build.gradle.kts`: `testImplementation(libs.kotlinx.coroutines.test)` for the
  H3 regression test.
- New external test package `Tests/` (runner `run-tests.sh`, `verify_manifest.py`,
  `manifest.json`, regression tests; old package absent — see ISSUES.md TEST-4).

## UX remediation WU-2 to WU-7 (2026-12-25, not compiled)

- `:ui`: tonal secondary button, disabled states, chip check/semantics, text field, slider
  (scroll-safe, ring, ticks), pull indicator, bottom sheet (clip, width, animation, BUG-15
  height), drawer width and fling, dialog semantics and settings rows, `BidiText` locale.
- `OfmScaffold` now owns the navigation-bar inset when its bottom bar is absent or empty.
- `OfmTextButton` lays content out in a row (icon and label used to overlap).
- Screens: narrow-width wrapping, BiDi isolates, accessibility roles and 48 dp targets,
  Home/Recent/Media/History/Recovery/Settings refinements, image viewer immersive mode and
  quick actions, editor and reader improvements, cut tool split into tabs.

Choices that differ from the plan:

- 3.2 is solved once in `OfmScaffold`, not screen by screen.
- Dialog and drawer widths use a different modifier order; the planned order would not cap them.
- The reader search strip always uses two lines.
- History counts are not LTR-isolated: they are part of a localized sentence.

Not done: PPTX font-size settings sheet; optional Home recovery chip; optional spacing
change for custom-content `OfmButton`.

## UX remediation WU-1 (2026-12-24, not compiled)

Items 1.1-1.10: top progress strip no longer lifts the snackbar; snackbars queue (FIFO);
inline copy feedback in file details and PDF text sheet; PDF line highlight restored;
Back closes editor search; recovery scan error stays visible; browser scroll positions kept
in the ViewModel; browser grid gaps; storage permission check off the main thread; circular
loupe with crosshair and density-scaled strokes.

## Calm Blue redesign, batches 2-8 (2026-12-24)

- Components: outlined secondary button, 2dp field focus + error icon, borderless dark cards
  and dialogs, 16dp sheet corners, bars that grow with font scale.
- Patterns: one card per file (list and grid), 2dp accent selection, names aligned to UI start,
  `EmptyState` accepts title/action, percentage in the operation progress strip.
- Screens: spacing and corners from tokens; content colours moved to `OfmContentColors`/`OfmKindColors`.

## Calm Blue redesign, batch 1: foundation (2026-12-24)

| File | Change |
|---|---|
| `ui/.../theme/OfmColors.kt` | Editorial Dark/Light palettes replaced by `CalmDarkPalette`/`CalmLightPalette`. |
| `ui/.../theme/OfmTypography.kt` | Scale is now 20/16/15/14/12 sp; `label` weight is Normal. `display` unchanged. |
| `ui/.../theme/OfmShapes.kt` | Corners 4/8/8/12/16 dp (were 2/4/6/8/12). |
| `ui/.../theme/OfmSpacing.kt` | `Dim.Tile` 48 -> 40 dp. |
| `ui/.../theme/OfmTheme.kt` | Palette names. |
| `ui/.../components/OfmControls.kt` | Checkbox uses `shapes.xs` so it keeps a 4 dp corner. |
| `app/.../ui/components/KindStyle.kt` | Folder tint follows the new accent. |
| `app/src/main/res/values{,-night}/colors.xml` | `ofm_primary`/`ofm_on_primary` follow the new accent. |
| `reader/src/main/assets/docx/reader.css`, `reader/.../DocxReaderScreen.kt` | DOCX colours and the dark WebView background follow the new palette. |

## Final polish pass (2026-12-23, late)

| File | Change |
|---|---|
| `ui/.../layout/OfmNavigationDrawer.kt` | `content()` now has ONE call site: `Box(if (fraction > 0f) Modifier.clearAndSetSemantics {} else Modifier) { content() }`. The old `if/else` called `content()` from two branches, so opening or closing the drawer rebuilt the screen and lost its scroll position. |
| `ui/.../components/OfmIconButton.kt` | New optional `onLongClick: (() -> Unit)? = null`; the gesture modifier is `combinedClickable` with that value (null keeps plain click behaviour). `interactionSource` still feeds press state. |
| `imageedit/.../ui/ImageEditorScreen.kt` | Compare no longer compares `SystemClock.uptimeMillis()` with a stored press start: tap/keyboard/TalkBack take `onClick` and toggle, a hold takes the no-op `onLongClick` and only peeks through `isPressed`. `LONG_PRESS_MS` and the `SystemClock` import were removed. |
| `ui/.../components/Sheets.kt` | `statusBarsPadding()` moved from the sheet `Column` to the outer scrim `Box` (after the background), so the padded area is the full-screen sheet host rather than the sheet body. |
| `app/.../ui/components/FileViews.kt` | The file size part also goes through `monoSafe()`, so an Arabic size string is not forced into the monospace face. |
| `app/.../ui/feature/home/HomeScreen.kt` | The used/free sentence on the primary and secondary storage cards uses `typography.body`, not `typography.mono`. |
| `app/.../AppContainer.kt`, `app/.../ui/shell/OfmActivity.kt`, `app/.../ops/FileOperationService.kt` | POST_NOTIFICATIONS is no longer requested in `onCreate`. The started activity registers `AppContainer.requestNotificationPermission`; `FileOperationService.enqueue` calls it for every non-resume request and then continues. Denial is ignored. |
| `ui/config/detekt/baseline.xml` | The three existing `OfmIconButton` (first overload) entry texts were refreshed for the new parameter. No baseline entry was added. |

## Second static-review pass (2026-12-23, late)

| File | Change |
|---|---|
| `ui/.../components/OfmSlider.kt` | The brush track is drawn at `Offset(0f, top)` with the disabled `alpha`; `valueRange` is a `pointerInput` key so the gesture no longer holds a stale range. |
| `ui/.../components/OfmIconButton.kt` | `interactionSource` is passed to `clickable` with `LocalIndication.current`; file-level `@Suppress("LongParameterList")` keeps the signature unchanged. |
| `imageedit/.../ui/ImageEditorScreen.kt` | Compare: the press time is recorded while pressed and a hold of `LONG_PRESS_MS` (500) only peeks at the original; the tool-row corner uses `OfmTheme.shapes.xl`. |
| `ui/.../components/OfmDialog.kt` | `SingleChoiceDialog` option column scrolls; no global scroll added to `OfmDialog`. |
| `app/.../ui/components/FileViews.kt` | `monoSafe()` uses named `RTL_CODE_RANGES`; dates and parent names use monospace only without RTL characters. |
| `app/.../ui/shell/AppDrawer.kt` | Drawer content has `statusBarsPadding()` and `navigationBarsPadding()`. |
| `ui/.../layout/OfmNavigationDrawer.kt` | Background content is `clearAndSetSemantics {}` while open; the panel has a `paneTitle`; the scrim exposes a close description and click action. New `ui_navigation_menu`/`ui_close_drawer` strings in both locales. |
| `ui/.../components/Sheets.kt` | `OfmBottomSheet` follows the finger with an `Animatable`, dismisses once on drag end, pads the status bar, and draws only a top border. |
| `ui/.../components/OfmControls.kt` | Disabled checkbox and chip draw at 0.38 alpha, including the checked/selected state. |
| `app/.../feature/texteditor/TextEditorPanels.kt` | Weight chips are a `FlowRow` with `Role.RadioButton`; the colour block moved to `EditorColorSection`, which shows `ui_color_contrast` when a pair is rejected; `luminance` is a local function. |
| `app/.../feature/texteditor/TextEditorScreen.kt` | `navigationBarsPadding()` before `imePadding()`. |
| `reader/.../ReaderChrome.kt` | `ThemeChips` and `ReaderErrorState` use `FlowRow`; theme chips pass `Role.RadioButton`. |
| `imageedit/.../ui/CutToolPanel.kt`, `TextToolPanel.kt` | Wand chips and alignment chips use `FlowRow`; single-choice chips pass `Role.RadioButton`; `@file:OptIn(ExperimentalLayoutApi::class)` keeps signatures stable. |
| `app/.../feature/browser/BrowserScreenParts.kt` | `SearchField` is 48 dp, bordered, has a clear button and uses `FocusOnReady`. |
| `app/.../feature/home/HomeScreen.kt`, `player/PlayerScreen.kt`, `imageviewer/ImageViewerScreen.kt` | Storage figures, the player clock/counter and the viewer counter use `typography.mono`. |
| `ui/.../theme/OfmTypography.kt` | `mono`/`monoSmall` set `fontFeatureSettings = "tnum"`. |
| `app/src/main/AndroidManifest.xml`, `app/.../ui/shell/OfmActivity.kt` | Declared POST_NOTIFICATIONS and request it on Android 13+ at start; the result is ignored so operations continue. |
| `app/.../platform/OfmDocumentsProvider.kt` | `leafVisibleInsideRoots` fails closed and takes an injectable `canonicalParentOf` mapper for tests. |
| `core/.../PathRedactor.kt` | An apostrophe no longer ends a path; both path patterns stop only at a double quote. |
| `reader/.../DocxReaderScreen.kt` | Dark WebView background is `#101110`. |
| `app/src/main/res/values-night/colors.xml` | `ofm_on_primary` is `#172100`. |
| `ui/config/detekt/baseline.xml`, `app/config/detekt/baseline.xml` | Removed the two stale `OfmTheme.kt` MagicNumber entries; refreshed the existing `OfmIconButton` and `leafVisibleInsideRoots` entry texts after their signatures changed. |
| `Tests/suites/app/.../LeafVisibilityTest.kt`, `Tests/suites/core/.../PathRedactorTest.kt` | New tests: fail-closed canonical parent (+ positive case) and apostrophe redaction. |

## Static-review defect pass (2026-12-23, evening)

| File | Change |
|---|---|
| `ui/.../layout/OfmNavigationDrawer.kt` | Drag-to-close delta is `(if (rtl) -dx else dx) / widthPx`; the panel is always `Alignment.CenterStart` and hides with `-(1f - fraction) * widthPx` (offset already mirrors in RTL). Edge swipe waits for touch slop, needs mostly-horizontal movement, ignores already-consumed changes; `onDragCancel` settles like `onDragEnd`. |
| `ui/.../components/OfmDialog.kt` | The scrim only calls `onDismiss` when `dismissOnClickOutside` is true; added status/navigation/IME padding; the text area is `weight(1f, fill = false)`; removed the unused scroll imports. |
| `ui/.../components/OfmSlider.kt` | Value mapping moved to `SliderSpec`: touch x over the usable width, clamp + step snapping in `valueOf`, `setProgress` now reports a finished change. RTL fills from the thumb to the right edge. New `trackBrush` paints the whole track and is mirrored in RTL. |
| `imageedit/.../ui/PanelPrimitives.kt` | `EditorSlider` passes `trackBrush` through and no longer forces `Modifier.height(32.dp)`. |
| `ui/.../layout/OfmPullToRefresh.kt` | `onPreFling` always resets `pull` and calls `refresh()` only when the pull passed the threshold. |
| `ui/.../components/OfmControls.kt` | `OfmSwitch` uses a 52x48 dp box with 3 dp thumb insets; disabled switch/radio draw at 0.38 alpha; `OfmChip` is 48 dp high and takes a `role` (default `Tab`). |
| `ui/.../components/OfmButton.kt` | Disabled buttons dim their background and use `borderDecorative` for the outlined border. |
| `ui/.../components/OfmProgress.kt` | `OfmLinearProgress` publishes `progressBarRangeInfo` and mirrors its fill and sweep in RTL. |
| `ui/.../components/Sheets.kt` | Dismiss drag accumulates and compares against 48.dp; `SortSheet` rows are `selectable` radio rows, its direction chips pass `Role.RadioButton`, and its content scrolls. |
| `app/.../ui/components/MiniPlayer.kt`, `ActionBar.kt` | 1 dp `borderDecorative` divider above the content. |
| `app/.../ui/feature/home/HomeScreen.kt` | Secondary volumes moved above the quick-access title with an `OfmLinearProgress`; extracted `SecondaryStorageCard`; the fixed-height grid is now two-card rows that size to content. |
| `app/.../ui/components/FileViews.kt` | Meta parts are `MetaPart(text, mono)`; monospace comes from the part type (size, extension, date, path), so "Folder" uses the normal face. |
| `app/.../ui/shell/Hosts.kt` | Recovery dialog text scrolls inside the bounded dialog area. |
| `ui/.../theme/OfmTheme.kt` | Removed the unused `BrandGreen`/`BrandGreenDark` tokens. |
| `app/src/main/res/values-night/colors.xml` | `ofm_primary` is `#C5F36A` to match the dark accent; light stays `#006D3C`. |
| `app/src/main/res/values{,-en}/ui_strings.xml` | Removed the unused `ui_dynamic_color*` strings. |
| `imageedit/config/detekt/baseline.xml` | Removed the two stale Material 3 entries in `PanelPrimitives.kt` and `ImageEditorScreen.kt`. |


## Device pass — simplify `BrowserScreen`, fix the meta line (2026-12-23)

| File | Change |
|---|---|
| `app/.../ui/feature/browser/BrowserScreen.kt` | Removed the dead `last` scroll state (written, never read), the `snapshotStateOr` wrapper and the FQN calls (`AnimatedVisibility`, `mutableStateMapOf`, `derivedStateOf`, `rememberCoroutineScope`, `LazyListState`, `LazyGridState`); added `firstVisibleIndex`, `SCROLL_TOP_THRESHOLD`, the `NoticeLine` helper for the four notice rows, the `ScrollToTopButton` composable and the `SelectionActionBar` composable that replaces the two duplicated action lists. No behaviour change. |
| `app/.../ui/components/FileViews.kt` | **UI-2**: `MetaLine` gave every part `weight(1f, fill = false)`, so the date was ellipsised on a narrow screen; only the last part takes the leftover width now. |
| `ui/.../common/FocusOnReady.kt` | The retry count is the named constant `FOCUS_RETRY_FRAMES` instead of a literal 60. |

## Editorial Dark redesign (v0.8.8-debugged) — current phase

### Build files and dependencies

| File | Change |
|---|---|
| `app/build.gradle.kts`, `ui/build.gradle.kts`, `reader/build.gradle.kts`, `imageedit/build.gradle.kts` | Removed `implementation(libs.compose.material3)`; added `compose-ui`, `compose-foundation`, `compose-animation`. Material 3 had supplied those three transitively, so removing it alone broke `:ui`. |
| `gradle/libs.versions.toml` | Removed the `compose-material3` library entry; added `compose-ui`, `compose-foundation`, `compose-animation` (versions come from the BOM). |
| `Tests/manifest.json` | Refreshed the SHA-256 of all ten tracked build files. |

### `:app` screens — M3 to OFM widgets

| File | Change |
|---|---|
| `app/.../ui/components/FileDetailsDialog.kt` | `AlertDialog` with `confirmButton`/`dismissButton` became `OfmDialog` with `DialogAction`s; the copy action is now the dismiss slot. |
| `app/.../feature/history/OperationHistoryScreen.kt` | `Scaffold`/`TopAppBar` became `OfmScaffold` + app `OfmTopBar` with a `TopBarAction`. |
| `app/.../feature/recent/RecentScreen.kt` | Same swap; the drawer icon and the clear action stay in the UI-level `OfmTopBar` slots. |
| `app/.../feature/recovery/RecoveryCenterScreen.kt` | `Scaffold`/`TopAppBar` became `OfmScaffold` + app `OfmTopBar`. |
| `app/.../feature/settings/SettingsScreen.kt` | `pinnedScrollBehavior`/`nestedScroll` removed; `OfmScaffold` + `OfmTopBar`; `M3TextButton` became `OfmTextButton`; the dynamic-colour switch was removed because `ThemeManager` no longer owns it. |
| `app/.../feature/texteditor/TextEditorScreen.kt` | `Scaffold`/`TopAppBar` became `OfmScaffold`/`OfmTopBar` with the editor background colour; `OutlinedTextField` became `OfmTextField`; `ExperimentalMaterial3Api` dropped. |
| `app/.../feature/texteditor/TextEditorPanels.kt` | `ModalBottomSheet` became `OfmBottomSheet`; the font-delete `AlertDialog` became `OfmDialog`; the chip `trailingIcon` (not in the OFM chip) became a separate `OfmIconButton`. |
| `app/.../feature/library/MediaScreen.kt` | Selection and normal top bars merged into one `UiOfmTopBar`; `PullToRefreshBox` became `OfmPullToRefresh`; the drawer action is read outside the click lambda. |
| `app/.../feature/home/HomeScreen.kt` | `Scaffold`/`TopAppBar` became `OfmScaffold`/`OfmTopBar`; `CardDefaults.cardColors(...)` became `color = ...`; `OfmLinearProgress { }` became a plain Float. |
| `app/.../feature/player/PlayerScreen.kt` | `Scaffold`/`TopAppBar` became `OfmScaffold`/app `OfmTopBar`; `FilledIconButton` became `OfmIconButton(variant = Filled)`. |
| `app/.../feature/browser/BrowserScreen.kt` | `Scaffold` became `OfmScaffold`; the three top bars became two `UiOfmTopBar` branches plus a new `SearchTopBar`; `PullToRefreshBox` became `OfmPullToRefresh`; progress bars take `progress = null`; the scroll-to-top button uses `variant = Raised`; the per-row `OfmDivider` was removed because `FileRow` already draws one. |
| `app/.../feature/browser/BrowserScreenParts.kt` | `NameDialog` and the bulk-rename fields use `OfmDialog`/`OfmTextField`; `Button` became `OfmButton`; colour tokens `error`/`onSurface`/`onSurfaceVariant`/`outline` became `danger`/`textPrimary`/`textSecondary`/`borderInteractive`; progress lambdas became plain Floats. |

### Design tokens

| File | Change |
|---|---|
| `app/.../ui/components/KindStyle.kt` | Folder icon uses the accent token (`#C5F36A` dark, `#172100` light) instead of `BrandGreen`/`BrandGreenDark`. |
| `app/.../ui/components/FileViews.kt` | `MetaLine` sets monospace only for parts without RTL letters or bidi isolates; Arabic names and paths keep the text face. |
| `reader/src/main/assets/docx/reader.css` | Dark block uses the Editorial Dark tokens (`#101110`, `#F1F1EA`, `#C5F36A`, `#30352F`, `#202320`). |

### Lint and static analysis

| File | Change |
|---|---|
| `core/.../OpRecovery.kt` | Object got a justified `@Suppress("TooManyFunctions")`; `recoverRename` also suppresses `ReturnCount`; one long line wrapped. |
| `imageedit/.../ui/CropToolPanel.kt`, `RotateToolPanel.kt`, `Shape*`, `EditorCanvasControls.kt`, `CutToolPanel.kt`, `ImageEditorScreen.kt`, `ImageToolPanel.kt` | 14 lines longer than 120 characters wrapped; no behaviour change. |
| `app/config/detekt/baseline.xml`, `reader/config/detekt/baseline.xml`, `ui/config/detekt/baseline.xml` | NEW baselines for the style findings these modules always had but were never checked against (DTK-4). |

## Earlier change units of this version (see `HISTORY.md` for the chronology)

## Image editor — cut/straighten correctness

| File | Change |
|---|---|
| `core/.../imageedit/ImageGeometry.kt`, `imageedit/.../CropTransformOps.kt` | Straighten crop now applies the quarter turns first and only the free angle afterwards (no empty corners after 90° + straighten). |
| `imageedit/.../model/EditorModels.kt`, `engine/CutEngine.kt`, `LiveGestures.kt` | Keep/Erase/Replace combine rules: Erase with the default combine now erases; "add" Keep restores inside the shape. |
| `imageedit/.../draft/EditorDraftCodec.kt` | Draft version 5 stores the combine mode (older drafts load as before). |
| `imageedit/.../RenderPipeline.kt` | Preview drops masks before a Replace, like the export. |
| `app/proguard-rules.pro` | Keeps `CutCombine` names used by drafts. |

## Name conflicts — ask instead of renaming or merging silently

| File | Change |
|---|---|
| `core/.../FileOpEngine.kt`, `OpTransferExecutor.kt` | `ConflictPolicy.MERGE`; folder-on-folder asks (replace / merge / rename / skip); a replaced folder is removed only after the whole copy succeeded. |
| `core/.../ZipModel.kt`, `ZipConflicts.kt` (new) | The same choices when adding or moving inside an archive; only items that fully got in are reported. |
| `app/.../usecase/ArchiveConflicts.kt` (new), `ZipItemTransfer.kt`, `ArchiveBrowserController.kt`, `BrowserClipboardOps.kt` | Paste into an archive shows the dialog; a move deletes only the sources that were added; creating an existing name reports "exists". |
| `app/.../ui/shell/Hosts.kt`, `strings.xml` (ar, en) | Four-choice dialog with apply-to-all and a folder-replace warning. |

Unchanged on purpose: pasting into the item's own folder still creates a numbered copy.

Not compiled or run: the Android parts (app UI, controllers, `CutEngine`, `RenderPipeline`, `LiveGestures`, `CropTransformOps`) — no Android SDK was available.

## WU-1 — MusicPlaybackService security (SEC-1, SEC-2)

| File | Change |
|---|---|
| `app/src/main/java/org/openfilemanager/app/media/MusicPlaybackService.kt` | Added `isCommandAuthorized` (constant-time per-process capability token gate) and `isPlayableUri` (scheme allowlist: local paths / `content` / `file`). `onStartCommand` now rejects unauthenticated custom actions (never executes them), bridges the `startForegroundService` contract before stopping (`stopAfterUnhandledStart`, `rejectUntrustedStart`) so an external start can no longer crash the app, and filters playlist entries through `isPlayableUri`. Companion: `EXTRA_AUTH`, `CUSTOM_ACTIONS`, 256-bit `COMMAND_TOKEN` (+`commandAuthToken()` accessor). Behavior for authenticated in-process commands unchanged; platform intents (null action, MEDIA_BUTTON) still flow to media3. |
| `app/src/main/java/org/openfilemanager/app/media/MusicPlaybackLauncher.kt` | Attaches `EXTRA_AUTH` on all three command paths (large-playlist token path, direct path, both `command()` overloads). |
| `Tests/suites/app/.../media/PlaybackCommandAuthTest.kt` | NEW: 9 tests — token acceptance/refusal (incl. prefix/length forgeries), CUSTOM_ACTIONS completeness, platform actions excluded, playable scheme allowlist, token stability/entropy. |

## WU-2 — Import pipeline (BUG-1, BUG-2, BUG-3, SEC-3)

| File | Change |
|---|---|
| `app/src/main/java/org/openfilemanager/app/platform/IncomingFiles.kt` | (a) `copyStreamUnderBudget` extracted (JVM-testable): reservations clamped to `min(chunk, remaining)`; at zero remaining a 1-byte EOF probe distinguishes exact-cap acceptance from over-cap rejection — fixes the exact-limit rejection. (b) NEW `StagingGuard`: process-wide 2 GiB pool (reserve/refund/written) shared by all batches, re-anchored from disk at each batch start; live-batch registry. (c) `reconcileCache` replaces the plain start purge+enforce (purge → scan → anchor → evict, live dirs never deleted). (d) `purgeStale`/`enforceTotalBudget` skip live batches. (e) `BatchBudget.remaining()` accessor + negative-reservation hardening. (f) `declaredTotalBytesLocal` saturates at MAX_BYTES (lying-provider overflow). |
| `Tests/suites/app/.../platform/IncomingFilesBudgetBoundaryTest.kt` | NEW: 16 tests — exact cap / cap−1 / cap+1 / cap-aligned / sub-chunk caps / empty stream / aggregate-exact / aggregate-over / interrupted read / concurrent batches vs shared pool / pool re-anchor & liveness / stuck-batch accounting / budget primitives. |

## WU-3 — Image editor memory (MEM-1..MEM-4)

| File | Change |
|---|---|
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/LayerOperations.kt` | `bakeOverlayUpright` now decodes through `ImageDecoder.decodePreview` bounded at `ImageExporter.EXPORT_CAP` (8192 px, 40 M-pixel budget) instead of full-resolution `decodeFile`; the baked-file verification is bounds-only. Fidelity unchanged (every consumer decodes the file sampled to ≤ this cap). |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/engine/ImageExporter.kt` | `EXPORT_CAP` private → internal (shared bound for the bake). |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/ImageEditHistory.kt` | Optional `retainedCostOf` + `maxCostBytes` (default 192 MB): evicts oldest undo snapshots beyond the byte budget while keeping ≥1 undo step; entry cap unchanged. |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/ImageEditorViewModel.kt` | Wires `retainedBitmapBytes` (distinct-bitmap allocation sum over retained snapshots) into the history. |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/RenderPipeline.kt` | Frame pacing (16 ms floor, CONFLATED trailing edge) and a reusable `liveCutScratch` (copy+applyInPlace) replacing the per-frame full-size live-cut allocation; scratch recycled with the other pipeline-owned bitmaps. |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/engine/CutEngine.kt` | Static `pixelCache` key now a `WeakReference` (no longer pins the last editor's preview for process lifetime). |
| `Tests/suites/imageedit/.../ImageEditHistoryTest.kt` | +4 tests: budget eviction, last-step survival, default-budget bound sanity. |

## WU-4 — Build (BLD-1, BLD-2)

| File | Change |
|---|---|
| `app/proguard-rules.pro` | Keep rules for the four by-name-persisted enums missing coverage: `LibraryTab`, `SortFieldCore`, `SortDirectionCore`, `ReaderTheme`. |
| `documents/ISSUES.md` | BLD-1 re-assessed with official-matrix evidence → WONT FIX (see ISSUES.md). No toolchain change. |


## Follow-up corrective pass — 2026-12-21

| File | Change |
|---|---|
| `app/src/main/java/org/openfilemanager/app/platform/IncomingFiles.kt` | Fixed the remaining declared-size overflow: the code now clamps and checks remaining headroom before addition, rather than adding first and clamping after a possible `Long` wraparound. |
| `Tests/suites/app/src/test/java/org/openfilemanager/app/platform/IncomingFilesBudgetBoundaryTest.kt` | Added regression coverage for `Long.MAX_VALUE`, negative provider sizes, ordinary aggregation, and exact/over-cap saturation. |
| `Tests/run-tests.sh` | Reworked staging to serialize runs, record recovery intent before modifying module test trees, commit backups via temporary directories, and recover interrupted staging before manifest verification. Stale or ambiguous recovery state is preserved and reported rather than deleted. |
| `documents/ISSUES.md`, `documents/REPORT.md`, `documents/VERIFICATION.md` | Reconciled stale status statements and distinguished implemented fixes from runtime/release verification that has not been performed. |

## URI-first file access campaign (WU-5..WU-8) — 2026-12-22

| File | Change |
|---|---|
| `core/src/main/kotlin/org/openfilemanager/core/FileSource.kt` | NEW. Android-free `FileSource` contract (identity, display name, MIME, source URI, provable local path, size, modification time, read/write capability, stream openers, random-access hint) and `LocalFileSource` for plain files. |
| `app/src/main/java/org/openfilemanager/app/platform/UriFileSource.kt` | NEW. ContentResolver-backed source: OpenableColumns metadata, DocumentsContract last-modified/write flags, persistable-grant check. Writes are refused unless provider flags prove support. |
| `app/src/main/java/org/openfilemanager/app/platform/FileLocations.kt` | NEW. Location identity helpers (path vs `content://`/`file://`), bounded provenance cache, Coil model selection, route existence probe, stream openers. |
| `app/src/main/java/org/openfilemanager/app/platform/IncomingFiles.kt` | Replaced `directOpenInfo` with `describe` (name/MIME cached) plus `canOpenDirectly`; `requiresStaging` now only covers archives; added `retainPersistableGrant` (only when the intent offered a persistable grant) and `stagedCopyFor` reverse provenance. |
| `app/src/main/java/org/openfilemanager/app/ui/shell/OfmActivity.kt` | Single incoming files of directly consumable kinds open in-app by URI; persistable grants are retained conditionally; external handoff and guarded staging remain for other kinds and batches. |
| `app/src/main/java/org/openfilemanager/app/ui/shell/Navigation.kt` | `openFile` resolves display names from locations and routes URI-backed images/audio/text/code; added `openIncomingUri`; route restoration probes content URIs instead of assuming a path. |
| `app/src/main/java/org/openfilemanager/app/platform/Intents.kt` | `shareFiles` now delegates to `shareLocations` (content URIs forwarded with a read grant); added `openLocationWithSystem` for path-or-URI external opens. |
| `app/src/main/java/org/openfilemanager/app/ui/feature/imageviewer/ImageViewerScreen.kt` | Coil decodes content URIs directly; share/details/open-with are URI-aware; delete and image-edit actions are offered only for provable local files. |
| `app/src/main/java/org/openfilemanager/app/editor/EditorStorage.kt` | NEW. `EditorStorage` contract, atomic path storage, and provider storage with pre-write backup and rollback on failed URI writes. |
| `app/src/main/java/org/openfilemanager/app/editor/TextEditorState.kt` | Reads/writes through `EditorStorage` instead of assuming `File`; size and hash checks stay before any write, and a failed provider write keeps the original content. |
| `app/src/main/java/org/openfilemanager/app/ui/feature/texteditor/TextEditorScreen.kt` | Uses `LocationEditorStorage` and a location-based title, so text/code received by URI opens and saves without a cache copy; turns read-only when storage reports no write capability. |
| `app/src/main/java/org/openfilemanager/app/ui/shell/OfmApp.kt` | Viewer external open records only provable local paths and delegates to `openLocationWithSystem`. |
| `app/src/main/java/org/openfilemanager/app/ui/shell/OfmActivity.kt`, `Navigation.kt` | Multi-image and multi-audio incoming batches stay URI-backed through `openIncomingImages`/`openIncomingAudio`. |
| `app/src/main/java/org/openfilemanager/app/media/MusicPlaybackLauncher.kt` | Playlist handoff grants read access to every content URI (bounded) instead of only the first entry. |
| `app/src/main/java/org/openfilemanager/app/ui/components/FileDetailsDialog.kt` | Separates provable full path, original source URI and cache working copy; provider files show "actual path not available" instead of a cache path; URI metadata is read through `FileSource`. |
| `app/src/main/res/values/ui_strings.xml`, `values-en/ui_strings.xml` | Added the "actual path is not available through the file provider" message. |
| `Tests/suites/core/src/test/kotlin/org/openfilemanager/core/FileSourceTest.kt` | NEW. Local source metadata, stream round-trip, missing-file behavior. |
| `Tests/suites/app/src/test/java/org/openfilemanager/app/editor/TextEditorUriStorageTest.kt` | NEW. URI-like location load/save and failed-write rollback through `EditorStorage`. |
| `Tests/suites/app/src/test/java/org/openfilemanager/app/ui/shell/RouteCodecTest.kt` | NEW. Content-URI route round-trip and restore-drop coverage. |
| `Tests/suites/app/src/test/java/org/openfilemanager/app/editor/TextEditorStateTest.kt` | Adapted to the `EditorStorage` constructor; behavior assertions unchanged. |
| `Tests/suites/app/src/test/java/org/openfilemanager/app/AppRegressionTest.kt` | Updated the staging-policy assertions for the new URI-consumable kinds. |

## DBG campaign — code-review fix wave (REV-H1..REV-M10, REV-L1..L7)

Source review: `upload/Pasted Content_1797899689982.txt` (OpenFileManager 0.8.8 review).
All changes verified at JVM level in this environment; device behavior NOT VERIFIED.

| File | Change |
|---|---|
| `core/src/main/kotlin/org/openfilemanager/core/OpTransferExecutor.kt` | **REV-H1**: `copyOne()` parent guard reordered — a *missing* parent directory is now created by `Files.createDirectories` instead of failing with `DESTINATION_IS_FILE`; an existing non-directory parent (or symlink-escaping ancestor) still fails with the typed message. |
| `app/src/main/java/org/openfilemanager/app/platform/IncomingFiles.kt` | **REV-H2**: `requiresStaging()` returns true for built-in reader kinds via `ReaderRouting.isBuiltInReader` (pdf/docx/pptx/doc): incoming documents now stage to cache and open in the in-app readers instead of bouncing out via `openUriWithSystem` to a third-party app. |
| `app/proguard-rules.pro` | **REV-H3**: 8 missing `-keepclassmembers enum` rules (imageedit ExportFormat/PipFit/PipMask/TextAlignment/EditorFontFamily/BrushStyle/ShapeKind; ops OperationOutcomeState) — all are serialized/deserialized by name (draft codec `enumValueOf`, `SaveDialog` `ExportFormat.valueOf`, `OperationHistoryStore.valueOf`). |
| `app/src/main/java/org/openfilemanager/app/ui/feature/browser/ArchiveBrowserController.kt` | **REV-H4**: new pure helper `companion.mayDeleteMovedEntries(captured, live)`; `pasteArchiveToDisk()` now re-validates session identity on Main **before** the disk deletion of moved entries (dirty/stale session ⇒ skip), in addition to the existing post-deletion check. |
| `reader/src/main/kotlin/org/openfilemanager/reader/LegacyDocScreen.kt` | **REV-M1**: doc text extracted on IO; Compose `text`/`error` state assigned on the caller (Main) context, not on IO. |
| `app/src/main/java/org/openfilemanager/app/ui/feature/texteditor/TextEditorPanels.kt` + `TextEditorScreen.kt` | **REV-M2**: `migrateLegacyTextEditorFont` adopts the legacy size on `AppDispatchers.main`; the screen's `LaunchedEffect` no longer wraps the whole migration in `withContext(io)`. |
| `core/src/main/kotlin/org/openfilemanager/core/OpJournal.kt` | **REV-M3**: (a) `flushPending()` clears `appendBuf`/`dirtyBytes` in `finally` — one IOException no longer poisons all later appends; (b) `finishOp()` uses `opStateOf()` (on-disk state) for the duplicate-F guard, fixing cold-cache idempotency after process restart. |
| `reader/src/main/kotlin/org/openfilemanager/reader/PdfReaderState.kt` | **REV-M4**: `showHit()` re-checks the search generation after awaiting the index (stale search no longer scrolls/moves the band); `indexJob` publishes `outline` only while `activeLoadGen == loadGeneration` (slow older load can't overwrite a newer load's outline). |
| `app/src/main/java/org/openfilemanager/app/ui/feature/library/MediaViewModel.kt` | **REV-M5**: `reloadLoadedPages()` drains `refreshQueued` like `loadMore()` does — a refresh requested during the reload is no longer stranded. |
| `app/src/main/java/org/openfilemanager/app/ops/FileOperationService.kt` | **REV-M7**: `PendingRequestStore.hold()` (mkdirs+move) moved off the service main thread into the service scope. |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/ui/EditorCanvas.kt` | **REV-M6**: layer handle/rotate hit targets are density-scaled (`48f * screenDensity`) instead of raw px. |
| `ops/src/main/kotlin/org/openfilemanager/ops/FileOpOrchestrator.kt` | **REV-M10**: `submit()` performs flag-reset + `inFlight.add` as one atomic `synchronized` step (no interleaving window). |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/engine/ImageRenderer.kt` | **REV-L2**: PiP shadow `saveLayer(null,null)` replaced with a layer bounded to the frame extents (no full-canvas offscreen buffer per frame). |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/RenderPipeline.kt` | **REV-L3-adjacent**: `onCleared()` captures `basePreview` before nulling the field and passes it to `recycleOwnedBitmaps` so the captured value cannot be lost between the null-assignment and the recycle decision. |
| `imageedit/src/main/kotlin/org/openfilemanager/imageedit/ImageEditorViewModel.kt` | **REV-L3**: `load()` rethrows `CancellationException` instead of converting it into a failed UI state. |
| `core/src/main/kotlin/org/openfilemanager/core/FileOpEngine.kt` | Test seam `copyGroupProbe()` (mirrors the existing `moveStep` seam pattern) so copyOne's journal-driven parent-guard failure paths are reachable from JVM tests. |
| `Tests/suites/core/.../CopyMissingParentTest.kt` | NEW: 4 tests (REV-H1). |
| `Tests/suites/app/.../AppRegressionTest.kt` | REV-H2 routing test replaced by reader-staging assertions. |
| `Tests/suites/app/.../ProguardEnumKeepTest.kt` | NEW: 2 source-level tests (REV-H3): every by-name enum has a keep rule; the 8 new rules exist. |
| `Tests/suites/app/.../ArchivePasteGuardTest.kt` | NEW: 5 tests (REV-H4 pure guard). |
| `README.md` | Incoming-files behavior line corrected (direct-URI kinds vs staged reader/archive kinds). |
| `Tests/manifest.json`, `Tests/README.md` | Suite counts updated for the 3 new suites (90 files). |

Recorded, deliberately NOT changed: **REV-L1** stroke-list O(n²) copies kept immutable (in-place buffer would race the render thread; deferred optimization), **REV-L4** `onReplaced(moved,moved)` is actually `(delete=true, rename=moved)` after `Files.move(REPLACE_EXISTING)` — no masked delete existed (comment added); **PdfEngine.trimMemory wiring needs a weak-ref holder (DEV-2)**.

## Image editor pass — 2026-12-22 (compile fix, risky spots, unit A)

| File | Change |
|---|---|
| `imageedit/.../LiveGestures.kt` | Added the missing `withChoke` import (EDIT-1). `withoutAutoCrop` now compares the stored crop exactly instead of guessing it from the drawn bounds (EDIT-3); `onCutPathFinish` records the crop it applies in `CutOp.Keep.autoCrop`. New `invertCut`, `setWandGlobal`, `setCutBackdrop`; wand taps pass the mode. |
| `imageedit/.../model/EditorModels.kt` | `CutOp.Keep.autoCrop`, `CutOp.Wand.global`, `CutOp.Invert`, `CutBackdrop` enum. |
| `imageedit/.../draft/EditorDraftCodec.kt` | `VERSION = 4`; writes `autoCrop`, wand `global`, and the `invert` op; decodes v1–v3 with defaults. |
| `imageedit/.../draft/EditorDraftStore.kt` | `DIR_NAME` constant so the draft directory is named in one place. |
| `imageedit/.../ImageEditorViewModel.kt` | Uses `EditorDraftStore.DIR_NAME`; slider commit toggles `RenderPipeline.fastCut` and re-renders on release; new `invertCut`/`setWandGlobal`/`setCutBackdrop` delegates. |
| `imageedit/.../RenderPipeline.kt` | `fastCut` (1024 px masks while a slider moves, 2048 px after) and cache invalidation when the mode changes. |
| `imageedit/.../engine/ShapeRenderer.kt` | Outline and shape drawn in one `saveLayerAlpha` so opacity composites once (EDIT-2). |
| `imageedit/.../engine/CutEngine.kt` | `workMax` parameter, `cleanMask` before the edge shift, tiled `decontaminateEdges` after a feathered cut, `invertAlpha`, global wand, `WORK_DRAG`. |
| `imageedit/.../LayerOperations.kt` | Overlay pruning skips every path referenced by the open editor or by a stored draft (EDIT-4). |
| `imageedit/.../EditorSessionTypes.kt` | `cutWandGlobal`, `cutBackdrop` UI state. |
| `imageedit/.../ui/CutToolPanel.kt` | Contiguous/Whole-image wand chips, invert button, backdrop chips. |
| `imageedit/.../ui/EditorCanvasDrawing.kt` | Cut backdrop replaces the checkerboard while the cut tool is active. |
| `imageedit/src/main/res/values{,-en}/image_editor_strings.xml` | 7 new cut strings in Arabic and English. |
| `core/.../imageedit/CutAlgorithms.kt` | `floodGlobal`, `cleanMask` (3x3 open+close), `decontaminate` (+`Neighbourhood`, `ringOffsets`). |
| `app/.../ui/shell/Navigation.kt` | Uses `EditorDraftStore.DIR_NAME`. |
| `Tests/suites/core/.../imageedit/CutAlgorithmsTest.kt` | NEW — 9 tests. |
| `Tests/suites/imageedit/.../draft/EditorDraftCodecTest.kt` | NEW — 3 tests. |

## 2026-12-22 (pass 2)
- CutPreview data class replaces `cutEditActive`/`cutEditPoints` in `EditorUiState`.
- Detekt state from that point is superseded by the final fix pass below.

## Final bug-fix, concurrency, security and hygiene pass (WU-A..WU-G, 2026-12-22)

### WU-A — archive move-out and editor-session guards
| File | Change |
|---|---|
| `app/.../ui/feature/browser/ArchiveBrowserController.kt` | H1: `mayDelete` re-checked on Main before the disk mutation and the flow `return@launch`es when false. M5: `planMoveOut()` + `MoveOutPlan` delete a `dir/` only when every file under it is proven DONE; a partial directory deletes only proven files (nested subtrees handled). M6: archive reload after save runs on IO. H4: `editArchive` refuses with `ui_err_readonly_archive` when no live model exists. A `Mutex` serializes edit/save/move-out archive writes. |
| `app/.../ui/feature/browser/BrowserViewModel.kt` | `canReplaceArchiveEntry()` exposes whether a live editable archive session owns the entry. |
| `app/.../ui/feature/texteditor/TextEditorScreen.kt` | Optional `readOnlyNotice` banner. |
| `app/.../ui/shell/OfmApp.kt` | Orphaned zip-entry editor routes open read-only with the notice instead of claiming a save. |
| `app/src/main/res/values{,-en}/ui_strings.xml` | `ui_archive_entry_readonly` string. |
| `Tests/.../browser/ArchivePasteGuardTest.kt` | +5 `planMoveOut` tests (proven file, full dir, partial dir, nested subtree, unknown dir). |

### WU-B — cut/tool and editor load correctness
| File | Change |
|---|---|
| `imageedit/.../model/EditorModels.kt` | `AUTO_MASK_COMBINE` (= SUBTRACT) and `replaceCutOps()` (REPLACE drops only earlier mask ops). |
| `imageedit/.../LiveGestures.kt` | H2: Wand and AutoBg always use `AUTO_MASK_COMBINE`. M8: `commitCut` uses `replaceCutOps` so REPLACE keeps strokes/Invert/Pixelate. |
| `imageedit/.../ui/EditorCanvas.kt` | M1: loupe only while the CUT tool is active (not pinch or ModeCutEdit); cleared by `finishActiveMode()`. |
| `imageedit/.../ui/EditorCanvasDrawing.kt` | Constant-size square loupe source rect clamped inside the image; drawn above the finger (below when near the top). |
| `imageedit/.../ImageEditorViewModel.kt` | M7: decode stays on IO; base preview, thumbnail, history baseline, state and draft restore publish on `mainImmediate`, with `loading=false` only after restore. |
| `Tests/.../CutCombineRulesTest.kt`, `EditorDraftCodecTest.kt` | +4 combine/replace tests; +v3 and v4 decode tests. |

### WU-C — documents provider
| File | Change |
|---|---|
| `app/.../platform/OfmDocumentsProvider.kt` | H3: `createParentAllowed()` (real non-symlink directory, inside roots, outside protected subtrees) enforced in `createDocument`. M2: `parseChildrenUriPath()` accepts only `document/<id>/children`; `query()` dispatches through it. |
| `Tests/.../platform/DocumentsProviderContractTest.kt` | NEW — create-parent, children-URI, MIME kinds, staging names. |

### WU-D — incoming routing and staging hygiene
| File | Change |
|---|---|
| `core/.../FileKind.kt` | `FileKinds.of(name, mimeType)` (extension first, MIME fallback). |
| `app/.../platform/IncomingFiles.kt` | Uses `FileKinds.of`; `stagedNameFor()`/`extensionForIncomingMime()` (strip control/BiDi, replace path chars, infer extension, 120 chars / 200 UTF-8 bytes); streaming cap only; budget enforcement under the pool lock + re-anchor; provenance entries dropped on eviction/purge; zero-length read retried as EOF probe; contained daemon `ScheduledThreadPoolExecutor` watchdog. |
| `app/.../ui/shell/Navigation.kt`, `OfmActivity.kt` | MIME-aware `openFile`/routing and multi-batch kinds. |
| `Tests/.../IncomingFilesBudgetBoundaryTest.kt`, `reader/ReaderRoutingTest.kt`, `platform/DocumentsProviderContractTest.kt` | Zero-read probe; extension-less MIME routing; staging-name bounds. |

### WU-E — media and playback
| File | Change |
|---|---|
| `app/.../media/MusicPlaybackLauncher.kt` | ClipData capped at 64 URIs; shared `reportStopped()` used by both `command()` overloads. |
| `app/.../media/MusicPlaybackService.kt` | Only custom non-START actions stop when the playlist is empty; non-custom intents reach media3; `ACTION_START` consumes its pending playlist on IO then applies on Main (`applyStartPlaylist`). |
| `app/.../media/MediaLibrary.kt` | `DOCUMENTS_SELECTION` keeps NULL `DATA` rows while excluding Android/data|obb. |
| `app/.../ui/feature/library/MediaScreen.kt`, `MediaViewModel.kt` | `selectedLocations()` (URI fallback) for details/share; audio and image grids keep URI-only rows. |
| `app/.../ui/shell/OfmApp.kt` | Media callbacks guard path usage via `FileLocations.fileOf`; external open uses `openLocationWithSystem`. |

### WU-F — operations, journal, editor, UI hygiene
| File | Change |
|---|---|
| `ops/.../FileOpOrchestrator.kt` | M17: queued state published before enqueue; deferred recovery reported as REJECTED. L17: abort outcome keeps `ok`. Timeout cancellation reports INTERRUPTED via `cancelledState`. |
| `ops/.../OpAdmissions.kt` | M13: per-op admission tickets with `ticketCeiling()`; `markAllOrphaned(ceiling)` tags only admissions up to the ceiling. |
| `ops/.../PendingRequestStore.kt`, `app/.../ops/FileOperationService.kt` | `hold()` documented and called off Main (best-effort). |
| `core/.../OpJournal.kt` | L12: FINISHED/FAILED/CANCELLED states are final; INTERRUPTED may be finalized once. |
| `core/.../FileOpEngine.kt` | `cancelledState` hook so a data-sync timeout journals INTERRUPTED. |
| `core/.../OpPathValidation.kt` | L13: dangling symlinks resolved with a hop cap. |
| `core/.../ArchiveExtractor.kt`, `ArchiveOpEngine.kt`, `app/.../archive/ArchiveCoordinator.kt` | L14: direct-placement REPLACE backups registered in `ReplaceBackupStore` for recovery. |
| `core/.../ZipRewriter.kt` | L15: `extractOne` refuses Unix symlink entries. |
| `core/.../pdf/PdfFile.kt` | L16: overflow- and bounds-safe stream length check. |
| `app/.../editor/TextEditorState.kt` | M11: `draftGeneration` invalidates in-flight autosave after save/clearDraft; volatile `original`/`hash`. |
| `app/.../editor/EditorStorage.kt`, `ui/feature/texteditor/TextEditorScreen.kt` | M12: `pruneEditorRecovery()` (7 days) called on recovery-file creation and editor open. L18: shared `readBounded()` for both storage backends. |
| `app/.../ui/components/TreeSize.kt` | M10: iterator-level `DirectoryIteratorException` caught per step with an injectable `openDirectory` seam. |
| `app/.../ui/feature/browser/BrowserScreen.kt` | M15: scroll index persisted from `snapshotFlow` only for loaded, non-empty lists. |
| `app/proguard-rules.pro` | M16: `ReaderFormat` keep rule. |
| `app/.../ui/components/FileViews.kt` | L2: locale-keyed date formatter. |
| `app/.../platform/AppLog.kt` | L3: shared formatter constants; drop count restored when the summary offer fails. |
| `app/.../platform/LastOpenedRegistry.kt` | L4: initial registry parse off Main. |
| `app/.../ui/shell/Hosts.kt` | L6: recovery dialog actions disabled while busy. |
| `app/.../ui/feature/home/HomeScreen.kt` | L7: Downloads hidden under limited media access; storage cards keyed and refreshed on resume. |
| `reader/.../PdfReaderState.kt` | L8: stale index load returns null after closing. |
| `reader/.../PptxReaderScreen.kt` | L9: closing search clears the query. |
| `imageedit/.../LayerOperations.kt` | L10: replaced bitmap recycled when the target layer vanished. |
| `imageedit/.../ui/ColorPickers.kt` | L11: custom colour sliders keyed on `selected`. |
| `app/.../ui/feature/recent/RecentScreen.kt` | L19: rows reload on resume. |
| `Tests/...` | L12 fixtures and terminal-state tests; M13 ticket test; M17 REJECTED expectation; M11 autosave race; M10 iterator failure test. |

### WU-G — hygiene and documentation
| File | Change |
|---|---|
| `imageedit/src/test/` | Removed (duplicate of `Tests/suites/imageedit`). |
| `Tests/manifest.json`, `Tests/README.md` | Suite counts updated at that point (app 46, core 33, imageedit 4, ops 13, reader 1, ui 1 = 98 files); final counts after the fix pass below: app 49, core 34 = 102 files. |
| `documents/HISTORY.md` | NEW — campaign chronology and superseded decisions. |
| `documents/{REPORT,ISSUES,ARCHITECTURE,VERIFICATION}.md` | Reconciled EDIT-B/C, REV-L1, D4/BLD-1, single detekt source, `ImageGeometryTest` = 8; addendum for this pass. |

## Final fix and verification pass (2026-12-22, after WU-A..WU-G)

| File | Change |
|---|---|
| `core/.../FileOpEngine.kt` | L17 follow-up: on cancellation/timeout, journal the item-derived `done/failed/skipped` counts instead of 0/0/0. The orchestrator's timeout recount was dropped by the L12 same-state guard, so the journal reported 0 done items. Found by the new timeout test. |
| `core/.../ArchiveOpEngine.kt`, `OpTransferExecutor.kt`, `ZipModel.kt`, `OpRecovery.kt`, `BatchRename.kt`, `ZipConflicts.kt`, `PdfTextDocument.kt`, `OpJournal.kt`, `imageedit/.../LiveGestures.kt` | Targeted `@Suppress` with justification, line wraps and small refactors to clear all detekt findings introduced by this pass or present as baseline drift; no behavior change. |
| `imageedit/.../ImageEditorViewModel.kt` | Split the `if (...) discardDraft(); ...` lambda into a block so detekt no longer reports an empty else block (M7 area). |
| `Tests/suites/core/.../WufHardeningTest.kt` | NEW — 5 tests: L13 dangling-symlink resolution/target guard/hop cap, L14 archive direct-placement backup registration, L15 symlink-entry refusal. |
| `Tests/suites/core/.../ParserRobustnessTest.kt` | +2 tests: L16 `Int.MAX_VALUE` and negative stream `/Length` fall back to endstream scanning. |
| `Tests/suites/ops/.../FileOpOrchestratorTest.kt` | +1 test: L17 timeout abort outcome and journal keep `ok=1`. |
| `Tests/suites/app/.../editor/EditorRecoveryTest.kt` | NEW — 4 tests: M12 recovery pruning and L18 `readBounded` exact-limit/over-limit. |
| `Tests/suites/app/.../platform/AppLogDropCountTest.kt` | NEW — 1 test: L3 drop count restored on failed summary offer and cleared when queued. |
| `Tests/suites/app/.../ui/feature/library/MediaDeletePlanTest.kt` | NEW — 2 tests: WU-E fallback skips URI-only rows and counts them. |
| `Tests/manifest.json`, `Tests/README.md` | Suite counts: app 49, core 34 (102 files total). |
| `documents/{VERIFICATION,PITFALLS,ISSUES,REPORT,CHANGES,HISTORY}.md` | Final results updated; superseded/contradictory detekt and count lines removed; baseline statement corrected (core has `core/config/detekt/baseline.xml`). |

## Targeted hardening pass (2026-12-23)

| File | Change |
|---|---|
| `app/.../ui/feature/browser/ArchiveBrowserController.kt` | NEW `OpOutcomeWaiter`: subscribe to `outcomes` before enqueue, journal fallback when an event is missed; fallback `ZipModel.load` passes `charsetUsed`; `saveArchive` re-checks `zipSessionIdentity()` on Main before `setZipLoad` and side effects. |
| `ops/.../FileOpOrchestrator.kt` | Publish outcomes before results; normal results set `isError = failed > 0`; timeout/TargetInsideSource/Exception paths set `isError = true`; bodyless outcome/result ordering fixed for rejection and archive results; `OpExecutionHooks.onEntryEnqueued(opId)` added for recovery. |
| `ops/.../OpResultInbox.kt` | Keep an outcome published before its result and attach it when the matching result arrives (bounded by `maxEntries`). |
| `ops/.../OpAdmissions.kt`, `ops/.../OpsCenter.kt` | NEW `markOrphaned(opIds)` tags only consumed admissions; `markAdmissionsOrphaned(opIds)` replaces the blanket tag; KDoc warns against the default ceiling race. |
| `app/.../ops/FileOperationService.kt` | Tracks consumed op ids per instance (start intents and recovered entries) and passes only those to `markAdmissionsOrphaned`; `wakeLock` is `@Volatile`. |
| `core/.../OpTransferExecutor.kt` | Folder-on-folder decisions apply to every policy when the root is pending; tree move merges only for `MERGE` or an already-started merge and safely replaces on `REPLACE`; cancellation keeps or restores a set-aside backup; unused `rootDst` parameter removed. |
| `core/.../ZipRewriter.kt` | `extractOne` opens the archive through a counting `SeekableByteChannel`; ratio guard basis is the smaller of declared and actually read compressed bytes (`extractEntry` helper). |
| `core/.../ArchiveExtractor.kt` | Direct-placement REPLACE requires `replaceOpId`, registers backups with `prepare`/`markBackedUp`, removes the record after successful rollback restore; explicit `dirsPlaced` in `ExtractFacts`; direct placement tracks placed directories (skipped dirs are not placed). |
| `core/.../SplitZip.kt`, `core/.../ArchiveOpEngine.kt` | `SplitZip.extract` forwards `replaceBackups`/`replaceOpId`; free-space check uses `usableSpaceOfNearestExisting` (nearest existing ancestor). |
| `imageedit/.../CropTransformOps.kt` | `applyFreeRotation` updates `cropSession.frame` to the straighten crop (or full frame on zero rotation when no user crop); recognizes an auto-straighten crop for reset. |
| `imageedit/.../LiveGestures.kt`, `EditorSessionTypes.kt`, `ImageEditorViewModel.kt` | NEW `shouldSmoothCutShape` (smooth `FREE` only); `onCutPolygonTap` radius is density-aware; `applyCutEdit` uses the preview's combine; removed unused `CutPreview.fromPolygon`; LiveGestures takes a density provider wired from resources. |
| `imageedit/.../ui/EditorCanvas.kt` | Layer handle touch radius reduced to 24dp equivalent; cut-edit point hit radius uses density and zoom (`effScale`). |
| `imageedit/.../engine/ImageRenderer.kt` | Shadow and border alpha multiply by `layer.opacity`. |
| `imageedit/.../engine/ShapeRenderer.kt` | Layered arrow bounds include the full arrow-head length `max(sw*3.5, hypot*0.12) + outlineWidth + 2`. |
| `app/.../platform/IncomingFiles.kt` | `stagedNameFor` bounds suffix first and truncates on code-point boundaries within 120 chars/200 UTF-8 bytes, strips trailing dot/space, replaces unpaired surrogates; `reconcileCache` forgets provenance after successful eviction; `copyOneToStaging` metadata queries run through a 3 s daemon-thread timeout. |
| `core/.../pdf/PdfFile.kt` | Long arithmetic and range checks in `objectFromStream`, `readXrefTable` and `readXrefStream`; negative/huge xref counts rejected; iteration capped by `budget.maxXrefEntries`. |
| `app/.../media/MusicPlaybackService.kt` | `startGeneration` increments on every `ACTION_START`; token consumption re-checks it before applying the playlist; `openCurrent` re-checks playlist entry/index after off-Main item building. |
| `app/.../editor/EditorFontManager.kt` | Atomic `Files.move` with `REPLACE_EXISTING`+`ATOMIC_MOVE` (fallback only on `AtomicMoveNotSupportedException`); cache evicted only after success. |
| `app/.../platform/OfmDocumentsProvider.kt` | `parseChildrenUriPath` accepts both `document/<id>/children` and `tree/<treeId>/document/<id>/children`. |
| `app/.../ui/feature/browser/BrowserScreenParts.kt`, `BrowserScreen.kt` | `NameDialog` takes `strictFat` (`true` for `Location.Dir`, `false` for archives). |
| `app/.../ui/shell/OfmApp.kt` | Coil invalidation snapshots `cache.keys.toList()` before removing entries. |
| `app/.../ui/feature/browser/BrowserViewModel.kt` | Failure snackbar only when the current location matches the failed snapshot; root initializer uses the canonical constant instead of a synchronous `Environment` call (still refreshed off-main in init). |
| `reader/.../PdfReaderState.kt` | `close()` cancels `zoomJob` and `scrollAnchorJob`. |
| `core/.../OpJournal.kt` | `overlaps` returns false for an empty path (interface and `FileOpJournal`); `opStateOf` uses header-only `scanRecord`. |
| `core/.../ZipCreator.kt` | `AtomicIO.fsyncDirectory(destination.parent)` after moving the finished archive into place. |
| `app/.../media/PlaylistLoader.kt` | `.lrc` bytes decoded through `TextFile.decode` (UTF-8/UTF-16/windows-1256 fallback). |
| `Tests/suites/app/.../browser/ArchiveOutcomeRaceTest.kt` | NEW — 2 tests for pre-subscribed quick outcome and journal fallback. |
| `Tests/suites/core/.../pdf/PdfOverflowTest.kt` | NEW — 4 tests for negative/huge xref counts, near-`Int.MAX` object numbers and overflowing object-stream `First + offset`. |
| `Tests/suites/imageedit/.../CutSmoothingSessionTest.kt` | NEW — 4 tests for `shouldSmoothCutShape` and straighten crop survival/reset through `applyCropSession`. |
| `Tests/suites/ops/.../FileOpOrchestratorTest.kt`, `ResultDeliveryBoardTest.kt` | +2 tests for `isError` on failed results/outcome-before-result ordering and early-outcome attachment. |
| `Tests/suites/core/.../FolderConflictTest.kt` | +1 test for direct `SKIP`/`KEEP_BOTH`/`REPLACE` folder policies (copy and move) not merging silently. |
| `Tests/suites/core/.../ExtractDispositionTest.kt`, `SplitZipExtractTest.kt` | +1 and +2 tests for skipped-directory direct classification and split extraction into a not-yet-existing destination. |
| `Tests/suites/app/.../DocumentsProviderContractTest.kt` | Extended tree children-URI parser test; +1 test for huge suffix/UTF-16 surrogate-safe staged names. |
| `Tests/suites/core/.../ResumeRecoverabilityTest.kt`, `TerminalStateGuardTest.kt` | Merge-enumeration fixtures updated from `REPLACE` to `MERGE`, matching the corrected folder-on-folder replace behavior. |
| `Tests/manifest.json`, `Tests/README.md` | Suite counts: app 50, core 35, imageedit 5, ops 13, reader 1, ui 1 = 105 files. |
| `documents/{CHANGES,ISSUES,VERIFICATION,REPORT}.md` | Recorded all fixes, per-item status, environment unification, historical labels and final 2026-12-23 results. |
