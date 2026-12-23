# OpenFileManager 0.8.8 tests

External test package for the OpenFileManager 0.8.8 source archive
(`openfile.zip`). AGENT.md §12 keeps tests out of the source tree, so they are
delivered separately and version-bound to the sources.

## Contents

| Path | What |
|---|---|
| `suites/<module>/src/test/` | JVM unit tests for `app`, `core`, `imageedit`, `ops`, `reader`, `ui` (105 files; includes the regression suites CopyMissingParentTest, ProguardEnumKeepTest, ArchivePasteGuardTest, ArchiveOutcomeRaceTest, DocumentsProviderContractTest, PdfOverflowTest, CutSmoothingSessionTest, WufHardeningTest, EditorRecoveryTest, AppLogDropCountTest, MediaDeletePlanTest) |
| `manifest.json` | Source version and SHA-256 of the build files the tests target |
| `verify_manifest.py` | Refuses to run when the source tree does not match |
| `run-tests.sh` | Stages the suites into the tree, runs Gradle, restores the tree |

## Requirements

- JDK 17+ (JDK 21 verified).
- The source tree, unzipped from `openfile.zip`.
- `--all` additionally needs an Android SDK (for the `app`, `reader`,
  `imageedit` and `ui` module unit tests).

## Usage

    unzip OpenFileManager-0.8.8-tests.zip
    cd OpenFileManager-0.8.8-tests
    chmod +x run-tests.sh
    ./run-tests.sh /path/to/source

This runs `:core:test :ops:test`, the modules that are JVM-verifiable without
an Android SDK. With `--all` it also runs the Android-module unit test tasks.

The runner restores the source tree afterwards: pre-existing `src/test`
directories are moved back, and staged ones are removed.

## Version binding

`run-tests.sh` aborts with a non-zero exit code if any build file in the source
tree differs from the hashes recorded in `manifest.json`. Update the package
whenever the sources or build files change.
