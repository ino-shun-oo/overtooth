package dev.overtooth.core;

/** A failure with a reason an app can act on. */
public class OvertoothException extends Exception {
    public final OvertoothError error;

    public OvertoothException(OvertoothError error, String message) {
        super(message);
        this.error = error;
    }

    public OvertoothException(OvertoothError error, String message, Throwable cause) {
        super(message, cause);
        this.error = error;
    }

    @Override
    public String toString() {
        return error + ": " + getMessage();
    }
}
