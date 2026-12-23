# PITFALLS.md — recurring mistakes and their guards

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

## Verification

- `aapt2` shipped with AGP is a desktop x86_64 binary and cannot run on an Android
  host. Guard: on Termux pass `-Pandroid.aapt2FromMavenOverride` with Termux's `aapt2`.
- The exported `JAVA_HOME` may point at a missing JDK; Guard: set it explicitly to an
  installed JDK before running Gradle.
- In the 4 GB / 2-core sandbox the default Gradle + Kotlin daemon pair can be OOM-killed.
  Guard: one Gradle command at a time, `--no-daemon`, and add
  `-Dorg.gradle.workers.max=1 -Dkotlin.compiler.execution.strategy=in-process` to
  compile/test/detekt commands.
- Detekt baseline: the root `build.gradle.kts` wires `<module>/config/detekt/baseline.xml`.
  Only `core` has one (`core/config/detekt/baseline.xml`); `imageedit` and `ops` have none.
  A signature change can make a baselined finding reappear as baseline drift. Guard: run
  `:core:detekt :ops:detekt :imageedit:detekt` and keep all three green; fix or justify
  each new finding instead of editing the baseline. See the final detekt row in
  `VERIFICATION.md`.
- Compose state and history baselines are Main-confined: an IO coroutine must not write
  them directly. Guard: `withContext(AppDispatchers.mainImmediate)` (see
  `ImageEditorViewModel.load`).
- A directory move-out proof must use the archive's full file list, not just the selected
  names: a nested `dir/` is deleted only when every file under it is proven DONE.
