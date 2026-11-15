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

/** Validates Mixin configuration and delegates registration to the game-owned Mixin runtime. */
public final class MixinCompatibilityRuntime {
    private final MixinCompatibilityAnalyzer analyzer;
    private final MixinRuntimeBootstrap bootstrap;
    private volatile MixinDiagnostics diagnostics;

    public MixinCompatibilityRuntime() {
        this(new MixinCompatibilityAnalyzer(), new MixinRuntimeBootstrap());
    }

    MixinCompatibilityRuntime(MixinCompatibilityAnalyzer analyzer, MixinRuntimeBootstrap bootstrap) {
        this.analyzer = Objects.requireNonNull(analyzer, "analyzer");
        this.bootstrap = Objects.requireNonNull(bootstrap, "bootstrap");
    }

    public MixinDiagnostics validateConfig(Path config) {
        Path normalized = Objects.requireNonNull(config, "config").toAbsolutePath().normalize();
        if (!Files.isRegularFile(normalized)) {
            throw new IllegalArgumentException("Mixin config is not a readable file: " + normalized);
        }
        try (var input = Files.newInputStream(normalized)) {
            MixinConfigReader.Config parsed = new MixinConfigReader().read(input, normalized.getFileName().toString());
            diagnostics = analyzer.analyze(parsed, Set.of());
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

    public void install(Instrumentation instrumentation, ClassLoader gameLoader, Path modJar) {
        bootstrap.install(instrumentation, gameLoader, modJar);
    }

    /** Delegates registration without interpreting injection bytecode. */
    public void registerConfig(String jarRelativeConfig) {
        bootstrap.registerConfig(jarRelativeConfig);
    }
}
