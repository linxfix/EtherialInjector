package etherial.injector.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Creates Fabric common and client entrypoints in the game/mod class space. */
public final class EntrypointRuntime {
    private final FabricRuntimeMetadata metadata;

    public EntrypointRuntime(FabricRuntimeMetadata metadata) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
    }

    public List<Object> loadEntrypoints(ClassLoader classLoader) {
        Objects.requireNonNull(classLoader, "classLoader");
        List<Object> loaded = new ArrayList<>();
        for (List<String> names : metadata.entrypoints().values()) {
            for (String name : names) {
                try {
                    loaded.add(Class.forName(name, true, classLoader).getDeclaredConstructor().newInstance());
                } catch (ReflectiveOperationException | LinkageError error) {
                    throw new IllegalStateException("Cannot load Fabric entrypoint " + name + " with the game/mod classloader", error);
                }
            }
        }
        return List.copyOf(loaded);
    }
}
