package etherial.injector.bootstrap;
import com.sun.tools.attach.VirtualMachine;
import java.util.*;
public final class ProcessDiscovery {
    public record ProcessInfo(String pid,String displayName,String provider) {}
    public List<ProcessInfo> discover(){try{return VirtualMachine.list().stream().map(d->new ProcessInfo(d.id(),d.displayName()==null?"":d.displayName(),d.provider().name())).filter(p->{String n=p.displayName().toLowerCase(Locale.ROOT);return n.contains("minecraft")||n.contains("fabric")||n.contains("knotclient");}).toList();}catch(Exception e){throw new IllegalStateException("Cannot enumerate JVM processes: "+e.getMessage(),e);}}
}
