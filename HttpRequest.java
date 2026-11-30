import java.io.*;
import java.util.*;

public class HttpRequest {

    public static class BlackjackServerException extends Exception {
        final private int error;
        public BlackjackServerException(String message, int errorCode) {
            super(message);
            this.error = errorCode;
        }

        public int getErrorCode() {
            return this.error;
        }
    }

    private static final int LENGTH_LIMIT = 8192;
    private static final String PROTOCOL_VERSION_REGEX = "HTTP/\\d+\\.\\d+";

    private final InputStream inputStream;
    private final String requestLine;
    private String methodName;
    private String url;
    private String httpVersion;

    
    HttpRequest(InputStream in) throws IOException, EOFException, BlackjackServerException {
        this.inputStream = in;

        this.requestLine = this.readLine();

        readRequestLine(requestLine);

    }

    public String readLine() throws IOException, EOFException, BlackjackServerException {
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

    public void readRequestLine(String requestLine) throws BlackjackServerException {

        String[] requestLineParts = requestLine.split(" ");

        if (requestLineParts.length != 3 || requestLine.endsWith(" ")) {
            throwError400(requestLine);
        }

        for (String part : requestLineParts) {
            if (part.equals("")) {
                throwError400(requestLine);
            }
        }

        this.methodName = requestLineParts[0];
        this.url = requestLineParts[1];

        if (!url.startsWith("/")) {
            throwError400(requestLine);
        }

        if (!requestLineParts[2].matches(PROTOCOL_VERSION_REGEX)) {
            throwError400(requestLine);
        }

        String[] protocolInfos = requestLineParts[2].split("/");

        this.httpVersion = protocolInfos[1];

        if (!httpVersion.equals("1.1")) {
            throw new BlackjackServerException("HTTP Version not supported : " + this.httpVersion, 505);
        }
    }

    private static void throwError400(String msg) throws BlackjackServerException {
        throw new BlackjackServerException("Request line not well formated : " + msg, 400);
    }

    private static void test(String requestLine, int expectedCode) {
        int currentCode = 0;

        try {
            
            byte[] bytes = (requestLine + "\r\n\r\n").getBytes();
            new HttpRequest(new ByteArrayInputStream(bytes));

        } catch (BlackjackServerException e) {
            currentCode = e.getErrorCode();
        } catch (IOException e) {
            currentCode = -1;
        } catch (RuntimeException e) {
            currentCode = -2;
        }

        String result = "OK";

        if (currentCode != expectedCode) {
            result = "ECHEC";
        }

        System.out.println(result + " \"" + requestLine + "\" attendu "
            + expectedCode + ", obtenu " + currentCode);
    }

    public static void main(String[] args) {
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
    }
}
