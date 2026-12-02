package dev.overtooth.sdk;

import androidx.annotation.NonNull;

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

    /**
     * Prepares the comparison microphone. Nothing is opened until {@link #start}.
     *
     * @param context any context of the app (only its application context is kept)
     */
    public LegacyHeadsetMic(@NonNull Context context) {
        this.context = context.getApplicationContext();
        this.audio = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
    }

    /**
     * Whether a headset with a hands-free microphone is connected right now.
     *
     * @return true if one is connected
     */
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
     * While it runs, music on that headset drops to call quality: this is the conventional behaviour it demonstrates.
     * Does nothing if already running.
     *
     * @param listener receives the headset microphone, on a thread of its own
     * @throws OvertoothException PERMISSION_MISSING, or FALLBACK_FAILED if no headset is connected or the link does not open
     */
    @SuppressLint("MissingPermission")
    public synchronized void start(@NonNull final MicAudioListener listener) throws OvertoothException {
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
            ok = startScoBeforeApi31();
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
        if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {     // the platform refused: say so, do not run silent
            r.release();
            restore();
            throw new OvertoothException(OvertoothError.FALLBACK_FAILED, "the headset microphone did not start recording");
        }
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
                r.stop();                                   // makes a blocked read return
            } catch (IllegalStateException ignored) {
                // already stopped
            }
        }
        if (t != null && t != Thread.currentThread()) {      // never release the recorder under the reading thread
            try {
                t.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (r != null) r.release();
        restore();
    }

    /** Android 8 to 11 have only the SCO calls that Android 12 deprecated in favour of setCommunicationDevice. */
    @SuppressWarnings("deprecation")
    private boolean startScoBeforeApi31() {
        if (!audio.isBluetoothScoAvailableOffCall()) return false;
        audio.startBluetoothSco();
        audio.setBluetoothScoOn(true);
        return true;
    }

    @SuppressWarnings("deprecation")
    private void stopScoBeforeApi31() {
        audio.setBluetoothScoOn(false);
        audio.stopBluetoothSco();
    }

    private void restore() {
        if (routed) {
            if (Build.VERSION.SDK_INT >= 31) {
                audio.clearCommunicationDevice();
            } else {
                stopScoBeforeApi31();
            }
            routed = false;
        }
        audio.setMode(previousMode);
    }

    /**
     * Whether the hands-free microphone is running.
     *
     * @return true between {@link #start} and {@link #stop}
     */
    public boolean running() {
        return thread != null;
    }
}
