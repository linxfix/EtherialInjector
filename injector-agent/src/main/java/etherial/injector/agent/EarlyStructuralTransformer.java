package etherial.injector.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.security.ProtectionDomain;
import java.util.Objects;
import java.util.Set;

/**
 * Applies structural bytecode changes only while the JVM is defining a class.
 * JVM retransformation and redefinition cannot safely add members or alter a
 * superclass/interface list, so those requests fail before any bytes are sent
 * back to the JVM.
 */
public final class EarlyStructuralTransformer implements ClassFileTransformer {
    @FunctionalInterface
    public interface StructuralTransformation {
        byte[] transform(String binaryClassName, byte[] classBytes) throws Exception;
    }

    private static final String PHASE = "BEFORE_CLASS_DEFINITION";

    private final java.util.function.Predicate<ClassLoader> gameLoader;
    private final Set<String> targets;
    private final StructuralTransformation transformation;
    private volatile String diagnostics = "Early structural transformer is waiting in phase " + PHASE;

    public EarlyStructuralTransformer(ClassLoader gameLoader, Set<String> targets, StructuralTransformation transformation) {
        this(loader -> loader == Objects.requireNonNull(gameLoader, "gameLoader"), targets, transformation);
    }

    EarlyStructuralTransformer(java.util.function.Predicate<ClassLoader> gameLoader, Set<String> targets, StructuralTransformation transformation) {
        this.gameLoader = Objects.requireNonNull(gameLoader, "gameLoader");
        this.targets = Set.copyOf(Objects.requireNonNull(targets, "targets"));
        this.transformation = Objects.requireNonNull(transformation, "transformation");
    }

    public boolean canTransform(String className, ClassLoader loader, boolean loaded) {
        String binaryName = binaryName(className);
        if (!gameLoader.test(loader) || !targets.contains(binaryName)) return false;
        if (loaded) throw structuralPhaseError(binaryName);
        return true;
    }

    /** Executes a pre-definition transformation for callers that own class definition. */
    public byte[] premainTransform(String className, ClassLoader loader, boolean loaded, byte[] bytes) {
        String binaryName = binaryName(className);
        if (!canTransform(binaryName, loader, loaded)) return bytes;
        return transformBeforeDefinition(binaryName, bytes);
    }

    private byte[] transformBeforeDefinition(String binaryName, byte[] bytes) {
        try {
            byte[] transformed = transformation.transform(binaryName, Objects.requireNonNull(bytes, "bytes"));
            if (transformed == null) throw new IllegalStateException("Structural transformation returned null for " + binaryName);
            diagnostics = "Structural transformation applied to " + binaryName + " in phase " + PHASE;
            return transformed;
        } catch (IllegalStateException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalStateException("Structural transformation failed for " + binaryName + " in phase " + PHASE, error);
        }
    }

    public String diagnostics() {
        return diagnostics;
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                            ProtectionDomain protectionDomain, byte[] classfileBuffer) throws IllegalClassFormatException {
        String binaryName = binaryName(className);
        if (!gameLoader.test(loader) || !targets.contains(binaryName)) return null;
        if (classBeingRedefined != null) throw structuralPhaseFormatError(binaryName);
        return transformBeforeDefinition(binaryName, classfileBuffer);
    }

    private static IllegalStateException structuralPhaseError(String binaryName) {
        return new IllegalStateException(structuralPhaseMessage(binaryName));
    }

    private static IllegalClassFormatException structuralPhaseFormatError(String binaryName) {
        return new IllegalClassFormatException(structuralPhaseMessage(binaryName));
    }

    private static String structuralPhaseMessage(String binaryName) {
        return "Structural change requested for already loaded class " + binaryName
                + ". Adding fields/methods or changing superclass/interfaces must be installed before class definition; "
                + "loaded-class retransformation is unsupported by the JVM.";
    }

    static String binaryName(String className) {
        return Objects.requireNonNull(className, "className").replace('/', '.');
    }
}
