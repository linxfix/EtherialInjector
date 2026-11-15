package etherial.injector.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Coordinates runtime-owned Fabric registrations with the lifecycle that makes
 * Fabric registries and resource-pack providers available. The backend belongs
 * to the game classloader and performs the actual Fabric API calls.
 */
public final class FabricRuntimeServices implements AutoCloseable {
    private final RegistryBackend backend;
    private final List<Registration> pendingRegistrations = new ArrayList<>();
    private final Map<String, RuntimeResourcePack> resourcePacks = new LinkedHashMap<>();
    private final Set<String> blockIdentifiers = new LinkedHashSet<>();
    private final Set<String> itemIdentifiers = new LinkedHashSet<>();
    private final Set<String> entityIdentifiers = new LinkedHashSet<>();
    private Lifecycle lifecycle = Lifecycle.WAITING_FOR_REGISTRIES;

    public FabricRuntimeServices(RegistryBackend backend) {
        this.backend = Objects.requireNonNull(backend, "backend");
    }

    public synchronized void registerBlock(String identifier, Object block) {
        register(RegistryKind.BLOCK, identifier, block);
    }

    public synchronized void registerItem(String identifier, Object item) {
        register(RegistryKind.ITEM, identifier, item);
    }

    public synchronized void registerEntity(String identifier, Object entity) {
        register(RegistryKind.ENTITY, identifier, entity);
    }

    /** Drains queued registrations and activates queued resource-pack providers. */
    public synchronized void markRegistryReady() {
        requireOpen();
        if (lifecycle == Lifecycle.READY) return;
        lifecycle = Lifecycle.READY;
        List<Registration> registrations = List.copyOf(pendingRegistrations);
        pendingRegistrations.clear();
        for (Registration registration : registrations) {
            registration.apply(backend);
        }
        for (RuntimeResourcePack pack : resourcePacks.values()) {
            loadResourcePack(pack);
        }
    }

    public synchronized void addResourcePack(RuntimeResourcePack pack) {
        requireOpen();
        Objects.requireNonNull(pack, "pack");
        RuntimeResourcePack previous = resourcePacks.putIfAbsent(pack.identifier(), pack);
        if (previous != null) {
            throw new IllegalArgumentException("Resource pack identifier is already registered: " + pack.identifier());
        }
        if (lifecycle == Lifecycle.READY) loadResourcePack(pack);
    }

    /** Removes an active provider or cancels a queued pack before readiness. */
    public synchronized boolean removeResourcePack(String identifier) {
        requireOpen();
        RuntimeResourcePack pack = resourcePacks.remove(requireIdentifier(identifier));
        if (pack == null) return false;
        if (pack.isLoaded()) {
            backend.removeResourcePack(pack);
            pack.markUnloaded();
        }
        return true;
    }

    public synchronized boolean isRegistryReady() {
        return lifecycle == Lifecycle.READY;
    }

    public synchronized int pendingRegistrationCount() {
        return pendingRegistrations.size();
    }

    public synchronized Lifecycle lifecycle() {
        return lifecycle;
    }

    @Override
    public synchronized void close() {
        if (lifecycle == Lifecycle.CLOSED) return;
        for (RuntimeResourcePack pack : resourcePacks.values()) {
            if (pack.isLoaded()) {
                backend.removeResourcePack(pack);
                pack.markUnloaded();
            }
        }
        resourcePacks.clear();
        pendingRegistrations.clear();
        lifecycle = Lifecycle.CLOSED;
    }

    private void register(RegistryKind kind, String identifier, Object value) {
        requireOpen();
        String checkedIdentifier = requireIdentifier(identifier);
        Objects.requireNonNull(value, kind.name().toLowerCase() + " value");
        Set<String> identifiers = identifiers(kind);
        if (!identifiers.add(checkedIdentifier)) {
            throw new IllegalArgumentException(kind.displayName + " identifier is already registered: " + checkedIdentifier);
        }
        Registration registration = new Registration(kind, checkedIdentifier, value);
        if (lifecycle == Lifecycle.READY) registration.apply(backend);
        else pendingRegistrations.add(registration);
    }

    private Set<String> identifiers(RegistryKind kind) {
        return switch (kind) {
            case BLOCK -> blockIdentifiers;
            case ITEM -> itemIdentifiers;
            case ENTITY -> entityIdentifiers;
        };
    }

    private void loadResourcePack(RuntimeResourcePack pack) {
        backend.addResourcePack(pack);
        pack.markLoaded();
    }

    private void requireOpen() {
        if (lifecycle == Lifecycle.CLOSED) throw new IllegalStateException("Fabric runtime services are closed");
    }

    private static String requireIdentifier(String identifier) {
        if (identifier == null || identifier.isBlank()) throw new IllegalArgumentException("Identifier must be non-blank");
        return identifier;
    }

    public enum Lifecycle { WAITING_FOR_REGISTRIES, READY, CLOSED }

    /** Game-classloader bridge for the Fabric Registry and resource-pack APIs. */
    public interface RegistryBackend {
        void registerBlock(String identifier, Object block);
        void registerItem(String identifier, Object item);
        void registerEntity(String identifier, Object entity);
        void addResourcePack(RuntimeResourcePack pack);
        void removeResourcePack(RuntimeResourcePack pack);
    }

    private enum RegistryKind {
        BLOCK("Block"), ITEM("Item"), ENTITY("Entity");
        private final String displayName;
        RegistryKind(String displayName) { this.displayName = displayName; }
    }

    private record Registration(RegistryKind kind, String identifier, Object value) {
        private void apply(RegistryBackend backend) {
            switch (kind) {
                case BLOCK -> backend.registerBlock(identifier, value);
                case ITEM -> backend.registerItem(identifier, value);
                case ENTITY -> backend.registerEntity(identifier, value);
            }
        }
    }
}
