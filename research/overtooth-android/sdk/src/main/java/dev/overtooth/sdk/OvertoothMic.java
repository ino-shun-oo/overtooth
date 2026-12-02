package dev.overtooth.sdk;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import android.content.Context;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import dev.overtooth.core.Clock;
import dev.overtooth.core.CodecConfig;
import dev.overtooth.core.DuplexSession;
import dev.overtooth.core.LinkQuality;
import dev.overtooth.core.MicController;
import dev.overtooth.core.MicFrame;
import dev.overtooth.core.OvertoothError;
import dev.overtooth.core.OvertoothException;
import dev.overtooth.core.PcmSink;
import dev.overtooth.core.PcmStream;
import dev.overtooth.core.PlayoutEngine;
import dev.overtooth.core.Transport;
import dev.overtooth.sdk.internal.OpusFrameDecoder;
import dev.overtooth.sdk.internal.PhoneMicSource;
import dev.overtooth.sdk.internal.RfcommConnector;

/**
 * One microphone: the microphone of the earbud over Overtooth Duplex, or that of the phone when the earbud cannot be
 * used. Made by {@link Overtooth#openMicrophone}.
 *
 * <p><b>Life cycle.</b> {@link #start()} once, {@link #stop()} once; then make a new one. Stop it when the app no
 * longer needs the microphone (end of the call, {@code onCleared}, {@code onDestroy}): until then it holds a Bluetooth
 * channel and threads. To keep it running while the app is in the background, start it from a foreground service of
 * type {@code microphone}. Bluetooth being switched off, the earbud going out of range and coming back are handled
 * inside; the app only sees the state change.
 *
 * <p><b>Threads.</b> State changes are delivered in order, on the executor given with the listener, or on one internal
 * thread if none was given. Sound arrives on an audio thread: do not block in it and do not touch the user interface
 * from it. Every method of this class may be called from any thread.
 */
public final class OvertoothMic implements AutoCloseable {
    /** Most sound a stream from {@link #openStream} may hold, ms (one minute). Kept out of the public API (0.4.x). */
    static final int MAX_STREAM_BUFFER_MS = 60_000;

    private final MicController controller;
    private final MicOptions options;
    private final OvertoothDevice device;
    private final ConcurrentHashMap<MicListener, MicController.Listener> listeners = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<MicAudioListener, PcmSink> sinks = new ConcurrentHashMap<>();

    OvertoothMic(final Context context, final OvertoothDevice device, final MicOptions given) {
        this.options = given.copy();
        this.options.validate();
        this.device = device;
        final DuplexSession.Options session = new DuplexSession.Options();
        session.preference = options.latency == LatencyMode.LOW_LATENCY ? CodecConfig.Preference.LOW_LATENCY
                : options.latency == LatencyMode.ROBUST ? CodecConfig.Preference.ROBUST : CodecConfig.Preference.BALANCED;
        session.outputRate = options.sampleRate;
        session.autoReconnect = options.autoReconnect;
        session.reconnectTimeoutMs = options.reconnectTimeoutMs;
        session.connectTimeoutMs = options.connectTimeoutMs;
        session.approvalTimeoutMs = options.approvalTimeoutMs;
        session.playout.capMs = options.maxBufferMs;
        session.playout.percentile = options.coverage;
        // the priority the measured engine ran at; Java thread priorities cannot ask for it
        session.audioThreadSetup = () -> android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        final Transport.Connector connector = device != null
                ? new RfcommConnector(context, device.address)
                : () -> {
                    throw new OvertoothException(OvertoothError.SERVICE_NOT_FOUND, "no device was given");
                };
        MicController.Options control = new MicController.Options();
        control.fallback = options.fallback == FallbackMode.NONE ? MicController.Fallback.NONE : MicController.Fallback.USE_FALLBACK;
        control.retryEarbudMs = device == null ? 0 : options.retryEarbudMs;
        control.bridgeWhileReconnecting = options.bridgeWhileReconnecting;
        control.retryUnsupportedMs = device == null ? 0 : options.retryUnsupportedMs;
        controller = new MicController(
                () -> new DuplexSession(connector, OpusFrameDecoder.FACTORY, session, Clock.SYSTEM),
                new PhoneMicSource(context, options.sampleRate), control);
    }

    /**
     * Starts connecting. Returns at once; follow progress with a listener.
     *
     * @throws IllegalStateException if this microphone was already started or stopped
     */
    public void start() {
        controller.start();
    }

    /** Stops the microphone and releases everything. Safe from any thread, from inside a listener, and more than once. */
    public void stop() {
        controller.stop();
    }

    /** Same as {@link #stop()}. */
    @Override
    public void close() {
        stop();
    }

    /**
     * Adds a state listener, called on an internal thread of the SDK. Adding the same listener again replaces it.
     *
     * @param listener called on every change of state
     */
    public void addListener(@NonNull MicListener listener) {
        addListener(null, listener);
    }

    /**
     * Adds a state listener, called on the given executor: pass {@link Overtooth#mainExecutor()} to be called on the
     * main thread. Adding the same listener again replaces it (and its executor).
     *
     * @param executor where to call the listener; null for an internal thread of the SDK
     * @param listener called on every change of state, in order
     */
    public void addListener(@Nullable final Executor executor, @NonNull final MicListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener must not be null");
        MicController.Listener inner = (state, source, error) -> {
            final MicState s = stateOf(state);
            final MicSource from = sourceOf(source);
            if (executor == null) {
                listener.onMicState(s, from, error);
            } else {
                executor.execute(() -> listener.onMicState(s, from, error));
            }
        };
        MicController.Listener previous = listeners.put(listener, inner);
        if (previous != null) controller.removeListener(previous);
        controller.addListener(inner);
    }

    /**
     * Removes a state listener. Does nothing if it was not added.
     *
     * @param listener a listener given to {@code addListener}
     */
    public void removeListener(@NonNull MicListener listener) {
        MicController.Listener inner = listeners.remove(listener);
        if (inner != null) controller.removeListener(inner);
    }

    /**
     * Adds a receiver of microphone sound: mono, 16 bit, at {@link MicOptions#sampleRate}. Several may be added; each
     * gets every block. May be called before or after {@link #start()}. The listener runs on the audio thread: copy
     * what it needs and return quickly.
     *
     * @param listener receives every block of sound
     */
    public void addAudioListener(@NonNull final MicAudioListener listener) {
        if (listener == null) throw new IllegalArgumentException("listener must not be null");
        final MicAudioInfo info = new MicAudioInfo();
        PcmSink sink = (pcm, count, frame) -> {
            info.source = sourceOf(frame.source);
            info.kind = kindOf(frame.kind);
            info.sampleRate = frame.sampleRate;
            info.ageMs = frame.ageMs;
            listener.onMicAudio(pcm, count, info);
        };
        PcmSink previous = sinks.put(listener, sink);
        if (previous != null) controller.removeSink(previous);
        controller.addSink(sink);
    }

    /**
     * Removes a receiver of microphone sound. Does nothing if it was not added.
     *
     * @param listener a listener given to {@link #addAudioListener}
     */
    public void removeAudioListener(@NonNull MicAudioListener listener) {
        PcmSink sink = sinks.remove(listener);
        if (sink != null) controller.removeSink(sink);
    }

    /**
     * Plays the microphone on an audio output (a monitor). Unlike an audio listener, an output also reports how much
     * sound it has waiting, which lets the SDK keep its queue short and steady.
     *
     * @param output the output to play on; the app closes it when done
     */
    public void addOutput(@NonNull AudioTrackSink output) {
        if (output == null) throw new IllegalArgumentException("output must not be null");
        controller.addSink(output.sink);
    }

    /**
     * Stops playing on an output. Does nothing if it was not added.
     *
     * @param output an output given to {@link #addOutput}
     */
    public void removeOutput(@NonNull AudioTrackSink output) {
        if (output == null) return;
        controller.removeSink(output.sink);
    }

    /**
     * The same sound as something to read from, for code that pulls audio. The stream holds at most {@code bufferMs}
     * of sound (40 to 60000); older sound is dropped if the reader is slow. Close it when done.
     *
     * @param bufferMs how much sound the stream may hold, ms (values below 40 count as 40)
     * @return a new stream, already receiving
     * @throws IllegalArgumentException if {@code bufferMs} is above 60000 (one minute; 0.4.3, QA-004:
     *                                  a huge value used to overflow into a 10 ms buffer or run out of memory)
     */
    @NonNull
    public MicStream openStream(int bufferMs) {
        if (bufferMs > MAX_STREAM_BUFFER_MS) {
            throw new IllegalArgumentException("bufferMs must be at most " + MAX_STREAM_BUFFER_MS + ", not " + bufferMs);
        }
        PcmStream inner = new PcmStream(options.sampleRate / 1000 * Math.max(40, bufferMs));
        controller.addSink(inner);
        return new MicStream(this, inner);
    }

    void closeStream(MicStream stream) {
        controller.removeSink(stream.stream);
        stream.stream.close();
    }

    /**
     * Where the microphone is in its life.
     *
     * @return the current state
     */
    @NonNull
    public MicState state() {
        return stateOf(controller.state());
    }

    /**
     * Where the sound comes from when the state is ACTIVE.
     *
     * @return the current source; meaningful only while ACTIVE
     */
    @NonNull
    public MicSource source() {
        return sourceOf(controller.source());
    }

    /**
     * Why the earbud is not in use: the reason of the last fallback or failure.
     *
     * @return the reason, or null while the earbud is in use or before anything went wrong
     */
    @Nullable
    public OvertoothError lastError() {
        return controller.lastError();
    }

    /**
     * Delay, loss and stability of the earbud link, measured on this phone. Cheap; poll it a few times a second.
     *
     * @return a new snapshot; {@link MicQuality#isMeasured()} is false unless the earbud link is streaming
     */
    @NonNull
    public MicQuality quality() {
        LinkQuality q = controller.quality();
        boolean measured = q.state == DuplexSession.State.STREAMING && q.level != LinkQuality.Level.UNKNOWN;
        return new MicQuality(q, measured);
    }

    /**
     * The device this microphone was opened on.
     *
     * @return the device, or null if it was opened for the phone microphone only
     */
    @Nullable
    public OvertoothDevice device() {
        return device;
    }

    static MicState stateOf(MicController.State state) {
        switch (state) {
            case CONNECTING: return MicState.CONNECTING;
            case ACTIVE: return MicState.ACTIVE;
            case RECONNECTING: return MicState.RECONNECTING;
            case STOPPED: return MicState.STOPPED;
            case FAILED: return MicState.FAILED;
            default: return MicState.IDLE;
        }
    }

    static MicSource sourceOf(MicFrame.Source source) {
        return source == MicFrame.Source.PHONE ? MicSource.PHONE : source == MicFrame.Source.LEGACY_HEADSET ? MicSource.LEGACY_HEADSET : MicSource.EARBUD;
    }

    static AudioKind kindOf(PlayoutEngine.Kind kind) {
        switch (kind) {
            case CONCEALED: return AudioKind.CONCEALED;
            case RECOVERED: return AudioKind.RECOVERED;
            case SILENCE: return AudioKind.SILENCE;
            case INSERTED: return AudioKind.INSERTED;
            default: return AudioKind.ORIGINAL;
        }
    }
}
