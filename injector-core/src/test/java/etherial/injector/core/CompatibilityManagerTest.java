package etherial.injector.core;
import org.junit.jupiter.api.Test; import static org.junit.jupiter.api.Assertions.*;
class CompatibilityManagerTest { @Test void acceptsApi(){assertDoesNotThrow(()->new CompatibilityManager().checkApi("1"));} @Test void rejectsApi(){assertThrows(IllegalArgumentException.class,()->new CompatibilityManager().checkApi("2"));} }
