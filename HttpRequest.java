import java.io.*;

public class HttpRequest {

    InputStream input_stream;
    ByteArrayOutputStream byte_array;
    
    HttpRequest(InputStream in) {
        this.input_stream = in;
        this.byte_array = new ByteArrayOutputStream();
    }

    String readLine() throws IOException{
        boolean last_was_cr = false;

        while (true) {
            int temp = input_stream.read();

            if (temp == -1) {
                throw new EOFException("Read of the input_stream unexpectedly avorted");
            }

            byte b = (byte) temp;

            byte_array.write((int) b);

            if (last_was_cr == true) {
                if (b == (byte) '\n') {
                    return byte_array.toString("US-ASCII");
                } else {
                    last_was_cr = false;
                }
            }

            if (b == (byte) '\r') {
                last_was_cr = true;
            }
        }
    }
}
