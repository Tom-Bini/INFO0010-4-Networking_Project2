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
    private String methodName;
    private String url;
    private String queryString;
    private String httpVersion;
    private Map<String, String> headerOptions;

    
    HttpRequest(InputStream in) throws IOException, EOFException, BlackjackServerException {
        this.inputStream = in;
        this.headerOptions = new HashMap<>();

        String requestLine = this.readLine();

        readRequestLine(requestLine);

        String headerLine;

        while (true) {
            headerLine = this.readLine();
            readHeaderLine(headerLine);

            if (headerLine.equals("")) {
                break;
            }
            
        }

        if (headerOptions.containsKey("HOST")) {
            throwError400("Host header absent");
        }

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

        String headerOptionName = headerLine.substring(0, index).toUpperCase();
        String headerOptionValue = headerLine.substring(index + 1);

        if (headerOptionName.endsWith(" ")) {
            throwError400(headerOptionValue);
        }

        headerOptions.put(headerOptionName, headerOptionValue.trim());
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

    public String methodName() {
        return this.methodName;
    }

    public String getUrl() {
        return this.url;
    }

    public String getQueryString() {
        return this.queryString;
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
