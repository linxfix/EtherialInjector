package etherial.inject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;

/**
 * Entry point called by the payload DLL.
 *
 * Attaches a "mem:/" directory URL to Knot's internal DynamicURLClassLoader.
 * From that moment the whole mod jar is on the real game classpath:
 *
 *   - classes load through Knot (Fabric transformer sees them as normal);
 *   - resources (assets, shaders, fonts) are visible to the game through the
 *     ordinary classloader methods;
 *   - nothing is written to disk, because the URL handler streams from RAM.
 *
 * Fabric 0.20+ exposes {@code ClassLoaderAccess.addUrlFwd(URL)} on
 * KnotClassLoader; older/newer layouts are handled by reaching the private
 * {@code urlLoader} field instead. Both paths are pure JDK reflection, so this
 * class only needs the bootstrap loader.
 */
public final class EtherialMem {

    private EtherialMem() {
    }

    /** Locates KnotClassLoader.urlLoader (a URLClassLoader) by reflection. */
    public static Object findUrlLoader(ClassLoader knot) {
        for (Class<?> c = knot.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField("urlLoader");
                f.setAccessible(true);
                return f.get(knot);
            } catch (NoSuchFieldException ignored) {
            } catch (IllegalAccessException ignored) {
            }
        }
        return knot;
    }

    /** Attaches the in-memory jar to the loader and returns the URL prefix. */
    public static Object installFor(ClassLoader knot, byte[] jar) throws Exception {
        MemHandler handler = new MemHandler(jar);
        URL url = new URL("mem", "", -1, "/", handler);
        attach(knot, url);
        return url;
    }

    private static void attach(ClassLoader knot, URL url) throws Exception {
        Method fwd = find(knot.getClass(), "addUrlFwd", URL.class);
        if (fwd != null) {
            fwd.invoke(knot, url);
            return;
        }

        Object urlLoader = findUrlLoader(knot);
        Method add = find(urlLoader.getClass(), "addURL", URL.class);
        if (add == null) {
            throw new NoSuchMethodException("no addURL/addUrlFwd on " + urlLoader.getClass());
        }
        add.invoke(urlLoader, url);
    }

    private static Method find(Class<?> type, String name, Class<?> param) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, param);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    /** Kept for callers that already hold the DynamicURLClassLoader. */
    public static void addRaw(Object urlLoader, URL url) throws Exception {
        if (!(urlLoader instanceof URLClassLoader)) {
            throw new IllegalArgumentException("not a URLClassLoader: " + urlLoader);
        }
        Method add = find(urlLoader.getClass(), "addURL", URL.class);
        if (add == null) throw new NoSuchMethodException("addURL");
        add.invoke(urlLoader, url);
    }
}
