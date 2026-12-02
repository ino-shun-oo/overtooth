package dev.overtooth.core;

import java.util.Arrays;
import java.util.HashMap;

/**
 * Decides, once per frame period, which sound comes next and when: the jitter buffer, the clock follower and the
 * concealment policy of an Overtooth Duplex receiver. No audio and no threads here: time is passed in, so the same
 * code runs on a phone and in a unit test in virtual time.
 *
 * <p>This is the rule measured on a phone in results/2026-11-30-phase4.md (chapter 10) and simulated in
 * otd_playout.py ("resample"), with the 2026-12-01 change that the look-back window and the thresholds are measured
 * in milliseconds instead of frames.
 *
 * <p>Timing model. Frame number q (the unwrapped sequence number) is taken at {@code P + q * frame}. For every packet,
 * {@code x = arrival - q * frame} says how the link, and the difference between the two clocks, placed it. The engine
 * keeps P just above the slowest packets it wants to cover: {@code P = percentile(recent x) + safety}, but never more
 * than {@code cap} above the quickest ones. P is moved in two ways:
 * <ul>
 *   <li>continuously, by making each tick last {@code frame / ratio} with ratio within 0.5 % of 1 (the caller
 *       resamples each frame to fill its tick), which also absorbs the clock difference;</li>
 *   <li>by a whole frame (insert one, or drop one) only when the error is large.</li>
 * </ul>
 *
 * <p>Thread use: {@link #offer} may be called from a receive thread while {@link #next} is called from a playout
 * thread; both are synchronized.
 */
public final class PlayoutEngine {

    /** What a slot's sound is. */
    public enum Kind {
        /** The frame the earbud sent for this slot. */
        ORIGINAL,
        /** Rebuilt from the redundant copy inside the following packet (decode that packet in FEC mode). */
        RECOVERED,
        /** The frame was not there in time: sound invented from what came before (decoder concealment). */
        CONCEALED,
        /** Nothing for longer than the concealment limit: silence. */
        SILENCE,
        /** An extra frame, invented, played to hold the stream back by one frame period. */
        INSERTED
    }

    /** Tunable numbers. The defaults are the ones measured; change them only with measurements. */
    public static final class Settings {
        /** Frame length of the stream in ms. */
        public int frameMs = 10;
        /** Hold applied to the very first packet, before anything is known about the link. */
        public double initialHoldMs = 40;
        /** Share of recent packets the hold should cover (0.99: one frame in a hundred is concealed). */
        public double percentile = 0.99;
        /** Margin added above that percentile. */
        public double safetyMs = 3;
        /** The hold never follows the link further than this above the quickest packets; beyond it, sound is concealed. */
        public double capMs = 60;
        /** After this long without real data, concealment gives way to silence. */
        public double concealLimitMs = 60;
        /** How far back the hold looks, in ms of stream. */
        public double windowMs = 10000;
        /** Follow the sender's clock by stretching ticks. False: whole frames only (for comparison). */
        public boolean followClock = true;

        /**
         * Checks every field. NaN and infinities are refused (a NaN hold would stop the playout clock: QA-003).
         *
         * @throws IllegalArgumentException naming the first field out of range
         */
        public void validate() {
            if (frameMs < 1 || frameMs > 120) throw new IllegalArgumentException("frameMs must be 1 to 120, not " + frameMs);
            Limits.range("initialHoldMs", initialHoldMs, 0, 2_000);
            if (!(percentile > 0 && percentile <= 1)) throw new IllegalArgumentException("percentile must be above 0 and at most 1, not " + percentile);
            Limits.range("safetyMs", safetyMs, 0, 1_000);
            Limits.range("capMs", capMs, 1, 5_000);
            Limits.range("concealLimitMs", concealLimitMs, 0, 10_000);
            Limits.range("windowMs", windowMs, 100, 600_000);
        }

        public Settings copy() {
            Settings s = new Settings();
            s.frameMs = frameMs;
            s.initialHoldMs = initialHoldMs;
            s.percentile = percentile;
            s.safetyMs = safetyMs;
            s.capMs = capMs;
            s.concealLimitMs = concealLimitMs;
            s.windowMs = windowMs;
            s.followClock = followClock;
            return s;
        }
    }

    /** Tells whether a packet carries a redundant copy of the frame before it. */
    public interface RedundancyProbe {
        boolean hasRedundancy(byte[] packet);
    }

    /** The result of {@link #next}: what to decode for this slot. Reused between calls; copy what you keep. */
    public static final class Slot {
        public Kind kind;
        /** ORIGINAL: this slot's packet. RECOVERED: the next packet. Otherwise null. */
        public byte[] packet;
        /** Unwrapped sequence number of the frame this slot stands for. */
        public long sequence;
        /** How long this slot lasts, in ns: the tick period, frame / ratio. */
        public double durationNs;
        /** Samples of input to consume per sample of output when stretching the frame to its tick. */
        public double ratio;
    }

    private static final long CONTROL_PERIOD_NS = 500_000_000L, FIRST_CONTROL_NS = 1_500_000_000L, SETTLE_NS = 6_000_000_000L;
    private static final double INSERT_BELOW_MS = -7.5, DROP_ABOVE_MS = 35, DROP_ABOVE_SETTLING_MS = 15;
    private static final double MAX_TRIM = 0.002, MAX_PROPORTIONAL = 0.003;

    private final Settings s;
    private final RedundancyProbe probe;
    private final HashMap<Long, byte[]> frames = new HashMap<>();
    private final double[] recentX;
    private final Slot slot = new Slot();
    private int recentCount;
    private long lastExt = -1, playExt, firstExt = -1;
    private double dueNs, trim, ratio = 1.0;
    private long beganNs, nextControlNs;
    private int pendingInsert, missingRun;

    // counters (totals since the engine was created)
    private long original, recovered, concealed, silence, inserted, dropped, lateArrivals, received;
    private final long[] runHistogram = new long[5];
    private volatile double holdMs = Double.NaN, targetMs = Double.NaN, lastErrorMs = Double.NaN;

    public PlayoutEngine(Settings settings, RedundancyProbe probe) {
        settings.validate();
        this.s = settings.copy();
        this.probe = probe;
        int window = (int) Math.min(8192, Math.max(256, s.windowMs / s.frameMs));
        recentX = new double[window];
    }

    /** Unwraps a 16-bit sequence number against the highest one seen. */
    private long unwrap(int seq16) {
        if (lastExt < 0) return seq16;
        int delta = ((seq16 - (int) (lastExt & 0xFFFF) + 32768) & 0xFFFF) - 32768;
        return lastExt + delta;
    }

    /**
     * Hands a received AUDIO packet to the engine.
     *
     * @param seq16     the packet's 16-bit sequence number
     * @param frame     the codec frame (kept by reference until played)
     * @param arrivalNs when it arrived, on the same clock later passed to {@link #next}
     * @return the unwrapped sequence number
     */
    public synchronized long offer(int seq16, byte[] frame, long arrivalNs) {
        long ext = unwrap(seq16);
        received++;
        if (firstExt < 0) {
            firstExt = ext;
            playExt = ext;
            dueNs = arrivalNs + s.initialHoldMs * 1e6;
            beganNs = arrivalNs;
            nextControlNs = arrivalNs + FIRST_CONTROL_NS;
        }
        if (ext > lastExt) lastExt = ext;
        recentX[recentCount++ % recentX.length] = arrivalNs / 1e6 - (double) ext * s.frameMs;
        if (ext < playExt) {
            lateArrivals++;                                  // its turn has passed: it was concealed or rebuilt already
        } else {
            frames.put(ext, frame);
        }
        return ext;
    }

    /** True once the first packet has arrived and {@link #dueNs()} means something. */
    public synchronized boolean started() {
        return firstExt >= 0;
    }

    /** When the next slot is due, on the caller's clock. */
    public synchronized long dueNs() {
        return (long) dueNs;
    }

    /** Unwrapped sequence number of the first frame of this stream. */
    public synchronized long firstSequence() {
        return firstExt;
    }

    private void runEnded() {
        if (missingRun == 0) return;
        double ms = missingRun * (double) s.frameMs;
        runHistogram[ms <= 10 ? 0 : ms <= 20 ? 1 : ms <= 40 ? 2 : ms <= 60 ? 3 : 4]++;
        missingRun = 0;
    }

    private void control(long nowNs) {
        int have = Math.min(recentCount, recentX.length);
        double[] sorted = Arrays.copyOf(recentX, have);
        Arrays.sort(sorted);
        double fast = sorted[(int) (have * 0.05)];
        double slow = sorted[Math.min(have - 1, (int) (have * s.percentile))];
        slow = Math.min(slow, fast + s.capMs);               // a long stall is concealed, not followed
        double playoutP = dueNs / 1e6 - (double) playExt * s.frameMs;
        double error = playoutP - (slow + s.safetyMs);       // positive: holding more than needed
        holdMs = playoutP - fast;
        targetMs = slow + s.safetyMs - fast;
        lastErrorMs = error;
        boolean settling = nowNs - beganNs < SETTLE_NS;
        if (s.followClock) {
            if (error < INSERT_BELOW_MS) {
                pendingInsert += (int) Math.min(Math.max(1, 40 / s.frameMs), Math.ceil(-error / s.frameMs));
            } else if (error > DROP_ABOVE_MS || (settling && error > DROP_ABOVE_SETTLING_MS)) {
                dropOne();
            } else {
                // the slow part settles on the clock difference; the proportional part removes the error
                trim += 0.02 * Math.max(-1.0, Math.min(1.0, error)) * 1e-4;
                trim = Math.max(-MAX_TRIM, Math.min(MAX_TRIM, trim));
                ratio = 1.0 + trim + Math.max(-MAX_PROPORTIONAL, Math.min(MAX_PROPORTIONAL, error * 0.0003));
            }
        } else if (error < -5) {
            pendingInsert += (int) Math.min(Math.max(1, 40 / s.frameMs), Math.round(-error / s.frameMs));
        } else if (error > 15) {
            dropOne();
        }
    }

    private void dropOne() {
        frames.remove(playExt);
        playExt++;
        dropped++;
    }

    /**
     * Decides the next slot. Call when the clock reaches {@link #dueNs()}; afterwards {@code dueNs()} is the following slot.
     *
     * @param nowNs the current time
     * @return what to decode. The same object is returned every time.
     */
    public synchronized Slot next(long nowNs) {
        if (firstExt < 0) throw new IllegalStateException("no packet has been offered yet");
        if (nowNs >= nextControlNs && recentCount >= 100) {
            nextControlNs = nowNs + CONTROL_PERIOD_NS;
            control(nowNs);
        }
        slot.packet = null;
        slot.sequence = playExt;
        if (pendingInsert > 0) {                             // hold one frame more: an invented frame, nothing consumed
            pendingInsert--;
            inserted++;
            slot.kind = Kind.INSERTED;
        } else {
            byte[] frame = frames.remove(playExt);
            if (frame != null) {
                slot.kind = Kind.ORIGINAL;
                slot.packet = frame;
                original++;
                runEnded();
            } else {
                byte[] following = frames.get(playExt + 1);
                if (following != null && probe != null && probe.hasRedundancy(following)) {
                    slot.kind = Kind.RECOVERED;
                    slot.packet = following;
                    recovered++;
                    runEnded();
                } else if (missingRun * (double) s.frameMs < s.concealLimitMs) {
                    slot.kind = Kind.CONCEALED;
                    concealed++;
                    missingRun++;
                } else {
                    slot.kind = Kind.SILENCE;
                    silence++;
                    missingRun++;
                }
            }
            playExt++;
            if (frames.size() > 4096) frames.keySet().removeIf(q -> q < playExt);   // cannot happen in normal use
        }
        slot.ratio = ratio;
        slot.durationNs = s.frameMs * 1e6 / ratio;
        dueNs += slot.durationNs;
        return slot;
    }

    /** A copy of the counters and the current state of the control loop. */
    public synchronized PlayoutStats stats() {
        PlayoutStats out = new PlayoutStats();
        out.original = original;
        out.recovered = recovered;
        out.concealed = concealed;
        out.silence = silence;
        out.inserted = inserted;
        out.dropped = dropped;
        out.lateArrivals = lateArrivals;
        out.received = received;
        out.concealmentRuns = runHistogram.clone();
        out.holdMs = holdMs;
        out.targetHoldMs = targetMs;
        out.errorMs = lastErrorMs;
        out.speedPpm = (ratio - 1) * 1e6;
        out.waiting = frames.size();
        return out;
    }

    public Settings settings() {
        return s.copy();
    }
}
