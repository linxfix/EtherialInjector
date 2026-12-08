package etherial.inject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.HashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Serves an entire mod JAR out of RAM. The jar is unpacked once into a
 * name -> bytes map; every class and resource lookup is a map read.
 *
 * Fabric's Knot classloader registers this URL as a directory entry, so
 * net.minecraft / org.lwjgl / com.sun.jna all resolve assets and natives
 * through it exactly as if a real jar had been put on the classpath.
 */
public final class MemHandler extends URLStreamHandler {

    private final HashMap<String, byte[]> files = new HashMap<String, byte[]>();

    public MemHandler(byte[] jar) throws IOException {
        ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar));
        try {
            byte[] buf = new byte[65536];
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                files.put(e.getName(), out.toByteArray());
            }
        } finally {
            in.close();
        }
    }

    @Override
    protected URLConnection openConnection(URL u) throws IOException {
        String p = u.getPath();
        if (p.startsWith("/")) p = p.substring(1);
        byte[] b = files.get(p);
        if (b == null) throw new FileNotFoundException(p);
        return new MemConn(u, b);
    }

    @Override
    protected int hashCode(URL u) {
        return u.toExternalForm().hashCode();
    }

    @Override
    protected boolean equals(URL a, URL b) {
        return a.toExternalForm().equals(b.toExternalForm());
    }
}
