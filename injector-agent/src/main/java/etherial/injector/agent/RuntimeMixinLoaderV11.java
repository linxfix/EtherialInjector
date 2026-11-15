package etherial.injector.agent;

import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.ArrayList;
import java.util.Set;
import java.util.stream.Collectors;

/** Loads Fabric metadata into the game-owned Mixin runtime for the existing V11 command. */
final class RuntimeMixinLoaderV11 {
    private RuntimeMixinLoaderV11() {}

    static String loadFabricMod(Instrumentation instrumentation, Path jarPath) throws Exception {
        if (!Files.isRegularFile(jarPath)) throw new IllegalArgumentException("Mod JAR not found: " + jarPath);
        ClassLoader gameLoader = findGameLoader(instrumentation);
        if (gameLoader == null) throw new IllegalStateException("Fabric game classloader was not found");

        FabricRuntimeMetadata metadata = FabricRuntimeMetadata.read(jarPath);
        EntrypointRuntime entrypoints = new EntrypointRuntime(metadata);
        entrypoints.validateDefinitions();
        MixinCompatibilityRuntime runtime = new MixinCompatibilityRuntime();
        Set<String> loaded = Arrays.stream(instrumentation.getAllLoadedClasses()).map(Class::getName).collect(Collectors.toSet());
        for (String config : metadata.mixinConfigs()) {
            var diagnostics = runtime.validateJarConfig(jarPath, config, loaded);
            if (!diagnostics.unsupported().isEmpty()) throw new IllegalStateException("Mixin preflight rejected " + config
                    + ": " + String.join("; ", diagnostics.unsupported()) + ". No config registered or URL added; restart with the mod installed before target definition.");
        }
        // Resolve the append operation before any global engine/constructor side effects.
        var addUrl = gameLoader.getClass().getMethod("addUrlFwd", java.net.URL.class);
        addUrl.setAccessible(true);
        var registered = new ArrayList<String>();
        var constructed = new ArrayList<String>();
        String attempted = "addUrlFwd";
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        synchronized (gameLoader) {
            try {
                Thread.currentThread().setContextClassLoader(gameLoader);
                addUrl.invoke(gameLoader, jarPath.toUri().toURL());
                attempted = "engine initialization";
                runtime.install(instrumentation, gameLoader, jarPath);
                for (String config : metadata.mixinConfigs()) {
                    // Targets may have been loaded concurrently since preflight.
                    loaded = Arrays.stream(instrumentation.getAllLoadedClasses()).map(Class::getName).collect(Collectors.toSet());
                    var diagnostics = runtime.validateJarConfig(jarPath, config, loaded);
                    if (!diagnostics.unsupported().isEmpty()) throw new IllegalStateException(String.join("; ", diagnostics.unsupported()));
                    attempted = config;
                    runtime.registerConfig(config);
                    registered.add(config);
                }
                attempted = "entrypoint construction";
                boolean client = Arrays.stream(instrumentation.getAllLoadedClasses()).anyMatch(type -> type.getClassLoader() == gameLoader
                        && (type.getName().equals("net.minecraft.class_310") || type.getName().equals("net.minecraft.client.MinecraftClient")));
                int count = entrypoints.loadEntrypoints(gameLoader, client ? "client" : "server", constructed::add).size();
                return "Fabric Mixin runtime registered " + registered.size() + " config(s), "
                        + metadata.refmaps().size() + " refmap(s), " + metadata.plugins().size() + " plugin(s), and "
                        + count + " common/" + (client ? "client" : "server") + " entrypoint(s). Transaction report: registered="
                        + registered + ", constructed=" + constructed;
            } catch (Exception | LinkageError failure) {
                throw new IllegalStateException("Transaction report: registered=" + registered + ", attempted=" + attempted
                        + ", constructed=" + constructed + ". URL append, engine state, the failing operation and constructor side effects "
                        + "may persist; no safe Mixin unregister/classloader rollback exists. Do not retry blindly; restart with the mod installed. Cause: "
                        + failure.getMessage(), failure);
            } finally { Thread.currentThread().setContextClassLoader(previous); }
        }
    }

    static ClassLoader findGameLoader(Instrumentation instrumentation) {
        return Arrays.stream(instrumentation.getAllLoadedClasses())
                .filter(type -> type.getName().equals("net.minecraft.class_310") || type.getName().equals("net.minecraft.client.MinecraftClient")
                        || type.getName().equals("net.minecraft.server.MinecraftServer"))
                .map(Class::getClassLoader)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }
}
