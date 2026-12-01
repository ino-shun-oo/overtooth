package dev.overtooth.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One microphone configuration an earbud offers in its HELLO, and the rule a host uses to pick one.
 * The original JSON entry is kept and sent back unchanged in START, as the protocol asks.
 */
public final class CodecConfig {
    /** How the host chooses among the offered configurations. */
    public enum Preference {
        /** 10 ms frames, normal Opus mode. The configuration every earbud must offer; steadier on a busy link. */
        BALANCED,
        /** 5 ms low-delay frames if the earbud offers them (about 10 ms less delay, more sensitive to the link). */
        LOW_LATENCY,
        /** 20 ms frames: fewest packets, for a crowded radio. About 10 ms more delay. */
        ROBUST
    }

    public final String codec, application;
    public final int sampleRate, frameMs, bitrate;
    public final boolean fec;
    public final Map<String, Object> raw;

    public CodecConfig(Map<String, Object> raw) {
        this.raw = raw;
        codec = Json.stringOf(raw, "codec", "");
        application = Json.stringOf(raw, "app", "voip");
        sampleRate = Json.intOf(raw, "rate", 0);
        frameMs = Json.intOf(raw, "frame_ms", 0);
        bitrate = Json.intOf(raw, "bitrate", 0);
        fec = Json.intOf(raw, "fec", 0) != 0;
    }

    /** True if this implementation can decode it: Opus, mono, 8–48 kHz, a frame length Opus allows. */
    public boolean supported() {
        boolean rate = sampleRate == 8000 || sampleRate == 12000 || sampleRate == 16000 || sampleRate == 24000 || sampleRate == 48000;
        boolean frame = frameMs == 5 || frameMs == 10 || frameMs == 20 || frameMs == 40 || frameMs == 60;
        return "opus".equals(codec) && rate && frame;
    }

    public boolean lowDelay() {
        return "lowdelay".equals(application);
    }

    /** Milliseconds the encoder looks ahead: part of the end-to-end delay. */
    public double lookaheadMs() {
        return lowDelay() ? 2.5 : 6.5;
    }

    public int samplesPerFrame() {
        return sampleRate * frameMs / 1000;
    }

    /** The configurations in an earbud's HELLO, in the order offered. Entries that are not objects are skipped. */
    @SuppressWarnings("unchecked")
    public static List<CodecConfig> offered(Map<String, Object> hello) {
        List<CodecConfig> out = new ArrayList<>();
        Object list = hello.get("codecs");
        if (list instanceof List) {
            for (Object entry : (List<Object>) list) {
                if (entry instanceof Map) out.add(new CodecConfig((Map<String, Object>) entry));
            }
        }
        return out;
    }

    /**
     * Picks a configuration. Redundancy (FEC) entries are never chosen: on RFCOMM, which retransmits, frames arrive
     * late rather than not at all and the redundant copy is not there in time (measured 2026-11-30).
     *
     * @return the choice, or null if the earbud offers nothing this implementation can decode
     */
    public static CodecConfig choose(List<CodecConfig> offered, Preference preference) {
        CodecConfig best = null;
        int bestScore = Integer.MIN_VALUE;
        for (CodecConfig c : offered) {
            if (!c.supported() || c.fec) continue;
            int score = score(c, preference);
            if (score > bestScore) {
                best = c;
                bestScore = score;
            }
        }
        return best;
    }

    private static int score(CodecConfig c, Preference preference) {
        int score = c.sampleRate == 16000 ? 10 : 0;
        switch (preference) {
            case LOW_LATENCY:
                if (c.frameMs == 5 && c.lowDelay()) score += 100;
                else if (c.frameMs == 10 && c.lowDelay()) score += 80;
                else if (c.frameMs == 10) score += 60;
                else if (c.frameMs == 20) score += 20;
                break;
            case ROBUST:
                if (c.frameMs == 20 && !c.lowDelay()) score += 100;
                else if (c.frameMs == 10 && !c.lowDelay()) score += 60;
                else if (c.frameMs == 40) score += 40;
                break;
            default:
                if (c.frameMs == 10 && !c.lowDelay()) score += 100;
                else if (c.frameMs == 20 && !c.lowDelay()) score += 60;
                else if (c.frameMs == 10) score += 40;
                else if (c.frameMs == 40) score += 20;
        }
        return score;
    }

    @Override
    public String toString() {
        return codec + " " + sampleRate + " Hz, " + frameMs + " ms, " + bitrate / 1000 + " kbit/s" + (lowDelay() ? ", low delay" : "") + (fec ? ", FEC" : "");
    }
}
