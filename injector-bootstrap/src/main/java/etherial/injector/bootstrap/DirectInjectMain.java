package etherial.injector.bootstrap;

import java.nio.file.Path;
import java.time.Duration;

public final class DirectInjectMain {
    public static void main(String[] args) {
        if (args.length < 2) throw new IllegalArgumentException("Usage: DirectInjectMain <minecraft-pid> <agent-jar> [mod-jar]");
        Path agent = Path.of(args[1]);
        Path mod = args.length >= 3 ? Path.of(args[2]) : null;
        var result = new AttachManager().attach(args[0], agent, mod, Duration.ofSeconds(30));
        System.out.println(result.message());
        if (!result.confirmed()) System.exit(2);
    }
}
