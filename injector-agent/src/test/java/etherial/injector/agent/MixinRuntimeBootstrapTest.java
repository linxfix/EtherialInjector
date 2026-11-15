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
import java.util.Collection;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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

    @Test void twoInstancesShareInstallationAndRegistrationForOneGameLoader() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = gameLoader(jar)) {
            var first = new MixinRuntimeBootstrap();
            var second = new MixinRuntimeBootstrap();
            first.install(instrumentation, game, jar);
            second.install(instrumentation, game, jar);
            first.registerConfig("test.mixins.json");
            second.registerConfig("test.mixins.json");
            assertTrue(first.isInstalled());
            assertTrue(second.isInstalled());
            assertEquals(1, field(game, "org.spongepowered.asm.launch.MixinBootstrap", "calls"));
            assertEquals(1, field(game, "com.llamalad7.mixinextras.MixinExtrasBootstrap", "calls"));
            assertEquals(1, field(game, "org.spongepowered.asm.mixin.Mixins", "calls"));
        }
    }

    @Test void concurrentInstancesRegisterConfigAtomically() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = gameLoader(jar); var executor = Executors.newFixedThreadPool(2)) {
            var first = new MixinRuntimeBootstrap();
            var second = new MixinRuntimeBootstrap();
            first.install(instrumentation, game, jar);
            second.install(instrumentation, game, jar);
            Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", true, game);
            mixins.getField("delayMillis").setLong(null, 150);
            var start = new CountDownLatch(1);
            var one = executor.submit(() -> { start.await(); first.registerConfig("test.mixins.json"); return null; });
            var two = executor.submit(() -> { start.await(); second.registerConfig("test.mixins.json"); return null; });
            start.countDown();
            one.get(5, TimeUnit.SECONDS);
            two.get(5, TimeUnit.SECONDS);
            assertEquals(1, field(game, "org.spongepowered.asm.mixin.Mixins", "calls"));
        }
    }

    @Test void distinctGameMixinClassesHaveIndependentRuntimeState() throws Exception {
        Path jar = modJar();
        try (URLClassLoader firstLoader = gameLoader(jar); URLClassLoader secondLoader = gameLoader(jar)) {
            var first = new MixinRuntimeBootstrap();
            var second = new MixinRuntimeBootstrap();
            first.install(instrumentation, firstLoader, jar);
            second.install(instrumentation, secondLoader, jar);
            first.registerConfig("test.mixins.json");
            second.registerConfig("test.mixins.json");
            assertEquals(1, field(firstLoader, "org.spongepowered.asm.mixin.Mixins", "calls"));
            assertEquals(1, field(secondLoader, "org.spongepowered.asm.mixin.Mixins", "calls"));
        }
    }

    @Test void concurrentInstallInitializesMixinAndExtrasExactlyOnce() throws Exception {
        Path jar = modJar();
        try (URLClassLoader game = gameLoader(jar); var executor = Executors.newFixedThreadPool(2)) {
            Class<?> mixinBootstrap = Class.forName("org.spongepowered.asm.launch.MixinBootstrap", true, game);
            mixinBootstrap.getField("delayMillis").setLong(null, 150);
            var first = new MixinRuntimeBootstrap();
            var second = new MixinRuntimeBootstrap();
            var start = new CountDownLatch(1);
            var one = executor.submit(() -> { start.await(); first.install(instrumentation, game, jar); return null; });
            var two = executor.submit(() -> { start.await(); second.install(instrumentation, game, jar); return null; });
            start.countDown();
            one.get(5, TimeUnit.SECONDS);
            two.get(5, TimeUnit.SECONDS);
            assertEquals(1, field(game, "org.spongepowered.asm.launch.MixinBootstrap", "calls"));
            assertEquals(1, field(game, "com.llamalad7.mixinextras.MixinExtrasBootstrap", "calls"));
        }
    }

    @Test void parentDelegatedMixinUsesPassedGameLoaderForMixinExtras() throws Exception {
        Path jar = modJar();
        Path parentClasses = engineClasses(temp.resolve("parent-engine"),
                "org.spongepowered.asm.launch.MixinBootstrap", "org.spongepowered.asm.mixin.Mixins");
        Path gameClasses = engineClasses(temp.resolve("game-engine"),
                "com.llamalad7.mixinextras.MixinExtrasBootstrap");
        try (URLClassLoader parent = new URLClassLoader(new URL[]{parentClasses.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
             URLClassLoader game = new URLClassLoader(new URL[]{gameClasses.toUri().toURL(), jar.toUri().toURL()}, parent)) {
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, game, jar);
            bootstrap.registerConfig("test.mixins.json");
            assertSame(parent, Class.forName("org.spongepowered.asm.launch.MixinBootstrap", false, game).getClassLoader());
            assertSame(game, Class.forName("com.llamalad7.mixinextras.MixinExtrasBootstrap", false, game).getClassLoader());
            assertEquals(1, field(parent, "org.spongepowered.asm.launch.MixinBootstrap", "calls"));
            assertEquals(1, field(game, "com.llamalad7.mixinextras.MixinExtrasBootstrap", "calls"));
        }
    }

    @Test void childLoadersSharingParentMixinRuntimeInitializeItOnlyOnce() throws Exception {
        Path jar = modJar();
        Path parentClasses = engineClasses(temp.resolve("shared-parent-engine"),
                "org.spongepowered.asm.launch.MixinBootstrap", "org.spongepowered.asm.mixin.Mixins");
        Path firstClasses = engineClasses(temp.resolve("first-child-engine"),
                "com.llamalad7.mixinextras.MixinExtrasBootstrap");
        Path secondClasses = engineClasses(temp.resolve("second-child-engine"),
                "com.llamalad7.mixinextras.MixinExtrasBootstrap");
        try (URLClassLoader parent = new URLClassLoader(new URL[]{parentClasses.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
             URLClassLoader firstChild = new URLClassLoader(new URL[]{firstClasses.toUri().toURL(), jar.toUri().toURL()}, parent);
             URLClassLoader secondChild = new URLClassLoader(new URL[]{secondClasses.toUri().toURL(), jar.toUri().toURL()}, parent)) {
            var first = new MixinRuntimeBootstrap();
            var second = new MixinRuntimeBootstrap();
            first.install(instrumentation, firstChild, jar);
            second.install(instrumentation, secondChild, jar);
            first.registerConfig("test.mixins.json");
            second.registerConfig("test.mixins.json");
            assertEquals(1, field(parent, "org.spongepowered.asm.launch.MixinBootstrap", "calls"));
            assertEquals(1, field(firstChild, "com.llamalad7.mixinextras.MixinExtrasBootstrap", "calls"));
            assertEquals(1, field(secondChild, "com.llamalad7.mixinextras.MixinExtrasBootstrap", "calls"));
        }
    }

    @Test void suppressedEngineFailureIsNotRecordedAsSuccessful() throws Exception {
        Path jar = malformedModJar();
        try (URLClassLoader game = gameLoader(jar)) {
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, game, jar);
            assertThrows(IllegalStateException.class, () -> bootstrap.registerConfig("malformed.mixins.json"));
            assertThrows(IllegalStateException.class, () -> bootstrap.registerConfig("malformed.mixins.json"));
            assertEquals(2, field(game, "org.spongepowered.asm.mixin.Mixins", "calls"));
        }
    }

    @Test void productionBootstrapRejectsMalformedConfigSuppressedByRealMixinArtifact() throws Exception {
        Path jar = malformedModJar();
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader game = realMixinLoader(jar)) {
            Class<?> launch = Class.forName("net.minecraft.launchwrapper.Launch", true, game);
            var constructor = launch.getDeclaredConstructor();
            constructor.setAccessible(true);
            constructor.newInstance();
            Object launchLoader = launch.getField("classLoader").get(null);
            launchLoader.getClass().getMethod("addClassLoaderExclusion", String.class)
                    .invoke(launchLoader, "net.minecraft.launchwrapper.");
            Thread.currentThread().setContextClassLoader(original);
            var bootstrap = new MixinRuntimeBootstrap();
            bootstrap.install(instrumentation, game, jar);
            assertThrows(IllegalStateException.class,
                    () -> bootstrap.registerConfig("malformed.mixins.json"));
            Class<?> mixinsType = Class.forName("org.spongepowered.asm.mixin.Mixins", true, game);
            Collection<?> configs = (Collection<?>) mixinsType.getMethod("getConfigs").invoke(null);
            assertTrue(configs.stream().noneMatch(config -> {
                try {
                    return "malformed.mixins.json".equals(config.getClass().getMethod("getName").invoke(config));
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            }));
            assertSame(original, Thread.currentThread().getContextClassLoader());
        } finally {
            Thread.currentThread().setContextClassLoader(original);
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

    private Path malformedModJar() throws Exception {
        Path jar = temp.resolve("malformed-mod.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("malformed.mixins.json"));
            output.write("{ malformed".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            output.closeEntry();
        }
        return jar;
    }

    private URLClassLoader realMixinLoader(Path jar) {
        Class<?>[] runtime = {
                org.spongepowered.asm.launch.MixinBootstrap.class,
                com.llamalad7.mixinextras.MixinExtrasBootstrap.class,
                net.minecraft.launchwrapper.Launch.class,
                com.google.common.collect.ImmutableList.class,
                com.google.gson.Gson.class,
                org.apache.logging.log4j.Logger.class,
                org.apache.logging.log4j.core.Logger.class,
                joptsimple.OptionSpec.class
        };
        URL[] urls = java.util.stream.Stream.concat(
                        java.util.Arrays.stream(runtime).map(type -> type.getProtectionDomain().getCodeSource().getLocation()),
                        java.util.stream.Stream.of(toUrl(jar)))
                .distinct().toArray(URL[]::new);
        return new URLClassLoader(urls, ClassLoader.getPlatformClassLoader());
    }

    private URL toUrl(Path path) {
        try {
            return path.toUri().toURL();
        } catch (java.net.MalformedURLException error) {
            throw new AssertionError(error);
        }
    }

    // A plain JVM has no Fabric Mixin service. Isolate the engine boundary while
    // exercising real classloading, JAR resources, registration and failure handling.
    private URLClassLoader gameLoader(Path jar) throws Exception {
        Path classes = engineClasses(temp.resolve("engine"), "org.spongepowered.asm.launch.MixinBootstrap",
                "org.spongepowered.asm.mixin.Mixins", "com.llamalad7.mixinextras.MixinExtrasBootstrap");
        return new URLClassLoader(new URL[]{classes.toUri().toURL(), jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
    }

    private Path engineClasses(Path classes, String... types) throws Exception {
        Files.createDirectories(classes);
        for (String type : types) {
            int split = type.lastIndexOf('.');
            String simple = type.substring(split + 1);
            String method = simple.equals("Mixins") ? "addConfiguration(String value)" : "init()";
            String record = simple.equals("Mixins") ? "config = value; if (value.startsWith(\"malformed\")) return; configs.add(new Config(value));" : "";
            String extras = simple.equals("Mixins")
                    ? "public static final java.util.Set<Config> configs = new java.util.LinkedHashSet<>();"
                    + "public static java.util.Set<Config> getConfigs() { return configs; }"
                    + "public static final class Config { private final String name; Config(String name) { this.name=name; } public String getName() { return name; }}"
                    : "";
            Path source = classes.resolve(type.replace('.', '/') + ".java");
            Files.createDirectories(source.getParent());
            Files.writeString(source, "package " + type.substring(0, split) + "; public class " + simple + " {"
                    + "public static int calls; public static boolean gameContext; public static boolean fail; public static long delayMillis; public static String config;" + extras
                    + "public static void " + method + " { calls++; " + record
                    + "if (delayMillis > 0) try { Thread.sleep(delayMillis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }"
                    + "gameContext = Thread.currentThread().getContextClassLoader() == " + simple + ".class.getClassLoader();"
                    + "if (fail) throw new IllegalArgumentException(\"engine failure\"); }}");
            assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-d", classes.toString(), source.toString()));
        }
        return classes;
    }
}
