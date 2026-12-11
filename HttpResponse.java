import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.LinkedHashMap;

/**
 * HttpResponse - an HTTP/1.1 response: status line, headers and body.
 * The Content-Length / Transfer-Encoding and Connection headers are added
 * automatically; send() writes the whole response on a stream.
 */
public class HttpResponse {

    /** Maximum size, in bytes, of a chunk when chunked encoding is used. */
    private static final int MAX_CHUNK_SIZE = 128;

    /** HTTP status code (101, 200, 303, 400...). */
    private int statusCode;
    /** Headers to send, in insertion order (own copy of the caller's map). */
    private Map<String, String> headerOptions;
    /** Body of the response (empty, never null). */
    private byte[] body;
    /** True if the body is sent with chunked transfer encoding. */
    private boolean chunked;

    /**
     * Builds a response. Content-Length (or Transfer-Encoding: chunked) and
     * Connection: close are added here; a 101 or 303 without body gets neither
     * Content-Length nor chunking, and a 101 keeps its own Connection: Upgrade.
     * An error (4xx, 5xx) without body gets a one-line text/plain body.
     *
     * @param statusCode    HTTP status code
     * @param headerOptions extra headers (may be null); copied, never modified
     * @param body          body bytes (may be null for an empty body)
     * @param chunked       true to send the body in chunks of at most 128 bytes
     * @throws IllegalArgumentException if a header is null, contains CR/LF (header
     *         injection) or is Content-Length / Transfer-Encoding (set by this class)
     */
    HttpResponse(int statusCode, Map<String, String> headerOptions, byte[] body, boolean chunked) throws IllegalArgumentException {

        this.statusCode = statusCode;
        this.chunked = chunked;

        if (this.statusCode == 101 || this.statusCode == 303) {
            this.chunked = false;
        }

        if (headerOptions == null) {
            this.headerOptions = new LinkedHashMap<String, String>();
        } else {
            this.headerOptions = new LinkedHashMap<>(headerOptions);
        }

        this.body = body;

        if (this.body == null) {
            this.body = new byte[0];
        }

        for (Map.Entry<String, String> entry : this.headerOptions.entrySet()) {

            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException("One key or value is null");
            }
            
            if(entry.getKey().contains("\r") || entry.getKey().contains("\n") || entry.getValue().contains("\r") || entry.getValue().contains("\n") || entry.getKey().isEmpty() || entry.getKey().contains(":")) {
                throw new IllegalArgumentException("This header makes problems : Key : " + entry.getKey().replace('\r', ' ').replace('\n', ' ') + ", Value : " + entry.getValue().replace('\r', ' ').replace('\n', ' '));
            }

            if (entry.getKey().equalsIgnoreCase("Content-Length")) {
                throw new IllegalArgumentException("Content-Length header already present, must be avoided");
            }

            if (entry.getKey().equalsIgnoreCase("Transfer-Encoding")) {
                throw new IllegalArgumentException("Transfer-Encoding header already present, must be avoided");
            }
        }

        // an error without body gets a short text, so that a browser shows something readable
        if (this.statusCode >= 400 && this.body.length == 0) {
            this.body = (this.statusCode + " " + readStatusCode(this.statusCode) + "\n").getBytes(StandardCharsets.US_ASCII);
            this.headerOptions.putIfAbsent("Content-Type", "text/plain; charset=US-ASCII");
        }

        if (!(this.body.length == 0 && (this.statusCode == 101 || this.statusCode == 303))) {
            if (this.chunked) {
                this.headerOptions.put("Transfer-Encoding", "chunked");
            } else {
                this.headerOptions.put("Content-Length", ((Integer) this.body.length).toString());
            }
        }

        if (this.statusCode != 101) {
            this.headerOptions.put("Connection", "close");
        }

    }

    /**
     * Writes the response (status line, headers, empty line, body) and flushes.
     * With chunked encoding, each chunk is "size in hexadecimal CRLF data CRLF"
     * and the body ends with a chunk of size 0.
     *
     * @param out stream of the client socket
     * @throws IOException if the connection fails
     */
    public void send(OutputStream out) throws IOException {
        
        String reasonPhrase = readStatusCode(this.statusCode);

        out.write(("HTTP/1.1 " + statusCode + " " + reasonPhrase + "\r\n").getBytes("US-ASCII"));

        for (Map.Entry<String, String> entry : this.headerOptions.entrySet()) {
            out.write(((entry.getKey()) + ": " + entry.getValue() + "\r\n").getBytes("US-ASCII"));
        }
        
        out.write("\r\n".getBytes("US-ASCII"));

        if (chunked) {
            int byteIndex = 0;
            int byteAmount = MAX_CHUNK_SIZE;
            int bodyLength = this.body.length;
            String byteAmountHexa;

            while (byteIndex < bodyLength) {
                byteAmount = Math.min(MAX_CHUNK_SIZE, bodyLength - byteIndex);

                byteAmountHexa = Integer.toHexString(byteAmount);

                out.write(byteAmountHexa.getBytes("US-ASCII"));
                out.write("\r\n".getBytes("US-ASCII"));
                out.write(body, byteIndex, byteAmount);
                out.write("\r\n".getBytes("US-ASCII"));

                byteIndex += byteAmount;
            }

            out.write("0\r\n\r\n".getBytes("US-ASCII"));
        } else {
            out.write(this.body);
        }

        out.flush();

    }

    /** @return the reason phrase of a status code ("OK", "Not Found"...) */
    private static String readStatusCode(int statusCode) {
        switch (statusCode) {
            case 101:
                return "Switching Protocols";

            case 200:
                return "OK";

            case 303:
                return "See Other";

            case 400:
                return "Bad Request";

            case 404:
                return "Not Found";

            case 405:
                return "Method Not Allowed";

            case 411:
                return "Length Required";

            case 501:
                return "Not Implemented";

            case 505:
                return "HTTP Version Not Supported";
        
            default:
                return "Status Code Unsupported";
        }
    }

    /** @return the HTTP status code of this response */
    public int getStatusCode() {
        return this.statusCode;
    }

    /** Test helper: sends a response into memory and compares it to the expected text. */
    private static void test(String name, HttpResponse r, String expected) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        r.send(out);
        String got = out.toString("ISO-8859-1"); // 1 octet = 1 caractère : pratique pour comparer
        System.out.println((got.equals(expected) ? "OK   " : "ECHEC") + " " + name);
        if (!got.equals(expected)) {
            System.out.println("  attendu : " + expected.replace("\r", "\\r").replace("\n", "\\n"));
            System.out.println("  obtenu  : " + got.replace("\r", "\\r").replace("\n", "\\n"));
        }
    }

    /** Manual tests of the response format: run with "java HttpResponse". */
    public static void main(String[] args) throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "text/plain");

        test("200 + hi", new HttpResponse(200, h, "hi".getBytes("UTF-8"), false),
            "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\nConnection: close\r\n\r\nhi");

        System.out.println(h.size() == 1 ? "OK    Map de l'appelant intacte" : "ECHEC Map modifiée : " + h);

        test("headers null", new HttpResponse(200, null, "hi".getBytes("UTF-8"), false),
            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nhi");

        test("body null", new HttpResponse(200, h, null, false),
            "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");

        test("404 text body", new HttpResponse(404, null, null, false),
            "HTTP/1.1 404 Not Found\r\nContent-Type: text/plain; charset=US-ASCII\r\nContent-Length: 14\r\nConnection: close\r\n\r\n404 Not Found\n");

        test("chunked 130 bytes", new HttpResponse(200, null, "a".repeat(130).getBytes("UTF-8"), true),
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n80\r\n" + "a".repeat(128) + "\r\n2\r\naa\r\n0\r\n\r\n");

        test("303 redirect", new HttpResponse(303, Map.of("Location", "/play.html"), null, false),
            "HTTP/1.1 303 See Other\r\nLocation: /play.html\r\nConnection: close\r\n\r\n");
    }
    
}
