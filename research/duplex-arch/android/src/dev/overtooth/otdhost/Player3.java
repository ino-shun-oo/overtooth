package dev.overtooth.otdhost;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.SystemClock;

import java.util.Arrays;

import dev.overtooth.core.PlayoutEngine;
import dev.overtooth.core.PlayoutStats;

/**
 * Playout with the SDK's engine (engine=3): the decisions come from dev.overtooth.core.PlayoutEngine, the class that
 * ships in the Overtooth Built-in SDK, compiled into this app from ../../../../../../overtooth-android/sdk-core.
 *
 * Everything else is Player2's: the same thread priority, decoder, output, queue steering and measurement points. So a
 * run with engine=3 against a run with engine=2 compares exactly one thing, the engine, and a figure measured here is
 * a figure for the SDK's playout rule. (The SDK's own session and thread structure are not exercised by this app.)
 */
class Player3 extends Player2 {
    private PlayoutEngine engine;
    private final int pct;

    Player3(Main main, int frameMs, int holdMs, int rate, float gain, int usage, int queueMs, int seconds, int pct,
            double lookaheadMs, boolean plcEnabled, boolean resample) {
        super(main, frameMs, holdMs, rate, gain, usage, queueMs, seconds, pct, lookaheadMs, plcEnabled, resample);
        this.pct = pct;
    }

    private synchronized PlayoutEngine engine() {
        if (engine == null) {
            PlayoutEngine.Settings s = new PlayoutEngine.Settings();
            s.frameMs = frameMs;
            s.initialHoldMs = holdMs;
            s.percentile = pct / 1000.0;
            s.capMs = capMs;
            s.followClock = resample;
            if (!plcEnabled) s.concealLimitMs = 0;
            engine = new PlayoutEngine(s, packet -> Native.hasFec(packet, packet.length) == 1);
        }
        return engine;
    }

    @Override
    void offer(int seq, long sample, byte[] frame, long arrivalNs) {
        if (firstSeq < 0) {
            firstSample = sample - (long) seq * frameMs * rate / 1000;
            firstSeq = seq;
        }
        engine().offer(seq, frame, arrivalNs);
    }

    @Override
    void play2() throws Exception {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        decoder = Native.decoderOpen(outRate);
        if (decoder == 0) throw new IllegalStateException("libopus decoder did not open");
        int perFrame = outRate / 1000 * frameMs;
        AudioManager manager = (AudioManager) main.getSystemService(android.content.Context.AUDIO_SERVICE);
        AudioDeviceInfo speaker = null;
        for (AudioDeviceInfo d : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) speaker = d;
        }
        int wantFrames = perFrame + outRate / 1000 * queueMs;
        Main.Output track = aaudio && Native.AVAILABLE
                ? main.new AAudioOutput(outRate, usage, wantFrames, speaker)
                : main.new TrackOutput(outRate, usage, wantFrames, Math.min(perFrame, outRate / 1000 * 10), speaker);
        outputText = track.describe;
        main.say("output: " + track.describe + "; decoder: libopus in the app; engine: SDK core");

        PlayoutEngine e = engine();
        while (!e.started() && !stop) Thread.sleep(2);
        long began = SystemClock.elapsedRealtimeNanos(), windowEnd = began + 1500000000L;
        long queueLimit = (long) outRate / 1000 * queueMs + perFrame * 3 / 2;
        short[] pcm = new short[perFrame], block = new short[perFrame * 2];
        long[] stampOut = new long[2];
        long lastStamp = 0, firstExt = e.firstSequence();
        short previous = 0;
        double frac = 0;
        while (!stop) {
            long due = e.dueNs(), now = SystemClock.elapsedRealtimeNanos();
            if (due > now) Thread.sleep((due - now) / 1000000L, (int) ((due - now) % 1000000L));
            now = SystemClock.elapsedRealtimeNanos();
            if (now - due > Math.max((long) (frameMs * 1e6) * 3 / 2, 25000000L)) lateSlots++;

            PlayoutEngine.Slot slot = e.next(now);
            // the sample this slot's sound starts at, on the earbud's clock (16 kHz units), as Player2 computes it
            double source = firstSample + (double) (firstSeq + (slot.sequence - firstExt)) * frameMs * rate / 1000 - lookaheadMs * rate / 1000;
            switch (slot.kind) {
                case ORIGINAL:
                    Native.decode(decoder, slot.packet, slot.packet.length, pcm, perFrame, 0);
                    played++;
                    break;
                case RECOVERED:
                    Native.decode(decoder, slot.packet, slot.packet.length, pcm, perFrame, 2);
                    break;
                case SILENCE:
                    Native.decode(decoder, null, 0, pcm, perFrame, 1);
                    Arrays.fill(pcm, 0, perFrame, (short) 0);
                    break;
                default:
                    Native.decode(decoder, null, 0, pcm, perFrame, 1);
            }

            if (now >= windowEnd) {                              // the trace Player2 writes, from the engine's own numbers
                windowEnd = now + 500000000L;
                PlayoutStats st = e.stats();
                if (queueMin < 1e8) outAdjust = Math.max(-0.002, Math.min(0.002, (queueTargetMs - queueMin) * 0.0004));
                if (control.size() < 20000 && !Double.isNaN(st.holdMs)) {
                    control.add(new double[]{(now - began) / 1e9, st.holdMs, st.errorMs, st.speedPpm, queueMin, queueMax, outAdjust * 1e6});
                    holdTrace.add(new double[]{(now - began) / 1e9, Math.round(st.holdMs), Math.round(st.targetHoldMs)});
                }
                queueMin = 1e9;
                queueMax = -1e9;
            }

            int count = 0;
            double pos = frac, step = slot.ratio * (1 - outAdjust);
            while (pos < perFrame && count < block.length) {
                int whole = (int) pos;
                double part = pos - whole;
                int a = whole == 0 ? previous : pcm[whole - 1], b = pcm[whole];
                block[count++] = (short) ((a + (b - a) * part) * gain);
                pos += step;
            }
            frac = pos - perFrame;
            previous = pcm[perFrame - 1];

            long waiting = writtenFrames - track.head();
            double waitingMs = waiting * 1000.0 / outRate;
            queueMin = Math.min(queueMin, waitingMs);
            queueMax = Math.max(queueMax, waitingMs);
            if (waiting > queueLimit) {
                trimmed++;
                if (trimTimes.size() < 5000) trimTimes.add((now - began) / 1e9);
            } else {
                short[] out = count == block.length ? block : Arrays.copyOf(block, count);
                if (pcmDump != null) {
                    java.nio.ByteBuffer bytes = java.nio.ByteBuffer.allocate(count * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                    bytes.asShortBuffer().put(out, 0, count);
                    pcmDump.write(bytes.array());
                }
                wrote(source, count, track.write(out));
            }
            nextDueNs = e.dueNs();

            now = SystemClock.elapsedRealtimeNanos();
            if (now - lastStamp > 250000000L && tsCount < cap && track.stamp(stampOut)) {
                lastStamp = now;
                tsFramePos[tsCount] = stampOut[0];
                tsPending[tsCount] = (writtenFrames - stampOut[0]) * 1000.0 / outRate - (System.nanoTime() - stampOut[1]) / 1e6;
                tsNano[tsCount++] = stampOut[1] + (SystemClock.elapsedRealtimeNanos() - System.nanoTime());
            }
        }
        route = speaker == null ? "default" : speaker.getProductName() + " (type " + speaker.getType() + ")";
        underruns = track.underruns();
        if (pcmDump != null) pcmDump.close();
        track.close();
        outputText = track.describe + "; libopus in the app; SDK core engine";
        Native.decoderClose(decoder);
        PlayoutStats st = e.stats();
        plcFrames = (int) st.concealed;
        fecFrames = (int) st.recovered;
        silenceFrames = (int) st.silence;
        grown = (int) st.inserted;
        shrunk = (int) st.dropped;
        lateDropped = (int) st.lateArrivals;
        for (int i = 0; i < runHistogram.length; i++) runHistogram[i] = (int) st.concealmentRuns[i];
        concealed = silenceFrames;
        skipped = lateSlots;
    }
}
