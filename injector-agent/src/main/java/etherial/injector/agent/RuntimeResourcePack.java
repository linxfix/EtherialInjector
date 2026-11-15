package etherial.injector.agent;

import java.nio.file.Path;
import java.util.Objects;

/** A resource pack whose provider is owned by the runtime service. */
public final class RuntimeResourcePack {
    private final String identifier;
    private final Path path;
    private boolean loaded;

    public RuntimeResourcePack(String identifier, Path path) {
        this.identifier = requireIdentifier(identifier);
        this.path = Objects.requireNonNull(path, "path");
    }

    public String identifier() {
        return identifier;
    }

    public Path path() {
        return path;
    }

    public synchronized boolean isLoaded() {
        return loaded;
    }

    synchronized void markLoaded() {
        loaded = true;
    }

    synchronized void markUnloaded() {
        loaded = false;
    }

    private static String requireIdentifier(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            throw new IllegalArgumentException("Resource pack identifier must be non-blank");
        }
        return identifier;
    }
}
