import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;

public class ConnexionHandler implements Runnable{

    Socket socket;
    HttpRequest request;
    HttpResponse response;

    ConnexionHandler(Socket s) {

       this.socket = s;

    }

    public void run() {

        try {

            socket.setSoTimeout(60000);

            request = new HttpRequest(socket.getInputStream());

            response = route(request);

            response.send(socket.getOutputStream());
            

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

    private HttpResponse route(HttpRequest request) {

        String methodName = request.getMethodName();
        String url = request.getUrl();
        String queryString = request.getQueryString();
        Map<String, String> headerOptions = new HashMap<String, String>();
        byte[] body = new byte[0];
        int statusCode = 200;
        boolean chunked = false;

        switch (methodName) {
            case "GET":
                
                break;

            case "POST":

                break;
        
            default:
                statusCode = 501;
                break;
        }

        switch (url) {
            case "/play.html":
                
                break;

            case "/":
                if (methodName.equals("GET")) {
                    statusCode = 303;
                    url = "/play.html";
                } else {
                    statusCode = 405;
                    headerOptions.put("Allow", "");
                }
                
                break;

            case "leaderboard.html":
                if (methodName.equals("POST")) {
                    statusCode = 405;
                    headerOptions.put("Allow", "");
                }
                 
            case "/logo.png":
                chunked = true;
                break;
        
            default:
                break;
        }

        return new HttpResponse(200, headerOptions, body, false);

    }

    private void send(HttpResponse response) {
        try {
            response.send(socket.getOutputStream());
        } catch (IOException e) {

        }
    }
}
