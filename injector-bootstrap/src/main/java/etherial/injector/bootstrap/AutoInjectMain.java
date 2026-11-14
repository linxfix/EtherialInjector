package etherial.injector.bootstrap;

import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class AutoInjectMain {
    private AutoInjectMain() {}

    public static void main(String[] args) {
        if (args.length != 2) {
            System.err.println("Usage: AutoInjectMain <agent-jar> <mod-jar>");
            System.exit(2);
        }

        Path agent = Path.of(args[0]).toAbsolutePath().normalize();
        Path mod = Path.of(args[1]).toAbsolutePath().normalize();
        if (!Files.isRegularFile(agent)) fail("Agent JAR not found: " + agent);
        if (!Files.isRegularFile(mod)) fail("Test mod JAR not found: " + mod);

        List<VirtualMachineDescriptor> candidates = new ArrayList<>(VirtualMachine.list());
        String self = Long.toString(ProcessHandle.current().pid());
        candidates.removeIf(vm -> vm.id().equals(self));
        candidates.sort(Comparator
            .comparingInt((VirtualMachineDescriptor vm) -> score(vm.displayName())).reversed()
            .thenComparing((VirtualMachineDescriptor vm) -> parsePid(vm.id()), Comparator.reverseOrder()));

        if (candidates.isEmpty()) fail("No attachable Java processes found. Start Fabric Minecraft first.");

        List<String> failures = new ArrayList<>();
        for (VirtualMachineDescriptor vm : candidates) {
            String label = vm.displayName().isBlank() ? "Java process" : vm.displayName();
            System.out.println("Trying PID " + vm.id() + " (" + label + ")...");
            var result = new AttachManager().attach(vm.id(), agent, mod, Duration.ofSeconds(12));
            if (result.confirmed()) {
                System.out.println("SUCCESS PID " + vm.id() + ": " + result.message());
                return;
            }
            failures.add("PID " + vm.id() + ": " + result.message());
        }

        System.err.println("Fabric Minecraft was not injected:");
        failures.forEach(error -> System.err.println("  " + error));
        System.exit(1);
    }

    private static int score(String displayName) {
        String name = displayName.toLowerCase(Locale.ROOT);
        if (name.contains("knotclient")) return 100;
        if (name.contains("fabric") || name.contains("minecraft")) return 80;
        if (name.contains("launcher")) return -10;
        return 0;
    }

    private static long parsePid(String pid) {
        try { return Long.parseLong(pid); }
        catch (NumberFormatException ignored) { return 0; }
    }

    private static void fail(String message) {
        System.err.println(message);
        System.exit(1);
    }
}
