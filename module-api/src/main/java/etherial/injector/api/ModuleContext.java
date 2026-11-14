package etherial.injector.api;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;
public final class ModuleContext {
    private final Consumer<String> logger;
    private final ConcurrentMap<String, AutoCloseable> handlers = new ConcurrentHashMap<>();
    public ModuleContext(Consumer<String> logger) { this.logger = Objects.requireNonNull(logger); }
    public void log(String message) { logger.accept(message); }
    public void registerHandler(String id, AutoCloseable handler) {
        if (handlers.putIfAbsent(id, handler) != null) throw new IllegalArgumentException("Handler already registered: " + id);
    }
    public void unregisterAll() throws Exception {
        Exception failure = null;
        for (var entry : handlers.entrySet()) if (handlers.remove(entry.getKey(), entry.getValue())) {
            try { entry.getValue().close(); } catch (Exception e) { if (failure == null) failure = e; else failure.addSuppressed(e); }
        }
        if (failure != null) throw failure;
    }
}
