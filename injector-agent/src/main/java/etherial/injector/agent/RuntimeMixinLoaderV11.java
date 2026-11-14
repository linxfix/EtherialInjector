package etherial.injector.agent;

import java.io.*;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import java.util.regex.*;
import org.objectweb.asm.*;

final class RuntimeMixinLoaderV11 {
    private RuntimeMixinLoaderV11() {}

    static String loadFabricMod(Instrumentation instrumentation, Path jarPath) throws Exception {
        if (!Files.isRegularFile(jarPath)) throw new IllegalArgumentException("Mod JAR not found: " + jarPath);
        ClassLoader gameLoader = findGameLoader(instrumentation);
        if (gameLoader == null) throw new IllegalStateException("Fabric game classloader was not found");
        // Knot only delegates selected packages to the parent. Define the bridge in Knot
        // before the HUD is retransformed, or the first render crashes with NoClassDefFoundError.
        String bridgeName = "etherial.injector.agent.RuntimeMixinBridgeV11";
        String bridgeResource = bridgeName.replace('.', '/') + ".class";
        try (InputStream bridgeBytes = RuntimeMixinBridgeV11.class.getClassLoader().getResourceAsStream(bridgeResource)) {
            if (bridgeBytes == null) throw new IllegalStateException("Agent bridge bytecode is missing");
            var define = gameLoader.getClass().getMethod("defineClassFwd", String.class, byte[].class, int.class, int.class, java.security.CodeSource.class);
            define.setAccessible(true);
            byte[] bytes = bridgeBytes.readAllBytes();
            try { define.invoke(gameLoader, bridgeName, bytes, 0, bytes.length, null); }
            catch (java.lang.reflect.InvocationTargetException e) {
                if (!(e.getCause() instanceof LinkageError)) throw e;
            }
        }
        Class<?> visibleBridge = Class.forName(bridgeName, false, gameLoader);
        if (visibleBridge.getClassLoader() != gameLoader) throw new IllegalStateException("Runtime bridge is not visible to the Fabric game loader");
        var addUrl = gameLoader.getClass().getMethod("addUrlFwd", java.net.URL.class); addUrl.setAccessible(true); addUrl.invoke(gameLoader, jarPath.toUri().toURL());
        List<RuntimeInjection> parsed = new ArrayList<>();
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            String fabric = read(jar, "fabric.mod.json"); if (fabric == null) throw new IllegalArgumentException("fabric.mod.json is missing");
            for (String config : stringsField(fabric, "mixins")) parseConfig(jar, gameLoader, config, parsed);
        }
        if (parsed.isEmpty()) throw new IllegalArgumentException("No supported @Inject entries found in mod JAR");
        Map<String, List<RuntimeInjection>> grouped = new LinkedHashMap<>();
        for (RuntimeInjection injection : parsed) {
            Class<?> handlerClass = new java.net.URLClassLoader(new java.net.URL[]{jarPath.toUri().toURL()}, gameLoader).loadClass(injection.handlerClass());
            String key = injection.handlerClass() + "#" + injection.handlerName() + injection.handlerDescriptor();
            Class<?> bridge = Class.forName("etherial.injector.agent.RuntimeMixinBridgeV11", true, gameLoader);
            var register = bridge.getDeclaredMethod("register", String.class, java.lang.reflect.Method.class);
            register.setAccessible(true);
            register.invoke(null, key, Arrays.stream(handlerClass.getDeclaredMethods()).filter(m -> m.getName().equals(injection.handlerName())).findFirst().orElseThrow());
            grouped.computeIfAbsent(injection.targetClass(), ignored -> new ArrayList<>()).add(injection);
        }
        List<RuntimeInjection.Target> targets = grouped.entrySet().stream().map(e -> new RuntimeInjection.Target(e.getKey(), e.getValue())).toList();
        return DirectAsmTransformerV11.install(instrumentation, gameLoader, targets) + " [targets=" + grouped.keySet() + "]";
    }

    private static void parseConfig(JarFile jar, ClassLoader loader, String config, List<RuntimeInjection> out) throws IOException {
        String json = read(jar, config); if (json == null) return; String pkg = stringField(json, "package");
        for (String simple : stringsField(json, "client")) parseMixin(jar, loader, pkg + "." + simple, out);
        for (String simple : stringsField(json, "mixins")) parseMixin(jar, loader, pkg + "." + simple, out);
    }
    private static void parseMixin(JarFile jar, ClassLoader loader, String name, List<RuntimeInjection> out) throws IOException {
        String resource = name.replace('.', '/') + ".class"; try (InputStream input = jar.getInputStream(jar.getJarEntry(resource))) {
            final List<String> targets = new ArrayList<>();
            byte[] classBytes = input.readAllBytes();
            new ClassReader(classBytes).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                    if (!descriptor.equals("Lorg/spongepowered/asm/mixin/Mixin;")) return null;
                    return new AnnotationVisitor(Opcodes.ASM9) { @Override public AnnotationVisitor visitArray(String key) { return new AnnotationVisitor(Opcodes.ASM9) { @Override public void visit(String k, Object value) { if (value instanceof Type t) targets.add(t.getClassName()); } }; } };
                }
                @Override public MethodVisitor visitMethod(int access, String method, String descriptor, String sig, String[] exceptions) {
                    return new MethodVisitor(Opcodes.ASM9) { @Override public AnnotationVisitor visitAnnotation(String d, boolean visible) {
                        if (!d.equals("Lorg/spongepowered/asm/mixin/injection/Inject;")) return null;
                        return new AnnotationVisitor(Opcodes.ASM9) {
                            String at = "TAIL"; List<String> methods = new ArrayList<>();
                            @Override public void visit(String key, Object value) { if (key.equals("method")) methods.add(String.valueOf(value)); }
                            @Override public AnnotationVisitor visitArray(String key) { if (!key.equals("method")) return null; return new AnnotationVisitor(Opcodes.ASM9) { @Override public void visit(String ignored, Object value) { methods.add(String.valueOf(value)); } }; }
                            @Override public AnnotationVisitor visitAnnotation(String key, String annotationDescriptor) {
                                if (!key.equals("at")) return null;
                                return new AnnotationVisitor(Opcodes.ASM9) { @Override public void visit(String field, Object value) { if (field.equals("value")) at = String.valueOf(value); } };
                            }
                            @Override public void visitEnd() {
                                if (!at.equals("HEAD") && !at.equals("TAIL")) throw new IllegalArgumentException("V11 supports only @At(HEAD) and @At(TAIL), got: " + at);
                                String callback = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
                                if (!descriptor.endsWith(callback + ")V")) throw new IllegalArgumentException("Unsupported handler signature: " + descriptor);
                                String targetDescriptor = descriptor.substring(0, descriptor.length() - callback.length() - 2) + ")V";
                                for (String requested : methods) for (String target : targets) out.add(new RuntimeInjection(target, requested, targetDescriptor, at, name, method, descriptor));
                            }
                        };
                    }};
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
    }
    private static ClassLoader findGameLoader(Instrumentation i) { for (Class<?> c : i.getAllLoadedClasses()) if (c.getName().equals("net.minecraft.class_310") || c.getName().equals("net.minecraft.client.MinecraftClient")) return c.getClassLoader(); return null; }
    private static String read(JarFile jar, String path) throws IOException { var e = jar.getJarEntry(path); if (e == null) return null; try (InputStream in = jar.getInputStream(e)) { return new String(in.readAllBytes(), StandardCharsets.UTF_8); } }
    private static String stringField(String json, String key) { Matcher m = Pattern.compile("\\\"" + Pattern.quote(key) + "\\\"\\s*:\\s*\\\"([^\\\"]*)\\\"").matcher(json); return m.find() ? m.group(1) : ""; }
    private static List<String> stringsField(String json, String key) { Matcher m = Pattern.compile("\\\"" + Pattern.quote(key) + "\\\"\\s*:\\s*(\\\"([^\\\"]*)\\\"|\\[([^\\]]*)\\])").matcher(json); if (!m.find()) return List.of(); String s = m.group(2) == null ? m.group(3) : m.group(2); Matcher x = Pattern.compile("\\\"([^\\\"]+)\\\"").matcher(s); List<String> r = new ArrayList<>(); while (x.find()) r.add(x.group(1)); if (r.isEmpty() && m.group(2) != null) r.add(m.group(2)); return r; }
}
