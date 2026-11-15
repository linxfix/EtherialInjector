package etherial.injector.agent;

import java.lang.instrument.*;
import java.security.ProtectionDomain;
import java.util.*;
import org.objectweb.asm.*;

final class DirectAsmTransformerV11 implements ClassFileTransformer {
    private final ClassLoader loader;
    private final Map<String, List<RuntimeInjection>> byTarget;
    private int applied;
    private DirectAsmTransformerV11(ClassLoader loader, List<RuntimeInjection.Target> targets) {
        this.loader = loader; this.byTarget = new HashMap<>();
        for (RuntimeInjection.Target target : targets) byTarget.put(target.className(), target.injections());
    }
    static String install(Instrumentation instrumentation, ClassLoader loader, List<RuntimeInjection.Target> targets) throws Exception {
        DirectAsmTransformerV11 transformer = new DirectAsmTransformerV11(loader, targets);
        TransformationRuntime.addTransformer(instrumentation, transformer, true);
        try {
            for (Class<?> type : instrumentation.getAllLoadedClasses()) {
                if (type.getClassLoader() != loader || !transformer.byTarget.containsKey(type.getName()) || !instrumentation.isModifiableClass(type)) continue;
                TransformationRuntime.retransformClasses(instrumentation, type);
            }
        } finally { TransformationRuntime.removeTransformer(instrumentation, transformer); }
        if (transformer.applied == 0) throw new IllegalStateException("No loaded V11 target method matched the requested injections");
        return "V11 direct ASM applied to " + transformer.applied + " target class(es)";
    }
    @Override public byte[] transform(ClassLoader actualLoader, String name, Class<?> type, ProtectionDomain domain, byte[] bytes) {
        if (actualLoader != loader || name == null) return null;
        List<RuntimeInjection> injections = byTarget.get(name.replace('/', '.')); if (injections == null) return null;
        ClassReader reader = new ClassReader(bytes); ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        boolean[] modified = {false};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String method, String descriptor, String signature, String[] exceptions) {
                MethodVisitor next = super.visitMethod(access, method, descriptor, signature, exceptions);
                List<RuntimeInjection> matches = injections.stream().filter(i -> {
                    if (i.methodName().equals(method)) return true;
                    try { return MethodResolverV11.resolve(type, i.methodName(), i.methodDescriptor()).getName().equals(method); }
                    catch (RuntimeException ignored) { return false; }
                })
                    .filter(i -> i.methodDescriptor() == null || i.methodDescriptor().equals(descriptor)).toList();
                if (matches.isEmpty()) return next;
                modified[0] = true;
                return new MethodVisitor(Opcodes.ASM9, next) {
                    @Override public void visitCode() { super.visitCode(); for (RuntimeInjection i : matches) if (i.at().equals("HEAD")) emit(i); }
                    @Override public void visitInsn(int opcode) { if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) for (RuntimeInjection i : matches) if (i.at().equals("TAIL")) emit(i); super.visitInsn(opcode); }
                    private void emit(RuntimeInjection i) {
                        String key = i.handlerClass() + "#" + i.handlerName() + i.handlerDescriptor();
                        super.visitLdcInsn(key);
                        super.visitVarInsn(Opcodes.ALOAD, 0);
                        Type[] args = Type.getArgumentTypes(descriptor);
                        pushInt(args.length); super.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
                        int slot = 1;
                        for (int index = 0; index < args.length; index++) {
                            Type arg = args[index]; super.visitInsn(Opcodes.DUP); pushInt(index);
                            super.visitVarInsn(arg.getOpcode(Opcodes.ILOAD), slot); box(arg);
                            super.visitInsn(Opcodes.AASTORE); slot += arg.getSize();
                        }
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, "etherial/injector/agent/RuntimeMixinBridgeV11", "dispatch", "(Ljava/lang/String;Ljava/lang/Object;[Ljava/lang/Object;)V", false);
                    }
                    private void pushInt(int value) { if (value < 6) super.visitInsn(Opcodes.ICONST_0 + value); else super.visitIntInsn(Opcodes.BIPUSH, value); }
                    private void box(Type type) {
                        if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) return;
                        String owner = switch (type.getSort()) { case Type.BOOLEAN -> "java/lang/Boolean"; case Type.BYTE -> "java/lang/Byte"; case Type.CHAR -> "java/lang/Character"; case Type.SHORT -> "java/lang/Short"; case Type.INT -> "java/lang/Integer"; case Type.FLOAT -> "java/lang/Float"; case Type.LONG -> "java/lang/Long"; case Type.DOUBLE -> "java/lang/Double"; default -> throw new IllegalArgumentException("Unsupported argument type " + type); };
                        super.visitMethodInsn(Opcodes.INVOKESTATIC, owner, "valueOf", "(" + type.getDescriptor() + ")L" + owner + ";", false);
                    }
                };
            }
        }, 0);
        if (!modified[0]) return null;
        applied++;
        return writer.toByteArray();
    }
}
