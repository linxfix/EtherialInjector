package etherial.injector.core;
public final class CompatibilityManager {
    public static final String API_VERSION="1";
    public void checkApi(String api) { if (!API_VERSION.equals(api)) throw new IllegalArgumentException("Module API "+api+" is incompatible; required "+API_VERSION); }
    public void checkJava(int version) { if (version != 21) throw new IllegalArgumentException("Runtime requires Java 21, found "+version); }
}
