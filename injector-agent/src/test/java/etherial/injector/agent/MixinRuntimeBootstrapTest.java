package etherial.injector.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class MixinRuntimeBootstrapTest {
    @TempDir Path temp;

    private final Instrumentation instrumentation = (Instrumentation) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{Instrumentation.class},
            (proxy, method, arguments) -> { throw new AssertionError("Unexpected instrumentation call: " + method); });

    @Test void installAndRegistrationAreIdempotent() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = gameLoader(jar)) {
            var bootstrap = new MixinRuntimeBootstrap();
            assertFalse(bootstrap.isInstalled());
            bootstrap.install(instrumentation, game, jar);
            bootstrap.install(instrumentation, game, jar);
            bootstrap.registerConfig("test.mixins.json");
            bootstrap.registerConfig("test.mixins.json");
            assertTrue(bootstrap.isInstalled());
            assertEquals(1, field(game, "org.spongepowered.asm.launch.MixinBootstrap", "calls"));
            assertEquals(1, field(game, "com.llamalad7.mixinextras.MixinExtrasBootstrap", "calls"));
            assertEquals(1, field(game, "org.spongepowered.asm.mixin.Mixins", "calls"));
            assertEquals("test.mixins.json", field(game, "org.spongepowered.asm.mixin.Mixins", "config"));
        }
    }

    @Test void missingConfigIsRejectedBeforeCallingMixin() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = gameLoader(jar)) {
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, game, jar);
            var error = assertThrows(IllegalArgumentException.class, () -> bootstrap.registerConfig("missing.json"));
            assertTrue(error.getMessage().contains("missing.json"));
            assertEquals(0, field(game, "org.spongepowered.asm.mixin.Mixins", "calls"));
        }
    }

    @Test void usesGameLoaderAndRestoresContextLoader() throws Exception {
        Path jar = modJar();
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader game = gameLoader(jar)) {
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, game, jar);
            bootstrap.registerConfig("test.mixins.json");
            for (String name : new String[]{"org.spongepowered.asm.launch.MixinBootstrap",
                    "org.spongepowered.asm.mixin.Mixins", "com.llamalad7.mixinextras.MixinExtrasBootstrap"}) {
                assertSame(game, Class.forName(name, false, game).getClassLoader());
                assertEquals(true, field(game, name, "gameContext"));
            }
            assertSame(original, Thread.currentThread().getContextClassLoader());
            assertThrows(IllegalStateException.class, () -> bootstrap.install(instrumentation, original, jar));
        }
    }

    @Test void unavailableGameRuntimeDoesNotFallBackToAgentDependencies() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = new URLClassLoader(new URL[]{jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            var bootstrap = new MixinRuntimeBootstrap();
            var error = assertThrows(IllegalStateException.class, () -> bootstrap.install(instrumentation, game, jar));
            assertInstanceOf(ClassNotFoundException.class, error.getCause());
            assertFalse(bootstrap.isInstalled());
        }
    }

    @Test void registrationRequiresInstallation() {
        assertThrows(IllegalStateException.class, () -> new MixinRuntimeBootstrap().registerConfig("test.mixins.json"));
    }

    @Test void failedRegistrationCanBeRetriedAndRestoresContext() throws Exception {
        Path jar = modJar();
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader game = gameLoader(jar)) {
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, game, jar);
            Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", true, game);
            mixins.getField("fail").setBoolean(null, true);
            var error = assertThrows(IllegalStateException.class, () -> bootstrap.registerConfig("test.mixins.json"));
            assertInstanceOf(IllegalArgumentException.class, error.getCause());
            assertSame(original, Thread.currentThread().getContextClassLoader());
            mixins.getField("fail").setBoolean(null, false);
            bootstrap.registerConfig("test.mixins.json");
            assertEquals(2, field(game, mixins.getName(), "calls"));
        }
    }

    @Test void rejectsNonRelativeConfigPaths() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = gameLoader(jar)) {
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, game, jar);
            assertThrows(IllegalArgumentException.class, () -> bootstrap.registerConfig(""));
            assertThrows(IllegalArgumentException.class, () -> bootstrap.registerConfig("../test.mixins.json"));
        }
    }

    @Test void failedInstallDoesNotPublishStateAndRestoresContext() throws Exception {
        Path jar = modJar();
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader game = gameLoader(jar)) {
            Class<?> extras = Class.forName("com.llamalad7.mixinextras.MixinExtrasBootstrap", true, game);
            extras.getField("fail").setBoolean(null, true);
            var bootstrap = new MixinRuntimeBootstrap();
            var error = assertThrows(IllegalStateException.class, () -> bootstrap.install(instrumentation, game, jar));
            assertInstanceOf(IllegalArgumentException.class, error.getCause());
            assertFalse(bootstrap.isInstalled());
            assertSame(original, Thread.currentThread().getContextClassLoader());
            assertThrows(IllegalStateException.class, () -> bootstrap.registerConfig("test.mixins.json"));
        }
    }

    @Test void invisibleConfigIsRejectedEvenWhenPresentInModJar() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = gameLoader(jar)) {
            // Hide only the resource, retaining the same engine class space.
            ClassLoader hidden = new ClassLoader(game) {
                @Override public URL getResource(String name) {
                    return name.equals("test.mixins.json") ? null : super.getResource(name);
                }
            };
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, hidden, jar);
            assertThrows(IllegalArgumentException.class, () -> bootstrap.registerConfig("test.mixins.json"));
            assertEquals(0, field(game, "org.spongepowered.asm.mixin.Mixins", "calls"));
        }
    }

    @Test void invalidJarIsRejectedBeforeEngineInitialization() throws Exception {
        Path invalid = Files.writeString(temp.resolve("invalid.jar"), "not a jar");
        var bootstrap = new MixinRuntimeBootstrap();
        assertThrows(IllegalArgumentException.class, () -> bootstrap.install(instrumentation, getClass().getClassLoader(), invalid));
        assertFalse(bootstrap.isInstalled());
    }

    @Test void pinnedEngineApisMatchBootstrapBoundary() throws Exception {
        // Smoke-check the actual resolved artifacts without starting a Fabric service.
        assertEquals(void.class, org.spongepowered.asm.launch.MixinBootstrap.class.getMethod("init").getReturnType());
        assertEquals(void.class, org.spongepowered.asm.mixin.Mixins.class.getMethod("addConfiguration", String.class).getReturnType());
        assertEquals(void.class, com.llamalad7.mixinextras.MixinExtrasBootstrap.class.getMethod("init").getReturnType());
    }

    @Test void acceptsNestedConfigWithRepeatedDirectoryNames() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = gameLoader(jar)) {
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, game, jar);
            bootstrap.registerConfig("nested/nested/test.mixins.json");
            assertEquals("nested/nested/test.mixins.json", field(game, "org.spongepowered.asm.mixin.Mixins", "config"));
        }
    }

    private Object field(ClassLoader loader, String type, String name) throws Exception {
        return Class.forName(type, true, loader).getField(name).get(null);
    }

    private Path modJar() throws Exception {
        Path jar = temp.resolve("mod.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String config : new String[]{"test.mixins.json", "nested/nested/test.mixins.json"}) {
                output.putNextEntry(new JarEntry(config));
                output.write("{\"required\":true,\"package\":\"test\",\"mixins\":[]}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        return jar;
    }

    // A plain JVM has no Fabric Mixin service. Isolate the engine boundary while
    // exercising real classloading, JAR resources, registration and failure handling.
    private URLClassLoader gameLoader(Path jar) throws Exception {
        Path classes = Files.createDirectories(temp.resolve("engine"));
        for (String type : new String[]{"org.spongepowered.asm.launch.MixinBootstrap",
                "org.spongepowered.asm.mixin.Mixins", "com.llamalad7.mixinextras.MixinExtrasBootstrap"}) {
            int split = type.lastIndexOf('.');
            String simple = type.substring(split + 1);
            String method = simple.equals("Mixins") ? "addConfiguration(String value)" : "init()";
            String record = simple.equals("Mixins") ? "config = value;" : "";
            Path source = classes.resolve(type.replace('.', '/') + ".java");
            Files.createDirectories(source.getParent());
            Files.writeString(source, "package " + type.substring(0, split) + "; public class " + simple + " {"
                    + "public static int calls; public static boolean gameContext; public static boolean fail; public static String config;"
                    + "public static void " + method + " { calls++; " + record
                    + "gameContext = Thread.currentThread().getContextClassLoader() == " + simple + ".class.getClassLoader();"
                    + "if (fail) throw new IllegalArgumentException(\"engine failure\"); }}");
            assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-d", classes.toString(), source.toString()));
        }
        return new URLClassLoader(new URL[]{classes.toUri().toURL(), jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
    }
}
