import java.io.*;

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

    private final InputStream inputStream;
    
    HttpRequest(InputStream in) {
        this.inputStream = in;
    }

    public String readLine() throws IOException, EOFException, BlackjackServerException{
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

    public static void main(String[] args) {
        try {
            HttpRequest r = new HttpRequest(new ByteArrayInputStream(
                    "GET\r\nHost: x\r\n\r\n".getBytes()));
            System.out.println("[" + r.readLine() + "]");
            System.out.println("[" + r.readLine() + "]");
            System.out.println("[" + r.readLine() + "]");
            r.readLine();
        } catch (EOFException e) {
            System.out.println("EOFExceptio: " + e);
        } catch (IOException e) {
            System.out.println("IOExceptio: " + e);
        } catch (BlackjackServerException e) {
            System.out.println("BlackjackServerException: " + e);
        }
    }
}
