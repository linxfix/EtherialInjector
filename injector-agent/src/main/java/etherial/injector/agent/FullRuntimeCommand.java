package etherial.injector.agent;

import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;

/** Command boundary: registration is not proof that a loaded target was transformed. */
final class FullRuntimeCommand {
    private FullRuntimeCommand() {}

    static String load(Instrumentation instrumentation, Path modJar) throws Exception {
        if (!Files.isRegularFile(modJar)) throw new IllegalArgumentException("Mod JAR not found: " + modJar);
        try {
            return "[command=LOAD_FULL_RUNTIME, phase=ATTACH, backend=GAME_MIXIN] "
                    + RuntimeMixinLoaderV11.loadFabricMod(instrumentation, modJar)
                    + ". Config registration only; loaded targets were not retransformed. "
                    + "Entrypoints initialized through the explicit game-owned Fabric adapter. "
                    + "Structural changes require installation before class definition. "
                    + "Journal: JOURNAL_SNAPSHOT exposes owned transformations and partial game-owned definition observations; "
                    + "registration alone creates no applied entry. Rollback requires confirmed installed bytes and an authoritative provider; "
                    + "Mixin configs, URLs and entrypoint side effects require restart.";
        } catch (Exception | LinkageError error) {
            throw new IllegalStateException("[command=LOAD_FULL_RUNTIME, phase=ATTACH, backend=GAME_MIXIN] "
                    + error.getClass().getSimpleName() + ": " + error.getMessage()
                    + ". Automatic legacy fallback was not attempted: engine registration or entrypoint construction "
                    + "may already have changed runtime state. Check the game-owned Mixin/MixinExtras service and "
                    + "restart with the mod enabled before target class definition if necessary. "
                    + "Explicit legacy commands remain available.", error);
        }
    }
}
