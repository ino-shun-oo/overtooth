package dev.overtooth.sdk.internal;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import dev.overtooth.core.MicController;
import dev.overtooth.core.MicFrame;
import dev.overtooth.core.OvertoothError;
import dev.overtooth.core.OvertoothException;
import dev.overtooth.core.PcmSink;

/**
 * The fallback: the phone's own microphone, read with AudioRecord in 10 ms blocks. It deliberately does not open the
 * hands-free link of a connected headset, so music on that headset keeps its normal quality.
 */
public final class PhoneMicSource implements MicController.FallbackSource {
    private final Context context;
    private final int sampleRate;
    private volatile Thread thread;
    private volatile AudioRecord record;
    private volatile boolean cancelled;                  // set by cancel(): a start in progress gives up

    public PhoneMicSource(Context context, int sampleRate) {
        this.context = context.getApplicationContext();
        this.sampleRate = sampleRate;
    }

    @Override
    public MicFrame.Source kind() {
        return MicFrame.Source.PHONE;
    }

    @Override
    public void start(PcmSink sink) throws OvertoothException {
        start(sink, null);
    }

    /**
     * Opens the recorder and returns once sound is flowing: the first block has been read and delivered to the sink.
     * The controller reports ACTIVE when this returns, and ACTIVE means sound is flowing. On an emulator the first block
     * took up to about 150 ms after startRecording (2026-12-02); a recorder that delivers nothing within
     * FIRST_BLOCK_MS, or that does not start, is a failure, not a silent ACTIVE.
     */
    @Override
    public void start(final PcmSink sink, final Runnable failed) throws OvertoothException {
        cancelled = false;
        try {
            open(sink, failed);
        } catch (OvertoothException | RuntimeException e) {
            // the app only sees FALLBACK_FAILED or PERMISSION_MISSING; the log says which step failed
            if (cancelled) android.util.Log.i("Overtooth", "phone microphone start cancelled: " + e.getMessage());
            else android.util.Log.w("Overtooth", "phone microphone could not start: " + e);
            throw e;
        }
    }

    @SuppressLint("MissingPermission")
    private void open(final PcmSink sink, final Runnable failed) throws OvertoothException {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw new OvertoothException(OvertoothError.PERMISSION_MISSING, "RECORD_AUDIO has not been granted (needed for the phone microphone)");
        }
        int min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "the phone cannot record at " + sampleRate + " Hz");
        final AudioRecord r = openRecorder(min);
        AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        for (AudioDeviceInfo d : manager.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) {
                r.setPreferredDevice(d);                      // never the hands-free microphone of the headset
                break;
            }
        }
        final short[] first = new short[sampleRate / 100];
        final int firstCount;
        try {
            r.startRecording();
            if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "the phone microphone did not start recording");
            }
            firstCount = readFirst(r, first);
        } catch (OvertoothException | RuntimeException e) {
            closeQuietly(r);
            if (e instanceof OvertoothException) throw (OvertoothException) e;
            throw new OvertoothException(OvertoothError.FALLBACK_FAILED, String.valueOf(e.getMessage()), e);
        }
        record = r;
        // QA-002: the first block goes to the sink here, on the caller's thread, before start() returns: the controller
        // reports ACTIVE when start() returns, so the app never hears ACTIVE before the sound (a new thread can start
        // late under load: once 124 ms after ACTIVE on a busy emulator)
        MicFrame firstFrame = new MicFrame();
        firstFrame.source = MicFrame.Source.PHONE;
        firstFrame.sampleRate = sampleRate;
        sink.onPcm(first, firstCount, firstFrame);
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            MicFrame frame = new MicFrame();
            frame.source = MicFrame.Source.PHONE;
            frame.sampleRate = sampleRate;
            short[] block = new short[sampleRate / 100];
            while (!Thread.currentThread().isInterrupted()) {
                int n = r.read(block, 0, block.length);
                if (n < 0) {
                    if (!Thread.currentThread().isInterrupted()) {   // not our own stop(): the recorder failed
                        android.util.Log.w("Overtooth", "phone microphone: read failed (" + n + ")");
                        if (failed != null) failed.run();
                    }
                    break;
                }
                if (n > 0) sink.onPcm(block, n, frame);
            }
        }, "overtooth-phone-mic");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    /** How long a recorder that comes back uninitialized is tried again: the platform's audio service can refuse for a moment. */
    static final int OPEN_RETRY_MS = 2000;

    /**
     * A new recorder, tried again while the platform refuses it for a moment. Seen on an emulator just after it booted
     * (2026-12-02): AudioRecord came back uninitialized for about one to two seconds; the same can happen while the
     * audio service of a phone restarts.
     */
    @SuppressLint("MissingPermission")
    private AudioRecord openRecorder(int min) throws OvertoothException {
        long deadline = android.os.SystemClock.elapsedRealtime() + OPEN_RETRY_MS;
        long pause = 50;
        for (int attempt = 1; ; attempt++) {
            AudioRecord r;
            try {
                r = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, sampleRate / 5 * 2));
            } catch (RuntimeException e) {
                throw new OvertoothException(OvertoothError.FALLBACK_FAILED, String.valueOf(e.getMessage()), e);
            }
            if (cancelled) {
                r.release();
                throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "stopped while the phone microphone was opening");
            }
            if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                if (attempt > 1) android.util.Log.i("Overtooth", "phone microphone opened at attempt " + attempt);
                return r;
            }
            r.release();
            if (android.os.SystemClock.elapsedRealtime() + pause > deadline) {
                throw new OvertoothException(OvertoothError.FALLBACK_FAILED,
                        "the phone microphone could not be opened (AudioRecord not initialized, " + attempt + " attempts in " + OPEN_RETRY_MS + " ms)");
            }
            for (long slept = 0; slept < pause && !cancelled; slept += 10) android.os.SystemClock.sleep(10);
            pause = Math.min(400, pause * 2);
        }
    }

    /** Longest wait for the first block of sound after startRecording. */
    static final int FIRST_BLOCK_MS = 1500;

    /** Reads until there is sound, without blocking past FIRST_BLOCK_MS. Returns the samples read into {@code into}. */
    private int readFirst(AudioRecord r, short[] into) throws OvertoothException {
        long deadline = android.os.SystemClock.elapsedRealtime() + FIRST_BLOCK_MS;
        int got = 0;
        while (got == 0) {
            int n = r.read(into, 0, into.length, AudioRecord.READ_NON_BLOCKING);
            if (n < 0) throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "the phone microphone failed to read (" + n + ")");
            got = n;
            if (cancelled) throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "stopped while waiting for the first sound");
            if (got == 0) {
                if (android.os.SystemClock.elapsedRealtime() > deadline) {
                    throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "the phone microphone delivered no sound within " + FIRST_BLOCK_MS + " ms");
                }
                android.os.SystemClock.sleep(2);
            }
        }
        return got;
    }

    @Override
    public void cancel() {
        cancelled = true;
    }

    /**
     * Stops in an order that never leaves a thread inside a released recorder: stop recording (which makes a blocked
     * read return), wait for the reading thread to end, then release the native recorder.
     */
    @Override
    public void stop() {
        Thread t = thread;
        thread = null;
        AudioRecord r = record;
        record = null;
        if (t != null) t.interrupt();
        long t0 = android.os.SystemClock.elapsedRealtime();
        if (r != null) {
            try {
                r.stop();
            } catch (IllegalStateException ignored) {
                // already stopped
            }
        }
        long t1 = android.os.SystemClock.elapsedRealtime();
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (t.isAlive()) android.util.Log.w("Overtooth", "phone microphone: the reading thread did not end within 500 ms");
        }
        long t2 = android.os.SystemClock.elapsedRealtime();
        if (r != null) r.release();
        long t3 = android.os.SystemClock.elapsedRealtime();
        if (t3 - t0 > SLOW_STOP_MS) {                         // which part was slow: the platform's recorder or our thread
            android.util.Log.w("Overtooth", "phone microphone: slow stop " + (t3 - t0) + " ms (AudioRecord.stop " + (t1 - t0)
                    + " ms, reading thread " + (t2 - t1) + " ms, AudioRecord.release " + (t3 - t2) + " ms)");
        }
    }

    /** A stop slower than this is logged with its parts. */
    private static final long SLOW_STOP_MS = 300;

    private static void closeQuietly(AudioRecord r) {
        try {
            r.stop();
        } catch (IllegalStateException ignored) {
            // never started
        }
        r.release();
    }
}
