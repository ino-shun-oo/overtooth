package dev.overtooth.sdk.check;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Debug;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import dev.overtooth.core.OvertoothError;
import dev.overtooth.sdk.FallbackMode;
import dev.overtooth.sdk.MicOptions;
import dev.overtooth.sdk.MicState;
import dev.overtooth.sdk.OpusCodec;
import dev.overtooth.sdk.Overtooth;
import dev.overtooth.sdk.OvertoothDevice;
import dev.overtooth.sdk.OvertoothMic;
import dev.overtooth.sdk.internal.NativeOpus;

/**
 * Life-cycle and endurance checks of the SDK on an Android runtime (an emulator), without any test library: a plain
 * Instrumentation. Run through tools/run_lifecycle_check.py, which refuses anything but an emulator:
 *
 *     adb -s emulator-5584 shell am instrument -w -e suite cycles -e count 1000 dev.overtooth.sdk.test/dev.overtooth.sdk.check.LifecycleCheck
 *
 * Suites (pass criteria fixed here, before running):
 *   diagnose N    measures every start/stop of a phone-microphone OvertoothMic, judges nothing
 *   cycles N      every start reaches ACTIVE within 3 s, the first audio reached the app no later than ACTIVE
 *                 (QA-002: order, 1 ms tolerance for timestamps), stop() returns within 1.5 s, and no recording of
 *                 this app is active afterwards
 *   rapid N       start/stop back to back with 0..30 ms between, and stop() from three threads at once: no exception,
 *                 every microphone finished (STOPPED or FAILED) within 2 s, no SDK thread left, no active recording
 *   cancel        stop() 0, 1, 2, 5, 10, 20, 50, 100, 200 ms after start(), 10 times each: returns within 1.6 s,
 *                 ends STOPPED, no active recording, no SDK thread left
 *   recover       a start that cannot succeed (no earbud, fallback off) and one with an unreachable earbud, each
 *                 followed by an ordinary start that must work
 *   nopermission  (RECORD_AUDIO revoked by the runner beforehand) the start fails with PERMISSION_MISSING and leaves
 *                 nothing behind
 *   leaks N       N cycles, then: SDK threads 0, threads other than Android's binder pool +3 at most, file descriptors +5 at most, Java and native
 *                 heap +2 MB at most, no active recording; and 10000 Opus encoder/decoder create-use-close cycles with
 *                 native heap +2 MB at most
 *   codecsafety N QA-001: wrong arguments to OpusCodec throw in Java; wrong arguments straight to the native layer
 *                 return an error and change nothing outside the arrays (guard values checked); then N random calls
 *                 (fuzzing): no crash, no write past what a call returns, every out-of-range call refused
 *   apisafety     QA-003/004/005: NaN, infinite and overflowing options, a huge openStream size, Overtooth.get(null)
 *                 and wrong MicStream.read arguments all throw the documented exception; legal edge values work
 *   earbud N      the earbud path on Android, against an earbud inside the test process (FakeEarbud: the OTD protocol
 *                 over an in-memory link, real Opus frames; no radio): N starts, each ACTIVE + EARBUD only after the
 *                 first earbud sound; then N/10 (at least 5) rounds of each, with and without bridgeWhileReconnecting:
 *                 the link is cut, the phone microphone takes over (sound before ACTIVE + PHONE), the earbud returns
 *                 (sound before ACTIVE + EARBUD, no phone sound after the earbud's first block), stop leaves no SDK
 *                 thread and no recording
 *   codec N       time of the native Opus per 10 ms frame (16 kHz, 24 kbit/s, speech-like test signal): encode,
 *                 decode, and concealment of a lost frame. Passes if each is under 1 ms per frame (10 % of a frame)
 *
 * Each event is a line in logcat (tag OvertoothCheck); the result comes back as INSTRUMENTATION_RESULT: summary=...
 * and passed=true|false.
 */
public class LifecycleCheck extends Instrumentation {
    static final String TAG = "OvertoothCheck";
    private Bundle arguments;
    private Context context;

    @Override
    public void onCreate(Bundle arguments) {
        this.arguments = arguments;
        start();
    }

    @Override
    public void onStart() {
        Bundle result = new Bundle();
        try {
            context = getTargetContext();
            String suite = arguments.getString("suite", "diagnose");
            // the runner grants the permission with "pm grant"; UiAutomation (slow to connect just after boot) only if missing
            if (!suite.equals("nopermission")
                    && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                getUiAutomation().grantRuntimePermission(context.getPackageName(), Manifest.permission.RECORD_AUDIO);
            }
            int count = Integer.parseInt(arguments.getString("count", "100"));
            Verdict v;
            switch (suite) {
                case "diagnose": v = diagnose(count); break;
                case "cycles": v = cycles(count); break;
                case "rapid": v = rapid(count); break;
                case "cancel": v = cancel(); break;
                case "recover": v = recover(); break;
                case "nopermission": v = noPermission(); break;
                case "leaks": v = leaks(count); break;
                case "codec": v = codec(count); break;
                case "codecsafety": v = codecSafety(count); break;
                case "apisafety": v = apiSafety(); break;
                case "earbud": v = earbud(count); break;
                default: v = new Verdict("unknown suite " + suite, false);
            }
            Log.i(TAG, "SUMMARY suite=" + suite + " passed=" + v.passed + " " + v.summary);
            result.putString("summary", v.summary);
            result.putString("passed", String.valueOf(v.passed));
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            Log.e(TAG, "crashed", t);
            result.putString("summary", "crashed: " + t);
            result.putString("passed", "false");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    static final class Verdict {
        final String summary;
        final boolean passed;

        Verdict(String summary, boolean passed) {
            this.summary = summary;
            this.passed = passed;
        }
    }

    // ------------------------------------------------------------------------------------------ one microphone

    /** A microphone, watched from creation. */
    final class Watched {
        final OvertoothMic mic;
        final long t0 = SystemClock.elapsedRealtimeNanos();
        final CountDownLatch settled = new CountDownLatch(1), audio = new CountDownLatch(1), ended = new CountDownLatch(1);
        final AtomicReference<String> last = new AtomicReference<>("none");
        final AtomicReference<OvertoothError> reason = new AtomicReference<>();
        final AtomicLong activeAt = new AtomicLong(-1), audioAt = new AtomicLong(-1), blocks = new AtomicLong();
        volatile MicState state = MicState.IDLE;

        Watched(OvertoothDevice device, MicOptions options) {
            mic = Overtooth.get(context).openMicrophone(device, options);
            mic.addListener((s, source, r) -> {
                state = s;
                reason.set(r);
                last.set(s + "/" + source + "/" + r);
                if (s == MicState.ACTIVE) activeAt.compareAndSet(-1, SystemClock.elapsedRealtimeNanos());
                if (s == MicState.ACTIVE || s == MicState.FAILED) settled.countDown();
                if (s == MicState.STOPPED || s == MicState.FAILED) ended.countDown();
            });
            mic.addAudioListener((pcm, count, info) -> {
                if (blocks.incrementAndGet() == 1) {
                    audioAt.set(SystemClock.elapsedRealtimeNanos());
                    audio.countDown();
                }
            });
        }

        double toActiveMs() {
            return activeAt.get() < 0 ? -1 : (activeAt.get() - t0) / 1e6;
        }

        double audioAfterActiveMs() {
            return audioAt.get() < 0 || activeAt.get() < 0 ? -1 : (audioAt.get() - activeAt.get()) / 1e6;
        }

        /** Stops and returns how long stop() took, ms. */
        double stopMs() {
            long a = SystemClock.elapsedRealtimeNanos();
            mic.stop();
            return (SystemClock.elapsedRealtimeNanos() - a) / 1e6;
        }
    }

    Watched phoneMic() {
        return new Watched(null, null);
    }

    /** Recordings Android still counts as active for this app (a native recorder not released). */
    int activeRecordings() {
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        return am.getActiveRecordingConfigurations().size();
    }

    static int sdkThreads() {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.isAlive() && t.getName().startsWith("overtooth-")) n++;
        return n;
    }

    /** SDK threads after waiting up to {@code ms} for them to end. */
    static int sdkThreadsAfter(long ms) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + ms;
        int n = sdkThreads();
        while (n > 0 && SystemClock.elapsedRealtime() < end) {
            Thread.sleep(20);
            n = sdkThreads();
        }
        return n;
    }

    int activeRecordingsAfter(long ms) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + ms;
        int n = activeRecordings();
        while (n > 0 && SystemClock.elapsedRealtime() < end) {
            Thread.sleep(20);
            n = activeRecordings();
        }
        return n;
    }

    static String fmt(String f, Object... a) {
        return String.format(Locale.ROOT, f, a);
    }

    static double pct(double[] v, double p) {
        double[] s = v.clone();
        Arrays.sort(s);
        return s.length == 0 ? -1 : s[Math.min(s.length - 1, (int) (s.length * p))];
    }

    // ------------------------------------------------------------------------------------------ suites

    Verdict diagnose(int count) throws InterruptedException {
        double[] after = new double[count];
        int notActive = 0, noAudio = 0;
        for (int i = 0; i < count; i++) {
            Watched w = phoneMic();
            w.mic.start();
            w.settled.await(5, TimeUnit.SECONDS);
            w.audio.await(3, TimeUnit.SECONDS);
            w.stopMs();
            after[i] = w.audioAfterActiveMs();
            if (w.activeAt.get() < 0) notActive++;
            if (w.audioAt.get() < 0) noAudio++;
            Log.i(TAG, fmt("cycle=%d last=%s to_active_ms=%.1f audio_after_active_ms=%.1f blocks=%d", i, w.last.get(), w.toActiveMs(), after[i], w.blocks.get()));
        }
        return new Verdict(fmt("diagnose cycles=%d not_active=%d no_audio_within_3s=%d audio_after_active_ms p50=%.1f p99=%.1f max=%.1f",
                count, notActive, noAudio, pct(after, 0.5), pct(after, 0.99), pct(after, 1.0)), true);
    }

    Verdict cycles(int count) throws InterruptedException {
        int failures = 0;
        double[] toActive = new double[count], after = new double[count], stop = new double[count];
        List<String> firstFailures = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Watched w = phoneMic();
            w.mic.start();
            boolean active = w.settled.await(3, TimeUnit.SECONDS) && w.state == MicState.ACTIVE;
            boolean audio = active && w.audio.await(200, TimeUnit.MILLISECONDS) && w.audioAt.get() <= w.activeAt.get() + 1_000_000L;
            toActive[i] = w.toActiveMs();
            after[i] = w.audioAfterActiveMs();
            stop[i] = w.stopMs();
            int recording = activeRecordingsAfter(500);
            String why = !active ? "not ACTIVE within 3 s (" + w.last.get() + ")"
                    : !audio ? (w.audioAt.get() < 0 ? "no audio" : fmt("audio %.1f ms after ACTIVE", w.audioAfterActiveMs()))
                    : stop[i] > 1500 ? fmt("stop took %.0f ms", stop[i])
                    : recording > 0 ? recording + " recording(s) still active after stop" : null;
            if (why != null) {
                failures++;
                if (firstFailures.size() < 5) firstFailures.add("cycle " + i + ": " + why);
                Log.w(TAG, "FAIL cycle=" + i + " " + why);
            }
            if (i % 100 == 99) Log.i(TAG, fmt("cycles done=%d failures=%d", i + 1, failures));
        }
        int threads = sdkThreadsAfter(2000);
        boolean passed = failures == 0 && threads == 0;
        return new Verdict(fmt("cycles=%d failures=%d sdk_threads_left=%d to_active_ms p50=%.1f p99=%.1f max=%.1f "
                        + "audio_after_active_ms p50=%.1f p99=%.1f max=%.1f stop_ms p50=%.1f p99=%.1f max=%.1f%s",
                count, failures, threads, pct(toActive, 0.5), pct(toActive, 0.99), pct(toActive, 1.0),
                pct(after, 0.5), pct(after, 0.99), pct(after, 1.0), pct(stop, 0.5), pct(stop, 0.99), pct(stop, 1.0),
                firstFailures.isEmpty() ? "" : " first_failures=" + firstFailures), passed);
    }

    Verdict rapid(int count) throws InterruptedException {
        Random rng = new Random(7);
        AtomicInteger exceptions = new AtomicInteger();
        int unfinished = 0;
        List<Watched> all = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Watched w = phoneMic();
            all.add(w);
            try {
                w.mic.start();
                Thread.sleep(rng.nextInt(31));
                if (i % 5 == 0) {                                   // three threads stop the same microphone at once
                    CountDownLatch go = new CountDownLatch(1);
                    List<Thread> stoppers = new ArrayList<>();
                    for (int k = 0; k < 3; k++) {
                        Thread t = new Thread(() -> {
                            try {
                                go.await();
                                w.mic.stop();
                            } catch (Throwable e) {
                                exceptions.incrementAndGet();
                                Log.e(TAG, "stop from a second thread threw", e);
                            }
                        });
                        t.start();
                        stoppers.add(t);
                    }
                    go.countDown();
                    for (Thread t : stoppers) t.join(3000);
                } else {
                    w.mic.stop();
                }
            } catch (RuntimeException e) {
                exceptions.incrementAndGet();
                Log.e(TAG, "rapid cycle " + i + " threw", e);
            }
        }
        for (Watched w : all) {
            MicState s = w.mic.state();
            if (s != MicState.STOPPED && s != MicState.FAILED && !w.ended.await(2, TimeUnit.SECONDS)) unfinished++;
        }
        int threads = sdkThreadsAfter(3000);
        int recording = activeRecordingsAfter(1000);
        boolean passed = exceptions.get() == 0 && unfinished == 0 && threads == 0 && recording == 0;
        return new Verdict(fmt("rapid=%d exceptions=%d unfinished=%d sdk_threads_left=%d active_recordings=%d",
                count, exceptions.get(), unfinished, threads, recording), passed);
    }

    Verdict cancel() throws InterruptedException {
        int[] delays = {0, 1, 2, 5, 10, 20, 50, 100, 200};
        int failures = 0;
        double worstStop = 0;
        List<String> firstFailures = new ArrayList<>();
        for (int d : delays) {
            for (int k = 0; k < 10; k++) {
                Watched w = phoneMic();
                w.mic.start();
                if (d > 0) Thread.sleep(d);
                String before = w.last.get();
                double took = w.stopMs();
                worstStop = Math.max(worstStop, took);
                if (took > 300) Log.i(TAG, fmt("slow stop: delay=%d ms took=%.0f ms state_before_stop=%s", d, took, before));
                MicState s = w.mic.state();
                int recording = activeRecordingsAfter(500);
                String why = took > 1600 ? fmt("stop took %.0f ms", took)
                        : s != MicState.STOPPED ? "ended " + s
                        : recording > 0 ? recording + " recording(s) still active" : null;
                if (why != null) {
                    failures++;
                    if (firstFailures.size() < 5) firstFailures.add("delay " + d + " ms: " + why);
                    Log.w(TAG, "FAIL cancel delay=" + d + " " + why);
                }
            }
        }
        int threads = sdkThreadsAfter(2000);
        boolean passed = failures == 0 && threads == 0;
        return new Verdict(fmt("cancel=%d failures=%d worst_stop_ms=%.0f sdk_threads_left=%d%s", delays.length * 10, failures, worstStop, threads,
                firstFailures.isEmpty() ? "" : " first_failures=" + firstFailures), passed);
    }

    Verdict recover() throws InterruptedException {
        List<String> steps = new ArrayList<>();
        boolean ok = true;
        // 1. a start that cannot succeed: no earbud, and the fallback switched off
        MicOptions noFallback = new MicOptions();
        noFallback.fallback = FallbackMode.NONE;
        Watched a = new Watched(null, noFallback);
        a.mic.start();
        boolean failed = a.settled.await(3, TimeUnit.SECONDS) && a.state == MicState.FAILED;
        a.stopMs();
        steps.add("no earbud, no fallback -> " + a.last.get());
        ok &= failed;
        ok &= ordinaryStartWorks(steps, "after a failed start");
        // 2. an earbud that cannot be reached: the fallback takes over, then an ordinary start works
        MicOptions quick = new MicOptions();
        quick.connectTimeoutMs = 1000;
        quick.approvalTimeoutMs = 1000;
        quick.retryEarbudMs = 0;
        Watched b = new Watched(new OvertoothDevice("unreachable", String.join(":", "02", "00", "00", "00", "00", "01") /* made up, locally administered */, OvertoothDevice.Support.LISTED, false), quick);
        b.mic.start();
        boolean fellBack = b.settled.await(10, TimeUnit.SECONDS) && b.state == MicState.ACTIVE && b.audio.await(500, TimeUnit.MILLISECONDS);
        b.stopMs();
        steps.add("unreachable earbud -> " + b.last.get() + (fellBack ? " with audio" : " WITHOUT audio"));
        ok &= fellBack;
        ok &= ordinaryStartWorks(steps, "after the unreachable earbud");
        int threads = sdkThreadsAfter(2000);
        ok &= threads == 0;
        return new Verdict("recover " + steps + " sdk_threads_left=" + threads, ok);
    }

    boolean ordinaryStartWorks(List<String> steps, String when) throws InterruptedException {
        Watched w = phoneMic();
        w.mic.start();
        boolean good = w.settled.await(3, TimeUnit.SECONDS) && w.state == MicState.ACTIVE && w.audio.await(200, TimeUnit.MILLISECONDS);
        w.stopMs();
        steps.add("ordinary start " + when + " -> " + (good ? "ACTIVE with audio" : w.last.get()));
        return good;
    }

    Verdict noPermission() throws InterruptedException {
        Watched w = phoneMic();
        w.mic.start();
        boolean settled = w.settled.await(3, TimeUnit.SECONDS);
        boolean right = settled && w.state == MicState.FAILED && w.reason.get() == OvertoothError.PERMISSION_MISSING;
        w.stopMs();
        int threads = sdkThreadsAfter(2000);
        int recording = activeRecordingsAfter(500);
        return new Verdict(fmt("nopermission last=%s sdk_threads_left=%d active_recordings=%d", w.last.get(), threads, recording),
                right && threads == 0 && recording == 0);
    }

    Verdict codec(int seconds) {
        int frames = Math.max(100, seconds * 100);
        short[] pcm = new short[160 * frames];
        Random rng = new Random(3);
        for (int i = 0; i < pcm.length; i++) {                // a speech-like signal: a gliding voiced tone with noise
            double t = i / 16000.0;
            double f0 = 120 + 40 * Math.sin(2 * Math.PI * 0.7 * t);
            double v = 0.3 * Math.sin(2 * Math.PI * f0 * t) + 0.15 * Math.sin(2 * Math.PI * 3 * f0 * t) + 0.02 * rng.nextGaussian();
            pcm[i] = (short) Math.max(-32767, Math.min(32767, v * 16000 * (0.5 + 0.5 * Math.sin(2 * Math.PI * 2 * t))));
        }
        OpusCodec.Encoder e = new OpusCodec.Encoder(16000, 24000, false);
        OpusCodec.Decoder d = new OpusCodec.Decoder(16000);
        byte[][] packets = new byte[frames][];
        short[] frame = new short[160], out = new short[160];
        for (int k = 0; k < 50; k++) {                          // warm up
            System.arraycopy(pcm, (k % frames) * 160, frame, 0, 160);
            d.decode(e.encode(frame, 160), out, 160);
        }
        long t0 = System.nanoTime();
        for (int k = 0; k < frames; k++) {
            System.arraycopy(pcm, k * 160, frame, 0, 160);
            packets[k] = e.encode(frame, 160);
        }
        long t1 = System.nanoTime();
        for (int k = 0; k < frames; k++) d.decode(packets[k], out, 160);
        long t2 = System.nanoTime();
        for (int k = 0; k < frames; k++) d.decode(null, out, 160);
        long t3 = System.nanoTime();
        e.close();
        d.close();
        double enc = (t1 - t0) / 1e3 / frames, dec = (t2 - t1) / 1e3 / frames, plc = (t3 - t2) / 1e3 / frames;
        long bytes = 0;
        for (byte[] b : packets) bytes += b.length;
        return new Verdict(fmt("codec frames=%d encode_us=%.1f decode_us=%.1f conceal_us=%.1f per 10 ms frame; mean packet %.1f bytes",
                frames, enc, dec, plc, bytes / (double) frames), enc < 1000 && dec < 1000 && plc < 1000);
    }

    static final short CANARY = 0x7A5A;

    static short[] guarded(int n) {
        short[] a = new short[n];
        Arrays.fill(a, CANARY);
        return a;
    }

    /** Elements from {@code from} on must still hold the guard value: nothing was written there. */
    static boolean untouched(short[] a, int from) {
        for (int i = Math.max(0, from); i < a.length; i++) if (a[i] != CANARY) return false;
        return true;
    }

    Verdict codecSafety(int fuzzCalls) {
        List<String> problems = new ArrayList<>();
        // 1. the public API: wrong arguments throw before anything reaches native code
        OpusCodec.Encoder enc = new OpusCodec.Encoder(16000, 24000, false);
        OpusCodec.Decoder dec = new OpusCodec.Decoder(16000);
        final byte[] packet = enc.encode(new short[320], 320);
        if (packet == null) problems.add("a legal encode failed");
        Object[][] apiCases = {
                {"decode 320 into 160 (QA-001 #1)", (Runnable) () -> dec.decode(packet, new short[160], 320), IllegalArgumentException.class},
                {"encode 160 from 80 (QA-001 #2)", (Runnable) () -> enc.encode(new short[80], 160), IllegalArgumentException.class},
                {"decode null out", (Runnable) () -> dec.decode(packet, null, 320), NullPointerException.class},
                {"encode null pcm", (Runnable) () -> enc.encode(null, 320), NullPointerException.class},
                {"decode negative", (Runnable) () -> dec.decode(packet, new short[320], -320), IllegalArgumentException.class},
                {"decode huge", (Runnable) () -> dec.decode(packet, new short[320], Integer.MAX_VALUE), IllegalArgumentException.class},
                {"encode not a frame", (Runnable) () -> enc.encode(new short[1000], 321), IllegalArgumentException.class},
                {"bad rate", (Runnable) () -> new OpusCodec.Decoder(44100), IllegalArgumentException.class},
                {"bad bitrate", (Runnable) () -> new OpusCodec.Encoder(16000, 0, false), IllegalArgumentException.class},
        };
        for (Object[] c : apiCases) {
            try {
                ((Runnable) c[1]).run();
                problems.add(c[0] + ": no exception");
            } catch (Throwable t) {
                if (!((Class<?>) c[2]).isInstance(t)) problems.add(c[0] + ": " + t.getClass().getSimpleName());
            }
        }
        short[] good = guarded(400);
        int n = dec.decode(packet, good, 320);
        if (n != 320 || !untouched(good, 320)) problems.add("legal decode: returned " + n + ", guard " + untouched(good, 320));
        enc.close();
        dec.close();
        // 2. the native layer directly, as a bug inside the SDK could call it: errors, and nothing written outside
        long dh = NativeOpus.decoderOpen(16000);
        long eh = NativeOpus.encoderOpen(16000, 24000, 0);
        byte[] pk = new byte[1500];
        int pkLen = NativeOpus.encode(eh, new short[320], 320, pk);
        int[][] nativeDecodes = {{320, 0}, {-1, 0}, {Integer.MAX_VALUE, 0}, {160, 9}, {160, -1}};   // {samples, mode}
        for (int[] c : nativeDecodes) {
            short[] out = guarded(160);
            int r = NativeOpus.decode(dh, pk, pkLen, out, c[0], c[1]);
            if (r >= 0 || !untouched(out, 0)) problems.add(fmt("native decode samples=%d mode=%d returned %d, guard %b", c[0], c[1], r, untouched(out, 0)));
        }
        int[] badLengths = {-1, pk.length + 1, Integer.MAX_VALUE, Integer.MIN_VALUE};
        for (int len : badLengths) {
            short[] out = guarded(320);
            int r = NativeOpus.decode(dh, pk, len, out, 320, 0);
            if (r >= 0 || !untouched(out, 0)) problems.add("native decode length=" + len + " returned " + r);
            if (NativeOpus.hasRedundancy(pk, len) != 0) problems.add("hasRedundancy length=" + len);
        }
        short[] small = guarded(160);
        if (NativeOpus.decode(dh, pk, pkLen, null, 160, 0) >= 0) problems.add("native decode null out");
        if (NativeOpus.decode(0, pk, pkLen, small, 160, 0) >= 0) problems.add("native decode no handle");
        if (NativeOpus.hasRedundancy(null, 10) != 0) problems.add("hasRedundancy null");
        byte[] outBytes = new byte[100];
        int[][] nativeEncodes = {{80, 160}, {320, -320}, {320, Integer.MAX_VALUE}, {6000, 5761}};   // {pcm length, samples}
        for (int[] c : nativeEncodes) {
            Arrays.fill(outBytes, (byte) 0x5A);
            int r = NativeOpus.encode(eh, new short[c[0]], c[1], outBytes);
            boolean clean = true;
            for (byte b : outBytes) clean &= b == 0x5A;
            if (r >= 0 || !clean) problems.add(fmt("native encode pcm=%d samples=%d returned %d", c[0], c[1], r));
        }
        if (NativeOpus.encode(eh, null, 320, outBytes) >= 0) problems.add("native encode null pcm");
        if (NativeOpus.encode(eh, new short[320], 320, null) >= 0) problems.add("native encode null out");
        byte[] tiny = new byte[3];
        int r = NativeOpus.encode(eh, new short[320], 320, tiny);
        if (r > tiny.length) problems.add("native encode wrote " + r + " bytes into 3");
        // 3. fuzzing: random calls straight to the native layer; the return never exceeds the request and nothing
        //    past what was written changes
        Random rng = new Random(20261203);
        int refused = 0, decoded = 0, violations = 0;
        int[] legal = {40, 80, 160, 320, 640, 960, 1920};
        for (int i = 0; i < fuzzCalls; i++) {
            byte[] data = new byte[rng.nextInt(1600)];
            rng.nextBytes(data);
            if (rng.nextInt(4) == 0 && pkLen > 0) System.arraycopy(pk, 0, data, 0, Math.min(pkLen, data.length));   // sometimes a real packet start
            int claimed = rng.nextInt(10) == 0 ? rng.nextInt() : data.length - rng.nextInt(data.length + 1);
            int arrayLen = rng.nextInt(2400);
            int samples = rng.nextInt(3) == 0 ? rng.nextInt() : legal[rng.nextInt(legal.length)];
            int mode = rng.nextInt(10) == 0 ? rng.nextInt(7) - 2 : rng.nextInt(3);
            short[] out = guarded(arrayLen);
            int got = NativeOpus.decode(dh, rng.nextInt(20) == 0 ? null : data, claimed, out, samples, mode);
            if (got < 0) refused++;
            else decoded++;
            if (got > 0 && (got > samples || got > arrayLen)) violations++;
            if (!untouched(out, Math.max(0, got))) violations++;
            if (i % 4 == 0) {
                NativeOpus.hasRedundancy(data, claimed);
                byte[] o = new byte[rng.nextInt(400)];
                short[] pcm = new short[rng.nextInt(2400)];
                int e = NativeOpus.encode(eh, pcm, rng.nextInt(3) == 0 ? rng.nextInt() : legal[rng.nextInt(legal.length)], o);
                if (e > o.length) violations++;
            }
        }
        NativeOpus.decoderClose(dh);
        NativeOpus.encoderClose(eh);
        if (violations > 0) problems.add(violations + " fuzz call(s) wrote past their result or returned too much");
        return new Verdict(fmt("codecsafety api_cases=%d fuzz_calls=%d fuzz_decoded=%d fuzz_refused=%d violations=%d problems=%s",
                apiCases.length, fuzzCalls, decoded, refused, violations, problems), problems.isEmpty());
    }

    /** States and the order of sound sources, in one log (the earbud suite). */
    static final class Order implements dev.overtooth.core.MicController.Listener, dev.overtooth.core.PcmSink {
        final List<String> log = new ArrayList<>();
        private dev.overtooth.core.MicFrame.Source lastAudio;

        @Override
        public synchronized void onState(dev.overtooth.core.MicController.State state, dev.overtooth.core.MicFrame.Source source, OvertoothError error) {
            log.add(state + "/" + source + (error == null ? "" : "/" + error));
            notifyAll();
        }

        @Override
        public synchronized void onPcm(short[] pcm, int count, dev.overtooth.core.MicFrame frame) {
            if (frame.source != lastAudio) {
                lastAudio = frame.source;
                log.add("AUDIO/" + frame.source);
                notifyAll();
            }
        }

        synchronized boolean await(String entry, int from, long millis) throws InterruptedException {
            long end = SystemClock.elapsedRealtime() + millis;
            while (indexOf(entry, from) < 0) {
                long left = end - SystemClock.elapsedRealtime();
                if (left <= 0) return false;
                wait(left);
            }
            return true;
        }

        synchronized int indexOf(String entry, int from) {
            for (int i = Math.max(0, from); i < log.size(); i++) if (log.get(i).equals(entry)) return i;
            return -1;
        }

        synchronized int lastIndexOf(String entry) {
            return log.lastIndexOf(entry);
        }

        synchronized String copy() {
            return log.toString();
        }
    }

    dev.overtooth.core.MicController earbudController(FakeEarbud earbud, boolean bridge, Order order) {
        dev.overtooth.core.DuplexSession.Options session = new dev.overtooth.core.DuplexSession.Options();
        session.connectTimeoutMs = 3000;
        session.reconnectTimeoutMs = 1500;
        session.firstBackoffMs = 100;
        session.maxBackoffMs = 300;
        session.minAttemptMs = 500;
        session.audioThreadSetup = () -> android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        dev.overtooth.core.MicController.Options control = new dev.overtooth.core.MicController.Options();
        control.retryEarbudMs = 300;
        control.bridgeWhileReconnecting = bridge;
        dev.overtooth.core.MicController c = new dev.overtooth.core.MicController(
                () -> new dev.overtooth.core.DuplexSession(earbud, dev.overtooth.sdk.internal.OpusFrameDecoder.FACTORY, session, dev.overtooth.core.Clock.SYSTEM),
                new dev.overtooth.sdk.internal.PhoneMicSource(context, 16000), control);
        c.addListener(order);
        c.addSink(order);
        return c;
    }

    Verdict earbud(int count) throws InterruptedException {
        List<String> failures = new ArrayList<>();
        // 1. plain starts
        for (int i = 0; i < count && failures.size() < 10; i++) {
            FakeEarbud earbud = new FakeEarbud();
            Order order = new Order();
            dev.overtooth.core.MicController c = earbudController(earbud, false, order);
            try {
                c.start();
                if (!order.await("ACTIVE/EARBUD", 0, 3000)) {
                    failures.add("start " + i + ": no ACTIVE/EARBUD " + order.copy());
                    continue;
                }
                int a = order.indexOf("AUDIO/EARBUD", 0), st = order.indexOf("ACTIVE/EARBUD", 0);
                if (a < 0 || a > st) failures.add("start " + i + ": ACTIVE before the earbud's sound " + order.copy());
            } finally {
                c.stop();
            }
        }
        // 2. lose the link, the phone takes over, the earbud returns
        int rounds = Math.max(5, count / 10);
        int switches = 0;
        for (boolean bridge : new boolean[]{false, true}) {
            for (int r = 0; r < rounds && failures.size() < 10; r++) {
                FakeEarbud earbud = new FakeEarbud();
                Order order = new Order();
                dev.overtooth.core.MicController c = earbudController(earbud, bridge, order);
                String tag = (bridge ? "bridge" : "no bridge") + " round " + r + ": ";
                try {
                    c.start();
                    if (!order.await("ACTIVE/EARBUD", 0, 3000)) {
                        failures.add(tag + "no ACTIVE/EARBUD " + order.copy());
                        continue;
                    }
                    int mark = order.lastIndexOf("ACTIVE/EARBUD");
                    earbud.failNext.set(1000);
                    earbud.cut();
                    if (!order.await("ACTIVE/PHONE/LINK_LOST", mark, 6000)) {
                        failures.add(tag + "the phone did not take over " + order.copy());
                        continue;
                    }
                    int phoneActive = order.indexOf("ACTIVE/PHONE/LINK_LOST", mark);
                    int phoneAudio = order.indexOf("AUDIO/PHONE", mark);
                    if (phoneAudio < 0 || phoneAudio > phoneActive) failures.add(tag + "ACTIVE/PHONE before the phone's sound " + order.copy());
                    earbud.failNext.set(0);
                    if (!order.await("ACTIVE/EARBUD", phoneActive, 8000)) {
                        failures.add(tag + "the earbud did not return " + order.copy());
                        continue;
                    }
                    int back = order.indexOf("ACTIVE/EARBUD", phoneActive);
                    int backAudio = order.indexOf("AUDIO/EARBUD", phoneActive);
                    if (backAudio < 0 || backAudio > back) failures.add(tag + "ACTIVE/EARBUD before the earbud's sound " + order.copy());
                    Thread.sleep(300);
                    if (order.lastIndexOf("AUDIO/PHONE") > backAudio) failures.add(tag + "phone sound after the earbud's first block " + order.copy());
                    switches++;
                } finally {
                    c.stop();
                }
            }
        }
        int sdkLeft = sdkThreadsAfter(3000);
        int recording = activeRecordingsAfter(1000);
        if (sdkLeft != 0) failures.add(sdkLeft + " SDK thread(s) left");
        if (recording != 0) failures.add(recording + " recording(s) left");
        for (String f : failures) Log.w(TAG, "FAIL earbud " + f);
        return new Verdict(fmt("earbud starts=%d switch_rounds=%d (each with and without the bridge) completed_switches=%d failures=%d sdk_threads_left=%d active_recordings=%d first_failures=%s",
                count, rounds, switches, failures.size(), sdkLeft, recording, failures.subList(0, Math.min(3, failures.size()))), failures.isEmpty());
    }

    /** Live threads other than Android's binder pool, which grows on demand and is not the app's (QA note on ce8cc99). */
    static int threadsWithoutBinder() {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.isAlive() && !t.getName().startsWith("binder:")) n++;
        return n;
    }

    /** A call whose outcome is checked. */
    interface Call {
        void run() throws Exception;
    }

    /** @return null if the call threw {@code wanted} (or, with wanted null, threw nothing); otherwise what went wrong */
    static String expect(String name, Class<? extends Throwable> wanted, Call call) {
        try {
            call.run();
            return wanted == null ? null : name + ": no exception (wanted " + wanted.getSimpleName() + ")";
        } catch (Throwable t) {
            if (wanted != null && wanted.isInstance(t)) return null;
            return name + ": " + t.getClass().getSimpleName() + " " + t.getMessage() + (wanted == null ? "" : " (wanted " + wanted.getSimpleName() + ")");
        }
    }

    static MicOptions with(java.util.function.Consumer<MicOptions> change) {
        MicOptions o = new MicOptions();
        o.fallback = FallbackMode.NONE;
        change.accept(o);
        return o;
    }

    static final class Case {
        final String name;
        final java.util.function.Consumer<MicOptions> change;

        Case(String name, java.util.function.Consumer<MicOptions> change) {
            this.name = name;
            this.change = change;
        }
    }

    Verdict apiSafety() {
        Overtooth ot = Overtooth.get(context);
        List<String> problems = new ArrayList<>();
        int cases = 0;
        Class<IllegalArgumentException> iae = IllegalArgumentException.class;
        Case[] options = {
                new Case("maxBufferMs=NaN", o -> o.maxBufferMs = Double.NaN),
                new Case("coverage=NaN", o -> o.coverage = Double.NaN),
                new Case("maxBufferMs=+Inf", o -> o.maxBufferMs = Double.POSITIVE_INFINITY),
                new Case("coverage=-Inf", o -> o.coverage = Double.NEGATIVE_INFINITY),
                new Case("maxBufferMs=19.9", o -> o.maxBufferMs = 19.9),
                new Case("connectTimeoutMs=Long.MAX", o -> { o.connectTimeoutMs = Long.MAX_VALUE; o.approvalTimeoutMs = Long.MAX_VALUE; }),
                new Case("retryEarbudMs=Long.MAX", o -> o.retryEarbudMs = Long.MAX_VALUE),
                new Case("reconnectTimeoutMs=-1", o -> o.reconnectTimeoutMs = -1),
                new Case("sampleRate=44100", o -> o.sampleRate = 44100),
        };
        for (Case c : options) {
            String r = expect(c.name, iae, () -> ot.openMicrophone(null, with(c.change)).close());
            cases++;
            if (r != null) problems.add(r);
        }
        String r = expect("edges 20/0.90 and 500/0.999", null, () -> {
            ot.openMicrophone(null, with(o -> { o.maxBufferMs = 20; o.coverage = 0.90; })).close();
            ot.openMicrophone(null, with(o -> { o.maxBufferMs = 500; o.coverage = 0.999; })).close();
        });
        cases++;
        if (r != null) problems.add(r);
        r = expect("Overtooth.get(null)", iae, () -> Overtooth.get(null));
        cases++;
        if (r != null) problems.add(r);
        OvertoothMic mic = ot.openMicrophone(null, with(o -> { }));
        try {
            int[] sizes = {Integer.MAX_VALUE, 100_000_000, 60_001, 60_000, -5};
            boolean[] refused = {true, true, true, false, false};
            for (int i = 0; i < sizes.length; i++) {
                int size = sizes[i];
                r = expect("openStream(" + size + ")", refused[i] ? iae : null, () -> mic.openStream(size).close());
                cases++;
                if (r != null) problems.add(r);
            }
            try (dev.overtooth.sdk.MicStream st = mic.openStream(100)) {
                Class<IndexOutOfBoundsException> ioobe = IndexOutOfBoundsException.class;
                String[] names = {"read(null)", "read(offset -1)", "read(length -1)", "read(past the end)", "read(offset MAX)", "read(length 0)"};
                short[][] arrays = {null, new short[10], new short[10], new short[10], new short[10], new short[10]};
                int[] offsets = {0, -1, 0, 6, Integer.MAX_VALUE, 0};
                int[] lengths = {10, 5, -1, 5, 2, 0};
                List<Class<? extends Throwable>> wanted = Arrays.asList(NullPointerException.class, ioobe, ioobe, ioobe, ioobe, null);
                for (int i = 0; i < names.length; i++) {
                    short[] a = arrays[i];
                    int off = offsets[i], len = lengths[i];
                    r = expect(names[i], wanted.get(i), () -> st.read(a, off, len, 0));
                    cases++;
                    if (r != null) problems.add(r);
                }
            }
        } finally {
            mic.close();
        }
        return new Verdict(fmt("apisafety cases=%d problems=%s", cases, problems), problems.isEmpty());
    }

    static java.util.Set<String> threadNames() {
        java.util.Set<String> names = new java.util.TreeSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.isAlive()) names.add(t.getName());
        return names;
    }

    static int fileDescriptors() {
        String[] fds = new File("/proc/self/fd").list();
        return fds == null ? -1 : fds.length;
    }

    static long javaHeapAfterGc() throws InterruptedException {
        Runtime rt = Runtime.getRuntime();
        for (int i = 0; i < 3; i++) {
            System.gc();
            System.runFinalization();
            Thread.sleep(50);
        }
        return rt.totalMemory() - rt.freeMemory();
    }

    Verdict leaks(int count) throws InterruptedException {
        // warm up: the first cycles load classes and audio services once
        for (int i = 0; i < 5; i++) {
            Watched w = phoneMic();
            w.mic.start();
            w.settled.await(3, TimeUnit.SECONDS);
            w.stopMs();
        }
        sdkThreadsAfter(2000);
        int threads0 = threadsWithoutBinder(), fd0 = fileDescriptors();
        java.util.Set<String> names0 = threadNames();
        long heap0 = javaHeapAfterGc(), native0 = Debug.getNativeHeapAllocatedSize();
        for (int i = 0; i < count; i++) {
            Watched w = phoneMic();
            w.mic.start();
            w.settled.await(3, TimeUnit.SECONDS);
            w.audio.await(200, TimeUnit.MILLISECONDS);
            w.stopMs();
        }
        int sdkLeft = sdkThreadsAfter(3000);
        int recording = activeRecordingsAfter(1000);
        int threads1 = threadsWithoutBinder(), fd1 = fileDescriptors();
        java.util.Set<String> added = threadNames();
        added.removeAll(names0);
        if (!added.isEmpty()) Log.i(TAG, "threads that appeared during the cycles: " + added);
        long heap1 = javaHeapAfterGc(), native1 = Debug.getNativeHeapAllocatedSize();
        // the native codec: create, use and close many times
        long codec0 = Debug.getNativeHeapAllocatedSize();
        short[] pcm = new short[160];
        short[] out = new short[160];
        for (int i = 0; i < 10000; i++) {
            OpusCodec.Encoder e = new OpusCodec.Encoder(16000, 24000, false);
            OpusCodec.Decoder d = new OpusCodec.Decoder(16000);
            byte[] packet = e.encode(pcm, 160);
            d.decode(packet, out, 160);
            d.decode(null, out, 160);
            e.close();
            d.close();
        }
        javaHeapAfterGc();
        long codec1 = Debug.getNativeHeapAllocatedSize();
        long mb = 1024 * 1024;
        boolean passed = sdkLeft == 0 && recording == 0 && threads1 - threads0 <= 3 && fd1 - fd0 <= 5
                && heap1 - heap0 < 2 * mb && native1 - native0 < 2 * mb && codec1 - codec0 < 2 * mb;
        return new Verdict(fmt("leaks cycles=%d sdk_threads_left=%d active_recordings=%d threads_without_binder %d->%d (new: " + added + ") fds %d->%d "
                        + "java_heap_kb %d->%d native_heap_kb %d->%d opus_10000_native_heap_kb %d->%d",
                count, sdkLeft, recording, threads0, threads1, fd0, fd1, heap0 / 1024, heap1 / 1024, native0 / 1024, native1 / 1024,
                codec0 / 1024, codec1 / 1024), passed);
    }
}
