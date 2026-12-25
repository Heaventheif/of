# Handoff — OpenFileManager Editorial Dark Redesign (v0.8.8-debugged)

Date: 2026-12-23. Branch: `freebuff/3b47234f2218004728e812aa`.

## 1. State: redesign complete at source level

- `:ui`, `:reader`, `:imageedit`, `:app`, `:core`, `:ops` all compile. `:app`'s 256 errors
  in 12 files are fixed.
- Material 3 removed from `app`, `ui`, `reader`, `imageedit` build files and from
  `gradle/libs.versions.toml`; `grep -rn "androidx.compose.material3" --include=*.kt .`
  returns 0.
- The four UI modules now declare `compose-ui`, `compose-foundation` and
  `compose-animation`; M3 used to supply them transitively (this caused 677 `:ui` errors
  when M3 was removed).
- Phase 0 polish done: one divider per row in the browser, folder tokens `#C5F36A`/
  `#172100`, monospace meta text only for LTR parts, Editorial Dark tokens in
  `reader/src/main/assets/docx/reader.css`, `styles.xml` keeps the Material Components XML
  theme (not Compose M3).
- `Tests/manifest.json` hashes refreshed; the verifier passes.
- `bash Tests/run-tests.sh . --all`: 703 tests, 0 failures, 0 errors.
- `./gradlew detekt`: green in all six modules. `app`, `reader`, `ui` pass through new
  baselines (DTK-2); `core` needed 2 code fixes plus 1 justified suppress; `imageedit` had
  14 long lines wrapped in code.

## 2. What is NOT done

- No visual check. There is no device or emulator, and installing the app needs user
  authorization. Every redesigned screen is unrendered (ISSUES.md UI-1).
- L4 device behaviour and L5 release/R8/lint/packaging are not verified.
- DTK-3: the baselined long composables and magic numbers in `app`/`reader`/`ui` are still
  there; splitting them is a separate task.

## 3. How to build (environment)

`/tmp/tools` does not survive a checkpoint restore. Reinstall JDK 17 to `/tmp/tools/jdk17`
and the SDK (platform 36, build-tools 36.0.0 and 35.0.0, platform-tools) to `/tmp/tools/sdk`.

```
export JAVA_HOME=/tmp/tools/jdk17 ANDROID_HOME=/tmp/tools/sdk
./gradlew :app:compileDebugKotlin --no-daemon --console=plain --max-workers=1 \
  -Dkotlin.compiler.execution.strategy=in-process \
  -Dorg.gradle.jvmargs="-Xmx2600m -XX:MaxMetaspaceSize=512m"
```

Use `-Dkotlin.compiler.execution.strategy=in-process`: on the 4 GB machine the Gradle +
Kotlin daemon pair was OOM-killed. Run one heavy task at a time.

## 4. Where the truth lives

`documents/REPORT.md` (dashboard) · `VERIFICATION.md` (commands and results) ·
`ISSUES.md` (UI-1, DTK-2/3, DEV-1, RISK-1) · `CHANGES.md` (file by file) ·
`HISTORY.md` (chronology) · `PITFALLS.md` (guards, including the Compose dependency and
OFM-widget traps) · `ARCHITECTURE.md` (D8/D9).

## 5. Next steps, in order

1. Visual check on a device or emulator with the user's authorization (UI-1).
2. Device verification of URI/provider, playback and save flows (DEV-1).
3. Optional DTK-3 cleanup of the baselined composables, one screen per change unit.
