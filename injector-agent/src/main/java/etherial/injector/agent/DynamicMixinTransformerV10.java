package etherial.injector.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.lang.reflect.Method;
import java.security.ProtectionDomain;
import java.util.*;

/** Re-runs Sponge Mixin against retransformation bytes for selected loaded targets. */
final class DynamicMixinTransformerV10 implements ClassFileTransformer {
    private final ClassLoader gameLoader;
    private final Set<String> targets;
    private volatile int applied;
    private volatile int matched;
    private volatile String lastFailure = "";

    DynamicMixinTransformerV10(ClassLoader gameLoader, Set<String> targets) {
        this.gameLoader = gameLoader;
        this.targets = Set.copyOf(targets);
    }

    int appliedCount() { return applied; }
    int matchedCount() { return matched; }
    String lastFailure() { return lastFailure; }

    @Override public byte[] transform(ClassLoader loader, String internalName, Class<?> type, ProtectionDomain domain, byte[] bytes) throws IllegalClassFormatException {
        if (loader != gameLoader || internalName == null) return null;
        String name = internalName.replace('/', '.');
        if (!targets.contains(name)) return null;
        matched++;
        try {
            Class<?> environmentClass = Class.forName("org.spongepowered.asm.mixin.MixinEnvironment", true, gameLoader);
            Object environment = environmentClass.getMethod("getCurrentEnvironment").invoke(null);
            Object transformer = environmentClass.getMethod("getActiveTransformer").invoke(environment);
            if (transformer == null) throw new IllegalStateException("Fabric Mixin has no active transformer");
            Method transformMethod = transformer.getClass().getMethod("transformClass", environmentClass, String.class, byte[].class);
            Method canTransform = transformer.getClass().getMethod("couldTransformClass", environmentClass, String.class);
            String mixinName = internalName;
            if (!(Boolean) canTransform.invoke(transformer, environment, mixinName)) {
                mixinName = name;
                if (!(Boolean) canTransform.invoke(transformer, environment, mixinName)) throw new IllegalStateException("Mixin runtime has no registered targets for " + internalName + " (also tried " + name + ")");
            }
            byte[] transformed = (byte[]) transformMethod.invoke(transformer, environment, mixinName, bytes);
            if (transformed == null || Arrays.equals(transformed, bytes)) return null;
            applied++;
            return transformed;
        } catch (Throwable error) {
            lastFailure = error.toString();
            throw new IllegalClassFormatException("Mixin retransformation failed for " + name + ": " + error);
        }
    }

    static String reapply(Instrumentation instrumentation, ClassLoader loader, Set<String> targets) throws Exception {
        DynamicMixinTransformerV10 transformer = new DynamicMixinTransformerV10(loader, targets);
        TransformationRuntime.addTransformer(instrumentation, transformer, true);
        List<Class<?>> loadedTargets = new ArrayList<>();
        for (Class<?> type : instrumentation.getAllLoadedClasses()) if (type.getClassLoader() == loader && targets.contains(type.getName())) loadedTargets.add(type);
        List<String> failures = new ArrayList<>();
        try {
            for (Class<?> target : loadedTargets) {
                if (!instrumentation.isModifiableClass(target)) {
                    failures.add(target.getName() + " (JVM marks class unmodifiable)");
                    continue;
                }
                try { TransformationRuntime.retransformClasses(instrumentation, target); }
                catch (UnmodifiableClassException | RuntimeException error) { failures.add(target.getName() + " (" + root(error) + ")"); }
            }
        } finally {
            TransformationRuntime.removeTransformer(instrumentation, transformer);
        }
        if (!failures.isEmpty()) throw new IllegalStateException("Some Mixins could not be applied to loaded classes: " + String.join("; ", failures));
        int future = (int) targets.stream().filter(target -> loadedTargets.stream().noneMatch(type -> type.getName().equals(target))).count();
        if (!loadedTargets.isEmpty() && transformer.appliedCount() == 0) throw new IllegalStateException("Mixin changed no loaded classes. targets=" + loadedTargets.stream().map(Class::getName).toList() + ", transformerCallbacks=" + transformer.matchedCount() + (transformer.lastFailure().isBlank() ? "" : ", callbackError=" + transformer.lastFailure()));
        return "Mixin retransformation applied to " + transformer.appliedCount() + " loaded class(es); " + future + " target(s) are registered for their next load";
    }

    private static String root(Throwable error) { while (error.getCause() != null) error = error.getCause(); return error.getClass().getSimpleName() + ": " + error.getMessage(); }
}









