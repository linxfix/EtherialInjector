package etherial.injector.agent;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class RuntimeMixinBridgeV11 {
    private static final Map<String, Method> HANDLERS = new ConcurrentHashMap<>();
    private static final Set<String> FAILED = ConcurrentHashMap.newKeySet();
    private RuntimeMixinBridgeV11() {}

    static void register(String key, Method handler) {
        if (!Modifier.isStatic(handler.getModifiers())) throw new IllegalArgumentException("V11 handlers must be static: " + handler);
        handler.setAccessible(true);
        HANDLERS.put(key, handler);
        FAILED.remove(key);
    }

    public static void dispatch(String key, Object target, Object[] arguments) {
        Method handler = HANDLERS.get(key);
        if (handler == null || FAILED.contains(key)) return;
        try {
            Class<?>[] types = handler.getParameterTypes();
            Object[] call = new Object[types.length];
            System.arraycopy(arguments, 0, call, 0, Math.min(arguments.length, call.length));
            if (call.length > arguments.length && types[call.length - 1].getName().equals("org.spongepowered.asm.mixin.injection.callback.CallbackInfo")) {
                call[call.length - 1] = types[call.length - 1].getConstructor(String.class, boolean.class).newInstance(key, false);
            }
            handler.invoke(null, call);
        } catch (Throwable error) {
            FAILED.add(key);
            Throwable cause = error instanceof java.lang.reflect.InvocationTargetException invocation && invocation.getCause() != null ? invocation.getCause() : error;
            System.err.println("[ETHERIAL] Disabled failing V11 handler " + key + ": " + cause);
            cause.printStackTrace(System.err);
        }
    }
}
