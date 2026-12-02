package dev.overtooth.sdk.internal;

import dev.overtooth.core.CodecConfig;
import dev.overtooth.core.FrameDecoder;

/**
 * The SDK's decoder: libopus, with concealment and redundancy recovery. The engine's path returns error codes rather
 * than throwing (a damaged packet from the radio must not stop a session); the native layer checks every length.
 * All methods are synchronized so that close() can never free the decoder while another thread is inside it.
 */
public final class OpusFrameDecoder implements FrameDecoder {
    public static final Factory FACTORY = (CodecConfig config, int outputRate) -> {
        if (!NativeOpus.AVAILABLE || !"opus".equals(config.codec)) return null;
        long handle = NativeOpus.decoderOpen(outputRate);
        return handle == 0 ? null : new OpusFrameDecoder(handle);
    };

    private long handle;

    private OpusFrameDecoder(long handle) {
        this.handle = handle;
    }

    @Override
    public synchronized int decode(byte[] packet, short[] out, int frameSamples, Mode mode) {
        if (handle == 0) return -1;
        int m = mode == Mode.CONCEAL ? 1 : mode == Mode.RECOVER ? 2 : 0;
        return NativeOpus.decode(handle, packet, packet == null ? 0 : packet.length, out, frameSamples, m);
    }

    @Override
    public synchronized boolean hasRedundancy(byte[] packet) {
        if (handle == 0 || packet == null) return false;
        return NativeOpus.hasRedundancy(packet, packet.length) == 1;
    }

    @Override
    public synchronized void close() {
        if (handle != 0) NativeOpus.decoderClose(handle);
        handle = 0;
    }
}
