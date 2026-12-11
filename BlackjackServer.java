import java.io.*;
import java.net.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * BlackjackServer - entry point of the server ("java BlackjackServer maxThreads").
 *
 * The main thread only accepts TCP connections. Each accepted connection is
 * given, as a {@link ConnexionHandler} job, to a fixed thread pool of maxThreads
 * threads: at most maxThreads HTTP requests are processed at the same time, the
 * others wait in the pool's queue.
 *
 * A WebSocket stays open for a whole game, so it must not keep a thread of the
 * HTTP pool (with maxThreads = 1, one open game would block every other request,
 * card images included). After the handshake (101), the connection is therefore
 * moved to a second fixed pool, also of maxThreads threads, dedicated to the
 * WebSockets. The program is stopped with CTRL+C (no shutdown hook is used).
 */
public class BlackjackServer {

    /** Message printed when the command line is invalid. */
    private static final String USAGE = "Usage: java BlackjackServer maxThreads   (maxThreads: positive integer)";

    /** Port of the server: 80xx, where xx = group ID. */
    private static final int PORT = 8014;

    /**
     * Opens the listening socket and loops forever on accept().
     *
     * @param args one argument: maxThreads, the size of the thread pools
     */
    public static void main(String[] args) {

        if (args.length != 1 || args[0] == null) {
            System.err.println(USAGE);
            System.exit(1);
        }

        int maxThreads = 0;
        try {
            maxThreads = Integer.parseInt(args[0]);
        } catch (NumberFormatException e) {
            maxThreads = 0;
        }

        if (maxThreads <= 0) {
            System.err.println(USAGE);
            System.exit(1);
        }

        ExecutorService httpPool = Executors.newFixedThreadPool(maxThreads);
        ExecutorService webSocketPool = Executors.newFixedThreadPool(maxThreads);

        SessionManager sessionManager = new SessionManager();

        long i = 0; // sequence number given to each connection (used in log messages)

        try (ServerSocket ss = new ServerSocket(PORT)) {
            System.out.println("Server listening on port " + PORT + " (" + maxThreads + " threads)");
            while (true) {
                Socket s = ss.accept(); // blocks until a client connects
                httpPool.execute(new ConnexionHandler(s, sessionManager, webSocketPool));
                i++;
                if (i % 100 == 0) {
                    System.out.println(i + " connections accepted");
                }
            }
        } catch (IOException e) {
            System.err.println("Error : " + e);
            System.exit(1);
        }
    }
}
