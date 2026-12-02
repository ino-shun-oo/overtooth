package dev.overtooth.core;

/**
 * What the Opus codec of the SDK accepts, checked in Java before anything reaches native code (QA-001, 2026-12-03).
 * The native layer checks the same limits again and never touches memory outside the arrays it is given; these
 * checks are what turns a wrong argument into a Java exception with a clear message instead of an error code.
 *
 * Part of the engine (not of the public API's compatibility promise); used by OpusCodec and the SDK's decoder.
 */
public final class OpusLimits {
    /** The largest frame: 120 ms. At 48 kHz that is 5760 samples, the size of the native buffers. */
    public static final int MAX_FRAME_MS_TIMES_10 = 1200;
    /** The largest packet the SDK passes to libopus, bytes (one 120 ms packet at 266 kbit/s; voice needs about 30). */
    public static final int MAX_PACKET_BYTES = 4000;
    public static final int MIN_BITRATE = 500, MAX_BITRATE = 512_000;

    private OpusLimits() {
    }

    /** @throws IllegalArgumentException unless the rate is one Opus works at */
    public static void checkRate(int sampleRate) {
        switch (sampleRate) {
            case 8000: case 12000: case 16000: case 24000: case 48000:
                return;
            default:
                throw new IllegalArgumentException("sampleRate must be 8000, 12000, 16000, 24000 or 48000, not " + sampleRate);
        }
    }

    /** @throws IllegalArgumentException unless libopus accepts the bitrate */
    public static void checkBitrate(int bitrate) {
        if (bitrate < MIN_BITRATE || bitrate > MAX_BITRATE) {
            throw new IllegalArgumentException("bitrate must be " + MIN_BITRATE + " to " + MAX_BITRATE + " bit/s, not " + bitrate);
        }
    }

    /**
     * For encoding: {@code samples} must be one Opus frame (2.5, 5, 10, 20, 40 or 60 ms at the rate) and fit in
     * {@code pcm}.
     *
     * @throws NullPointerException     if pcm is null
     * @throws IllegalArgumentException otherwise
     */
    public static void checkEncode(int sampleRate, short[] pcm, int samples) {
        if (pcm == null) throw new NullPointerException("pcm must not be null");
        int quarter = sampleRate / 400;                                  // 2.5 ms
        boolean frame = samples == quarter || samples == 2 * quarter || samples == 4 * quarter || samples == 8 * quarter
                || samples == 16 * quarter || samples == 24 * quarter;
        if (!frame) {
            throw new IllegalArgumentException("samples must be 2.5, 5, 10, 20, 40 or 60 ms at " + sampleRate + " Hz, not " + samples);
        }
        if (samples > pcm.length) throw new IllegalArgumentException("samples (" + samples + ") is more than pcm holds (" + pcm.length + ")");
    }

    /**
     * For decoding: {@code frameSamples} is the room in {@code out}; it must be a multiple of 2.5 ms, at most 120 ms,
     * and fit in {@code out}. A packet (null: conceal a lost one) must be at most {@link #MAX_PACKET_BYTES} long.
     *
     * @throws NullPointerException     if out is null
     * @throws IllegalArgumentException otherwise
     */
    public static void checkDecode(int sampleRate, byte[] packet, short[] out, int frameSamples) {
        if (out == null) throw new NullPointerException("out must not be null");
        int quarter = sampleRate / 400;
        if (frameSamples <= 0 || frameSamples % quarter != 0 || frameSamples > quarter * 48) {
            throw new IllegalArgumentException("frameSamples must be a multiple of 2.5 ms up to 120 ms at " + sampleRate + " Hz, not " + frameSamples);
        }
        if (frameSamples > out.length) throw new IllegalArgumentException("frameSamples (" + frameSamples + ") is more than out holds (" + out.length + ")");
        if (packet != null && packet.length > MAX_PACKET_BYTES) {
            throw new IllegalArgumentException("packet is " + packet.length + " bytes; at most " + MAX_PACKET_BYTES + " are accepted");
        }
    }
}
