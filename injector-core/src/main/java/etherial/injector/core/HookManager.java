package etherial.injector.core;
import java.lang.instrument.*;
import java.util.*;
public final class HookManager {
    private final Instrumentation instrumentation;
    private final Map<String,ClassFileTransformer> active=new HashMap<>();
    public HookManager(Instrumentation instrumentation) { this.instrumentation=instrumentation; }
    public synchronized void install(String id, ClassFileTransformer transformer) {
        if (!instrumentation.isRetransformClassesSupported()) throw new IllegalStateException("JVM does not support retransformation");
        if (active.containsKey(id)) throw new IllegalStateException("Hook already installed: "+id);
        instrumentation.addTransformer(transformer,true); active.put(id,transformer);
    }
    public synchronized void remove(String id) { ClassFileTransformer t=active.remove(id); if (t!=null) instrumentation.removeTransformer(t); }
}
