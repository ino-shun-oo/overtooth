package dev.overtooth.core;

/**
 * Microphone PCM as something to read from, for code that pulls audio (an encoder loop, a file writer) instead of
 * taking callbacks. Register it as a sink; read from any one thread.
 *
 * <p>It holds a bounded amount. If the reader falls behind, the oldest sound is dropped (and counted): for live voice,
 * late sound is worth less than no sound.
 */
public final class PcmStream implements PcmSink {
    private final short[] ring;
    private int head, size;
    private long dropped, written;
    private boolean closed;
    private volatile int sampleRate;
    private volatile MicFrame.Source source = MicFrame.Source.EARBUD;

    /** @param capacitySamples how much it holds; 200 ms worth is a sensible minimum (3200 at 16 kHz) */
    public PcmStream(int capacitySamples) {
        ring = new short[Math.max(160, capacitySamples)];
    }

    @Override
    public synchronized void onPcm(short[] pcm, int count, MicFrame frame) {
        sampleRate = frame.sampleRate;
        source = frame.source;
        if (count > ring.length) count = ring.length;
        int overflow = size + count - ring.length;
        if (overflow > 0) {                                  // drop the oldest
            head = (head + overflow) % ring.length;
            size -= overflow;
            dropped += overflow;
        }
        int tail = (head + size) % ring.length;
        int first = Math.min(count, ring.length - tail);
        System.arraycopy(pcm, 0, ring, tail, first);
        System.arraycopy(pcm, first, ring, 0, count - first);
        size += count;
        written += count;
        notifyAll();
    }

    /**
     * Reads up to {@code length} samples, waiting until at least one is there.
     *
     * @param timeoutMs longest wait; 0 or less returns at once
     * @return samples read; 0 if none arrived in time or {@code length} is 0; -1 if the stream was closed and is empty
     * @throws NullPointerException      if {@code out} is null
     * @throws IndexOutOfBoundsException if {@code offset} and {@code length} do not lie inside {@code out}
     */
    public synchronized int read(short[] out, int offset, int length, long timeoutMs) throws InterruptedException {
        if (out == null) throw new NullPointerException("out");
        if (offset < 0 || length < 0 || length > out.length - offset) {
            throw new IndexOutOfBoundsException("offset " + offset + ", length " + length + ", array " + out.length);
        }
        if (length == 0) return 0;
        long now = System.currentTimeMillis();
        long end = timeoutMs <= 0 ? now : (timeoutMs > Long.MAX_VALUE - now ? Long.MAX_VALUE : now + timeoutMs);
        while (size == 0) {
            if (closed) return -1;
            long left = end - System.currentTimeMillis();
            if (left <= 0) return 0;
            wait(left);
        }
        int n = Math.min(length, size);
        int first = Math.min(n, ring.length - head);
        System.arraycopy(ring, head, out, offset, first);
        System.arraycopy(ring, 0, out, offset + first, n - first);
        head = (head + n) % ring.length;
        size -= n;
        return n;
    }

    /** Samples waiting to be read. */
    public synchronized int available() {
        return size;
    }

    /** Samples thrown away because the reader was too slow. */
    public synchronized long droppedSamples() {
        return dropped;
    }

    public synchronized long writtenSamples() {
        return written;
    }

    /** Sample rate of what is being delivered, Hz; 0 before the first block. */
    public int sampleRate() {
        return sampleRate;
    }

    public MicFrame.Source source() {
        return source;
    }

    /** Ends reads: a blocked {@link #read} returns what is left, then -1. */
    public synchronized void close() {
        closed = true;
        notifyAll();
    }
}
