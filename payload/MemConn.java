package etherial.inject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLConnection;

/**
 * URLConnection backed by a byte array. Lives only in memory; the class is
 * defined into a throwaway loader by the payload DLL, never loaded from disk.
 */
public final class MemConn extends URLConnection {

    private final byte[] data;

    MemConn(URL url, byte[] data) {
        super(url);
        this.data = data;
    }

    @Override
    public void connect() {
        this.connected = true;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        if (!connected) connect();
        return new ByteArrayInputStream(data);
    }

    @Override
    public int getContentLength() {
        return data.length;
    }

    @Override
    public long getContentLengthLong() {
        return data.length;
    }
}
