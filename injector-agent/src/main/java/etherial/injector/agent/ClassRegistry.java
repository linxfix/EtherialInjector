package etherial.injector.agent;
import java.lang.instrument.Instrumentation;
import java.util.*;
public final class ClassRegistry {
    private ClassRegistry() {}
    public static List<String> loadedClassNames(Instrumentation i,String prefix){return Arrays.stream(i.getAllLoadedClasses()).map(Class::getName).filter(n->prefix==null||n.startsWith(prefix)).sorted().toList();}
}
