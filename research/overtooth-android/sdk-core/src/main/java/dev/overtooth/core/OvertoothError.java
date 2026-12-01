package dev.overtooth.core;

/** Why something did not work. Stable names: apps may switch on them. */
public enum OvertoothError {
    /** Bluetooth is switched off or the phone has none. Recoverable: the user can switch it on. */
    BLUETOOTH_UNAVAILABLE(true),
    /** The app has not been granted the Bluetooth (or microphone) permission it needs. */
    PERMISSION_MISSING(true),
    /** The device is not paired with this phone. */
    DEVICE_NOT_PAIRED(true),
    /** The device does not offer the Overtooth Duplex service: an ordinary headset. Use the fallback. */
    SERVICE_NOT_FOUND(false),
    /** The service is listed but the connection could not be opened (out of range, busy, switched off). */
    CONNECT_FAILED(true),
    /** The other side did not follow the protocol (no HELLO, wrong version, unreadable packet). */
    PROTOCOL_ERROR(false),
    /** The earbud offers no configuration this SDK can decode. */
    NO_COMMON_CODEC(false),
    /** The link dropped and did not come back within the reconnection time. */
    LINK_LOST(true),
    /** The audio decoder could not be opened or failed repeatedly. */
    DECODER_FAILED(false),
    /** The fallback microphone could not be opened. */
    FALLBACK_FAILED(false),
    /** A bug or an unexpected platform error. */
    INTERNAL(false);

    /** True if trying again later (or after the user acts) can succeed. */
    public final boolean recoverable;

    OvertoothError(boolean recoverable) {
        this.recoverable = recoverable;
    }
}
