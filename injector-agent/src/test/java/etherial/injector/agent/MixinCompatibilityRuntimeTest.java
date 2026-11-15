package etherial.injector.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.junit.jupiter.api.Test;

class MixinCompatibilityRuntimeTest {
    @Test
    void validatesConfigAndExposesMixinAndExtrasSupport() throws Exception {
        Path directory = Files.createTempDirectory("compatibility");
        Path config = directory.resolve("compatibility.mixins.json");
        Files.writeString(config, "{\"package\":\"example\",\"mixins\":[\"ExampleMixin\"]}");
        Path mixin = directory.resolve("example/ExampleMixin.class");
        Files.createDirectories(mixin.getParent());
        Files.write(mixin, mixinBytecode());
        var runtime = new MixinCompatibilityRuntime();

        var diagnostics = runtime.validateConfig(config);

        assertEquals("compatibility" + config.getFileName().toString().substring("compatibility".length()), diagnostics.config());
        assertTrue(runtime.supportedAnnotations().contains("@Redirect"));
        assertTrue(runtime.supportedAnnotations().contains("@WrapOperation"));
        assertEquals(diagnostics, runtime.diagnostics());
    }

    @Test
    void reportsMixinTargetsThatWereAlreadyLoadedWhenValidatingConfig() throws Exception {
        Path directory = Files.createTempDirectory("compatibility-loaded-target");
        Path config = directory.resolve("compatibility.mixins.json");
        Files.writeString(config, "{\"package\":\"example\",\"mixins\":[\"ExampleMixin\"]}");
        Path mixin = directory.resolve("example/ExampleMixin.class");
        Files.createDirectories(mixin.getParent());
        Files.write(mixin, mixinBytecode());

        var diagnostics = new MixinCompatibilityRuntime().validateConfig(config, Set.of("example.Target"));

        assertTrue(diagnostics.unsupported().stream()
                .anyMatch(message -> message.contains("example.Target") && message.contains("already loaded")));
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

    private static byte[] mixinBytecode() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "example/ExampleMixin", null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getType("Lexample/Target;"));
        targets.visitEnd();
        mixin.visitEnd();
        var method = writer.visitMethod(Opcodes.ACC_PUBLIC, "inject", "()V", null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
        at.visit("value", "HEAD");
        at.visitEnd();
        inject.visitEnd();
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
