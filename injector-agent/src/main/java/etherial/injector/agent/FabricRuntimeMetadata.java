package etherial.injector.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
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
    private final Map<String, List<Entrypoint>> entrypointDefinitions;

    private FabricRuntimeMetadata(List<String> mixinConfigs, List<String> refmaps, List<String> plugins,
                                  Map<String, List<Entrypoint>> entrypointDefinitions) {
        this.mixinConfigs = List.copyOf(mixinConfigs);
        this.refmaps = List.copyOf(refmaps);
        this.plugins = List.copyOf(plugins);
        this.entrypointDefinitions = immutableEntrypoints(entrypointDefinitions);
        Map<String, List<String>> values = new LinkedHashMap<>();
        this.entrypointDefinitions.forEach((type, definitions) ->
                values.put(type, definitions.stream().map(Entrypoint::value).toList()));
        this.entrypoints = Collections.unmodifiableMap(values);
    }

    public static FabricRuntimeMetadata read(Path modJar) {
        try (JarFile jar = new JarFile(modJar.toFile())) {
            JsonNode fabric = readJson(jar, "fabric.mod.json");
            if (fabric == null || !fabric.isObject()) throw invalid("fabric.mod.json must contain a JSON object");
            List<String> configs = strings(fabric.path("mixins"), "mixins", "config");
            LinkedHashSet<String> refmaps = new LinkedHashSet<>();
            LinkedHashSet<String> plugins = new LinkedHashSet<>();
            for (String config : configs) {
                JsonNode mixin = readJson(jar, config);
                if (mixin == null || !mixin.isObject()) throw invalid(config + " must contain a JSON object");
                addOptionalString(mixin, "refmap", refmaps, config);
                addOptionalString(mixin, "plugin", plugins, config);
            }
            Map<String, List<Entrypoint>> entrypoints = new LinkedHashMap<>();
            JsonNode declared = fabric.path("entrypoints");
            if (!declared.isMissingNode() && !declared.isObject()) throw invalid("entrypoints must be an object");
            for (String type : List.of("main", "client", "server")) {
                List<Entrypoint> values = entrypoints(declared.path(type), "entrypoints." + type);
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
    public Map<String, List<Entrypoint>> entrypointDefinitions() { return entrypointDefinitions; }

    public record Entrypoint(String value, String adapter) {}

    private static JsonNode readJson(JarFile jar, String name) throws IOException {
        var entry = jar.getJarEntry(name);
        if (entry == null || entry.isDirectory()) throw invalid("Missing " + name + " in " + jar.getName());
        try (InputStream input = jar.getInputStream(entry)) {
            return JSON.readTree(input);
        } catch (JsonProcessingException error) {
            throw invalid("Invalid JSON in " + name);
        }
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

    private static List<Entrypoint> entrypoints(JsonNode node, String field) {
        if (node.isMissingNode() || node.isNull()) return List.of();
        List<JsonNode> values = node.isArray() ? iterable(node) : List.of(node);
        List<Entrypoint> result = new ArrayList<>();
        for (JsonNode value : values) {
            JsonNode name = value.isObject() ? value.get("value") : value;
            JsonNode adapter = value.isObject() ? value.get("adapter") : null;
            if (name == null || !name.isTextual() || name.asText().isBlank()
                    || (adapter != null && (!adapter.isTextual() || adapter.asText().isBlank()))) {
                throw invalid(field + " must contain non-blank entrypoint values and adapters");
            }
            result.add(new Entrypoint(name.asText(), adapter == null ? "default" : adapter.asText()));
        }
        return List.copyOf(result);
    }

    private static Map<String, List<Entrypoint>> immutableEntrypoints(Map<String, List<Entrypoint>> entrypoints) {
        Map<String, List<Entrypoint>> copy = new LinkedHashMap<>();
        entrypoints.forEach((type, definitions) -> copy.put(type, List.copyOf(definitions)));
        return Collections.unmodifiableMap(copy);
    }

    private static void addOptionalString(JsonNode json, String field, LinkedHashSet<String> out, String source) {
        JsonNode value = json.get(field);
        if (value == null || value.isNull()) return;
        if (!value.isTextual() || value.asText().isBlank()) throw invalid(source + "." + field + " must be a non-blank string");
        out.add(value.asText());
    }

    private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException("Malformed Fabric metadata: " + message); }
}
