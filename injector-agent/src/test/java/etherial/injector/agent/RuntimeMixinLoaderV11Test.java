package etherial.injector.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

class RuntimeMixinLoaderV11Test {
    @Test void missingBackendFailsBeforeAppendingModUrl() throws Exception {
        try (URLClassLoader game = newGame(false)) {
            int urls = game.getURLs().length;
            var error = assertThrows(IllegalStateException.class,
                    () -> FullRuntimeCommand.load(instrumentation(game), modJar()));
            assertTrue(error.getMessage().contains("etherial.fabric.adapter"), error.toString());
            assertEquals(urls, game.getURLs().length);
        }
    }

    @Test void fullRuntimeInvokesLifecycleAndResourcePackCommandsThroughGameAdapter() throws Exception {
        Path jar = jar(Map.of("fabric.mod.json", "{\"entrypoints\":{\"main\":[\"fake.Initializer\"]}}"));
        try (URLClassLoader game = newGame()) {
            var inst = instrumentation(game);
            String result = FullRuntimeCommand.load(inst, jar);
            assertTrue(result.contains("initialized=[fake.Initializer]"), result);
            assertEquals("main", Class.forName("fake.Initializer", true, game).getField("called").get(null));
            Path pack = Files.createTempDirectory("runtime-pack");
            assertTrue(AgentEntry.executeCommand("ADD_RESOURCE_PACK", "test:pack|" + pack, inst).contains("test:pack"));
            assertTrue(AgentEntry.executeCommand("REMOVE_RESOURCE_PACK", "test:pack", inst).contains("true"));
            AgentEntry.executeCommand("CLOSE_FABRIC_RUNTIME", "", inst);
            String events = Class.forName("etherial.fabric.EtherialRuntimeAdapter", true, game).getField("events").get(null).toString();
            assertTrue(events.contains("add:test:pack"), events);
            assertTrue(events.contains("remove:test:pack"), events);
        }
    }
    @Test void allFabricAliasesUseValidatedGameRuntime() throws Exception {
        try (URLClassLoader game = newGame()) {
            var inst = instrumentation(game);
            for (String command : new String[]{"LOAD_FABRIC_MOD", "LOAD_FABRIC_MOD_V11", "LOAD_FULL_RUNTIME"}) {
                assertTrue(AgentEntry.executeCommand(command, modJar().toString(), inst).contains("1 config"));
            }
        }
    }

    @Test void validatesEveryConfigBeforeAddingTheJarOrInitializingMixin() throws Exception {
        Path jar = jar(Map.of("fabric.mod.json", "{\"mixins\":[\"valid.json\",\"invalid.json\"]}",
                "valid.json", "{\"mixins\":[]}", "invalid.json", "{\"package\":\"missing\",\"mixins\":[\"Mixin\"]}"));
        try (URLClassLoader game = newGame()) {
            int urls = game.getURLs().length;
            var error = assertThrows(IllegalStateException.class, () -> RuntimeMixinLoaderV11.loadFabricMod(instrumentation(game), jar));
            assertTrue(error.getMessage().contains("bytecode"), error.toString());
            assertEquals(urls, game.getURLs().length);
        }
    }

    @Test void reportsPartialRegistrationAndDoesNotTryEntrypointsAfterEngineFailure() throws Exception {
        Path jar = jar(Map.of("fabric.mod.json", "{\"mixins\":[\"valid.json\",\"reject.json\"]}",
                "valid.json", "{}", "reject.json", "{}"));
        try (URLClassLoader game = newGame()) {
            var error = assertThrows(IllegalStateException.class, () -> FullRuntimeCommand.load(instrumentation(game), jar));
            assertTrue(error.getMessage().contains("registered=[valid.json]"), error.toString());
            assertTrue(error.getMessage().contains("attempted=reject.json"), error.toString());
            assertTrue(error.getMessage().contains("restart"), error.toString());
        }
    }

    @Test void preflightsUnsupportedEntrypointsBeforeRegistration() throws Exception {
        Path jar = jar(Map.of("fabric.mod.json", "{\"mixins\":\"valid.json\",\"entrypoints\":{\"server\":[{\"value\":\"Example\",\"adapter\":\"custom\"}]}}",
                "valid.json", "{}"));
        try (URLClassLoader game = newGame()) {
            int urls = game.getURLs().length;
            assertThrows(IllegalArgumentException.class, () -> RuntimeMixinLoaderV11.loadFabricMod(instrumentation(game), jar));
            assertEquals(urls, game.getURLs().length);
        }
    }

    static URLClassLoader newGame() throws Exception {
        return newGame(true);
    }

    static URLClassLoader newGame(boolean adapter) throws Exception {
        Path classes = gameClasses(adapter);
        return (URLClassLoader) Class.forName("fake.KnotClassLoader", true,
                new URLClassLoader(new URL[]{classes.toUri().toURL()}, ClassLoader.getPlatformClassLoader()))
                .getConstructor(URL[].class).newInstance((Object) new URL[]{classes.toUri().toURL()});
    }

    static Instrumentation instrumentation(ClassLoader game) throws Exception {
        Class<?> minecraft = Class.forName("net.minecraft.client.MinecraftClient", true, game);
        return (Instrumentation) Proxy.newProxyInstance(RuntimeMixinLoaderV11Test.class.getClassLoader(),
                new Class<?>[]{Instrumentation.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getAllLoadedClasses")) return new Class<?>[]{minecraft};
                    throw new AssertionError("Unexpected instrumentation call: " + method);
                });
    }

    static Path jar(Map<String, String> entries) throws IOException {
        Path jar = Files.createTempFile("integration-remediation", ".jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (var entry : entries.entrySet()) write(out, entry.getKey(), entry.getValue());
        }
        return jar;
    }
    @Test
    void registersFabricConfigThroughTheGameMixinRuntime() throws Exception {
        Path gameClasses = gameClasses();
        Path modJar = modJar();
        try (URLClassLoader game = (URLClassLoader) Class.forName("fake.KnotClassLoader", true,
                new URLClassLoader(new URL[] {gameClasses.toUri().toURL()}, ClassLoader.getPlatformClassLoader()))
                .getConstructor(URL[].class).newInstance((Object) new URL[] {gameClasses.toUri().toURL()})) {
            Class<?> minecraft = Class.forName("net.minecraft.client.MinecraftClient", true, game);
            Instrumentation instrumentation = (Instrumentation) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {Instrumentation.class}, (proxy, method, arguments) -> {
                        if (method.getName().equals("getAllLoadedClasses")) return new Class<?>[] {minecraft};
                        throw new AssertionError("Unexpected instrumentation call: " + method);
                    });

            String result = RuntimeMixinLoaderV11.loadFabricMod(instrumentation, modJar);

            assertTrue(result.contains("1 config"));
            Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", true, game);
            assertEquals("test.mixins.json", mixins.getField("config").get(null));
        }
    }

    @Test
    void preservesBothFabricModCommandNames() {
        assertTrue(AgentEntryV10.isFabricModCommand("LOAD_FABRIC_MOD_V11"));
        assertTrue(AgentEntryV10.isFabricModCommand("LOAD_FABRIC_MOD"));
    }

    private static Path gameClasses() throws IOException {
        return gameClasses(true);
    }

    private static Path gameClasses(boolean adapter) throws IOException {
        Path root = Files.createTempDirectory("v11-game");
        Map<String, String> sources = new java.util.HashMap<>(Map.of(
                "fake/Initializer.java", "package fake; public class Initializer { public static String called; public void onInitialize() { called = \"main\"; } }",
                "net/minecraft/client/MinecraftClient.java", "package net.minecraft.client; public class MinecraftClient {}",
                "org/spongepowered/asm/launch/MixinBootstrap.java", "package org.spongepowered.asm.launch; public final class MixinBootstrap { public static void init() {} }",
                "com/llamalad7/mixinextras/MixinExtrasBootstrap.java", "package com.llamalad7.mixinextras; public final class MixinExtrasBootstrap { public static void init() {} }",
                "org/spongepowered/asm/mixin/Mixins.java", "package org.spongepowered.asm.mixin; public final class Mixins { public static String config; public static void addConfiguration(String value) { if(value.equals(\"reject.json\")) throw new IllegalStateException(\"rejected\"); config = value; } public static java.util.Set<Object> getConfigs() { return java.util.Set.of(new Config(config)); } public record Config(String name) { public String getName() { return name; } } }",
                "fake/KnotClassLoader.java", "package fake; public class KnotClassLoader extends java.net.URLClassLoader { public KnotClassLoader(java.net.URL[] urls) { super(urls, ClassLoader.getPlatformClassLoader()); } public void addUrlFwd(java.net.URL url) { addURL(url); } }"));
        if (adapter) sources.put("etherial/fabric/EtherialRuntimeAdapter.java", """
                package etherial.fabric;
                public class EtherialRuntimeAdapter {
                    public static String events = "";
                    public String environment() { return "client"; }
                    public void execute(Runnable action) { action.run(); }
                    public void onRegistriesReady(Runnable callback) { callback.run(); }
                    public void registerBlock(String id, Object value) { events += "block:" + id + ";"; }
                    public void registerItem(String id, Object value) { events += "item:" + id + ";"; }
                    public void registerEntity(String id, Object value) { events += "entity:" + id + ";"; }
                    public void addResourcePack(String id, java.nio.file.Path path) { events += "add:" + id + ";"; }
                    public void removeResourcePack(String id) { events += "remove:" + id + ";"; }
                    public void close() { events += "close;"; }
                }
                """);
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = root.resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue(), StandardCharsets.UTF_8);
        }
        String[] arguments = Stream.concat(Stream.of("-d", root.toString()),
                sources.keySet().stream().map(root::resolve).map(Path::toString)).toArray(String[]::new);
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments);
        assertEquals(0, result);
        return root;
    }

    private static Path modJar() throws IOException {
        Path jar = Files.createTempFile("v11-mod", ".jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            write(output, "fabric.mod.json", "{\"mixins\":\"test.mixins.json\"}");
            write(output, "test.mixins.json", "{\"package\":\"test\",\"mixins\":[]}");
        }
        return jar;
    }

    private static void write(JarOutputStream output, String name, String value) throws IOException {
        output.putNextEntry(new JarEntry(name));
        output.write(value.getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }
}
