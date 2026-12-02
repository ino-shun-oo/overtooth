package dev.overtooth.sdk;

import androidx.annotation.NonNull;

/** Describes one block of microphone sound. The same object is reused for every block: copy what you keep. */
public final class MicAudioInfo {
    MicSource source = MicSource.EARBUD;
    AudioKind kind = AudioKind.ORIGINAL;
    int sampleRate;
    double ageMs = Double.NaN;

    MicAudioInfo() {
    }

    @NonNull
    public MicSource source() {
        return source;
    }

    @NonNull
    public AudioKind kind() {
        return kind;
    }

    /** Sample rate of the block, Hz. */
    public int sampleRate() {
        return sampleRate;
    }

    /**
     * Estimated age of the sound at hand-over, ms: now minus when the earbud captured it. NaN for about the first
     * second of a stream (until the two clocks are lined up) and for sound from the phone microphone.
     */
    public double ageMs() {
        return ageMs;
    }
}
