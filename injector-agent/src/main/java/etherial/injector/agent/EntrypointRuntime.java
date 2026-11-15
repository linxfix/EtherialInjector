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
        for (List<FabricRuntimeMetadata.Entrypoint> definitions : metadata.entrypointDefinitions().values()) {
            for (FabricRuntimeMetadata.Entrypoint definition : definitions) {
                String name = definition.value();
                if (!definition.adapter().equals("default")) {
                    throw new IllegalArgumentException("Fabric language adapter '" + definition.adapter()
                            + "' is not supported for entrypoint " + name + "; only default Java constructor entrypoints are supported");
                }
                if (name.contains("::")) {
                    throw new IllegalArgumentException("Fabric entrypoint " + name
                            + " uses :: member syntax; use a supported Fabric language adapter instead");
                }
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
