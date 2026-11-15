package etherial.injector.agent;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EarlyStructuralTransformerTest {
    private static final String TARGET = "example.Target";

    @Test void transformsFieldsMethodsSuperclassAndInterfacesBeforeDefinition() {
        EarlyStructuralTransformer transformer = new EarlyStructuralTransformer(
                getClass().getClassLoader(), Set.of(TARGET), (name, bytes) -> addStructure(bytes));

        byte[] result = transformer.premainTransform(TARGET, getClass().getClassLoader(), false, emptyClass());
        ClassNode node = read(result);

        assertEquals("java/lang/Number", node.superName);
        assertTrue(node.interfaces.contains("java/io/Serializable"));
        assertTrue(node.fields.stream().map(field -> field.name).anyMatch("added"::equals));
        assertTrue(node.methods.stream().map(method -> method.name).anyMatch("addedMethod"::equals));
        assertTrue(transformer.diagnostics().contains("BEFORE_CLASS_DEFINITION"));
    }

    @Test void rejectsLoadedAndRetransformationStructuralRequestsWithActionableError() {
        EarlyStructuralTransformer transformer = new EarlyStructuralTransformer(
                getClass().getClassLoader(), Set.of(TARGET), (name, bytes) -> bytes);

        IllegalStateException loaded = assertThrows(IllegalStateException.class,
                () -> transformer.canTransform(TARGET, getClass().getClassLoader(), true));
        assertTrue(loaded.getMessage().contains("already loaded"));
        assertTrue(loaded.getMessage().contains("before class definition"));
        assertThrows(IllegalClassFormatException.class,
                () -> transformer.transform(getClass().getClassLoader(), TARGET.replace('.', '/'), String.class, null, emptyClass()));
    }

    @Test void premainTransformEnforcesTargetLoaderAndDefinitionPhase() {
        ClassLoader gameLoader = getClass().getClassLoader();
        EarlyStructuralTransformer transformer = new EarlyStructuralTransformer(
                gameLoader, Set.of(TARGET), (name, bytes) -> bytes);

        byte[] source = emptyClass();
        assertSame(source, transformer.premainTransform(TARGET, new ClassLoader() {}, false, source));
        IllegalStateException loaded = assertThrows(IllegalStateException.class,
                () -> transformer.premainTransform(TARGET, gameLoader, true, emptyClass()));
        assertTrue(loaded.getMessage().contains("already loaded"));
        assertTrue(loaded.getMessage().contains("before class definition"));
    }

    @Test void transformerReportsRedefinitionRejectionThroughJvmContract() {
        EarlyStructuralTransformer transformer = new EarlyStructuralTransformer(
                getClass().getClassLoader(), Set.of(TARGET), (name, bytes) -> bytes);

        IllegalClassFormatException error = assertThrows(IllegalClassFormatException.class,
                () -> transformer.transform(getClass().getClassLoader(), TARGET.replace('.', '/'), String.class, null, emptyClass()));
        assertTrue(error.getMessage().contains("already loaded"));
        assertTrue(error.getMessage().contains("before class definition"));
        assertTrue(error.getMessage().contains("retransformation is unsupported"));
    }

    @Test void managerInstallsNonRetransformingTransformerBeforeAnyTargetDefinition() {
        CapturingInstrumentation capturing = new CapturingInstrumentation();
        EarlyStructuralTransformer transformer = InstrumentationManager.installEarlyStructuralTransformer(
                capturing.instrumentation(), getClass().getClassLoader(), Set.of(TARGET), (name, bytes) -> bytes);

        assertNotNull(capturing.transformer);
        assertFalse(capturing.canRetransform);
        assertTrue(transformer.diagnostics().contains("BEFORE_CLASS_DEFINITION"));
        assertTrue(InstrumentationManager.phaseDiagnostics().contains("BEFORE_CLASS_DEFINITION"));
    }

    @Test void managerRejectsTargetsAlreadyLoadedBeforeInstalling() {
        Instrumentation instrumentation = (Instrumentation) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Instrumentation.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("getAllLoadedClasses")) return new Class<?>[]{AlreadyLoaded.class};
                    throw new AssertionError("Unexpected call: " + method);
                });

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> InstrumentationManager.installEarlyStructuralTransformer(instrumentation, getClass().getClassLoader(),
                        Set.of(AlreadyLoaded.class.getName()), (name, bytes) -> bytes));
        assertTrue(error.getMessage().contains("already loaded"));
        assertTrue(error.getMessage().contains("before class definition"));
    }

    private static byte[] emptyClass() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "example/Target", null, "java/lang/Object", null);
        writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] addStructure(byte[] source) {
        ClassNode node = read(source);
        node.superName = "java/lang/Number";
        node.interfaces.add("java/io/Serializable");
        node.fields.add(new FieldNode(Opcodes.ACC_PRIVATE, "added", "I", null, null));
        node.methods.add(new MethodNode(Opcodes.ACC_PUBLIC, "addedMethod", "()V", null, null));
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static final class AlreadyLoaded { }

    private static final class CapturingInstrumentation {
        private ClassFileTransformer transformer;
        private boolean canRetransform;

        Instrumentation instrumentation() {
            return (Instrumentation) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Instrumentation.class},
                    (proxy, method, arguments) -> {
                        if (method.getName().equals("getAllLoadedClasses")) return new Class<?>[0];
                        if (method.getName().equals("addTransformer")) {
                            transformer = (ClassFileTransformer) arguments[0];
                            canRetransform = (boolean) arguments[1];
                            return null;
                        }
                        throw new AssertionError("Unexpected call: " + method);
                    });
        }
    }
}
