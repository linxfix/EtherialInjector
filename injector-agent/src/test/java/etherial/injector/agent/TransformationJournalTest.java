package etherial.injector.agent;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static etherial.injector.agent.TransformationJournal.*;
import static org.junit.jupiter.api.Assertions.*;

class TransformationJournalTest {
    private final ClassLoader loader = getClass().getClassLoader();
    private final TransformationJournal journal = new TransformationJournal();
    private final MemoryBackend backend = new MemoryBackend();

    @Test void recordsHashesPhaseMixinsAndImmutableSnapshots() {
        byte[] before = bytes("sample/Target", 1), after = bytes("sample/Target", 2);
        List<String> mixins = new ArrayList<>(List.of("sample.Mixin"));
        Snapshot entry = journal.record("sample.Target", loader, before, after, mixins, Phase.ATTACH);
        List<Snapshot> snapshot = journal.snapshot();
        before[0] = 0;
        after[0] = 0;
        mixins.clear();
        assertEquals(hash(bytes("sample/Target", 1)), entry.originalHash());
        assertEquals(hash(bytes("sample/Target", 2)), entry.transformedHash());
        assertEquals(List.of("sample.Mixin"), entry.mixins());
        assertEquals(Phase.ATTACH, entry.phase());
        assertEquals(State.APPLIED, entry.state());
        assertTrue(entry.reversible());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.clear());
        backend.current.put(entry.target(), bytes("sample/Target", 2));
        assertEquals(Status.ROLLED_BACK, journal.rollback(entry.id(), backend).status());
        assertArrayEquals(bytes("sample/Target", 1), backend.current.get(entry.target()));
        assertEquals(State.APPLIED, snapshot.getFirst().state());
        assertEquals(State.ROLLED_BACK, journal.snapshot().getFirst().state());
    }

    @Test void rollbackIsIdempotentAndDoesNotTouchBackendTwice() {
        Snapshot entry = record("sample.Target", 1, 2);
        assertEquals(Status.ROLLED_BACK, journal.rollback(entry.id(), backend).status());
        backend.current.clear();
        assertEquals(Status.ALREADY_ROLLED_BACK, journal.rollback(entry.id(), backend).status());
        assertEquals(1, backend.writes.size());
    }

    @Test void refusesExternalChangeEvenWhenItMatchesTheOriginal() {
        Snapshot entry = record("sample.Target", 1, 2);
        for (int value : new int[]{3, 1}) {
            backend.current.put(entry.target(), bytes("sample/Target", value));
            RollbackResult result = journal.rollback(entry.id(), backend);
            assertEquals(Status.EXTERNAL_CHANGE, result.status());
            assertTrue(result.diagnostic().contains("hash"));
            assertEquals(State.APPLIED, journal.snapshot().getFirst().state());
        }
        assertTrue(backend.writes.isEmpty());
    }

    @Test void rollbackAllUnwindsInReverseOrderAndReportsPartialFailures() {
        Snapshot first = record("sample.Target", 1, 2);
        Snapshot failed = record("sample.Failing", 1, 2);
        Snapshot last = record("sample.Target", 2, 3);
        backend.failing = failed.target();
        List<RollbackResult> results = journal.rollbackAll(backend);
        assertEquals(List.of(last.id(), failed.id(), first.id()), results.stream().map(RollbackResult::id).toList());
        assertEquals(List.of(Status.ROLLED_BACK, Status.FAILED, Status.ROLLED_BACK),
                results.stream().map(RollbackResult::status).toList());
        assertTrue(results.get(1).diagnostic().contains("simulated failure"));
        backend.failing = null;
        assertEquals(Status.ROLLED_BACK, journal.rollback(failed.id(), backend).status());
    }

    @Test void structuralChangesAreDetectedAndNeverSentToBackend() {
        byte[] before = bytes("sample/Target", 1);
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "sample/Target", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC, "added", "I", null, null).visitEnd();
        writer.visitEnd();
        Snapshot entry = journal.record("sample.Target", loader, before, writer.toByteArray(), List.of(), Phase.BEFORE_CLASS_DEFINITION);
        assertFalse(entry.reversible());
        assertEquals(Status.NON_REVERSIBLE, journal.rollback(entry.id(), backend).status());
        assertTrue(backend.writes.isEmpty());
    }

    @Test void loaderIdentitySeparatesSameNamedTargetsAndUnknownIdsAreReported() {
        Snapshot first = record("sample.Target", 1, 2);
        Snapshot other = journal.record("sample.Target", new ClassLoader() {}, bytes("sample/Target", 1),
                bytes("sample/Target", 2), List.of(), Phase.ATTACH);
        assertNotEquals(first.target(), other.target());
        assertEquals(Status.NOT_FOUND, journal.rollback(999, backend).status());
    }

    @Test void missingCurrentBytesAndUnconfirmedRestorationFailClosed() {
        Snapshot entry = record("sample.Target", 1, 2);
        backend.current.clear();
        assertEquals(Status.FAILED, journal.rollback(entry.id(), backend).status());
        backend.current.put(entry.target(), bytes("sample/Target", 2));
        backend.ignoreRestore = true;
        assertEquals(Status.FAILED, journal.rollback(entry.id(), backend).status());
        assertEquals(State.APPLIED, journal.snapshot().getFirst().state());
    }

    @Test void rejectsClassNameMismatchAndInvalidBytecodeWithoutRecording() {
        assertThrows(IllegalArgumentException.class, () -> journal.record("sample.Wrong", loader,
                bytes("sample/Target", 1), bytes("sample/Target", 2), List.of(), Phase.ATTACH));
        assertThrows(IllegalArgumentException.class, () -> journal.record("sample.Target", loader,
                new byte[0], bytes("sample/Target", 2), List.of(), Phase.ATTACH));
        assertTrue(journal.snapshot().isEmpty());
    }

    private Snapshot record(String name, int before, int after) {
        Snapshot entry = journal.record(name, loader, bytes(name.replace('.', '/'), before),
                bytes(name.replace('.', '/'), after), List.of("sample.Mixin"), Phase.ATTACH);
        backend.current.put(entry.target(), bytes(name.replace('.', '/'), after));
        return entry;
    }

    static byte[] bytes(String name, int value) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null);
        var method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "value", "()I", null, null);
        method.visitCode();
        method.visitLdcInsn(value);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static final class MemoryBackend implements RollbackBackend {
        final Map<Target, byte[]> current = new HashMap<>();
        final List<Target> writes = new ArrayList<>();
        Target failing;
        boolean ignoreRestore;
        public byte[] currentBytes(Target target) { return current.get(target); }
        public void restore(Target target, byte[] original) throws Exception {
            if (target.equals(failing)) throw new IOException("simulated failure");
            writes.add(target);
            if (!ignoreRestore) current.put(target, original);
        }
    }
}
