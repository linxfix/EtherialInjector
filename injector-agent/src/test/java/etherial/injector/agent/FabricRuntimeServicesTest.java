package etherial.injector.agent;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class FabricRuntimeServicesTest {
    @Test
    void defersAllRegistryOperationsUntilFabricRegistriesAreReady() {
        RecordingBackend backend = new RecordingBackend();
        FabricRuntimeServices services = new FabricRuntimeServices(backend);

        services.registerBlock("example:deferred_block", "block");
        services.registerItem("example:deferred_item", "item");
        services.registerEntity("example:deferred_entity", "entity");

        assertTrue(backend.operations.isEmpty());
        assertEquals(3, services.pendingRegistrationCount());

        services.markRegistryReady();

        assertEquals(List.of(
                "block:example:deferred_block=block",
                "item:example:deferred_item=item",
                "entity:example:deferred_entity=entity"), backend.operations);
        assertEquals(0, services.pendingRegistrationCount());
        assertTrue(services.isRegistryReady());
    }

    @Test
    void rejectsDuplicateIdentifiersWithinTheSameFabricRegistryBeforeReadiness() {
        FabricRuntimeServices services = new FabricRuntimeServices(new RecordingBackend());

        services.registerItem("example:duplicate", "first");

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> services.registerItem("example:duplicate", "second"));

        assertTrue(error.getMessage().contains("example:duplicate"));
    }

    @Test
    void registersImmediatelyAfterReadinessAndRejectsRegistrationAfterShutdown() {
        RecordingBackend backend = new RecordingBackend();
        FabricRuntimeServices services = new FabricRuntimeServices(backend);
        services.markRegistryReady();

        services.registerBlock("example:ready_block", "block");
        services.close();

        assertEquals(List.of("block:example:ready_block=block"), backend.operations);
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> services.registerEntity("example:after_close", "entity"));
        assertTrue(error.getMessage().contains("closed"));
    }

    @Test
    void loadsAndUnloadsResourcePacksAtTheRegistryLifecycleBoundary() {
        RecordingBackend backend = new RecordingBackend();
        FabricRuntimeServices services = new FabricRuntimeServices(backend);
        RuntimeResourcePack pack = new RuntimeResourcePack("example:assets", Path.of("assets.zip"));

        services.addResourcePack(pack);
        assertTrue(backend.operations.isEmpty());

        services.markRegistryReady();
        assertEquals(List.of("pack+:example:assets"), backend.operations);
        assertTrue(pack.isLoaded());

        assertTrue(services.removeResourcePack("example:assets"));
        assertEquals(List.of("pack+:example:assets", "pack-:example:assets"), backend.operations);
        assertFalse(pack.isLoaded());
        assertFalse(services.removeResourcePack("example:assets"));
        assertDoesNotThrow(services::close);
    }

    private static final class RecordingBackend implements FabricRuntimeServices.RegistryBackend {
        private final List<String> operations = new ArrayList<>();

        @Override public void registerBlock(String identifier, Object block) { operations.add("block:" + identifier + "=" + block); }
        @Override public void registerItem(String identifier, Object item) { operations.add("item:" + identifier + "=" + item); }
        @Override public void registerEntity(String identifier, Object entity) { operations.add("entity:" + identifier + "=" + entity); }
        @Override public void addResourcePack(RuntimeResourcePack pack) { operations.add("pack+:" + pack.identifier()); }
        @Override public void removeResourcePack(RuntimeResourcePack pack) { operations.add("pack-:" + pack.identifier()); }
    }
}
