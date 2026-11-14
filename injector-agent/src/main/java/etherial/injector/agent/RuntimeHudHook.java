package etherial.injector.agent;

import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RuntimeHudHook {
    private static final AtomicBoolean WARNED = new AtomicBoolean();
    private RuntimeHudHook() {}
    public static void render(Object hud, Object context) {
        try {
            ClassLoader loader = hud.getClass().getClassLoader();
            Class<?> clientType;
            try { clientType = Class.forName("net.minecraft.class_310", true, loader); }
            catch (ClassNotFoundException e) { clientType = Class.forName("net.minecraft.client.MinecraftClient", true, loader); }
            final Class<?> clientClass = clientType;
            Method getInstance = java.util.Arrays.stream(clientClass.getDeclaredMethods()).filter(m -> Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 0 && m.getReturnType() == clientClass).findFirst().orElseThrow();
            Object client = getInstance.invoke(null);
            Object renderer = findField(client, "textRenderer", "field_1772");
            Method fill = java.util.Arrays.stream(context.getClass().getMethods()).filter(m -> m.getParameterCount() == 5 && java.util.Arrays.stream(m.getParameterTypes()).allMatch(t -> t == int.class)).findFirst().orElseThrow();
            Method draw = java.util.Arrays.stream(context.getClass().getMethods()).filter(m -> m.getParameterCount() == 5 && m.getParameterTypes()[0].isInstance(renderer) && m.getParameterTypes()[1] == String.class).findFirst().orElseThrow();
            fill.invoke(context, 12, 12, 218, 58, 0xD9111530);
            fill.invoke(context, 12, 12, 16, 58, 0xFF00E5FF);
            draw.invoke(context, renderer, "ETHERIAL", 24, 20, 0xFF00E5FF);
            draw.invoke(context, renderer, "RUNTIME INJECTED", 24, 37, 0xFFFFFFFF);
        } catch (Throwable error) {
            if (WARNED.compareAndSet(false, true)) System.err.println("[ETHERIAL] HUD hook failed: " + error);
        }
    }
    private static Object findField(Object target, String... names) throws Exception {
        for (String name : names) try { Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(target); } catch (ReflectiveOperationException ignored) {}
        throw new NoSuchFieldException(String.join(" / ", names));
    }
}
