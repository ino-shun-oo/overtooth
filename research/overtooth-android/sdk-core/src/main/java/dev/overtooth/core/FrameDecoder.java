package dev.overtooth.core;

/** Turns codec frames into PCM. One instance per stream; not shared between threads. */
public interface FrameDecoder extends PlayoutEngine.RedundancyProbe {

    enum Mode {
        /** Decode this packet. */
        NORMAL,
        /** No packet: invent the frame from the decoder's state (packet is null). */
        CONCEAL,
        /** Decode the redundant copy of the previous frame carried inside this packet. */
        RECOVER
    }

    /**
     * Decodes one frame.
     *
     * @param packet       the codec frame, or null for {@link Mode#CONCEAL}
     * @param out          receives {@code frameSamples} samples, mono, 16 bit
     * @param frameSamples samples in one frame at the decoder's output rate
     * @return samples written, or a negative number if the decoder failed
     */
    int decode(byte[] packet, short[] out, int frameSamples, Mode mode);

    void close();

    /** Opens decoders. The platform part of the SDK supplies libopus; tests supply a stand-in. */
    interface Factory {
        /**
         * @param outputRate rate of the PCM wanted, Hz
         * @return a decoder, or null if one could not be opened
         */
        FrameDecoder open(CodecConfig config, int outputRate);
    }
}
