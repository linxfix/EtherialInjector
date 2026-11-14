package etherial.injector.agent;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import java.util.jar.JarFile;

/**
 * Initializes the Mixin runtime visible to the game and registers configs from one mod JAR.
 * The caller must first make that JAR, Mixin and MixinExtras visible to the game loader.
 * Normal parent delegation by the game loader is supported; there is no agent-loader fallback.
 * This does not install a transformer or make post-load structural changes possible.
 */
public final class MixinRuntimeBootstrap {
    // ClassValue ties the state lifecycle to the game-owned Mixin class. Unlike a
    // weak-key map whose Method values retain the key's loader, this has no static
    // strong path back to a disposable game ClassLoader.
    private static final ClassValue<RuntimeState> STATES = new ClassValue<>() {
        @Override protected RuntimeState computeValue(Class<?> mixinBootstrapClass) {
            return initialise(mixinBootstrapClass.getClassLoader());
        }
    };

    private ClassLoader gameLoader;
    private Path modJar;
    private RuntimeState state;

    /**
     * Installs once per instance. Repeating the same installation is harmless;
     * rebinding an installed instance to another runtime or mod is rejected.
     * Instrumentation is retained as runtime identity for subsequent integration,
     * but no instrumentation operations belong to this bootstrap phase.
     */
    public synchronized void install(Instrumentation instrumentation, ClassLoader gameLoader, Path modJar) {
        Objects.requireNonNull(instrumentation, "instrumentation");
        Objects.requireNonNull(gameLoader, "gameLoader");
        Path normalized = Objects.requireNonNull(modJar, "modJar").toAbsolutePath().normalize();
        if (isInstalled()) {
            if (this.gameLoader != gameLoader || !this.modJar.equals(normalized)) {
                throw new IllegalStateException("Mixin bootstrap is already installed for another runtime or mod JAR; use a separate instance");
            }
            return;
        }
        try (JarFile ignored = new JarFile(normalized.toFile())) {
            // Validate before initializing any process-wide engine state.
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot open mod JAR: " + normalized, error);
        }

        try {
            Class<?> mixinBootstrap = Class.forName("org.spongepowered.asm.launch.MixinBootstrap", false, gameLoader);
            this.state = STATES.get(mixinBootstrap);
            this.gameLoader = gameLoader;
            this.modJar = normalized;
        } catch (ClassNotFoundException error) {
            throw new IllegalStateException("Cannot initialize the game Mixin runtime. Ensure the game loader has Mixin; "
                    + "no agent-loader fallback is used.", error);
        }
    }

    /** Registers a JAR-relative config once, using the game's engine and context loader. */
    public synchronized void registerConfig(String config) {
        if (!isInstalled()) throw new IllegalStateException("Install the game Mixin runtime before registering configs");
        if (config == null || config.isBlank() || config.startsWith("/") || config.contains("\\")
                || config.contains(":") || java.util.Arrays.asList(config.split("/", -1)).contains("..")) {
            throw new IllegalArgumentException("Expected a JAR-relative Mixin config path: " + config);
        }
        synchronized (state) {
            if (state.registeredConfigs.contains(config)) return;
        }
        try (JarFile jar = new JarFile(modJar.toFile())) {
            var entry = jar.getJarEntry(config);
            if (entry == null || entry.isDirectory()) {
                throw new IllegalArgumentException("Mixin config " + config + " is missing from " + modJar);
            }
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot read Mixin config " + config + " from " + modJar, error);
        }

        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(gameLoader);
            if (gameLoader.getResource(config) == null) {
                throw new IllegalArgumentException("Mixin config " + config + " is not visible to the game loader; add " + modJar + " first");
            }
            synchronized (state) {
                if (state.registeredConfigs.contains(config)) return;
                invoke(state.addConfiguration, config);
                if (!isInMixinState(config)) {
                    throw new IllegalStateException("Game Mixin runtime did not register config " + config
                            + "; inspect the preceding Mixin parse error");
                }
                state.registeredConfigs.add(config);
            }
        } catch (ReflectiveOperationException | LinkageError error) {
            throw new IllegalStateException("Game Mixin runtime rejected config " + config + " from " + modJar, cause(error));
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    public synchronized boolean isInstalled() {
        return state != null;
    }

    private static RuntimeState initialise(ClassLoader loader) {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(loader);
            Method initMixin = Class.forName("org.spongepowered.asm.launch.MixinBootstrap", false, loader).getMethod("init");
            Method initExtras = Class.forName("com.llamalad7.mixinextras.MixinExtrasBootstrap", false, loader).getMethod("init");
            Class<?> mixins = Class.forName("org.spongepowered.asm.mixin.Mixins", false, loader);
            Method register = mixins.getMethod("addConfiguration", String.class);
            Method configs = mixins.getMethod("getConfigs");
            invoke(initMixin);
            invoke(initExtras);
            return new RuntimeState(register, configs);
        } catch (ReflectiveOperationException | LinkageError error) {
            throw new IllegalStateException("Cannot initialize the game Mixin runtime. Ensure the game loader has a Mixin service and MixinExtras; "
                    + "no agent-loader fallback is used. Engine initialization may already have had global side effects.", cause(error));
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    private boolean isInMixinState(String config) throws ReflectiveOperationException {
        Collection<?> configs = (Collection<?>) state.getConfigs.invoke(null);
        for (Object candidate : configs) {
            if (config.equals(candidate.getClass().getMethod("getName").invoke(candidate))) return true;
        }
        return false;
    }

    private static final class RuntimeState {
        private final Method addConfiguration;
        private final Method getConfigs;
        private final Set<String> registeredConfigs = new HashSet<>();

        private RuntimeState(Method addConfiguration, Method getConfigs) {
            this.addConfiguration = addConfiguration;
            this.getConfigs = getConfigs;
        }
    }

    private static void invoke(Method method, Object... arguments) throws ReflectiveOperationException {
        method.invoke(null, arguments);
    }

    private static Throwable cause(Throwable error) {
        return error instanceof InvocationTargetException invocation && invocation.getCause() != null
                ? invocation.getCause() : error;
    }
}
