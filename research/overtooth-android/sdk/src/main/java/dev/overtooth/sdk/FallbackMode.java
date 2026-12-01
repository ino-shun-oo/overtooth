package dev.overtooth.sdk;

/** What a microphone does when the earbud cannot be used. */
public enum FallbackMode {
    /** Use the phone microphone and keep the app working (default). */
    PHONE_MICROPHONE,
    /** Fail instead: the app wants the earbud or nothing. */
    NONE
}
