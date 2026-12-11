import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
 
/**
 * ConnexionHandler - job executed by a thread of the HTTP pool for ONE connection.
 * It reads one HTTP request, routes it, sends the response and closes the socket.
 *
 * After a successful WebSocket handshake (101), the socket is NOT closed: the
 * game loop over the WebSocket is submitted to the WebSocket pool and this HTTP
 * thread is released at once, ready for the next request.
 */
public class ConnexionHandler implements Runnable {
 
    /** Constant of RFC 6455 appended to the client key to compute Sec-WebSocket-Accept. */
    private static final String WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
 
    /** Maximum time to receive a whole HTTP request (frees the thread of a silent or very slow client). */
    private static final int HTTP_TIMEOUT_MS = 15000;
 
    /**
     * Maximum silence of a player on the WebSocket. An idle WebSocket is closed to
     * free its thread; the page reconnects by itself at the player's next action
     * and resumes the round with STATUS (the game state is kept in the session).
     */
    private static final int WEBSOCKET_IDLE_TIMEOUT_MS = 60 * 1000;
 
    /** Socket of the client connection. */
    private final Socket socket;
    /** Sessions shared by all the threads. */
    private final SessionManager sessionManager;
    /** Pool that runs the game loops once a WebSocket is open. */
    private final ExecutorService webSocketPool;
    /** Session of the client, set by route() for a WebSocket handshake. */
    private Session webSocketSession = null;
 
    /**
     * @param s             accepted socket of the client
     * @param sm            table of sessions shared with the other handlers
     * @param webSocketPool pool to which open WebSockets are handed over
     */
    ConnexionHandler(Socket s, SessionManager sm, ExecutorService webSocketPool) {
        this.socket = s;
        this.sessionManager = sm;
        this.webSocketPool = webSocketPool;
    }
 
    /**
     * Handles the connection: reads the request, answers it, then closes the
     * socket (unless it became a WebSocket). A request error is answered with
     * its status code; a network error or a too slow client just ends the connection.
     */
    public void run() {
 
        boolean handedOver = false; // true once the socket belongs to the WebSocket pool
 
        try {
 
            socket.setSoTimeout(HTTP_TIMEOUT_MS);
 
            HttpRequest request = new HttpRequest(socket.getInputStream(), System.currentTimeMillis() + HTTP_TIMEOUT_MS);
 
            HttpResponse response = route(request);
 
            response.send(socket.getOutputStream());
 
            if (response.getStatusCode() == 101) {
                final Session session = webSocketSession;
                webSocketPool.execute(() -> playWebSocket(session));
                handedOver = true;
            }
 
        } catch (BlackjackServerException e) {
            send(new HttpResponse(e.getErrorCode(), null, null, false));
        } catch (EOFException e) {
            // client closed the connection before the end of its request: no answer
        } catch (SocketTimeoutException e) {
            // client too slow: the connection is dropped to free the thread
        } catch (IOException e) {
            // network error: no answer possible
        } finally {
            if (!handedOver) {
                close();
            }
        }
    }
 
    /**
     * Chooses the response for a request: 501 for a method other than GET/POST,
     * 404 for an unknown path, 405 (with Allow) for a wrong method on a known path.
     * Handles /, /play.html (GET: page + session cookie, POST: player name),
     * /leaderboard.html, /style.css, /ws (WebSocket handshake) and the card images.
     *
     * @throws BlackjackServerException 400 for an invalid form or WebSocket handshake
     */
    private HttpResponse route(HttpRequest request) throws BlackjackServerException {
 
        String methodName = request.getMethodName();
        String url = request.getUrl();
        Map<String, String> headerOptions = new HashMap<String, String>();
        byte[] body = new byte[0];
        int statusCode = 200;
        boolean chunked = false;
 
        if (!methodName.equals("GET") && !methodName.equals("POST")) {
            return new HttpResponse(501, headerOptions, body, chunked);
        }
 
        switch (url) {
            case "/play.html":
                if (methodName.equals("POST")) {
 
                    String name = readNameField(request.getBody()); // 400 if the form is invalid
                    Session session = resolveSession(request, headerOptions);
                    String oldName = session.getName();
                    session.setName(name);
                    Leaderboard.rename(session.getId(), oldName, name);
 
                    statusCode = 303;
                    headerOptions.put("Location", "/play.html");
 
                } else {
 
                    Session session = resolveSession(request, headerOptions);
                    headerOptions.put("Content-Type", "text/html; charset=UTF-8");
                    body = Pages.playPage(session.getName()).getBytes(StandardCharsets.UTF_8);
                    chunked = true; // play.html is sent in chunks of at most 128 bytes
                }
                break;
 
            case "/":
                if (methodName.equals("GET")) {
                    statusCode = 303;
                    headerOptions.put("Location", "/play.html");
                } else {
                    statusCode = 405;
                    headerOptions.put("Allow", "GET");
                }
                break;
 
            case "/leaderboard.html":
                if (methodName.equals("GET")) {
                    headerOptions.put("Content-Type", "text/html; charset=UTF-8");
                    body = Pages.leaderboardPage(Leaderboard.rowsHtml()).getBytes(StandardCharsets.UTF_8);
                } else {
                    statusCode = 405;
                    headerOptions.put("Allow", "GET");
                }
                break;
 
            case "/style.css":
                if (methodName.equals("GET")) {
                    byte[] css = Pages.stylesheet();
                    if (css == null) {
                        statusCode = 404;
                    } else {
                        headerOptions.put("Content-Type", "text/css; charset=UTF-8");
                        body = css;
                    }
                } else {
                    statusCode = 405;
                    headerOptions.put("Allow", "GET");
                }
                break;
 
            case "/ws":
                if (methodName.equals("GET")) {
 
                    String upgrade = request.getHeaderOptionValue("Upgrade");
                    String connection = request.getHeaderOptionValue("Connection");
                    String version = request.getHeaderOptionValue("Sec-WebSocket-Version");
                    String key = request.getHeaderOptionValue("Sec-WebSocket-Key");
 
                    if (!"websocket".equalsIgnoreCase(upgrade)) {
                        throw new BlackjackServerException("'Upgrade' field not equal to 'websocket'", 400);
                    }
                    if (connection == null || !connection.toLowerCase().contains("upgrade")) {
                        throw new BlackjackServerException("'Connection' field does not contain 'upgrade'", 400);
                    }
                    if (!"13".equals(version)) {
                        throw new BlackjackServerException("'Sec-WebSocket-Version' field not equal to '13'", 400);
                    }
                    if (key == null || key.isEmpty()) {
                        throw new BlackjackServerException("'Sec-WebSocket-Key' field not found in the request", 400);
                    }
 
                    // The session is resolved here, so that a client whose cookie has
                    // expired receives its new cookie with the 101 response.
                    webSocketSession = resolveSession(request, headerOptions);
 
                    statusCode = 101;
                    headerOptions.put("Upgrade", "websocket");
                    headerOptions.put("Connection", "Upgrade");
                    headerOptions.put("Sec-WebSocket-Accept", computeAccept(key));
 
                } else {
                    statusCode = 405;
                    headerOptions.put("Allow", "GET");
                }
                break;
 
            default:
                if (!Pages.isCardUrl(url)) {
                    statusCode = 404;
                } else if (!methodName.equals("GET")) {
                    statusCode = 405;
                    headerOptions.put("Allow", "GET");
                } else {
                    byte[] card = Pages.cardImage(url);
                    if (card == null) {
                        statusCode = 404;
                    } else {
                        headerOptions.put("Content-Type", "image/png");
                        body = card;
                    }
                }
                break;
        }
 
        return new HttpResponse(statusCode, headerOptions, body, chunked);
    }
 
    /**
     * Finds the session of the client from its SESSID cookie, or creates a new
     * one (no cookie, unknown id or expired session). For a new session, the
     * Set-Cookie header is added to the response; it lives 10 minutes, like the session,
     * and is HttpOnly (the page script never needs to read it).
     */
    private Session resolveSession(HttpRequest request, Map<String, String> headerOptions) {
        String sessId = request.getCookie("SESSID");
        Session session = sessionManager.getOrCreate(sessId, System.currentTimeMillis());
 
        if (!session.getId().equals(sessId)) {
            long maxAge = Session.TIMEOUT_DURATION / 1000;
            headerOptions.put("Set-Cookie", "SESSID=" + session.getId() + "; path=/; Max-Age=" + maxAge + "; HttpOnly");
        }
        return session;
    }
 
    /**
     * Reads the form sent by the POST: an urlencoded body "name=value" (other
     * fields are ignored). The name is trimmed and must contain 1 to 20 printable characters.
     *
     * @return the decoded name
     * @throws BlackjackServerException 400 if the body is not a valid form with exactly one name field
     */
    private static String readNameField(byte[] requestBody) throws BlackjackServerException {
        String bodyText = new String(requestBody, StandardCharsets.UTF_8);
        String name = null;
 
        for (String field : bodyText.split("&", -1)) {
            int indexEqual = field.indexOf('=');
            if (indexEqual <= 0) {
                throw new BlackjackServerException("Invalid form field: " + field, 400);
            }
            String fieldName = decode(field.substring(0, indexEqual));
            if (fieldName.equals("name")) {
                if (name != null) {
                    throw new BlackjackServerException("Two name fields", 400);
                }
                name = decode(field.substring(indexEqual + 1)).trim();
            }
        }
 
        if (name == null) {
            throw new BlackjackServerException("No name field", 400);
        }
        if (name.isEmpty() || name.length() > 20 || !name.matches("[^\\p{Cntrl}]+")) {
            throw new BlackjackServerException("Invalid name", 400);
        }
        return name;
    }
 
    /** Decodes one urlencoded value (400 if the %XX escapes are invalid). */
    private static String decode(String s) throws BlackjackServerException {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new BlackjackServerException("Invalid encoding", 400);
        }
    }
 
    /**
     * Computes the Sec-WebSocket-Accept value of the handshake:
     * Base64(SHA-1(client key + GUID)).
     */
    private static String computeAccept(String clientKey) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] hashBytes = md.digest((clientKey + WEBSOCKET_GUID).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hashBytes);
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-1 algorithm not found");
        }
    }
 
    /** Sends a response (used for error answers); a network failure is ignored. */
    private void send(HttpResponse response) {
        try {
            response.send(socket.getOutputStream());
        } catch (IOException e) {
            // the client is gone: nothing to do
        }
    }
 
    /** Closes the socket, ignoring errors. */
    private void close() {
        try {
            socket.close();
        } catch (IOException e) {
            // already closed
        }
    }
 
    /**
     * Game loop over the WebSocket, run by a thread of the WebSocket pool. Each
     * message received is a Blackjack Protocol request, handled by the GameSession
     * of the player's session, and the answer is sent back.
     *
     * The loop ends when the game is over (GAME OVER or QUIT: a new game is then
     * prepared for the session), when the session expires, when the player stays
     * idle too long, or when the connection is lost. In the last cases the game
     * is kept, so that the page can reconnect and resume it with STATUS.
     */
    private void playWebSocket(Session session) {
        try {
            WebSocket ws = new WebSocket(socket);
            GameSession game = session.getGame();
 
            while (game.isRunning()) {
 
                // never wait past the expiration of the session (10 min after its creation)
                long remaining = session.remainingTime(System.currentTimeMillis());
                if (remaining <= 0) {
                    break;
                }
                socket.setSoTimeout((int) Math.min(WEBSOCKET_IDLE_TIMEOUT_MS, remaining));
 
                String msg = ws.receive();
                long settledBefore = game.getSettledRounds();
                String answer = game.handle(msg);
 
                // the leaderboard is updated before the answer is sent, so that it already
                // contains the result when the player receives it
                if (game.getSettledRounds() > settledBefore) {
                    // this request settled a round: its bankroll is a score of the current name
                    Leaderboard.record(session.getId(), session.getName(), game.getBankroll());
                }
 
                if (answer != null) {
                    ws.send(answer);
                }
            }
 
            if (!game.isRunning()) {
                session.replaceGame(game); // GAME OVER or QUIT: next connection starts a new game
            }
 
        } catch (IOException e) {
            // idle timeout, closed tab or close frame: the game stays in the session
        } finally {
            close();
        }
    }
}