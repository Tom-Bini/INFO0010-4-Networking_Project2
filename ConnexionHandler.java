import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;

public class ConnexionHandler implements Runnable{

    Socket socket;
    SessionManager sessionManager;

    ConnexionHandler(Socket s, SessionManager sm) {

       this.socket = s;
       this.sessionManager = sm;

    }

    public void run() {

        try {

            socket.setSoTimeout(60000);

            HttpRequest request = new HttpRequest(socket.getInputStream());

            HttpResponse response = route(request);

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

                    body = request.getBody();

                    String bodyText = body.toString();

                    int indexEqual = bodyText.indexOf("=");

                    if (indexEqual <= 0) {
                        String bodyKey = bodyText.substring(0, indexEqual);
                        String bodyValue = bodyText.substring(indexEqual + 1);

                        if (bodyKey.equals("name")) {
                            bodyValue = URLDecoder.decode(bodyValue, "UTF-8");
                            session.setName(bodyValue);
                        }
                    }

                    

                } else if (methodName.equals("GET")) {

                    sessId = getSession(request);
                    session = sessionManager.getOrCreate(sessId, System.currentTimeMillis());

                    if (sessId != null && !session.getId().equals(sessId)) {
                        headerOptions.put("Set-Cookie", "SESSID=" + session.getId() + "; path=/; Max-Age=600");
                    } else if (sessId == null) {
                        headerOptions.put("Set-Cookie", "SESSID=" + session.getId() + "; path=/; Max-Age=600");
                    }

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
                if (methodName.equals("POST")) {
                    statusCode = 405;
                    headerOptions.put("Allow", "GET");
                }
                break;

            case "/ws":

                break;

            default:
                statusCode = 404;
                break;
        }

        return new HttpResponse(statusCode, headerOptions, body, chunked);

    }

    private String getSession(HttpRequest req) {
        return req.getCookie("SESSID");
    }

    private void send(HttpResponse response) {
        try {
            response.send(socket.getOutputStream());
        } catch (IOException e) {

        }
    }
}
