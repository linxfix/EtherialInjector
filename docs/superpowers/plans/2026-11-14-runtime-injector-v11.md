# Runtime Injector V11 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Replace the runtime JAR injection path with a direct-ASM V11 path and make the GUI expose only the target selector and `INJECT` action.

**Architecture:** Parse Fabric metadata and mixin bytecode from the selected test JAR, build immutable injection descriptors, and install a retransformation transformer that matches loaded target classes and resolves mapped method names. Generate direct static bridge calls at method head/tail; construct callback objects through the game loader when the handler requests one.

**Tech Stack:** Java 21, ASM 9.7.1, `java.lang.instrument`, Gradle, JavaFX, JUnit 5.

**Spec:** `docs/superpowers/specs/2026-11-14-runtime-injector-v11-design.md`

## Global Constraints

- V11 supports only `@Inject` at `HEAD` or `TAIL`.
- Sponge Mixin must not be invoked during V11 retransformation.
- Handler parameters are target parameters followed by optional callback; handler returns `void`.
- Preserve existing V2–V10 implementations.

## Review Focus

- Named `render` target must resolve to loaded `method_1753` by descriptor and parameter shape; test in Task 1.
- Tail injection must run before every return, including typed returns; test in Task 2.
- Callback creation must use the game classloader rather than the agent loader; test in Task 2.
- Missing target class or unsupported injection point must produce an actionable error; test in Task 1.
- GUI must not require a module/config chooser for the default test flow; verify in Task 4.

### Task 1: Injection model and resolver

**Files:**
- Create: `injector-agent/src/main/java/etherial/injector/agent/RuntimeInjection.java`
- Create: `injector-agent/src/main/java/etherial/injector/agent/MethodResolverV11.java`
- Test: `injector-agent/src/test/java/etherial/injector/agent/MethodResolverV11Test.java`

**Interfaces:**
- Produces `RuntimeInjection.Target`, `RuntimeInjection.Handler`, and `MethodResolverV11.resolve(Class<?>, String, String)`.

- [ ] Write tests for `render` resolving to an intermediary method, exact descriptor matching, missing method failure, and unsupported `@At` rejection.
- [ ] Run `./gradlew :injector-agent:test --tests '*MethodResolverV11Test'` and verify the tests fail because the V11 types do not exist.
- [ ] Implement immutable descriptor records and resolver logic using reflection plus ASM descriptors.
- [ ] Rerun the focused tests and verify they pass.

### Task 2: Direct ASM transformer and bridge

**Files:**
- Create: `injector-agent/src/main/java/etherial/injector/agent/DirectAsmTransformerV11.java`
- Create: `injector-agent/src/main/java/etherial/injector/agent/RuntimeMixinBridgeV11.java`
- Test: `injector-agent/src/test/java/etherial/injector/agent/DirectAsmTransformerV11Test.java`

**Interfaces:**
- `DirectAsmTransformerV11.install(Instrumentation, ClassLoader, List<RuntimeInjection.Target>)`.
- `RuntimeMixinBridgeV11.dispatch(String, Object, Object[])`.

- [ ] Write tests proving HEAD inserts a bridge call, TAIL inserts before all returns, and callback handlers receive a game-loader-created callback object.
- [ ] Run the focused tests and verify failure on missing transformer/bridge behavior.
- [ ] Implement ASM transformation with `AdviceAdapter`/visitor logic, retaining original stack/local semantics and rejecting unsupported handler signatures.
- [ ] Implement bridge registration and reflective handler invocation without loading Sponge during retransformation.
- [ ] Rerun focused tests and verify pass.

### Task 3: V11 Fabric loader and agent command

**Files:**
- Create: `injector-agent/src/main/java/etherial/injector/agent/RuntimeMixinLoaderV11.java`
- Modify: `injector-agent/src/main/java/etherial/injector/agent/AgentEntryV10.java`
- Test: `injector-agent/src/test/java/etherial/injector/agent/RuntimeMixinLoaderV11Test.java`

**Interfaces:**
- `RuntimeMixinLoaderV11.loadFabricMod(Instrumentation, Path)`.
- Agent command `LOAD_FABRIC_MOD_V11`.

- [ ] Write loader parsing tests for Fabric `mixins` arrays, package/client entries, `@Mixin` targets, and `@Inject` metadata.
- [ ] Run focused tests and verify failure before implementation.
- [ ] Implement JAR URL registration, ASM metadata parsing, target-name resolution, and V11 transformer installation; do not call `Mixins`, `MixinEnvironment`, or a Sponge transformer.
- [ ] Route JAR requests from the handshake to V11 and preserve old commands for compatibility.
- [ ] Rerun tests and verify pass.

### Task 4: One-button GUI flow

**Files:**
- Modify: `injector-gui/src/main/java/etherial/injector/gui/InjectorView.java`
- Modify: `injector-bootstrap/src/main/java/etherial/injector/bootstrap/AttachManager.java`
- Modify: `injector-agent/src/main/java/etherial/injector/agent/AgentEntryV10.java`

- [ ] Add a test or static UI assertion for the default test-JAR path and the single-action flow.
- [ ] Run the focused check and verify it fails before the GUI change.
- [ ] Remove the module chooser and make `INJECT` use the packaged `etherial-live-mixin` test JAR, while preserving process selection and clear missing-artifact errors.
- [ ] Build the GUI distribution and verify the resulting layout/launch scripts.

### Task 5: Full verification

- [ ] Run `./gradlew test` and record the full result.
- [ ] Run `./gradlew build` and verify exit code 0.
- [ ] Inspect the agent JAR contents to confirm V11 classes are packaged.
- [ ] Review the diff for accidental Sponge calls in the V11 path and report any limitations honestly.
