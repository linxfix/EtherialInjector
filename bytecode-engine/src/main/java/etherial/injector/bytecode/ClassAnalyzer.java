package etherial.injector.bytecode;
import org.objectweb.asm.*;
import java.util.*;
public final class ClassAnalyzer {
    public record MethodInfo(String name, String descriptor, int access) {}
    public record ClassInfo(String name, String superName, List<MethodInfo> methods) {}
    public ClassInfo analyze(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        List<MethodInfo> methods = new ArrayList<>();
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {}
            @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) { methods.add(new MethodInfo(name, descriptor, access)); return null; }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return new ClassInfo(reader.getClassName().replace('/', '.'), reader.getSuperName() == null ? null : reader.getSuperName().replace('/', '.'), List.copyOf(methods));
    }
    public boolean hasMethod(ClassInfo info, String name, String descriptor) { return info.methods().stream().anyMatch(m -> m.name().equals(name) && m.descriptor().equals(descriptor)); }
}
