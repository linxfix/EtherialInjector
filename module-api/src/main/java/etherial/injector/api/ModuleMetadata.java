package etherial.injector.api;
import java.util.List;
public record ModuleMetadata(String id, String name, String version, String apiVersion, String entrypoint, List<String> dependencies) {
    public ModuleMetadata { dependencies = List.copyOf(dependencies); }
}
