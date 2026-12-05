class BlackjackServerException extends Exception {
    final private int error;
    public BlackjackServerException(String message, int errorCode) {
        super(message);
        this.error = errorCode;
    }

    public int getErrorCode() {
        return this.error;
    }
}