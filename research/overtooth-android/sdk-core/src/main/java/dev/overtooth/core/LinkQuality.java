package dev.overtooth.core;

/**
 * A snapshot of how the microphone link is doing. All figures are measured by the SDK on this device; none is an
 * estimate of what the far end of a call hears. "Recent" means roughly the last five seconds.
 */
public final class LinkQuality {
    /** A one-word summary for a user interface. */
    public enum Level { UNKNOWN, GOOD, FAIR, POOR }

    public DuplexSession.State state = DuplexSession.State.IDLE;
    /** The configuration in use, or null when not streaming. */
    public CodecConfig codec;
    public Level level = Level.UNKNOWN;
    /** 0–100. 100: every recent slot original and the delay short. See {@link #score(double, double, double)}. */
    public int score;

    /**
     * Median age of the microphone sound when the SDK hands it to the app, ms: from capture in the earbud to the
     * PCM callback. It does not include what the app does next (an audio output adds its own delay). NaN until the
     * clocks have been lined up.
     */
    public double micDelayMs = Double.NaN;
    /** 95th percentile of the same, recent. */
    public double micDelayP95Ms = Double.NaN;
    /** Hold of the jitter buffer above the quickest packets, ms. */
    public double holdMs = Double.NaN;
    /** Round trip of the last PING, ms, and the smallest seen on this stream. */
    public double roundTripMs = Double.NaN, roundTripMinMs = Double.NaN;
    /** Speed correction applied to follow the earbud's clock, parts per million. */
    public double clockPpm;
    /** Bits per second arriving, recent, in kbit/s (audio packets with their headers). */
    public double bitrateKbps;

    /** Recent share of slots, 0..1: the original sound, concealed (or inserted), rebuilt, silent. */
    public double recentOriginal = 1, recentConcealed, recentRecovered, recentSilence;
    /** Totals for the current stream. */
    public PlayoutStats totals = new PlayoutStats();
    /** Times the link was lost and opened again since {@code start()}. */
    public int reconnects;
    /** Seconds the current stream has been running. */
    public double streamSeconds;

    /**
     * The score: starts at 100, loses up to 60 for sound that is not original (1 % concealed costs 6, 1 % silent
     * costs 30) and up to 40 for delay above 60 ms (1 point per 2 ms). Simple on purpose, so that a displayed
     * number can be explained.
     */
    public static int score(double concealedShare, double silenceShare, double delayMs) {
        double loss = Math.min(60, concealedShare * 600 + silenceShare * 3000);
        double late = Double.isNaN(delayMs) ? 0 : Math.min(40, Math.max(0, (delayMs - 60) / 2));
        return (int) Math.round(Math.max(0, 100 - loss - late));
    }

    public static Level level(int score) {
        return score >= 80 ? Level.GOOD : score >= 55 ? Level.FAIR : Level.POOR;
    }
}
