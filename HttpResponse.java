import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.BufferedWriter;
import java.util.Map;

public class HttpResponse {

    private BufferedWriter writer;

    HttpResponse(int statusCode, Map<String, String> headerOptions, String body, OutputStream out) throws IOException, EOFException {

        writer = new BufferedWriter(new OutputStreamWriter(out));

        String reasonPhrase;

        switch (statusCode) {
            case 101:
                reasonPhrase = "Switching Protocols";
                break;

            case 200:
                reasonPhrase = "OK";
                break;

            case 303:
                reasonPhrase = "See Other";
                break;

            case 400:
                reasonPhrase = "Bad Request";
                break;

            case 404:
                reasonPhrase = "Not Found";
                break;

            case 405:
                reasonPhrase = "Method Not Allowed";
                break;

            case 411:
                reasonPhrase = "Length Required";
                break;

            case 501:
                reasonPhrase = "Not Implemented";
                break;

            case 505:
                reasonPhrase = "HTTP Version Not Supported";
                break;
        
            default:
                reasonPhrase = "Status Code Unsupported";
                break;
        }

        writer.append("HTTP/1.1 " + statusCode + " " + reasonPhrase);
        writer.newLine();

        for (Map.Entry<String, String> entry : headerOptions.entrySet()) {
            writer.append(entry.getKey()).append(": ").append(entry.getValue());
            writer.newLine();
        }
        
        writer.newLine();

        writer.append(body);

    }


    
}
