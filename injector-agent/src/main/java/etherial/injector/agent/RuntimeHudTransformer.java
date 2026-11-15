package etherial.injector.agent;

import java.lang.instrument.*;
import java.security.ProtectionDomain;
import java.util.concurrent.atomic.AtomicBoolean;
import org.objectweb.asm.*;

final class RuntimeHudTransformer implements ClassFileTransformer {
    private static final AtomicBoolean INSTALLED = new AtomicBoolean();
    private static volatile boolean transformed;
    private RuntimeHudTransformer() {}

    static String install(Instrumentation inst) throws Exception {
        if (!inst.isRetransformClassesSupported()) throw new IllegalStateException("This JVM does not support class retransformation");
        RuntimeHudTransformer transformer = new RuntimeHudTransformer();
        TransformationRuntime.addTransformer(inst, transformer, true);
        Class<?> hud = java.util.Arrays.stream(inst.getAllLoadedClasses()).filter(c -> c.getName().equals("net.minecraft.class_329") || c.getName().equals("net.minecraft.client.gui.hud.InGameHud")).findFirst().orElse(null);
        if (hud == null) { TransformationRuntime.removeTransformer(inst, transformer); throw new IllegalStateException("InGameHud is not loaded; open a world or the game HUD first"); }
        if (!inst.isModifiableClass(hud)) { TransformationRuntime.removeTransformer(inst, transformer); throw new IllegalStateException("InGameHud cannot be retransformed by this JVM"); }
        try { TransformationRuntime.retransformClasses(inst, hud); }
        catch (Throwable e) { TransformationRuntime.removeTransformer(inst, transformer); throw e; }
        if (!transformed) { TransformationRuntime.removeTransformer(inst, transformer); throw new IllegalStateException("Could not find the HUD render method; unsupported Minecraft mappings/version"); }
        INSTALLED.set(true);
        return "Runtime HUD hook applied to " + hud.getName();
    }

    @Override public byte[] transform(ClassLoader loader, String name, Class<?> type, ProtectionDomain domain, byte[] bytes) {
        if (name == null || !(name.equals("net/minecraft/class_329") || name.equals("net/minecraft/client/gui/hud/InGameHud"))) return null;
        ClassReader reader = new ClassReader(bytes);
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override public MethodVisitor visitMethod(int access, String methodName, String descriptor, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, methodName, descriptor, signature, exceptions);
                boolean render = (methodName.equals("method_1753") || methodName.equals("render")) && descriptor.endsWith(")V") && descriptor.contains("DrawContext") ||
                    (methodName.equals("method_1753") || methodName.equals("render")) && descriptor.equals("(Lnet/minecraft/class_332;Lnet/minecraft/class_9779;)V");
                if (!render) return mv;
                return new MethodVisitor(Opcodes.ASM9, mv) {
                    @Override public void visitInsn(int opcode) {
                        if (opcode == Opcodes.RETURN) {
                            super.visitVarInsn(Opcodes.ALOAD, 0);
                            super.visitVarInsn(Opcodes.ALOAD, 1);
                            super.visitMethodInsn(Opcodes.INVOKESTATIC, "etherial/injector/agent/RuntimeHudHook", "render", "(Ljava/lang/Object;Ljava/lang/Object;)V", false);
                            transformed = true;
                        }
                        super.visitInsn(opcode);
                    }
                };
            }
        }, 0);
        return transformed ? writer.toByteArray() : null;
    }
}
