package etherial.injector.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class MixinCompatibilityRuntimeTest {
    @Test
    void validatesConfigAndExposesMixinAndExtrasSupport() throws Exception {
        Path config = Files.createTempFile("compatibility", ".mixins.json");
        Files.writeString(config, "{\"package\":\"example\",\"mixins\":[\"ExampleMixin\"]}");
        var runtime = new MixinCompatibilityRuntime();

        var diagnostics = runtime.validateConfig(config);

        assertEquals("compatibility" + config.getFileName().toString().substring("compatibility".length()), diagnostics.config());
        assertTrue(runtime.supportedAnnotations().contains("@Redirect"));
        assertTrue(runtime.supportedAnnotations().contains("@WrapOperation"));
        assertEquals(diagnostics, runtime.diagnostics());
    }

    @Test
    void rejectsInvalidConfigBeforeTryingToRegisterItWithMixin() throws Exception {
        Path config = Files.createTempFile("compatibility-invalid", ".json");
        Files.writeString(config, "not json");

        var error = assertThrows(IllegalArgumentException.class, () -> new MixinCompatibilityRuntime().validateConfig(config));

        assertTrue(error.getMessage().contains("Malformed Mixin config"));
        assertTrue(error.getMessage().contains(config.toString()));
    }

    @Test
    void delegatesRegistrationToTheGameOwnedMixinBootstrap() {
        var error = assertThrows(IllegalStateException.class,
                () -> new MixinCompatibilityRuntime().registerConfig("example.mixins.json"));

        assertTrue(error.getMessage().contains("Install the game Mixin runtime"));
    }
}
