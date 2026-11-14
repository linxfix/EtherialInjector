package etherial.injector.bootstrap;

import com.sun.tools.attach.VirtualMachine;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class AttachManager {
    public record AttachResult(boolean confirmed, String message, Map<String, String> properties) {}

    public AttachResult attach(String pid, Path agentJar, Duration timeout) {
        return attach(pid, agentJar, null, timeout);
    }

    public AttachResult attach(String pid, Path agentJar, Path moduleJar, Duration timeout) {
        if (pid == null || !pid.matches("[0-9]+")) return failure("Select a running Java process");
        if (agentJar == null || !Files.isRegularFile(agentJar)) return failure("Agent JAR not found: " + agentJar);
        if (moduleJar != null && !Files.isRegularFile(moduleJar)) return failure("Module JAR not found: " + moduleJar);
        if (timeout == null || timeout.isZero() || timeout.isNegative()) return failure("Invalid attach timeout");

        ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "etherial-attach");
            thread.setDaemon(true);
            return thread;
        });
        try {
            Future<AttachResult> result = worker.submit(() -> doAttach(pid, agentJar, moduleJar, timeout));
            return result.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return failure("Attach timed out after " + timeout.toSeconds() + " seconds");
        } catch (Exception e) {
            return failure("Attach failed: " + root(e));
        } finally {
            worker.shutdownNow();
        }
    }

    private AttachResult doAttach(String pid, Path agentJar, Path moduleJar, Duration timeout) {
        try (ServerSocket server = new ServerSocket()) {
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1);
            server.setSoTimeout((int) Math.min(Integer.MAX_VALUE, timeout.toMillis()));
            String nonce = UUID.randomUUID().toString();
            String token = token();
            String args = server.getLocalPort() + ":" + nonce + ":" + token;

            VirtualMachine vm = VirtualMachine.attach(pid);
            try {
                vm.loadAgent(agentJar.toAbsolutePath().toString(), args);
            } finally {
                vm.detach();
            }

            try (Socket socket = server.accept()) {
                socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, timeout.toMillis()));
                DataInputStream input = new DataInputStream(socket.getInputStream());
                DataOutputStream output = new DataOutputStream(socket.getOutputStream());
                String receivedNonce = input.readUTF();
                String receivedToken = input.readUTF();
                String state = input.readUTF();
                String javaVersion = input.readUTF();
                boolean retransform = input.readBoolean();
                int loadedClasses = input.readInt();
                Map<String, String> properties = Map.of(
                    "java.version", javaVersion,
                    "retransform", Boolean.toString(retransform),
                    "loaded.classes", Integer.toString(loadedClasses));

                if (!nonce.equals(receivedNonce) || !token.equals(receivedToken) || !"ACTIVE".equals(state)) {
                    return new AttachResult(false, "Agent handshake or state mismatch", properties);
                }

                output.writeUTF("ACK");
                String selected = moduleJar == null ? "" : moduleJar.toString().toLowerCase(java.util.Locale.ROOT);
                String command = moduleJar == null ? "HUD_TEST" : selected.endsWith(".json") ? "LOAD_MIXIN_CONFIG" : selected.endsWith(".jar") ? "LOAD_FABRIC_MOD_V11" : "LOAD_MODULE";
                output.writeUTF(command);
                if (moduleJar != null) output.writeUTF(moduleJar.toAbsolutePath().toString());
                output.flush();

                boolean commandOk = input.readBoolean();
                String commandMessage = input.readUTF();
                return new AttachResult(commandOk,
                    moduleJar == null ? "Agent active: " + commandMessage : commandMessage,
                    properties);
            }
        } catch (Exception e) {
            return failure("Attach failed: " + root(e));
        }
    }

    private static AttachResult failure(String message) { return new AttachResult(false, message, Map.of()); }
    private static String token() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static String root(Throwable error) {
        while (error.getCause() != null) error = error.getCause();
        return error.getClass().getSimpleName() + ": " + error.getMessage();
    }
}
