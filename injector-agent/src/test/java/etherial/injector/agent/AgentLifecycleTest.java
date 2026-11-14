package etherial.injector.agent;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class AgentLifecycleTest { @Test void lifecycleStartsNew(){assertEquals(AgentLifecycle.State.NEW,AgentLifecycle.state());} }
