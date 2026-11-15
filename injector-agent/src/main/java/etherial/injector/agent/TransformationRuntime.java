package etherial.injector.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.IllegalClassFormatException;
import java.security.ProtectionDomain;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static etherial.injector.agent.TransformationJournal.*;

/** Shared boundary for agent-owned transformations. It never uses resources as current class bytes. */
public final class TransformationRuntime {
    private static final Map<Instrumentation, TransformationRuntime> RUNTIMES = new IdentityHashMap<>();
    public static synchronized TransformationRuntime get(Instrumentation instrumentation) {
        return RUNTIMES.computeIfAbsent(Objects.requireNonNull(instrumentation), TransformationRuntime::new);
    }

    private final Instrumentation instrumentation;
    private final Object lock = new Object();
    private final TransformationJournal journal = new TransformationJournal();
    private final Map<ClassFileTransformer, ClassFileTransformer> wrappers = new IdentityHashMap<>();
    private final Set<Target> suspended = ConcurrentHashMap.newKeySet();
    private final ThreadLocal<Operation> operation = new ThreadLocal<>();
    private InstrumentationManager.CurrentClassBytes provider;
    private InstrumentationManager.RollbackMode mode = InstrumentationManager.RollbackMode.AUTO;
    private volatile String diagnostic = "";

    private TransformationRuntime(Instrumentation instrumentation) { this.instrumentation = instrumentation; }
    public Object coordinationLock() { return lock; }

    /** All external mutations and committed-byte observations must use coordinationLock(). */
    public void configureCurrentBytes(InstrumentationManager.CurrentClassBytes provider, InstrumentationManager.RollbackMode mode) {
        synchronized (lock) { this.provider = Objects.requireNonNull(provider); this.mode = Objects.requireNonNull(mode); }
    }

    public List<Snapshot> snapshot() { return journal.snapshot(); }
    public String limitations() {
        return "Rollback requires an authoritative current-byte provider configured through TransformationRuntime.configureCurrentBytes "
                + "and external mutations coordinated on coordinationLock(). Standard Instrumentation cannot read installed bytes. "
                + "SUBMITTED entries cannot be rolled back. Structural changes require restart. Rollback suspends owned transformers "
                + "for the restored target; it does not unregister game Mixin configs, URLs, registries or entrypoint side effects. "
                + "FullRuntime observes game-owned target definitions with partial coverage; no original bytes or successful definition confirmation. " + diagnostic;
    }

    private RollbackBackend backend() {
        return InstrumentationManager.rollbackBackend(instrumentation, type -> {
            if (provider == null) throw new UnsupportedOperationException("Configure an authoritative current-byte provider through "
                    + "TransformationRuntime.configureCurrentBytes and coordinate external transformations on coordinationLock(); otherwise restart");
            return provider.read(type);
        }, lock, mode);
    }

    private RollbackBackend guardedBackend() {
        RollbackBackend delegate = backend();
        return new RollbackBackend() {
            public Object coordinationLock() { return lock; }
            public byte[] currentBytes(Target target) throws Exception { return delegate.currentBytes(target); }
            public void restore(Target target, byte[] original) throws Exception {
                boolean wasSuspended = !suspended.add(target);
                try { delegate.restore(target, original); }
                catch (Exception | LinkageError error) {
                    if (!wasSuspended) suspended.remove(target);
                    throw error;
                }
            }
        };
    }

    public RollbackResult rollback(long id) { synchronized (lock) { return journal.rollback(id, guardedBackend()); } }
    public List<RollbackResult> rollbackAll() { synchronized (lock) { return journal.rollbackAll(guardedBackend()); } }

    public static void addTransformer(Instrumentation inst, ClassFileTransformer transformer, boolean retransform) {
        get(inst).add(transformer, retransform);
    }
    private void add(ClassFileTransformer transformer, boolean retransform) {
        synchronized (lock) {
            if (wrappers.containsKey(transformer)) throw new IllegalStateException("Owned transformer is already registered");
            ClassFileTransformer wrapper = new ClassFileTransformer() {
                @Override public byte[] transform(Module module, ClassLoader loader, String name, Class<?> type,
                                                  ProtectionDomain domain, byte[] bytes) throws IllegalClassFormatException {
                    return apply(module, loader, name, type, domain, bytes);
                }
                @Override public byte[] transform(ClassLoader loader, String name, Class<?> type,
                                                  ProtectionDomain domain, byte[] bytes) throws IllegalClassFormatException {
                    return apply(null, loader, name, type, domain, bytes);
                }
                private byte[] apply(Module module, ClassLoader loader, String name, Class<?> type,
                                     ProtectionDomain domain, byte[] bytes) throws IllegalClassFormatException {
                    if (name == null || suspended.contains(new Target(name, loader))) return null;
                    Operation active = operation.get();
                    if (active != null && (type == null || !active.targets.contains(new Target(name, loader)))) active = null;
                    byte[] before = bytes.clone();
                    try {
                        byte[] output = module == null ? transformer.transform(loader, name, type, domain, bytes)
                                : transformer.transform(module, loader, name, type, domain, bytes);
                        if (output != null && !Arrays.equals(before, output)) {
                            if (active != null) active.changed(name, loader, before, output, transformer.getClass().getSimpleName());
                            else journal.submitted(name, loader, before, output, List.of(transformer.getClass().getSimpleName()),
                                    type == null ? Phase.BEFORE_CLASS_DEFINITION : Phase.RETRANSFORM,
                                    "No successful coordinated JVM operation/final-byte observation; install a provider and use the owned pipeline");
                        }
                        return output;
                    } catch (IllegalClassFormatException | RuntimeException | Error error) {
                        if (active != null) active.failure = error;
                        diagnostic = "Transformer callback failed: " + error;
                        throw error;
                    }
                }
            };
            instrumentation.addTransformer(wrapper, retransform);
            wrappers.put(transformer, wrapper);
        }
    }

    public static boolean removeTransformer(Instrumentation inst, ClassFileTransformer transformer) {
        TransformationRuntime runtime = get(inst);
        synchronized (runtime.lock) {
            ClassFileTransformer wrapper = runtime.wrappers.get(transformer);
            if (wrapper == null) return false;
            boolean removed = inst.removeTransformer(wrapper);
            if (removed) runtime.wrappers.remove(transformer);
            return removed;
        }
    }

    public static void retransformClasses(Instrumentation inst, Class<?>... targets) throws Exception {
        TransformationRuntime runtime = get(inst);
        synchronized (runtime.lock) {
            if (runtime.operation.get() != null) throw new IllegalStateException("Nested owned JVM transformation is unsupported");
            Operation active = new Operation();
            for (Class<?> target : targets) active.targets.add(new Target(target.getName(), target.getClassLoader()));
            if (runtime.provider != null) for (Class<?> target : targets) {
                active.originals.put(new Target(target.getName(), target.getClassLoader()),
                        Objects.requireNonNull(runtime.provider.read(target), "Authoritative before bytes unavailable").clone());
            }
            runtime.operation.set(active);
            try {
                inst.retransformClasses(targets); // A throwing JVM operation never creates applied entries.
                if (active.failure != null) throw new IllegalStateException("Owned transformer callback failed; JVM may have ignored it. "
                        + "No successful transformation recorded; inspect callback cause and JOURNAL_SNAPSHOT before retrying", active.failure);
                for (var change : active.changes.entrySet()) {
                    Target target = change.getKey();
                    Change value = change.getValue();
                    if (runtime.provider == null) {
                        runtime.journal.submitted(target.className(), target.loader(), value.before, value.after, value.owners,
                                Phase.RETRANSFORM, "JVM operation returned, but original installed/final committed bytes are unavailable; "
                                        + "configure an authoritative provider before transformation or restart");
                    } else {
                        Class<?> type = Arrays.stream(targets).filter(t -> t.getName().equals(target.className())
                                && t.getClassLoader() == target.loader()).findFirst().orElseThrow();
                        runtime.journal.record(target.className(), target.loader(), active.originals.get(target),
                                Objects.requireNonNull(runtime.provider.read(type), "Authoritative after bytes unavailable"),
                                value.owners, Phase.RETRANSFORM);
                    }
                }
            } finally { runtime.operation.remove(); }
        }
    }

    /** Observes only selected FullRuntime targets, after the game loader's own Mixin pipeline. */
    void observeDefinitions(ClassLoader loader, Set<String> targets, List<String> configs) {
        if (targets.isEmpty()) return;
        synchronized (lock) {
            // Each registration may add targets; observers are config-scoped, not a second Mixin engine.
            ClassFileTransformer observer = new ClassFileTransformer() {
                @Override public byte[] transform(ClassLoader actual, String name, Class<?> type, ProtectionDomain domain, byte[] bytes) {
                    if (actual == loader && name != null && type == null && targets.contains(name.replace('/', '.'))) {
                        try { journal.observed(name, actual, bytes, configs); }
                        catch (RuntimeException error) { diagnostic = "FullRuntime observation failed: " + error; }
                    }
                    return null;
                }
            };
            instrumentation.addTransformer(observer, false);
        }
    }

    private static final class Operation {
        final Set<Target> targets = new HashSet<>();
        final Map<Target, byte[]> originals = new HashMap<>();
        final Map<Target, Change> changes = new LinkedHashMap<>();
        Throwable failure;
        void changed(String name, ClassLoader loader, byte[] before, byte[] after, String owner) {
            Change change = changes.computeIfAbsent(new Target(name, loader), ignored -> new Change(before));
            change.after = after.clone();
            change.owners.add(owner);
        }
    }
    private static final class Change {
        final byte[] before;
        byte[] after;
        final List<String> owners = new ArrayList<>();
        Change(byte[] before) { this.before = before; }
    }
}
