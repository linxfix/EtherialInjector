package etherial.injector.integration;

import etherial.injector.agent.AgentEntry;
import etherial.injector.agent.AgentEntryV10;
import etherial.injector.bootstrap.AttachManager;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Protocol/JVM smoke coverage; this does not provision Minecraft or Fabric. */
class FullRuntimeSmokeTest {
    @TempDir Path temp;

    @Test void routesSelectionsAndKeepsExplicitLegacyCommands() {
        assertEquals("HUD_TEST", AttachManager.commandFor(null));
        assertEquals("LOAD_FULL_RUNTIME", AttachManager.commandFor(Path.of("MOD.JAR")));
        assertEquals("LOAD_MIXIN_CONFIG", AttachManager.commandFor(Path.of("config.JSON")));
        assertEquals("LOAD_MODULE", AttachManager.commandFor(Path.of("module.bin")));
    }

    @Test void bothEntriesDispatchFullRuntimeAndReportMissingGameLoader() {
        for (Class<?> entry : new Class<?>[] {AgentEntry.class, AgentEntryV10.class}) {
            Exception error = assertThrows(Exception.class, () -> execute(entry, "LOAD_FULL_RUNTIME", jar(Map.of(
                    "fabric.mod.json", "{}")), instrumentation()));
            assertTrue(error.getMessage().contains("game classloader"), error.toString());
            assertTrue(error.getMessage().contains("Automatic legacy fallback was not attempted"), error.toString());
        }
    }

    @Test void legacyAliasesStillDispatchAndUnknownCommandsFail() throws Exception {
        for (Class<?> entry : new Class<?>[] {AgentEntry.class, AgentEntryV10.class}) {
            for (String command : new String[] {"LOAD_FABRIC_MOD", "LOAD_FABRIC_MOD_V11"}) {
                Exception error = assertThrows(Exception.class,
                        () -> execute(entry, command, temp.resolve("missing.jar"), instrumentation()));
                assertTrue(error.getMessage().contains("not found"), error.toString());
            }
            assertTrue(execute(entry, "NONE", null, instrumentation()).contains("active"));
            assertThrows(IllegalArgumentException.class, () -> execute(entry, "TYPO", null, instrumentation()));
            assertThrows(Exception.class, () -> execute(entry, "LOAD_MODULE", temp.resolve("missing.jar"), instrumentation()));
            assertThrows(Exception.class, () -> execute(entry, "LOAD_MIXIN_CONFIG", temp.resolve("missing.json"), instrumentation()));
        }
    }

    @Test void realJvmAttachConfirmsHandshakeAndPreservesCommandFailureDiagnostics() throws Exception {
        Path agent = Path.of(System.getProperty("etherial.agent.jar",
                "../injector-agent/build/libs/injector-agent-0.1.0-agent.jar")).toAbsolutePath();
        assertTrue(Files.isRegularFile(agent), "Build :injector-agent:jar before this smoke test: " + agent);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Path log = temp.resolve("child.log");
        String targetClasses = Path.of(Target.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        Process child = new ProcessBuilder(java, "-cp", targetClasses, Target.class.getName())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            AttachManager.AttachResult result = new AttachManager().attach(Long.toString(child.pid()), agent,
                    jar(Map.of("fabric.mod.json", "{}")), Duration.ofSeconds(20));
            assertFalse(result.confirmed(), result.toString());
            assertEquals("LOAD_FULL_RUNTIME", result.properties().get("command"), () -> result + "\n" + read(log));
            assertEquals("ACTIVE", result.properties().get("agent.state"));
            assertTrue(result.message().contains("game classloader"), result.toString());
        } finally {
            child.destroyForcibly();
            child.waitFor();
        }
    }

    public static class Target {
        public static void main(String[] args) throws Exception { System.in.read(); }
    }

    private static String read(Path path) {
        try { return Files.readString(path); } catch (Exception error) { return error.toString(); }
    }

    private static String execute(Class<?> entry, String command, Path payload, Instrumentation instrumentation) throws Exception {
        var method = entry.getDeclaredMethod("executeCommand", String.class, String.class, Instrumentation.class);
        method.setAccessible(true);
        try { return (String) method.invoke(null, command, payload == null ? "" : payload.toString(), instrumentation); }
        catch (java.lang.reflect.InvocationTargetException error) {
            if (error.getCause() instanceof Exception cause) throw cause;
            throw error;
        }
    }

    private static Instrumentation instrumentation() {
        return (Instrumentation) Proxy.newProxyInstance(FullRuntimeSmokeTest.class.getClassLoader(),
                new Class<?>[] {Instrumentation.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getAllLoadedClasses")) return new Class<?>[0];
                    throw new AssertionError("Unexpected instrumentation call: " + method);
                });
    }

    private Path jar(Map<String, String> entries) throws Exception {
        Path path = Files.createTempFile(temp, "mod", ".jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(path))) {
            for (var entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return path;
    }
}
