# PITFALLS.md

## Compose state and gestures

- **Never call a screen's `content()` from two branches.** A drawer or scaffold that does
  `if (open) Box(...) { content() } else content()` rebuilds the screen on every open or
  close and loses LazyList scroll state. Use one call site with a conditional modifier:
  `Box(if (open) Modifier.clearAndSetSemantics {} else Modifier) { content() }`.
- **Do not measure a long press with `SystemClock.uptimeMillis()`.** A slow tap, a
  keyboard Enter or a TalkBack activation can pass the threshold and be read as a hold.
  Use `combinedClickable` with a no-op `onLongClick` and toggle in `onClick`; the press
  state still comes from the shared `interactionSource`.
- **Insets belong to the node that owns the surface.** A bottom sheet that pads its own
  `Column` with `statusBarsPadding()` moves only the body; the padding must sit on the
  full-screen scrim `Box` so the whole sheet host is inset.

## Reports and tooling

- **Changing a composable signature changes its detekt baseline IDs.** The IDs embed the
  full parameter list, so refresh the existing entries; never add a new entry to hide a
  new finding.
- **Scope the archive exclusions to every module.** `*/build/*` does not cover
  `build-logic/.gradle` or `build-logic/.kotlin`; exclude `*/.gradle/*` and
  `*/.kotlin/*` too and confirm with `unzip -l`.

## Locations are not paths

- A location may be a plain path or a `content://`/`file://` URI. Never pass it to
  `java.io.File` without checking `FileLocations.fileOf` first.
  Guard: use `FileLocations`/`FileSource`; keep `File`-only UI (delete, edit-in-place,
  thumbnails, archive browser) behind a provable local path.

## URI permissions

- `takePersistableUriPermission` throws unless the intent actually offered
  `FLAG_GRANT_PERSISTABLE_URI_PERMISSION`. Temporary share grants must stay temporary.
  Guard: `IncomingFiles.retainPersistableGrant` checks the flags first.
- A forwarded URI needs its grant forwarded too. When handing a playlist to the
  playback service, put every content URI in `ClipData` (bounded), not just the first.

## Stream semantics

- `FileOutputStream`/`openOutputStream` replaces content; they do not append.
  Guard: tests must assert replacement semantics unless append mode is explicit.

## Writes to provider URIs

- A provider write is not atomic and truncates on open. Back up the verified original
  first, restore it on failure, and keep the backup if restoration fails.
  Guard: `LocationEditorStorage.writeBytes`; never write without the hash check.

## Dialog and sheet dismissal

- An outside tap is not a default answer. `OfmDialog` used to call `onDismiss` from the
  scrim even when `dismissOnClickOutside = false`, so the file-conflict dialog answered
  itself as SKIP.
  Guard: the scrim only dismisses when the caller asked for it; never put a decision in
  `onDismiss` of a dialog that can be tapped around.
- Dialog bodies must be bounded. `weight(1f, fill = false)` on the text area keeps title
  and buttons visible; a global `verticalScroll` breaks callers that already scroll.
  Guard: scroll in the caller that needs it, never in `OfmDialog` itself.

## RTL offsets and drag signs

- `Modifier.offset` already mirrors with the layout direction. A drawer anchored to
  `CenterEnd` in RTL plus a mirrored offset moves off the wrong edge.
  Guard: anchor to `Alignment.CenterStart` in both directions and hide with
  `-(1f - fraction) * widthPx`; a left/right drag delta is `(if (rtl) -dx else dx)`.

## Compose dependency graph

- Material 3 used to supply `androidx.compose.foundation`, `.ui` and `.animation`
  transitively. Removing it from a module that only declared icons plus the BOM makes every
  `Box`, `Column` and `animateFloat` unresolved.
  Guard: after any dependency removal, compile the affected module and check for
  `Unresolved reference 'foundation'/'animation'`; declare the Compose artifacts each
  module really uses.
- OFM widgets are not M3 widgets with new names. `OfmDialog` takes `DialogAction`s (not
  `confirmButton` composables), `OfmPullToRefresh` takes `isRefreshing`/`onRefresh`,
  `OfmLinearProgress` takes a `Float?` (not a lambda), `OfmIconButton` has no
  `containerColor` (use `variant`), and `FileRow` already draws its own divider.
  Guard: read `ui/src/main/kotlin/org/openfilemanager/ui/` before calling a widget.

## Detekt baseline signatures

- A baseline ID text includes the annotations written on the declaration. Adding
  `@OptIn`/`@Suppress` to a function makes its old ID stop matching, so the finding
  reappears as new even though the code did not change.
  Guard: put the annotation at file level (`@file:OptIn(...)`) when the function is
  already baselined, and refresh an existing ID text only when the signature really
  changed.

## Android permission prompts

- A single "Don't allow" for POST_NOTIFICATIONS is not permanent: Android asks again on
  the next launch until the user chooses not to be asked. Do not treat a repeated
  prompt as a bug in the request code.
  Guard: request once per start, ignore the result, and keep the feature working when
  the permission is denied.

## Canonical paths in tests

- `File.getCanonicalPath` usually returns a path even when the entry does not exist, and
  a symlink loop does not reliably throw on every filesystem. A test that expects an
  exception to prove fail-closed behaviour is fragile.
  Guard: inject the canonicalization step (a mapper lambda) and test the null/failed
  branch directly.

## Verification

- `aapt2` shipped with AGP is a desktop x86_64 binary and cannot run on an Android
  host. Guard: on Termux pass `-Pandroid.aapt2FromMavenOverride` with Termux's `aapt2`.
- The exported `JAVA_HOME` may point at a missing JDK; Guard: set it explicitly to an
  installed JDK before running Gradle.
- In the 4 GB / 2-core sandbox the default Gradle + Kotlin daemon pair can be OOM-killed.
  Guard: one Gradle command at a time, `--no-daemon`, and add
  `-Dorg.gradle.workers.max=1 -Dkotlin.compiler.execution.strategy=in-process` to
  compile/test/detekt commands.
- A baseline entry whose source line no longer exists leaves a stale entry behind after a
  refactor; the next run reports it. Guard: when a signature or long line changes, remove
  the matching baseline ID instead of keeping it.
- Detekt baseline: the root `build.gradle.kts` wires `<module>/config/detekt/baseline.xml`.
  `core`, `app`, `reader` and `ui` have one; `ops` and `imageedit` have none. A signature
  change can make a baselined finding reappear as baseline drift. Guard: run
  `./gradlew detekt` (all six modules), fix new findings in code, and add to a baseline
  only pre-existing debt that is recorded in `ISSUES.md` (DTK-2).
- A detekt task can be `UP-TO-DATE` and hide findings after a build-file change. Guard: a
  `detekt` PASS only counts when the module's task actually ran (`> Task :x:detekt`, not
  `UP-TO-DATE`). See `VERIFICATION.md`.
- `Tests/run-tests.sh` stages suites into `*/src/test` and keeps `Tests/.backup`. Killing
  the run leaves the trees staged and the lock behind. Guard: just rerun the same script -
  it reclaims a stale lock and restores the backup before the manifest check; never delete
  `Tests/.backup` by hand.
- Compose state and history baselines are Main-confined: an IO coroutine must not write
  them directly. Guard: `withContext(AppDispatchers.mainImmediate)` (see
  `ImageEditorViewModel.load`).
- A directory move-out proof must use the archive's full file list, not just the selected
  names: a nested `dir/` is deleted only when every file under it is proven DONE.
