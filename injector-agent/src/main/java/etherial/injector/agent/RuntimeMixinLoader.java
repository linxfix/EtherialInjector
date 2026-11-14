package etherial.injector.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarFile;

final class RuntimeMixinLoader {
    private static final ObjectMapper JSON = new ObjectMapper();
    private RuntimeMixinLoader() {}

    static String load(Instrumentation instrumentation, Path configFile) throws Exception {
        if (!java.nio.file.Files.isRegularFile(configFile)) throw new IllegalArgumentException("Mixin config not found: " + configFile);
        JsonNode config;
        try (var input = java.nio.file.Files.newInputStream(configFile)) { config = JSON.readTree(input); }
        String packageName = config.path("package").asText("");
        Set<String> targets = new LinkedHashSet<>();
        for (String key : List.of("mixins", "client", "server")) {
            JsonNode list = config.path(key);
            if (list.isArray()) list.forEach(item -> targets.add(packageName + "." + item.asText()));
        }
        Set<String> loaded = new HashSet<>();
        for (Class<?> type : instrumentation.getAllLoadedClasses()) loaded.add(type.getName());
        List<String> alreadyLoaded = targets.stream().filter(loaded::contains).toList();
        if (!alreadyLoaded.isEmpty()) throw new IllegalStateException("Cannot apply Mixin to classes already loaded: " + String.join(", ", alreadyLoaded) + ". Restart Minecraft with this Mixin config enabled.");
        String resource = configFile.getFileName().toString();
        try {
            ClassLoader targetLoader = Thread.currentThread().getContextClassLoader();
            if (targetLoader.getResource(resource) == null) throw new IllegalStateException("Mixin config is not on the Fabric classpath. Put the Mixin config and its classes in a Fabric mod JAR.");
            Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", true, targetLoader);
            mixins.getMethod("addConfiguration", String.class).invoke(null, resource);
            return "Mixin config registered for future class loads. Targets: " + targets.size();
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Fabric Mixin is not present in the target process", e);
        }
    }

    static String loadFabricMod(Instrumentation instrumentation, Path modJar) throws Exception {
        if (!java.nio.file.Files.isRegularFile(modJar)) throw new IllegalArgumentException("Mod JAR not found: " + modJar);
        JsonNode metadata;
        try (JarFile jar = new JarFile(modJar.toFile())) {
            var entry = jar.getJarEntry("fabric.mod.json");
            if (entry == null) throw new IllegalArgumentException("This is not a Fabric mod JAR (fabric.mod.json is missing)");
            try (var input = jar.getInputStream(entry)) { metadata = JSON.readTree(input); }
        }
        JsonNode mixinConfigs = metadata.path("mixins");
        List<String> configs = new ArrayList<>();
        if (mixinConfigs.isTextual()) configs.add(mixinConfigs.asText());
        else if (mixinConfigs.isArray()) for (JsonNode item : mixinConfigs) configs.add(item.isTextual() ? item.asText() : item.path("config").asText());
        configs.removeIf(String::isBlank);
        if (configs.isEmpty()) throw new IllegalArgumentException("Fabric mod has no Mixin config listed in fabric.mod.json");

        ClassLoader gameLoader = findGameClassLoader(instrumentation);
        if (gameLoader == null) throw new IllegalStateException("Fabric game classloader was not found in the running process");
        if (!gameLoader.getClass().getName().endsWith("KnotClassLoader")) throw new IllegalStateException("Unsupported Fabric classloader: " + gameLoader.getClass().getName());
        var addUrl = gameLoader.getClass().getMethod("addUrlFwd", java.net.URL.class);
        addUrl.setAccessible(true);
        addUrl.invoke(gameLoader, modJar.toUri().toURL());
        Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", true, gameLoader);
        Class<?> mixinAnnotation = Class.forName("org.spongepowered.asm.mixin.Mixin", true, gameLoader);
        Set<String> targets = new LinkedHashSet<>();
        for (String config : configs) {
            if (gameLoader.getResource(config) == null) throw new IllegalStateException("Mixin config not found inside mod JAR: " + config);
            JsonNode mixinConfig;
            try (var input = gameLoader.getResourceAsStream(config)) { mixinConfig = JSON.readTree(input); }
            String pkg = mixinConfig.path("package").asText("");
            for (String side : List.of("mixins", "client", "server")) {
                JsonNode entries = mixinConfig.path(side);
                if (!entries.isArray()) continue;
                for (JsonNode entry : entries) {
                    String mixinName = entry.isTextual() ? entry.asText() : entry.path("config").asText();
                    if (mixinName.isBlank()) continue;
                    String className = pkg + "." + mixinName;
                    Class<?> mixinClass = Class.forName(className, false, gameLoader);
                    Object annotation = mixinClass.getAnnotation((Class) mixinAnnotation);
                    if (annotation == null) continue;
                    for (Object target : (Class<?>[]) mixinAnnotation.getMethod("value").invoke(annotation)) {
                        targets.add(((Class<?>) target).getName());
                    }
                    for (String target : (String[]) mixinAnnotation.getMethod("targets").invoke(annotation)) {
                        targets.add(target.replace('/', '.'));
                    }
                }
            }
        }
        for (String config : configs) {
            mixins.getMethod("addConfiguration", String.class).invoke(null, config);
        }
        String result = DynamicMixinTransformer.reapply(instrumentation, gameLoader, targets);
        return "Mod injected into live Fabric classpath: " + metadata.path("name").asText(metadata.path("id").asText(modJar.getFileName().toString())) + ". " + result;
    }

    private static ClassLoader findGameClassLoader(Instrumentation instrumentation) {
        return Arrays.stream(instrumentation.getAllLoadedClasses())
            .filter(type -> type.getName().equals("net.minecraft.class_310") || type.getName().equals("net.minecraft.client.MinecraftClient"))
            .map(Class::getClassLoader).filter(Objects::nonNull).findFirst().orElse(null);
    }
}
