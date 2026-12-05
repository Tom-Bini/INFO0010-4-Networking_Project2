import java.io.EOFException;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.HashMap;

public class ConnexionHandler implements Runnable{

    Socket socket;
    HttpRequest request;
    HttpResponse response;

    ConnexionHandler() throws IOException{
       
    }

    public void run() {
         socket = s;

        try {

            socket.setSoTimeout(60000);

            request = new HttpRequest(s.getInputStream());

            response = new HttpResponse(200, );
            

        } catch (BlackjackServerException e) {
            
        } catch (EOFException e) {

        } catch (SocketTimeoutException e) {

        } finally {

            socket.close();

        }
    }
}
