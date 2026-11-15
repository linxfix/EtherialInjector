# ETHERIAL Runtime Injector

Runtime injector for Fabric Minecraft 1.21.11 on Java 21.

## Run and commands

Start Fabric Minecraft, then run `ETHERIAL-AutoInject.bat`.
The current AttachManager routes a selected `.jar` to `LOAD_FULL_RUNTIME`,
`.json` to `LOAD_MIXIN_CONFIG`, other files to `LOAD_MODULE`, and no file to
`HUD_TEST`. Selection is case insensitive. Use a complete Fabric mod JAR for
full-runtime registration. Prebuilt launchers must be rebuilt to use this routing.

Both agent entry classes accept `LOAD_FULL_RUNTIME`, `LOAD_FABRIC_MOD_V11`,
`LOAD_FABRIC_MOD`, `LOAD_MIXIN_CONFIG`, `LOAD_MODULE`, `HUD_TEST`, and `NONE`.
Unknown commands fail explicitly. Existing legacy command implementations are
preserved, including the original AgentEntry standalone JSON routing and V10's
standalone JSON rejection. Agent-Class remains AgentEntryV10; Premain-Class
remains AgentEntry. Both Fabric aliases now share the validated V11/full-runtime
path in both entries. Premain does not automatically install a full-runtime mod.

For explicit compatibility routing use
`AttachManager.attach(pid, agentJar, payload, "LOAD_FABRIC_MOD_V11", timeout)`.
There is no automatic downgrade after a full-runtime failure: registering configs
or constructing entrypoints may already have process-wide side effects. In this
checkout RuntimeMixinLoaderV11 itself uses game-owned Mixin; the old direct-ASM
transformer remains present but is not wired as an automatic fallback. Arbitrary
advanced configs must never silently run through that limited transformer.

Attach results retain `agent.state`, `java.version`, `retransform`,
`loaded.classes`, and the dispatched `command`, including command failures after
an authenticated handshake. `confirmed` means the command returned successfully;
it does not prove that an injection executed. Full-runtime messages identify
ATTACH/GAME_MIXIN and distinguish registration from actual transformation.

## Supported operations and current boundaries

The game-owned Sponge Mixin/MixinExtras path supplies the semantics for @Inject,
@Redirect, @ModifyArg(s), @ModifyVariable, @ModifyConstant, @Accessor, @Invoker,
@Shadow, instance handlers, cancellable callbacks, INVOKE/FIELD/RETURN selectors,
ordinal, slice, shift and locals. These are delegated engine capabilities, not a
claim of verified live compatibility with every Minecraft/Fabric version.
The game loader must already provide a working Mixin service and MixinExtras.
The agent JAR intentionally does not package a second Mixin runtime.

`LOAD_FULL_RUNTIME` validates every config and its mixin class bytecode directly
from the mod JAR before appending its URL or initializing Mixin. Already loaded
targets and unsupported annotation values fail preflight. It registers configs through the
game loader, and constructs supported common/client or common/server entrypoint objects. Plugins
and refmaps are resolved in the game/mod class space. Default Java constructor
entrypoints are supported; custom language adapters and `::` member syntax are
rejected. Construction does not invoke Fabric initialization callbacks. Config
registration alone does not retransform already loaded targets.

Registration failures include a transaction report with confirmed configs,
the attempted operation and completed constructors. URL append, game-owned Mixin
state and constructor side effects may persist; restart after partial failure.
There is no safe generic unregister or classloader rollback. Configs are checked
again before registration, but this does not make concurrent game class loading atomic.

FabricRuntimeServices exposes deferred block/item/entity registration and
resource-pack add/remove operations through an explicitly supplied lifecycle
backend. This command does not install a Minecraft registry/resource-pack backend
or infer registry readiness. EarlyStructuralTransformer supports changes before
class definition when explicitly installed with a transformation callback; late
attach does not provide an early installation window.

## JVM limits and rollback

Standard JVM retransformation cannot add/remove fields or methods or change
superclasses/interfaces of loaded classes. Accessor/invoker generation and other
structural changes must be arranged before definition; restart with the mod
installed when required. A registered config is not evidence of a successful
post-load structural change. Retransformation also depends on JVM capabilities
and class modifiability.

TransformationJournal and InstrumentationManager expose guarded rollback APIs:
rollback checks hashes and refuses external changes, can report partial failures,
and does not promise reversible structural edits. The agent manifest enables
retransformation and disables redefinition. Full-runtime registration is not an
atomic transaction, does not automatically journal every game-owned Mixin change,
and has no rollback wire command. Actual transformer/journal command wiring
remains follow-up work.

## Build and verification

Use a JDK 21 and a local Gradle installation (this checkout has no Gradle wrapper):

```powershell
gradle test
gradle build
gradle :injector-agent:jar :injector-bootstrap:jar
gradle :integration-tests:test --tests '*FullRuntimeSmokeTest'
gradle -p etherial-live-mixin remapJar
```

FullRuntimeSmokeTest covers selection routing, both entry command dispatchers,
legacy aliases, unknown commands, and a real Attach API handshake with a disposable
plain JVM, including command failure diagnostics. Integration test execution builds
the agent JAR first. The test JVM must allow dynamic agent loading and the Attach
API must be available. This smoke test does not launch Minecraft; it cannot verify
actual injections, lifecycle callbacks, registry objects, resource-pack reloads,
or rollback in a Fabric client. Provision a matching Fabric runtime and mappings
before claiming those integration scenarios pass.

If the Gradle worker cannot find test classes, `tools/verify-runtime.ps1 -Gradle
<absolute-gradle.bat> -Jdk <absolute-jdk-directory>` compiles and runs the JUnit
engine directly. Use `-TestClasses` with fully qualified class names for a focused
run. The current remediation status and remaining integration work are recorded
in [the remediation report](docs/integration-remediation-report.md).
