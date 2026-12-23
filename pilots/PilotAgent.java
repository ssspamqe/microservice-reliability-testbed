import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

/** For local pilot runs only. Never packaged in the application images. */
public final class PilotAgent {
    private static volatile String mode = "normal";
    private static volatile long deadline;
    private static volatile byte[][] retained;
    private static volatile byte[] transientBlock;

    public static void premain(String args) throws IOException {
        var listener = new ServerSocket(15432, 50, InetAddress.getByName("127.0.0.1"));
        Thread.startVirtualThread(() -> {
            try (listener) {
                while (true) {
                    var client = listener.accept();
                    Thread.startVirtualThread(() -> relay(client));
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
        Thread.startVirtualThread(() -> {
            try {
                while (true) {
                    for (String fault : new String[]{"f2", "f10", "f8"}) {
                        if (Files.deleteIfExists(Path.of("/tmp/pilot-" + fault))) {
                            inject(fault);
                        }
                    }
                    Thread.sleep(100);
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
    }

    private static void relay(Socket client) {
        try (client; var db = new Socket("postgres", 5432)) {
            client.setTcpNoDelay(true);
            db.setTcpNoDelay(true);
            Thread.startVirtualThread(() -> pump(db, client, true));
            pump(client, db, false);
        } catch (IOException e) {
            System.err.println("Pilot relay: " + e);
        }
    }

    private static void pump(Socket source, Socket target, boolean reply) {
        try (source; target) {
            byte[] buffer = new byte[16384];
            int n;
            while ((n = source.getInputStream().read(buffer)) != -1) {
                if (active("f8")) {
                    continue;
                }
                if (reply && active("f10")) {
                    Thread.sleep(200);
                }
                target.getOutputStream().write(buffer, 0, n);
            }
        } catch (IOException ignored) {
            // The peer also closes the sockets on EOF or JDBC timeout.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean active(String fault) {
        return fault.equals(mode) && System.nanoTime() < deadline;
    }

    private static void inject(String fault) throws InterruptedException {
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        mode = fault;
        System.out.println("PILOT " + Instant.now() + " start " + fault);
        try {
            if (fault.equals("f2")) {
                retained = new byte[640][256 * 1024];
            }
            while (active(fault)) {
                if (fault.equals("f2")) {
                    for (int i = 0; i < 4; i++) {
                        transientBlock = new byte[256 * 1024];
                    }
                }
                Thread.sleep(35);
            }
        } finally {
            mode = "normal";
            retained = null;
            transientBlock = null;
            System.out.println("PILOT " + Instant.now() + " end " + fault);
            if (fault.equals("f2")) {
                System.gc();
            }
        }
    }
}
