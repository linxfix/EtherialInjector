package etherial.injector.agent;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Explicit version-specific adapter boundary. No guessed Minecraft mappings. */
public final class GameFabricRuntime {
    private static final Map<ClassLoader, GameFabricRuntime> SESSIONS = new IdentityHashMap<>();
    private final Object adapter;
    private final Map<String, Method> methods = new java.util.HashMap<>();
    private final FabricRuntimeServices services;
    private final String environment;
    private volatile String failure = "";
    private boolean subscribed;

    private GameFabricRuntime(ClassLoader loader) {
        String name = System.getProperty("etherial.fabric.adapter", "etherial.fabric.EtherialRuntimeAdapter");
        try {
            Class<?> type = Class.forName(name, false, loader);
            if (type.getClassLoader() != loader) throw new IllegalStateException("Adapter must be defined by the game loader");
            method(type, "environment", String.class);
            method(type, "execute", void.class, Runnable.class);
            method(type, "onRegistriesReady", void.class, Runnable.class);
            for (String kind : new String[]{"Block", "Item", "Entity"}) method(type, "register" + kind, void.class, String.class, Object.class);
            method(type, "addResourcePack", void.class, String.class, Path.class);
            method(type, "removeResourcePack", void.class, String.class);
            method(type, "close", void.class);
            adapter = type.getConstructor().newInstance();
            environment = (String) call("environment");
            if (!environment.equals("client") && !environment.equals("server")) throw new IllegalStateException("Invalid adapter environment: " + environment);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            throw new IllegalStateException("Fabric backend unavailable: install a version-specific runtime adapter in the game loader "
                    + "and set -Detherial.fabric.adapter=<adapter class>. Required contract: docs/runtime-adapter.md. "
                    + "Real Minecraft/Fabric registries and resource reloads cannot be provided without that adapter. "
                    + "Adapter construction may have side effects. Cause: " + error, error);
        }
        services = new FabricRuntimeServices(new FabricRuntimeServices.RegistryBackend() {
            public void registerBlock(String id, Object value) { call("registerBlock", id, value); }
            public void registerItem(String id, Object value) { call("registerItem", id, value); }
            public void registerEntity(String id, Object value) { call("registerEntity", id, value); }
            public void addResourcePack(RuntimeResourcePack pack) { call("addResourcePack", pack.identifier(), pack.path()); }
            public void removeResourcePack(RuntimeResourcePack pack) { call("removeResourcePack", pack.identifier()); }
        });
    }

    private void method(Class<?> type, String name, Class<?> result, Class<?>... arguments) throws NoSuchMethodException {
        Method method = type.getMethod(name, arguments);
        if (method.getReturnType() != result || java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
            throw new NoSuchMethodException("Expected public instance " + result.getSimpleName() + " " + name);
        }
        methods.put(name, method);
    }

    private Object call(String name, Object... args) {
        try { return methods.get(name).invoke(adapter, args); }
        catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof Error fatal) throw fatal;
            throw new IllegalStateException("Fabric adapter " + name + " failed: " + cause, cause);
        } catch (ReflectiveOperationException error) { throw new IllegalStateException("Fabric adapter " + name + " is inaccessible", error); }
    }

    static synchronized GameFabricRuntime connect(ClassLoader loader) {
        GameFabricRuntime existing = SESSIONS.get(loader);
        if (existing != null) {
            if (!existing.subscribed) throw new IllegalStateException("Fabric readiness subscription previously failed; callback effects may persist; restart required. " + existing.diagnostics());
            if (existing.services.lifecycle() == FabricRuntimeServices.Lifecycle.CLOSED) throw new IllegalStateException("Fabric runtime is closed; restart required");
            return existing;
        }
        GameFabricRuntime created = new GameFabricRuntime(loader);
        // Retain even a failed subscription: it may have installed a callback already.
        SESSIONS.put(loader, created);
        try {
            created.call("onRegistriesReady", (Runnable) () -> created.execute(created.services::markRegistryReady));
            created.subscribed = true;
        }
        catch (RuntimeException | Error error) { created.failure = error.toString(); throw error; }
        return created;
    }

    /** Adapter execute must finish the action on the game thread before returning. */
    public void execute(Runnable action) {
        AtomicBoolean active = new AtomicBoolean(true), invoked = new AtomicBoolean(), completed = new AtomicBoolean();
        Throwable[] thrown = {null};
        try {
            call("execute", (Runnable) () -> {
                if (!active.get() || !invoked.compareAndSet(false, true)) return;
                ClassLoader previous = Thread.currentThread().getContextClassLoader();
                try {
                    Thread.currentThread().setContextClassLoader(adapter.getClass().getClassLoader());
                    FabricRuntimeServices.withCurrent(services, action);
                }
                catch (RuntimeException | Error error) { thrown[0] = error; }
                finally { Thread.currentThread().setContextClassLoader(previous); completed.set(true); }
            });
            if (!completed.get()) throw new IllegalStateException("Fabric adapter execute must synchronously finish game-thread work before returning");
            if (thrown[0] instanceof Error error) throw error;
            if (thrown[0] != null) throw (RuntimeException) thrown[0];
        } catch (RuntimeException | Error error) {
            failure = error.toString();
            System.err.println("[ETHERIAL] Fabric lifecycle failed: " + failure);
            throw error;
        } finally { active.set(false); }
    }

    public FabricRuntimeServices services() { return services; }
    public String environment() { return environment; }
    public String diagnostics() { return "backend=" + adapter.getClass().getName() + ", lifecycle=" + services.lifecycle()
            + ", pending=" + services.pendingRegistrationCount() + (failure.isEmpty() ? "" : ", lastFailure=" + failure); }

    static String command(String command, String payload, Instrumentation inst) {
        ClassLoader loader = RuntimeMixinLoaderV11.findGameLoader(inst);
        if (loader == null) throw new IllegalStateException("Fabric game classloader was not found; start a real Fabric client/server with the runtime adapter");
        GameFabricRuntime runtime;
        synchronized (GameFabricRuntime.class) { runtime = SESSIONS.get(loader); }
        if (runtime == null) throw new IllegalStateException("No Fabric runtime session; run LOAD_FULL_RUNTIME with the game-owned adapter first");
        GameFabricRuntime session = runtime;
        if (command.equals("FABRIC_DIAGNOSTICS")) return session.diagnostics();
        String[] result = {""};
        session.execute(() -> {
            switch (command) {
                case "ADD_RESOURCE_PACK" -> {
                    String[] parts = payload.split("\\|", 2);
                    if (parts.length != 2) throw new IllegalArgumentException("ADD_RESOURCE_PACK payload: identifier|absolute pack path");
                    Path path = Path.of(parts[1]);
                    if (!path.isAbsolute() || !Files.exists(path)) throw new IllegalArgumentException("Resource pack path must exist and be absolute: " + path);
                    session.services.addResourcePack(new RuntimeResourcePack(parts[0], path));
                    result[0] = "Resource pack " + parts[0] + ": " + session.diagnostics();
                }
                case "REMOVE_RESOURCE_PACK" -> result[0] = "Resource pack removed: " + session.services.removeResourcePack(payload);
                case "CLOSE_FABRIC_RUNTIME" -> {
                    session.services.close();
                    session.call("close");
                    result[0] = "Fabric runtime closed; registry entries remain until restart";
                }
                default -> throw new IllegalArgumentException("Unknown Fabric runtime command: " + command);
            }
        });
        return result[0];
    }
}
