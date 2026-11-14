package etherial.injector.api;
import org.junit.jupiter.api.Test; import java.util.concurrent.atomic.AtomicInteger; import static org.junit.jupiter.api.Assertions.*;
class ModuleContextTest { @Test void closesHandler(){AtomicInteger n=new AtomicInteger();ModuleContext c=new ModuleContext(s->{});c.registerHandler("x",n::incrementAndGet);assertDoesNotThrow(c::unregisterAll);assertEquals(1,n.get());} @Test void rejectsDuplicate(){ModuleContext c=new ModuleContext(s->{});c.registerHandler("x",()->{});assertThrows(IllegalArgumentException.class,()->c.registerHandler("x",()->{}));} }
