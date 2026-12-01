package dev.overtooth.otdhost;

import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.SystemClock;

import java.util.Arrays;

/**
 * Playout engine, second version (Phase 4). The same rule as ../../../../../otd_playout.py ("resample").
 *
 * What changed against Main.Player:
 *   - Opus is decoded by libopus inside the app. A frame that is not there when its turn comes is no longer silence:
 *     it is rebuilt from the redundant copy in the next packet if the sender included one (FEC), otherwise invented
 *     from what came before (concealment, PLC). Only after 60 ms without anything does it go silent.
 *   - The two ends run on different clocks. One frame is played per tick, and the tick period itself follows the
 *     sender: frame / ratio. The decoded frame is resampled to fill exactly that period. `ratio` stays within 0.5 %
 *     of 1, so pitch changes by under a tenth of a semitone. Whole frames are inserted or dropped only for large errors.
 *   - Every kind of imperfection is counted separately: arrived too late, rebuilt, concealed, silent, inserted, dropped.
 *
 * Timing model: frame number q (unwrapped) is taken at P + q * frame. For each packet, x = arrival - q * frame says
 * how the link delayed it. The engine keeps P just above the slowest packets it wants to cover:
 * P = (pct-th percentile of recent x) + safety.
 */
class Player2 extends Main.Player {
    final Main main;
    final double lookaheadMs;
    final boolean plcEnabled, resample;
    long decoder;

    final double[] recentX = new double[4096];
    int window = 1024;            // packets the hold looks back over: 10 s worth, whatever the frame length
    final int[] runHistogram = new int[5];   // concealment runs ended: up to 10, 20, 40, 60 ms, longer
    java.io.FileOutputStream pcmDump;        // what is handed to the output, after concealment and resampling
    int recentCount;
    long lastExt = -1, playExt;
    double ratio = 1.0, trim, dueNs;
    int pendingInsert, missingRun;
    int plcFrames, fecFrames, silenceFrames, lateSlots;
    final java.util.ArrayList<double[]> control = new java.util.ArrayList<>();   // (s, hold ms, error ms, ratio ppm, queue min ms, queue max ms)
    final java.util.ArrayList<Double> trimTimes = new java.util.ArrayList<>();   // seconds since start of each discarded block
    double queueMin = 1e9, queueMax = -1e9;
    double capMs = 60;            // the hold never follows the link beyond this much over the quickest packets
    double queueTargetMs = 4;     // lowest level the output queue should reach between writes
    double outAdjust;             // extra samples per sample written, to keep the output queue at its target
    int underruns;

    Player2(Main main, int frameMs, int holdMs, int rate, float gain, int usage, int queueMs, int seconds, int pct,
            double lookaheadMs, boolean plcEnabled, boolean resample) {
        main.super(frameMs, holdMs, rate, gain, usage, queueMs, true, seconds, pct);
        this.main = main;
        this.lookaheadMs = lookaheadMs;
        this.plcEnabled = plcEnabled;
        this.resample = resample;
        this.window = Math.min(recentX.length, Math.max(256, 10000 / frameMs));
    }

    void runEnded() {
        if (missingRun == 0) return;
        int ms = missingRun * frameMs;
        runHistogram[ms <= 10 ? 0 : ms <= 20 ? 1 : ms <= 40 ? 2 : ms <= 60 ? 3 : 4]++;
        missingRun = 0;
    }

    @Override
    void offer(int seq, long sample, byte[] frame, long arrivalNs) {
        long ext = lastExt < 0 ? seq : lastExt + Main.ahead(seq, (int) (lastExt & 0xFFFF));
        if (lastExt < 0) {
            firstSample = sample - (long) seq * frameMs * rate / 1000;
            playExt = ext;
            playSeq = seq;
            dueNs = arrivalNs + holdMs * 1e6;
            nextDueNs = (long) dueNs;
            firstSeq = seq;
        }
        if (ext > lastExt) lastExt = ext;
        recentX[recentCount++ % window] = arrivalNs / 1e6 - (double) ext * frameMs;
        if (ext < playExt) {                                 // its turn has passed; it was concealed or rebuilt already
            lateDropped++;
            return;
        }
        frames.put(seq, frame);
    }

    @Override
    public void run() {
        try {
            play2();
        } catch (Throwable error) {
            main.say("player FAILED: " + android.util.Log.getStackTraceString(error));
        }
    }

    /** Decode the next frame into `pcm`: the real one if it is here, otherwise the best substitute. */
    void decodeNext(short[] pcm, int perFrame) {
        if (pendingInsert > 0) {                             // hold one frame more: an invented frame, nothing consumed
            pendingInsert--;
            grown++;
            Native.decode(decoder, null, 0, pcm, perFrame, 1);
            return;
        }
        int seq = (int) (playExt & 0xFFFF);
        byte[] frame = frames.remove(seq);
        if (frame != null) {
            Native.decode(decoder, frame, frame.length, pcm, perFrame, 0);
            played++;
            runEnded();
        } else {
            byte[] next = frames.get((seq + 1) & 0xFFFF);
            if (next != null && Native.hasFec(next, next.length) == 1) {
                Native.decode(decoder, next, next.length, pcm, perFrame, 2);
                fecFrames++;
                runEnded();
            } else if (plcEnabled && missingRun * frameMs < 60) {
                Native.decode(decoder, null, 0, pcm, perFrame, 1);
                plcFrames++;
                missingRun++;
            } else {
                Native.decode(decoder, null, 0, pcm, perFrame, 1);   // keeps the decoder's state moving
                Arrays.fill(pcm, 0, perFrame, (short) 0);
                silenceFrames++;
                missingRun++;
            }
        }
        playExt++;
        playSeq = (int) (playExt & 0xFFFF);
    }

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
        main.say("output: " + track.describe + "; decoder: libopus in the app");

        while (firstSeq < 0 && !stop) Thread.sleep(2);
        long began = SystemClock.elapsedRealtimeNanos(), windowEnd = began + 1500000000L;
        double frameNs = frameMs * 1e6;
        long queueLimit = (long) outRate / 1000 * queueMs + perFrame * 3 / 2;   // safety net only; the level is steered
        short[] pcm = new short[perFrame], block = new short[perFrame * 2];
        long[] stampOut = new long[2];
        long lastStamp = 0;
        short previous = 0;
        double frac = 0;
        final double safetyMs = 3;
        while (!stop) {
            long due = (long) dueNs, now = SystemClock.elapsedRealtimeNanos();
            if (due > now) Thread.sleep((due - now) / 1000000L, (int) ((due - now) % 1000000L));
            now = SystemClock.elapsedRealtimeNanos();
            if (now - due > Math.max((long) frameNs * 3 / 2, 25000000L)) lateSlots++;

            double playoutP = dueNs / 1e6 - (double) playExt * frameMs;      // frame q is taken at playoutP + q * frame
            if (now >= windowEnd && recentCount >= 100) {
                windowEnd = now + 500000000L;
                int have = Math.min(recentCount, window);
                double[] sorted = Arrays.copyOf(recentX, have);
                Arrays.sort(sorted);
                double slow = sorted[Math.min(have - 1, (int) ((long) have * pctPermille / 1000))];
                double fast = sorted[(int) (have * 0.05)];
                // A link stall of 100 ms or more is an outlier: following it would add its whole length to the delay
                // for many seconds. Beyond the cap the stall is concealed instead.
                slow = Math.min(slow, fast + capMs);
                double error = playoutP - (slow + safetyMs);     // positive: holding more than needed
                holdNowMs = playoutP - fast;
                targetMs = slow + safetyMs - fast;
                // Thresholds are in milliseconds, not frames: a 5 ms stream must not react to errors half as large.
                if (error < -7.5) {                              // frames are missing their turn: hold more, now
                    pendingInsert += (int) Math.min(40 / frameMs, Math.ceil(-error / frameMs));
                } else if (error > 35 || (now - began < 6000000000L && error > 15)) {
                    // far more than needed (or still settling after the start): give a whole frame back
                    frames.remove((int) (playExt & 0xFFFF));
                    playExt++;
                    playSeq = (int) (playExt & 0xFFFF);
                    shrunk++;
                } else if (resample) {
                    // the slow part settles on the clock difference; the proportional part removes the error
                    trim += 0.02 * Math.max(-1.0, Math.min(1.0, error)) * 1e-4;
                    trim = Math.max(-0.002, Math.min(0.002, trim));
                    ratio = 1.0 + trim + Math.max(-0.003, Math.min(0.003, error * 0.0003));
                } else if (error < -5) {                         // comparison mode: whole frames only
                    pendingInsert += (int) Math.min(40 / frameMs, Math.round(-error / frameMs));
                } else if (error > 15) {
                    frames.remove((int) (playExt & 0xFFFF));
                    playExt++;
                    playSeq = (int) (playExt & 0xFFFF);
                    shrunk++;
                }
                // The device's clock is a third clock. The tick follows the sender; how many samples fill a tick follows
                // the device, steered so that the queue's lowest level stays at its target (never empty, never long).
                if (queueMin < 1e8) {
                    outAdjust = Math.max(-0.002, Math.min(0.002, (queueTargetMs - queueMin) * 0.0004));
                }
                if (control.size() < 20000) {
                    control.add(new double[]{(now - began) / 1e9, holdNowMs, error, (ratio - 1) * 1e6, queueMin, queueMax, outAdjust * 1e6});
                    queueMin = 1e9;
                    queueMax = -1e9;
                    holdTrace.add(new double[]{(now - began) / 1e9, Math.round(holdNowMs), Math.round(targetMs)});
                }
            }

            double source = firstSample + (double) playExt * frameMs * rate / 1000 - lookaheadMs * rate / 1000;
            decodeNext(pcm, perFrame);

            // Stretch or squeeze this frame to last frame / ratio: read it at `ratio` samples per output sample.
            int count = 0;
            double pos = frac, step = ratio * (1 - outAdjust);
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
                if (trimTimes.size() < 5000) trimTimes.add((now - began) / 1e9);                                       // the output queue is too long: this block is not added
            } else {
                short[] out = count == block.length ? block : Arrays.copyOf(block, count);
                if (pcmDump != null) {
                    java.nio.ByteBuffer bytes = java.nio.ByteBuffer.allocate(count * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                    bytes.asShortBuffer().put(out, 0, count);
                    pcmDump.write(bytes.array());
                }
                wrote(source, count, track.write(out));
            }
            dueNs += frameNs / ratio;
            nextDueNs = (long) dueNs;

            now = SystemClock.elapsedRealtimeNanos();
            if (now - lastStamp > 250000000L && tsCount < cap && track.stamp(stampOut)) {
                lastStamp = now;
                tsFramePos[tsCount] = stampOut[0];
                tsPending[tsCount] = (writtenFrames - stampOut[0]) * 1000.0 / outRate - (System.nanoTime() - stampOut[1]) / 1e6;
                tsNano[tsCount++] = stampOut[1] + (SystemClock.elapsedRealtimeNanos() - System.nanoTime());
            }
        }
        route = speaker == null ? "default" : speaker.getProductName() + " (type " + speaker.getType() + ")";
        track.close();
        outputText = track.describe + "; libopus in the app";
        Native.decoderClose(decoder);
        underruns = track.underruns();
        runEnded();
        if (pcmDump != null) pcmDump.close();
        concealed = silenceFrames;
        skipped = lateSlots;
    }
}
