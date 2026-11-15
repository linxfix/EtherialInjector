package etherial.injector.mixin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Describes what is delegated to the game-owned Sponge Mixin and MixinExtras runtime. */
public final class MixinCompatibilityAnalyzer {
    private static final List<String> SUPPORTED_ANNOTATIONS = List.of(
            "@Inject", "@Redirect", "@ModifyArg", "@ModifyArgs", "@ModifyVariable", "@ModifyConstant",
            "@Accessor", "@Invoker", "@Shadow", "@WrapOperation", "@ModifyExpressionValue",
            "@ModifyReceiver", "@ModifyReturnValue", "@WrapWithCondition");
    private static final Set<String> SUPPORTED_AT_VALUES = Set.of("HEAD", "TAIL", "INVOKE", "FIELD", "RETURN");
    private static final Set<String> SUPPORTED_SHIFTS = Set.of("NONE", "BEFORE", "AFTER", "BY");
    private static final Set<String> POST_LOAD_STRUCTURAL = Set.of("@Accessor", "@Invoker");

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
        List<String> mixins = new ArrayList<>();
        for (String mixin : concat(config.mixins(), config.client(), config.server())) {
            mixins.add(qualifiedName(config.packageName(), mixin));
        }
        Set<String> loadedClasses = loaded == null ? Set.of() : Set.copyOf(loaded);
        List<String> supported = new ArrayList<>();
        List<String> unsupported = new ArrayList<>();
        for (String mixin : mixins) {
            if (loadedClasses.contains(mixin)) {
                unsupported.add(mixin + ": target is already loaded; register this Mixin config during the early bootstrap phase");
            } else {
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
        if (!SUPPORTED_AT_VALUES.contains(operation.at())) {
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
}
