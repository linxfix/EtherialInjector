# ETHERIAL Full Mixin Runtime Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the limited V11 injector with a hybrid Mixin runtime supporting the requested injection, lifecycle, registry, resource-pack, and rollback features within JVM limits.

**Architecture:** Use Sponge Mixin/MixinExtras as the semantic engine. Add an early bootstrap transformer for structural changes before class definition, and runtime services for Fabric entrypoints, registries, resource packs, and transformation journaling. Keep the existing direct ASM path as a compatibility fallback.

**Tech Stack:** Java 21, Gradle Kotlin DSL, Fabric Loader APIs, Sponge Mixin, MixinExtras, ASM, `java.lang.instrument`, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-11-14-full-mixin-runtime-design.md`

## Global Constraints

- Structural changes to already loaded classes are rejected with an actionable error.
- Runtime retransformation must not claim support for JVM operations it cannot perform.
- Existing agent commands and V11 fallback remain compatible.
- Every new runtime service has unit tests and an integration smoke test.

## Review Focus

- Callback cancellation must skip the target method body and work for instance handlers.
- `ordinal`, `slice`, `shift`, and `locals` must be forwarded to Mixin rather than approximated by ASM.
- Refmap and plugin classloading must use the game/mod classloader.
- Registry and resource-pack operations must happen at the correct Fabric lifecycle phase.
- Rollback must refuse to overwrite a class changed by another transformer.

### Task 1: Dependency and Mixin bootstrap

**Files:**
- Modify: `settings.gradle.kts`, root `build.gradle.kts`, `injector-agent/build.gradle.kts`
- Create: `injector-agent/src/main/java/etherial/injector/agent/MixinRuntimeBootstrap.java`
- Test: `injector-agent/src/test/java/etherial/injector/agent/MixinRuntimeBootstrapTest.java`

**Interfaces:** `install(Instrumentation, ClassLoader, Path)`, `registerConfig(String)`, `isInstalled()`.

- [ ] Add pinned Mixin/MixinExtras dependencies and verify Gradle resolution.
- [ ] Write failing tests for idempotent install, missing config, and game-loader ownership.
- [ ] Implement bootstrap and config registration without invoking it from the legacy V11 fallback.
- [ ] Run `gradlew :injector-agent:test --tests '*MixinRuntimeBootstrapTest'`.

### Task 2: Fabric metadata, refmap, plugins, and entrypoints

**Files:**
- Create: `injector-agent/src/main/java/etherial/injector/agent/FabricRuntimeMetadata.java`
- Create: `injector-agent/src/main/java/etherial/injector/agent/EntrypointRuntime.java`
- Modify: `injector-agent/src/main/java/etherial/injector/agent/RuntimeMixinLoaderV11.java`
- Test: `injector-agent/src/test/java/etherial/injector/agent/FabricRuntimeMetadataTest.java`

**Interfaces:** `read(Path)`, `mixinConfigs()`, `refmaps()`, `entrypoints()`, `loadEntrypoints(ClassLoader)`.

- [ ] Test client/common entrypoint discovery, mixin arrays, refmap values, plugins, and malformed metadata.
- [ ] Implement JSON parsing and classloader-aware discovery.
- [ ] Route supported configs through the Mixin bootstrap while preserving old command handling.
- [ ] Run focused tests and a loader smoke test.

### Task 3: Injection semantics and MixinExtras compatibility

**Files:**
- Create: `injector-agent/src/main/java/etherial/injector/agent/MixinCompatibilityRuntime.java`
- Modify: `mixin-bridge/src/main/java/etherial/injector/mixin/MixinCompatibilityAnalyzer.java`
- Test: `mixin-bridge/src/test/java/etherial/injector/mixin/MixinCompatibilityRuntimeTest.java`

**Interfaces:** `validateConfig(Path)`, `supportedAnnotations()`, `diagnostics()`.

- [ ] Add tests covering Redirect, ModifyArg(s), ModifyVariable, ModifyConstant, Accessor, Invoker, Shadow, instance handlers, cancellable callbacks, locals, ordinal, slice, shift, and INVOKE/FIELD/RETURN restrictions.
- [ ] Implement validation and delegation to Mixin/MixinExtras; do not emulate semantics with custom ASM.
- [ ] Verify unsupported post-load structural operations produce explicit diagnostics.

### Task 4: Early structural transformer

**Files:**
- Create: `injector-agent/src/main/java/etherial/injector/agent/EarlyStructuralTransformer.java`
- Modify: `injector-agent/src/main/java/etherial/injector/agent/InstrumentationManager.java`
- Test: `injector-agent/src/test/java/etherial/injector/agent/EarlyStructuralTransformerTest.java`

**Interfaces:** `premainTransform(String, byte[])`, `canTransform(String, ClassLoader, boolean loaded)`.

- [ ] Test field/method addition and superclass/interface changes before definition.
- [ ] Test rejection for already-loaded classes and retransformation requests.
- [ ] Install before target class definition and report phase in diagnostics.

### Task 5: Runtime registries and resource packs

**Files:**
- Create: `injector-agent/src/main/java/etherial/injector/agent/FabricRuntimeServices.java`
- Create: `injector-agent/src/main/java/etherial/injector/agent/RuntimeResourcePack.java`
- Test: `injector-agent/src/test/java/etherial/injector/agent/FabricRuntimeServicesTest.java`

**Interfaces:** `registerBlock`, `registerItem`, `registerEntity`, `addResourcePack`, `removeResourcePack`.

- [ ] Test deferred registration before Fabric registry readiness and duplicate identifiers.
- [ ] Implement lifecycle-aware registration and resource-pack provider loading/unloading.
- [ ] Add integration smoke coverage using the existing test module.

### Task 6: Transformation journal and rollback

**Files:**
- Create: `injector-agent/src/main/java/etherial/injector/agent/TransformationJournal.java`
- Modify: `injector-agent/src/main/java/etherial/injector/agent/InstrumentationManager.java`
- Test: `injector-agent/src/test/java/etherial/injector/agent/TransformationJournalTest.java`

**Interfaces:** `record`, `snapshot`, `rollback`, `rollbackAll`.

- [ ] Test hash matching, idempotent rollback, external-change refusal, and partial failure reporting.
- [ ] Implement snapshot metadata and safe retransform/redefine rollback where JVM permits.
- [ ] Ensure structural changes are marked non-reversible when required.

### Task 7: Agent command, compatibility path, and integration verification

**Files:**
- Modify: `injector-agent/src/main/java/etherial/injector/agent/AgentEntryV10.java`, `AgentEntry.java`
- Modify: `injector-bootstrap/src/main/java/etherial/injector/bootstrap/AttachManager.java`
- Modify: `README.md`
- Test: `integration-tests/src/test/java/etherial/injector/integration/FullRuntimeSmokeTest.java`

- [ ] Add the full-runtime command and preserve legacy commands.
- [ ] Test attach routing, diagnostics, and fallback behavior.
- [ ] Update documentation with supported operations and JVM limitations.
- [ ] Run `gradlew test` and `gradlew build`.
- [ ] Inspect the agent JAR and integration test results before claiming completion.
