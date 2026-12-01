package dev.overtooth.sdk;

/** Where a microphone is in its life. */
public enum MicState {
    /** Created, not started. */
    IDLE,
    /** Trying to reach the earbud; no sound yet. */
    CONNECTING,
    /** Sound is flowing, from the source reported with the state. */
    ACTIVE,
    /** The earbud link dropped and is being reopened. No sound meanwhile; the fallback takes over if this fails. */
    RECONNECTING,
    /** Stopped by the app. Final. */
    STOPPED,
    /** No source could be opened. Final; the reason comes with the state. */
    FAILED
}
