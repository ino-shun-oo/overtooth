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
         * Starts delivering PCM to {@code sink} from its own thread.
         *
         * @throws OvertoothException if it cannot start (no permission, no device)
         */
        void start(PcmSink sink) throws OvertoothException;

        void stop();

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
    private ScheduledFuture<?> retry;
    private int generation;

    /** Sound from whichever source is live goes to the app's sinks through this one. */
    private final PcmSink fanOut = new PcmSink() {
        @Override
        public void onPcm(short[] pcm, int count, MicFrame frame) {
            for (PcmSink s : sinks) {
                try {
                    s.onPcm(pcm, count, frame);
                } catch (RuntimeException ignored) {
                    // an app's sink must not take the audio thread down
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
        Runnable shutDown = () -> {
            generation++;
            if (retry != null) retry.cancel(false);
            DuplexSession s = session;
            session = null;
            if (s != null) s.stop();
            stopFallback();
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
        s.addListener((st, error, detail) -> worker.execute(() -> {
            if (mine != generation) return;                  // an earlier session, already replaced
            onSession(s, st, error);
        }));
        s.start();
    }

    private void onSession(DuplexSession s, DuplexSession.State st, OvertoothError error) {
        switch (st) {
            case STREAMING:
                everStreamed = true;
                stopFallback();                              // the earbud is (back) in use
                report(State.ACTIVE, MicFrame.Source.EARBUD, null);
                break;
            case RECONNECTING:
                if (!fallbackRunning) report(State.RECONNECTING, MicFrame.Source.EARBUD, error);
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
                fallbackSource.start(fanOut);
                fallbackRunning = true;
            } catch (OvertoothException e) {
                report(State.FAILED, fallbackSource.kind(), e.error);
                state = State.FAILED;
                return;
            } catch (RuntimeException e) {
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

    private void stopFallback() {
        if (!fallbackRunning) return;
        fallbackRunning = false;
        try {
            fallbackSource.stop();
        } catch (RuntimeException ignored) {
            // stopping
        }
    }
}
