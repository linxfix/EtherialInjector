package etherial.injector.agent;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public final class InstrumentationManager {
    private static volatile String phaseDiagnostics = "No early structural transformer installed";

    private InstrumentationManager() {}
    public static boolean retransformationSupported(Instrumentation i){return i.isRetransformClassesSupported();}
    public static boolean modifiable(Instrumentation i,Class<?> c){return i.isModifiableClass(c);}
    public static long loadedClassCount(Instrumentation i){return i.getAllLoadedClasses().length;}

    public enum RollbackMode { AUTO, REDEFINE, RETRANSFORM }

    @FunctionalInterface
    public interface CurrentClassBytes {
        /** Returns authoritative, committed bytes; must include changes by other transformers. */
        byte[] read(Class<?> target) throws Exception;
    }

    /** Standard Instrumentation alone cannot read the currently installed class file. */
    public static TransformationJournal.RollbackBackend rollbackBackend(Instrumentation instrumentation) {
        return rollbackBackend(instrumentation, target -> {
            throw new UnsupportedOperationException("Rollback requires an authoritative current-byte provider and coordinated transformations; "
                    + "class resources and retransformation input cannot establish the current hash");
        }, new Object(), RollbackMode.AUTO);
    }

    /**
     * The caller owns a coordinated transformation pipeline: all mutations,
     * successful-operation byte observations, and journal recording must use
     * coordinationLock. The provider must fail if it cannot observe external
     * changes. This API cannot make arbitrary independent JVM agents cooperate.
     * Existing transformations must be suspended/removed as appropriate by the
     * owner before rollback, or they may reapply on subsequent retransforms.
     * AUTO selects redefine when supported, otherwise retransform; a failed JVM
     * operation is reported, never retried through a different mechanism.
     */
    public static TransformationJournal.RollbackBackend rollbackBackend(
            Instrumentation instrumentation, CurrentClassBytes currentBytes,
            Object coordinationLock, RollbackMode mode) {
        Objects.requireNonNull(instrumentation, "instrumentation");
        Objects.requireNonNull(currentBytes, "currentBytes");
        Objects.requireNonNull(coordinationLock, "coordinationLock");
        Objects.requireNonNull(mode, "mode");
        return new TransformationJournal.RollbackBackend() {
            public Object coordinationLock() { return coordinationLock; }

            private Class<?> resolve(TransformationJournal.Target target) {
                for (Class<?> type : instrumentation.getAllLoadedClasses()) {
                    if (type.getClassLoader() == target.loader() && type.getName().equals(target.className())) return type;
                }
                throw new IllegalStateException("Rollback target is not loaded in its recorded defining loader: " + target.className());
            }

            public byte[] currentBytes(TransformationJournal.Target target) throws Exception {
                synchronized (coordinationLock) {
                    byte[] bytes = currentBytes.read(resolve(target));
                    if (bytes == null) throw new IllegalStateException("Authoritative current bytes unavailable for " + target.className());
                    return bytes.clone();
                }
            }

            public void restore(TransformationJournal.Target target, byte[] originalBytes) throws Exception {
                synchronized (coordinationLock) {
                    Class<?> type = resolve(target);
                    if (!instrumentation.isModifiableClass(type)) {
                        throw new IllegalStateException("JVM class is not modifiable: " + target.className());
                    }
                    boolean redefine = mode == RollbackMode.REDEFINE
                            || (mode == RollbackMode.AUTO && instrumentation.isRedefineClassesSupported());
                    if (redefine) {
                        if (!instrumentation.isRedefineClassesSupported()) throw new UnsupportedOperationException("JVM redefine is unavailable");
                        instrumentation.redefineClasses(new ClassDefinition(type, originalBytes.clone()));
                    } else {
                        if (!instrumentation.isRetransformClassesSupported()) throw new UnsupportedOperationException("JVM retransform is unavailable");
                        retransformOriginal(instrumentation, type, originalBytes);
                    }
                }
            }
        };
    }

    private static void retransformOriginal(Instrumentation instrumentation, Class<?> target, byte[] original) throws Exception {
        Thread owner = Thread.currentThread();
        AtomicBoolean active = new AtomicBoolean(true), invoked = new AtomicBoolean();
        ClassFileTransformer restore = new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefined,
                                              ProtectionDomain domain, byte[] bytes) {
                if (!active.get() || Thread.currentThread() != owner || redefined != target
                        || loader != target.getClassLoader()) return null;
                invoked.set(true);
                return original.clone();
            }
        };
        instrumentation.addTransformer(restore, true);
        try {
            instrumentation.retransformClasses(target);
            if (!invoked.get()) throw new IllegalStateException("JVM did not invoke rollback transformer for " + target.getName());
        } finally {
            active.set(false);
            if (!instrumentation.removeTransformer(restore)) throw new IllegalStateException("JVM did not remove temporary rollback transformer");
        }
    }

    /**
     * Registers an incapable-of-retransformation transformer before any target
     * class is defined. Call this only from a genuine startup/premain phase.
     */
    public static EarlyStructuralTransformer installEarlyStructuralTransformer(
            Instrumentation instrumentation, ClassLoader gameLoader, Set<String> targets,
            EarlyStructuralTransformer.StructuralTransformation transformation) {
        Objects.requireNonNull(instrumentation, "instrumentation");
        Objects.requireNonNull(gameLoader, "gameLoader");
        return installEarlyStructuralTransformer(instrumentation, loader -> loader == gameLoader, targets, transformation);
    }

    static EarlyStructuralTransformer installEarlyStructuralTransformer(
            Instrumentation instrumentation, java.util.function.Predicate<ClassLoader> loaders, Set<String> targets,
            EarlyStructuralTransformer.StructuralTransformation transformation) {
        Set<String> normalizedTargets = Set.copyOf(Objects.requireNonNull(targets, "targets").stream()
                .map(EarlyStructuralTransformer::binaryName).toList());
        if (normalizedTargets.isEmpty()) throw new IllegalArgumentException("At least one structural target is required");

        var alreadyLoaded = new ArrayList<String>();
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (loaders.test(type.getClassLoader()) && normalizedTargets.contains(type.getName())) alreadyLoaded.add(type.getName());
        }
        if (!alreadyLoaded.isEmpty()) {
            throw new IllegalStateException("Cannot install structural changes for already loaded class(es) " + alreadyLoaded
                    + ". Install the early transformer before class definition; retransformation cannot add fields/methods "
                    + "or change superclass/interfaces.");
        }

        EarlyStructuralTransformer transformer = new EarlyStructuralTransformer(loaders, normalizedTargets, transformation);
        TransformationRuntime.addTransformer(instrumentation, transformer, false);
        phaseDiagnostics = "Early structural transformer installed for " + normalizedTargets.size()
                + " target(s) in phase BEFORE_CLASS_DEFINITION; retransformation disabled";
        return transformer;
    }

    public static String phaseDiagnostics() {
        return phaseDiagnostics;
    }
}
