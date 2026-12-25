# ARCHITECTURE.md — snapshot, standing requirements, decisions

## Modules

`app` (UI shell, services, platform/SAF, archive coord) · `core` (pure-JVM engine: ops,
archive, journal, atomic I/O, readers' parsers) · `ops` (orchestration, queue, recovery,
pending-request store) · `ui` (shared Compose components) · `reader` (PDF/DOCX/PPTX readers) ·
`imageedit` (editor engine) · `build-logic` (convention plugins). Tests live ONLY in the
external `Tests/` package (hash-bound to build files via manifest.json).

## Binding decisions (this campaign)

- D1 (WU-1): Custom playback commands are authenticated with a per-process capability
  token; started services expose no caller identity, so this is the only in-band trust
  boundary short of a service-level permission (which would break Android Auto binding).
  The exported flag stays (media3 controller discovery + media-button resumption).
- D2 (WU-2): The 2 GiB staging cache budget is enforced by a process-wide pool
  (reserve/refund) re-anchored from disk at each batch start; eviction never touches
  registered live batches.
- D3 (WU-3): Bitmap memory problems are fixed without reducing capability: sampling only
  for cache-invisible intermediates, memory-bounded undo history, scratch reuse for
  identical-size renders. The documented "never recycle a drawable bitmap" policy stays.
- D4 (WU-4) — **superseded by ISSUES.md BLD-1 (WONT FIX)**: the toolchain stays at
  AGP 8.10.1 + Gradle 8.11.1 + KGP 2.0.21. AGP 8.9.1+ officially supports API 36, and
  `android.suppressUnsupportedCompileSdk=36` only silences the "tested up to 35"
  recommendation; the upgrade cascade (Gradle 8.13, Kotlin, Compose) is not justified.
- D5 (URI-first campaign): A "location" is a plain path unless it starts with
  `content://` or `file://`. `core.FileSource` is the Android-free byte/metadata
  contract, `app.platform.UriFileSource` implements it over ContentResolver and
  `app.platform.FileLocations` centralizes identity, cheap name lookup and route
  existence checks. Consumers migrate one at a time; a path is materialized only when
  a consumer provably needs random access or a `File`.
- D6: Incoming single files of kinds the in-app viewer/player/editor can consume stay
  URI-backed (no staging copy, no cache-size prompt). Persistable URI grants are taken
  only when the intent carried `FLAG_GRANT_PERSISTABLE_URI_PERMISSION`. Archives and
  multi-file batches still stage because the archive engine and browser operate on
  `Path`/`ZipFile` random access.
- D7: Content-URI writes are not atomic. The editor backs up the verified original
  bytes before truncating, restores them when the provider write fails, and keeps the
  backup under `filesDir/editor-recovery` if restoration also fails. Draft keys stay
  the location string (DraftStore hashes them).

- D8 (Editorial Dark redesign): `:ui` owns a Material-free Compose design system
  (`OfmTheme`, `OfmText`, `OfmButton`, `OfmDialog`, `OfmScaffold`, `OfmTopBar`,
  `OfmPullToRefresh`, …). No module depends on `androidx.compose.material3`; each UI module
  declares `compose-ui`, `compose-foundation` and `compose-animation` itself instead of
  relying on transitive artifacts. `com.android.material` stays: it only provides the XML
  activity theme in `styles.xml`. Screens call OFM widgets, never M3 widgets.
- D10 (2026-12-24, user decision): the palette is Calm Blue, replacing the Editorial Dark
  colours of D8. The Material-free design system itself is unchanged.
- D9: `:app`, `:reader` and `:ui` carry detekt baselines for style debt that predates the
  redesign (DTK-2). New findings are fixed in code; a baseline entry is added only for
  recorded pre-existing debt.

## Standing requirements

- Preserve the full feature set (Android Auto/media-button/SAF/readers/archives/editor).
- Tests only in the external package; update `Tests/manifest.json` hashes when build files
  change (AGENT.md test-separation policy).
- No APK/AAB release artifacts are signed, published or distributed here; release compile
  runs unsigned exactly as the project's own CI does (`-PofmAllowUnsignedRelease=true`).
