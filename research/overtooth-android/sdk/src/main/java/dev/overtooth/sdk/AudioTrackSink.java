package dev.overtooth.sdk;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;

import dev.overtooth.core.MicFrame;
import dev.overtooth.core.PcmSink;

/**
 * Plays microphone PCM on the phone's audio output: for a "hear yourself" check, a recorder monitor, or tests.
 * It plays as media, so on a Bluetooth headset it uses the stereo link like any music.
 *
 * <p>It reports how much sound is waiting, which lets the SDK keep this output's queue short and steady (the output
 * runs on its own clock, neither the earbud's nor the phone's timer). It never blocks the audio thread: if the output
 * cannot take a block, the block is dropped and counted.
 */
public final class AudioTrackSink implements AutoCloseable {
    private final AudioTrack track;
    private final int sampleRate;
    private volatile float gain = 1f;
    private long written;
    private volatile long droppedSamples;
    private short[] scaled = new short[0];

    /**
     * Opens a mono 16-bit output with a short buffer (30 ms) and starts it. Sound written to it is played as soon as
     * about 10 ms have arrived.
     *
     * @param sampleRate must equal {@link MicOptions#sampleRate}
     * @param usage      an {@link AudioAttributes} usage; {@link AudioAttributes#USAGE_MEDIA} keeps it on the stereo link
     */
    public AudioTrackSink(int sampleRate, int usage) {
        this.sampleRate = sampleRate;
        int min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min, sampleRate / 1000 * 2 * 120))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
        // A streaming track waits until its buffer is full before it makes a sound, and then stays that full: every
        // millisecond of buffer is a millisecond of delay. Keep it at 30 ms and start after 10.
        track.setBufferSizeInFrames(sampleRate / 1000 * 30);
        if (Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(sampleRate / 100);
        track.play();
    }

    /**
     * Sets the volume of this output.
     *
     * @param gain 0 (silent) to 1 (as received); values outside are clamped
     */
    public void setGain(float gain) {
        this.gain = Math.max(0f, Math.min(1f, gain));
    }

    /** What the microphone feeds; given to the engine by {@link OvertoothMic#addOutput}. */
    final PcmSink sink = new PcmSink() {
        @Override
        public void onPcm(short[] pcm, int count, MicFrame frame) {
            if (frame.sampleRate == sampleRate) write(pcm, count);
        }

        @Override
        public double queuedMs() {
            return AudioTrackSink.this.queuedMs();
        }
    };

    private synchronized void write(short[] pcm, int count) {
        float g = gain;
        short[] out = pcm;
        if (g != 1f) {
            if (scaled.length < count) scaled = new short[count];
            for (int i = 0; i < count; i++) scaled[i] = (short) (pcm[i] * g);
            out = scaled;
        }
        int taken = track.write(out, 0, count, AudioTrack.WRITE_NON_BLOCKING);
        if (taken > 0) written += taken;
        if (taken < count) droppedSamples += count - Math.max(0, taken);
    }

    /**
     * Sound written and not yet played.
     *
     * @return the queued sound in ms
     */
    public synchronized double queuedMs() {
        long head = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
        return Math.max(0, written - head) * 1000.0 / sampleRate;
    }

    /**
     * Samples the output could not take because its buffer was full.
     *
     * @return the number of samples dropped since the output was opened
     */
    public long droppedSamples() {
        return droppedSamples;
    }

    /**
     * Times the output ran out of sound (as counted by Android).
     *
     * @return the number of underruns since the output was opened
     */
    public int underruns() {
        return track.getUnderrunCount();
    }

    @Override
    public synchronized void close() {
        try {
            track.stop();
        } catch (IllegalStateException ignored) {
            // already stopped
        }
        track.release();
    }
}
