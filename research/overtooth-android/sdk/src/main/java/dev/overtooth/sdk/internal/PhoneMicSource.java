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

    public PhoneMicSource(Context context, int sampleRate) {
        this.context = context.getApplicationContext();
        this.sampleRate = sampleRate;
    }

    @Override
    public MicFrame.Source kind() {
        return MicFrame.Source.PHONE;
    }

    @Override
    @SuppressLint("MissingPermission")
    public void start(final PcmSink sink) throws OvertoothException {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw new OvertoothException(OvertoothError.PERMISSION_MISSING, "RECORD_AUDIO has not been granted (needed for the phone microphone)");
        }
        int min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "the phone cannot record at " + sampleRate + " Hz");
        final AudioRecord r;
        try {
            r = new AudioRecord(MediaRecorder.AudioSource.MIC, sampleRate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, sampleRate / 5 * 2));
        } catch (RuntimeException e) {
            throw new OvertoothException(OvertoothError.FALLBACK_FAILED, String.valueOf(e.getMessage()), e);
        }
        if (r.getState() != AudioRecord.STATE_INITIALIZED) {
            r.release();
            throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "the phone microphone could not be opened");
        }
        AudioManager manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        for (AudioDeviceInfo d : manager.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) {
                r.setPreferredDevice(d);                      // never the hands-free microphone of the headset
                break;
            }
        }
        r.startRecording();
        record = r;
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            MicFrame frame = new MicFrame();
            frame.source = MicFrame.Source.PHONE;
            frame.sampleRate = sampleRate;
            short[] block = new short[sampleRate / 100];
            while (!Thread.currentThread().isInterrupted()) {
                int n = r.read(block, 0, block.length);
                if (n < 0) break;
                if (n > 0) sink.onPcm(block, n, frame);
            }
        }, "overtooth-phone-mic");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    @Override
    public void stop() {
        Thread t = thread;
        thread = null;
        if (t != null) t.interrupt();
        AudioRecord r = record;
        record = null;
        if (r != null) {
            try {
                r.stop();
            } catch (IllegalStateException ignored) {
                // already stopped
            }
            r.release();
        }
    }
}
