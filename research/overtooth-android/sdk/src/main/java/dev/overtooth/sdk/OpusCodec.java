package dev.overtooth.sdk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import dev.overtooth.core.OpusLimits;
import dev.overtooth.sdk.internal.NativeOpus;

/**
 * Opus for the app's own use, with the same libopus the SDK decodes the earbud with. The microphone path does not need
 * this; it is here so that an app sending the microphone on (a call, a recording upload) does not have to bundle a
 * second copy of the codec. Mono, 16 bit. Each object is for one stream; its methods are synchronized.
 *
 * <p>Every argument is checked before it reaches native code: a wrong one throws, and the native layer never reads
 * or writes outside the arrays it is given (since 0.4.1; before, a {@code samples} or {@code frameSamples} larger
 * than the array made libopus read or write past it).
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
        private final int sampleRate;
        private final byte[] out = new byte[1500];

        /**
         * Opens an encoder for voice.
         *
         * @param sampleRate 8000, 12000, 16000, 24000 or 48000
         * @param bitrate    bits per second, constant
         * @param lowDelay   true for Opus's low-delay mode (2.5 ms look-ahead instead of 6.5 ms)
         * @throws IllegalArgumentException if the rate or the bitrate (500 to 512000) is not one Opus accepts
         * @throws IllegalStateException    if the encoder cannot be opened (no native codec for this processor)
         */
        public Encoder(int sampleRate, int bitrate, boolean lowDelay) {
            OpusLimits.checkRate(sampleRate);
            OpusLimits.checkBitrate(bitrate);
            this.sampleRate = sampleRate;
            handle = NativeOpus.AVAILABLE ? NativeOpus.encoderOpen(sampleRate, bitrate, lowDelay ? 1 : 0) : 0;
            if (handle == 0) throw new IllegalStateException("Opus encoder could not be opened");
        }

        /**
         * Encodes exactly one frame.
         *
         * @param pcm     the samples, mono, 16 bit, from index 0
         * @param samples 2.5, 5, 10, 20, 40 or 60 ms worth at the encoder's rate, and at most {@code pcm.length}
         * @return a new array holding the packet, or null if encoding failed or the encoder is closed
         * @throws NullPointerException     if pcm is null
         * @throws IllegalArgumentException if samples is not one Opus frame at this rate or does not fit in pcm
         */
        @Nullable
        public synchronized byte[] encode(@NonNull short[] pcm, int samples) {
            OpusLimits.checkEncode(sampleRate, pcm, samples);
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
        private final int sampleRate;

        /**
         * Opens a decoder.
         *
         * @param sampleRate output rate: 8000, 12000, 16000, 24000 or 48000
         * @throws IllegalArgumentException if the rate is not one Opus works at
         * @throws IllegalStateException    if the decoder cannot be opened (no native codec for this processor)
         */
        public Decoder(int sampleRate) {
            OpusLimits.checkRate(sampleRate);
            this.sampleRate = sampleRate;
            handle = NativeOpus.AVAILABLE ? NativeOpus.decoderOpen(sampleRate) : 0;
            if (handle == 0) throw new IllegalStateException("Opus decoder could not be opened");
        }

        /**
         * Decodes one packet, or conceals a missing one.
         *
         * @param packet       the packet (at most 4000 bytes), or null if it was lost
         * @param out          where the samples go, from index 0; at least {@code frameSamples} long
         * @param frameSamples room in {@code out}, in samples: a multiple of 2.5 ms, at most 120 ms, at the decoder's
         *                     rate. For a lost packet, exactly the duration that is missing
         * @return samples written (never more than frameSamples), or a negative number on a damaged packet or after
         *         {@link #close()}
         * @throws NullPointerException     if out is null
         * @throws IllegalArgumentException if frameSamples or the packet length is out of range, or does not fit in out
         */
        public synchronized int decode(@Nullable byte[] packet, @NonNull short[] out, int frameSamples) {
            OpusLimits.checkDecode(sampleRate, packet, out, frameSamples);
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
