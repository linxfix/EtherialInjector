package etherial.injector.core;
import java.net.*;
import java.nio.file.Path;
public final class ModuleClassLoader extends URLClassLoader {
    public ModuleClassLoader(Path jar, ClassLoader parent) throws java.io.IOException { super(new URL[]{jar.toUri().toURL()}, parent); }
}
