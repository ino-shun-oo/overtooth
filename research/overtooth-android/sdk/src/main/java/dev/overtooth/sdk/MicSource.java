package dev.overtooth.sdk;

/** Where microphone sound comes from. */
public enum MicSource {
    /** The earbud, over Overtooth Duplex: music keeps playing in stereo. */
    EARBUD,
    /** The phone, used as the fallback for a headset without Overtooth. */
    PHONE,
    /** A headset over the conventional hands-free link ({@link LegacyHeadsetMic} only). */
    LEGACY_HEADSET
}
