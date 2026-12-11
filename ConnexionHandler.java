import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * ConnexionHandler - job executed by a thread of the pool for ONE connection.
 * It reads one HTTP request, routes it, sends the response and closes the
 * socket. After a successful WebSocket handshake (101), the same thread stays
 * on the connection to play the game until the player leaves.
 */
public class ConnexionHandler implements Runnable{

    /** Constant of RFC 6455 appended to the client key to compute Sec-WebSocket-Accept. */
    private static final String WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    /** Maximum silence while reading an HTTP request (frees the thread of a client that sends nothing). */
    private static final int HTTP_TIMEOUT_MS = 15000;

    /** Maximum silence of a player on the WebSocket: the lifetime of a session (10 minutes). */
    private static final int WEBSOCKET_TIMEOUT_MS = 10 * 60 * 1000;

    /** Socket of the client connection. */
    Socket socket;
    /** Sessions shared by all the threads. */
    SessionManager sessionManager;

    /**
     * @param s  accepted socket of the client
     * @param sm table of sessions shared with the other handlers
     */
    ConnexionHandler(Socket s, SessionManager sm) {

       this.socket = s;
       this.sessionManager = sm;

    }

    /**
     * Handles the connection: reads the request, answers it, then closes the
     * socket. A request error is answered with its status code; a network error
     * or a client that stays silent just ends the connection.
     */
    public void run() {

        try {

            socket.setSoTimeout(HTTP_TIMEOUT_MS);

            HttpRequest request = new HttpRequest(socket.getInputStream());

            HttpResponse response = route(request);

            response.send(socket.getOutputStream());

            if (response.getStatusCode() == 101) {
                socket.setSoTimeout(WEBSOCKET_TIMEOUT_MS);
                playWebSocket(request);
            }
            

        } catch (BlackjackServerException e) {
            send(new HttpResponse(e.getErrorCode(), null, null, false));
        } catch (EOFException e) {
            //no answer
        } catch (SocketTimeoutException e) {
            //no answer
        } catch (IOException e) {
            //network error, no answer
        } finally {

            try {

                socket.close();

            } catch (Exception e) {

            }
        }
    }

    /**
     * Chooses the response for a request: 501 for a method other than GET/POST,
     * 404 for an unknown path, 405 (with Allow) for a wrong method on a known path.
     * Handles /, /play.html (GET: page + session cookie, POST: player name),
     * /leaderboard.html, /style.css, /ws (WebSocket handshake) and the card images.
     *
     * @throws BlackjackServerException 400 for an invalid name or WebSocket handshake
     */
    private HttpResponse route(HttpRequest request) throws BlackjackServerException {

        String methodName = request.getMethodName();
        String url = request.getUrl();
        Map<String, String> headerOptions = new HashMap<String, String>();
        byte[] body = new byte[0];
        int statusCode = 200;
        boolean chunked = false;
        Session session = null;
        String sessId;

        switch (methodName) {
            case "GET":
                
                break;

            case "POST":

                break;
        
            default:
                statusCode = 501;
                return new HttpResponse(statusCode, headerOptions, body, chunked);
        }

        switch (url) {
            case "/play.html":
                if (methodName.equals("POST")) {

                    sessId = getSession(request);
                    session = sessionManager.getOrCreate(sessId, System.currentTimeMillis());

                    if (sessId != null && !session.getId().equals(sessId)) {
                        headerOptions.put("Set-Cookie", "SESSID=" + session.getId() + "; path=/; Max-Age=600");
                    } else if (sessId == null) {
                        headerOptions.put("Set-Cookie", "SESSID=" + session.getId() + "; path=/; Max-Age=600");
                    }

                    statusCode = 303;
                    headerOptions.put("Location", "/play.html");

                    byte[] requestBody = request.getBody();
                    String bodyText = new String(requestBody, StandardCharsets.UTF_8);
                    int indexEqual = bodyText.indexOf("=");

                    if (indexEqual > 0 && bodyText.substring(0, indexEqual).equals("name")) {
                        String name;
                        try {

                            name = URLDecoder.decode(bodyText.substring(indexEqual + 1), StandardCharsets.UTF_8).trim();

                        } catch (IllegalArgumentException e) {
                            throw new BlackjackServerException("Invalid encoding", 400);
                        }

                        if (name.isEmpty() || name.length() > 20) {
                            throw new BlackjackServerException("Invalid name", 400);
                        }

                        session.setName(name);
                        Leaderboard.rename(session.getId(), name);
                    }
                    
                } else if (methodName.equals("GET")) {

                    sessId = getSession(request);
                    session = sessionManager.getOrCreate(sessId, System.currentTimeMillis());

                    if (sessId != null && !session.getId().equals(sessId)) {
                        headerOptions.put("Set-Cookie", "SESSID=" + session.getId() + "; path=/; Max-Age=600");
                    } else if (sessId == null) {
                        headerOptions.put("Set-Cookie", "SESSID=" + session.getId() + "; path=/; Max-Age=600");
                    }

                    headerOptions.put("Content-Type", "text/html; charset=UTF-8");
                    body = Pages.playPage(session.getName()).getBytes(StandardCharsets.UTF_8);
                    chunked = true;

                } else {

                    statusCode = 405;
                    headerOptions.put("Allow", "GET, POST");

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
                    
                    if (!"websocket".equalsIgnoreCase(request.getHeaderOptionValue("Upgrade"))) { throw new BlackjackServerException("'Upgrade' field not equal to 'websocket'", 400); }
                    if (request.getHeaderOptionValue("Connection") == null || !request.getHeaderOptionValue("Connection").toLowerCase().contains("upgrade")) { throw new BlackjackServerException("'Connection' field not equal to 'upgrade'", 400); }
                    if (!"13".equals(request.getHeaderOptionValue("Sec-WebSocket-Version"))) { throw new BlackjackServerException("'Sec-WebSocket-Version' field not equal to '13'", 400); }
                    if (request.getHeaderOptionValue("Sec-WebSocket-Key") == null || request.getHeaderOptionValue("Sec-WebSocket-Key").isEmpty()) { throw new BlackjackServerException("'Sec-WebSocket-Key' field not found in the request", 400); }
                    
                    String acceptKey = computeAccept(request.getHeaderOptionValue("Sec-WebSocket-Key"));

                    statusCode = 101;
                    headerOptions.put("Upgrade", "websocket");
                    headerOptions.put("Connection", "Upgrade");
                    headerOptions.put("Sec-WebSocket-Accept", acceptKey);

                } else {
                    statusCode = 405;
                    headerOptions.put("Allow", "GET");
                }
                break;

            default:
                byte[] card = methodName.equals("GET") ? Pages.cardImage(url) : null;

                if (card != null) {
                    headerOptions.put("Content-Type", "image/png");
                    body = card;
                } else {
                    statusCode = 404;
                }

                break;
        }

        return new HttpResponse(statusCode, headerOptions, body, chunked);

    }

    /** @return the value of the SESSID cookie of the request, or null */
    private String getSession(HttpRequest req) {
        return req.getCookie("SESSID");
    }

    /**
     * Computes the Sec-WebSocket-Accept value of the handshake:
     * Base64(SHA-1(client key + GUID)).
     */
    private String computeAccept(String clientKey) {

        clientKey += WEBSOCKET_GUID;

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] hashBytes = md.digest(clientKey.getBytes(StandardCharsets.UTF_8));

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

        }
    }

    /**
     * Game loop over the WebSocket: each message received is a Blackjack Protocol
     * request, handled by the GameSession of the player's session. Ends when the
     * game is over (QUIT or no money left: a new game is then prepared) or when the
     * connection is lost (the game is kept so that it can be resumed).
     *
     * @throws IOException if the connection fails, times out or is closed
     */
    private void playWebSocket(HttpRequest request) throws IOException {

        String sessId = getSession(request);
        Session session = sessionManager.getOrCreate(sessId, System.currentTimeMillis());

        GameSession game = session.getGame();

        WebSocket ws = new WebSocket(socket);

        while (game.isRunning()) {
            String msg = ws.receive();
            String answer = game.handle(msg);

            if (answer != null) {
                ws.send(answer);
            }

            Leaderboard.record(session.getId(), session.getName(), game.getBankroll());

        }

        session.newGame();
    }
}
