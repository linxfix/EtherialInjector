package etherial.injector.agent;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EarlyAgentFlowTest {
    @Test void bothPremainEntriesInstallBeforeGameLoaderExists() throws Exception {
        for (boolean v10 : new boolean[]{false, true}) {
            var installed = new ArrayList<ClassFileTransformer>();
            Instrumentation inst = instrumentation(installed);
            Path bytes = Files.createTempFile("early-target", ".class");
            Files.write(bytes, TransformationJournalTest.bytes("sample/Target", 2));
            Path plan = Files.createTempFile("early-plan", ".json");
            Files.writeString(plan, "{\"loaderClass\":\"java.net.URLClassLoader\",\"classes\":{\"sample.Target\":\""
                    + bytes.toString().replace("\\", "\\\\") + "\"}}");
            if (v10) AgentEntryV10.premain("structural=" + plan, inst);
            else AgentEntry.premain("structural=" + plan, inst);
            assertEquals(1, installed.size());
            try (var loader = new java.net.URLClassLoader(new java.net.URL[0])) {
                assertArrayEquals(Files.readAllBytes(bytes), installed.getFirst().transform(loader,
                        "sample/Target", null, null, TransformationJournalTest.bytes("sample/Target", 1)));
            }
            assertTrue(AgentEntry.executeCommand("STRUCTURAL_DIAGNOSTICS", "", inst).contains("BEFORE_CLASS_DEFINITION"));
        }
    }

    @Test void bothAttachEntriesAndCommandRejectStructuralRequestsBeforeReadingPlan() {
        Instrumentation inst = instrumentation(new ArrayList<>());
        assertThrows(IllegalStateException.class, () -> AgentEntry.agentmain("structural=missing.json", inst));
        assertThrows(IllegalStateException.class, () -> AgentEntryV10.agentmain("structural=missing.json", inst));
        Exception error = assertThrows(IllegalStateException.class,
                () -> AgentEntry.executeCommand("INSTALL_STRUCTURAL", "missing.json", inst));
        assertTrue(error.getMessage().contains("premain"), error.toString());
    }

    private static Instrumentation instrumentation(ArrayList<ClassFileTransformer> installed) {
        return (Instrumentation) Proxy.newProxyInstance(EarlyAgentFlowTest.class.getClassLoader(), new Class<?>[]{Instrumentation.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAllLoadedClasses" -> new Class<?>[0];
                    case "addTransformer" -> { assertEquals(false, args[1]); installed.add((ClassFileTransformer) args[0]); yield null; }
                    default -> throw new AssertionError(method.toString());
                });
    }
}
