package etherial.injector.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.junit.jupiter.api.Test;

class MixinCompatibilityRuntimeTest {
    @Test
    void validatesConfigAndExposesMixinAndExtrasSupport() throws Exception {
        Path directory = Files.createTempDirectory("compatibility");
        Path config = directory.resolve("compatibility.mixins.json");
        Files.writeString(config, "{\"package\":\"example\",\"mixins\":[\"ExampleMixin\"]}");
        Path mixin = directory.resolve("example/ExampleMixin.class");
        Files.createDirectories(mixin.getParent());
        Files.write(mixin, mixinBytecode());
        var runtime = new MixinCompatibilityRuntime();

        var diagnostics = runtime.validateConfig(config);

        assertEquals("compatibility" + config.getFileName().toString().substring("compatibility".length()), diagnostics.config());
        assertTrue(runtime.supportedAnnotations().contains("@Redirect"));
        assertTrue(runtime.supportedAnnotations().contains("@WrapOperation"));
        assertEquals(diagnostics, runtime.diagnostics());
    }

    @Test
    void reportsMixinTargetsThatWereAlreadyLoadedWhenValidatingConfig() throws Exception {
        Path directory = Files.createTempDirectory("compatibility-loaded-target");
        Path config = directory.resolve("compatibility.mixins.json");
        Files.writeString(config, "{\"package\":\"example\",\"mixins\":[\"ExampleMixin\"]}");
        Path mixin = directory.resolve("example/ExampleMixin.class");
        Files.createDirectories(mixin.getParent());
        Files.write(mixin, mixinBytecode());

        var diagnostics = new MixinCompatibilityRuntime().validateConfig(config, Set.of("example.Target"));

        assertTrue(diagnostics.unsupported().stream()
                .anyMatch(message -> message.contains("example.Target") && message.contains("already loaded")));
    }

    @Test
    void ignoresSameNamedTargetsLoadedOutsideTheGameLoaderHierarchy() throws Exception {
        Path directory = Files.createTempDirectory("compatibility-loader");
        Path config = directory.resolve("compatibility.mixins.json");
        Files.writeString(config, "{\"package\":\"example\",\"mixins\":[\"ExampleMixin\"]}");
        Path mixin = directory.resolve("example/ExampleMixin.class");
        Files.createDirectories(mixin.getParent());
        Files.write(mixin, mixinBytecode());
        Path gameClasses = gameClasses(directory.resolve("game-classes"));
        try (URLClassLoader game = new URLClassLoader(new URL[] {gameClasses.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
             URLClassLoader foreign = new URLClassLoader(new URL[] {gameClasses.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            Class<?> foreignTarget = Class.forName("example.Target", true, foreign);
            Instrumentation instrumentation = instrumentation(foreignTarget);
            var runtime = new MixinCompatibilityRuntime();

            runtime.install(instrumentation, game, emptyJar(directory));
            var diagnostics = runtime.validateConfig(config);

            assertTrue(diagnostics.unsupported().stream().noneMatch(message -> message.contains("already loaded")));
        }
    }

    @Test
    void rejectsInvalidConfigBeforeTryingToRegisterItWithMixin() throws Exception {
        Path config = Files.createTempFile("compatibility-invalid", ".json");
        Files.writeString(config, "not json");

        var error = assertThrows(IllegalArgumentException.class, () -> new MixinCompatibilityRuntime().validateConfig(config));

        assertTrue(error.getMessage().contains("Malformed Mixin config"));
        assertTrue(error.getMessage().contains(config.toString()));
    }

    @Test
    void delegatesRegistrationToTheGameOwnedMixinBootstrap() {
        var error = assertThrows(IllegalStateException.class,
                () -> new MixinCompatibilityRuntime().registerConfig("example.mixins.json"));

        assertTrue(error.getMessage().contains("Install the game Mixin runtime"));
    }

    private static byte[] mixinBytecode() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "example/ExampleMixin", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getType("Lexample/Target;"));
        targets.visitEnd();
        mixin.visitEnd();
        var method = writer.visitMethod(Opcodes.ACC_PUBLIC, "inject", "()V", null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        inject.visitEnd();
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Instrumentation instrumentation(Class<?>... loadedClasses) {
        return (Instrumentation) Proxy.newProxyInstance(MixinCompatibilityRuntimeTest.class.getClassLoader(),
                new Class<?>[] {Instrumentation.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("getAllLoadedClasses")) return loadedClasses;
                    throw new AssertionError("Unexpected instrumentation call: " + method);
                });
    }

    private static Path emptyJar(Path directory) throws IOException {
        Path jar = directory.resolve("mod.jar");
        try (JarOutputStream ignored = new JarOutputStream(Files.newOutputStream(jar))) {
            return jar;
        }
    }

    private static Path gameClasses(Path classes) throws IOException {
        Files.createDirectories(classes.resolve("example"));
        Files.createDirectories(classes.resolve("org/spongepowered/asm/launch"));
        Files.createDirectories(classes.resolve("org/spongepowered/asm/mixin"));
        Files.createDirectories(classes.resolve("com/llamalad7/mixinextras"));
        Files.writeString(classes.resolve("example/Target.java"), "package example; public class Target {}");
        Files.writeString(classes.resolve("org/spongepowered/asm/launch/MixinBootstrap.java"),
                "package org.spongepowered.asm.launch; public class MixinBootstrap { public static void init() {} }");
        Files.writeString(classes.resolve("org/spongepowered/asm/mixin/Mixins.java"),
                "package org.spongepowered.asm.mixin; public class Mixins { public static void addConfiguration(String value) {} public static java.util.Set<Object> getConfigs() { return java.util.Set.of(); } }");
        Files.writeString(classes.resolve("com/llamalad7/mixinextras/MixinExtrasBootstrap.java"),
                "package com.llamalad7.mixinextras; public class MixinExtrasBootstrap { public static void init() {} }");
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.toString(),
                classes.resolve("example/Target.java").toString(),
                classes.resolve("org/spongepowered/asm/launch/MixinBootstrap.java").toString(),
                classes.resolve("org/spongepowered/asm/mixin/Mixins.java").toString(),
                classes.resolve("com/llamalad7/mixinextras/MixinExtrasBootstrap.java").toString());
        assertEquals(0, result);
        return classes;
    }
}
