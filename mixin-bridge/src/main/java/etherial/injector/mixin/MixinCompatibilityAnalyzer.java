package etherial.injector.mixin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Map;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/** Describes what is delegated to the game-owned Sponge Mixin and MixinExtras runtime. */
public final class MixinCompatibilityAnalyzer {
    private static final List<String> SUPPORTED_ANNOTATIONS = List.of(
            "@Inject", "@Redirect", "@ModifyArg", "@ModifyArgs", "@ModifyVariable", "@ModifyConstant",
            "@Accessor", "@Invoker", "@Shadow", "@WrapOperation", "@ModifyExpressionValue",
            "@ModifyReceiver", "@ModifyReturnValue", "@WrapWithCondition");
    private static final Set<String> SUPPORTED_AT_VALUES = Set.of("HEAD", "TAIL", "INVOKE", "FIELD", "RETURN");
    private static final Set<String> SUPPORTED_SHIFTS = Set.of("NONE", "BEFORE", "AFTER", "BY");
    private static final Set<String> POST_LOAD_STRUCTURAL = Set.of("@Accessor", "@Invoker");
    private static final Set<String> WITHOUT_AT = Set.of("@Accessor", "@Invoker", "@Shadow", "@ModifyConstant");

    public record Operation(String annotation, String at, boolean instanceHandler, boolean cancellable,
                            boolean locals, int ordinal, String slice, String shift) {
        public Operation {
            annotation = annotation == null ? "" : annotation.trim();
            at = at == null ? "" : at.trim().toUpperCase(Locale.ROOT);
            slice = slice == null ? "" : slice.trim();
            shift = shift == null ? "NONE" : shift.trim().toUpperCase(Locale.ROOT);
        }
    }

    public record OperationDiagnostics(boolean supported, String message) {}

    public List<String> supportedAnnotations() {
        return SUPPORTED_ANNOTATIONS;
    }

    public MixinDiagnostics analyze(MixinConfigReader.Config config, Set<String> loaded) {
        return analyze(config, loaded, Map.of());
    }

    /** Reads only annotation metadata; Sponge Mixin and MixinExtras still own all injection semantics. */
    public MixinDiagnostics analyze(MixinConfigReader.Config config, Set<String> loaded, Map<String, byte[]> mixinBytecode) {
        List<String> mixins = new ArrayList<>();
        for (String mixin : concat(config.mixins(), config.client(), config.server())) {
            mixins.add(qualifiedName(config.packageName(), mixin));
        }
        Set<String> loadedClasses = loaded == null ? Set.of() : Set.copyOf(loaded);
        List<String> supported = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        for (String mixin : mixins) {
            byte[] bytes = mixinBytecode.get(mixin);
            if (bytes == null) {
                unsupported.add(mixin + ": could not read mixin class bytecode for annotation validation");
                continue;
            }
            MixinMetadata metadata;
            try {
                metadata = readMetadata(bytes);
            } catch (IllegalArgumentException error) {
                unsupported.add(mixin + ": invalid mixin class bytecode: " + error.getMessage());
                continue;
            }
            boolean valid = true;
            if (metadata.targets.isEmpty()) {
                unsupported.add(mixin + ": missing @Mixin target classes");
                valid = false;
            }
            for (String target : metadata.targets) {
                if (loadedClasses.contains(target)) {
                    unsupported.add(mixin + ": target " + target + " is already loaded; register this Mixin config during the early bootstrap phase");
                    valid = false;
                }
            }
            for (Operation operation : metadata.operations) {
                OperationDiagnostics operationDiagnostics = analyzeOperation(operation, false);
                if (!operationDiagnostics.supported()) {
                    unsupported.add(mixin + ": " + operationDiagnostics.message());
                    valid = false;
                }
            }
            if (valid) {
                supported.add(mixin);
            }
        }
        return new MixinDiagnostics(config.name(), mixins, supported, unsupported, List.of(
                "Delegated to the game-owned Sponge Mixin/MixinExtras runtime: " + String.join(", ", SUPPORTED_ANNOTATIONS),
                "Selector resolution, instance handlers, cancellable callbacks, locals, ordinal, slice, and shift are not approximated by the injector."));
    }

    public OperationDiagnostics analyzeOperation(Operation operation, boolean targetAlreadyLoaded) {
        String annotation = normaliseAnnotation(operation.annotation());
        if (!SUPPORTED_ANNOTATIONS.contains(annotation)) {
            return new OperationDiagnostics(false, "Unsupported Mixin annotation " + operation.annotation()
                    + "; use a supported Sponge Mixin or MixinExtras annotation.");
        }
        if (!WITHOUT_AT.contains(annotation) && !SUPPORTED_AT_VALUES.contains(operation.at())) {
            return new OperationDiagnostics(false, "Unsupported @At value " + operation.at()
                    + "; this runtime accepts HEAD, TAIL, INVOKE, FIELD, and RETURN and delegates selection to Mixin.");
        }
        if (!SUPPORTED_SHIFTS.contains(operation.shift())) {
            return new OperationDiagnostics(false, "Unsupported @At shift " + operation.shift()
                    + "; use NONE, BEFORE, AFTER, or BY so Mixin can apply it.");
        }
        if (operation.ordinal() < -1) {
            return new OperationDiagnostics(false, "ordinal must be -1 (unspecified) or non-negative; Mixin resolves ordinal values.");
        }
        if (targetAlreadyLoaded && POST_LOAD_STRUCTURAL.contains(annotation)) {
            return new OperationDiagnostics(false, annotation + " can add an accessor/invoker member but the target is already loaded; "
                    + "install the config in the early bootstrap phase before class definition.");
        }
        List<String> features = new ArrayList<>();
        if (operation.instanceHandler()) features.add("instance handler");
        if (operation.cancellable()) features.add("cancellable callback");
        if (operation.locals()) features.add("locals");
        if (operation.ordinal() >= 0) features.add("ordinal=" + operation.ordinal());
        if (!operation.slice().isEmpty()) features.add("slice=" + operation.slice());
        if (!"NONE".equals(operation.shift())) features.add("shift=" + operation.shift());
        String detail = features.isEmpty() ? "default selector" : String.join(", ", features);
        return new OperationDiagnostics(true, annotation + " at " + operation.at() + " delegated to Sponge Mixin/MixinExtras (" + detail + ").");
    }

    private static String normaliseAnnotation(String annotation) {
        return annotation.startsWith("@") ? annotation : "@" + annotation;
    }

    @SafeVarargs
    private static List<String> concat(List<String>... lists) {
        return java.util.Arrays.stream(lists).flatMap(Collection::stream).toList();
    }

    private static String qualifiedName(String packageName, String mixin) {
        if (packageName == null || packageName.isBlank() || mixin.contains(".")) return mixin;
        return packageName + "." + mixin;
    }

    private static MixinMetadata readMetadata(byte[] bytes) {
        MixinMetadata metadata = new MixinMetadata();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                if (!"Lorg/spongepowered/asm/mixin/Mixin;".equals(descriptor)) return null;
                return mixinTargets(metadata);
            }

            @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                        return operationAnnotation(metadata, annotationDescriptor);
                    }
                };
            }

            @Override public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                return new FieldVisitor(Opcodes.ASM9) {
                    @Override public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                        return operationAnnotation(metadata, annotationDescriptor);
                    }
                };
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return metadata;
    }

    private static AnnotationVisitor mixinTargets(MixinMetadata metadata) {
        return new AnnotationVisitor(Opcodes.ASM9) {
            @Override public AnnotationVisitor visitArray(String name) {
                if (!name.equals("value") && !name.equals("targets")) return null;
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override public void visit(String ignored, Object value) { addTarget(metadata, value); }
                };
            }
        };
    }

    private static AnnotationVisitor operationAt(List<Operation> operations, int index) {
        return new AnnotationVisitor(Opcodes.ASM9) {
            @Override public AnnotationVisitor visitAnnotation(String name, String descriptor) {
                if (!name.equals("at") || !descriptor.equals("Lorg/spongepowered/asm/mixin/injection/At;")) return null;
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override public void visit(String key, Object value) {
                        if (key.equals("value")) {
                            Operation old = operations.get(index);
                            operations.set(index, new Operation(old.annotation(), String.valueOf(value), old.instanceHandler(), old.cancellable(), old.locals(), old.ordinal(), old.slice(), old.shift()));
                        }
                    }
                };
            }
        };
    }

    private static AnnotationVisitor operationAnnotation(MixinMetadata metadata, String annotationDescriptor) {
        String annotation = annotationName(annotationDescriptor);
        if (!isMixinAnnotation(annotationDescriptor) || !SUPPORTED_ANNOTATIONS.contains(annotation)) return null;
        metadata.operations.add(new Operation(annotation, "", false, false, false, -1, "", "NONE"));
        return operationAt(metadata.operations, metadata.operations.size() - 1);
    }

    private static void addTarget(MixinMetadata metadata, Object value) {
        if (value instanceof Type type) metadata.targets.add(type.getClassName());
        else if (value instanceof String target && !target.isBlank()) metadata.targets.add(target.replace('/', '.'));
    }

    private static String annotationName(String descriptor) {
        int start = descriptor.lastIndexOf('/') + 1;
        return "@" + descriptor.substring(start, descriptor.length() - 1);
    }

    private static boolean isMixinAnnotation(String descriptor) {
        return descriptor.startsWith("Lorg/spongepowered/asm/mixin/")
                || descriptor.startsWith("Lcom/llamalad7/mixinextras/");
    }

    private static final class MixinMetadata {
        private final List<String> targets = new ArrayList<>();
        private final List<Operation> operations = new ArrayList<>();
    }
}
