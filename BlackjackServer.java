import java.io.*;
import java.net.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * BlackjackServer - entry point of the server ("java BlackjackServer").
 *
 * The main thread only accepts TCP connections. Each accepted connection is
 * handed to a new {@link GameSession} thread, which owns the whole game of
 * that client (deck, bankroll, hands). A slow or misbehaving client can thus
 * only block its own thread, never the acceptance of new clients.
 */
public class BlackjackServer {

    /** Message printed when the command line is invalid. */
    private static final String USAGE = "Usage: java BlackjackServer maxThreads   (maxThreads: positive integer)";

    /**
     * Opens the listening socket and loops forever on accept(); each accepted
     * connection is given to a thread pool of at most maxThreads threads.
     * The program is stopped with CTRL+C (no shutdown hook is used).
     *
     * @param args one argument: maxThreads, the size of the thread pool
     */
    public static void main(String[] args) {

        if (args.length != 1 || args[0] == null) {
            System.err.println(USAGE);
            System.exit(1);
        }

        try {

            int maxThreads = Integer.parseInt(args[0]);

            if (maxThreads <= 0) {
                System.err.println(USAGE);
                System.exit(1);
            }

            ExecutorService pool = Executors.newFixedThreadPool(maxThreads);

            int port = 8014; // 80xx, where xx = group ID

            SessionManager sessionManager = new SessionManager();

            int i = 0; // sequence number given to each client (used in log messages)

            try (ServerSocket ss = new ServerSocket(port)) {
                System.out.println("Server listening on port " + port);
                while (true) {
                    Socket s = ss.accept(); // blocks until a client connects
                    pool.execute(new ConnexionHandler(s, sessionManager));
                    System.out.println("The client " + i + " join the server");
                    i++;
                }
            } catch (IOException e) {
                System.err.println("Error : " + e);
            }

        } catch (NumberFormatException e) {
            System.err.println(USAGE);
            System.exit(1);
        }
    }
}