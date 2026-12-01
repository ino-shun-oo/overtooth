package dev.overtooth.core;

/** Counters of a {@link PlayoutEngine}: how many slots were what, and where the control loop stands. */
public final class PlayoutStats {
    /** Slots filled with the frame the earbud sent. */
    public long original;
    /** Slots rebuilt from the redundant copy in the next packet. */
    public long recovered;
    /** Slots filled by decoder concealment because the frame was not there in time. */
    public long concealed;
    /** Slots left silent: nothing arrived for longer than the concealment limit. */
    public long silence;
    /** Extra invented frames, played to hold the stream back. */
    public long inserted;
    /** Frames skipped to catch up. */
    public long dropped;
    /** Packets that arrived after their slot had been played. */
    public long lateArrivals;
    /** Audio packets received. */
    public long received;
    /** Finished runs of missing frames, by length: up to 10 ms, 20 ms, 40 ms, 60 ms, longer. */
    public long[] concealmentRuns = new long[5];
    /** Current hold above the quickest packets, ms (NaN until the first control step). */
    public double holdMs = Double.NaN;
    /** The hold the control loop is aiming for, ms. */
    public double targetHoldMs = Double.NaN;
    /** Current hold minus target, ms. */
    public double errorMs = Double.NaN;
    /** Current speed correction in parts per million (positive: playing faster than nominal). */
    public double speedPpm;
    /** Frames waiting for their turn. */
    public int waiting;

    /** Slots played so far. */
    public long slots() {
        return original + recovered + concealed + silence + inserted;
    }

    /** Share of slots that were not the original sound, 0..1. */
    public double notOriginalShare() {
        long n = slots();
        return n == 0 ? 0 : (double) (n - original) / n;
    }

    /** Share of slots that were silent, 0..1. */
    public double silenceShare() {
        long n = slots();
        return n == 0 ? 0 : (double) silence / n;
    }
}
