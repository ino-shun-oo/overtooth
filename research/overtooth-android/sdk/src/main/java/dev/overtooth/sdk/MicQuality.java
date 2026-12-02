package dev.overtooth.sdk;

import androidx.annotation.NonNull;

import dev.overtooth.core.LinkQuality;
import dev.overtooth.core.PlayoutStats;

/**
 * How the microphone link to the earbud is doing: an immutable snapshot from {@link OvertoothMic#quality()}.
 *
 * <p>Every figure is measured by the SDK inside this phone. None is an estimate of what the far end of a call hears.
 * "Recent" means about the last five seconds. When the earbud link is not in use (phone microphone, not started),
 * {@link #isMeasured()} is false and the figures are NaN or zero.
 */
public final class MicQuality {
    /** A one-word summary for a user interface. */
    public enum Level { UNKNOWN, GOOD, FAIR, POOR }

    private final LinkQuality q;
    private final boolean measured;

    MicQuality(LinkQuality q, boolean measured) {
        this.q = q;
        this.measured = measured;
    }

    /** True while the earbud link is streaming and has been for long enough to have figures. */
    public boolean isMeasured() {
        return measured;
    }

    @NonNull
    public Level level() {
        if (!measured) return Level.UNKNOWN;
        switch (q.level) {
            case GOOD: return Level.GOOD;
            case FAIR: return Level.FAIR;
            case POOR: return Level.POOR;
            default: return Level.UNKNOWN;
        }
    }

    /**
     * 0 to 100. Starts at 100, loses up to 60 for sound that is not original (1 % concealed costs 6, 1 % silent costs
     * 30) and up to 40 for delay above 60 ms (1 point per 2 ms). Deliberately simple, so a displayed number can be explained.
     */
    public int score() {
        return q.score;
    }

    /** Median time from capture in the earbud to hand-over to the app, ms. Output devices add their own delay. */
    public double delayMs() {
        return q.micDelayMs;
    }

    /** 95th percentile of the same, recent. */
    public double delayP95Ms() {
        return q.micDelayP95Ms;
    }

    /** Hold of the jitter buffer above the quickest packets, ms. */
    public double bufferMs() {
        return q.holdMs;
    }

    /** Recent share of sound that is what the earbud sent, 0..1. */
    public double originalShare() {
        return q.recentOriginal;
    }

    /** Recent share that was concealed, rebuilt or inserted, 0..1. */
    public double concealedShare() {
        return q.recentConcealed + q.recentRecovered;
    }

    /** Recent share that was silence, 0..1. */
    public double silentShare() {
        return q.recentSilence;
    }

    /** Round trip of the last probe, ms. */
    public double roundTripMs() {
        return q.roundTripMs;
    }

    /** Arriving bitrate, kbit/s (audio packets with their headers). */
    public double bitrateKbps() {
        return q.bitrateKbps;
    }

    /** Speed correction applied to follow the clock of the earbud, parts per million. */
    public double clockCorrectionPpm() {
        return q.clockPpm;
    }

    /** Times the link was lost and reopened since {@code start()}. */
    public int reconnects() {
        return q.reconnects;
    }

    /** Frame length in use, ms; 0 when not streaming. */
    public int frameMs() {
        return q.codec == null ? 0 : q.codec.frameMs;
    }

    /** True if the stream uses the low-delay mode of the codec. */
    public boolean lowDelay() {
        return q.codec != null && q.codec.lowDelay();
    }

    /** Seconds the current stream has been running. */
    public double streamSeconds() {
        return q.streamSeconds;
    }

    /** Slots of the current stream that were what the earbud sent. */
    public long totalOriginal() {
        return totals().original;
    }

    /** Slots of the current stream that were concealed or rebuilt. */
    public long totalConcealed() {
        return totals().concealed + totals().recovered;
    }

    public long totalSilent() {
        return totals().silence;
    }

    /** Whole frames added, and whole frames skipped, to correct the delay. */
    public long totalInserted() {
        return totals().inserted;
    }

    public long totalDropped() {
        return totals().dropped;
    }

    private PlayoutStats totals() {
        return q.totals;
    }
}
