package etherial.injector.bytecode;
import org.objectweb.asm.*;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
/** Demo-only transformer for a caller-selected test class; changes a String-returning constant only. */
public final class DemoTransformer implements ClassFileTransformer {
 private final String targetInternalName; private final String methodName; private final String expectedDescriptor; private final String replacement;
 public DemoTransformer(Class<?> approvedTestClass,String methodName,String descriptor,String replacement){
  if(!approvedTestClass.getName().startsWith("etherial.injector.test."))throw new IllegalArgumentException("Demo transformer only accepts test-module classes");
  this.targetInternalName=approvedTestClass.getName().replace('.','/');this.methodName=methodName;this.expectedDescriptor=descriptor;this.replacement=replacement;
 }
 @Override public byte[] transform(Module module,ClassLoader loader,String className,Class<?> classBeingRedefined,ProtectionDomain domain,byte[] bytes){
  if(!targetInternalName.equals(className))return null;
  ClassReader reader=new ClassReader(bytes);ClassWriter writer=new ClassWriter(reader,0);boolean[] found={false};
  reader.accept(new ClassVisitor(Opcodes.ASM9,writer){
   @Override public MethodVisitor visitMethod(int access,String name,String descriptor,String signature,String[] exceptions){
    MethodVisitor mv=super.visitMethod(access,name,descriptor,signature,exceptions);
    if(name.equals(methodName)&&descriptor.equals(expectedDescriptor)){found[0]=true;return new MethodVisitor(Opcodes.ASM9,mv){@Override public void visitLdcInsn(Object value){if(value instanceof String)super.visitLdcInsn(replacement);else super.visitLdcInsn(value);}};}
    return mv;
   }
  },0);
  if(!found[0])throw new IllegalStateException("Approved demo method not found: "+methodName+expectedDescriptor);
  return writer.toByteArray();
 }
}
