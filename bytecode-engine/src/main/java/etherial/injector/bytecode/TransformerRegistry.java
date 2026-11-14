package etherial.injector.bytecode;
import java.lang.instrument.ClassFileTransformer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
public final class TransformerRegistry {
    private final Map<String, ClassFileTransformer> transformers = new ConcurrentHashMap<>();
    public void register(String id, ClassFileTransformer transformer) { if (transformers.putIfAbsent(id, transformer) != null) throw new IllegalStateException("Transformer already registered: " + id); }
    public ClassFileTransformer remove(String id) { return transformers.remove(id); }
    public List<Map.Entry<String, ClassFileTransformer>> snapshot() { return List.copyOf(transformers.entrySet()); }
}
