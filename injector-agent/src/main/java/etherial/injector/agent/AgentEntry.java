package etherial.injector.agent;

import etherial.injector.core.RuntimeCore;
import java.io.*;
import java.lang.instrument.Instrumentation;
import java.net.*;
import java.nio.file.Path;
import java.util.jar.JarFile;

public final class AgentEntry {
    private AgentEntry() {}
    public static void premain(String args, Instrumentation instrumentation) {
        EarlyAgentRuntime.enter(args, instrumentation, true);
        initialize(startupArgs(args), instrumentation);
    }
    public static void agentmain(String args, Instrumentation instrumentation) {
        EarlyAgentRuntime.enter(args, instrumentation, false);
        initialize(args, instrumentation);
    }
    static String startupArgs(String args) { return args != null && args.startsWith("structural=") ? null : args; }

    private static void initialize(String args, Instrumentation instrumentation) {
        if (AgentLifecycle.begin()) {
            try {
                var location = AgentEntry.class.getProtectionDomain().getCodeSource().getLocation();
                if (location.getProtocol().equals("file") && location.getPath().endsWith(".jar")) instrumentation.appendToSystemClassLoaderSearch(new JarFile(Path.of(location.toURI()).toFile()));
                RuntimeCore.initialize(instrumentation);
                AgentLifecycle.active();
            } catch (Throwable error) {
                AgentLifecycle.failed(); error.printStackTrace(System.err); return;
            }
        }
        if (AgentLifecycle.state() == AgentLifecycle.State.ACTIVE && args != null && !args.isBlank()) new Thread(() -> handshake(args, instrumentation), "etherial-agent-handshake").start();
    }

    private static void handshake(String args, Instrumentation instrumentation) {
        String[] parts = args.split(":", 3);
        if (parts.length != 3) return;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), Integer.parseInt(parts[0])), 10000);
            socket.setSoTimeout(20000);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            DataInputStream in = new DataInputStream(socket.getInputStream());
            out.writeUTF(parts[1]); out.writeUTF(parts[2]); out.writeUTF(AgentLifecycle.state().name());
            out.writeUTF(System.getProperty("java.version", "unknown"));
            out.writeBoolean(instrumentation.isRetransformClassesSupported());
            out.writeInt(instrumentation.getAllLoadedClasses().length); out.flush();
            String ack = in.readUTF(); if (!"ACK".equals(ack)) return;
            String command = in.readUTF();
            String payload = command.equals("NONE") ? "" : in.readUTF();
            String result;
            boolean ok;
            try {
                result = executeCommand(command, payload, instrumentation);
                ok = true;
            } catch (Throwable error) { ok = false; result = error.getClass().getSimpleName() + ": " + error.getMessage(); }
            out.writeBoolean(ok); out.writeUTF(result); out.flush();
        } catch (Throwable error) { System.err.println("[ETHERIAL] attach handshake failed: " + error); }
    }
    static String executeCommand(String command, String payload, Instrumentation instrumentation) throws Exception {
        // Preserve standalone JSON behavior; Fabric aliases share the validated V11 path.
        if (command.equals("LOAD_MIXIN_CONFIG")) return RuntimeMixinLoader.load(instrumentation, Path.of(payload));
        return AgentEntryV10.executeCommand(command, payload, instrumentation);
    }
}
