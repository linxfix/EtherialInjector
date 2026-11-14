package etherial.injector.bytecode;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.util.CheckClassAdapter;
import java.io.*;
public final class BytecodeValidator {
    public void validate(byte[] bytecode) {
        if (bytecode.length < 8) throw new IllegalArgumentException("Class bytecode is truncated");
        try { CheckClassAdapter.verify(new ClassReader(bytecode), false, new PrintWriter(new StringWriter())); }
        catch (RuntimeException e) { throw new IllegalArgumentException("Invalid class bytecode", e); }
    }
}
