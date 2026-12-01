package dev.overtooth.core;

/** What a block of microphone PCM is. The same object is reused for every block: copy what you keep. */
public final class MicFrame {
    /** Where the sound comes from. */
    public enum Source {
        /** The earbud's microphone over Overtooth Duplex (music keeps playing in stereo). */
        EARBUD,
        /** The phone's own microphone (fallback for a headset without Overtooth). */
        PHONE,
        /** The headset's microphone over the conventional hands-free link (music drops to call quality or stops). */
        LEGACY_HEADSET
    }

    public Source source = Source.EARBUD;
    /** Original, concealed, silent… For the fallback sources always ORIGINAL. */
    public PlayoutEngine.Kind kind = PlayoutEngine.Kind.ORIGINAL;
    /** Sample rate of the block, Hz. */
    public int sampleRate;
    /** Unwrapped sequence number of the earbud frame this block stands for (EARBUD only). */
    public long sequence;
    /**
     * Estimated age of the sound when handed over: now minus when the earbud captured it, in ms. NaN until the two
     * clocks have been lined up (about a second into a stream), and for the fallback sources.
     */
    public double ageMs = Double.NaN;
}
