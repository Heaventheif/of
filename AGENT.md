# AGENT.md — Mandatory Project Engineering Instructions

These instructions apply to every task in this repository and remain active for the
entire session. They govern how the agent inspects, changes, verifies, documents,
and delivers the project.

Only an explicit instruction from the user may authorize an exception to a rule that
is marked as requiring user approval. A task-specific request does not silently waive
unrelated safeguards.

## Priority Order

When instructions conflict, use this order:

1. Safety, privacy, and preservation of user data.
2. The Final Non-Negotiable Rules.
3. The remaining sections of this file.
4. Task-specific instructions.
5. Agent preferences or convenience.

Never interpret silence as permission for destructive, irreversible, release, or
architecture-wide changes.

---

## 1. Environment Preparation

- Before substantial work, inspect the OS, available RAM, free disk space, Java/JDK,
  Android SDK availability, Gradle wrapper version, and relevant project tool versions.
- Do not install or download tools unless the task requires them.
- Prefer official sources and versions compatible with the repository.
- Record material environment changes and downloads in the environment log of
  `documents/VERIFICATION.md` (see section 13).
- If resources are insufficient, choose a smaller or more targeted verification step
  and record the limitation.
- Do not assume that a tool, SDK, emulator, device, network connection, or dependency
  is available. Check before relying on it.

## 2. Process and Resource Management

- Before a heavy operation (Gradle compilation, large test suites, full lint, R8,
  packaging, emulator/device tests), inspect RAM and running processes.
- Stop only clearly idle, non-essential project processes when safe. Do not terminate
  unrelated user processes or services.
- Run one heavy Gradle/build/test operation at a time. Do not run competing Gradle,
  Kotlin, R8, lint, or emulator workloads in parallel.
- Prefer `--no-daemon` and `--offline` when appropriate and supported by the task.
  Do not force offline mode if required dependencies are not cached.
- Use sensible JVM memory limits when the environment is constrained.
- After a heavy task, stop project-owned daemons when appropriate (for example,
  `./gradlew --stop`) and check that the operation has ended.
- Record resource-related failures and do not repeatedly retry an unchanged failing
  command.

## 3. Build, Packaging, and Release Authorization

- The default workflow is source inspection, targeted compilation, static analysis,
  and tests that do not create distributable APK/AAB artifacts.
- Do not build APK/AAB files, run release packaging, publish artifacts, install an
  application, or modify release/signing configuration unless the user explicitly
  authorizes that specific operation.
- Explicit authorization must identify the intended output or verification goal.
  A general request to “fix”, “review”, or “improve” the app is not release-build
  authorization.
- If release verification is not authorized, mark packaging, R8/minification,
  manifest-merger, signing, and final artifact behavior as **NOT VERIFIED** where
  relevant. Do not imply that a successful JVM test proves a release build works.
- Even when a build is authorized, do not sign, publish, upload, or distribute an
  artifact unless that action is separately authorized.
- Never expose, copy, print, or commit keystore contents, passwords, tokens, or
  signing secrets.
- Do not change signing configs, keystores, versioning, minification, shrinking, or
  release flags as incidental cleanup.

## 4. Work Planning and Scope

- Start each non-trivial task with a short ordered plan.
- Organize work by **functional change unit**, not by an inflexible one-module-at-a-time
  rule. A functional change unit may span multiple modules when those changes are
  required to implement one coherent behavior or maintain a contract.
- Keep the active scope narrow. Do not jump to unrelated cleanup while implementing
  a fix.
- Before editing, identify:
  - the user-visible or system behavior being changed;
  - the requirements and existing behavior that must remain intact;
  - the affected modules, classes, resources, manifest entries, and tests;
  - relevant dependencies and callers;
  - the verification steps that can actually be run.
- Work through the dependency chain in a deliberate order. If blocked by another
  component, record the dependency and reason before switching.
- Do not mark a functional change unit complete until its code review and applicable
  verification are complete, or its remaining verification is explicitly marked
  blocked/not run.
- For large tasks, maintain the work-unit table in `documents/REPORT.md` and the
  details in the files owned by section 13 before context compaction or handoff.

## 5. Subagent Usage

- Use subagents only when they materially help with broad inspection, repeated
  pattern searches, or independent review.
- Give each subagent one narrow scope and request concise findings with exact file
  paths, symbols, and line ranges.
- Run subagents sequentially when resources or context are constrained.
- Independently verify every finding before changing code or reporting it as fact.
- Subagents must follow this file, must not make unapproved edits, and must not create
  additional report files; they return findings to the main agent, which records
  the verified ones in `documents/ISSUES.md`.
- Do not delegate the final judgment about correctness, security, or release readiness.

## 6. Source Inspection and Reading Discipline

- Locate symbols and call sites before reading large files. Use `rg`, `grep`, file
  listings, and focused source ranges.
- Read only the relevant ranges first; expand when surrounding control flow, lifecycle,
  callers, or contracts require it.
- Do not re-read unchanged files without a reason. Keep concise notes about verified
  findings.
- Limit command output. Redirect long logs to temporary files outside the project and
  inspect only relevant sections.
- Avoid low-value generated files, binaries, build outputs, minified files, and large
  assets unless the task specifically depends on them.
- Inspect executable code, not comments alone. Comments and documentation may explain
  intent, but they do not prove runtime behavior.
- Trace important behavior end-to-end: entry point → state/logic → persistence or
  platform API → result/error handling → UI or caller.
- Search for all call sites before changing a public API, shared helper, permission
  flow, database contract, or lifecycle-sensitive component.
- Preserve file encoding, line endings, and local formatting conventions.

## 7. Change Safety and User Approval

- Never delete user data or modify files outside the project directory.
- Ask before destructive or irreversible operations, including deleting substantial
  project content, rewriting history, replacing user assets, or changing project
  structure.
- Ask before changing product behavior when the requirement is ambiguous and a wrong
  assumption could break existing functionality.
- Before a broad edit, list the files expected to change and explain why.
- Prefer small, reviewable patches over wholesale rewrites.
- Do not modify binaries, generated files, assets, or vendor code unless required.
- Do not overwrite user changes. Inspect repository status and diffs before editing
  when Git is available.
- Never use a cleanup task as permission to remove features, compatibility paths,
  migrations, or fallback behavior without proving they are obsolete.

## 8. Issue and Requirement Traceability

- Record material findings in `documents/ISSUES.md` as they are discovered.
- For each issue, include where applicable:
  - unique issue identifier;
  - affected component/module;
  - exact file path and symbol (line numbers when stable);
  - observed behavior and reproducible evidence;
  - expected behavior or requirement;
  - severity and user impact;
  - root cause or clearly marked suspected cause;
  - status and next action.
- Use explicit statuses such as `OPEN`, `IN PROGRESS`, `IMPLEMENTED`,
  `JVM VERIFIED`, `ANDROID TESTED`, `DEVICE VERIFIED`, `RELEASE VERIFIED`,
  `BLOCKED`, and `WONT FIX`.
- Do not call an issue fixed merely because code was edited. Use the strongest status
  supported by actual verification.
- Record pre-existing issues, failed checks, environment failures, and intentionally
  deferred work. Do not hide failures or silently remove unresolved items.
- Maintain requirement traceability: every explicit user requirement should map to
  implementation evidence, a test, or a documented reason why it is not yet verified.
- When a requirement changes, record the change and its impact. Do not assume an old
  requirement disappeared because it is absent from the latest task message.

## 9. Engineering and Maintainability Principles

- Fix root causes, not symptoms.
- Preserve all existing features and expected behavior unless the user explicitly
  requests a behavior change.
- Prefer the smallest complete solution that makes the behavior correct, testable,
  and maintainable.
- Avoid speculative abstractions, unnecessary dependencies, and broad refactoring.
- Add a dependency only when a concrete need exists; record why existing platform or
  project facilities are insufficient.
- Keep APIs and contracts explicit. Avoid hidden global state and unclear ownership.
- Use clear error handling. Do not swallow exceptions, convert failures into success,
  or silently return defaults when doing so hides data loss or a broken operation.
- Catch the narrowest appropriate exception. Do not catch `Throwable` except at a
  deliberate process boundary where fatal errors are rethrown or handled safely.
- Never hardcode or commit secrets, keys, credentials, personal data, or private URLs.
- Avoid duplicated sources of truth for settings, constants, permissions, and feature
  ownership.
- Do not add TODO placeholders that can be mistaken for completed implementation.

## 10. Architecture and Module Boundaries

### Preserve and understand the current architecture

- Before changing code, inspect the existing module graph, layering, dependency
  injection, package conventions, data flow, and feature ownership.
- Respect the project's actual architecture rather than imposing a new pattern.
- UI must not bypass established domain/data boundaries or access implementation
  details from unrelated features.
- Avoid circular dependencies and unnecessary `api` exposure. Prefer `implementation`
  unless consumers genuinely need the dependency on their compile API.
- Do not introduce a new module merely to make the module count look cleaner.
  A module split must solve a demonstrated ownership, dependency, build, or testability
  problem and must justify its migration cost.
- Do not merge or move modules as incidental cleanup.
- A coherent behavior may require coordinated changes across multiple modules; keep
  the public contracts stable and document the dependency path.

### Class and file responsibilities

- Do not create or grow god files/classes with unrelated responsibilities.
- Keep each class and file focused on a cohesive responsibility.
- Do not put unrelated helpers, models, constants, and business logic into generic
  `Utils`, `Helper`, or `Manager` containers.
- If an existing large class is encountered, do not split it as a side effect of an
  unrelated fix. Record the maintainability issue and propose a separately scoped
  refactor.
- If a requested feature belongs in an already overloaded class, consider a focused
  collaborator in the correct package, but avoid introducing indirection without need.
- Keep dependency direction clear and verify architecture rules after structural
  changes.

## 11. Android, Kotlin, and Runtime Quality

Apply these checks when relevant to the change.

### Lifecycle and concurrency
- Respect Activity, Fragment, Service, Compose, and process lifecycles.
- Use lifecycle-appropriate coroutine scopes and dispatchers.
- Prevent duplicate collectors, leaked jobs, stale callbacks, and work that outlives
  its owner unintentionally.
- Check cancellation propagation and avoid self-cancelling or replacing jobs
  unexpectedly.
- Ensure shared mutable state is protected and has a clear owner.

### Permissions and platform behavior
- Trace permission requests through every entry point, launcher, callback, and
  manifest declaration.
- Keep runtime permission prompts consistent with the user's explicit requirements.
- Do not remove a manifest permission merely because its runtime prompt is unwanted;
  first inspect foreground services, media sessions, platform behavior, and API-level
  requirements.
- Check API-level differences and OEM-sensitive behavior when relevant.
- Do not request permissions that are not needed for the feature being performed.
- Treat broad storage access and other sensitive permissions as deliberate product
  decisions; do not silently replace or remove them.

### Persistence and data integrity
- Treat database migrations as production-critical. Preserve existing user data.
- Review migration paths from every supported schema version, not only the latest
  adjacent version.
- Make imports, exports, and migrations retry-safe and idempotent where possible.
- Do not mark an import or migration complete before its data has been committed and
  validated.
- For operations spanning Room/database and filesystem/SAF/MediaStore, consider
  partial failure, process death, rollback, recovery records, and retry behavior.
- Do not assume a database transaction makes external filesystem operations atomic.
- Verify URI permissions, stream handling, MIME types, filenames, and provider
  behavior for SAF operations.

### Media and resource handling
- Preserve playback, audio effects, subtitle, scanning, and file-manager behavior.
- Check resource release, player/service ownership, audio focus, wake locks, and
  listener cleanup when relevant.
- For media parsing and rendering, test malformed input, cancellation, timing,
  synchronization, and large files where practical.
- For memory-sensitive code, use explicit handling of supported platform constants;
  avoid broad numeric thresholds that accidentally classify unknown values.
- Measure or profile performance claims when feasible; do not label code “optimized”
  based only on intuition.

### Security, privacy, and accessibility
- Validate external input and content URIs at trust boundaries.
- Avoid logging secrets, private file paths, or sensitive user content.
- Check exported components, intent filters, deep links, and service exposure when
  relevant.
- Preserve accessibility semantics, content descriptions, focus behavior, and
  localization when changing UI.
- Do not introduce network behavior or transmit user data without an explicit feature
  requirement.

## 12. Testing and Verification Levels

Choose verification based on risk and available environment. Report each level
separately; success at one level does not imply success at a higher level.

- **L0 — Source review:** inspect implementation, call sites, diffs, and contracts.
- **L1 — Static checks:** formatting, lint, detekt, dependency/boundary checks,
  generated-source checks, and scripts.
- **L2 — JVM tests / source compilation:** unit tests and compile tasks that do not
  package APK/AAB artifacts.
- **L3 — Android instrumentation tests:** compile and run instrumented tests on an
  emulator/device, when authorized and available.
- **L4 — Device verification:** verify real platform behavior, permissions, SAF,
  MediaStore, binder/service interactions, lifecycle recreation, and OEM behavior.
- **L5 — Release verification:** authorized release build, R8/minification,
  manifest merge, packaging, signing validation, and artifact inspection.

### Test requirements

- Add or update regression tests for every bug fix when practical.
- Tests should verify observable behavior and failure paths, not merely implementation
  details.
- Include boundary cases: null/empty values, invalid inputs, unknown platform values,
  cancellation, repeated calls, process recreation, and partial failure where relevant.
- For persistence changes, test fresh install, upgrade/migration, rollback or retry,
  and preservation of existing data.
- For concurrency/lifecycle changes, test cancellation, duplicate invocation, owner
  destruction, and stale result handling where practical.
- Run focused tests first, then broader relevant suites if resources allow.
- Record exact commands and actual outcomes. Include test counts only from the
  executed command output.
- If a test cannot run, state whether the blocker is environment, missing device,
  authorization, unavailable dependency, or an actual code failure.
- Never infer Android/device correctness from JVM-only tests.

### Test separation policy

Tests are kept OUT of the source  Placed in a /Tests folder

- **Location.** All tests belong in the external package
  `<project>-<version>-tests.zip` (with its own `README.md` and runner, for example
  `run-tests.py`). This covers Kotlin JVM tests, instrumentation tests, test-fixture
  modules, tooling self-tests, native (C/C++) host tests, and decoder or media
  harnesses. Never add `src/test/`, `src/androidTest/`, test fixtures, self-test
  scripts, or probe/harness sources to the source tree.
- **What stays in the source tree.** Build and gate tooling that the build itself
  needs (boundary checks, dependency-map tools, license and ELF checks) stays. Tests
  OF that tooling go to the test package. The source root may keep one short
  `TESTS.md` pointer to the test package; it is not a report and holds no results.
- **Writing tests.** New and updated regression tests (including those required by
  "Test requirements" above) are written into the test package layout, not into the
  source modules. When a task changes tests, deliver the updated test package.
- **Independence of the build.** Main sources must configure and compile without any
  test source set or test-only module present. If a build file depends on a test-only
  module or file, record a `TEST` issue and fix it in a separately scoped unit.
- **Version binding.** The test package declares the source version and build-file
  hashes it was written for and refuses to run on a mismatch. Whenever source
  behavior, package names, module paths, or public signatures change, update the test
  package in the same task or record a `TEST` issue in `documents/ISSUES.md`. A stale
  test package is a blocker for claiming L2 verification.
- **Running.** Run the package's runner against the source tree or its ZIP. Record in
  `documents/VERIFICATION.md` the exact command, the source version, the test-package
  version, and the real counts and outcome from that run.
- **Package unavailable.** If the test package is missing, mark the affected
  verification `BLOCKED`. Do not recreate old tests inside the source tree and do not
  report a pass.
- **Source-only verification.** Compile and static checks that need no test sources
  may run on the source tree; they never substitute for the test package results.

## 13. Documentation and Reports

### Report set policy

- The project report is a fixed set of files under `documents/`. Their names and
  roles below are the only permitted report files. Do not create another report,
  changelog, notes or summary file anywhere else. Extending the set requires explicit
  user approval.
- Write all report content in English.
- Each fact has ONE owning file. Other files link to it (`see ISSUES.md ENV-1`)
  instead of copying it. Duplicated status text is how reports start to contradict
  themselves.
- Current state and history are separate. Never leave an old summary at the top that
  contradicts later results.
- Keep every file short enough to read in one pass (targets below). Prefer tables
  for logs and matrices and short prose for decisions.

| File | Owns | Update rule | Size target |
|---|---|---|---|
| `REPORT.md` | Index and dashboard: current phase/revision, what is true now, what is NOT true or unverified, work-unit table (non-`DONE` units in full), top blockers, links to the other files | Update at the end of every task and at every handoff; it is the first file read in a new session | <= 150 lines |
| `ARCHITECTURE.md` | Project and architecture snapshot (modules, boundaries, deliberate deviations), standing requirements, binding decisions with IDs | Update when architecture, a requirement or a decision changes | <= 300 lines |
| `ISSUES.md` | Unresolved issues only (`OPEN`, `IN PROGRESS`, `BLOCKED`, `UNCONFIRMED`) plus deferred and accepted items, classified (below) | Add when found; edit status as evidence arrives; move out only by the closing rule below | no hard limit; keep entries tight |
| `PITFALLS.md` | Reminders for future agents: recurring classes of mistakes and invariants that earlier fixes established, each with the guard to apply | Add when a closed issue represents a mistake that could recur; rewrite entries to stay short | <= 250 lines |
| `VERIFICATION.md` | Environment log, verification matrix (exact command/test, level L0-L5, result, environment, date), device-verification list, release blockers and unverified items | Add a row for every verification attempt, including failed, blocked and not-run | current rows in full; history condensed |
| `CHANGES.md` | File path -> concise description of the actual change, for the current phase only | Update with each change unit; condense into `HISTORY.md` when the phase closes | current phase only |
| `HISTORY.md` | Dated phase log, condensed historical verification snapshots, and the archive of closed issues (one line each) | Append at phase end; never rewrite past facts | append-only |

### Issue classification and IDs

- Every issue in `ISSUES.md` has a unique ID that is never reused, even after it is
  archived. Use the category prefix plus a number:
  - `ENV` environment, tooling or authorization blockers;
  - `TEST` missing, outdated or blocked tests;
  - `NATIVE` JNI, NDK and native-library concerns;
  - `BUG` functional defects in shipped behavior;
  - `RISK` refactor or design risks that need a re-check;
  - `DEV` behavior that only a device or emulator can verify;
  - `DOC` report, tooling or documentation inconsistencies;
  - `DEBT` known maintainability problems left for a separately scoped task.
- Each entry carries the fields required by section 8 (component, exact path and
  symbol, evidence, severity, cause, status, next action). Low-severity entries may be
  one table row if every field is still present. Severity is H, M or L.
- Group `ISSUES.md` by category, then sort by severity. Deferred and accepted items
  go in their own table with the reason and who accepted them.

### Closing rule and archiving

- An issue leaves `ISSUES.md` only when the strongest verification that is feasible
  for that issue has actually run and its evidence is recorded in `VERIFICATION.md`.
  Code that was edited but not verified stays `IMPLEMENTED` in `ISSUES.md`. A fix that
  only a device can confirm stays as a `DEV` item.
- A closed issue is archived as ONE line in `HISTORY.md` (ID, component, one-sentence
  finding, one-sentence fix, evidence reference). Detailed investigation text is
  dropped once the line exists.
- If the closed issue is a mistake another agent could repeat, add or update a
  reminder in `PITFALLS.md`. Group reminders by theme and merge near-duplicates.
- Never delete an unresolved, blocked, unconfirmed, deferred or accepted item to make
  the report shorter. A claim whose truth cannot be checked is `UNCONFIRMED`, not
  removed.

### Maintenance of the set

- At the end of every task run this checklist and fix what fails:
  1. `REPORT.md` current phase, "true now" and "not true / unverified" lists match
     `ISSUES.md` and `VERIFICATION.md`.
  2. No issue is described in two files; each reference points to its ID.
  3. Every verification attempt of the task has a row, including failures.
  4. No `NOT RUN` or `BLOCKED` result is worded as a pass; historical results are
     labeled `historical result`.
  5. Closed issues were archived and pitfalls updated.
  6. Size targets hold; condense when exceeded.
- At the end of each phase, condense `CHANGES.md` into `HISTORY.md`, replace
  detailed historical verification rows with a snapshot line, and drop work units
  that are `DONE` from the `REPORT.md` table (keep the count and a link).
- Work-unit and issue IDs come from different sequences; do not reuse a review's
  own numbering as an ID for a different set of items.

### Migration from a single report

- If `documents/` still holds one monolithic `REPORT.md`, splitting it into the set
  above is the first change unit of the next task. Map content by ownership, apply
  the closing rule, keep every unresolved item, mark unverifiable claims
  `UNCONFIRMED`, and record the migration in `HISTORY.md`. Do not combine the split
  with unrelated work.

### Report accuracy rules

- Distinguish `historical result` from `current rerun`.
- If test counts differ between phases, explain the source of the difference; do not
  select one number and imply it is the current total.
- Reconcile conflicting claims by checking source and command output. If unresolved,
  mark the claim `UNCONFIRMED`.
- A report statement about code behavior must match the actual source. Comments,
  prior reports, and agent summaries are not proof.
- Use exact paths and symbols. Line numbers may change; symbols and paths should
  remain identifiable.
- Record failed commands and partial runs. Do not describe a command as passed if it
  timed out, was skipped, or could not download dependencies.
- Do not claim release readiness while a known release blocker remains.
- A statement that appears in more than one report file must be identical or replaced
  by a link to its owning file.

## 14. Code Comments and Naming

- Code comments must be in English, short, and useful.
- Explain why a non-obvious decision exists; do not narrate what the code already says.
- Remove or update comments that are outdated, misleading, redundant, or obsolete.
- Keep names descriptive and consistent with the surrounding code.
- Do not add long explanations, task logs, or report content inside source files.

## 15. Delivery and Session Handoff

### Source archive

- Deliver a clean source-code ZIP only when the task asks for a source archive or
  project delivery.
- Use the project name and version in the archive filename when known.
- The source archive never contains tests (see "Test separation policy"). Tests are
  delivered as a separate `<project>-<version>-tests.zip` only when tests were created,
  changed, or requested.
- Include source code, resources, assets, Gradle Wrapper files, settings/build files,
  version catalogs, and the whole `documents/` report set (section 13).
- Exclude `.git/`, `.gradle/`, `.kotlin/`, `.cache/`, `.idea/`, `build/`,
  `*/build/`, `local.properties`, temporary files, logs, APK/AAB files, and generated
  artifacts unless a specific generated file is required to build the source.
- Before delivery, run `unzip -t` and inspect `unzip -l`.
- Confirm required project files are present and excluded files are absent.
- Also confirm the source archive has no test material: `unzip -l` must show no
  `src/test/`, `src/androidTest/`, test-fixture modules, self-test scripts, or
  harness sources. Remove any found and record the cleanup.
- When delivering a test package, run `unzip -t` and `unzip -l` on it too, and check
  that its declared source version matches the delivered source archive.
- Do not create or link a ZIP unless it was actually created and its exact path
  verified.

### Handoff and compaction

- Before context compaction or handoff, update the report set: current phase,
  work-unit status and next steps in `REPORT.md`; new or changed issues in
  `ISSUES.md`; modified files in `CHANGES.md`; commands run and results in
  `VERIFICATION.md`; new decisions in `ARCHITECTURE.md`.
- If a native compaction mechanism exists, preserve key decisions, completed work,
  modified files, test results, open issues, and remaining tasks.
- If no native mechanism exists, provide a concise recovery summary in chat. Do not
  create a report file outside the set defined in section 13.

### Final response

- State what changed and what did not change.
- State exactly what was verified, using the actual verification level.
- List important remaining issues, blockers, and unverified behavior.
- Link only to files or archives that were actually created and verified.
- Do not claim completion if required work or verification remains unfinished.

---

## FINAL NON-NEGOTIABLE RULES

1. NO APK/AAB BUILDS, PACKAGING, INSTALLATION, OR RELEASE OPERATIONS WITHOUT
   EXPLICIT USER AUTHORIZATION FOR THAT OPERATION.
2. NEVER SIGN, PUBLISH, UPLOAD, OR DISTRIBUTE RELEASE ARTIFACTS WITHOUT SEPARATE
   EXPLICIT AUTHORIZATION.
3. NEVER DESTROY USER DATA OR OVERWRITE USER WORK WITHOUT APPROVAL.
4. THE PROJECT REPORT IS THE FIXED FILE SET IN `documents/` DEFINED IN SECTION 13;
   NEVER CREATE REPORT FILES OUTSIDE IT.
5. ALL CODE COMMENTS AND REPORT CONTENT MUST BE IN ENGLISH.
6. COMMENTS MUST BE SHORT, USEFUL, AND CURRENT.
7. VERIFY SOURCE ARCHIVE INTEGRITY BEFORE DELIVERING A ZIP.
8. PRESERVE A CLEAR HANDOFF/COMPACTION SUMMARY WHEN POSSIBLE.
9. CHECK RESOURCES BEFORE HEAVY WORK; RUN ONLY ONE HEAVY PROCESS AT A TIME.
10. PLAN BY COHERENT FUNCTIONAL CHANGE UNITS; DO NOT SWITCH RANDOMLY TO UNRELATED WORK.
11. LOG MATERIAL ISSUES, FAILURES, DECISIONS, AND UNVERIFIED ITEMS IN THE SECTION 13
    FILES, EACH FACT IN ITS OWNING FILE, AND KEEP THE SET PRUNED AND CONSISTENT.
12. LOCATE BEFORE READING; USE FOCUSED SOURCE RANGES FOR LARGE FILES.
13. PRESERVE EXISTING FEATURES AND ARCHITECTURE; STRUCTURAL CHANGES REQUIRE A
    DEMONSTRATED NEED AND USER APPROVAL WHEN THEIR IMPACT IS SIGNIFICANT.
14. NEVER BREAK LAYER BOUNDARIES OR INTRODUCE CIRCULAR DEPENDENCIES.
15. NEVER CLAIM A FIX, TEST, BUILD, DEVICE CHECK, OR RELEASE CHECK SUCCEEDED
    UNLESS THE EVIDENCE EXISTS.
16. NEVER MARK AN ISSUE FIXED SOLELY BECAUSE CODE WAS EDITED.
17. KEEP REQUIREMENTS TRACEABLE TO IMPLEMENTATION, TESTS, OR DOCUMENTED BLOCKERS.
18. TESTS LIVE ONLY IN THE SEPARATE /TESTS FOLDER; NEVER PLACE THEM IN THE SOURCE CODES FILES RANDOMLY 