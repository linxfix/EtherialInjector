package etherial.injector.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;

/** Parsed Fabric metadata and the Mixin metadata it references. */
public final class FabricRuntimeMetadata {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<String> mixinConfigs;
    private final List<String> refmaps;
    private final List<String> plugins;
    private final Map<String, List<String>> entrypoints;

    private FabricRuntimeMetadata(List<String> mixinConfigs, List<String> refmaps, List<String> plugins,
                                  Map<String, List<String>> entrypoints) {
        this.mixinConfigs = List.copyOf(mixinConfigs);
        this.refmaps = List.copyOf(refmaps);
        this.plugins = List.copyOf(plugins);
        this.entrypoints = Collections.unmodifiableMap(new LinkedHashMap<>(entrypoints));
    }

    public static FabricRuntimeMetadata read(Path modJar) {
        try (JarFile jar = new JarFile(modJar.toFile())) {
            JsonNode fabric = readJson(jar, "fabric.mod.json");
            if (!fabric.isObject()) throw invalid("fabric.mod.json must contain a JSON object");
            List<String> configs = strings(fabric.path("mixins"), "mixins", "config");
            LinkedHashSet<String> refmaps = new LinkedHashSet<>();
            LinkedHashSet<String> plugins = new LinkedHashSet<>();
            for (String config : configs) {
                JsonNode mixin = readJson(jar, config);
                if (!mixin.isObject()) throw invalid(config + " must contain a JSON object");
                addOptionalString(mixin, "refmap", refmaps, config);
                addOptionalString(mixin, "plugin", plugins, config);
            }
            Map<String, List<String>> entrypoints = new LinkedHashMap<>();
            JsonNode declared = fabric.path("entrypoints");
            if (!declared.isMissingNode() && !declared.isObject()) throw invalid("entrypoints must be an object");
            for (String type : List.of("main", "client")) {
                List<String> values = strings(declared.path(type), "entrypoints." + type, "value");
                if (!values.isEmpty()) entrypoints.put(type, values);
            }
            return new FabricRuntimeMetadata(configs, List.copyOf(refmaps), List.copyOf(plugins), entrypoints);
        } catch (IOException error) {
            throw new IllegalArgumentException("Cannot read Fabric mod metadata from " + modJar, error);
        }
    }

    public List<String> mixinConfigs() { return mixinConfigs; }
    public List<String> refmaps() { return refmaps; }
    public List<String> plugins() { return plugins; }
    public Map<String, List<String>> entrypoints() { return entrypoints; }

    private static JsonNode readJson(JarFile jar, String name) throws IOException {
        var entry = jar.getJarEntry(name);
        if (entry == null || entry.isDirectory()) throw invalid("Missing " + name + " in " + jar.getName());
        try (InputStream input = jar.getInputStream(entry)) { return JSON.readTree(input); }
    }

    private static List<String> strings(JsonNode node, String field, String objectValue) {
        if (node.isMissingNode() || node.isNull()) return List.of();
        List<JsonNode> values = node.isArray() ? iterable(node) : List.of(node);
        List<String> result = new ArrayList<>();
        for (JsonNode value : values) {
            JsonNode text = value.isObject() ? value.get(objectValue) : value;
            if (text == null || !text.isTextual() || text.asText().isBlank()) {
                throw invalid(field + " must contain non-blank string values");
            }
            result.add(text.asText());
        }
        return List.copyOf(result);
    }

    private static List<JsonNode> iterable(JsonNode node) {
        List<JsonNode> values = new ArrayList<>();
        node.forEach(values::add);
        return values;
    }

    private static void addOptionalString(JsonNode json, String field, LinkedHashSet<String> out, String source) {
        JsonNode value = json.get(field);
        if (value == null || value.isNull()) return;
        if (!value.isTextual() || value.asText().isBlank()) throw invalid(source + "." + field + " must be a non-blank string");
        out.add(value.asText());
    }

    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException("Malformed Fabric metadata: " + message); }
}
