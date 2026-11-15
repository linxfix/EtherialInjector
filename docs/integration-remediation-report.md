# Integration remediation pass — 2026-11-15

Base: `5e3ab32b3af0b4358e2eb613dd468c3d7adb1d82`.
Branch: `codex/task7-full-runtime`.
Scope was shortened by the user's final instruction: commit the current pass immediately, stop long tests, compilation is sufficient. This is a partial remediation, not closure of all findings. No subagents were created.

## Findings and changes

| Finding | Current pass |
| --- | --- |
| 1. Validate V11/full configs and handle partial failure | Implemented JAR preflight through `MixinCompatibilityRuntime` before URL append, engine initialization or entrypoint construction. Every config is checked before registration starts; metadata/JSON, missing mixin bytecode, loaded targets and unsupported operation values fail with actionable errors. Unsupported language adapters/member syntax are checked before side effects. Recheck loaded targets immediately before registering each config. Registration failures report confirmed configs, attempted step and completed constructors. |
| 2. `AgentEntry.LOAD_FABRIC_MOD` routing | Both Fabric aliases now route through `FullRuntimeCommand` and the same V11 compatibility validation from both command entry classes. Standalone JSON behavior remains unchanged. |
| 3. Production Fabric backend/lifecycle wiring | **Not implemented in this pass.** Existing explicit `FabricRuntimeServices(RegistryBackend)` API remains. Full-runtime still does not install a production backend or invoke Fabric initialization callbacks. Production lifecycle hooks and callable resource-pack commands still require a follow-up. |
| 4. Early structural premain wiring | **Not implemented in this pass.** Existing explicit installer checks loaded targets, but no new premain setup or late-attach command guard was added. Startup-only authorization remains a caller responsibility. |
| 5. Actual transformation journal / rollback commands | **Not implemented in this pass.** Existing standalone journal and guarded rollback APIs remain; agent commands and actual transformer integration remain unwired. |
| 6. Server metadata and annotation values | Server entrypoints retained; V11 constructs common plus the detected client/server group. ASM parser now handles single/array `at`, enums, cancellable, instance handlers, locals, ordinal, slice IDs/boundaries, shifts, and raw selector fields (`method`, `target`, `opcode`, `by`, `remap`, arrays). Additive `readOperations` / `ParsedOperation` API retains the original `Operation` constructor. Invalid ordinal/shift are validated from real bytecode. Diagnostics include parsed selectors. |
| 7. Pending registry failures | Existing tests already cover retaining the failed pending registration, draining successful predecessors once and retrying after a backend failure. Fixed a related readiness retry defect: resource packs activated before a later pack failed were loaded twice. Retry now skips already loaded packs. |

JSON config reading now rejects non-object roots, non-string packages, invalid class lists and blank class names instead of silently treating malformed fields as empty configs. Relative mixin names containing subpackages are qualified consistently during JAR validation and analysis.

## Failure boundaries and limitations

Mixin registration is not an atomic transaction. No generic safe API removes a URL appended to the game loader, unregisters an arbitrary Mixin config, or undoes arbitrary constructor/plugin effects. Failure reports deliberately preserve this uncertainty, including effects from the failing operation. Restart with the mod installed before target definition after a partial failure; do not blindly retry.

The loaded-class snapshot is checked twice but cannot prevent concurrent game class loading between validation and registration. Static bytecode analysis cannot predict plugin-generated mixins or plugin side effects. No guarantee of a transformed loaded target is made. JVM structural changes after class load remain unsupported. Resource/registry backend failures still depend on backend atomicity or idempotence when retried; the generic API cannot undo a registration performed before a backend throws.

API signatures and manifest entry classes were preserved. The intentionally changed Fabric alias behavior now uses the requested validated V11 path and reports full-runtime context on errors. This branch received author self-review only, as subagents were prohibited.

## Verification

- Baseline standard Gradle test failed in `:mixin-bridge:test`: `Gradle Test Executor 1` -> `java.lang.ClassNotFoundException: etherial.injector.mixin.MixinCompatibilityAnalyzerTest`. Evidence: `build/remediation-baseline.log` and `mixin-bridge/build/test-results/test/TEST-Gradle#20Test#20Executor#201.xml`.
- RED before fixes: 6 expected failing regressions across V11 routing/preflight, server metadata and pack readiness retry. Evidence: `build/remediation-red.log`.
- RED before parser fixes: 2 expected failures for real annotation arrays/selectors and invalid ordinal/shift. Evidence: `build/remediation-parser-red.log`.
- GREEN before the stop instruction: **30 tests passed, 0 failed**, using JUnit directly for `RuntimeMixinLoaderV11Test`, `FabricRuntimeMetadataTest`, `FabricRuntimeServicesTest`, `MixinCompatibilityAnalyzerTest`. Evidence: `build/remediation-pass1.log`.
- New `tools/verify-runtime.ps1` and `tools/RuntimeTestLauncher.java` reproduce independent JUnit execution using Gradle's test runtime classpath and the same engine. The script can also run the whole available suite, but that was not done after the user's instruction to stop long tests.
- Draft tests for the remaining unimplemented wiring were removed; their expected missing-API compile errors are not part of the committed test sources.
- Final all-project compilation: `gradle compileJava compileTestJava --console=plain` with JDK 21.0.10 and Gradle 8.12: **BUILD SUCCESSFUL in 2s**, 16 actionable tasks (7 executed, 9 up-to-date). Evidence: `build/remediation-compile.log`. No new long test run was started after the stop instruction.

Build logs are local ignored artifacts. A live Minecraft/Fabric runtime was not provisioned; actual injections, production registry/resource reloads and rollback were not verified.
