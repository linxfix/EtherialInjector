package etherial.injector.agent;

import java.io.*;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.JarFile;
import java.util.regex.*;
import java.util.concurrent.*;
import org.objectweb.asm.*;

final class RuntimeMixinLoaderV10 {
    private RuntimeMixinLoaderV10() {}

    static String load(Instrumentation instrumentation, Path configFile) throws Exception {
        throw new IllegalArgumentException("Select the complete Fabric mod JAR, not a standalone JSON file");
    }

    static String loadFabricMod(Instrumentation instrumentation, Path modJar) throws Exception {
        if (!java.nio.file.Files.isRegularFile(modJar)) throw new IllegalArgumentException("Mod JAR not found: " + modJar);
        String metadata;
        try (JarFile jar = new JarFile(modJar.toFile())) {
            var entry = jar.getJarEntry("fabric.mod.json");
            if (entry == null) throw new IllegalArgumentException("This is not a Fabric mod JAR (fabric.mod.json is missing)");
            try (var input = jar.getInputStream(entry)) { metadata = new String(input.readAllBytes(), StandardCharsets.UTF_8); }
        }
        List<String> configs = stringsField(metadata, "mixins");
        if (configs.isEmpty()) throw new IllegalArgumentException("Fabric mod has no Mixin config listed in fabric.mod.json");
        ClassLoader gameLoader = findGameClassLoader(instrumentation);
        if (gameLoader == null) throw new IllegalStateException("Fabric game classloader was not found in the running process");
        var addUrl = gameLoader.getClass().getMethod("addUrlFwd", java.net.URL.class);
        addUrl.setAccessible(true);
        addUrl.invoke(gameLoader, modJar.toUri().toURL());
        Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", true, gameLoader);
        Set<String> targets = new LinkedHashSet<>();
        for (String config : configs) {
            try (InputStream input = gameLoader.getResourceAsStream(config)) {
                if (input == null) throw new IllegalStateException("Mixin config not found inside mod JAR: " + config);
                String contents = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                String pkg = stringField(contents, "package");
                for (String side : List.of("mixins", "client", "server")) {
                    for (String mixin : stringsField(contents, side)) {
                        String classResource = (pkg + "." + mixin).replace('.', '/') + ".class";
                        try (InputStream mixinBytes = gameLoader.getResourceAsStream(classResource)) {
                            if (mixinBytes == null) throw new IllegalStateException("Mixin class not found inside mod JAR: " + classResource);
                            new ClassReader(mixinBytes).accept(new ClassVisitor(Opcodes.ASM9) {
                                @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                                    if (!descriptor.equals("Lorg/spongepowered/asm/mixin/Mixin;")) return null;
                                    return new AnnotationVisitor(Opcodes.ASM9) {
                                        @Override public AnnotationVisitor visitArray(String name) {
                                            return new AnnotationVisitor(Opcodes.ASM9) {
                                                @Override public void visit(String key, Object value) {
                                                    if (value instanceof Type targetType && targetType.getSort() == Type.OBJECT) targets.add(targetType.getClassName());
                                                    else if (value instanceof String targetName) targets.add(targetName.replace('/', '.'));
                                                }
                                            };
                                        }
                                    };
                                }
                            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                        }
                    }
                }
            }
        }
        String result = onClientThread(instrumentation, gameLoader, () -> {
            for (String config : configs) mixins.getMethod("addConfiguration", String.class).invoke(null, config);
            return DynamicMixinTransformerV10.reapply(instrumentation, gameLoader, targets);
        });
        String name = stringField(metadata, "name");
        if (name.isBlank()) name = stringField(metadata, "id");
        return "Mod loaded: " + (name.isBlank() ? modJar.getFileName() : name) + ". " + result + " [configs=" + configs + ", targets=" + targets + "]";
    }

    private static ClassLoader findGameClassLoader(Instrumentation instrumentation) {
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (type.getName().equals("net.minecraft.class_310") || type.getName().equals("net.minecraft.client.MinecraftClient")) return type.getClassLoader();
        }
        return null;
    }

    private static String onClientThread(Instrumentation instrumentation, ClassLoader loader, Callable<String> action) throws Exception {
        Class<?> clientType = null;
        for (Class<?> type : instrumentation.getAllLoadedClasses()) if (type.getName().equals("net.minecraft.class_310") || type.getName().equals("net.minecraft.client.MinecraftClient")) { clientType = type; break; }
        if (clientType == null) throw new IllegalStateException("MinecraftClient is not loaded");
        final Class<?> mc = clientType;
        Method instanceMethod = Arrays.stream(mc.getDeclaredMethods()).filter(method -> Modifier.isStatic(method.getModifiers()) && method.getParameterCount() == 0 && method.getReturnType() == mc).findFirst().orElseThrow();
        instanceMethod.setAccessible(true);
        Object client = instanceMethod.invoke(null);
        Method execute = Arrays.stream(mc.getMethods()).filter(method -> method.getParameterCount() == 1 && method.getParameterTypes()[0] == Runnable.class && method.getReturnType() == void.class).findFirst().orElse(null);
        if (execute == null) throw new IllegalStateException("Cannot schedule work on the Minecraft render thread");
        CompletableFuture<String> result = new CompletableFuture<>();
        execute.invoke(client, (Runnable) () -> {
            try { result.complete(action.call()); }
            catch (Throwable error) { result.completeExceptionally(error); }
        });
        try { return result.get(25, TimeUnit.SECONDS); }
        catch (ExecutionException error) { Throwable cause = error.getCause(); if (cause instanceof Exception exception) throw exception; throw new IllegalStateException(cause); }
        catch (TimeoutException error) { throw new IllegalStateException("Timed out waiting for Minecraft render thread", error); }
    }

    private static String stringField(String json, String key) {
        Matcher matcher = Pattern.compile("\\\"" + Pattern.quote(key) + "\\\"\\s*:\\s*\\\"([^\\\"]*)\\\"").matcher(json);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static List<String> stringsField(String json, String key) {
        Matcher field = Pattern.compile("\\\"" + Pattern.quote(key) + "\\\"\\s*:\\s*(\\\"([^\\\"]*)\\\"|\\[([^\\]]*)\\])").matcher(json);
        if (!field.find()) return List.of();
        String values = field.group(2) != null ? field.group(2) : field.group(3);
        Matcher string = Pattern.compile("\\\"([^\\\"]+)\\\"").matcher(values);
        List<String> result = new ArrayList<>();
        while (string.find()) result.add(string.group(1));
        if (result.isEmpty() && field.group(2) != null) result.add(field.group(2));
        return result;
    }
}








