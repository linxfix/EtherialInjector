package etherial.injector.agent;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Journal of successfully applied transformations. Call record only after the
 * owner has confirmed class definition/redefinition succeeded, with the final
 * bytes from the entire transformation pipeline (not just one Mixin's output).
 * Entries retain their defining loaders and original bytes until this journal
 * is released. No agent commands or transformation hooks are installed here.
 */
public final class TransformationJournal {
    public enum Phase { BEFORE_CLASS_DEFINITION, ATTACH, RETRANSFORM, REDEFINE }
    public enum State { SUBMITTED, APPLIED, ROLLED_BACK }
    public enum Status { ROLLED_BACK, ALREADY_ROLLED_BACK, EXTERNAL_CHANGE, NON_REVERSIBLE, UNCONFIRMED, NOT_FOUND, FAILED }

    public record Target(String className, ClassLoader loader) {
        public Target {
            className = Objects.requireNonNull(className, "className").replace('/', '.');
            if (className.isBlank()) throw new IllegalArgumentException("Empty class name");
        }
        @Override public boolean equals(Object other) {
            return other instanceof Target target && className.equals(target.className) && loader == target.loader;
        }
        @Override public int hashCode() { return 31 * className.hashCode() + System.identityHashCode(loader); }
    }

    public record Snapshot(long id, Target target, String originalHash, String transformedHash,
                           List<String> mixins, Phase phase, Instant recordedAt,
                           boolean reversible, String limitation, State state) {
        public Snapshot { mixins = List.copyOf(mixins); }
    }

    public record RollbackResult(long id, Target target, Status status, String diagnostic) {
        public boolean successful() { return status == Status.ROLLED_BACK || status == Status.ALREADY_ROLLED_BACK; }
    }

    /**
     * Must expose authoritative, committed class bytes, including external
     * changes, both before and after restore. Resource streams and the input of
     * a retransformation callback are NOT current-byte providers.
     * All class mutations and byte observations must share coordinationLock;
     * otherwise safe rollback cannot be guaranteed. restore must return only
     * after the JVM operation and the committed-byte observation have completed.
     */
    public interface RollbackBackend {
        default Object coordinationLock() { return this; }
        byte[] currentBytes(Target target) throws Exception;
        void restore(Target target, byte[] originalBytes) throws Exception;
    }

    private static final class Entry {
        final Snapshot metadata;
        final byte[] original;
        State state;
        Entry(Snapshot metadata, byte[] original) { this.metadata = metadata; this.original = original; this.state = metadata.state(); }
        Snapshot snapshot() {
            return new Snapshot(metadata.id(), metadata.target(), metadata.originalHash(), metadata.transformedHash(),
                    metadata.mixins(), metadata.phase(), metadata.recordedAt(), metadata.reversible(), metadata.limitation(), state);
        }
    }

    private final Map<Long, Entry> entries = new LinkedHashMap<>();
    private long nextId = 1;

    public synchronized Snapshot record(String className, ClassLoader loader, byte[] original, byte[] transformed,
                                        List<String> mixins, Phase phase) {
        Target target = new Target(className, loader);
        byte[] before = Objects.requireNonNull(original, "original").clone();
        byte[] after = Objects.requireNonNull(transformed, "transformed").clone();
        ClassNode originalClass = read(before), transformedClass = read(after);
        if (!target.className().equals(originalClass.name.replace('/', '.'))
                || !originalClass.name.equals(transformedClass.name)) {
            throw new IllegalArgumentException("Journal target must match both class files: " + target.className());
        }
        boolean reversible = structure(originalClass).equals(structure(transformedClass));
        Snapshot metadata = new Snapshot(nextId, target, hash(before), hash(after), mixins,
                Objects.requireNonNull(phase, "phase"), Instant.now(), reversible,
                reversible ? "" : "Structural changes cannot be undone for a loaded class by standard JVM redefine/retransform; restart required",
                State.APPLIED);
        entries.put(nextId++, new Entry(metadata, before));
        return metadata;
    }

    public Snapshot record(Class<?> target, byte[] original, byte[] transformed, List<String> mixins, Phase phase) {
        return record(target.getName(), target.getClassLoader(), original, transformed, mixins, phase);
    }

    /** Callback output is not proof of successful definition or of final installed bytes. */
    public synchronized Snapshot submitted(String name, ClassLoader loader, byte[] original, byte[] output,
                                           List<String> owners, Phase phase, String limitation) {
        Snapshot checked = record(name, loader, original, output, owners, phase);
        Snapshot submitted = new Snapshot(checked.id(), checked.target(), checked.originalHash(), checked.transformedHash(),
                checked.mixins(), phase, checked.recordedAt(), checked.reversible(),
                limitation + (checked.limitation().isEmpty() ? "" : "; " + checked.limitation()), State.SUBMITTED);
        entries.put(checked.id(), new Entry(submitted, original.clone()));
        return submitted;
    }

    /** Game-owned loader transformations reach Instrumentation after their original bytes are gone. */
    public synchronized Snapshot observed(String name, ClassLoader loader, byte[] output, List<String> configs) {
        Target target = new Target(name, loader);
        if (!target.className().equals(read(output).name.replace('/', '.'))) throw new IllegalArgumentException("Observed class name mismatch");
        Snapshot snapshot = new Snapshot(nextId++, target, "", hash(output), configs, Phase.BEFORE_CLASS_DEFINITION,
                Instant.now(), false, "Partial game-owned Mixin observation: original bytes and successful definition are unavailable; "
                + "restart with the mod installed to undo structural/config/entrypoint effects", State.SUBMITTED);
        entries.put(snapshot.id(), new Entry(snapshot, null));
        return snapshot;
    }

    public synchronized List<Snapshot> snapshot() {
        return entries.values().stream().map(Entry::snapshot).toList();
    }

    public RollbackResult rollback(long id, RollbackBackend backend) {
        Objects.requireNonNull(backend, "backend");
        // Keep the same lock order as a pipeline that records under its own lock.
        synchronized (backend.coordinationLock()) {
            synchronized (this) { return rollbackLocked(id, backend); }
        }
    }

    /** Reverse application order; a failure never hides results for other entries. */
    public List<RollbackResult> rollbackAll(RollbackBackend backend) {
        Objects.requireNonNull(backend, "backend");
        synchronized (backend.coordinationLock()) {
            synchronized (this) {
                var results = new ArrayList<RollbackResult>();
                for (long id : new ArrayList<>(entries.keySet()).reversed()) results.add(rollbackLocked(id, backend));
                return List.copyOf(results);
            }
        }
    }

    private RollbackResult rollbackLocked(long id, RollbackBackend backend) {
        Entry entry = entries.get(id);
        if (entry == null) return new RollbackResult(id, null, Status.NOT_FOUND, "No journal entry " + id);
        Snapshot metadata = entry.metadata;
        if (entry.state == State.ROLLED_BACK) return result(metadata, Status.ALREADY_ROLLED_BACK, "Already rolled back; no JVM operation performed");
        if (entry.state == State.SUBMITTED) return result(metadata, Status.UNCONFIRMED,
                "Rollback refused: submitted/observed bytes are not confirmed installed bytes. " + metadata.limitation());
        if (!metadata.reversible()) return result(metadata, Status.NON_REVERSIBLE, metadata.limitation());
        try {
            byte[] current = Objects.requireNonNull(backend.currentBytes(metadata.target()), "Current bytes unavailable; rollback refused");
            String currentHash = hash(current);
            if (!metadata.transformedHash().equals(currentHash)) {
                return result(metadata, Status.EXTERNAL_CHANGE, "Current hash " + currentHash
                        + " differs from recorded transformed hash " + metadata.transformedHash() + "; rollback refused");
            }
            backend.restore(metadata.target(), entry.original.clone());
            byte[] restored = Objects.requireNonNull(backend.currentBytes(metadata.target()), "Restored bytes unavailable");
            if (!metadata.originalHash().equals(hash(restored))) {
                return result(metadata, Status.FAILED, "JVM operation returned but restored hash was not confirmed; class may have changed");
            }
            entry.state = State.ROLLED_BACK;
            return result(metadata, Status.ROLLED_BACK, "Original hash restored and confirmed");
        } catch (Exception | LinkageError error) {
            return result(metadata, Status.FAILED, error.getClass().getSimpleName() + ": " + error.getMessage());
        }
    }

    private static RollbackResult result(Snapshot metadata, Status status, String diagnostic) {
        return new RollbackResult(metadata.id(), metadata.target(), status, diagnostic);
    }

    public static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static ClassNode read(byte[] bytes) {
        try {
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        } catch (RuntimeException error) { throw new IllegalArgumentException("Invalid journal class file", error); }
    }

    /** Conservative schema comparison; declaration order does not affect the JVM schema. */
    private static List<Object> structure(ClassNode node) {
        var result = new ArrayList<Object>();
        result.add(node.version);
        result.add(node.access);
        result.add(node.superName);
        result.add(node.interfaces.stream().sorted().toList());
        result.add(node.fields.stream().map(field -> field.name + ":" + field.desc + ":" + field.access).sorted().toList());
        result.add(node.methods.stream().map(method -> method.name + method.desc + ":" + method.access).sorted().toList());
        result.add(node.nestHostClass);
        result.add(node.nestMembers == null ? List.of() : node.nestMembers.stream().sorted().toList());
        result.add(node.permittedSubclasses == null ? List.of() : node.permittedSubclasses.stream().sorted().toList());
        result.add(node.recordComponents == null ? List.of() : node.recordComponents.stream().map(c -> c.name + ":" + c.descriptor).toList());
        return result;
    }
}
