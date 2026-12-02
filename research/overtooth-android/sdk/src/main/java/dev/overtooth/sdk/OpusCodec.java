package dev.overtooth.sdk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import dev.overtooth.sdk.internal.NativeOpus;

/**
 * Opus for the app's own use, with the same libopus the SDK decodes the earbud with. The microphone path does not need
 * this; it is here so that an app sending the microphone on (a call, a recording upload) does not have to bundle a
 * second copy of the codec. Mono, 16 bit. Each object is for one stream and one thread.
 */
public final class OpusCodec {
    private OpusCodec() {
    }

    /**
     * Whether the native codec is present for this phone's processor.
     *
     * @return true on arm64-v8a, armeabi-v7a and x86_64
     */
    public static boolean available() {
        return NativeOpus.AVAILABLE;
    }

    /** An Opus encoder for one mono stream. Not for use from several threads at once. Close it when done. */
    public static final class Encoder implements AutoCloseable {
        private long handle;
        private final byte[] out = new byte[1500];

        /**
         * Opens an encoder for voice.
         *
         * @param sampleRate 8000, 12000, 16000, 24000 or 48000
         * @param bitrate    bits per second, constant
         * @param lowDelay   true for Opus's low-delay mode (2.5 ms look-ahead instead of 6.5 ms)
         * @throws IllegalStateException if the encoder cannot be opened
         */
        public Encoder(int sampleRate, int bitrate, boolean lowDelay) {
            handle = NativeOpus.AVAILABLE ? NativeOpus.encoderOpen(sampleRate, bitrate, lowDelay ? 1 : 0) : 0;
            if (handle == 0) throw new IllegalStateException("Opus encoder could not be opened");
        }

        /**
         * Encodes exactly one frame.
         *
         * @param pcm     the samples, mono, 16 bit, from index 0
         * @param samples 2.5, 5, 10, 20, 40 or 60 ms worth at the encoder's rate
         * @return a new array holding the packet, or null if encoding failed or the encoder is closed
         */
        @Nullable
        public synchronized byte[] encode(@NonNull short[] pcm, int samples) {
            if (handle == 0) return null;
            int n = NativeOpus.encode(handle, pcm, samples, out);
            if (n <= 0) return null;
            byte[] packet = new byte[n];
            System.arraycopy(out, 0, packet, 0, n);
            return packet;
        }

        @Override
        public synchronized void close() {
            if (handle != 0) NativeOpus.encoderClose(handle);
            handle = 0;
        }
    }

    /** An Opus decoder for one mono stream. Not for use from several threads at once. Close it when done. */
    public static final class Decoder implements AutoCloseable {
        private long handle;

        /**
         * Opens a decoder.
         *
         * @param sampleRate output rate: 8000, 12000, 16000, 24000 or 48000
         * @throws IllegalStateException if the decoder cannot be opened
         */
        public Decoder(int sampleRate) {
            handle = NativeOpus.AVAILABLE ? NativeOpus.decoderOpen(sampleRate) : 0;
            if (handle == 0) throw new IllegalStateException("Opus decoder could not be opened");
        }

        /**
         * Decodes one packet, or conceals a missing one.
         *
         * @param packet       the packet, or null if it was lost
         * @param out          where the samples go, from index 0; at least {@code frameSamples} long
         * @param frameSamples samples in one frame at the decoder's rate
         * @return samples written, or a negative number on failure or after {@link #close()}
         */
        public synchronized int decode(@Nullable byte[] packet, @NonNull short[] out, int frameSamples) {
            if (handle == 0) return -1;
            return NativeOpus.decode(handle, packet, packet == null ? 0 : packet.length, out, frameSamples, packet == null ? 1 : 0);
        }

        @Override
        public synchronized void close() {
            if (handle != 0) NativeOpus.decoderClose(handle);
            handle = 0;
        }
    }
}
