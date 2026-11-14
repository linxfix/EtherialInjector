package etherial.injector.integration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class FabricSmokeTest {
    @Test void fabricMustBeExplicitlyProvisioned() { assertNull(System.getProperty("fabric.loader.version"),"This test suite does not launch Minecraft; provision a dedicated Fabric 1.21.11 test runtime before calling it an integration run."); }
}
