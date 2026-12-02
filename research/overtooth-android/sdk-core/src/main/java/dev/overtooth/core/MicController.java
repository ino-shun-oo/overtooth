package dev.overtooth.core;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * One microphone for an app: the earbud's over Overtooth Duplex when the earbud can do it, otherwise a fallback
 * (normally the phone's own microphone), switching between the two as the earbud comes and goes.
 *
 * <p>Platform independent: the earbud side is a {@link DuplexSession} made by a factory, the fallback is anything
 * that can deliver PCM. {@code dev.overtooth.sdk.OvertoothMic} wires in Bluetooth and AudioRecord.
 *
 * <p>All listener calls and all state changes happen on one internal thread, in order. PCM arrives on audio threads.
 */
public final class MicController {

    public enum State {
        /** Created, not started. */
        IDLE,
        /** Trying to reach the earbud; no sound yet. */
        CONNECTING,
        /** Sound is flowing from the source reported with the state. */
        ACTIVE,
        /** The earbud link dropped; the SDK is reopening it. No sound meanwhile (the fallback takes over if this fails). */
        RECONNECTING,
        /** Stopped by the app. Final. */
        STOPPED,
        /** No source could be opened. Final; see the error. */
        FAILED
    }

    public enum Fallback {
        /** If the earbud cannot be used, fail. */
        NONE,
        /** If the earbud cannot be used, use the fallback source and keep the app working. */
        USE_FALLBACK
    }

    public interface Listener {
        /**
         * @param source where the sound comes from now (meaningful for ACTIVE)
         * @param error  why the earbud is not in use, when it is not: with ACTIVE + PHONE this is the reason for the
         *               fallback; with FAILED the reason for the failure; otherwise null
         */
        void onState(State state, MicFrame.Source source, OvertoothError error);
    }

    /** Something other than the earbud that can deliver microphone PCM. */
    public interface FallbackSource {
        /**
         * Starts delivering PCM to {@code sink}: the first block on the calling thread, before returning, and the
         * rest from its own thread. The controller reports ACTIVE when this returns, so ACTIVE always comes after
         * the first block has reached the app (QA-002).
         *
         * @throws OvertoothException if it cannot start (no permission, no device, no sound)
         */
        void start(PcmSink sink) throws OvertoothException;

        /**
         * As {@link #start(PcmSink)}, and {@code failed} is run (from any thread, at most once) if the source stops
         * delivering by itself later. Sources that cannot fail after starting need not implement this.
         */
        default void start(PcmSink sink, Runnable failed) throws OvertoothException {
            start(sink);
        }

        void stop();

        /**
         * Called from any thread when the controller stops: a {@link #start} still in progress (waiting for the
         * platform, waiting for the first sound) should give up at once and throw. Default: nothing to cancel.
         */
        default void cancel() {
        }

        MicFrame.Source kind();
    }

    public interface SessionFactory {
        /** A new, unstarted session with the earbud. */
        DuplexSession create();
    }

    public static final class Options {
        public Fallback fallback = Fallback.USE_FALLBACK;
        /**
         * While on the fallback because the earbud was unreachable, try the earbud again this often, and switch back
         * when it answers. 0: never. Not used when the device simply has no Overtooth service.
         */
        public long retryEarbudMs = 15_000;
        /**
         * While on the fallback because the device did not show the Overtooth service, ask again this often. What
         * the phone remembers of a device can be stale, so "not there" is checked again now and then. 0: never.
         */
        public long retryUnsupportedMs = 60_000;
        /**
         * When the earbud link drops, carry on with the fallback at once while the link is reopened, instead of
         * staying silent until the reconnection gives up; switch back as soon as the earbud streams again.
         */
        public boolean bridgeWhileReconnecting = false;
    }

    private final SessionFactory sessions;
    private final FallbackSource fallbackSource;
    private final Options options;
    private final CopyOnWriteArrayList<PcmSink> sinks = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile Thread workerThread;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "overtooth-mic");
        t.setDaemon(true);
        workerThread = t;
        return t;
    });

    private volatile State state = State.IDLE;
    private volatile MicFrame.Source source = MicFrame.Source.EARBUD;
    private volatile OvertoothError lastError;
    private volatile DuplexSession session;
    private boolean fallbackRunning, everStreamed;
    private volatile boolean stopRequested;               // stop() was called: a start it cancelled is not a failure
    private ScheduledFuture<?> retry;
    private volatile int generation;                      // read by the audio thread too (fanOut)
    /**
     * The source whose blocks reach the app (null: none). One source at a time, also while switching: blocks of the
     * other source are dropped. QA-002 (2026-12-03): ACTIVE is reported only after the first block of the reported
     * source has been passed to the sinks, for both sources.
     */
    private volatile MicFrame.Source delivering;
    /** The earbud session is streaming and its first block has not been delivered yet: that block takes over. */
    private final java.util.concurrent.atomic.AtomicBoolean earbudPending = new java.util.concurrent.atomic.AtomicBoolean();

    /** Sound from whichever source is live goes to the app's sinks through this one. */
    private final PcmSink fanOut = new PcmSink() {
        @Override
        public void onPcm(short[] pcm, int count, MicFrame frame) {
            boolean handOver = false;
            if (frame.source == MicFrame.Source.EARBUD && delivering != MicFrame.Source.EARBUD) {
                if (!earbudPending.compareAndSet(true, false)) return;   // not (yet) the earbud's turn
                delivering = MicFrame.Source.EARBUD;          // from this block on, the earbud; the fallback's are dropped
                handOver = true;
            } else if (frame.source != delivering) {
                return;                                       // the other source, not (or no longer) delivering
            }
            for (PcmSink s : sinks) {
                try {
                    s.onPcm(pcm, count, frame);
                } catch (RuntimeException ignored) {
                    // an app's sink must not take the audio thread down
                }
            }
            if (handOver) {
                // Only now, with this block delivered, may the worker say ACTIVE + EARBUD. Posting it before the loop
                // above let a quick worker report ACTIVE while this thread had not yet delivered (seen on a loaded
                // CI machine, 0.4.4).
                final int mine = generation;
                try {
                    worker.execute(() -> earbudFlowing(mine));
                } catch (java.util.concurrent.RejectedExecutionException stopped) {
                    // the controller has already stopped
                }
            }
        }

        @Override
        public double queuedMs() {
            double level = -1;
            for (PcmSink s : sinks) {
                double q = s.queuedMs();
                if (q >= 0) level = level < 0 ? q : Math.min(level, q);
            }
            return level;
        }
    };

    public MicController(SessionFactory sessions, FallbackSource fallbackSource, Options options) {
        this.sessions = sessions;
        this.fallbackSource = fallbackSource;
        this.options = options == null ? new Options() : options;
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

    /** Where the sound comes from when the state is ACTIVE. */
    public MicFrame.Source source() {
        return source;
    }

    /** Why the earbud is not in use (see {@link Listener#onState}), or null. */
    public OvertoothError lastError() {
        return lastError;
    }

    /** Starts. Returns at once. */
    public void start() {
        synchronized (this) {
            if (state != State.IDLE) throw new IllegalStateException("a microphone is started once (state " + state + ")");
            state = State.CONNECTING;
        }
        worker.execute(() -> {
            report(State.CONNECTING, MicFrame.Source.EARBUD, null);
            openEarbud();
        });
    }

    /** Stops everything. Safe from any thread, more than once. After this the object is finished. */
    public void stop() {
        synchronized (this) {
            if (state == State.STOPPED) return;
            if (state == State.IDLE) {
                state = State.STOPPED;
                worker.shutdown();
                return;
            }
        }
        stopRequested = true;
        if (fallbackSource != null) fallbackSource.cancel();     // a slow fallback start must not hold up the stop
        Runnable shutDown = () -> {
            generation++;
            if (retry != null) retry.cancel(false);
            DuplexSession s = session;
            session = null;
            if (s != null) s.stop();
            stopFallback();
            delivering = null;
            earbudPending.set(false);
            if (state != State.FAILED) report(State.STOPPED, source, null);
            state = state == State.FAILED ? State.FAILED : State.STOPPED;
        };
        if (Thread.currentThread() == workerThread) {        // called from inside a listener: do it here, without waiting for this very thread
            shutDown.run();
        } else {
            try {
                worker.submit(shutDown).get(3, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // shutting down regardless
            }
        }
        worker.shutdown();
    }

    /** Link figures of the earbud session. With the fallback active there is no link: the level is UNKNOWN. */
    public LinkQuality quality() {
        DuplexSession s = session;
        return s != null && source == MicFrame.Source.EARBUD ? s.quality() : new LinkQuality();
    }

    // ------------------------------------------------------------------ everything below runs on the worker thread

    private void report(State next, MicFrame.Source from, OvertoothError error) {
        if (state == State.STOPPED || state == State.FAILED) return;
        boolean changed = next != state || from != source || error != lastError;
        state = next;
        source = from;
        lastError = error;
        if (!changed && next != State.CONNECTING) return;
        for (Listener l : listeners) {
            try {
                l.onState(next, from, error);
            } catch (RuntimeException ignored) {
                // an app's listener must not take the controller down
            }
        }
    }

    private void openEarbud() {
        final int mine = ++generation;
        final DuplexSession s = sessions.create();
        session = s;
        s.addSink(fanOut);
        s.addListener((st, error, detail) -> {
            // before the worker hears of it, so that the session's first block (which can come at once) is not lost
            if (st == DuplexSession.State.STREAMING && mine == generation) earbudPending.set(true);
            worker.execute(() -> {
                if (mine != generation) return;              // an earlier session, already replaced
                onSession(s, st, error);
            });
        });
        s.start();
    }

    private void onSession(DuplexSession s, DuplexSession.State st, OvertoothError error) {
        switch (st) {
            case STREAMING:
                everStreamed = true;
                // ACTIVE + EARBUD and the end of the fallback come with the session's first delivered block
                // (earbudFlowing), so that the app is not told before the sound is there, and the fallback keeps
                // the app supplied until the earbud's sound takes over
                break;
            case RECONNECTING:
                // the link is down: its next first block (after the reconnection) is a new start and is announced again
                earbudPending.set(false);
                if (delivering == MicFrame.Source.EARBUD) delivering = null;
                if (!fallbackRunning && !(options.bridgeWhileReconnecting && bridge(error))) {
                    report(State.RECONNECTING, MicFrame.Source.EARBUD, error);
                }
                break;
            case FAILED:
                session = null;
                earbudUnavailable(error == null ? OvertoothError.INTERNAL : error);
                break;
            default:
                // CONNECTING, NEGOTIATING: nothing the app needs to hear about
        }
    }

    private void earbudUnavailable(OvertoothError error) {
        if (options.fallback == Fallback.NONE || fallbackSource == null) {
            report(State.FAILED, MicFrame.Source.EARBUD, error);
            state = State.FAILED;
            return;
        }
        if (!fallbackRunning) {
            try {
                final int mine = generation;
                if (delivering == MicFrame.Source.EARBUD) delivering = null;   // the earbud is unavailable
                startFallback(() -> {
                    try {
                        worker.execute(() -> fallbackFailed(mine));
                    } catch (java.util.concurrent.RejectedExecutionException stopped) {
                        // the controller has already stopped: nothing to report
                    }
                });
                fallbackRunning = true;
            } catch (OvertoothException e) {
                if (stopRequested) return;                   // cancelled by stop(): STOPPED follows, not FAILED
                report(State.FAILED, fallbackSource.kind(), e.error);
                state = State.FAILED;
                return;
            } catch (RuntimeException e) {
                if (stopRequested) return;
                report(State.FAILED, fallbackSource.kind(), OvertoothError.FALLBACK_FAILED);
                state = State.FAILED;
                return;
            }
        }
        report(State.ACTIVE, fallbackSource.kind(), error);
        // An earbud that was unreachable may come back soon. One that did not show the service is asked again rarely.
        long again = error.recoverable ? options.retryEarbudMs : error == OvertoothError.SERVICE_NOT_FOUND ? options.retryUnsupportedMs : 0;
        if (again > 0) {
            final int mine = generation;
            retry = worker.schedule(() -> {
                if (mine == generation && state == State.ACTIVE && fallbackRunning) openEarbud();
            }, again, TimeUnit.MILLISECONDS);
        }
    }

    /** The earbud's first block has just been passed to the sinks (on the session's thread). Worker thread. */
    private void earbudFlowing(int when) {
        if (when != generation || state == State.STOPPED || state == State.FAILED) return;
        stopFallback();                                      // the earbud is (back) in use; its blocks already flow
        report(State.ACTIVE, MicFrame.Source.EARBUD, null);
    }

    /** Starts the fallback, which delivers its first block before returning; its blocks reach the app from then on. */
    private void startFallback(Runnable failed) throws OvertoothException {
        MicFrame.Source before = delivering;
        if (before != MicFrame.Source.EARBUD) delivering = fallbackSource.kind();
        try {
            fallbackSource.start(fanOut, failed);
        } catch (OvertoothException | RuntimeException e) {
            if (delivering == fallbackSource.kind()) delivering = before;
            throw e;
        }
    }

    /**
     * Starts the fallback while the earbud session keeps reconnecting. Returns false (and the app hears RECONNECTING,
     * as without the bridge) if there is no fallback or it cannot start: the reconnection itself goes on either way.
     */
    private boolean bridge(OvertoothError error) {
        if (options.fallback == Fallback.NONE || fallbackSource == null) return false;
        try {
            final int mine = generation;
            delivering = null;                               // the earbud's link is down: the phone takes over
            startFallback(() -> {
                try {
                    worker.execute(() -> fallbackFailed(mine));
                } catch (java.util.concurrent.RejectedExecutionException stopped) {
                    // the controller has already stopped
                }
            });
        } catch (OvertoothException | RuntimeException e) {
            return false;
        }
        fallbackRunning = true;
        report(State.ACTIVE, fallbackSource.kind(), error == null ? OvertoothError.LINK_LOST : error);
        return true;
    }

    /** The fallback stopped delivering by itself (for example the platform's recorder failed): say so, do not pretend. */
    private void fallbackFailed(int when) {
        if (when != generation || !fallbackRunning || state != State.ACTIVE || source != fallbackSource.kind()) return;
        stopFallback();
        if (retry != null) retry.cancel(false);
        report(State.FAILED, fallbackSource.kind(), OvertoothError.FALLBACK_FAILED);
        state = State.FAILED;
    }

    private void stopFallback() {
        if (!fallbackRunning) return;
        fallbackRunning = false;
        if (delivering == fallbackSource.kind()) delivering = null;
        try {
            fallbackSource.stop();
        } catch (RuntimeException ignored) {
            // stopping
        }
    }
}
