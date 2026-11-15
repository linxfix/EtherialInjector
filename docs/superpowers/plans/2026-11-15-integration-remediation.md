# Integration remediation implementation plan

**Goal:** close the seven integration review findings against HEAD 5e3ab32 without removing existing APIs.

**Architecture:** validate all JAR configs before mutating the game runtime; report irreversible registration steps explicitly. Expose game-owned Fabric services and startup-only structural setup through explicit APIs. Journal actual agent transformer observations while reserving verified rollback for a coordinated pipeline with authoritative byte observations.

**Constraints:** Java 21; preserve commands and constructors; no subagents; work in the requested checkout; never claim post-load structural support or infer committed JVM bytes from class resources.

1. [x] Add failing tests for JAR preflight, entry routing and partial registration reports. Implement shared V11/full command validation and reports.
2. [x] Add ASM-bytecode tests for selector values and server metadata. Preserve the Operation constructor and extend parsed metadata without approximating Mixin semantics.
3. [ ] Add lifecycle tests for explicit Fabric setup, missing backend diagnostics, pack retries and pending registry failures. Connect setup APIs and commands.
4. [ ] Add tests for premain setup and late attach rejection. Connect early transformer installation to startup configuration.
5. [ ] Add tests for actual transformer journaling, rollback dispatch, unverified observations and coordinated rollback. Wire HUD/direct ASM and early transformer observations.
6. [ ] Compile all projects, attempt standard Gradle tests, run available tests independently if the worker executor fails, inspect the diff, document limitations and commit.

Review focus: mutation before failed preflight; constructor side effects; loader identity and context restoration; replay after partial backend failure; unverified final bytes; transformer removal and rollback reapplication.

Execution record and verification results are in docs/integration-remediation-report.md. Self-review is required because the user prohibited subagents.

User steering: stop further implementation and long tests; commit the current pass after compilation. Tasks 3–5 remain incomplete. Task 3 includes a completed pack-retry fix, but explicit service setup is not implemented. Unimplemented wiring test drafts were removed before compilation and commit.
