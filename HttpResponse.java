import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;

public class HttpResponse {

    private int statusCode;
    private Map<String, String> headerOptions;
    private byte[] body;

    HttpResponse(int statusCode, Map<String, String> headerOptions, byte[] body) throws BlackjackServerException{

        this.statusCode = statusCode;

        for (Map.Entry<String, String> entry : this.headerOptions.entrySet()) {
            if(entry.getKey().contains("\r") || entry.getKey().contains("\n") || entry.getValue().contains("\r") || entry.getValue().contains("\n")) {
                throw new BlackjackServerException("Injection of CR and or LF detected", 0);
            }
        }

        this.headerOptions = headerOptions;
        this.body = body;

    }

    public void send(OutputStream out) throws IOException {
        
        String reasonPhrase = readStatusCode(this.statusCode);

        out.write(("HTTP/1.1 " + statusCode + " " + reasonPhrase + "\r\n").getBytes());

        for (Map.Entry<String, String> entry : this.headerOptions.entrySet()) {
            out.write(((entry.getKey()) + ": " + entry.getValue() + "\r\n").getBytes());
        }
        
        out.write("\r\n".getBytes());

        out.write(this.body);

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
    
}
