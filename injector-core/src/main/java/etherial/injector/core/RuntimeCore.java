package etherial.injector.core;
import java.lang.instrument.Instrumentation;
import java.util.concurrent.atomic.AtomicReference;
public final class RuntimeCore {
    public enum State { NEW, READY, FAILED }
    private static final AtomicReference<State> STATE=new AtomicReference<>(State.NEW);
    private static volatile Instrumentation instrumentation;
    private static volatile ModuleManager modules;
    private RuntimeCore() {}
    public static synchronized void initialize(Instrumentation inst) { if(STATE.get()==State.READY){instrumentation=inst;return;} instrumentation=inst; modules=new ModuleManager(System.out::println); STATE.set(State.READY); }
    public static State state(){return STATE.get();}
    public static Instrumentation instrumentation(){return instrumentation;}
    public static ModuleManager modules(){if(modules==null)throw new IllegalStateException("Runtime core is not initialized");return modules;}
}
