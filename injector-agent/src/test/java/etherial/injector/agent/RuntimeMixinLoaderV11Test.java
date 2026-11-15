package etherial.injector.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        Path root = Files.createTempDirectory("v11-game");
        Map<String, String> sources = Map.of(
                "net/minecraft/client/MinecraftClient.java", "package net.minecraft.client; public class MinecraftClient {}",
                "org/spongepowered/asm/launch/MixinBootstrap.java", "package org.spongepowered.asm.launch; public final class MixinBootstrap { public static void init() {} }",
                "com/llamalad7/mixinextras/MixinExtrasBootstrap.java", "package com.llamalad7.mixinextras; public final class MixinExtrasBootstrap { public static void init() {} }",
                "org/spongepowered/asm/mixin/Mixins.java", "package org.spongepowered.asm.mixin; public final class Mixins { public static String config; public static void addConfiguration(String value) { config = value; } public static java.util.Set<Object> getConfigs() { return java.util.Set.of(new Config(config)); } public record Config(String name) { public String getName() { return name; } } }",
                "fake/KnotClassLoader.java", "package fake; public class KnotClassLoader extends java.net.URLClassLoader { public KnotClassLoader(java.net.URL[] urls) { super(urls, ClassLoader.getPlatformClassLoader()); } public void addUrlFwd(java.net.URL url) { addURL(url); } }");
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
