package dev.overtooth.sample;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import dev.overtooth.core.OvertoothError;
import dev.overtooth.sdk.MicQuality;
import dev.overtooth.sdk.MicSource;
import dev.overtooth.sdk.MicState;
import dev.overtooth.sdk.Overtooth;
import dev.overtooth.sdk.OvertoothDevice;
import dev.overtooth.sdk.OvertoothMic;

/**
 * The whole of an Overtooth integration, in one screen: ask for permission, open a microphone on the connected
 * headset, show where the sound comes from and how loud it is, stop.
 *
 * With an Overtooth earbud the status reads "EARBUD" and music from any app keeps playing in stereo. With any other
 * headset, or none, it reads "PHONE": the SDK has fallen back to the phone microphone by itself.
 *
 * Started with the extra "selftest" (a number), it instead opens and closes the microphone that many times and logs
 * what is left behind; see selfTest().
 */
public class MainActivity extends Activity {
    private Overtooth overtooth;
    private OvertoothMic mic;                 // null while stopped
    private TextView status;
    private ProgressBar level;
    private Button button;
    private volatile int peak;                // loudest sample since the meter was last drawn

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        overtooth = Overtooth.get(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(64, 64, 64, 64);
        status = new TextView(this);
        status.setTextSize(20);
        status.setTextColor(Color.BLACK);
        status.setGravity(Gravity.CENTER);
        level = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        level.setMax(32768);
        button = new Button(this);
        button.setOnClickListener(v -> {
            if (mic == null) start(); else stop();
        });
        root.addView(status);
        root.addView(level, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48));
        root.addView(button);
        setContentView(root);
        show("Overtooth SDK " + Overtooth.VERSION + "\nbuild " + buildId() + "\n\n" + readiness(), false);

        int cycles = getIntent().getIntExtra("selftest", 0);
        if (cycles > 0) new Thread(() -> selfTest(cycles), "selftest").start();
    }

    private void start() {
        if (!overtooth.hasPermissions()) {                         // 1. permission
            requestPermissions(overtooth.requiredPermissions(), 1);
            return;
        }
        OvertoothDevice device = overtooth.activeDevice();         // 2. the connected headset, or null
        mic = overtooth.openMicrophone(device);                    // 3. a microphone on it (nothing connects yet)
        String target = device == null ? "the phone microphone" : device.name;
        mic.addListener(overtooth.mainExecutor(), this::onMicState);  // 4. state, delivered on the main thread
        mic.addAudioListener((pcm, count, info) -> {               // 5. sound, on an audio thread: be quick
            int loudest = 0;
            for (int i = 0; i < count; i++) loudest = Math.max(loudest, Math.abs(pcm[i]));
            peak = Math.max(peak, loudest);
        });
        mic.start();                                               // 6. go
        show("connecting to " + target + "…", true);
        level.postDelayed(this::drawMeter, 100);
    }

    private void stop() {
        if (mic != null) mic.stop();                               // releases the Bluetooth channel and the threads
        mic = null;
        show("stopped", false);
    }

    private void onMicState(MicState state, MicSource source, OvertoothError reason) {
        if (mic == null) return;                                   // a late callback after stop()
        String text = state + (state == MicState.ACTIVE ? " — " + source : "") + (reason == null ? "" : "\n(" + reason + ")");
        show(text, state != MicState.FAILED && state != MicState.STOPPED);
        if (state == MicState.FAILED) mic = null;
    }

    private void drawMeter() {
        if (mic == null) {
            level.setProgress(0);
            return;
        }
        level.setProgress(peak);
        peak = 0;
        MicQuality q = mic.quality();
        if (q.isMeasured()) setTitle(Math.round(q.delayMs()) + " ms, " + q.level());
        level.postDelayed(this::drawMeter, 100);
    }

    /** This app's build, as a test report names it: SDK version, commit and build number. */
    private String buildId() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    /** What pressing Start will do, said before it is pressed. */
    private String readiness() {
        if (!overtooth.hasPermissions()) return "Start asks for the Bluetooth and microphone permissions first.";
        OvertoothError reason = overtooth.unavailableReason();
        if (reason == OvertoothError.BLUETOOTH_UNAVAILABLE) return "Bluetooth is off: Start will use the phone microphone.";
        if (reason != null) return "The SDK cannot work here (" + reason + "): Start will use the phone microphone.";
        OvertoothDevice device = overtooth.activeDevice();
        if (device == null) return "No headset is connected: Start will use the phone microphone.";
        switch (device.support) {
            case LISTED: return "Start will use the microphone of " + device.name + " (offers Overtooth).";
            case NOT_LISTED: return device.name + " is an ordinary headset: Start will fall back to the phone microphone.";
            default: return "Start will try " + device.name + " (the phone does not know yet whether it offers Overtooth).";
        }
    }

    private void show(String text, boolean running) {
        status.setText(text);
        button.setText(running ? "Stop" : "Start microphone");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (overtooth.hasPermissions()) start();
        else show("Permission is needed to reach the earbud and the microphone.\n"
                + "If Android no longer asks, allow it in Settings › Apps › Overtooth Minimal › Permissions.", false);
    }

    @Override
    protected void onDestroy() {
        if (mic != null) mic.stop();                               // never leave a microphone running
        mic = null;
        super.onDestroy();
    }

    /**
     * Opens and closes a microphone many times and reports what is left over: threads of the SDK still alive, and how
     * much the count of all threads grew. With no headset the SDK falls back to the phone microphone each time, so
     * this exercises the full start/stop path of the fallback on a real Android runtime. Read the result with logcat
     * (tag OvertoothSelfTest). A check of the life cycle, not a measurement of audio.
     */
    private void selfTest(int cycles) {
        int before = Thread.getAllStackTraces().size();
        int active = 0, failed = 0;
        for (int i = 0; i < cycles; i++) {
            final java.util.concurrent.CountDownLatch settled = new java.util.concurrent.CountDownLatch(1);
            final MicState[] last = {MicState.IDLE};
            final int[] blocks = {0};
            OvertoothMic m = overtooth.openMicrophone(null);
            m.addListener((state, source, reason) -> {
                last[0] = state;
                if (state == MicState.ACTIVE || state == MicState.FAILED) settled.countDown();
            });
            m.addAudioListener((pcm, count, info) -> blocks[0]++);
            m.start();
            try {
                settled.await(5, java.util.concurrent.TimeUnit.SECONDS);
                Thread.sleep(120);
            } catch (InterruptedException e) {
                return;
            }
            if (last[0] == MicState.ACTIVE && blocks[0] > 0) active++; else failed++;
            m.stop();
        }
        int sdkThreads = 0;
        try {
            for (int attempt = 0; attempt < 40; attempt++) {
                sdkThreads = 0;
                for (Thread t : Thread.getAllStackTraces().keySet()) {
                    if (t.isAlive() && t.getName().startsWith("overtooth-")) sdkThreads++;
                }
                if (sdkThreads == 0) break;
                Thread.sleep(50);
            }
        } catch (InterruptedException e) {
            return;
        }
        int after = Thread.getAllStackTraces().size();
        final String report = "cycles=" + cycles + " active_with_audio=" + active + " not_active=" + failed
                + " sdk_threads_left=" + sdkThreads + " all_threads_before=" + before + " after=" + after;
        android.util.Log.i("OvertoothSelfTest", report);
        runOnUiThread(() -> status.setText(report));
    }
}
