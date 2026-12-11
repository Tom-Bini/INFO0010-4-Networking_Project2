import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
 
/**
 * ServerTests - all the tests of the project in one program.
 *
 * Usage (from the project folder, after "javac *.java"):
 *   java ServerTests           offline tests only (no server needed)
 *   start "java BlackjackServer 4" in another terminal, then:
 *   java ServerTests server    offline tests + tests against the running server (~10 s)
 *   java ServerTests slow      the same + slow tests (timeouts, slowloris, flood: ~3 min)
 * Offline tests: the unit tests of HttpRequest and HttpResponse, session
 * expiration with simulated times, and the order of the leaderboard.
 * Server tests: HTTP status codes for valid and malformed requests, chunked
 * encoding, cookies, the Blackjack Protocol over a WebSocket (a minimal client
 * is implemented below), random complete games checked against the rules, the
 * leaderboard, two tabs on one session, attacks (injections, path traversal,
 * oversized frames) and concurrent requests.
 *
 * Every check prints [OK] or [FAIL]; the exit code is 1 if a check failed.
 */
public class ServerTests {
 
    private static final String HOST = "localhost";
    private static final int PORT = 8014;
    private static final String H = "Host: " + HOST + ":" + PORT + "\r\n";
 
    private static int passed = 0;
    private static int failed = 0;
    private static final Random RND = new Random();
 
    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : "offline";
 
        section("Offline tests");
        unitTests();
        sessionExpiry();
        leaderboardOrder();
 
        if (mode.equals("server") || mode.equals("slow")) {
            section("HTTP");
            httpStatusCodes();
            chunkedAndCookies();
            section("Blackjack Protocol over WebSocket");
            protocolCommands();
            leaderboardContent();
            randomGames(150);
            twoTabs();
            section("Security");
            injections();
            oversizedFrames();
            concurrentRequests();
        }
        if (mode.equals("slow")) {
            section("Slow tests (timeouts and flood)");
            slowTests();
        }
 
        System.out.println("\n" + passed + " checks passed, " + failed + " failed");
        System.exit(failed == 0 ? 0 : 1);
    }
 
    // ------------------------------------------------------------------ helpers
 
    private static void section(String title) {
        System.out.println("\n== " + title);
    }
 
    /** Records and prints the result of one check. */
    private static void check(boolean ok, String name, String detail) {
        if (ok) {
            passed++;
            System.out.println("[OK]   " + name);
        } else {
            failed++;
            System.out.println("[FAIL] " + name + "  -> " + detail);
        }
    }
 
    private static void check(boolean ok, String name) {
        check(ok, name, "");
    }
 
    /**
     * Sends raw bytes on a new connection and reads everything until the server
     * closes it (or until the timeout).
     *
     * @return the response (one char per byte), "" if the server closed without answering
     */
    static String raw(byte[] request, int timeoutMs) throws IOException {
        try (Socket s = new Socket(HOST, PORT)) {
            s.setSoTimeout(timeoutMs);
            s.getOutputStream().write(request);
            s.getOutputStream().flush();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            try {
                int n;
                while ((n = s.getInputStream().read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            } catch (SocketTimeoutException e) {
                out.write("<<TIMEOUT>>".getBytes(StandardCharsets.ISO_8859_1));
            } catch (IOException e) {
                // connection reset: keep what was received
            }
            return out.toString(StandardCharsets.ISO_8859_1);
        }
    }
 
    static String raw(String request) throws IOException {
        return raw(request.getBytes(StandardCharsets.ISO_8859_1), 5000);
    }
 
    /** @return the status code of a response, -1 if there is none */
    static int status(String response) {
        Matcher m = Pattern.compile("^HTTP/1\\.1 (\\d{3}) ").matcher(response);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }
 
    /** @return the value of a response header, or null */
    static String header(String response, String name) {
        String head = response.split("\r\n\r\n", 2)[0];
        for (String line : head.split("\r\n")) {
            if (line.toLowerCase().startsWith(name.toLowerCase() + ":")) {
                return line.substring(name.length() + 1).trim();
            }
        }
        return null;
    }
 
    /** @return the session id set by a response, or null */
    static String cookie(String response) {
        Matcher m = Pattern.compile("SESSID=([^;\r\n]+)").matcher(response);
        return m.find() ? m.group(1) : null;
    }
 
    /** GET /play.html without cookie: creates a new session. */
    static String newSession() throws IOException {
        return cookie(raw("GET /play.html HTTP/1.1\r\n" + H + "\r\n"));
    }
 
    /** POST of the name form (body in UTF-8). */
    static String postName(String sid, String name) throws IOException {
        byte[] body = ("name=" + URLEncoder.encode(name, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
        String head = "POST /play.html HTTP/1.1\r\n" + H + (sid == null ? "" : "Cookie: SESSID=" + sid + "\r\n")
                + "Content-Length: " + body.length + "\r\n\r\n";
        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write(head.getBytes(StandardCharsets.ISO_8859_1));
        req.write(body);
        return raw(req.toByteArray(), 5000);
    }
 
    /** GET of a page decoded as UTF-8 (chunked bodies are decoded). */
    static String page(String path, String sid) throws IOException {
        String r = raw("GET " + path + " HTTP/1.1\r\n" + H + (sid == null ? "" : "Cookie: SESSID=" + sid + "\r\n") + "\r\n");
        String body = r.split("\r\n\r\n", 2)[1];
        if ("chunked".equals(header(r, "Transfer-Encoding"))) {
            body = dechunk(body).text;
        }
        return new String(body.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
    }
 
    /** Result of the decoding of a chunked body. */
    static class Dechunked {
        String text = "";
        int chunks = 0;
        int maxChunk = 0;
        boolean wellFormed = true;
    }
 
    static Dechunked dechunk(String body) {
        Dechunked d = new Dechunked();
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (true) {
            int eol = body.indexOf("\r\n", i);
            if (eol < 0) { d.wellFormed = false; break; }
            int size = Integer.parseInt(body.substring(i, eol), 16);
            if (size == 0) {
                d.wellFormed &= body.substring(eol).equals("\r\n\r\n");
                break;
            }
            sb.append(body, eol + 2, eol + 2 + size);
            d.wellFormed &= body.startsWith("\r\n", eol + 2 + size);
            d.chunks++;
            d.maxChunk = Math.max(d.maxChunk, size);
            i = eol + 4 + size;
        }
        d.text = sb.toString();
        return d;
    }
 
    /** Minimal WebSocket client: handshake, masked text frames, unmasked server frames. */
    static class Ws implements AutoCloseable {
        final Socket s;
        final InputStream in;
        final OutputStream out;
        final String handshake;
 
        Ws(String sid) throws Exception {
            this(sid, null);
        }
 
        Ws(String sid, String origin) throws Exception {
            s = new Socket(HOST, PORT);
            s.setSoTimeout(5000);
            in = s.getInputStream();
            out = s.getOutputStream();
            byte[] nonce = new byte[16];
            RND.nextBytes(nonce);
            String key = Base64.getEncoder().encodeToString(nonce);
            out.write(("GET /ws HTTP/1.1\r\n" + H + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: " + key + "\r\n"
                    + (sid == null ? "" : "Cookie: SESSID=" + sid + "\r\n")
                    + (origin == null ? "" : "Origin: " + origin + "\r\n") + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            StringBuilder head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) {
                int b = in.read();
                if (b == -1) { break; }
                head.append((char) b);
            }
            handshake = head.toString();
            if (status(handshake) == 101) {
                byte[] sha = MessageDigest.getInstance("SHA-1").digest(
                        (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.ISO_8859_1));
                if (!Base64.getEncoder().encodeToString(sha).equals(header(handshake, "Sec-WebSocket-Accept"))) {
                    throw new IOException("wrong Sec-WebSocket-Accept");
                }
            }
        }
 
        /** Sends raw frame bytes (used by the attacks). */
        void sendRaw(byte[] frame) throws IOException {
            out.write(frame);
            out.flush();
        }
 
        /** Sends one masked text frame. */
        void send(String msg) throws IOException {
            byte[] p = msg.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream f = new ByteArrayOutputStream();
            f.write(0x81);
            if (p.length < 126) {
                f.write(0x80 | p.length);
            } else {
                f.write(0x80 | 126);
                f.write(p.length >> 8);
                f.write(p.length & 0xFF);
            }
            byte[] mask = new byte[4];
            RND.nextBytes(mask);
            f.write(mask);
            for (int i = 0; i < p.length; i++) {
                f.write(p[i] ^ mask[i % 4]);
            }
            sendRaw(f.toByteArray());
        }
 
        private byte[] read(int n) throws IOException {
            byte[] b = new byte[n];
            int done = 0;
            while (done < n) {
                int r = in.read(b, done, n - done);
                if (r == -1) { throw new EOFException(); }
                done += r;
            }
            return b;
        }
 
        /** Receives one text frame from the server. @throws EOFException if the server closed */
        String recv() throws IOException {
            byte[] h = read(2);
            int len = h[1] & 0x7F;
            if (len == 126) {
                byte[] e = read(2);
                len = ((e[0] & 0xFF) << 8) | (e[1] & 0xFF);
            }
            return new String(read(len), StandardCharsets.UTF_8);
        }
 
        String req(String msg) throws IOException {
            send(msg);
            return recv();
        }
 
        /** @return true if the server closes the connection (or sends nothing) within the timeout */
        boolean closedByServer() {
            try {
                return in.read() == -1;
            } catch (IOException e) {
                return true;
            }
        }
 
        public void close() throws IOException {
            s.close();
        }
    }
 
    // ------------------------------------------------------------------ offline tests
 
    /** Runs the main() of HttpRequest and HttpResponse and counts their OK / ECHEC lines. */
    static void unitTests() throws Exception {
        for (String cls : new String[] {"HttpRequest", "HttpResponse"}) {
            PrintStream old = System.out;
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            System.setOut(new PrintStream(buf, true, StandardCharsets.UTF_8));
            try {
                if (cls.equals("HttpRequest")) {
                    HttpRequest.main(new String[0]);
                } else {
                    HttpResponse.main(new String[0]);
                }
            } finally {
                System.setOut(old);
            }
            String outText = buf.toString(StandardCharsets.UTF_8);
            long ok = outText.lines().filter(l -> l.startsWith("OK")).count();
            check(!outText.contains("ECHEC") && ok > 0, "unit tests of " + cls + " (" + ok + " cases)", outText);
        }
    }
 
    /** Session lifetime of 10 minutes, checked with simulated times. */
    static void sessionExpiry() {
        SessionManager m = new SessionManager();
        long t0 = System.currentTimeMillis();
        Session s = m.getOrCreate(null, t0);
        check(m.getOrCreate(s.getId(), t0 + 599_000) == s, "session still valid at 9:59");
        Session s2 = m.getOrCreate(s.getId(), t0 + 600_001);
        check(s2 != s && !s2.getId().equals(s.getId()), "new session (new id) after 10:00");
        m.getOrCreate(null, t0 + 600_002);
        check(m.size() == 2, "expired session purged", "size = " + m.size());
 
        GameSession g = s2.getGame();
        g.handle("QUIT");
        s2.replaceGame(g);
        GameSession g2 = s2.getGame();
        s2.replaceGame(g); // second replacement of the same finished game: ignored
        check(g2 != g && s2.getGame() == g2, "finished game replaced only once");
    }
 
    /** The leaderboard lists every player, best first, and keeps the best score of each. */
    static void leaderboardOrder() {
        Leaderboard.record("offline-a", "pa", 120);
        Leaderboard.record("offline-b", "pb", 300);
        Leaderboard.record("offline-c", "pc", 0);
        Leaderboard.record("offline-a", "pa", 50); // lower than its best: ignored
        String rows = Leaderboard.rowsHtml();
        int a = rows.indexOf(">pa<");
        int b = rows.indexOf(">pb<");
        int c = rows.indexOf(">pc<");
        check(a > 0 && b > 0 && c > 0, "every player listed, even with 0 chips");
        check(b < a && a < c, "players sorted best first");
        check(rows.contains("<td>120</td>") && !rows.contains("<td>50</td>"), "best score of a player kept");
 
        // a player renamed from "rA" to "rB": both names keep their own score
        Leaderboard.record("offline-r", "rA", 150);
        Leaderboard.rename("offline-r", "rA", "rB");
        Leaderboard.record("offline-r", "rB", 90);
        rows = Leaderboard.rowsHtml();
        check(rows.contains(">rA</td><td>150<") && rows.contains(">rB</td><td>90<"),
                "after a rename, the previous name keeps its score and the new one has its own");
        // scores made without a name go to the first name chosen
        int anonymousBefore = Leaderboard.rowsHtml().split("Anonymous", -1).length;
        Leaderboard.record("offline-n", "", 130);
        Leaderboard.rename("offline-n", "", "rC");
        rows = Leaderboard.rowsHtml();
        check(rows.contains(">rC</td><td>130<") && rows.split("Anonymous", -1).length == anonymousBefore,
                "anonymous score given to the first name chosen");
    }
 
    // ------------------------------------------------------------------ HTTP tests
 
    /** Valid and malformed requests, with the status code expected for each. */
    static void httpStatusCodes() throws IOException {
        String p = "POST /play.html HTTP/1.1\r\n" + H;
        String ws = "GET /ws HTTP/1.1\r\n" + H + "Upgrade: websocket\r\nConnection: Upgrade\r\n";
        Object[][] cases = {
            {"GET /", "GET / HTTP/1.1\r\n" + H + "\r\n", 303},
            {"GET /play.html", "GET /play.html HTTP/1.1\r\n" + H + "\r\n", 200},
            {"GET with query string", "GET /play.html?x=1 HTTP/1.1\r\n" + H + "\r\n", 200},
            {"GET /leaderboard.html", "GET /leaderboard.html HTTP/1.1\r\n" + H + "\r\n", 200},
            {"GET card", "GET /AS.png HTTP/1.1\r\n" + H + "\r\n", 200},
            {"GET back of card", "GET /Back.png HTTP/1.1\r\n" + H + "\r\n", 200},
            {"GET /style.css", "GET /style.css HTTP/1.1\r\n" + H + "\r\n", 200},
            {"absolute URL", "GET http://localhost:8014/play.html HTTP/1.1\r\n" + H + "\r\n", 200},
            {"LF-only line endings", "GET / HTTP/1.1\n" + H.replace("\r", "") + "\n", 303},
            {"GET with Content-Length: 0", "GET / HTTP/1.1\r\n" + H + "Content-Length: 0\r\n\r\n", 303},
            {"unknown path", "GET /nope HTTP/1.1\r\n" + H + "\r\n", 404},
            {"card in a folder", "GET /cards/AS.png HTTP/1.1\r\n" + H + "\r\n", 404},
            {"invalid card", "GET /1S.png HTTP/1.1\r\n" + H + "\r\n", 404},
            {"POST /", "POST / HTTP/1.1\r\n" + H + "Content-Length: 0\r\n\r\n", 405},
            {"POST /leaderboard.html", "POST /leaderboard.html HTTP/1.1\r\n" + H + "Content-Length: 0\r\n\r\n", 405},
            {"POST card", "POST /AS.png HTTP/1.1\r\n" + H + "Content-Length: 0\r\n\r\n", 405},
            {"POST /ws", "POST /ws HTTP/1.1\r\n" + H + "Content-Length: 0\r\n\r\n", 405},
            {"POST unknown path", "POST /nope HTTP/1.1\r\n" + H + "Content-Length: 0\r\n\r\n", 404},
            {"POST name", p + "Content-Length: 9\r\n\r\nname=Toto", 303},
            {"POST name with other field", p + "Content-Length: 14\r\n\r\nname=Bob&x=yy1", 303},
            {"POST without Content-Length", p + "\r\nname=Toto", 411},
            {"POST empty name", p + "Content-Length: 5\r\n\r\nname=", 400},
            {"POST name of 21 chars", p + "Content-Length: 26\r\n\r\nname=abcdefghijklmnopqrstu", 400},
            {"POST bad %-encoding", p + "Content-Length: 8\r\n\r\nname=%ZZ", 400},
            {"POST other field only", p + "Content-Length: 7\r\n\r\nfoo=bar", 400},
            {"POST without '='", p + "Content-Length: 4\r\n\r\nname", 400},
            {"POST Content-Length too big", p + "Content-Length: 5000\r\n\r\n", 400},
            {"POST negative Content-Length", p + "Content-Length: -3\r\n\r\n", 400},
            {"PUT", "PUT /play.html HTTP/1.1\r\n" + H + "\r\n", 501},
            {"HEAD", "HEAD /play.html HTTP/1.1\r\n" + H + "\r\n", 501},
            {"DELETE", "DELETE / HTTP/1.1\r\n" + H + "\r\n", 501},
            {"lower-case method", "get / HTTP/1.1\r\n" + H + "\r\n", 501},
            {"HTTP/1.0", "GET / HTTP/1.0\r\n" + H + "\r\n", 505},
            {"HTTP/2.0", "GET / HTTP/2.0\r\n" + H + "\r\n", 505},
            {"invalid version", "GET / HTTP/one\r\n" + H + "\r\n", 400},
            {"missing Host", "GET / HTTP/1.1\r\n\r\n", 400},
            {"garbage", "hello world\r\n\r\n", 400},
            {"binary garbage", "\u0000\u0001\u0002\u00ff\r\n\r\n", 400},
            {"header without colon", "GET / HTTP/1.1\r\n" + H + "NoColon\r\n\r\n", 400},
            {"line of 9000 bytes", "GET /" + "a".repeat(9000) + " HTTP/1.1\r\n" + H + "\r\n", 400},
            {"300 headers", "GET / HTTP/1.1\r\n" + H + "X-a: b\r\n".repeat(300) + "\r\n", 400},
            {"WebSocket without Upgrade", "GET /ws HTTP/1.1\r\n" + H + "\r\n", 400},
            {"WebSocket version 8", ws + "Sec-WebSocket-Version: 8\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n", 400},
            {"WebSocket without key", ws + "Sec-WebSocket-Version: 13\r\n\r\n", 400},
        };
        for (Object[] c : cases) {
            String r = raw((String) c[1]);
            check(status(r) == (int) c[2], c[0] + " -> " + c[2], "got " + status(r));
        }
 
        String r = raw("GET / HTTP/1.1\r\n" + H + "\r\n");
        check("/play.html".equals(header(r, "Location")), "303 has Location: /play.html");
        r = raw("POST / HTTP/1.1\r\n" + H + "Content-Length: 0\r\n\r\n");
        check("GET".equals(header(r, "Allow")), "405 has Allow: GET");
        r = raw("GET /AS.png HTTP/1.1\r\n" + H + "\r\n");
        check("image/png".equals(header(r, "Content-Type")) && r.contains("\u0089PNG"), "card served as image/png");
 
        // the WebSocket key example of RFC 6455
        r = raw(ws + "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n");
        check(status(r) == 101 && "s3pPLMBiTxaQ9kYGzzhZRbK+xOo=".equals(header(r, "Sec-WebSocket-Accept")),
                "handshake: Sec-WebSocket-Accept of RFC 6455");
    }
 
    /** play.html in chunks of at most 128 bytes, Base64 logo, cookies, escaped name. */
    static void chunkedAndCookies() throws IOException {
        String r = raw("GET /play.html HTTP/1.1\r\n" + H + "\r\n");
        check("chunked".equals(header(r, "Transfer-Encoding")) && header(r, "Content-Length") == null,
                "play.html sent with Transfer-Encoding: chunked");
        Dechunked d = dechunk(r.split("\r\n\r\n", 2)[1]);
        check(d.wellFormed && d.maxChunk <= 128, "chunks well formed and <= 128 bytes",
                d.chunks + " chunks, max " + d.maxChunk);
        check(d.text.startsWith("<!DOCTYPE html>") && d.text.trim().endsWith("</html>"), "page complete after decoding");
        check(d.text.contains("data:image/png;base64,iVBOR"), "logo embedded in Base64");
        check(d.text.contains("<noscript>"), "page warns when JavaScript is disabled");
 
        String setCookie = header(r, "Set-Cookie");
        check(setCookie != null && setCookie.contains("Max-Age=600") && setCookie.contains("HttpOnly")
                && setCookie.contains("path=/"),
                "Set-Cookie with path=/, Max-Age=600, HttpOnly", setCookie);
 
        String sid = cookie(r);
        String r2 = raw("GET /play.html HTTP/1.1\r\n" + H + "Cookie: a=1; SESSID=" + sid + "\r\n\r\n");
        check(header(r2, "Set-Cookie") == null, "known cookie reused (no new Set-Cookie)");
        String r3 = raw("GET /play.html HTTP/1.1\r\n" + H + "Cookie: SESSID=attacker-chosen-id\r\n\r\n");
        check(cookie(r3) != null && !cookie(r3).equals("attacker-chosen-id"), "unknown id replaced (no session fixation)");
 
        check(status(postName(sid, "Jérôme 🃏")) == 303, "name with accents and emoji accepted");
        check(page("/play.html", sid).contains("value=\"Jérôme 🃏\""), "name shown in the page after the 303");
    }
 
    // ------------------------------------------------------------------ protocol tests
 
    static void protocolCommands() throws Exception {
        String sid = newSession();
        try (Ws w = new Ws(sid)) {
            String[][] expected = {
                {"STATUS", "NO ACTIVE ROUND"}, {"BANK", "BANKROLL 100"}, {"HIT", "NO ACTIVE ROUND"},
                {"STAND", "NO ACTIVE ROUND"}, {"BET", "WRONG"}, {"BET 0", "INVALID BET"},
                {"BET 010", "INVALID BET"}, {"BET -5", "INVALID BET"}, {"BET abc", "INVALID BET"},
                {"BET 101", "INSUFFICIENT FUNDS"}, {"BET 99999999999999999999999", "INSUFFICIENT FUNDS"},
                {"BET 10 20", "WRONG"}, {"bet 10", "WRONG"}, {"BANK x", "WRONG"}, {"STATUS x", "WRONG"},
                {"", "WRONG"}, {"HELLO", "WRONG"}, {"QUIT now", "WRONG"}, {"BANK ", "WRONG"},
                {"BANK\r\nBET 100", "WRONG"}, {"BANK\r\n\r\n", "BANKROLL 100"},
            };
            for (String[] e : expected) {
                String got = w.req(e[0]);
                check(got.equals(e[1]), "'" + e[0].replace("\r\n", "\\r\\n") + "' -> " + e[1], got);
            }
 
            // start a round that is not settled on the deal (naturals end it at once)
            String r = "";
            for (int i = 0; i < 20 && !r.contains("??"); i++) {
                r = w.req("BET 1");
            }
            check(r.matches("PLAYER( [2-9TJQKA][CDHS])+ \\d+\r\nDEALER [2-9TJQKA][CDHS] \\?\\?"),
                    "BET: player hand + total, dealer second card hidden", r);
            check(w.req("BET 1").equals("ROUND IN PROGRESS"), "BET during a round -> ROUND IN PROGRESS");
            check(w.req("STATUS").equals(r), "STATUS returns the hands of the round");
            check(w.req("HIT x").equals("WRONG") && w.req("STAND x").equals("WRONG"), "HIT x / STAND x -> WRONG");
        }
        try (Ws w = new Ws(sid)) {
            check(w.req("STATUS").contains("??"), "round resumed after reconnection (STATUS)");
            w.send("QUIT");
            check(w.closedByServer(), "QUIT closes the WebSocket");
        }
        try (Ws w = new Ws(sid)) {
            check(w.req("BANK").equals("BANKROLL 100") && w.req("STATUS").equals("NO ACTIVE ROUND"),
                    "new game after QUIT");
        }
        try (Ws w = new Ws(null)) {
            check(w.req("BANK").equals("BANKROLL 100"), "WebSocket without cookie gets a fresh game");
        }
    }
 
    /** Best total of a list of cards (Aces count 11, then 1 while the total exceeds 21). */
    static int total(List<String> cards) {
        int t = 0;
        int aces = 0;
        for (String c : cards) {
            char r = c.charAt(0);
            t += (r == 'A') ? 11 : ("TJQK".indexOf(r) >= 0) ? 10 : r - '0';
            if (r == 'A') { aces++; }
        }
        while (t > 21 && aces > 0) { t -= 10; aces--; }
        return t;
    }
 
    static List<String> cardsOf(String line) {
        String[] p = line.split(" ");
        List<String> cards = new ArrayList<>();
        for (int i = 1; i < p.length - 1; i++) { cards.add(p[i]); }
        return cards;
    }
 
    static String lineStarting(String[] lines, String prefix) {
        for (String l : lines) { if (l.startsWith(prefix)) { return l; } }
        return "";
    }
 
    /**
     * Plays complete games with random bets and decisions and recomputes every
     * total, payout, dealer draw, bankroll and GAME OVER condition independently.
     */
    static void randomGames(int games) throws Exception {
        List<String> errors = new ArrayList<>();
        int rounds = 0;
        for (int g = 0; g < games; g++) {
            try (Ws w = new Ws(newSession())) {
                long bank = 100;
                Set<String> seen = new HashSet<>();
                boolean over = false;
                while (!over && errors.size() < 10) {
                    long bet = (bank == 1) ? 1 : new long[] {1, 1 + (long) RND.nextInt((int) bank), bank}[RND.nextInt(3)];
                    String[] r = w.req("BET " + bet).split("\r\n");
                    bank -= bet;
                    rounds++;
                    while (true) {
                        String pl = lineStarting(r, "PLAYER");
                        String dl = lineStarting(r, "DEALER");
                        List<String> pc = cardsOf(pl);
                        int pt = Integer.parseInt(pl.substring(pl.lastIndexOf(' ') + 1));
                        if (total(pc) != pt) { errors.add("player total: " + pl); }
                        if (dl.endsWith("??")) {
                            if (pt >= 21) { errors.add("round still open with " + pt); }
                            String action = (pt < 17 && RND.nextDouble() < 0.8) ? "HIT" : "STAND";
                            r = w.req(action).split("\r\n");
                            continue;
                        }
                        List<String> dc = cardsOf(dl);
                        int dt = Integer.parseInt(dl.substring(dl.lastIndexOf(' ') + 1));
                        if (total(dc) != dt) { errors.add("dealer total: " + dl); }
                        for (String c : pc) { if (!seen.add(c)) { errors.add("card dealt twice: " + c); } }
                        for (String c : dc) { if (!seen.add(c)) { errors.add("card dealt twice: " + c); } }
 
                        boolean natP = pc.size() == 2 && pt == 21;
                        boolean natD = dc.size() == 2 && dt == 21;
                        String expected;
                        if (natP && !natD) { expected = "BLACKJACK " + (bet * 3 / 2); }
                        else if (natP) { expected = "PUSH 0"; }
                        else if (natD && pc.size() == 2) { expected = "LOSE " + bet; }
                        else if (pt > 21) {
                            expected = "LOSE " + bet;
                            if (dc.size() != 2) { errors.add("dealer drew after a bust"); }
                        } else {
                            if (dc.size() > 2 && total(dc.subList(0, dc.size() - 1)) > 16) { errors.add("dealer drew on 17+: " + dl); }
                            if (dt > 21 || pt > dt) { expected = "WIN " + bet; }
                            else if (pt == dt) { expected = "PUSH 0"; }
                            else { expected = "LOSE " + bet; }
                        }
                        String result = lineStarting(r, expected.split(" ")[0]);
                        if (!result.equals(expected)) { errors.add("expected " + expected + " in " + String.join(" | ", r)); }
 
                        if (expected.startsWith("WIN")) { bank += 2 * bet; }
                        else if (expected.startsWith("BLACKJACK")) { bank += bet + bet * 3 / 2; }
                        else if (expected.startsWith("PUSH")) { bank += bet; }
 
                        boolean gameOver = String.join("\n", r).contains("GAME OVER");
                        boolean shouldEnd = bank == 0 || 52 - seen.size() < 4;
                        if (gameOver != shouldEnd) { errors.add("GAME OVER " + gameOver + " with bank " + bank + ", " + (52 - seen.size()) + " cards left"); }
                        if (gameOver) {
                            over = true;
                            if (!lineStarting(r, "BANKROLL").equals("BANKROLL " + bank)) { errors.add("final bankroll, expected " + bank); }
                        } else if (!w.req("BANK").equals("BANKROLL " + bank)) {
                            errors.add("bankroll, expected " + bank);
                        }
                        break;
                    }
                }
            }
        }
        check(errors.isEmpty(), games + " random games (" + rounds + " rounds) follow the rules", errors.toString());
    }
 
    /** Every player who settled a round appears on the leaderboard, losers included. */
    static void leaderboardContent() throws Exception {
        String tag = Integer.toHexString(RND.nextInt(0xFFFF));
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String sid = newSession();
            String name = "T" + tag + "-" + i;
            postName(sid, name);
            try (Ws w = new Ws(sid)) {
                if (i == 0) { continue; } // never bets: must not appear
                String r = w.req(i % 2 == 0 ? "BET 100" : "BET 1");
                while (r.contains("??")) { r = w.req("STAND"); }
                names.add(name);
            }
        }
        String lb = page("/leaderboard.html", null);
        int found = 0;
        for (String n : names) { if (lb.contains(">" + n + "<")) { found++; } }
        check(found == names.size(), "all " + names.size() + " players who played are on the leaderboard", found + " found");
        check(!lb.contains(">T" + tag + "-0<"), "player who never bet is not on the leaderboard");
 
        // same player, two names: both stay, each with the score made under it
        String sid = newSession();
        String first = "R" + tag + "-first";
        String second = "R" + tag + "-second";
        postName(sid, first);
        long afterFirst = playOneRound(sid, "BET 10");
        postName(sid, second);
        long afterSecond = playOneRound(sid, "BET 5");
        lb = page("/leaderboard.html", null);
        check(lb.contains(">" + first + "</td><td>" + afterFirst + "<"), "first name keeps its score after a rename", first + " " + afterFirst);
        check(lb.contains(">" + second + "</td><td>" + afterSecond + "<"), "second name has its own score", second + " " + afterSecond);
    }
 
    /** Plays one round (BET then STAND) and returns the bankroll after it. */
    static long playOneRound(String sid, String bet) throws Exception {
        try (Ws w = new Ws(sid)) {
            String r = w.req(bet);
            while (r.contains("??")) { r = w.req("STAND"); }
            String bank = w.req("BANK");
            return Long.parseLong(bank.substring("BANKROLL ".length()));
        }
    }
 
    /** Two WebSockets on the same session: the second cannot play a finished game. */
    static void twoTabs() throws Exception {
        String sid = newSession();
        try (Ws a = new Ws(sid); Ws b = new Ws(sid)) {
            b.req("BANK"); // makes sure the second tab is attached to the current game
            String r = "";
            while (!r.contains("GAME OVER")) {
                r = a.req("BET 1");
                while (r.contains("??")) { r = a.req("STAND"); }
            }
            b.send("BET 1");
            check(b.closedByServer(), "request on a finished game (other tab): no answer, closed");
        }
        try (Ws c = new Ws(sid)) {
            check(c.req("BANK").equals("BANKROLL 100"), "reconnection after GAME OVER starts a new game");
        }
    }
 
    // ------------------------------------------------------------------ security tests
 
    static void injections() throws Exception {
        String sid = newSession();
        String xss = "\"><svg onload=x()>";
        postName(sid, xss);
        try (Ws w = new Ws(sid)) {
            String r = w.req("BET 1");
            while (r.contains("??")) { r = w.req("STAND"); }
        }
        String play = page("/play.html", sid);
        String lb = page("/leaderboard.html", null);
        check(!play.contains(xss) && play.contains("&quot;&gt;&lt;svg"), "HTML in the name escaped in play.html");
        check(!lb.contains(xss) && lb.contains("&quot;&gt;&lt;svg"), "HTML in the name escaped in the leaderboard");
 
        String r = postName(sid, "a\r\nSet-Cookie: x=1");
        check(status(r) == 400 && !r.contains("x=1"), "CR/LF in the name refused (no header injection)");
        check(status(postName(sid, "a\u0000b")) == 400, "NUL character refused");
 
        for (String path : new String[] {"/..%2fBlackjackServer.java", "/%2e%2e/play.html", "/cards/../play.html",
                "/AS.png%00.html", "/..\\play.html", "//etc/passwd", "/../BlackjackServer.java"}) {
            check(status(raw("GET " + path + " HTTP/1.1\r\n" + H + "\r\n")) == 404, "path traversal " + path + " -> 404");
        }
 
        try (Ws same = new Ws(newSession(), "http://" + HOST + ":" + PORT)) {
            check(status(same.handshake) == 101, "WebSocket from the same Origin accepted");
        }
 
        long t = System.currentTimeMillis();
        r = raw(("GET / HTTP/1.1\r\n" + H + ("X-a: " + "a".repeat(8000) + "\r\n").repeat(255) + "\r\n")
                .getBytes(StandardCharsets.ISO_8859_1), 30000);
        check(status(r) == 303 && System.currentTimeMillis() - t < 5000, "2 MB of headers handled quickly");
    }
 
    /**
     * Frames announcing huge payloads: the provided WebSocket class allocates the
     * announced size, so the connection fails, but the server must keep working.
     */
    static void oversizedFrames() throws Exception {
        byte[][] attacks = {
            {(byte) 0x81, (byte) (0x80 | 127), 0, 0, 0, 0, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0, 0, 0, 0}, // 2 GB
            {(byte) 0x81, (byte) (0x80 | 127), 0, 0, 0, 0, 0x0C, 0, 0, 0, 0, 0, 0, 0},                                // 200 MB
            {(byte) 0x81, (byte) (0x80 | 126), (byte) 0x9C, 0x40, 0, 0, 0, 0},                                         // 40000 bytes
        };
        String[] names = {"2 GB", "200 MB", "40000 bytes"};
        for (int i = 0; i < attacks.length; i++) {
            try (Ws w = new Ws(newSession())) {
                w.sendRaw(attacks[i]);
                check(w.closedByServer(), "WebSocket frame of " + names[i] + ": no answer");
            }
        }
        check(status(raw("GET / HTTP/1.1\r\n" + H + "\r\n")) == 303, "server still answers after the attacks");
        try (Ws w = new Ws(newSession())) {
            check(w.req("BANK").equals("BANKROLL 100"), "games still work after the attacks");
        }
    }
 
    /** 400 concurrent requests are all answered correctly. */
    static void concurrentRequests() throws Exception {
        String[] paths = {"/", "/play.html", "/AS.png", "/leaderboard.html", "/nope"};
        int[] codes = {303, 200, 200, 200, 404};
        ExecutorService ex = Executors.newFixedThreadPool(100);
        List<Future<Integer>> results = new ArrayList<>();
        long t = System.currentTimeMillis();
        for (int i = 0; i < 400; i++) {
            final String path = paths[i % 5];
            results.add(ex.submit(() -> status(raw(("GET " + path + " HTTP/1.1\r\n" + H + "\r\n")
                    .getBytes(StandardCharsets.ISO_8859_1), 30000))));
        }
        int good = 0;
        for (int i = 0; i < 400; i++) {
            if (results.get(i).get() == codes[i % 5]) { good++; }
        }
        ex.shutdown();
        check(good == 400, "400 concurrent requests answered correctly (" + (System.currentTimeMillis() - t) + " ms)", good + "/400");
    }
 
    // ------------------------------------------------------------------ slow tests
 
    static void slowTests() throws Exception {
        // silent client: disconnected after 15 s
        long t = System.currentTimeMillis();
        String r = raw(new byte[0], 30000);
        long dt = System.currentTimeMillis() - t;
        check(r.isEmpty() && dt > 13000 && dt < 20000, "silent client disconnected after ~15 s", dt + " ms");
 
        // POST whose body never fully arrives
        t = System.currentTimeMillis();
        r = raw(("POST /play.html HTTP/1.1\r\n" + H + "Content-Length: 50\r\n\r\nname=Toto").getBytes(StandardCharsets.ISO_8859_1), 30000);
        dt = System.currentTimeMillis() - t;
        check(r.isEmpty() && dt < 20000, "incomplete body: no answer, closed after ~15 s", dt + " ms");
 
        // slowloris: one byte every 5 s, dropped by the deadline of the request
        t = System.currentTimeMillis();
        boolean dropped = false;
        try (Socket s = new Socket(HOST, PORT)) {
            byte[] req = ("GET / HTTP/1.1\r\n" + H + "X-Slow: " + "a".repeat(40)).getBytes(StandardCharsets.ISO_8859_1);
            s.setSoTimeout(10);
            for (byte b : req) {
                s.getOutputStream().write(b);
                Thread.sleep(5000);
                try {
                    if (s.getInputStream().read() == -1) { dropped = true; break; }
                } catch (SocketTimeoutException e) {
                    // still open
                }
            }
        } catch (IOException e) {
            dropped = true;
        }
        dt = System.currentTimeMillis() - t;
        check(dropped && dt < 75000, "slowloris client dropped by the request deadline", dt + " ms");
 
        // idle WebSocket closed after 60 s, round resumed on reconnection
        String sid = newSession();
        try (Ws w = new Ws(sid)) {
            String bet = "";
            for (int i = 0; i < 20 && !bet.contains("??"); i++) { bet = w.req("BET 1"); }
            w.s.setSoTimeout(70000);
            t = System.currentTimeMillis();
            check(w.closedByServer() && System.currentTimeMillis() - t > 55000, "idle WebSocket closed after ~60 s");
            try (Ws w2 = new Ws(sid)) {
                check(w2.req("STATUS").equals(bet), "round resumed after the idle timeout");
            }
        }
 
        // session flood: the throughput must not drop as sessions accumulate
        double first = 0;
        double last = 0;
        for (int batch = 0; batch < 6; batch++) {
            ExecutorService ex = Executors.newFixedThreadPool(32);
            List<Future<String>> fs = new ArrayList<>();
            t = System.currentTimeMillis();
            for (int i = 0; i < 5000; i++) {
                fs.add(ex.submit(() -> newSession()));
            }
            for (Future<String> f : fs) { f.get(); }
            ex.shutdown();
            double rate = 5000 * 1000.0 / (System.currentTimeMillis() - t);
            if (batch == 0) { first = rate; }
            last = rate;
        }
        check(last > 0.5 * first, "30000 new sessions: throughput stays stable",
                String.format("%.0f req/s then %.0f req/s", first, last));
    }
}