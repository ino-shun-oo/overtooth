package dev.overtooth.sdk;

/** What a block of microphone sound is. Sound from the phone microphone is always {@link #ORIGINAL}. */
public enum AudioKind {
    /** What the earbud sent. */
    ORIGINAL,
    /** The frame did not arrive in time: invented from what came before. */
    CONCEALED,
    /** Rebuilt from redundancy in the following packet (only if the earbud sends any). */
    RECOVERED,
    /** Nothing for more than 60 ms: silence. */
    SILENCE,
    /** An extra invented frame, added to hold the stream back by one frame. */
    INSERTED
}
