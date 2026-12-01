package dev.overtooth.otdhost;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Overtooth Duplex host, phone side, measurement build (Phase 3).
 *
 * Opens the OTD microphone service of a paired device over RFCOMM (the one classic-Bluetooth channel
 * an ordinary app may open), asks for the microphone and records what arrives. The phone's own music
 * player keeps streaming A2DP to the same device meanwhile; that is the point of the experiment.
 *
 * With --ez play true it decodes the frames (platform Opus decoder) and plays them from the phone's
 * own loudspeaker through a jitter buffer, and works out how old each sound is when it comes out.
 * The jitter buffer is adaptive by default (--ez adaptive false gives the fixed one, --ei hold N).
 * If the link drops, it reconnects and carries on until the time is up.
 *
 *   adb shell am start -n dev.overtooth.otdhost/.Main --ez auto true --ei seconds 60 --ei codec 1 --ez play true
 * Results land in the app's external files directory as otd-*.json and otd-*.bin.
 */
public class Main extends Activity {
    static final UUID OTD = UUID.fromString("0f7e0001-4f54-4455-504c-455800000000");
    static final int HELLO = 0x01, START = 0x02, STOP = 0x03, PING = 0x04, PONG = 0x05, AUDIO = 0x10;

    TextView log;
    volatile boolean running;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);    // long runs: do not let the phone doze
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 48, 32, 32);
        TextView title = new TextView(this);
        title.setText("OTD Host Diagnostics");
        title.setTextSize(20);
        Button go = new Button(this);
        go.setText("Measure the OTD microphone link");
        Button tone = new Button(this);
        tone.setText("Test Android speaker");
        log = new TextView(this);
        log.setTextSize(13);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);
        root.addView(title);
        root.addView(tone);
        root.addView(go);
        root.addView(scroll);
        setContentView(root);

        go.setOnClickListener(v -> start());
        tone.setOnClickListener(v -> startSpeakerTest());
        if (getIntent().getBooleanExtra("speaker_test", false)) {
            startSpeakerTest();
        } else if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"}, 1);
        } else if (getIntent().getBooleanExtra("auto", false)) {
            start();
        }
    }

    void say(final String line) {
        android.util.Log.i("OTD", line);
        runOnUiThread(() -> {
            if (log.length() > 20000) log.setText("");
            log.append(line + "\n");
        });
    }

    void start() {
        if (running) return;
        running = true;
        new Thread(() -> {
            try {
                measure();
            } catch (Throwable error) {
                say("FAILED: " + android.util.Log.getStackTraceString(error));
            }
            running = false;
        }).start();
    }

    static AudioDeviceInfo builtInSpeaker(AudioManager manager) {
        AudioDeviceInfo speaker = null;
        for (AudioDeviceInfo device : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) speaker = device;
        }
        return speaker;
    }

    void startSpeakerTest() {
        if (running) return;
        running = true;
        new Thread(() -> {
            final int sampleRate = 48000;
            try {
                AudioManager manager = (AudioManager) getSystemService(AUDIO_SERVICE);
                TrackOutput output = new TrackOutput(sampleRate, AudioAttributes.USAGE_MEDIA,
                        sampleRate * 20 / 1000, sampleRate * 10 / 1000, builtInSpeaker(manager));
                try {
                    short[] tone = new short[sampleRate * 3 / 4];
                    for (int i = 0; i < tone.length; i++) {
                        double fade = Math.min(1.0, Math.min(i, tone.length - 1 - i) / 960.0);
                        tone[i] = (short) Math.round(8192 * fade * Math.sin(2 * Math.PI * 880 * i / sampleRate));
                    }
                    long deadline = SystemClock.elapsedRealtime() + 2500;
                    int offset = 0;
                    while (offset < tone.length && SystemClock.elapsedRealtime() < deadline) {
                        int taken = output.write(tone, offset, tone.length - offset);
                        if (taken < 0) break;
                        offset += taken;
                        if (offset < tone.length) Thread.sleep(5);
                    }
                    while (output.head() < offset && SystemClock.elapsedRealtime() < deadline) Thread.sleep(5);
                    say("speaker test: " + output.diagnostics());
                } finally {
                    output.close();
                }
            } catch (Exception error) {
                say("speaker test failed: " + error.getClass().getSimpleName());
            } finally {
                running = false;
            }
        }).start();
    }

    static byte[] packet(int type, String json) {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(2 + 8 + body.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) (8 + body.length));           // RFCOMM is a byte stream: length first
        b.put((byte) type).put((byte) 0).putShort((short) 0).putInt(0).put(body);
        return b.array();
    }

    /** One length-prefixed OTD packet. Returns the 8-byte header followed by the payload. */
    static byte[] read(DataInputStream in) throws IOException {
        int low = in.readUnsignedByte(), high = in.readUnsignedByte();
        byte[] data = new byte[low | (high << 8)];
        in.readFully(data);
        return data;
    }

    static double percentile(double[] sorted, double p) {
        return sorted.length == 0 ? 0 : sorted[Math.min(sorted.length - 1, (int) (sorted.length * p))];
    }

    static int ahead(int a, int b) {                      // how far sequence number a is ahead of b, signed, 16-bit wrap
        return (short) (a - b);
    }

    /**
     * Decodes and plays frames one per frame period.
     *
     * Fixed mode: frame k is due `hold` ms after the first frame arrived, plus k frame periods.
     * Adaptive mode: the same clock, but how long audio is held back follows the link. For every packet we know when
     * it would have arrived on a perfect link (the earbud's sample clock, lined up on the quickest packets seen) and
     * how much later it really came. The hold is set to cover all but a small share (`pct`) of the recent packets,
     * plus a little. To hold more, a frame of silence is played; to hold less, a frame is dropped. A frame that still
     * misses its turn is replaced by silence and thrown away when it arrives: playback never waits and never replays.
     */
    /** Where decoded sound goes. Two ways to reach the same loudspeaker, to compare their delay. */
    abstract class Output {
        String describe = "";
        abstract int write(short[] samples);             // never waits; returns samples taken
        abstract long head();                            // samples the device has consumed
        abstract boolean stamp(long[] positionAndNanos); // a position and the monotonic time it reached the output
        abstract void close();
        int underruns() { return 0; }                    // times the device ran out of sound, if it can tell
        JSONObject diagnostics() throws JSONException { return null; }
    }

    class TrackOutput extends Output {
        final AudioTrack track;
        final AudioTimestamp ts = new AudioTimestamp();
        final AudioManager manager;
        final Integer preferredType;
        final Boolean preferredAccepted;
        final JSONArray routedTypes = new JSONArray();
        long framesOffered, framesWritten, lastRouteCheckNs;
        int zeroWrites, writeErrors, lastWriteError;
        Integer lastRouteType;

        TrackOutput(int rate, int usage, int bufferFrames, int startFrames, AudioDeviceInfo speaker) {
            manager = (AudioManager) getSystemService(AUDIO_SERVICE);
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(min, rate / 1000 * 2 * 120))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
            preferredType = speaker == null ? null : speaker.getType();
            preferredAccepted = speaker == null ? null : track.setPreferredDevice(speaker);
            // By default a streaming track waits until its whole buffer is full before it makes a sound, and then stays
            // that full: every millisecond of buffer is a millisecond of delay. Start early, keep it short.
            track.setBufferSizeInFrames(bufferFrames);
            if (Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(startFrames);
            describe = "AudioTrack, buffer " + track.getBufferSizeInFrames() * 1000 / rate + " ms, low-latency granted "
                    + (track.getPerformanceMode() == AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
            track.play();
        }

        int write(short[] samples) {
            return write(samples, 0, samples.length);
        }

        int write(short[] samples, int start, int count) {
            int taken = track.write(samples, start, count, AudioTrack.WRITE_NON_BLOCKING);
            framesOffered += count;
            if (taken > 0) {
                framesWritten += taken;
            } else if (taken == 0) {
                zeroWrites++;
            } else {
                writeErrors++;
                lastWriteError = taken;
            }
            return taken;
        }

        private Integer observeRoute() {
            AudioDeviceInfo device = track.getRoutedDevice();
            Integer type = device == null ? null : device.getType();
            if (!java.util.Objects.equals(type, lastRouteType)) {
                routedTypes.put(type == null ? JSONObject.NULL : type);
                lastRouteType = type;
            }
            return type;
        }

        JSONObject diagnostics() throws JSONException {
            Integer routed = observeRoute();
            return new JSONObject()
                    .put("audio_session_id", track.getAudioSessionId())
                    .put("requested_device_type", preferredType == null ? JSONObject.NULL : preferredType)
                    .put("request_accepted", preferredAccepted == null ? JSONObject.NULL : preferredAccepted)
                    .put("routed_device_type", routed == null ? JSONObject.NULL : routed)
                    .put("routed_device_types_seen", routedTypes)
                    .put("media_volume", manager.getStreamVolume(AudioManager.STREAM_MUSIC))
                    .put("media_volume_max", manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                    .put("media_muted", manager.isStreamMute(AudioManager.STREAM_MUSIC))
                    .put("audio_mode", manager.getMode())
                    .put("track_state", track.getState())
                    .put("play_state", track.getPlayState())
                    .put("frames_offered", framesOffered)
                    .put("frames_written", framesWritten)
                    .put("playback_head_frames", head())
                    .put("zero_writes", zeroWrites)
                    .put("write_errors", writeErrors)
                    .put("last_write_error", writeErrors == 0 ? JSONObject.NULL : lastWriteError);
        }

        long head() {
            return track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
        }

        int underruns() {
            return track.getUnderrunCount();
        }

        boolean stamp(long[] out) {
            long now = SystemClock.elapsedRealtimeNanos();
            if (now - lastRouteCheckNs >= 1000000000L) {
                lastRouteCheckNs = now;
                observeRoute();
            }
            if (!track.getTimestamp(ts)) return false;
            out[0] = ts.framePosition;
            out[1] = ts.nanoTime;
            return true;
        }

        void close() {
            track.stop();
            track.release();
        }
    }

    class AAudioOutput extends Output {
        final long handle;

        AAudioOutput(int rate, int usage, int bufferFrames, AudioDeviceInfo speaker) {
            handle = Native.open(speaker == null ? 0 : speaker.getId(), rate, bufferFrames, usage);
            if (handle == 0) throw new IllegalStateException("AAudio stream did not open");
            describe = "AAudio, burst " + Native.info(handle, 0) + " frames, buffer " + Native.info(handle, 1) + " of "
                    + Native.info(handle, 2) + " frames, rate " + Native.info(handle, 4) + ", device " + Native.info(handle, 5);
        }

        int write(short[] samples) {
            return Native.write(handle, samples, samples.length);
        }

        long head() {
            return Native.framesRead(handle);
        }

        boolean stamp(long[] out) {
            return Native.timestamp(handle, out) == 1;
        }

        void close() {
            describe += ", underruns " + Native.info(handle, 3);
            Native.close(handle);
        }
    }

    class Player extends Thread {
        final int frameMs, rate, usage, queueMs;
        final boolean adaptive;
        final float gain;
        final ConcurrentHashMap<Integer, byte[]> frames = new ConcurrentHashMap<>();
        volatile int firstSeq = -1, playSeq;
        volatile long nextDueNs;
        volatile boolean stop;
        final int pctPermille;
        final double[] recent = new double[1024];             // how late the last packets were, ms (ring)
        int recentCount;
        double bestLatMs = 1e18;                              // the quickest packet so far: "on time" means this
        volatile double holdNowMs, targetMs = -1;
        long lastSample, lastArrivalNs;
        long firstSample;
        int holdMs;
        int played, concealed, stallSlots, skipped, trimmed, lateDropped, grown, shrunk, bufferFrames, overflowFrames;
        long writtenFrames;
        int outRate = 48000;
        String route = "?", outputText = "";
        JSONObject audioOutput;
        boolean aaudio;
        final int cap;
        final long[] tsFramePos, tsNano;
        final double[] tsPending;
        int tsCount;
        final long[] blockPos;
        final double[] blockSource;
        int blocks;
        final java.util.ArrayDeque<Double> fed = new java.util.ArrayDeque<>();   // source sample of each frame inside the decoder
        final ArrayList<double[]> holdTrace = new ArrayList<>();       // (seconds since start, frames waiting when played)

        Player(int frameMs, int holdMs, int rate, float gain, int usage, int queueMs, boolean adaptive, int seconds, int pct) {
            this.pctPermille = pct;
            this.frameMs = frameMs;
            this.holdMs = holdMs;
            this.rate = rate;
            this.gain = gain;
            this.usage = usage;
            this.queueMs = queueMs;
            this.adaptive = adaptive;
            cap = seconds * 5 + 400;
            tsFramePos = new long[cap];
            tsNano = new long[cap];
            tsPending = new double[cap];
            blockPos = new long[seconds * 1000 / frameMs + 2000];
            blockSource = new double[blockPos.length];
        }

        void offer(int seq, long sample, byte[] frame, long arrivalNs) {
            if (firstSeq < 0) {
                firstSample = sample - (long) seq * frameMs * rate / 1000;      // sample number of sequence 0
                playSeq = seq;
                nextDueNs = arrivalNs + holdMs * 1000000L;
                firstSeq = seq;
            }
            double lat = arrivalNs / 1e6 - sample * 1000.0 / rate;              // arrival against the earbud's clock
            bestLatMs = Math.min(bestLatMs + 0.0005, lat);                      // creeps up 0.5 ms per 1000 packets: follows clock drift
            recent[recentCount++ & 1023] = lat - bestLatMs;
            int d = ahead(seq, playSeq);
            // when this frame is due to play, minus when it would have arrived on a perfect link = the hold in force
            holdNowMs = (nextDueNs + (long) d * frameMs * 1000000L) / 1e6 - (sample * 1000.0 / rate + bestLatMs);
            if (d < 0) {                                  // its turn has passed: it was already replaced by silence
                lateDropped++;
                return;
            }
            frames.put(seq, frame);
        }

        void wrote(double sourceSample, int offered, int taken) {
            if (blocks < blockPos.length) {
                blockPos[blocks] = writtenFrames;
                blockSource[blocks++] = sourceSample;
            }
            writtenFrames += Math.max(taken, 0);
            overflowFrames += offered - Math.max(taken, 0);
        }

        void finishOutput(Output output) {
            try {
                audioOutput = output.diagnostics();
                if (audioOutput != null) say("audio output: " + audioOutput);
            } catch (Exception error) {
                say("audio output diagnostics failed: " + error.getClass().getSimpleName());
            } finally {
                output.close();
            }
        }

        /** Which source sample (earbud clock) sits at this position of the output stream. */
        double sourceAt(long framePos) {
            int lo = 0, hi = blocks - 1;
            while (lo < hi) {
                int mid = (lo + hi + 1) / 2;
                if (blockPos[mid] <= framePos) lo = mid; else hi = mid - 1;
            }
            return blockSource[lo] + (framePos - blockPos[lo]) * (double) rate / outRate;
        }

        @Override
        public void run() {
            try {
                play();
            } catch (Throwable error) {
                say("player FAILED: " + android.util.Log.getStackTraceString(error));
            }
        }

        void play() throws Exception {
            // ask for audio-thread scheduling: an ordinary thread was woken late often enough to cost about 1% of the frames
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            MediaFormat format = MediaFormat.createAudioFormat("audio/opus", 48000, 1);
            ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
            head.put("OpusHead".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).put((byte) 1)
                    .putShort((short) 312).putInt(rate).putShort((short) 0).put((byte) 0);
            head.flip();
            format.setByteBuffer("csd-0", head);
            format.setByteBuffer("csd-1", (ByteBuffer) ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(6500000L).flip());
            format.setByteBuffer("csd-2", (ByteBuffer) ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(80000000L).flip());
            MediaCodec codec = MediaCodec.createDecoderByType("audio/opus");
            codec.configure(format, null, null, 0);
            codec.start();

            int perFrame = outRate / 1000 * frameMs;
            // The music is going out over Bluetooth to the same device. Send this to the phone's own loudspeaker instead.
            AudioManager manager = (AudioManager) getSystemService(AUDIO_SERVICE);
            AudioDeviceInfo speaker = builtInSpeaker(manager);
            int wantFrames = perFrame + outRate / 1000 * queueMs;
            Output track = aaudio && Native.AVAILABLE
                    ? new AAudioOutput(outRate, usage, wantFrames, getIntent().getBooleanExtra("aadev", true) ? speaker : null)
                    : new TrackOutput(outRate, usage, wantFrames, Math.min(perFrame, outRate / 1000 * 10), speaker);
            outputText = track.describe;
            say("output: " + track.describe);

            while (firstSeq < 0 && !stop) Thread.sleep(2);
            long frameNs = frameMs * 1000000L, began = SystemClock.elapsedRealtimeNanos(), windowEnd = began + 1500000000L;
            // the play position is only reported in steps of a few milliseconds, so leave half a frame of slack
            long queueLimit = (long) outRate / 1000 * queueMs + perFrame / 2;
            short[] quiet = new short[perFrame];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long[] stampOut = new long[2];
            long lastStamp = 0;
            int growNow = 0;
            final double safetyMs = 4;
            while (!stop) {
                long due = nextDueNs, now = SystemClock.elapsedRealtimeNanos();
                if (due > now) Thread.sleep((due - now) / 1000000L, (int) ((due - now) % 1000000L));
                now = SystemClock.elapsedRealtimeNanos();

                if (adaptive && now >= windowEnd && recentCount >= 100) {
                    windowEnd = now + 500000000L;
                    int have = Math.min(recentCount, recent.length);
                    double[] sortedLate = Arrays.copyOf(recent, have);
                    Arrays.sort(sortedLate);
                    targetMs = Math.min(250, sortedLate[Math.min(have - 1, (int) ((long) have * pctPermille / 1000))] + safetyMs);
                    double excess = holdNowMs - targetMs;
                    if (excess < -frameMs / 2.0) {            // too little in hand: hold more, at once
                        growNow += (int) Math.min(8, Math.round(-excess / frameMs));
                    } else if (excess > frameMs * 1.5) {      // more than needed: give one frame back per half second
                        frames.remove(playSeq);
                        playSeq = (playSeq + 1) & 0xFFFF;
                        shrunk++;
                    }
                    holdTrace.add(new double[]{(now - began) / 1e9, Math.round(holdNowMs), Math.round(targetMs)});
                }

                byte[] frame = null;
                double source = firstSample + (double) playSeq * frameMs * rate / 1000;
                if (now - due > Math.max(frameNs * 3 / 2, 25000000L)) {                // this thread is behind: drop the slot rather than pile up
                    frames.remove(playSeq);
                    playSeq = (playSeq + 1) & 0xFFFF;
                    skipped++;
                } else if (growNow > 0) {                         // hold one frame more: a frame of silence, nothing consumed
                    growNow--;
                    grown++;
                    wrote(source, quiet.length, track.write(quiet));
                } else if ((frame = frames.remove(playSeq)) != null) {
                    played++;
                    int in = codec.dequeueInputBuffer(5000);
                    if (in >= 0) {
                        codec.getInputBuffer(in).put(frame);
                        codec.queueInputBuffer(in, 0, frame.length, (long) (source * 1e6 / rate), 0);
                        fed.add(source);
                    }
                    playSeq = (playSeq + 1) & 0xFFFF;
                } else {
                    // Not here when its turn came: silence now, and it is thrown away if it turns up later.
                    wrote(source, quiet.length, track.write(quiet));
                    concealed++;
                    playSeq = (playSeq + 1) & 0xFFFF;
                }
                nextDueNs = due + frameNs;

                for (int out; (out = codec.dequeueOutputBuffer(info, frame == null ? 0 : 3000)) != MediaCodec.INFO_TRY_AGAIN_LATER; ) {
                    if (out >= 0) {
                        ByteBuffer pcm = codec.getOutputBuffer(out).order(ByteOrder.nativeOrder());
                        short[] samples = new short[info.size / 2];
                        pcm.asShortBuffer().get(samples);
                        for (int i = 0; i < samples.length; i++) samples[i] = (short) (samples[i] * gain);
                        // Whatever waits in the output queue is delay. If too much waits, this block is not added:
                        // one short hole is better than carrying the extra delay for the rest of the call.
                        // One block comes out for each frame that went in, in order. (The decoder's own time stamps cannot be
                        // used for this: after a skipped frame it counts on from where it was, and the error adds up.)
                        Double fedSource = fed.poll();
                        // What comes out for a frame is the sound from 6.5 ms earlier (Opus look-ahead): label it as that older sound,
                        // so the delay figure includes it.
                        double from = (fedSource == null ? info.presentationTimeUs * (double) rate / 1e6 : fedSource) - 0.0065 * rate;
                        long waiting = writtenFrames - track.head();
                        if (waiting > queueLimit) {
                            trimmed++;
                        } else {
                            wrote(from, samples.length,
                                    track.write(samples));
                        }
                        codec.releaseOutputBuffer(out, false);
                    }
                }
                now = SystemClock.elapsedRealtimeNanos();
                if (now - lastStamp > 250000000L && tsCount < cap && track.stamp(stampOut)) {
                    lastStamp = now;
                    tsFramePos[tsCount] = stampOut[0];
                    tsPending[tsCount] = (writtenFrames - stampOut[0]) * 1000.0 / outRate - (System.nanoTime() - stampOut[1]) / 1e6;
                    // the output's time stamps use the monotonic clock; shift onto the clock everything else here uses
                    tsNano[tsCount++] = stampOut[1] + (SystemClock.elapsedRealtimeNanos() - System.nanoTime());
                }
            }
            route = speaker == null ? "default" : speaker.getProductName() + " (type " + speaker.getType() + ")";
            finishOutput(track);
            outputText = track.describe;
            codec.stop();
            codec.release();
        }
    }

    void measure() throws Exception {
        final int seconds = getIntent().getIntExtra("seconds", 30);
        final int codecIndex = getIntent().getIntExtra("codec", 0);
        final boolean play = getIntent().getBooleanExtra("play", false);
        final boolean adaptive = getIntent().getBooleanExtra("adaptive", true);
        final int holdMs = getIntent().getIntExtra("hold", adaptive ? 40 : 60);
        final float gain = getIntent().getFloatExtra("gain", 0.5f);
        final int usage = getIntent().getIntExtra("usage", AudioAttributes.USAGE_MEDIA);
        final int queueMs = getIntent().getIntExtra("queue", 10);
        final int pct = getIntent().getIntExtra("pct", 995);
        final int engine = getIntent().getIntExtra("engine", 2);          // 2 = libopus + PLC/FEC + resampling, 1 = Phase 3
        final boolean plc = getIntent().getBooleanExtra("plc", true);
        final boolean detail = getIntent().getBooleanExtra("detail", true); // false = no per-packet records, no frame file
        final String wanted = getIntent().getStringExtra("name") == null ? "Overtooth" : getIntent().getStringExtra("name");

        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        BluetoothDevice target = null;
        for (BluetoothDevice d : adapter.getBondedDevices()) {
            String name = d.getName();
            if (name != null && name.contains(wanted)) target = d;
        }
        if (target == null) {
            say("No paired device with \"" + wanted + "\" in its name. Pair it in Bluetooth settings first.");
            return;
        }

        String stamp = String.valueOf(System.currentTimeMillis() / 1000);
        File dir = getExternalFilesDir(null);
        FileOutputStream frames = new FileOutputStream(new File(dir, "otd-" + stamp + ".bin"));
        int max = seconds * 210 + 2000;                       // room for 5 ms frames
        int[] seq = new int[max];
        long[] sampleTime = new long[max];
        double[] arrival = new double[max];
        int[] session = new int[max];
        int n = 0, bytes = 0, sessions = 0, frameMs = 20, rate = 16000, received = 0, missingLive = 0, lastSeq = -1;
        long begin = SystemClock.elapsedRealtimeNanos(), end = begin + seconds * 1000000000L;
        long cpu0 = android.os.Process.getElapsedCpuTime();
        org.json.JSONObject chosen = null, parsed = null;
        org.json.JSONArray drops = new org.json.JSONArray(), allAges = new org.json.JSONArray(), allPings = new org.json.JSONArray();
        org.json.JSONArray controlTrace = new org.json.JSONArray();
        org.json.JSONArray playerStats = new org.json.JSONArray(), pendingAll = new org.json.JSONArray(), holdTrace = new org.json.JSONArray();
        double firstConnectMs = -1;
        long lostAt = 0;
        ArrayList<Double> ages = new ArrayList<>(), rtts = new ArrayList<>();
        String route = "?";
        // Battery: charge counter and current, once a second. Meaningful only with USB unplugged (see "plugged").
        final android.os.BatteryManager battery = (android.os.BatteryManager) getSystemService(BATTERY_SERVICE);
        org.json.JSONArray batteryTrace = new org.json.JSONArray();
        long nextBattery = 0;
        final boolean dumpPcm = getIntent().getBooleanExtra("pcm", false);

        while (SystemClock.elapsedRealtimeNanos() < end) {
            BluetoothSocket socket = null;
            Player player = null;
            int pongs = 0, pings = 0;
            long[] pingSent = new long[seconds + 8];
            double[] pingRtt = new double[seconds + 8], pingMid = new double[seconds + 8], pingPos = new double[seconds + 8];
            try {
                long t0 = SystemClock.elapsedRealtimeNanos();
                socket = target.createRfcommSocketToServiceRecord(OTD);
                socket.connect();
                double connectMs = (SystemClock.elapsedRealtimeNanos() - t0) / 1e6;
                if (firstConnectMs < 0) firstConnectMs = connectMs;
                final OutputStream out = socket.getOutputStream();
                DataInputStream in = new DataInputStream(socket.getInputStream());
                out.write(packet(HELLO, "{\"v\":0}"));
                byte[] hello = read(in);
                parsed = new org.json.JSONObject(new String(hello, 8, hello.length - 8, StandardCharsets.UTF_8));
                org.json.JSONArray codecs = parsed.getJSONArray("codecs");
                chosen = codecs.getJSONObject(Math.min(codecIndex, codecs.length() - 1));
                frameMs = chosen.getInt("frame_ms");
                rate = chosen.getInt("rate");
                out.write(packet(START, chosen.toString()));
                say(String.format(Locale.US, "session %d: channel open in %.0f ms, asked for %s", sessions, connectMs, chosen));
                if (play) {
                    int left = (int) ((end - SystemClock.elapsedRealtimeNanos()) / 1000000000L) + 5;
                    // the sender's look-ahead is part of the delay: 2.5 ms in Opus' low-delay mode, 6.5 ms otherwise
                    double lookahead = "lowdelay".equals(chosen.optString("app")) ? 2.5 : 6.5;
                    player = engine == 2 && Native.AVAILABLE
                            ? new Player2(this, frameMs, holdMs, rate, gain, usage, queueMs, left, pct, lookahead, plc,
                                    getIntent().getBooleanExtra("resample", true))
                            : new Player(frameMs, holdMs, rate, gain, usage, queueMs, adaptive, left, pct);
                    player.aaudio = getIntent().getBooleanExtra("aaudio", false);
                    if (dumpPcm && player instanceof Player2) {
                        ((Player2) player).pcmDump = new FileOutputStream(new File(dir, "otd-" + stamp + "-s" + sessions + ".pcm"));
                    }
                    if (player instanceof Player2) {
                        ((Player2) player).capMs = getIntent().getIntExtra("cap", 60);
                        ((Player2) player).queueTargetMs = getIntent().getIntExtra("qtarget", 4);
                    }
                    player.start();
                }
                boolean first = true;
                lastSeq = -1;
                long nextPing = SystemClock.elapsedRealtimeNanos() + 300000000L, nextReport = SystemClock.elapsedRealtimeNanos() + 10000000000L;
                while (SystemClock.elapsedRealtimeNanos() < end && n < max - 1) {
                    long now = SystemClock.elapsedRealtimeNanos();
                    if (now >= nextBattery && batteryTrace.length() < 20000) {
                        nextBattery = now + 1000000000L;
                        android.content.Intent sticky = registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
                        batteryTrace.put(new org.json.JSONArray().put(Math.round((now - begin) / 1e8) / 10.0)
                                .put(battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
                                .put(battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW))
                                .put(sticky == null ? -1 : sticky.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, -1))
                                .put(sticky == null ? -1 : sticky.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, -1)));
                    }
                    if (now >= nextPing && pings < pingSent.length) {
                        pingSent[pings] = now;
                        out.write(packet(PING, "{\"id\":" + pings + "}"));
                        pings++;
                        nextPing += 1000000000L;
                    }
                    byte[] p = read(in);
                    now = SystemClock.elapsedRealtimeNanos();
                    int type = p[0] & 0xFF;
                    if (type == PONG) {
                        org.json.JSONObject pong = new org.json.JSONObject(new String(p, 8, p.length - 8, StandardCharsets.UTF_8));
                        int id = pong.getInt("id");
                        if (!pong.isNull("pos") && pongs < pingRtt.length) {
                            pingRtt[pongs] = (now - pingSent[id]) / 1e6;
                            pingMid[pongs] = ((now + pingSent[id]) / 2 - begin) / 1e6;
                            pingPos[pongs] = pong.getDouble("pos");
                            rtts.add(pingRtt[pongs]);
                            pongs++;
                        }
                        continue;
                    }
                    if (type != AUDIO) continue;
                    if (first) {
                        if (lostAt != 0) {                        // how long the microphone was gone, as heard
                            double gone = (now - lostAt) / 1e6;
                            drops.put(new org.json.JSONObject().put("at_s", (lostAt - begin) / 1e9).put("audio_back_after_ms", gone));
                            say(String.format(Locale.US, "audio back %.0f ms after the link was lost", gone));
                            lostAt = 0;
                        }
                    }
                    ByteBuffer h = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN);
                    int seqNow = h.getShort(2) & 0xFFFF;
                    long sampleNow = h.getInt(4) & 0xFFFFFFFFL;
                    int size = p.length - 8;
                    if (!first && lastSeq >= 0) {
                        int step = (seqNow - lastSeq) & 0xFFFF;
                        if (step > 1 && step < 0x8000) missingLive += step - 1;
                    }
                    lastSeq = seqNow;
                    if (detail) {
                        seq[n] = seqNow;
                        sampleTime[n] = sampleNow;
                        arrival[n] = (now - begin) / 1e6;
                        session[n] = sessions;
                        frames.write(size & 0xFF);
                        frames.write(size >> 8);
                        frames.write(p, 8, size);                 // saved so a PC can decode and compare with what was sent
                        n++;
                    }
                    received++;
                    if (player != null) player.offer(seqNow, sampleNow, Arrays.copyOfRange(p, 8, p.length), now);
                    bytes += p.length + 2;
                    if (first && seqNow >= 0) first = false;
                    if (detail && now >= nextReport) {
                        nextReport += 10000000000L;
                        say(received + " packets" + (player == null ? "" : String.format(Locale.US,
                                ", played %d, silence %d, late %d, grown %d, shrunk %d, hold %.0f ms (target %.0f)",
                                player.played, player.concealed, player.lateDropped, player.grown, player.shrunk,
                                player.holdNowMs, player.targetMs)));
                    }
                }
                out.write(packet(STOP, ""));
            } catch (IOException lost) {
                if (lostAt == 0) lostAt = SystemClock.elapsedRealtimeNanos();
                say("link lost or not there yet: " + lost.getMessage());
                try { Thread.sleep(700); } catch (InterruptedException ignored) { }
            } finally {
                if (player != null) {
                    player.stop = true;
                    player.join(2000);
                    route = player.route;
                    // How old was each sound when it left the speaker? Line the two clocks up with the quickest nearby ping.
                    for (int i = 0; i < player.tsCount && pongs > 0; i++) {
                        if (player.tsFramePos[i] <= 0) continue;
                        double heardMs = (player.tsNano[i] - begin) / 1e6;
                        int quick = -1;
                        for (int k = 0; k < pongs; k++) {
                            if (Math.abs(pingMid[k] - heardMs) < 8000 && (quick < 0 || pingRtt[k] < pingRtt[quick])) quick = k;
                        }
                        if (quick < 0) continue;
                        double capturedMs = pingMid[quick] + (player.sourceAt(player.tsFramePos[i]) - pingPos[quick]) * 1000.0 / rate;
                        ages.add(heardMs - capturedMs);
                        allAges.put(new org.json.JSONArray().put(Math.round(heardMs) / 1000.0).put(Math.round((heardMs - capturedMs) * 10) / 10.0));
                        pendingAll.put(Math.round(player.tsPending[i] * 10) / 10.0);
                    }
                    if (player instanceof Player2) {
                        for (double[] c : ((Player2) player).control) {
                            controlTrace.put(new org.json.JSONArray().put(Math.round(c[0] * 10) / 10.0).put(Math.round(c[1] * 10) / 10.0)
                                    .put(Math.round(c[2] * 10) / 10.0).put(Math.round(c[3])).put(Math.round(c[4] * 10) / 10.0).put(Math.round(c[5] * 10) / 10.0).put(Math.round(c[6])));
                        }
                    }
                    for (double[] h : player.holdTrace) holdTrace.put(new org.json.JSONArray().put(Math.round(h[0] * 10) / 10.0).put(h[1]).put(h[2]));
                    playerStats.put(new org.json.JSONObject().put("played", player.played).put("concealed", player.concealed)
                            .put("stall_slots", player.stallSlots).put("late_dropped", player.lateDropped)
                            .put("skipped", player.skipped).put("trimmed", player.trimmed).put("grown", player.grown)
                            .put("shrunk", player.shrunk).put("overflow_ms", player.overflowFrames * 1000.0 / player.outRate)
                            .put("plc", player instanceof Player2 ? ((Player2) player).plcFrames : 0)
                            .put("fec", player instanceof Player2 ? ((Player2) player).fecFrames : 0)
                            .put("late_slots", player instanceof Player2 ? ((Player2) player).lateSlots : 0)
                            .put("underruns", player instanceof Player2 ? ((Player2) player).underruns : -1)
                            .put("out_rate", player.outRate)
                            .put("concealment_runs_10_20_40_60_more", player instanceof Player2 ? new org.json.JSONArray(((Player2) player).runHistogram) : new org.json.JSONArray())
                            .put("trim_times_s", player instanceof Player2 ? new org.json.JSONArray(((Player2) player).trimTimes) : new org.json.JSONArray())
                            .put("output", player.outputText)
                            .put("audio_output", player.audioOutput));
                }
                for (int k = 0; k < pongs; k++) allPings.put(new org.json.JSONArray().put(pingRtt[k]).put(pingMid[k]).put(pingPos[k]));
                if (socket != null) try { socket.close(); } catch (IOException ignored) { }
                sessions++;
            }
        }
        frames.close();
        double cpuMs = android.os.Process.getElapsedCpuTime() - cpu0;
        double wallMs = (SystemClock.elapsedRealtimeNanos() - begin) / 1e6;

        int missing = 0, late = 0;
        double worstGap = 0;
        double[] lateness = new double[n];
        for (int i = 0; i < n; i++) lateness[i] = arrival[i] - sampleTime[i] * 1000.0 / rate;
        for (int from = 0; from < n; ) {                      // per session: sequence gaps, and lateness against that session's best
            int to = from;
            double best = Double.MAX_VALUE;
            while (to < n && session[to] == session[from]) best = Math.min(best, lateness[to++]);
            for (int i = from; i < to; i++) {
                lateness[i] -= best;
                if (i > from) {
                    int step = (seq[i] - seq[i - 1]) & 0xFFFF;
                    if (step > 1 && step < 0x8000) missing += step - 1;
                    if (step == 0 || step >= 0x8000) late++;
                    worstGap = Math.max(worstGap, arrival[i] - arrival[i - 1]);
                }
            }
            from = to;
        }
        double[] sorted = lateness.clone();
        Arrays.sort(sorted);

        org.json.JSONObject result = new org.json.JSONObject();
        result.put("device", Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE);
        result.put("connect_ms", firstConnectMs);
        result.put("codec", chosen);
        result.put("seed", parsed == null ? -1 : parsed.optInt("seed", -1));
        result.put("seconds", seconds);
        result.put("sessions", sessions);
        result.put("link_losses", drops);
        result.put("packets", received);
        result.put("detail", detail);
        result.put("battery_s_uAh_uA_plugged_mV", batteryTrace);
        result.put("engine", engine);
        result.put("missing_by_sequence", detail ? missing : missingLive);
        result.put("out_of_order", late);
        result.put("wire_kbit_s", n > 1 ? bytes * 8.0 / (arrival[n - 1] - arrival[0]) : 0);
        result.put("arrival_gap_ms_max", worstGap);
        result.put("lateness_ms_p50", percentile(sorted, 0.5));
        result.put("lateness_ms_p95", percentile(sorted, 0.95));
        result.put("lateness_ms_p99", percentile(sorted, 0.99));
        result.put("lateness_ms_max", n > 0 ? sorted[n - 1] : 0);
        result.put("app_cpu_ms", cpuMs);
        result.put("app_cpu_percent_of_one_core", 100 * cpuMs / wallMs);
        org.json.JSONArray series = new org.json.JSONArray();
        for (int i = 0; i < n; i++) {
            series.put(new org.json.JSONArray().put(seq[i]).put(sampleTime[i]).put(Math.round(arrival[i] * 10) / 10.0).put(session[i]));
        }
        result.put("series_seq_sample_arrivalms", series);
        result.put("pings_rtt_mid_pos", allPings);
        if (!rtts.isEmpty()) {
            double[] r = new double[rtts.size()];
            for (int i = 0; i < r.length; i++) r[i] = rtts.get(i);
            Arrays.sort(r);
            result.put("ping_rtt_ms_min", r[0]);
            result.put("ping_rtt_ms_p50", percentile(r, 0.5));
            result.put("ping_rtt_ms_p95", percentile(r, 0.95));
            result.put("ping_rtt_ms_max", r[r.length - 1]);
        }
        if (play) {
            result.put("adaptive", adaptive);
            result.put("hold_ms", holdMs);
            result.put("queue_ms", queueMs);
            result.put("usage", usage);
            result.put("output_route", route);
            result.put("player", playerStats);
            result.put("hold_trace_s_hold_target", holdTrace);
            result.put("pct_permille", pct);
            result.put("control_s_hold_error_ratioppm", controlTrace);
            result.put("capture_to_speaker_s_ms", allAges);
            result.put("output_pending_ms", pendingAll);
            if (!ages.isEmpty()) {
                double[] a = new double[ages.size()];
                for (int i = 0; i < a.length; i++) a[i] = ages.get(i);
                Arrays.sort(a);
                result.put("capture_to_speaker_ms_p50", percentile(a, 0.5));
                result.put("capture_to_speaker_ms_p95", percentile(a, 0.95));
                result.put("capture_to_speaker_ms_p99", percentile(a, 0.99));
                result.put("capture_to_speaker_ms_min", a[0]);
                result.put("capture_to_speaker_ms_max", a[a.length - 1]);
                say(String.format(Locale.US, "capture -> loudspeaker ms: median %.1f, 95%% %.1f (min %.1f, max %.1f)",
                        percentile(a, 0.5), percentile(a, 0.95), a[0], a[a.length - 1]));
            }
            say("player: " + playerStats + " via " + route);
        }
        FileOutputStream json = new FileOutputStream(new File(dir, "otd-" + stamp + ".json"));
        json.write(result.toString().getBytes(StandardCharsets.UTF_8));
        json.close();
        say(String.format(Locale.US, "DONE %d packets, %d missing, %d sessions, cpu %.1f%% of one core", received, detail ? missing : missingLive, sessions, 100 * cpuMs / wallMs));
        say("saved otd-" + stamp + ".json in " + dir);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED
                && getIntent().getBooleanExtra("auto", false)) {
            start();
        }
    }
}
