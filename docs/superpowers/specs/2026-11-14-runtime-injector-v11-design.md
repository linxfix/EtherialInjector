# Runtime Injector V11 — design

## Intent

Make the desktop injector perform one predictable action: attach to the selected Fabric client and apply the bundled test mixin. The runtime path must not invoke Sponge Mixin during retransformation.

## Goals

- Add a V11 loader that parses Fabric metadata and `@Mixin`/`@Inject` bytecode with ASM.
- Resolve named methods such as `render` to the loaded intermediary method (`method_1753`) using the target class reflection/descriptor.
- Inject supported handlers at `HEAD` or `TAIL` with direct ASM calls.
- Keep the callback contract explicit: handler parameters are target parameters followed by a callback object; callback creation must use the game classloader.
- Reduce the GUI flow to target selection plus one `INJECT` button that uses the bundled test mod.

## Non-goals

- Redirect, Modify*, Accessor/Invoker, slices, ordinals, or arbitrary Mixin semantics.
- Replacing already loaded classes when the JVM marks them unmodifiable.
- Removing the old V2–V10 implementations in this change.

## Approaches

- V10/Sponge reapplication: smaller change, but retains the broken runtime phase and mapping dependency.
- V11/direct ASM: more code, but owns method matching and bytecode generation and avoids Sponge during retransformation. Selected because it addresses the observed production failure at its source.

## Implementation calls

- V11 supports `@Inject` with `HEAD` and `TAIL` only.
- The first test module remains the existing `etherial-live-mixin` artifact.
- The GUI resolves that test JAR relative to the installed distribution, with a clear error if it is absent.
- A handler returning `void` is required; callback parameters are recognized by descriptor name ending in `/CallbackInfo` and receive a constructed callback instance.

## Verification

- Unit tests cover method-name resolution and callback argument adaptation.
- A full Gradle test/build verifies all modules compile and the agent artifact contains V11 classes.
