# TransformationJournal integration — 2026-11-15

Base: `611241b`, branch `codex/task7-full-runtime`. No subagents.
The final user instruction stopped test execution and requested a commit of
the current fix. This report distinguishes compilation from executed tests.

## Changes

- Shared `TransformationRuntime` wraps registration/removal and coordinated
  retransformation for agent-owned ASM, legacy Mixin and HUD transformers.
  The early installer uses this registration helper; startup authorization and
  structural transformation behavior are otherwise unchanged.
- Successful owned JVM operations record authoritative installed before/after
  bytes only when a coordinated provider is configured. Failed JVM operations
  and swallowed transformer callback failures cannot create APPLIED entries.
  Without a provider, callback output is SUBMITTED and rollback is refused.
- FullRuntime registers observers for validated config targets after successful
  config registration, before entrypoint initialization. These observe bytes at
  the JVM boundary after game-loader processing. They cannot recover original
  bytes or confirm definition success, and produce explicitly partial,
  non-reversible SUBMITTED observations. Registration alone creates no entry.
- Both current agent command entries expose `JOURNAL_SNAPSHOT`,
  `JOURNAL_ROLLBACK` (positive numeric ID) and `JOURNAL_ROLLBACK_ALL` (empty
  payload). Responses are JSON with loader identity, per-entry status,
  complete/partial result counts and actionable limitations. Snapshot IDs are
  local to the Instrumentation instance.
- Public API: `TransformationRuntime.get(instrumentation).snapshot()`,
  `.rollback(id)`, `.rollbackAll()`, `.coordinationLock()` and
  `.configureCurrentBytes(provider, mode)`. Restores go through
  `InstrumentationManager.rollbackBackend`. Owned callbacks are suspended for
  a restored target to prevent reapplication during/later than rollback.
- Added two command tests and five focused pipeline tests covering providerless
  submissions, committed operations, failed JVM calls, swallowed callback
  failures, restore suppression and FullRuntime definition observations.

## Limits

Standard Instrumentation does not expose authoritative current installed class
files. The default runtime therefore cannot confirm or roll back submissions.
Configure a trustworthy provider **before** the owned transformation and
coordinate every external mutation and byte observation on coordinationLock().
Resources, cached callback inputs and getAllLoadedClasses are not substitutes.

Game-owned Mixin coverage is partial: plugin-generated targets, transformations
before observer installation and other loader paths may not be observed.
Observations are not proof that Mixin changed a class or definition succeeded.
They never advertise an original hash. No game transformer is replaced.

Structural schema changes require restart. Bytecode rollback does not unregister
Mixin configs, appended URLs, entrypoints, registry changes or resource effects.
External hash changes refuse rollback. RollbackAll preserves reverse order and
per-entry failures; complete=true describes the entries only, not the entire
game/mod lifecycle. An uncertain post-restore verification keeps owned callbacks
suspended. The journal and registered observers retain their targets/loaders for
the lifetime of the associated Instrumentation runtime.

## Exact verification

Environment: Windows PowerShell, Gradle 8.7 at
`C:/Users/Malin/tools/gradle-8.7/bin/gradle.bat`, JDK 21.0.10 at
`C:/Program Files/Eclipse Adoptium/jdk-21.0.10.7-hotspot`.
The default PATH had no Gradle and selected Java 11; absolute paths were used.

- Initial unchanged-tree `compileJava compileTestJava --console=plain`:
  **BUILD SUCCESSFUL in 31s**, 16 tasks (10 executed, 6 from cache), exit 0.
  No baseline compile errors. Log: `build/journal-initial-compile.log`.
- Requested repeat before implementation:
  `compileJava compileTestJava --offline --console=plain`:
  **BUILD SUCCESSFUL in 13s**, 16 tasks up-to-date, exit 0.
  Log: `build/journal-current-compile.log`.
- Command RED run before implementation, direct JUnit via
  `tools/verify-runtime.ps1 -TestClasses etherial.injector.agent.JournalCommandTest`:
  **2 found, 2 started, 0 successful, 2 failed**, 512 ms. Expected failures:
  `malformedRollbackIdExplainsHowToFindAnId` and
  `bothCommandEntriesExposeSnapshotsAndUnknownRollbackResults`; commands did
  not exist yet. Log: `build/journal-commands-red.log`.
- Implementation and all seven new tests compiled successfully; no GREEN test
  run, full suite or live Minecraft/Fabric test was performed after the user's
  stop instruction. Passing compilation is not evidence of passing tests.
- Final `compileJava compileTestJava --offline --console=plain` after the last
  source edit: **BUILD SUCCESSFUL in 1s**, 16 tasks (1 executed,
  15 up-to-date), exit 0. Log: `build/journal-final-compile.log`.
- `git diff --check`: exit 0; no whitespace errors.

Build logs are local ignored files. The added tests and existing runtime suite
still need execution in a subsequent authorized verification pass.
