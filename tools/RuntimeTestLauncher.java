import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

/** Runs the same JUnit engine without Gradle's worker executor. */
public final class RuntimeTestLauncher {
    public static void main(String[] args) {
        var request = LauncherDiscoveryRequestBuilder.request();
        if (args.length == 0) {
            Set<Path> roots = Arrays.stream(System.getProperty("java.class.path").split(java.io.File.pathSeparator))
                    .map(Path::of).filter(path -> path.toString().replace('\\', '/').endsWith("/classes/java/test"))
                    .collect(Collectors.toSet());
            request.selectors(DiscoverySelectors.selectClasspathRoots(roots));
        } else for (String name : args) request.selectors(DiscoverySelectors.selectClass(name));
        var listener = new SummaryGeneratingListener();
        var launcher = LauncherFactory.create();
        launcher.registerTestExecutionListeners(listener);
        launcher.execute(request.build());
        var writer = new PrintWriter(System.out, true);
        listener.getSummary().printTo(writer);
        listener.getSummary().printFailuresTo(writer);
        if (listener.getSummary().getTestsFoundCount() == 0 || listener.getSummary().getTotalFailureCount() > 0) System.exit(1);
    }
}
