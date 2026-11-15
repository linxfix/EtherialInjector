package etherial.injector.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MixinCompatibilityAnalyzerTest {
    private final MixinCompatibilityAnalyzer analyzer = new MixinCompatibilityAnalyzer();

    @Test
    void delegatesRequestedInjectionFamiliesToMixinAndMixinExtras() {
        assertTrue(analyzer.supportedAnnotations().containsAll(List.of(
                "@Redirect", "@ModifyArg", "@ModifyArgs", "@ModifyVariable", "@ModifyConstant",
                "@Accessor", "@Invoker", "@Shadow", "@Inject", "@WrapOperation",
                "@ModifyExpressionValue", "@ModifyReceiver", "@ModifyReturnValue")));

        var diagnostics = analyzer.analyze(config(), Set.of());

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

    private static MixinConfigReader.Config config() {
        return new MixinConfigReader.Config("example.mixins.json", "example", List.of("ExampleMixin"), List.of(), List.of());
    }
}
