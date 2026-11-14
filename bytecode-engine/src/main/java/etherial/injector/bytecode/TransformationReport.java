package etherial.injector.bytecode;
import java.time.Instant;
public record TransformationReport(String className, boolean accepted, String message, Instant timestamp) {
    public static TransformationReport of(String name, boolean accepted, String message) { return new TransformationReport(name, accepted, message, Instant.now()); }
}
