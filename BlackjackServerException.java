/**
 * Error detected while handling a request. It carries the HTTP status code
 * (400, 411, 505...) with which the server must answer the client.
 */
class BlackjackServerException extends Exception {
    final private int error;
    /**
     * @param message   description of the error (for debugging)
     * @param errorCode HTTP status code to send back to the client
     */
    public BlackjackServerException(String message, int errorCode) {
        super(message);
        this.error = errorCode;
    }

    /** @return the HTTP status code to answer with */
    public int getErrorCode() {
        return this.error;
    }
}