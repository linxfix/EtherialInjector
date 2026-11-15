package etherial.injector.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.instrument.Instrumentation;
import java.util.*;

final class JournalCommand {
    private JournalCommand() {}

    static String execute(String command, String payload, Instrumentation instrumentation) throws Exception {
        TransformationRuntime runtime = TransformationRuntime.get(instrumentation);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("command", command);
        report.put("limitations", runtime.limitations());
        if (command.equals("JOURNAL_SNAPSHOT")) {
            report.put("entries", runtime.snapshot().stream().map(entry -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", entry.id()); row.put("target", target(entry.target()));
                row.put("originalHash", entry.originalHash()); row.put("transformedHash", entry.transformedHash());
                row.put("mixins", entry.mixins()); row.put("phase", entry.phase().name());
                row.put("recordedAt", entry.recordedAt().toString()); row.put("state", entry.state().name());
                row.put("reversible", entry.reversible()); row.put("limitation", entry.limitation());
                return row;
            }).toList());
        } else {
            List<TransformationJournal.RollbackResult> results;
            if (command.equals("JOURNAL_ROLLBACK_ALL")) results = runtime.rollbackAll();
            else {
                long id;
                try {
                    id = Long.parseLong(payload == null ? "" : payload.trim());
                    if (id <= 0) throw new NumberFormatException();
                } catch (NumberFormatException error) {
                    throw new IllegalArgumentException("JOURNAL_ROLLBACK requires a positive entry ID; run JOURNAL_SNAPSHOT to find it", error);
                }
                results = List.of(runtime.rollback(id));
            }
            long succeeded = results.stream().filter(TransformationJournal.RollbackResult::successful).count();
            report.put("complete", succeeded == results.size());
            report.put("partial", succeeded > 0 && succeeded < results.size());
            report.put("succeeded", succeeded); report.put("failed", results.size() - succeeded);
            report.put("results", results.stream().map(result -> Map.of("id", result.id(), "target", target(result.target()),
                    "status", result.status().name(), "diagnostic", result.diagnostic())).toList());
        }
        return new ObjectMapper().writeValueAsString(report);
    }

    private static Object target(TransformationJournal.Target target) {
        if (target == null) return "unknown";
        ClassLoader loader = target.loader();
        return Map.of("className", target.className(), "loader", loader == null ? "bootstrap"
                : loader.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(loader)));
    }
}
