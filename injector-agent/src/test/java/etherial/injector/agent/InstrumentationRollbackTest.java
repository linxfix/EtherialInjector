package etherial.injector.agent;

import org.junit.jupiter.api.Test;

import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.lang.reflect.Proxy;
import java.util.List;

import static etherial.injector.agent.TransformationJournal.*;
import static org.junit.jupiter.api.Assertions.*;

class InstrumentationRollbackTest {
    private final TransformationJournal journal = new TransformationJournal();
    private final FakeJvm jvm = new FakeJvm();

    @Test void redefineRestoresBytesWithoutInstallingATransformer() {
        Snapshot entry = record();
        RollbackResult result = journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.REDEFINE));
        assertEquals(Status.ROLLED_BACK, result.status());
        assertEquals(1, jvm.redefines);
        assertEquals(0, jvm.adds);
        assertArrayEquals(jvm.original, jvm.current);
    }

    @Test void retransformUsesScopedTemporaryTransformerAndAlwaysRemovesIt() {
        Snapshot entry = record();
        assertEquals(Status.ROLLED_BACK, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.RETRANSFORM)).status());
        assertEquals(1, jvm.retransforms);
        assertEquals(1, jvm.removes);
        assertNull(jvm.transformer);
    }

    @Test void failedRetransformRemovesTransformerAndLeavesEntryRetryable() {
        Snapshot entry = record();
        jvm.fail = true;
        assertEquals(Status.FAILED, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.RETRANSFORM)).status());
        assertEquals(1, jvm.removes);
        assertEquals(State.APPLIED, journal.snapshot().getFirst().state());
        jvm.fail = false;
        assertEquals(Status.ROLLED_BACK, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.RETRANSFORM)).status());
    }

    @Test void autoFallsBackToRetransformWhenRedefineIsUnavailable() {
        Snapshot entry = record();
        jvm.redefineSupported = false;
        assertEquals(Status.ROLLED_BACK, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.AUTO)).status());
        assertEquals(1, jvm.retransforms);
    }

    @Test void refusesUnsupportedOrUnmodifiableClassesWithoutMutation() {
        Snapshot entry = record();
        jvm.modifiable = false;
        assertEquals(Status.FAILED, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.AUTO)).status());
        jvm.modifiable = true;
        jvm.redefineSupported = false;
        jvm.retransformSupported = false;
        assertEquals(Status.FAILED, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.AUTO)).status());
        assertEquals(0, jvm.redefines + jvm.retransforms + jvm.adds);
    }

    @Test void defaultBackendRefusesWhenAuthoritativeCurrentBytesAreUnavailable() {
        Snapshot entry = record();
        RollbackResult result = journal.rollback(entry.id(), InstrumentationManager.rollbackBackend(jvm.instrumentation()));
        assertEquals(Status.FAILED, result.status());
        assertTrue(result.diagnostic().contains("authoritative"));
        assertEquals(0, jvm.redefines + jvm.retransforms);
    }

    @Test void refusesExternalChangesBeforeCallingJvmAndUsesSharedLock() {
        Snapshot entry = record();
        Object lock = new Object();
        var backend = InstrumentationManager.rollbackBackend(jvm.instrumentation(), type -> {
            assertTrue(Thread.holdsLock(lock));
            return TransformationJournalTest.bytes(FakeTarget.class.getName().replace('.', '/'), 3);
        }, lock, InstrumentationManager.RollbackMode.AUTO);
        assertEquals(Status.EXTERNAL_CHANGE, journal.rollback(entry.id(), backend).status());
        assertEquals(0, jvm.redefines + jvm.retransforms);
    }

    @Test void absentTargetDoesNotLoadClassOrUseWrongLoader() {
        Snapshot entry = journal.record(FakeTarget.class.getName(), new ClassLoader() {}, jvm.original,
                jvm.current, List.of(), Phase.ATTACH);
        assertEquals(Status.FAILED, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.AUTO)).status());
        assertEquals(0, jvm.redefines + jvm.retransforms);
    }

    @Test void missingCallbackAndChangedOutputCannotReportSuccess() {
        Snapshot entry = record();
        jvm.skipCallback = true;
        assertEquals(Status.FAILED, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.RETRANSFORM)).status());
        assertEquals(1, jvm.removes);
        jvm.skipCallback = false;
        jvm.ignoreOutput = true;
        assertEquals(Status.FAILED, journal.rollback(entry.id(), backend(InstrumentationManager.RollbackMode.RETRANSFORM)).status());
    }

    private Snapshot record() { return journal.record(FakeTarget.class, jvm.original, jvm.current, List.of(), Phase.ATTACH); }
    private RollbackBackend backend(InstrumentationManager.RollbackMode mode) {
        return InstrumentationManager.rollbackBackend(jvm.instrumentation(), type -> {
            assertSame(FakeTarget.class, type);
            return jvm.current;
        }, jvm, mode);
    }

    static final class FakeTarget {}

    private static final class FakeJvm {
        final byte[] original = TransformationJournalTest.bytes(FakeTarget.class.getName().replace('.', '/'), 1);
        byte[] current = TransformationJournalTest.bytes(FakeTarget.class.getName().replace('.', '/'), 2);
        ClassFileTransformer transformer;
        boolean redefineSupported = true, retransformSupported = true, modifiable = true, fail, skipCallback, ignoreOutput;
        int redefines, retransforms, adds, removes;

        Instrumentation instrumentation() {
            return (Instrumentation) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Instrumentation.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getAllLoadedClasses" -> new Class<?>[]{FakeTarget.class};
                        case "isModifiableClass" -> modifiable;
                        case "isRedefineClassesSupported" -> redefineSupported;
                        case "isRetransformClassesSupported" -> retransformSupported;
                        case "addTransformer" -> {
                            assertTrue((boolean) args[1]);
                            transformer = (ClassFileTransformer) args[0]; adds++; yield null;
                        }
                        case "removeTransformer" -> {
                            assertSame(transformer, args[0]);
                            transformer = null; removes++; yield true;
                        }
                        case "redefineClasses" -> {
                            redefines++;
                            if (fail) throw new UnmodifiableClassException("simulated JVM failure");
                            ClassDefinition definition = ((ClassDefinition[]) args[0])[0];
                            assertSame(FakeTarget.class, definition.getDefinitionClass());
                            current = definition.getDefinitionClassFile(); yield null;
                        }
                        case "retransformClasses" -> {
                            retransforms++;
                            if (fail) throw new UnmodifiableClassException("simulated JVM failure");
                            assertSame(FakeTarget.class, ((Class<?>[]) args[0])[0]);
                            if (!skipCallback) {
                                assertNull(transformer.transform(String.class.getClassLoader(), "java/lang/String", String.class, null, current));
                                byte[] output = transformer.transform(FakeTarget.class.getClassLoader(),
                                        FakeTarget.class.getName().replace('.', '/'), FakeTarget.class, null, current);
                                if (!ignoreOutput) current = output;
                            }
                            yield null;
                        }
                        default -> throw new AssertionError("Unexpected instrumentation call: " + method);
                    });
        }
    }
}
