# Explicit Fabric runtime adapter

Full-runtime now requires a version-specific backend already visible in the
**game defining loader**, before adding the selected mod URL. The default class
is `etherial.fabric.EtherialRuntimeAdapter`; override it at JVM startup with
`-Detherial.fabric.adapter=your.package.Adapter`. Its public no-argument
constructor and the following public instance methods form the reflective
contract (only JDK types cross the loader boundary):

```java
String environment(); // exactly "client" or "server"
void execute(Runnable action);
void onRegistriesReady(Runnable callback);
void registerBlock(String identifier, Object block);
void registerItem(String identifier, Object item);
void registerEntity(String identifier, Object entityType);
void addResourcePack(String identifier, java.nio.file.Path path);
void removeResourcePack(String identifier);
void close();
```

`execute` must execute on the appropriate game thread and wait for completion
before returning, propagating scheduling failures. It must run inline when
already on that thread. The runtime restores the thread's context loader and
its current services after each action. Asynchronous fire-and-forget execution
is rejected; work already started by a broken adapter may still have effects.

`onRegistriesReady` must subscribe to the real lifecycle and invoke its callback
when registration is permitted, or invoke immediately if that window is still
valid. The runtime callback calls `markRegistryReady` through `execute`, drains
queued registry operations and activates queued packs. The adapter must reject
registrations when registries are frozen; it must not pretend late attach can
reopen Minecraft's registry lifecycle. `close` unsubscribes callbacks and cleans
up adapter-owned providers. Registry entries cannot generally be unregistered.
Backend operations must be atomic or safely retryable; a backend that changes
game state and then throws can leave partial effects.

The adapter implements the real Fabric registry/resource-pack APIs and resource
reload synchronization for the exact Minecraft/Fabric version and mappings.
There is deliberately no guessed reflective implementation here. Missing or
invalid adapters fail with an actionable error before mod URL/config changes;
adapter constructors/subscription hooks themselves can have side effects.

`LOAD_FULL_RUNTIME`, `LOAD_FABRIC_MOD`, and `LOAD_FABRIC_MOD_V11` initialize common
plus the adapter's client/server entrypoints on the game thread. Constructors
and callbacks can access `FabricRuntimeServices.current()` when the agent API
is shared with the mod loader. Retain that service only with the appropriate
game-thread/lifecycle discipline. Default Java entrypoints must expose public
`onInitialize`, `onInitializeClient`, or `onInitializeServer` methods as applicable.
Mixin registration, entrypoint initialization and registry changes are not an
atomic transaction. Partial diagnostics list registered, constructed and
initialized entries; restart after partial failure rather than blindly retry.

Agent commands (available through both entry classes):

- `FABRIC_DIAGNOSTICS`: backend, lifecycle, queued registrations and last failure.
- `ADD_RESOURCE_PACK`: payload `namespace:identifier|absolute existing path`;
  active immediately when ready, otherwise queued.
- `REMOVE_RESOURCE_PACK`: payload is the identifier; removes an active provider
  or cancels a queued pack.
- `CLOSE_FABRIC_RUNTIME`: removes packs and closes the adapter; restart required
  to establish another session in the same loader.

## Early structural plans

Both agent entries install plans synchronously in `premain`. Start with
`-javaagent:agent.jar=structural=C:/path/plan.json` or
`-Detherial.structural.plan=C:/path/plan.json -javaagent:agent.jar`.

```json
{
  "loaderClass": "net.fabricmc.loader.impl.launch.knot.KnotClassLoader",
  "classes": {
    "your.binary.Target": "replacement/Target.class"
  }
}
```

Paths resolve relative to the plan. Replacement class names are validated before
installation. The loader predicate allows installation before Knot exists.
Already-loaded matching targets are rejected; the transformer is installed
with retransformation disabled. The exact loader class name must match the
client's loader. This is explicit replacement bytecode, not a Mixin compiler.

`INSTALL_STRUCTURAL` and the public `EarlyAgentRuntime.install/installPlan` APIs
require the synchronous premain authorization window; attach and later calls
are rejected even if premain ran previously. `STRUCTURAL_DIAGNOSTICS` reports
installation and transformer callback progress. The lower-level existing
`InstrumentationManager.installEarlyStructuralTransformer` remains a caller-owned
installer with a documented startup precondition; use the guarded API for requests.
JVM callback output is not confirmation that a class was successfully defined.
No journal or structural rollback integration is included in this partial pass.

Without a real client and a version-specific adapter, these paths can only be
verified against loader/Instrumentation test doubles. They do not establish
working Minecraft registry mutations, resource reloads or game injections.
