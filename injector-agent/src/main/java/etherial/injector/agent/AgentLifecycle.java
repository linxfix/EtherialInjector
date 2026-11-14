package etherial.injector.agent;
import java.util.concurrent.atomic.AtomicReference;
public final class AgentLifecycle {
    public enum State { NEW, INITIALIZING, ACTIVE, FAILED }
    private static final AtomicReference<State> STATE=new AtomicReference<>(State.NEW);
    private AgentLifecycle() {}
    public static boolean begin(){return STATE.compareAndSet(State.NEW,State.INITIALIZING)||STATE.compareAndSet(State.FAILED,State.INITIALIZING);}
    public static void active(){STATE.set(State.ACTIVE);}
    public static void failed(){STATE.set(State.FAILED);}
    public static State state(){return STATE.get();}
}
