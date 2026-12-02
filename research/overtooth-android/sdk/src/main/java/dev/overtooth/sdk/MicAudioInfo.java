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

    /**
     * Where this block came from.
     *
     * @return the source of the block
     */
    @NonNull
    public MicSource source() {
        return source;
    }

    /**
     * What this block is: original sound, or sound the SDK filled in.
     *
     * @return the kind of the block
     */
    @NonNull
    public AudioKind kind() {
        return kind;
    }

    /**
     * Sample rate of the block.
     *
     * @return the rate in Hz (16000 or 48000)
     */
    public int sampleRate() {
        return sampleRate;
    }

    /**
     * Estimated age of the sound at hand-over, ms: now minus when the earbud captured it. NaN for about the first
     * second of a stream (until the two clocks are lined up) and for sound from the phone microphone.
     *
     * @return the age in ms, or NaN
     */
    public double ageMs() {
        return ageMs;
    }
}
