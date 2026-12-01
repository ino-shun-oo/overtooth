package dev.overtooth.sdk;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;

import dev.overtooth.core.OvertoothError;
import dev.overtooth.core.OvertoothException;

/**
 * The conventional way to use a Bluetooth headset's microphone: the hands-free link (HFP, a synchronous SCO/eSCO
 * connection). Provided so that an app can let people hear the difference; it is not what Overtooth uses.
 *
 * <p>While this is running, Android puts the headset into call mode: music leaves the stereo link and is played, if at
 * all, through the same narrow mono channel as the call. {@link #stop()} puts everything back. Works with any headset
 * that has a microphone; needs RECORD_AUDIO and MODIFY_AUDIO_SETTINGS.
 */
public final class LegacyHeadsetMic {
    private final Context context;
    private final AudioManager audio;
    private volatile Thread thread;
    private volatile AudioRecord record;
    private int previousMode = AudioManager.MODE_NORMAL;
    private boolean routed;

    public LegacyHeadsetMic(Context context) {
        this.context = context.getApplicationContext();
        this.audio = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
    }

    /** True if a headset with a hands-free microphone is connected right now. */
    public boolean headsetPresent() {
        return scoDevice(AudioManager.GET_DEVICES_INPUTS) != null;
    }

    private AudioDeviceInfo scoDevice(int direction) {
        for (AudioDeviceInfo d : audio.getDevices(direction)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return d;
        }
        return null;
    }

    /**
     * Opens the hands-free link and starts delivering the headset microphone (16 kHz, 10 ms blocks) to {@code listener}.
     *
     * @throws OvertoothException PERMISSION_MISSING, or FALLBACK_FAILED if no headset is connected or the link does not open
     */
    @SuppressLint("MissingPermission")
    public synchronized void start(final MicAudioListener listener) throws OvertoothException {
        if (thread != null) return;
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw new OvertoothException(OvertoothError.PERMISSION_MISSING, "RECORD_AUDIO has not been granted");
        }
        previousMode = audio.getMode();
        audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        boolean ok;
        if (Build.VERSION.SDK_INT >= 31) {
            AudioDeviceInfo target = null;
            for (AudioDeviceInfo d : audio.getAvailableCommunicationDevices()) {
                if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) target = d;
            }
            ok = target != null && audio.setCommunicationDevice(target);
        } else {
            ok = audio.isBluetoothScoAvailableOffCall();
            if (ok) {
                audio.startBluetoothSco();
                audio.setBluetoothScoOn(true);
            }
        }
        if (!ok) {
            restore();
            throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "no headset with a hands-free microphone is connected");
        }
        routed = true;
        final int rate = 16000;
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        final AudioRecord r;
        try {
            r = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, rate / 5 * 2));
        } catch (RuntimeException e) {
            restore();
            throw new OvertoothException(OvertoothError.FALLBACK_FAILED, String.valueOf(e.getMessage()), e);
        }
        if (r.getState() != AudioRecord.STATE_INITIALIZED) {
            r.release();
            restore();
            throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "the headset microphone could not be opened");
        }
        AudioDeviceInfo input = scoDevice(AudioManager.GET_DEVICES_INPUTS);
        if (input != null) r.setPreferredDevice(input);
        r.startRecording();
        record = r;
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            MicAudioInfo info = new MicAudioInfo();
            info.source = MicSource.LEGACY_HEADSET;
            info.sampleRate = rate;
            short[] block = new short[rate / 100];
            while (!Thread.currentThread().isInterrupted()) {
                int n = r.read(block, 0, block.length);
                if (n < 0) break;
                if (n > 0) listener.onMicAudio(block, n, info);
            }
        }, "overtooth-legacy-mic");
        t.setDaemon(true);
        thread = t;
        t.start();
    }

    /** Closes the hands-free link and returns the phone to normal audio. Safe to call when not started. */
    public synchronized void stop() {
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
        restore();
    }

    private void restore() {
        if (routed) {
            if (Build.VERSION.SDK_INT >= 31) {
                audio.clearCommunicationDevice();
            } else {
                audio.setBluetoothScoOn(false);
                audio.stopBluetoothSco();
            }
            routed = false;
        }
        audio.setMode(previousMode);
    }

    public boolean running() {
        return thread != null;
    }
}
