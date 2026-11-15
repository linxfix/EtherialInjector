package etherial.injector.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static etherial.injector.agent.TransformationJournal.*;
import static org.junit.jupiter.api.Assertions.*;

class TransformationRuntimeTest {
    @Test void confirmedOperationUsesInstalledBeforeBytesAndRollbackDoesNotReapplyOwnedTransformers() throws Exception {
        Jvm jvm = new Jvm();
        var runtime = TransformationRuntime.get(jvm.inst);
        runtime.configureCurrentBytes(type -> jvm.current, InstrumentationManager.RollbackMode.RETRANSFORM);
        jvm.install();
        TransformationRuntime.retransformClasses(jvm.inst, TargetClass.class);
        var entry = runtime.snapshot().getFirst();
        assertEquals(State.APPLIED, entry.state());
        assertEquals(hash(jvm.original), entry.originalHash());
        assertEquals(Status.ROLLED_BACK, runtime.rollback(entry.id()).status());
        assertArrayEquals(jvm.original, jvm.current);
        TransformationRuntime.retransformClasses(jvm.inst, TargetClass.class);
        assertArrayEquals(jvm.original, jvm.current);
        assertEquals(1, runtime.snapshot().size());
    }

    @Test void providerlessCallbackOutputRemainsSubmittedAndCannotRestore() throws Exception {
        Jvm jvm = new Jvm(); jvm.install();
        TransformationRuntime.retransformClasses(jvm.inst, TargetClass.class);
        var runtime = TransformationRuntime.get(jvm.inst);
        var entry = runtime.snapshot().getFirst();
        assertEquals(State.SUBMITTED, entry.state());
        assertEquals(Status.UNCONFIRMED, runtime.rollback(entry.id()).status());
        assertArrayEquals(jvm.transformed, jvm.current);
    }

    @Test void failedJvmOperationNeverRecordsAppliedOutput() {
        Jvm jvm = new Jvm(); jvm.install(); jvm.fail = true;
        assertThrows(UnmodifiableClassException.class, () -> TransformationRuntime.retransformClasses(jvm.inst, TargetClass.class));
        assertTrue(TransformationRuntime.get(jvm.inst).snapshot().isEmpty());
        assertArrayEquals(jvm.original, jvm.current);
    }

    @Test void callbackExceptionSwallowedByJvmStillFailsTheOwnedOperation() {
        Jvm jvm = new Jvm(); jvm.callbackFail = true; jvm.install();
        var error = assertThrows(IllegalStateException.class,
                () -> TransformationRuntime.retransformClasses(jvm.inst, TargetClass.class));
        assertTrue(error.getMessage().contains("callback failed"));
        assertTrue(TransformationRuntime.get(jvm.inst).snapshot().isEmpty());
    }

    @Test void fullRuntimeDefinitionObservationHasNoInventedOriginalOrAppliedState() throws Exception {
        Jvm jvm = new Jvm();
        var runtime = TransformationRuntime.get(jvm.inst);
        runtime.observeDefinitions(TargetClass.class.getClassLoader(), java.util.Set.of(TargetClass.class.getName()), List.of("test.mixins.json"));
        assertNull(jvm.transformers.getFirst().transform(TargetClass.class.getClassLoader(), jvm.name, null, null, jvm.transformed));
        var entry = runtime.snapshot().getFirst();
        assertEquals("", entry.originalHash());
        assertEquals(State.SUBMITTED, entry.state());
        assertFalse(entry.reversible());
        assertEquals(Status.UNCONFIRMED, runtime.rollback(entry.id()).status());
    }

    static class TargetClass {}
    private static final class Jvm {
        final String name = TargetClass.class.getName().replace('.', '/');
        final byte[] original = TransformationJournalTest.bytes(name, 1);
        final byte[] transformed = TransformationJournalTest.bytes(name, 2);
        byte[] current = original;
        final List<ClassFileTransformer> transformers = new ArrayList<>();
        boolean fail, callbackFail;
        final Instrumentation inst = (Instrumentation) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{Instrumentation.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getAllLoadedClasses" -> new Class<?>[]{TargetClass.class};
                    case "isModifiableClass", "isRetransformClassesSupported" -> true;
                    case "isRedefineClassesSupported" -> false;
                    case "addTransformer" -> { transformers.add((ClassFileTransformer) args[0]); yield null; }
                    case "removeTransformer" -> transformers.remove(args[0]);
                    case "retransformClasses" -> {
                        byte[] pending = original;
                        for (var transformer : List.copyOf(transformers)) {
                            try {
                                byte[] output = transformer.transform(TargetClass.class.getClassLoader(), name, TargetClass.class, null, pending);
                                if (output != null) pending = output;
                            } catch (Exception ignored) { /* Instrumentation ignores callback exceptions. */ }
                        }
                        if (fail) throw new UnmodifiableClassException("simulated rejection after callback");
                        current = pending; yield null;
                    }
                    default -> throw new AssertionError(method.toString());
                });
        void install() {
            TransformationRuntime.addTransformer(inst, new ClassFileTransformer() {
                @Override public byte[] transform(ClassLoader loader, String name, Class<?> type,
                                                  java.security.ProtectionDomain domain, byte[] bytes) {
                    if (callbackFail) throw new IllegalStateException("simulated callback failure");
                    return transformed;
                }
            }, true);
        }
    }
}
