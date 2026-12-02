package dev.overtooth.core;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** An open byte stream to an earbud's Overtooth Duplex service (RFCOMM on a phone; a pipe or a socket in tests). */
public interface Transport extends Closeable {
    InputStream input() throws IOException;

    OutputStream output() throws IOException;

    /** Opens transports. Called again for every reconnection. */
    interface Connector {
        /**
         * Opens the stream, blocking until it is open.
         *
         * @throws OvertoothException with the reason when it is known (Bluetooth off, permission, service missing…)
         * @throws IOException        for a plain connection failure
         */
        Transport connect() throws IOException, OvertoothException;

        /**
         * True if the device is known to be present at a lower level (for example its audio link is up). A connect
         * that is slow while the device is present is most likely waiting for the device to approve it, and is given
         * {@link DuplexSession.Options#approvalTimeoutMs} instead of the normal timeout. Default: not known.
         */
        default boolean peerReachable() {
            return false;
        }

        /** Makes a {@link #connect()} that is in progress on another thread give up soon. Default: nothing. */
        default void cancel() {
        }
    }
}
