package etherial.injector.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JournalCommandTest {
    @Test void bothCommandEntriesExposeSnapshotsAndUnknownRollbackResults() throws Exception {
        Instrumentation inst = instrumentation();
        for (boolean v10 : new boolean[]{false, true}) {
            var snapshot = new ObjectMapper().readTree(command(v10, "JOURNAL_SNAPSHOT", "", inst));
            assertTrue(snapshot.path("entries").isArray());
            assertTrue(snapshot.path("limitations").asText().contains("authoritative"));
            var result = new ObjectMapper().readTree(command(v10, "JOURNAL_ROLLBACK", "999", inst));
            assertEquals("NOT_FOUND", result.path("results").get(0).path("status").asText());
            assertFalse(result.path("complete").asBoolean());
            assertTrue(new ObjectMapper().readTree(command(v10, "JOURNAL_ROLLBACK_ALL", "", inst))
                    .path("results").isEmpty());
        }
    }

    @Test void malformedRollbackIdExplainsHowToFindAnId() {
        for (String id : new String[]{"", "0", "-1", "abc", "9223372036854775808"}) {
            var error = assertThrows(IllegalArgumentException.class,
                    () -> command(false, "JOURNAL_ROLLBACK", id, instrumentation()));
            assertTrue(error.getMessage().contains("JOURNAL_SNAPSHOT"), error.toString());
        }
    }

    private static String command(boolean v10, String command, String payload, Instrumentation inst) throws Exception {
        return v10 ? AgentEntryV10.executeCommand(command, payload, inst) : AgentEntry.executeCommand(command, payload, inst);
    }

    private static Instrumentation instrumentation() {
        return (Instrumentation) Proxy.newProxyInstance(JournalCommandTest.class.getClassLoader(),
                new Class<?>[]{Instrumentation.class}, (proxy, method, args) -> {
                    throw new AssertionError("Snapshot/unknown ID must not access JVM: " + method);
                });
    }
}
