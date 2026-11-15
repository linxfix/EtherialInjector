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
    @Test void readinessRetryDoesNotReloadPreviouslyActivatedPacks() {
        RecordingBackend backend = new RecordingBackend() {
            boolean fail = true;
            @Override public void addResourcePack(RuntimeResourcePack pack) {
                if (pack.identifier().equals("second") && fail) { fail = false; throw new IllegalStateException("retry"); }
                super.addResourcePack(pack);
            }
        };
        var services = new FabricRuntimeServices(backend);
        services.addResourcePack(new RuntimeResourcePack("first", Path.of("first.zip")));
        services.addResourcePack(new RuntimeResourcePack("second", Path.of("second.zip")));
        assertThrows(IllegalStateException.class, services::markRegistryReady);
        services.markRegistryReady();
        assertEquals(1, backend.operations.stream().filter("pack+:first"::equals).count());
    }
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

    @Test
    void keepsUnappliedRegistrationsAndRetriesAfterBackendFailure() {
        FailingBackend backend = new FailingBackend();
        FabricRuntimeServices services = new FabricRuntimeServices(backend);
        services.registerBlock("example:first", "first");
        services.registerItem("example:second", "second");
        backend.failItemOnce = true;

        assertThrows(IllegalStateException.class, services::markRegistryReady);

        assertFalse(services.isRegistryReady());
        assertEquals(1, services.pendingRegistrationCount());
        assertThrows(IllegalArgumentException.class,
                () -> services.registerBlock("example:first", "duplicate"));

        services.markRegistryReady();

        assertTrue(services.isRegistryReady());
        assertEquals(0, services.pendingRegistrationCount());
        assertEquals(List.of("block:example:first=first", "item:example:second=second"), backend.operations);
    }

    @Test
    void rollsBackResourcePackAfterReadyTimeLoadFailureAndAllowsRetry() {
        FailingBackend backend = new FailingBackend();
        FabricRuntimeServices services = new FabricRuntimeServices(backend);
        services.markRegistryReady();
        RuntimeResourcePack failedPack = new RuntimeResourcePack("example:assets", Path.of("assets.zip"));
        backend.failPackOnce = true;

        assertThrows(IllegalStateException.class, () -> services.addResourcePack(failedPack));

        assertFalse(failedPack.isLoaded());
        assertFalse(services.removeResourcePack("example:assets"));
        RuntimeResourcePack retry = new RuntimeResourcePack("example:assets", Path.of("assets.zip"));
        assertDoesNotThrow(() -> services.addResourcePack(retry));
        assertTrue(retry.isLoaded());
        assertTrue(services.removeResourcePack("example:assets"));
        assertFalse(retry.isLoaded());
    }

    @Test
    void retainsQueuedPackAndRetriesAfterReadinessLoadFailure() {
        FailingBackend backend = new FailingBackend();
        FabricRuntimeServices services = new FabricRuntimeServices(backend);
        RuntimeResourcePack pack = new RuntimeResourcePack("example:assets", Path.of("assets.zip"));
        services.addResourcePack(pack);
        backend.failPackOnce = true;

        assertThrows(IllegalStateException.class, services::markRegistryReady);

        assertFalse(services.isRegistryReady());
        assertFalse(pack.isLoaded());
        services.markRegistryReady();
        assertTrue(services.isRegistryReady());
        assertTrue(pack.isLoaded());
        assertTrue(services.removeResourcePack("example:assets"));
        assertDoesNotThrow(services::close);
    }

    @Test
    void keepsLoadedPackTrackedWhenRemovalFailsSoCloseCanRetry() {
        FailingBackend backend = new FailingBackend();
        FabricRuntimeServices services = new FabricRuntimeServices(backend);
        services.markRegistryReady();
        RuntimeResourcePack pack = new RuntimeResourcePack("example:assets", Path.of("assets.zip"));
        services.addResourcePack(pack);
        backend.failRemoveOnce = true;

        assertThrows(IllegalStateException.class, () -> services.removeResourcePack("example:assets"));

        assertTrue(pack.isLoaded());
        assertThrows(IllegalArgumentException.class, () -> services.addResourcePack(
                new RuntimeResourcePack("example:assets", Path.of("replacement.zip"))));
        assertDoesNotThrow(services::close);
        assertFalse(pack.isLoaded());
        assertEquals(FabricRuntimeServices.Lifecycle.CLOSED, services.lifecycle());
    }

    private static class RecordingBackend implements FabricRuntimeServices.RegistryBackend {
        protected final List<String> operations = new ArrayList<>();

        @Override public void registerBlock(String identifier, Object block) { operations.add("block:" + identifier + "=" + block); }
        @Override public void registerItem(String identifier, Object item) { operations.add("item:" + identifier + "=" + item); }
        @Override public void registerEntity(String identifier, Object entity) { operations.add("entity:" + identifier + "=" + entity); }
        @Override public void addResourcePack(RuntimeResourcePack pack) { operations.add("pack+:" + pack.identifier()); }
        @Override public void removeResourcePack(RuntimeResourcePack pack) { operations.add("pack-:" + pack.identifier()); }
    }

    private static final class FailingBackend extends RecordingBackend {
        private boolean failItemOnce;
        private boolean failPackOnce;
        private boolean failRemoveOnce;

        @Override public void registerItem(String identifier, Object item) {
            if (failItemOnce) {
                failItemOnce = false;
                throw new IllegalStateException("item registration failed");
            }
            super.registerItem(identifier, item);
        }

        @Override public void addResourcePack(RuntimeResourcePack pack) {
            if (failPackOnce) {
                failPackOnce = false;
                operations.add("pack+:" + pack.identifier());
                throw new IllegalStateException("pack load failed");
            }
            super.addResourcePack(pack);
        }

        @Override public void removeResourcePack(RuntimeResourcePack pack) {
            if (failRemoveOnce) {
                failRemoveOnce = false;
                throw new IllegalStateException("pack removal failed");
            }
            super.removeResourcePack(pack);
        }
    }
}
