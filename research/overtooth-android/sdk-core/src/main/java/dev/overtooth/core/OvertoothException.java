package dev.overtooth.core;

/** A failure with a reason an app can act on. */
public class OvertoothException extends Exception {
    private static final long serialVersionUID = 1L;

    /** The reason, for code to act on (the message is for logs). */
    public final OvertoothError error;

    /**
     * Creates the exception.
     *
     * @param error   the reason
     * @param message a description for logs
     */
    public OvertoothException(OvertoothError error, String message) {
        super(message);
        this.error = error;
    }

    /**
     * Creates the exception with the failure underneath.
     *
     * @param error   the reason
     * @param message a description for logs
     * @param cause   the exception that caused it
     */
    public OvertoothException(OvertoothError error, String message, Throwable cause) {
        super(message, cause);
        this.error = error;
    }

    @Override
    public String toString() {
        return error + ": " + getMessage();
    }
}
