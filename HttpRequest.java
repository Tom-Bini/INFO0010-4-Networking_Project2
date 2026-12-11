import java.io.*;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;

/**
 * HttpRequest - an HTTP/1.1 request read from a socket: request line, headers
 * and body (for POST). Everything is read byte by byte from the stream, so
 * nothing that follows the request is consumed. A malformed request makes the
 * constructor throw a BlackjackServerException holding the status code to
 * answer: 400 (bad request), 411 (POST without Content-Length) or 505 (version).
 * A deadline bounds the time to receive the whole request, so that a client
 * sending one byte now and then cannot keep a thread of the pool forever.
 */
public class HttpRequest {

    /** Maximum length of a line (request line or header), in bytes. */
    private static final int LENGTH_LIMIT = 8192;
    /** Maximum number of header lines. */
    private static final int MAX_HEADER_FIELDS = 256;
    /** Maximum accepted Content-Length, in bytes. */
    private static final int MAX_BODY_LENGTH = 1024;
    /** Syntax of the protocol version in the request line. */
    private static final String PROTOCOL_VERSION_REGEX = "HTTP/\\d+\\.\\d+";
    /** Syntax of a Content-Length value: digits only. */
    private static final String CONTENT_LENGTH_REGEX = "[0-9]{1,9}";

    /** Stream of the client socket. */
    private final InputStream inputStream;
    /** Method (GET, POST...). */
    private String methodName;
    /** Path of the resource, without the query string. */
    private String url;
    /** Part of the URL after '?' (empty if none). */
    private String queryString;
    /** Protocol version of the request line (only HTTP/1.1 is accepted). */
    private String httpVersion;
    /** Headers, with the option names in upper case. */
    private Map<String, String> headerOptions;
    /** Body of the request (empty for a GET). */
    private byte[] body;
    /** Time (in ms) after which reading the request is abandoned. */
    private final long deadline;

    
    /** Reads a request without time limit (used by the tests of main()). */
    HttpRequest(InputStream in) throws IOException, EOFException, BlackjackServerException {
        this(in, Long.MAX_VALUE);
    }

    /**
     * Reads and checks a whole request from the stream.
     *
     * @param in       input stream of the client socket
     * @param deadline time (System.currentTimeMillis()) before which the request must be received
     * @throws IOException               if the connection fails or times out
     * @throws EOFException              if the client closes before the end of the request
     * @throws BlackjackServerException  if the request is invalid (400, 411, 505)
     */
    HttpRequest(InputStream in, long deadline) throws IOException, EOFException, BlackjackServerException {
        this.inputStream = in;
        this.deadline = deadline;
        this.headerOptions = new HashMap<>();

        String requestLine = this.readLine();

        readRequestLine(requestLine);

        String headerLine;

        int i = 0;

        for (; i <= MAX_HEADER_FIELDS; i++) {

            headerLine = this.readLine();

            if (headerLine.equals("")) {
                break;
            }
            
            readHeaderLine(headerLine);
            
        }

        if (i == MAX_HEADER_FIELDS + 1) {
            throwError400("Header number exceeds " + MAX_HEADER_FIELDS);
        }

        if (!headerOptions.containsKey("HOST")) {
            throwError400("Host header absent");
        }

        readBody();

    }

    /**
     * Reads one line, byte by byte, up to CRLF (a lone LF is tolerated as well,
     * since some software does not respect the standard).
     *
     * @return the line without its terminator
     * @throws BlackjackServerException 400 if the line is longer than LENGTH_LIMIT
     */
    private String readLine() throws IOException, EOFException, BlackjackServerException {
        boolean lastWasCR = false;
        ByteArrayOutputStream byteArray = new ByteArrayOutputStream();

        for (int i = 0; i < LENGTH_LIMIT; i++) {
            int temp = inputStream.read();

            if (temp == -1) {
                throw new EOFException("Read of the inputStream unexpectedly aborted");
            }

            checkDeadline();

            byte b = (byte) temp;

            byteArray.write((int) b);

            if (b == (byte) '\n') {
                // end of line: CRLF, or a lone LF (tolerated)
                String line = byteArray.toString("US-ASCII");
                line = line.substring(0, line.length() - (lastWasCR ? 2 : 1));
                return line;
            }

            lastWasCR = (b == (byte) '\r');
        }
        throw new BlackjackServerException("Line length exceeds " + LENGTH_LIMIT + " bytes", 400);
    }

    /** Throws a SocketTimeoutException once the deadline of the request is passed. */
    private void checkDeadline() throws SocketTimeoutException {
        if (System.currentTimeMillis() > deadline) {
            throw new SocketTimeoutException("Request not received in time");
        }
    }

    /** Checks "METHOD URL HTTP/1.1" and stores the method, the URL and the query string (400 / 505 otherwise). */
    private void readRequestLine(String requestLine) throws BlackjackServerException {

        String[] requestLineParts = requestLine.split(" ");

        if (requestLineParts.length != 3 || requestLine.endsWith(" ")) {
            throwError400(requestLine);
        }

        for (String part : requestLineParts) {
            if (part.equals("")) {
                throwError400(requestLine);
            }
        }

        methodName = requestLineParts[0];
        url = requestLineParts[1];

        // absolute-form "http://host:port/path?query" (RFC 7230, 5.3.2): keep only path and query
        if (url.regionMatches(true, 0, "http://", 0, 7)) {
            try {
                URI uri = new URI(url);
                String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
                url = (uri.getRawQuery() == null) ? path : path + "?" + uri.getRawQuery();
            } catch (URISyntaxException e) {
                throwError400(requestLine);
            }
        }

        if (!url.startsWith("/")) {
            throwError400(requestLine);
        }

        if (!requestLineParts[2].matches(PROTOCOL_VERSION_REGEX)) {
            throwError400(requestLine);
        }

        String[] protocolInfos = requestLineParts[2].split("/");

        httpVersion = protocolInfos[1];

        if (!httpVersion.equals("1.1")) {
            throw new BlackjackServerException("HTTP Version not supported : " + this.httpVersion, 505);
        }

        int indexOfQuery = url.indexOf("?");

        if (indexOfQuery == -1) {
            queryString = "";
        } else {
            queryString = url.substring(indexOfQuery + 1);
            url = url.substring(0, indexOfQuery);
        }
    }

    /** Checks a header line "Name: value" and stores it (400 if malformed). */
    private void readHeaderLine(String headerLine) throws BlackjackServerException {
        int index = headerLine.indexOf(":");

        if (index <= 0) {
            throwError400(headerLine);
        }

        String headerOptionName = headerLine.substring(0, index).toUpperCase(Locale.ROOT);
        String headerOptionValue = headerLine.substring(index + 1);

        if (headerOptionName.endsWith(" ")) {
            throwError400(headerOptionValue);
        }

        String oldValue = headerOptions.put(headerOptionName, headerOptionValue.trim());

        if (oldValue != null && headerOptionName.equals("CONTENT-LENGTH")) {
            throwError400("2 Content-Length fields in headers");
        }
    }

    /** Reads the body: none for a GET; for a POST, Content-Length bytes (411 if absent, 400 if invalid or too big). */
    private void readBody() throws BlackjackServerException, IOException {
        switch (methodName) {
            case "GET":
                // a GET has no body: only an absent or null Content-Length is accepted
                String getLength = headerOptions.get("CONTENT-LENGTH");
                if (getLength != null && !getLength.equals("0")) {
                    throwError400("GET method with a body");
                }
                body = new byte[0];
                break;

            case "POST":
                if (headerOptions.containsKey("CONTENT-LENGTH")) {
                    if (headerOptions.get("CONTENT-LENGTH").equals("0")) {
                        body = new byte[0];
                    } else {
                        int bodyLength;
                        String rawBodyLengthValue = headerOptions.get("CONTENT-LENGTH");

                        if (!rawBodyLengthValue.matches(CONTENT_LENGTH_REGEX)) {
                            throwError400(rawBodyLengthValue);
                        }

                        bodyLength = Integer.parseInt(headerOptions.get("CONTENT-LENGTH"));

                        if (bodyLength > MAX_BODY_LENGTH) {
                            throwError400("Content-Length value exceeds " + MAX_BODY_LENGTH + " : " + bodyLength);
                        }

                        body = new byte[bodyLength];

                        for (int b = 0; b < bodyLength;) {
                            int bytesReceived = inputStream.read(body, b, bodyLength - b);

                            if (bytesReceived == -1) {
                                throw new EOFException("no byte can be read in the body at offset = " + b);
                            }

                            b += bytesReceived;
                            checkDeadline();
                        }

                    }
                } else {
                    throw new BlackjackServerException("POST method without Content-Length", 411);
                }
                break;
        
            default:
                break;
        }
    }

    /** Shortcut to throw a 400 Bad Request error. */
    private static void throwError400(String msg) throws BlackjackServerException {
        throw new BlackjackServerException(msg, 400);
    }

    /** Test helpers: parse a request and compare the outcome with the expected status code or body. */
    private static void test(String requestLine, int expectedCode) {
        test(requestLine, "Host: localhost\r\n", expectedCode);
    }

    private static void test(String requestLine, String headers, int expectedCode) {
        testRaw(requestLine + "\r\n" + headers + "\r\n", expectedCode);
    }

    private static void testBody(String raw, String expectedBody, int expectedLeft) {
        String result;
        try {
            ByteArrayInputStream in = new ByteArrayInputStream(raw.getBytes());
            HttpRequest q = new HttpRequest(in);
            String got = new String(q.getBody());
            boolean ok = got.equals(expectedBody) && in.available() == expectedLeft;
            result = (ok ? "OK   " : "ECHEC") + " body=[" + got + "] restant=" + in.available();
        } catch (Exception e) {
            result = "ECHEC " + e;
        }
        System.out.println(result + "   <- attendu [" + expectedBody + "] restant " + expectedLeft);
    }

    private static void testRaw(String raw, int expectedCode) {
        int currentCode = 0;

        try {
            new HttpRequest(new ByteArrayInputStream(raw.getBytes()));
        } catch (BlackjackServerException e) {
            currentCode = e.getErrorCode();
        } catch (IOException e) {
            currentCode = -1;
        } catch (RuntimeException e) {
            currentCode = -2;
        }

        String result = (currentCode == expectedCode) ? "OK   " : "ECHEC";
        String shown = raw.replace("\r", "\\r").replace("\n", "\\n");
        System.out.println(result + " \"" + shown + "\" attendu "
            + expectedCode + ", obtenu " + currentCode);
    }

    /** @return the method of the request */
    public String getMethodName() {
        return this.methodName;
    }

    /** @return the path of the requested resource */
    public String getUrl() {
        return this.url;
    }

    /** @return the query string (without '?'), empty if none */
    public String getQueryString() {
        return this.queryString;
    }

    /** @return the value of a header (name case-insensitive), or null if absent */
    public String getHeaderOptionValue(String optionName) {
        return this.headerOptions.get(optionName.toUpperCase(Locale.ROOT));
    }

    /** @return the body of the request (empty if none) */
    public byte[] getBody() {
        return this.body;
    }

    /**
     * @param name name of a cookie (e.g. "SESSID")
     * @return its value in the Cookie header, or null if absent
     */
    public String getCookie(String name) {
        String cookieHeader = this.headerOptions.get("Cookie".toUpperCase(Locale.ROOT));

        if (cookieHeader == null) {
            return cookieHeader;
        }

        String[] pairs = cookieHeader.split(";");

        for (String pair : pairs) {
            pair = pair.trim();

            int index = pair.indexOf("=");

            if (index >= 0 && pair.substring(0, index).equals(name)) {
                
                return pair.substring(index + 1);
            }
        }

        return null;
    }

    /** Manual tests of the parser: run with "java HttpRequest". */
    public static void main(String[] args) {
        // --- request line (Host ajouté automatiquement) ---
        test("GET /play.html HTTP/1.1", 0);
        test("GET /play.html HTTP/1.0", 505);
        test("GET /play.html", 400);
        test("", 400);
        test("GET /a BONJOUR", 400);
        test("GET /a HTTP/abc", 400);
        test("GET /a HTTP/1.1/", 400);
        test("GET /play.html HTTP/1.1 ", 400);
        test("GET  HTTP/1.1", 400);
        test(" /a HTTP/1.1", 400);
        test("GET play.html HTTP/1.1", 400);
        test("GET http://localhost:8014/play.html HTTP/1.1", 0);   // absolute-form
        test("GET http://localhost:8014 HTTP/1.1", 0);
        test("GET http://local host/ HTTP/1.1", 400);

        // --- headers ---
        String r = "GET / HTTP/1.1";
        test(r, "Host: x\r\n", 0);
        test(r, "host:x\r\n", 0);
        test(r, "Host:   x   \r\n", 0);
        test(r, "Host: localhost:8014\r\n", 0);
        test(r, "Host: x\r\nX-Vide:\r\n", 0);
        test(r, "", 400);                                    // Host absent
        test(r, "Host: x\r\npas de deux points\r\n", 400);
        test(r, "Host: x\r\n: valeur\r\n", 400);
        test(r, "Host : x\r\n", 400);                        // espace avant ':'
        test(r, "Host: x\r\nContent-Length: 1\r\nContent-Length: 1\r\n", 400);

        // --- flux coupé ---
        testRaw("", -1);                                     // rien reçu
        testRaw("GET / HTTP/1.1\r\nHost: x\r\n", -1);        // pas de ligne vide finale
        testRaw("GET / HTT", -1);                            // request line coupée

        // --- body ---
        String P = "POST /play.html HTTP/1.1\r\nHost: x\r\n";
        testRaw(P + "Content-Length: 5\r\n\r\nhello", 0);
        testRaw(P + "Content-Length: 0\r\n\r\n", 0);
        testRaw(P + "\r\n", 411);                                    // POST sans Content-Length
        testRaw(P + "Content-Length: 5\r\n\r\nhi", -1);              // flux coupé
        testRaw(P + "Content-Length: abc\r\n\r\n", 400);
        testRaw(P + "Content-Length: -1\r\n\r\n", 400);
        testRaw(P + "Content-Length: +5\r\n\r\nhello", 400);
        testRaw(P + "Content-Length: 5 5\r\n\r\nhello", 400);
        testRaw(P + "Content-Length: \r\n\r\n", 400);                // valeur vide
        testRaw(P + "Content-Length: 99999999999\r\n\r\n", 400);     // dépasse un int
        testRaw(P + "Content-Length: 1024\r\n\r\n" + "a".repeat(1024), 0);   // pile à la limite
        testRaw(P + "Content-Length: 1025\r\n\r\n" + "a".repeat(1025), 400); // juste au-dessus
        testRaw("GET / HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\n\r\nhello", 400);
        testRaw("GET / HTTP/1.1\r\nHost: x\r\nContent-Length: 0\r\n\r\n", 0);

        testBody(P + "Content-Length: 5\r\n\r\nhello", "hello", 0);
        testBody(P + "Content-Length: 0\r\n\r\n", "", 0);
        testBody(P + "Content-Length: 5\r\n\r\nhelloEXTRA", "hello", 5);  // octets en trop non lus
        testBody("GET / HTTP/1.1\r\nHost: x\r\n\r\n", "", 0);
        testBody(P + "Content-Length: 4\r\n\r\nname", "name", 0);
    }
}
