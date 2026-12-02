package dev.overtooth.core;

import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One microphone session with one earbud: opens the transport, negotiates, receives audio, plays it out through the
 * {@link PlayoutEngine} to the registered {@link PcmSink}s, and opens the link again when it drops.
 *
 * <p>Platform independent. On Android, {@code dev.overtooth.sdk.Overtooth} builds one of these with an RFCOMM
 * connector and a libopus decoder; tests build one over pipes with a stand-in decoder.
 *
 * <p>Life cycle: {@link #start()} once, {@link #stop()} once; a stopped session is not restarted (create a new one).
 * Listener and sink calls come from the session's own threads.
 */
public final class DuplexSession {

    public enum State {
        /** Created, not started. */
        IDLE,
        /** Opening the link for the first time. */
        CONNECTING,
        /** Link open; exchanging HELLO and START. */
        NEGOTIATING,
        /** Microphone audio is flowing. */
        STREAMING,
        /** The link dropped; trying to open it again. Sinks receive nothing meanwhile. */
        RECONNECTING,
        /** Stopped by {@link #stop()}. Final. */
        STOPPED,
        /** Gave up; see the error passed to the listener. Final. */
        FAILED
    }

    public interface Listener {
        /**
         * @param error  the reason, for FAILED and RECONNECTING; otherwise null
         * @param detail a sentence for a log, never for a user
         */
        void onState(State state, OvertoothError error, String detail);
    }

    public static final class Options {
        public CodecConfig.Preference preference = CodecConfig.Preference.BALANCED;
        /** Playout tuning. {@code frameMs} is overwritten with the negotiated frame length. */
        public PlayoutEngine.Settings playout = new PlayoutEngine.Settings();
        /** Sample rate of the PCM handed to sinks: 16000 (the stream's own) or 48000. */
        public int outputRate = 16000;
        /** Open the link again after it drops. */
        public boolean autoReconnect = true;
        /** Give up on the first connection after this long. */
        public long connectTimeoutMs = 12_000;
        /** Give up reconnecting after this long without a stream. */
        public long reconnectTimeoutMs = 30_000;
        /** Pause before the first retry; doubles up to {@link #maxBackoffMs}. */
        public long firstBackoffMs = 400, maxBackoffMs = 4_000;
        /** The earbud must answer HELLO within this time. */
        public long helloTimeoutMs = 5_000;
        /** While streaming, this long without any packet counts as a dropped link. */
        public long silenceTimeoutMs = 3_000;
        /**
         * How long one connection attempt may wait when the device is present but has not answered yet: it is then
         * most likely waiting for its user to approve the connection (seen with the Raspberry Pi prototype, about
         * 25 s including a person typing yes). Applies only while {@link Transport.Connector#peerReachable()} says so.
         */
        public long approvalTimeoutMs = 30_000;
        /** Every attempt gets at least this long, even near the end of the overall timeout. */
        public long minAttemptMs = 6_000;
        /** Interval between PINGs (clock line-up and round-trip time). */
        public long pingIntervalMs = 1_000;
        /**
         * Run once at the start of every playout thread, on that thread. The platform layer uses it to ask for a
         * real-time audio priority (on Android, THREAD_PRIORITY_URGENT_AUDIO), which plain Java priorities cannot express.
         */
        public Runnable audioThreadSetup;

        /**
         * Checks every field; the session does this when it is created.
         *
         * @throws IllegalArgumentException naming the first field out of range
         */
        public void validate() {
            if (preference == null) throw new IllegalArgumentException("preference must not be null");
            if (playout == null) throw new IllegalArgumentException("playout must not be null");
            playout.validate();
            if (outputRate != 16000 && outputRate != 48000) throw new IllegalArgumentException("outputRate must be 16000 or 48000, not " + outputRate);
            Limits.range("connectTimeoutMs", connectTimeoutMs, 0, Limits.MAX_TIME_MS);
            Limits.range("reconnectTimeoutMs", reconnectTimeoutMs, 0, Limits.MAX_TIME_MS);
            Limits.range("firstBackoffMs", firstBackoffMs, 0, Limits.MAX_TIME_MS);
            Limits.range("maxBackoffMs", maxBackoffMs, 0, Limits.MAX_TIME_MS);
            Limits.range("helloTimeoutMs", helloTimeoutMs, 1, Limits.MAX_TIME_MS);
            Limits.range("silenceTimeoutMs", silenceTimeoutMs, 1, Limits.MAX_TIME_MS);
            Limits.range("approvalTimeoutMs", approvalTimeoutMs, 0, Limits.MAX_TIME_MS);
            Limits.range("minAttemptMs", minAttemptMs, 0, Limits.MAX_TIME_MS);
            Limits.range("pingIntervalMs", pingIntervalMs, 1, Limits.MAX_TIME_MS);
        }
    }

    private static final int AGE_RING = 256;

    private final Transport.Connector connector;
    private final FrameDecoder.Factory decoders;
    private final Options options;
    private final Clock clock;
    private final CopyOnWriteArrayList<PcmSink> sinks = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Object writeLock = new Object();

    private volatile State state = State.IDLE;
    private volatile boolean stopRequested;
    private volatile Transport transport;
    private volatile Stream stream;
    private volatile long lastPacketNs;
    /** When the connection attempt in progress must give up (Long.MAX_VALUE: no attempt in progress). */
    private volatile long attemptDeadlineNs = Long.MAX_VALUE;
    private volatile long attemptStartNs;
    private volatile boolean approvalWaitUsed;
    private volatile int reconnects;
    private Thread sessionThread, watchdogThread;

    public DuplexSession(Transport.Connector connector, FrameDecoder.Factory decoders, Options options, Clock clock) {
        this.connector = connector;
        this.decoders = decoders;
        if (options == null) throw new NullPointerException("options");
        options.validate();
        this.options = options;
        this.clock = clock == null ? Clock.SYSTEM : clock;
    }

    public void addSink(PcmSink sink) {
        sinks.addIfAbsent(sink);
    }

    public void removeSink(PcmSink sink) {
        sinks.remove(sink);
    }

    public void addListener(Listener listener) {
        listeners.addIfAbsent(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public State state() {
        return state;
    }

    /** Starts connecting. Returns at once; progress arrives through the listener. */
    public synchronized void start() {
        if (state != State.IDLE) throw new IllegalStateException("a session is started once (state " + state + ")");
        setState(State.CONNECTING, null, "starting");
        sessionThread = new Thread(this::run, "overtooth-session");
        sessionThread.setDaemon(true);
        sessionThread.start();
        watchdogThread = new Thread(this::watch, "overtooth-watchdog");
        watchdogThread.setDaemon(true);
        watchdogThread.start();
    }

    /** Stops the microphone and closes the link. Safe to call from any thread, more than once. */
    public void stop() {
        synchronized (this) {
            if (stopRequested || state == State.IDLE) {
                if (state == State.IDLE) state = State.STOPPED;
                stopRequested = true;
                return;
            }
            stopRequested = true;
        }
        Transport t = transport;
        if (t != null) {
            try {
                send(t.output(), OtdPacket.control(OtdPacket.STOP));
            } catch (IOException ignored) {
                // the link is already gone
            }
            closeQuietly(t);
        }
        connector.cancel();
        if (sessionThread != null) sessionThread.interrupt();
        if (watchdogThread != null) watchdogThread.interrupt();
    }

    /** Waits until the session's threads have ended (after {@link #stop()} or a failure). For tests and orderly shutdown. */
    public void join(long millis) throws InterruptedException {
        Thread t = sessionThread;
        if (t != null) t.join(millis);
    }

    private void setState(State next, OvertoothError error, String detail) {
        if (state == State.STOPPED || state == State.FAILED) return;
        state = next;
        for (Listener l : listeners) {
            try {
                l.onState(next, error, detail);
            } catch (RuntimeException ignored) {
                // an app's listener must not take the session down
            }
        }
    }

    private void send(OutputStream out, OtdPacket packet) throws IOException {
        synchronized (writeLock) {
            out.write(packet.frame());
            out.flush();
        }
    }

    private static void closeQuietly(Transport t) {
        try {
            if (t != null) t.close();
        } catch (IOException ignored) {
            // closing
        }
    }

    // ------------------------------------------------------------------ the connection loop

    private void run() {
        long sinceNs = clock.nanoTime();                     // start of the current attempt series
        long backoffMs = options.firstBackoffMs;
        boolean everStreamed = false;
        OvertoothError lastError = OvertoothError.CONNECT_FAILED;
        String lastDetail = "";
        while (!stopRequested) {
            Transport t = null;
            boolean streamed = false;
            try {
                // A Bluetooth connect to a device that is not there blocks for its own page timeout (about 20 s
                // measured on a phone), longer than our timeouts. The watchdog cancels it when the deadline passes.
                long limitNow = everStreamed ? options.reconnectTimeoutMs : options.connectTimeoutMs;
                // Every attempt gets at least 6 s: measured on a phone, an attempt that started just before the series
                // deadline was cancelled 2.4 s in, a moment before it would have succeeded.
                attemptStartNs = clock.nanoTime();
                approvalWaitUsed = false;
                attemptDeadlineNs = Math.max(sinceNs + limitNow * 1_000_000L, attemptStartNs + options.minAttemptMs * 1_000_000L);
                try {
                    t = connector.connect();
                } finally {
                    attemptDeadlineNs = Long.MAX_VALUE;
                }
                transport = t;
                if (stopRequested) break;
                lastPacketNs = clock.nanoTime();
                setState(State.NEGOTIATING, null, "link open");
                streamed = serve(t);
            } catch (OvertoothException e) {
                lastError = e.error;
                lastDetail = String.valueOf(e.getMessage());
                if (!e.error.recoverable) {
                    closeQuietly(t);
                    transport = null;
                    if (!stopRequested) setState(State.FAILED, e.error, lastDetail);
                    return;
                }
            } catch (IOException e) {
                lastError = everStreamed ? OvertoothError.LINK_LOST : OvertoothError.CONNECT_FAILED;
                lastDetail = e.getClass().getSimpleName() + ": " + e.getMessage();
            } catch (RuntimeException e) {
                closeQuietly(t);
                transport = null;
                if (!stopRequested) setState(State.FAILED, OvertoothError.INTERNAL, String.valueOf(e));
                return;
            } finally {
                Stream s = stream;
                stream = null;
                if (s != null) s.end();
                closeQuietly(t);
                transport = null;
            }
            if (stopRequested) break;
            if (streamed) {                                  // a stream ran and ended: a fresh series of attempts
                everStreamed = true;
                sinceNs = clock.nanoTime();
                backoffMs = options.firstBackoffMs;
                lastError = OvertoothError.LINK_LOST;
                reconnects++;
            }
            long limitMs = everStreamed ? options.reconnectTimeoutMs : options.connectTimeoutMs;
            if (approvalWaitUsed) limitMs = Math.max(limitMs, options.approvalTimeoutMs);   // the device was present: one more try is fair
            boolean timedOut = (clock.nanoTime() - sinceNs) / 1_000_000L >= limitMs;
            if ((everStreamed && !options.autoReconnect) || timedOut) {
                setState(State.FAILED, lastError, lastDetail);
                return;
            }
            setState(everStreamed ? State.RECONNECTING : State.CONNECTING, lastError, lastDetail);
            try {
                Thread.sleep(backoffMs);
            } catch (InterruptedException e) {
                break;
            }
            backoffMs = Math.min(options.maxBackoffMs, backoffMs * 2);
        }
        if (state != State.FAILED && state != State.STOPPED) {
            state = State.STOPPED;
            for (Listener l : listeners) {
                try {
                    l.onState(State.STOPPED, null, "stopped");
                } catch (RuntimeException ignored) {
                    // see setState
                }
            }
        }
    }

    /** Runs one stream on an open transport. Returns true if audio flowed. Throws when the link ends. */
    private boolean serve(Transport t) throws IOException, OvertoothException {
        Map<String, Object> hello = new LinkedHashMap<>();
        hello.put("v", OtdPacket.VERSION);
        send(t.output(), OtdPacket.control(OtdPacket.HELLO, hello));
        OtdPacket answer;
        Map<String, Object> offer;
        try {
            do {
                answer = OtdPacket.read(t.input());          // the watchdog closes the transport if this takes too long
                lastPacketNs = clock.nanoTime();
            } while (answer.type != OtdPacket.HELLO);
            offer = answer.json();
        } catch (IllegalArgumentException e) {
            throw new OvertoothException(OvertoothError.PROTOCOL_ERROR, "unreadable HELLO: " + e.getMessage());
        }
        if (Json.intOf(offer, "v", -1) != OtdPacket.VERSION) {
            throw new OvertoothException(OvertoothError.PROTOCOL_ERROR, "protocol version " + offer.get("v") + " is not supported");
        }
        List<CodecConfig> offered = CodecConfig.offered(offer);
        CodecConfig config = CodecConfig.choose(offered, options.preference);
        if (config == null) {
            throw new OvertoothException(OvertoothError.NO_COMMON_CODEC, "earbud offers " + offered);
        }
        FrameDecoder decoder = decoders.open(config, options.outputRate);
        if (decoder == null) {
            throw new OvertoothException(OvertoothError.DECODER_FAILED, "no decoder for " + config);
        }
        Stream s = new Stream(config, decoder);
        stream = s;
        send(t.output(), OtdPacket.control(OtdPacket.START, config.raw));
        s.startPlayout();
        boolean flowed = false;
        long nextPingNs = clock.nanoTime() + 300_000_000L;
        int pingId = 0;
        try {
            while (!stopRequested) {
                long now = clock.nanoTime();
                if (now >= nextPingNs) {
                    Map<String, Object> ping = new LinkedHashMap<>();
                    ping.put("id", pingId);
                    s.pingSent(pingId++, now);
                    send(t.output(), OtdPacket.control(OtdPacket.PING, ping));
                    nextPingNs = now + options.pingIntervalMs * 1_000_000L;
                }
                OtdPacket p;
                try {
                    p = OtdPacket.read(t.input());
                } catch (IllegalArgumentException e) {
                    throw new OvertoothException(OvertoothError.PROTOCOL_ERROR, e.getMessage());
                }
                now = clock.nanoTime();
                lastPacketNs = now;
                if (p.type == OtdPacket.AUDIO) {
                    s.audio(p, now);
                    if (!flowed) {
                        flowed = true;
                        setState(State.STREAMING, null, config.toString());
                    }
                } else if (p.type == OtdPacket.PONG) {
                    try {
                        s.pong(p.json(), now);
                    } catch (IllegalArgumentException ignored) {
                        // a PONG we cannot read costs one clock sample, nothing else
                    }
                }                                            // anything else: ignored, as the protocol allows
            }
        } catch (EOFException e) {
            if (!flowed) throw e;
        } catch (IOException e) {
            if (!flowed) throw e;
        }
        return flowed;
    }

    /** Closes a link that has gone quiet, so that a blocked read ends. Also takes the once-a-second quality snapshot. */
    private void watch() {
        long nextSnapshotNs = clock.nanoTime();
        try {
            while (!stopRequested && state != State.FAILED && state != State.STOPPED) {
                Thread.sleep(100);
                long now = clock.nanoTime();
                State st = state;
                Transport t = transport;
                long quietMs = (now - lastPacketNs) / 1_000_000L;
                if (t != null && ((st == State.NEGOTIATING && quietMs > options.helloTimeoutMs)
                        || (st == State.STREAMING && quietMs > options.silenceTimeoutMs))) {
                    closeQuietly(t);
                }
                if (t == null && now > attemptDeadlineNs) {
                    long approvalEnd = attemptStartNs + options.approvalTimeoutMs * 1_000_000L;
                    boolean reachable = false;
                    if (!approvalWaitUsed && now < approvalEnd) {
                        try {
                            reachable = connector.peerReachable();
                        } catch (RuntimeException ignored) {
                            // not known
                        }
                    }
                    if (reachable) {                              // present but silent: give it time to be approved
                        approvalWaitUsed = true;
                        attemptDeadlineNs = approvalEnd;
                        setState(state, null, "waiting for the device to approve the connection");
                    } else {
                        attemptDeadlineNs = Long.MAX_VALUE;       // once per attempt
                        connector.cancel();
                    }
                }
                Stream s = stream;
                if (s != null && now >= nextSnapshotNs) {
                    nextSnapshotNs = now + 1_000_000_000L;
                    s.snapshot(now);
                }
            }
        } catch (InterruptedException ignored) {
            // stopping
        }
    }

    // ------------------------------------------------------------------ one stream

    private final class Stream {
        final CodecConfig config;
        final FrameDecoder decoder;
        final PlayoutEngine engine;
        final long beganNs = clock.nanoTime();
        final int perFrame;
        final long[] pingSentNs = new long[64];
        // clock line-up: the three best of the recent PONGs
        final double[] pongRttMs = new double[5];
        final long[] pongMidNs = new long[5];
        final double[] pongPos = new double[5];
        int pongs;
        volatile double rttMs = Double.NaN, rttMinMs = Double.NaN;
        // stream position of the first frame
        long firstTimestamp = -1, firstExt = -1, lastTimestampExt;
        // ages, for the delay figures
        final double[] ages = new double[AGE_RING];
        int ageCount;
        // recent window: snapshots of the counters, one a second
        final PlayoutStats[] history = new PlayoutStats[6];
        final long[] historyBytes = new long[6];
        final long[] historyNs = new long[6];
        int snapshots;
        volatile long bytes;
        volatile boolean ended;
        Thread playout;

        Stream(CodecConfig config, FrameDecoder decoder) {
            this.config = config;
            this.decoder = decoder;
            PlayoutEngine.Settings settings = options.playout.copy();
            settings.frameMs = config.frameMs;
            engine = new PlayoutEngine(settings, decoder);
            perFrame = options.outputRate * config.frameMs / 1000;
        }

        void startPlayout() {
            playout = new Thread(this::play, "overtooth-playout");
            playout.setDaemon(true);
            playout.setPriority(Thread.MAX_PRIORITY);
            playout.start();
        }

        void end() {
            ended = true;
            if (playout == null) {
                decoder.close();                             // the playout thread, which would close it, never started
                return;
            }
            {
                playout.interrupt();
                try {
                    playout.join(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        void audio(OtdPacket p, long now) {
            long ext = engine.offer(p.sequence, p.payload, now);
            synchronized (this) {
                if (firstExt < 0) {
                    firstExt = ext;
                    firstTimestamp = p.timestamp;
                }
            }
            bytes += p.payload.length + OtdPacket.HEADER_BYTES + 2;
        }

        synchronized void pingSent(int id, long now) {
            pingSentNs[id & 63] = now;
        }

        synchronized void pong(Map<String, Object> answer, long now) {
            Object id = answer.get("id"), pos = answer.get("pos");
            if (!(id instanceof Number)) return;
            long sent = pingSentNs[((Number) id).intValue() & 63];
            if (sent == 0) return;
            double rtt = (now - sent) / 1e6;
            rttMs = rtt;
            rttMinMs = Double.isNaN(rttMinMs) ? rtt : Math.min(rttMinMs, rtt);
            if (!(pos instanceof Number)) return;            // the earbud is not capturing
            int slot = pongs++ % pongRttMs.length;
            pongRttMs[slot] = rtt;
            pongMidNs[slot] = (now + sent) / 2;
            pongPos[slot] = ((Number) pos).doubleValue();
        }

        /** When the given stream sample (16 kHz units of the protocol) was captured, on this device's clock; or Long.MIN_VALUE. */
        synchronized long capturedAtNs(double sample) {
            int have = Math.min(pongs, pongRttMs.length);
            if (have == 0) return Long.MIN_VALUE;
            int best = 0;
            for (int i = 1; i < have; i++) if (pongRttMs[i] < pongRttMs[best]) best = i;
            return pongMidNs[best] + (long) ((sample - pongPos[best]) * 1e9 / config.sampleRate);
        }

        void snapshot(long now) {
            PlayoutStats st = engine.stats();
            synchronized (history) {
                int slot = snapshots++ % history.length;
                history[slot] = st;
                historyBytes[slot] = bytes;
                historyNs[slot] = now;
            }
        }

        void play() {
            short[] pcm = new short[perFrame], block = new short[perFrame * 2 + 8];
            MicFrame info = new MicFrame();
            info.source = MicFrame.Source.EARBUD;
            info.sampleRate = options.outputRate;
            short previous = 0;
            double frac = 0, outAdjust = 0, queueMin = Double.MAX_VALUE;
            long windowEndNs = 0;
            int decodeFailures = 0;
            double samplesPerFrame16 = config.sampleRate * config.frameMs / 1000.0;
            try {
                if (options.audioThreadSetup != null) {
                    try {
                        options.audioThreadSetup.run();
                    } catch (RuntimeException ignored) {
                        // a priority that cannot be had is not a reason to have no audio
                    }
                }
                while (!ended && !stopRequested && !engine.started()) Thread.sleep(2);
                while (!ended && !stopRequested) {
                    clock.sleepUntil(engine.dueNs());
                    long now = clock.nanoTime();
                    PlayoutEngine.Slot slot = engine.next(now);
                    int got;
                    switch (slot.kind) {
                        case ORIGINAL:
                            got = decoder.decode(slot.packet, pcm, perFrame, FrameDecoder.Mode.NORMAL);
                            break;
                        case RECOVERED:
                            got = decoder.decode(slot.packet, pcm, perFrame, FrameDecoder.Mode.RECOVER);
                            break;
                        case SILENCE:
                            got = decoder.decode(null, pcm, perFrame, FrameDecoder.Mode.CONCEAL);   // keeps the decoder's state moving
                            Arrays.fill(pcm, (short) 0);
                            break;
                        default:
                            got = decoder.decode(null, pcm, perFrame, FrameDecoder.Mode.CONCEAL);
                    }
                    if (got < 0) {
                        Arrays.fill(pcm, (short) 0);
                        if (++decodeFailures > 50) throw new IllegalStateException("decoder keeps failing");
                    } else {
                        decodeFailures = 0;
                    }

                    // Stretch or squeeze this frame to last frame / ratio: read it at `step` samples per output sample.
                    double step = slot.ratio * (1 - outAdjust), pos = frac;
                    int count = 0;
                    while (pos < perFrame && count < block.length) {
                        int whole = (int) pos;
                        double part = pos - whole;
                        int a = whole == 0 ? previous : pcm[whole - 1], b = pcm[whole];
                        block[count++] = (short) Math.round(a + (b - a) * part);
                        pos += step;
                    }
                    frac = pos - perFrame;
                    previous = pcm[perFrame - 1];

                    info.kind = slot.kind;
                    info.sequence = slot.sequence;
                    info.ageMs = Double.NaN;
                    long first;
                    long firstTs;
                    synchronized (this) {
                        first = firstExt;
                        firstTs = firstTimestamp;
                    }
                    if (first >= 0) {
                        double sample = firstTs + (slot.sequence - first) * samplesPerFrame16
                                - config.lookaheadMs() * config.sampleRate / 1000.0;
                        long captured = capturedAtNs(sample);
                        if (captured != Long.MIN_VALUE) {
                            info.ageMs = (now - captured) / 1e6;
                            synchronized (ages) {
                                ages[ageCount++ % AGE_RING] = info.ageMs;
                            }
                        }
                    }

                    double level = -1;
                    for (PcmSink sink : sinks) {
                        try {
                            sink.onPcm(block, count, info);
                            double q = sink.queuedMs();
                            if (q >= 0) level = level < 0 ? q : Math.min(level, q);
                        } catch (RuntimeException ignored) {
                            // an app's sink must not take the audio thread down
                        }
                    }
                    // A sink that is an audio device runs on a third clock. The tick follows the sender; how many
                    // samples fill a tick follows the device, steered so its queue's lowest level stays at 4 ms.
                    if (level >= 0) {
                        queueMin = Math.min(queueMin, level);
                        if (now >= windowEndNs) {
                            windowEndNs = now + 500_000_000L;
                            if (queueMin < Double.MAX_VALUE) {
                                outAdjust = Math.max(-0.002, Math.min(0.002, (4 + config.frameMs - queueMin) * 0.0004));
                            }
                            queueMin = Double.MAX_VALUE;
                        }
                    }
                }
            } catch (InterruptedException ignored) {
                // the stream is ending
            } catch (RuntimeException e) {
                Transport t = transport;                     // a broken audio path ends the stream; the session decides what next
                closeQuietly(t);
            } finally {
                decoder.close();
            }
        }

        LinkQuality quality(long now) {
            LinkQuality q = new LinkQuality();
            q.codec = config;
            q.totals = engine.stats();
            q.holdMs = q.totals.holdMs;
            q.clockPpm = q.totals.speedPpm;
            q.roundTripMs = rttMs;
            q.roundTripMinMs = rttMinMs;
            q.streamSeconds = (now - beganNs) / 1e9;
            double[] recentAges;
            synchronized (ages) {
                recentAges = Arrays.copyOf(ages, Math.min(ageCount, AGE_RING));
            }
            if (recentAges.length > 0) {
                Arrays.sort(recentAges);
                q.micDelayMs = recentAges[recentAges.length / 2];
                q.micDelayP95Ms = recentAges[Math.min(recentAges.length - 1, (int) (recentAges.length * 0.95))];
            }
            PlayoutStats old = null;
            long oldBytes = 0, oldNs = 0;
            synchronized (history) {
                int have = Math.min(snapshots, history.length);
                if (have > 0) {
                    int oldest = snapshots <= history.length ? 0 : snapshots % history.length;
                    old = history[oldest];
                    oldBytes = historyBytes[oldest];
                    oldNs = historyNs[oldest];
                }
            }
            if (old != null) {
                long slots = q.totals.slots() - old.slots();
                if (slots > 0) {
                    q.recentOriginal = (double) (q.totals.original - old.original) / slots;
                    q.recentConcealed = (double) (q.totals.concealed - old.concealed + q.totals.inserted - old.inserted) / slots;
                    q.recentRecovered = (double) (q.totals.recovered - old.recovered) / slots;
                    q.recentSilence = (double) (q.totals.silence - old.silence) / slots;
                }
                if (now > oldNs) q.bitrateKbps = (bytes - oldBytes) * 8.0 / ((now - oldNs) / 1e9) / 1000;
            }
            q.score = LinkQuality.score(q.recentConcealed, q.recentSilence, q.micDelayMs);
            q.level = q.totals.slots() < 50 ? LinkQuality.Level.UNKNOWN : LinkQuality.level(q.score);
            return q;
        }
    }

    /** How the link is doing right now. Cheap; call it as often as a display needs (a few times a second). */
    public LinkQuality quality() {
        Stream s = stream;
        LinkQuality q = s != null ? s.quality(clock.nanoTime()) : new LinkQuality();
        q.state = state;
        q.reconnects = reconnects;
        if (s == null || state != State.STREAMING) q.level = LinkQuality.Level.UNKNOWN;
        return q;
    }
}
