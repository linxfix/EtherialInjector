package etherial.injector.agent;

import etherial.injector.mixin.MixinCompatibilityAnalyzer;
import etherial.injector.mixin.MixinConfigReader;
import etherial.injector.mixin.MixinDiagnostics;
import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.LinkedHashMap;
import java.io.InputStream;

/** Validates Mixin configuration and delegates registration to the game-owned Mixin runtime. */
public final class MixinCompatibilityRuntime {
    private final MixinCompatibilityAnalyzer analyzer;
    private final MixinRuntimeBootstrap bootstrap;
    private volatile MixinDiagnostics diagnostics;
    private volatile Instrumentation instrumentation;
    private volatile ClassLoader gameLoader;

    public MixinCompatibilityRuntime() {
        this(new MixinCompatibilityAnalyzer(), new MixinRuntimeBootstrap());
    }

    MixinCompatibilityRuntime(MixinCompatibilityAnalyzer analyzer, MixinRuntimeBootstrap bootstrap) {
        this.analyzer = Objects.requireNonNull(analyzer, "analyzer");
        this.bootstrap = Objects.requireNonNull(bootstrap, "bootstrap");
    }

    public MixinDiagnostics validateConfig(Path config) {
        return validateConfig(config, loadedClassNames());
    }

    /** Validates a config against an explicit snapshot of already loaded target class names. */
    public MixinDiagnostics validateConfig(Path config, Set<String> loadedClassNames) {
        Path normalized = Objects.requireNonNull(config, "config").toAbsolutePath().normalize();
        if (!Files.isRegularFile(normalized)) {
            throw new IllegalArgumentException("Mixin config is not a readable file: " + normalized);
        }
        try (var input = Files.newInputStream(normalized)) {
            MixinConfigReader.Config parsed = new MixinConfigReader().read(input, normalized.getFileName().toString());
            diagnostics = analyzer.analyze(parsed, Set.copyOf(Objects.requireNonNull(loadedClassNames, "loadedClassNames")), readMixinBytecode(parsed, normalized));
            return diagnostics;
        } catch (IOException error) {
            throw new IllegalArgumentException("Malformed Mixin config " + normalized + "; fix the JSON before registering it with Mixin", error);
        }
    }

    public List<String> supportedAnnotations() {
        return analyzer.supportedAnnotations();
    }

    public MixinDiagnostics diagnostics() {
        return diagnostics;
    }

    private static java.util.Map<String, byte[]> readMixinBytecode(MixinConfigReader.Config config, Path configPath) throws IOException {
        var bytecode = new LinkedHashMap<String, byte[]>();
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        for (String mixin : java.util.stream.Stream.of(config.mixins(), config.client(), config.server()).flatMap(List::stream).toList()) {
            String name = config.packageName().isBlank() || mixin.contains(".") ? mixin : config.packageName() + "." + mixin;
            String resource = name.replace('.', '/') + ".class";
            InputStream input = loader == null ? null : loader.getResourceAsStream(resource);
            if (input == null) input = MixinCompatibilityRuntime.class.getClassLoader().getResourceAsStream(resource);
            if (input == null) {
                Path sibling = configPath.getParent().resolve(resource);
                if (Files.isRegularFile(sibling)) input = Files.newInputStream(sibling);
            }
            if (input != null) {
                try (InputStream classInput = input) {
                    bytecode.put(name, classInput.readAllBytes());
                }
            }
        }
        return bytecode;
    }

    public void install(Instrumentation instrumentation, ClassLoader gameLoader, Path modJar) {
        Instrumentation activeInstrumentation = Objects.requireNonNull(instrumentation, "instrumentation");
        ClassLoader activeGameLoader = Objects.requireNonNull(gameLoader, "gameLoader");
        bootstrap.install(activeInstrumentation, activeGameLoader, modJar);
        this.instrumentation = activeInstrumentation;
        this.gameLoader = activeGameLoader;
    }

    private Set<String> loadedClassNames() {
        Instrumentation activeInstrumentation = instrumentation;
        ClassLoader activeGameLoader = gameLoader;
        if (activeInstrumentation == null || activeGameLoader == null) return Set.of();
        return java.util.Arrays.stream(activeInstrumentation.getAllLoadedClasses())
                .filter(type -> isInGameLoaderHierarchy(type.getClassLoader(), activeGameLoader))
                .map(Class::getName)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    private static boolean isInGameLoaderHierarchy(ClassLoader loadedBy, ClassLoader gameLoader) {
        if (loadedBy == null) return true;
        for (ClassLoader loader = gameLoader; loader != null; loader = loader.getParent()) {
            if (loader == loadedBy) return true;
        }
        return false;
    }

    /** Delegates registration without interpreting injection bytecode. */
    public void registerConfig(String jarRelativeConfig) {
        bootstrap.registerConfig(jarRelativeConfig);
    }
}
