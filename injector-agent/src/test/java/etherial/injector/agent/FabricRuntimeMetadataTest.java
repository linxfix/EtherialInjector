package etherial.injector.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;

class FabricRuntimeMetadataTest {
    @Test void retainsDedicatedServerEntrypoints() throws Exception {
        var metadata = FabricRuntimeMetadata.read(modJar("{\"entrypoints\":{\"server\":[\"example.Server\"]}}", Map.of()));
        assertEquals(List.of("example.Server"), metadata.entrypoints().get("server"));
    }
    @Test
    void readsClientAndCommonEntrypointsMixinArraysRefmapsAndPlugins() throws Exception {
        Path jar = modJar("""
                {"id":"example","mixins":["common.mixins.json",{"config":"client.mixins.json"}],
                 "entrypoints":{"main":["example.Common",{"value":"example.AlsoCommon"}],"client":[{"value":"example.Client"}]}}
                """, Map.of(
                "common.mixins.json", "{\"refmap\":\"common.refmap.json\",\"plugin\":\"example.CommonPlugin\"}",
                "client.mixins.json", "{\"refmap\":\"client.refmap.json\",\"plugin\":\"example.ClientPlugin\"}"));

        FabricRuntimeMetadata metadata = FabricRuntimeMetadata.read(jar);

        assertEquals(List.of("common.mixins.json", "client.mixins.json"), metadata.mixinConfigs());
        assertEquals(List.of("common.refmap.json", "client.refmap.json"), metadata.refmaps());
        assertEquals(List.of("example.CommonPlugin", "example.ClientPlugin"), metadata.plugins());
        assertEquals(Map.of("main", List.of("example.Common", "example.AlsoCommon"), "client", List.of("example.Client")), metadata.entrypoints());
    }

    @Test
    void rejectsMalformedMetadata() throws Exception {
        Path jar = modJar("{\"mixins\":[{\"config\":42}]}", Map.of());

        assertThrows(IllegalArgumentException.class, () -> FabricRuntimeMetadata.read(jar));
    }

    @Test
    void rejectsEmptyFabricMetadataWithAnActionableError() throws Exception {
        var error = assertThrows(IllegalArgumentException.class, () -> FabricRuntimeMetadata.read(modJar("", Map.of())));
        assertTrue(error.getMessage().contains("Malformed Fabric metadata"));
        assertTrue(error.getMessage().contains("fabric.mod.json"));
    }

    @Test
    void rejectsEmptyMixinConfigWithAnActionableError() throws Exception {
        Path jar = modJar("{\"mixins\":\"example.mixins.json\"}", Map.of("example.mixins.json", ""));
        var error = assertThrows(IllegalArgumentException.class, () -> FabricRuntimeMetadata.read(jar));
        assertTrue(error.getMessage().contains("Malformed Fabric metadata"));
        assertTrue(error.getMessage().contains("example.mixins.json"));
    }

    @Test
    void rejectsUnsupportedLanguageAdapterWithTheAdapterName() throws Exception {
        Path jar = modJar("""
                {"entrypoints":{"main":[{"value":"isolated.Entrypoint","adapter":"custom"}]},
                 "languageAdapters":{"custom":"isolated.CustomAdapter"}}
                """, Map.of());
        var error = assertThrows(IllegalArgumentException.class,
                () -> new EntrypointRuntime(FabricRuntimeMetadata.read(jar)).loadEntrypoints(getClass().getClassLoader()));
        assertTrue(error.getMessage().contains("custom"));
        assertTrue(error.getMessage().contains("language adapter"));
    }

    @Test
    void rejectsMemberEntrypointWithActionableError() throws Exception {
        Path jar = modJar("{\"entrypoints\":{\"main\":[\"isolated.Entrypoint::initialize\"]}}", Map.of());
        var error = assertThrows(IllegalArgumentException.class,
                () -> new EntrypointRuntime(FabricRuntimeMetadata.read(jar)).loadEntrypoints(getClass().getClassLoader()));
        assertTrue(error.getMessage().contains("::"));
        assertTrue(error.getMessage().contains("language adapter"));
    }

    @Test
    void loadsEntrypointsWithTheProvidedClassLoader() throws Exception {
        Path classes = Files.createTempDirectory("entrypoint-classes");
        Path source = classes.resolve("isolated/Entrypoint.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "package isolated; public class Entrypoint { public Entrypoint() {} }", StandardCharsets.UTF_8);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-d", classes.toString(), source.toString()));
        Path jar = modJar("{\"entrypoints\":{\"main\":[\"isolated.Entrypoint\"]}}", Map.of());

        try (URLClassLoader loader = new URLClassLoader(new java.net.URL[] {classes.toUri().toURL()}, null)) {
            List<Object> entrypoints = new EntrypointRuntime(FabricRuntimeMetadata.read(jar)).loadEntrypoints(loader);
            assertEquals(1, entrypoints.size());
            assertEquals(loader, entrypoints.getFirst().getClass().getClassLoader());
        }
    }

    private static Path modJar(String metadata, Map<String, String> entries) throws IOException {
        Path jar = Files.createTempFile("fabric-runtime-metadata", ".jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            write(output, "fabric.mod.json", metadata);
            for (Map.Entry<String, String> entry : entries.entrySet()) write(output, entry.getKey(), entry.getValue());
        }
        return jar;
    }

    private static void write(JarOutputStream output, String name, String value) throws IOException {
        output.putNextEntry(new JarEntry(name));
        output.write(value.getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }
}
