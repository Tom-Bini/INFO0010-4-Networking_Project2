import java.io.*;
import java.util.*;

public class HttpRequest {

    private static final int LENGTH_LIMIT = 8192;
    private static final int MAX_HEADER_FIELDS = 256;
    private static final int MAX_BODY_LENGTH = 1024;
    private static final String PROTOCOL_VERSION_REGEX = "HTTP/\\d+\\.\\d+";
    private static final String CONTENT_LENGTH_REGEX = "[0-9]{1,9}";

    private final InputStream inputStream;
    private String methodName;
    private String url;
    private String queryString;
    private String httpVersion;
    private Map<String, String> headerOptions;
    private byte[] body;

    
    HttpRequest(InputStream in) throws IOException, EOFException, BlackjackServerException {
        this.inputStream = in;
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

    private String readLine() throws IOException, EOFException, BlackjackServerException {
        boolean lastWasCR = false;
        ByteArrayOutputStream byteArray = new ByteArrayOutputStream();

        for (int i = 0; i < LENGTH_LIMIT; i++) {
            int temp = inputStream.read();

            if (temp == -1) {
                throw new EOFException("Read of the inputStream unexpectedly aborted");
            }

            byte b = (byte) temp;

            byteArray.write((int) b);

            if (lastWasCR) {
                if (b == (byte) '\n') {
                    String line = byteArray.toString("US-ASCII");
                    line = line.substring(0, line.length() - 2);
                    return line;
                } else {
                    lastWasCR = false;
                }
            }

            if (b == (byte) '\r') {
                lastWasCR = true;
            }
        }
        throw new BlackjackServerException("Line length exceeds " + LENGTH_LIMIT + " bytes", 400);
    }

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

    private void readBody() throws BlackjackServerException, IOException {
        switch (methodName) {
            case "GET":
                if (!headerOptions.containsKey("CONTENT-LENGTH")) {
                    body = new byte[0];
                } else {
                    throwError400("GET method contains content-length field");
                }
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

    private static void throwError400(String msg) throws BlackjackServerException {
        throw new BlackjackServerException(msg, 400);
    }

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

    public String getMethodName() {
        return this.methodName;
    }

    public String getUrl() {
        return this.url;
    }

    public String getQueryString() {
        return this.queryString;
    }

    public String getHeaderOptionValue(String optionName) {
        return this.headerOptions.get(optionName.toUpperCase(Locale.ROOT));
    }

    public byte[] getBody() {
        return this.body;
    }

    public String getCookie(String name) {
        String cookieHeader = this.headerOptions.get("Cookie".toUpperCase(Locale.ROOT));

        if (cookieHeader == null) {
            return cookieHeader;
        }

        String[] pairs = cookieHeader.split(";");

        for (String pair : pairs) {
            pair.trim();

            int index = cookieHeader.indexOf("=");

            if (pair.substring(index).contains(name)) {
                
                return cookieHeader.substring(index + 1);
                
            } else {
                
                return null;
                
            }
        }

        cookieHeader = cookieHeader.substring(cookieHeader.indexOf(name));

        return cookieHeader.substring(cookieHeader.indexOf("=") + 1, cookieHeader.indexOf(";"));
    }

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

        testBody(P + "Content-Length: 5\r\n\r\nhello", "hello", 0);
        testBody(P + "Content-Length: 0\r\n\r\n", "", 0);
        testBody(P + "Content-Length: 5\r\n\r\nhelloEXTRA", "hello", 5);  // octets en trop non lus
        testBody("GET / HTTP/1.1\r\nHost: x\r\n\r\n", "", 0);
        testBody(P + "Content-Length: 4\r\n\r\nname", "name", 0);
    }
}
