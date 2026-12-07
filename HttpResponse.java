import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;
import java.util.LinkedHashMap;

public class HttpResponse {

    private static final int MAX_CHUNK_SIZE = 128;

    private int statusCode;
    private Map<String, String> headerOptions;
    private byte[] body;
    private boolean chunked;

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

    public int getStatusCode() {
        return this.statusCode;
    }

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
    }
    
}
