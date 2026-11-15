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
        return loadEntrypoints(classLoader, null, ignored -> {});
    }

    /** Validates every definition before any entrypoint constructor can run. */
    public void validateDefinitions() {
        for (var definitions : metadata.entrypointDefinitions().values()) for (var definition : definitions) {
            if (!definition.adapter().equals("default")) throw new IllegalArgumentException("Fabric language adapter '"
                    + definition.adapter() + "' is not supported for entrypoint " + definition.value()
                    + "; only default Java constructor entrypoints are supported");
            if (definition.value().contains("::")) throw new IllegalArgumentException("Fabric entrypoint " + definition.value()
                    + " uses :: member syntax; use a supported Fabric language adapter instead");
        }
    }

    List<Object> loadEntrypoints(ClassLoader classLoader, String environment, java.util.function.Consumer<String> constructed) {
        return loadEntrypoints(classLoader, environment, constructed, null);
    }

    List<Object> initializeEntrypoints(ClassLoader loader, String environment,
                                      java.util.function.Consumer<String> constructed,
                                      java.util.function.Consumer<String> initialized) {
        Objects.requireNonNull(FabricRuntimeServices.current(), "runtime services");
        return loadEntrypoints(loader, environment, constructed, initialized);
    }

    private List<Object> loadEntrypoints(ClassLoader classLoader, String environment,
                                        java.util.function.Consumer<String> constructed,
                                        java.util.function.Consumer<String> initialized) {
        Objects.requireNonNull(classLoader, "classLoader");
        validateDefinitions();
        List<Object> loaded = new ArrayList<>();
        for (var group : metadata.entrypointDefinitions().entrySet()) {
            if (environment != null && !group.getKey().equals("main") && !group.getKey().equals(environment)) continue;
            List<FabricRuntimeMetadata.Entrypoint> definitions = group.getValue();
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
                    Object entrypoint = Class.forName(name, true, classLoader).getDeclaredConstructor().newInstance();
                    loaded.add(entrypoint);
                    constructed.accept(name);
                    if (initialized != null) {
                        String callback = switch (group.getKey()) {
                            case "main" -> "onInitialize";
                            case "client" -> "onInitializeClient";
                            case "server" -> "onInitializeServer";
                            default -> throw new IllegalArgumentException("Unsupported Fabric lifecycle group: " + group.getKey());
                        };
                        entrypoint.getClass().getMethod(callback).invoke(entrypoint);
                        initialized.accept(name);
                    }
                } catch (ReflectiveOperationException | LinkageError error) {
                    throw new IllegalStateException("Cannot construct/initialize Fabric entrypoint " + name
                            + " with the game/mod classloader: " + error, error);
                }
            }
        }
        return List.copyOf(loaded);
    }
}
