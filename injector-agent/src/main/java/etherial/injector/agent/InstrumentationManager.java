package etherial.injector.agent;
import java.lang.instrument.Instrumentation;
public final class InstrumentationManager {
    private InstrumentationManager() {}
    public static boolean retransformationSupported(Instrumentation i){return i.isRetransformClassesSupported();}
    public static boolean modifiable(Instrumentation i,Class<?> c){return i.isModifiableClass(c);}
    public static long loadedClassCount(Instrumentation i){return i.getAllLoadedClasses().length;}
}
