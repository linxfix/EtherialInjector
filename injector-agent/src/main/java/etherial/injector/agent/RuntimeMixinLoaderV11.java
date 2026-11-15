package etherial.injector.agent;

import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;

/** Loads Fabric metadata into the game-owned Mixin runtime for the existing V11 command. */
final class RuntimeMixinLoaderV11 {
    private RuntimeMixinLoaderV11() {}

    static String loadFabricMod(Instrumentation instrumentation, Path jarPath) throws Exception {
        if (!Files.isRegularFile(jarPath)) throw new IllegalArgumentException("Mod JAR not found: " + jarPath);
        ClassLoader gameLoader = findGameLoader(instrumentation);
        if (gameLoader == null) throw new IllegalStateException("Fabric game classloader was not found");

        FabricRuntimeMetadata metadata = FabricRuntimeMetadata.read(jarPath);
        var addUrl = gameLoader.getClass().getMethod("addUrlFwd", java.net.URL.class);
        addUrl.setAccessible(true);
        addUrl.invoke(gameLoader, jarPath.toUri().toURL());

        MixinRuntimeBootstrap bootstrap = new MixinRuntimeBootstrap();
        bootstrap.install(instrumentation, gameLoader, jarPath);
        for (String config : metadata.mixinConfigs()) bootstrap.registerConfig(config);
        int entrypointCount = new EntrypointRuntime(metadata).loadEntrypoints(gameLoader).size();
        return "Fabric Mixin runtime registered " + metadata.mixinConfigs().size() + " config(s), "
                + metadata.refmaps().size() + " refmap(s), " + metadata.plugins().size() + " plugin(s), and "
                + entrypointCount + " common/client entrypoint(s)";
    }

    private static ClassLoader findGameLoader(Instrumentation instrumentation) {
        return Arrays.stream(instrumentation.getAllLoadedClasses())
                .filter(type -> type.getName().equals("net.minecraft.class_310") || type.getName().equals("net.minecraft.client.MinecraftClient"))
                .map(Class::getClassLoader)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }
}
