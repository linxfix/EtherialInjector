package etherial.injector.agent;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import org.objectweb.asm.Type;

final class MethodResolverV11 {
    private MethodResolverV11() {}

    static Method resolve(Class<?> target, String requested, String descriptor) {
        Method exact = Arrays.stream(target.getDeclaredMethods())
            .filter(m -> m.getName().equals(requested) && (descriptor == null || Type.getMethodDescriptor(m).equals(descriptor)))
            .findFirst().orElse(null);
        if (exact != null) return exact;
        Method mapped = Arrays.stream(target.getDeclaredMethods())
            .filter(m -> m.getName().matches("method_[0-9]+"))
            .filter(m -> descriptor == null || Type.getMethodDescriptor(m).equals(descriptor))
            .findFirst().orElse(null);
        if (mapped == null) throw new IllegalArgumentException("Cannot resolve method '" + requested + "' on " + target.getName() + (descriptor == null ? "" : " " + descriptor));
        return mapped;
    }
}
