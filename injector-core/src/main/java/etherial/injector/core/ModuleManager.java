package etherial.injector.core;
import etherial.injector.api.*;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.util.*;
public final class ModuleManager {
    private static final ObjectMapper JSON=new ObjectMapper();
    public record Loaded(ModuleMetadata metadata, EtherialModule instance, ModuleContext context, ModuleClassLoader loader, ModuleLifecycle state) {}
    private final Map<String,Loaded> modules=new LinkedHashMap<>();
    private final CompatibilityManager compatibility=new CompatibilityManager();
    private final java.util.function.Consumer<String> log;
    public ModuleManager(java.util.function.Consumer<String> log) { this.log=log; }
    public synchronized Loaded load(Path jar) throws Exception {
        if (!Files.isRegularFile(jar)) throw new IllegalArgumentException("Module JAR not found: "+jar);
        ModuleClassLoader loader=new ModuleClassLoader(jar, EtherialModule.class.getClassLoader());
        try {
            JsonNode root;
            try (var z=new java.util.zip.ZipFile(jar.toFile())) {
                var entry=z.getEntry("etherial-module.json"); if(entry==null) throw new IllegalArgumentException("Missing etherial-module.json");
                try(var in=z.getInputStream(entry)){root=JSON.readTree(in);}
            }
            List<String> deps=new ArrayList<>(); root.path("dependencies").forEach(x->deps.add(x.asText()));
            ModuleMetadata metadata=new ModuleMetadata(root.path("id").asText(),root.path("name").asText(),root.path("version").asText(),root.path("apiVersion").asText(),root.path("entrypoint").asText(),deps);
            if(metadata.id().isBlank()||metadata.entrypoint().isBlank()) throw new IllegalArgumentException("Required module metadata is missing");
            compatibility.checkApi(metadata.apiVersion());
            for(String dep:metadata.dependencies()) if(!modules.containsKey(dep)) throw new IllegalArgumentException("Missing dependency: "+dep);
            if(modules.containsKey(metadata.id())) throw new IllegalStateException("Module already loaded: "+metadata.id());
            Class<?> type=Class.forName(metadata.entrypoint(),true,loader);
            EtherialModule instance=(EtherialModule)type.getDeclaredConstructor().newInstance();
            ModuleContext context=new ModuleContext(log); instance.onLoad(context);
            Loaded result=new Loaded(metadata,instance,context,loader,ModuleLifecycle.LOADED); modules.put(metadata.id(),result); return result;
        } catch(Exception e) { try{loader.close();}catch(Exception close){e.addSuppressed(close);} throw e; }
    }
    public synchronized void enable(String id) throws Exception { Loaded m=require(id); m.instance().onEnable(); modules.put(id,new Loaded(m.metadata(),m.instance(),m.context(),m.loader(),ModuleLifecycle.ENABLED)); }
    public synchronized void disable(String id) throws Exception {
        Loaded m=require(id); if(m.state()!=ModuleLifecycle.ENABLED) return;
        Exception failure=null; try{m.instance().onDisable();}catch(Exception e){failure=e;}
        try{m.context().unregisterAll();}catch(Exception e){if(failure==null)failure=e;else failure.addSuppressed(e);}
        modules.put(id,new Loaded(m.metadata(),m.instance(),m.context(),m.loader(),ModuleLifecycle.DISABLED)); if(failure!=null)throw failure;
    }
    public synchronized Collection<Loaded> modules(){return List.copyOf(modules.values());}
    private Loaded require(String id){Loaded m=modules.get(id);if(m==null)throw new IllegalArgumentException("Unknown module: "+id);return m;}
}
