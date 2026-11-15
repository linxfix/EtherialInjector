package etherial.injector.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.junit.jupiter.api.Test;

class MixinCompatibilityAnalyzerTest {
    private final MixinCompatibilityAnalyzer analyzer = new MixinCompatibilityAnalyzer();

    @Test void parsesRealAnnotationArraysEnumsAndSelectorValues() {
        var diagnostics = analyzer.analyze(config(), Set.of(), Map.of("example.ExampleMixin", detailedMixin(2, "AFTER")));
        assertTrue(diagnostics.unsupported().isEmpty(), diagnostics.toString());
        String notes = diagnostics.notes().toString();
        for (String detail : List.of("cancellable callback", "instance handler", "locals", "ordinal=2", "slice=range", "shift=AFTER",
                "render()V", "Lexample/Target;call()V", "opcode=182", "by=1", "remap=false", "INVOKE", "RETURN")) {
            assertTrue(notes.contains(detail), "Missing " + detail + " in " + notes);
        }
    }

    @Test void rejectsInvalidOrdinalAndShiftFromBytecode() {
        assertTrue(analyzer.analyze(config(), Set.of(), Map.of("example.ExampleMixin", detailedMixin(-2, "NONE")))
                .unsupported().stream().anyMatch(s -> s.contains("ordinal")));
        assertTrue(analyzer.analyze(config(), Set.of(), Map.of("example.ExampleMixin", detailedMixin(0, "INVALID")))
                .unsupported().stream().anyMatch(s -> s.contains("shift")));
    }

    private static byte[] detailedMixin(int ordinal, String shift) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "example/ExampleMixin", null, "java/lang/Object", null);
        var mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        var targets = mixin.visitArray("targets"); targets.visit(null, "example.Target"); targets.visitEnd(); mixin.visitEnd();
        var method = writer.visitMethod(Opcodes.ACC_PUBLIC, "handler", "()V", null, null);
        var inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        inject.visit("cancellable", true);
        inject.visitEnum("locals", "Lorg/spongepowered/asm/mixin/injection/callback/LocalCapture;", "CAPTURE_FAILHARD");
        var methods = inject.visitArray("method"); methods.visit(null, "render()V"); methods.visitEnd();
        var ats = inject.visitArray("at");
        var at = ats.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "INVOKE"); at.visit("ordinal", ordinal); at.visit("slice", "range");
        at.visit("target", "Lexample/Target;call()V"); at.visit("opcode", 182); at.visit("by", 1); at.visit("remap", false);
        at.visitEnum("shift", "Lorg/spongepowered/asm/mixin/injection/At$Shift;", shift); at.visitEnd();
        at = ats.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/At;"); at.visit("value", "RETURN"); at.visitEnd(); ats.visitEnd();
        var slices = inject.visitArray("slice"); var slice = slices.visitAnnotation(null, "Lorg/spongepowered/asm/mixin/injection/Slice;");
        slice.visit("id", "range"); var from = slice.visitAnnotation("from", "Lorg/spongepowered/asm/mixin/injection/At;");
        from.visit("value", "HEAD"); from.visitEnd(); slice.visitEnd(); slices.visitEnd();
        inject.visitEnd(); method.visitEnd(); writer.visitEnd(); return writer.toByteArray();
    }

    @Test
    void delegatesRequestedInjectionFamiliesToMixinAndMixinExtras() {
        assertTrue(analyzer.supportedAnnotations().containsAll(List.of(
                "@Redirect", "@ModifyArg", "@ModifyArgs", "@ModifyVariable", "@ModifyConstant",
                "@Accessor", "@Invoker", "@Shadow", "@Inject", "@WrapOperation",
                "@ModifyExpressionValue", "@ModifyReceiver", "@ModifyReturnValue")));

        var diagnostics = analyzer.analyze(config(), Set.of(), Map.of("example.ExampleMixin", mixinBytecode()));

        assertEquals(List.of("example.ExampleMixin"), diagnostics.targets());
        assertTrue(diagnostics.supported().contains("example.ExampleMixin"));
        assertTrue(diagnostics.notes().stream().anyMatch(note -> note.contains("Mixin/MixinExtras")));
    }

    @Test
    void retainsMixinSelectorDetailsWithoutApproximatingThem() {
        var diagnostics = analyzer.analyzeOperation(new MixinCompatibilityAnalyzer.Operation(
                "@Redirect", "INVOKE", true, true, true, 2, "range", "AFTER"), false);

        assertTrue(diagnostics.supported());
        assertFalse(diagnostics.message().contains("ASM"));
        assertTrue(diagnostics.message().contains("instance handler"));
        assertTrue(diagnostics.message().contains("cancellable callback"));
        assertTrue(diagnostics.message().contains("locals"));
        assertTrue(diagnostics.message().contains("ordinal=2"));
        assertTrue(diagnostics.message().contains("slice=range"));
        assertTrue(diagnostics.message().contains("shift=AFTER"));
    }

    @Test
    void acceptsOnlySupportedAtSelectorsAndReportsPostLoadStructuralOperations() {
        assertTrue(analyzer.analyzeOperation(new MixinCompatibilityAnalyzer.Operation(
                "@ModifyConstant", "", false, false, false, -1, "", "NONE"), false).supported());
        assertTrue(analyzer.analyzeOperation(new MixinCompatibilityAnalyzer.Operation(
                "@ModifyConstant", "FIELD", false, false, false, -1, "", "NONE"), false).supported());
        assertTrue(analyzer.analyzeOperation(new MixinCompatibilityAnalyzer.Operation(
                "@Inject", "RETURN", false, false, false, -1, "", "BEFORE"), false).supported());
        assertFalse(analyzer.analyzeOperation(new MixinCompatibilityAnalyzer.Operation(
                "@Inject", "NEW", false, false, false, -1, "", "NONE"), false).supported());

        var diagnostics = analyzer.analyzeOperation(new MixinCompatibilityAnalyzer.Operation(
                "@Accessor", "HEAD", false, false, false, -1, "", "NONE"), true);

        assertFalse(diagnostics.supported());
        assertTrue(diagnostics.message().contains("already loaded"));
        assertTrue(diagnostics.message().contains("early"));
        assertTrue(diagnostics.message().contains("Accessor"));
    }

    @Test
    void readsMixinTargetsAndEveryClaimedAnnotationFromClassBytecode() {
        var diagnostics = analyzer.analyze(config(), Set.of("example.Target"),
                Map.of("example.ExampleMixin", mixinBytecode()));

        assertTrue(diagnostics.unsupported().stream().anyMatch(message -> message.contains("example.Target") && message.contains("already loaded")));
        assertFalse(diagnostics.unsupported().stream().anyMatch(message -> message.contains("requires @At")));
    }

    @Test
    void readsShadowAnnotationsFromFields() {
        var diagnostics = analyzer.analyze(config(), Set.of(),
                Map.of("example.ExampleMixin", mixinWithFieldShadowBytecode()));

        assertEquals(List.of("example.ExampleMixin"), diagnostics.supported());
    }

    private static byte[] mixinBytecode() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "example/ExampleMixin", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getType("Lexample/Target;"));
        targets.visitEnd();
        mixin.visitEnd();
        for (String annotation : List.of("Inject", "Redirect", "ModifyArg", "ModifyArgs", "ModifyVariable", "ModifyConstant",
                "Accessor", "Invoker", "Shadow", "WrapOperation", "ModifyExpressionValue", "ModifyReceiver",
                "ModifyReturnValue", "WrapWithCondition")) {
            var method = writer.visitMethod(Opcodes.ACC_PUBLIC, annotation.toLowerCase(), "()V", null, null);
            String owner = switch (annotation) {
                case "WrapOperation" -> "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";
                case "ModifyExpressionValue", "ModifyReceiver", "ModifyReturnValue", "WrapWithCondition" -> "Lcom/llamalad7/mixinextras/injector/" + annotation + ";";
                default -> "Lorg/spongepowered/asm/mixin/injection/" + annotation + ";";
            };
            if (annotation.equals("Accessor") || annotation.equals("Invoker") || annotation.equals("Shadow")) {
                owner = "Lorg/spongepowered/asm/mixin/gen/" + annotation + ";";
                if (annotation.equals("Shadow")) owner = "Lorg/spongepowered/asm/mixin/Shadow;";
            }
            AnnotationVisitor operation = method.visitAnnotation(owner, true);
            if (!(annotation.equals("Accessor") || annotation.equals("Invoker") || annotation.equals("Shadow"))) {
                AnnotationVisitor at = operation.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
                at.visit("value", switch (annotation) { case "Inject" -> "HEAD"; case "Redirect" -> "TAIL"; case "ModifyArg" -> "INVOKE"; case "ModifyArgs" -> "FIELD"; default -> "RETURN"; });
                at.visitEnd();
            }
            operation.visitEnd();
            method.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] mixinWithFieldShadowBytecode() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "example/ExampleMixin", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getType("Lexample/Target;"));
        targets.visitEnd();
        mixin.visitEnd();
        var field = writer.visitField(Opcodes.ACC_PRIVATE, "shadowed", "I", null, null);
        field.visitAnnotation("Lorg/spongepowered/asm/mixin/Shadow;", true).visitEnd();
        field.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static MixinConfigReader.Config config() {
        return new MixinConfigReader.Config("example.mixins.json", "example", List.of("ExampleMixin"), List.of(), List.of());
    }
}
