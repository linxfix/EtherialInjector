package etherial.injector.mixin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Consumer;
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
        List<String> notes = new ArrayList<>(List.of(
                "Delegated to the game-owned Sponge Mixin/MixinExtras runtime: " + String.join(", ", SUPPORTED_ANNOTATIONS),
                "Selector resolution remains owned by Mixin; annotation values are retained for diagnostics."));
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
            for (ParsedOperation parsed : metadata.operations) {
                Operation operation = parsed.operation();
                OperationDiagnostics operationDiagnostics = analyzeOperation(operation, false);
                notes.add(mixin + ": " + operationDiagnostics.message() + " selectors=" + parsed.values());
                if (!operationDiagnostics.supported()) {
                    unsupported.add(mixin + ": " + operationDiagnostics.message());
                    valid = false;
                }
            }
            if (valid) {
                supported.add(mixin);
            }
        }
        return new MixinDiagnostics(config.name(), mixins, supported, unsupported, notes);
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
        if (packageName == null || packageName.isBlank() || mixin.startsWith(packageName + ".")) return mixin;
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
                        return operationAnnotation(metadata, annotationDescriptor, (access & Opcodes.ACC_STATIC) == 0);
                    }
                };
            }

            @Override public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                return new FieldVisitor(Opcodes.ASM9) {
                    @Override public AnnotationVisitor visitAnnotation(String annotationDescriptor, boolean visible) {
                        return operationAnnotation(metadata, annotationDescriptor, false);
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

    /** Additive API: the original Operation constructor remains unchanged. Values include nested slices/selectors. */
    public record ParsedOperation(Operation operation, Map<String, Object> values) {
        public ParsedOperation { values = Map.copyOf(values); }
    }

    public List<ParsedOperation> readOperations(byte[] bytecode) {
        return List.copyOf(readMetadata(bytecode).operations);
    }

    private static AnnotationVisitor values(Consumer<Map<String, Object>> completed) {
        Map<String, Object> fields = new LinkedHashMap<>();
        return new AnnotationVisitor(Opcodes.ASM9) {
            @Override public void visit(String name, Object value) {
                if (value != null && value.getClass().isArray()) {
                    var array = new ArrayList<Object>();
                    for (int i = 0; i < java.lang.reflect.Array.getLength(value); i++) array.add(java.lang.reflect.Array.get(value, i));
                    fields.put(name, List.copyOf(array));
                } else fields.put(name, value);
            }
            @Override public void visitEnum(String name, String descriptor, String value) { fields.put(name, value); }
            @Override public AnnotationVisitor visitAnnotation(String name, String descriptor) {
                return values(value -> fields.put(name, value));
            }
            @Override public AnnotationVisitor visitArray(String name) { return array(value -> fields.put(name, value)); }
            @Override public void visitEnd() { completed.accept(java.util.Collections.unmodifiableMap(new LinkedHashMap<>(fields))); }
        };
    }

    private static AnnotationVisitor array(Consumer<List<Object>> completed) {
        List<Object> elements = new ArrayList<>();
        return new AnnotationVisitor(Opcodes.ASM9) {
            @Override public void visit(String name, Object value) { elements.add(value); }
            @Override public void visitEnum(String name, String descriptor, String value) { elements.add(value); }
            @Override public AnnotationVisitor visitAnnotation(String name, String descriptor) { return values(elements::add); }
            @Override public AnnotationVisitor visitArray(String name) { return array(elements::add); }
            @Override public void visitEnd() { completed.accept(List.copyOf(elements)); }
        };
    }

    private static AnnotationVisitor operationAnnotation(MixinMetadata metadata, String annotationDescriptor, boolean instance) {
        String annotation = annotationName(annotationDescriptor);
        if (!isMixinAnnotation(annotationDescriptor)) return null;
        if (!SUPPORTED_ANNOTATIONS.contains(annotation) && !annotationDescriptor.contains("/injection/")
                && !annotationDescriptor.contains("/injector/")) return null;
        return values(fields -> {
            Object rawAt = fields.get("at");
            List<?> ats = rawAt instanceof List<?> list ? list : rawAt == null ? List.of(Map.of()) : List.of(rawAt);
            if (ats.isEmpty()) ats = List.of(Map.of());
            for (Object raw : ats) {
                Map<?, ?> at = raw instanceof Map<?, ?> map ? map : Map.of();
                Object ordinal = at.containsKey("ordinal") ? at.get("ordinal") : fields.get("ordinal");
                Object slice = at.get("slice");
                if (slice == null) slice = sliceId(fields.get("slice"));
                Object locals = fields.get("locals");
                Operation operation = new Operation(annotation, text(at.get("value"), ""), instance,
                        Boolean.TRUE.equals(fields.get("cancellable")), locals != null && !"NO_CAPTURE".equals(locals) && !Boolean.FALSE.equals(locals),
                        ordinal instanceof Number number ? number.intValue() : -1, text(slice, ""), text(at.get("shift"), "NONE"));
                metadata.operations.add(new ParsedOperation(operation, fields));
            }
        });
    }

    private static Object sliceId(Object value) {
        if (value instanceof Map<?, ?> map) return map.get("id");
        if (value instanceof List<?> list && !list.isEmpty()) return sliceId(list.getFirst());
        return value;
    }

    private static String text(Object value, String fallback) { return value == null ? fallback : String.valueOf(value); }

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
        private final List<ParsedOperation> operations = new ArrayList<>();
    }
}
