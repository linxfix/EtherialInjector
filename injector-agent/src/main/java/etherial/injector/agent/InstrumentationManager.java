package etherial.injector.agent;
import java.lang.instrument.Instrumentation;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Set;

public final class InstrumentationManager {
    private static volatile String phaseDiagnostics = "No early structural transformer installed";

    private InstrumentationManager() {}
    public static boolean retransformationSupported(Instrumentation i){return i.isRetransformClassesSupported();}
    public static boolean modifiable(Instrumentation i,Class<?> c){return i.isModifiableClass(c);}
    public static long loadedClassCount(Instrumentation i){return i.getAllLoadedClasses().length;}

    /**
     * Registers an incapable-of-retransformation transformer before any target
     * class is defined. Call this only from a genuine startup/premain phase.
     */
    public static EarlyStructuralTransformer installEarlyStructuralTransformer(
            Instrumentation instrumentation, ClassLoader gameLoader, Set<String> targets,
            EarlyStructuralTransformer.StructuralTransformation transformation) {
        Objects.requireNonNull(instrumentation, "instrumentation");
        Objects.requireNonNull(gameLoader, "gameLoader");
        Set<String> normalizedTargets = Set.copyOf(Objects.requireNonNull(targets, "targets").stream()
                .map(EarlyStructuralTransformer::binaryName).toList());
        if (normalizedTargets.isEmpty()) throw new IllegalArgumentException("At least one structural target is required");

        var alreadyLoaded = new ArrayList<String>();
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (type.getClassLoader() == gameLoader && normalizedTargets.contains(type.getName())) alreadyLoaded.add(type.getName());
        }
        if (!alreadyLoaded.isEmpty()) {
            throw new IllegalStateException("Cannot install structural changes for already loaded class(es) " + alreadyLoaded
                    + ". Install the early transformer before class definition; retransformation cannot add fields/methods "
                    + "or change superclass/interfaces.");
        }

        EarlyStructuralTransformer transformer = new EarlyStructuralTransformer(gameLoader, normalizedTargets, transformation);
        instrumentation.addTransformer(transformer, false);
        phaseDiagnostics = "Early structural transformer installed for " + normalizedTargets.size()
                + " target(s) in phase BEFORE_CLASS_DEFINITION; retransformation disabled";
        return transformer;
    }

    public static String phaseDiagnostics() {
        return phaseDiagnostics;
    }
}
