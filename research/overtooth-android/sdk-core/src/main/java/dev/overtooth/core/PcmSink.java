package dev.overtooth.core;

/** Receives microphone PCM. Called on the SDK's audio thread: return quickly and never block. */
public interface PcmSink {
    /**
     * @param pcm   samples, mono, 16 bit. Valid only during the call.
     * @param count samples in this block. Blocks are one frame long give or take a sample: the SDK stretches each
     *              frame slightly to follow the earbud's clock, so do not assume a fixed size.
     * @param frame what the block is. Reused between calls.
     */
    void onPcm(short[] pcm, int count, MicFrame frame);

    /**
     * For a sink that is an audio output: how much sound it has not played yet, in ms, or a negative number if it
     * cannot tell. The SDK steers this level so the output neither runs dry nor grows.
     */
    default double queuedMs() {
        return -1;
    }
}
