package etherial.injector.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.objectweb.asm.ClassReader;

/** Startup authorization is scoped to the synchronous premain call, never a sticky JVM flag. */
public final class EarlyAgentRuntime {
    private static final ThreadLocal<Boolean> STARTUP = ThreadLocal.withInitial(() -> false);
    private static final java.util.List<EarlyStructuralTransformer> INSTALLED = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile String diagnostic = "No structural plan installed; phase=ATTACH (premain installation required)";
    private EarlyAgentRuntime() {}

    static void enter(String args, Instrumentation inst, boolean premain) {
        String plan = args != null && args.startsWith("structural=") ? args.substring("structural=".length()) : null;
        if (!premain) {
            if (plan != null) throw lateAttach();
            return;
        }
        if (plan == null) plan = System.getProperty("etherial.structural.plan");
        STARTUP.set(true);
        try { if (plan != null && !plan.isBlank()) installPlan(inst, Path.of(plan)); }
        catch (Exception error) {
            diagnostic = "Structural premain installation failed: " + error;
            throw new IllegalStateException(diagnostic, error);
        } finally { STARTUP.remove(); }
    }

    public static EarlyStructuralTransformer install(Instrumentation inst, Predicate<ClassLoader> loaders,
                                                      Set<String> targets, EarlyStructuralTransformer.StructuralTransformation transformation) {
        requireStartup();
        EarlyStructuralTransformer transformer = InstrumentationManager.installEarlyStructuralTransformer(inst, loaders, targets, transformation);
        INSTALLED.add(transformer);
        diagnostic = InstrumentationManager.phaseDiagnostics();
        return transformer;
    }

    public static String installPlan(Instrumentation inst, Path path) throws Exception {
        requireStartup();
        JsonNode plan = new ObjectMapper().readTree(path.toFile());
        if (plan == null || !plan.isObject() || !plan.path("loaderClass").isTextual() || plan.path("loaderClass").asText().isBlank()
                || !plan.path("classes").isObject() || plan.path("classes").isEmpty()) {
            throw new IllegalArgumentException("Structural plan requires loaderClass and a non-empty classes map (binary name -> class file path)");
        }
        String loaderName = plan.get("loaderClass").asText();
        Map<String, byte[]> replacements = new LinkedHashMap<>();
        var fields = plan.get("classes").fields();
        while (fields.hasNext()) {
            var field = fields.next();
            if (!field.getValue().isTextual()) throw new IllegalArgumentException("Structural class path must be a string: " + field.getKey());
            Path classFile = path.toAbsolutePath().getParent().resolve(field.getValue().asText()).normalize();
            byte[] bytes = Files.readAllBytes(classFile);
            String name = EarlyStructuralTransformer.binaryName(field.getKey());
            if (!new ClassReader(bytes).getClassName().replace('/', '.').equals(name)) throw new IllegalArgumentException("Structural replacement class name mismatch: " + name);
            replacements.put(name, bytes);
        }
        install(inst, loader -> loader != null && loader.getClass().getName().equals(loaderName), replacements.keySet(),
                (name, bytes) -> replacements.get(name).clone());
        return diagnostic;
    }

    static void requireStartup() { if (!STARTUP.get()) throw lateAttach(); }
    private static IllegalStateException lateAttach() {
        return new IllegalStateException("Structural installation rejected in phase=ATTACH. Use -javaagent:<agent.jar>=structural=<plan.json> "
                + "or -Detherial.structural.plan=<plan.json> at premain before target class definition; restart required. "
                + "A previous premain does not authorize later attach structural requests.");
    }
    public static String diagnostics() { return diagnostic + "; " + INSTALLED.stream().map(EarlyStructuralTransformer::diagnostics).toList(); }
}
