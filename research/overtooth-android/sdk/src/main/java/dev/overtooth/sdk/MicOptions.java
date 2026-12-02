package dev.overtooth.sdk;

/**
 * How a microphone should behave. The defaults suit a call. Set fields before passing the object to
 * {@link Overtooth#openMicrophone}; the SDK copies it, so later changes have no effect.
 */
public final class MicOptions {
    /** Delay against steadiness. */
    public LatencyMode latency = LatencyMode.BALANCED;

    /** Sample rate of the sound delivered: 16000 or 48000. The earbud sends 16 kHz; 48000 is decoded directly at that rate. */
    public int sampleRate = 16000;

    /** What to do when the device has no Overtooth, or cannot be reached. */
    public FallbackMode fallback = FallbackMode.PHONE_MICROPHONE;

    /** While on the phone microphone because the earbud was unreachable, look for the earbud again this often (ms). 0: never. */
    public long retryEarbudMs = 15_000;

    /**
     * While on the phone microphone because the device did not show the Overtooth service, ask it again this often
     * (ms). What the phone remembers of a device can be out of date. 0: never.
     */
    public long retryUnsupportedMs = 60_000;

    /** Reopen a dropped link automatically. */
    public boolean autoReconnect = true;

    /**
     * When the earbud link drops: false (the default) stays silent in {@link MicState#RECONNECTING} until the link is
     * back or {@code reconnectTimeoutMs} passes, then falls back; true carries on with the phone microphone at once
     * ({@link MicState#ACTIVE} + {@link MicSource#PHONE}, reason LINK_LOST) while the link is reopened, and returns to
     * the earbud as soon as it streams again. Needs the fallback (PHONE_MICROPHONE) and RECORD_AUDIO.
     */
    public boolean bridgeWhileReconnecting = false;

    /** How long a dropped link is given to come back before the fallback takes over (ms). */
    public long reconnectTimeoutMs = 8_000;

    /** How long the first connection may take before the fallback takes over (ms). */
    public long connectTimeoutMs = 8_000;

    /**
     * How long to wait for a device that is present (its audio link is up) but has not accepted the microphone
     * channel yet (ms). Some devices ask their user to approve each connection; this gives them the time. A device
     * that is not present at all still falls back after {@link #connectTimeoutMs}.
     */
    public long approvalTimeoutMs = 30_000;

    /**
     * Upper limit of the jitter buffer above the quickest packets (ms). Past it, a stalled link is concealed instead
     * of delaying the conversation.
     */
    public double maxBufferMs = 60;

    /** Share of packets the jitter buffer aims to cover (0.90 to 0.999). Higher: fewer concealed frames, more delay. */
    public double coverage = 0.99;

    /** The defaults, as listed field by field. Change the fields, then pass the object to {@code openMicrophone}. */
    public MicOptions() {
    }

    MicOptions copy() {
        MicOptions o = new MicOptions();
        o.latency = latency;
        o.sampleRate = sampleRate;
        o.fallback = fallback;
        o.retryEarbudMs = retryEarbudMs;
        o.retryUnsupportedMs = retryUnsupportedMs;
        o.autoReconnect = autoReconnect;
        o.bridgeWhileReconnecting = bridgeWhileReconnecting;
        o.reconnectTimeoutMs = reconnectTimeoutMs;
        o.connectTimeoutMs = connectTimeoutMs;
        o.approvalTimeoutMs = approvalTimeoutMs;
        o.maxBufferMs = maxBufferMs;
        o.coverage = coverage;
        return o;
    }

    /** @throws IllegalArgumentException naming the field that is out of range */
    void validate() {
        if (sampleRate != 16000 && sampleRate != 48000) throw new IllegalArgumentException("sampleRate must be 16000 or 48000, not " + sampleRate);
        if (latency == null) throw new IllegalArgumentException("latency must not be null");
        if (fallback == null) throw new IllegalArgumentException("fallback must not be null");
        if (maxBufferMs < 20 || maxBufferMs > 500) throw new IllegalArgumentException("maxBufferMs must be 20 to 500, not " + maxBufferMs);
        if (coverage < 0.90 || coverage > 0.999) throw new IllegalArgumentException("coverage must be 0.90 to 0.999, not " + coverage);
        if (approvalTimeoutMs < connectTimeoutMs) throw new IllegalArgumentException("approvalTimeoutMs must not be shorter than connectTimeoutMs");
        if (retryEarbudMs < 0 || retryUnsupportedMs < 0 || reconnectTimeoutMs < 0 || connectTimeoutMs < 1000) {
            throw new IllegalArgumentException("times must not be negative, and connectTimeoutMs at least 1000");
        }
    }
}
