package dev.overtooth.sdk;

import androidx.annotation.NonNull;

import dev.overtooth.core.PcmStream;

/**
 * Microphone sound as something to read from, for code that pulls audio (an encoder loop, a file writer) instead of
 * taking callbacks. Open one with {@link OvertoothMic#openStream(int)}; read from one thread; close it when done.
 *
 * <p>It holds a bounded amount. If the reader falls behind, the oldest sound is dropped and counted: for live voice,
 * late sound is worth less than no sound.
 */
public final class MicStream implements AutoCloseable {
    final PcmStream stream;
    private final OvertoothMic owner;

    MicStream(OvertoothMic owner, PcmStream stream) {
        this.owner = owner;
        this.stream = stream;
    }

    /**
     * Reads up to {@code length} samples (mono, 16 bit), waiting until at least one is there.
     *
     * @param out       where the samples go
     * @param offset    first index of {@code out} to fill
     * @param length    most samples to read
     * @param timeoutMs longest wait in ms; 0 or less returns at once
     * @return samples read; 0 if none arrived in time or {@code length} is 0; -1 once the stream is closed and empty
     * @throws InterruptedException      if the waiting thread is interrupted
     * @throws NullPointerException      if {@code out} is null
     * @throws IndexOutOfBoundsException if {@code offset} and {@code length} do not lie inside {@code out}
     */
    public int read(@NonNull short[] out, int offset, int length, long timeoutMs) throws InterruptedException {
        return stream.read(out, offset, length, timeoutMs);
    }

    /**
     * Samples waiting to be read.
     *
     * @return the number of samples available without waiting
     */
    public int available() {
        return stream.available();
    }

    /**
     * Samples thrown away because the reader was too slow.
     *
     * @return the number of samples dropped since the stream was opened
     */
    public long droppedSamples() {
        return stream.droppedSamples();
    }

    /**
     * Sample rate of the sound.
     *
     * @return the rate in Hz; 0 before the first block
     */
    public int sampleRate() {
        return stream.sampleRate();
    }

    /** Stops feeding this stream; a blocked {@link #read} returns what is left, then -1. */
    @Override
    public void close() {
        owner.closeStream(this);
    }
}
