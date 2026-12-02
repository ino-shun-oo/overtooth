package dev.overtooth.showcase.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import dev.overtooth.core.OvertoothError
import dev.overtooth.core.OvertoothException
import dev.overtooth.sdk.LatencyMode
import dev.overtooth.sdk.MicAudioListener
import dev.overtooth.sdk.MicQuality
import dev.overtooth.sdk.MicSource
import dev.overtooth.sdk.MicState
import dev.overtooth.sdk.LegacyHeadsetMic
import dev.overtooth.sdk.MicOptions
import dev.overtooth.sdk.OpusCodec
import dev.overtooth.sdk.Overtooth
import dev.overtooth.sdk.OvertoothDevice
import dev.overtooth.sdk.OvertoothMic
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * A call as the Showcase makes it: a microphone from the Overtooth SDK, a far end (this phone's own echo, or another
 * phone on the network), and the far end's voice played as media so that it shares the stereo link with the music.
 *
 * This file is also the reference for using the SDK in an app: the microphone is ten lines in [startMic].
 */
class CallEngine(private val context: Context, private val onChanged: () -> Unit) {

    enum class Kind { ECHO, HOST, JOIN }
    enum class Phase { IDLE, CONNECTING, WAITING_FOR_PEER, ACTIVE, ENDED }
    enum class Mode { OVERTOOTH, LEGACY }

    private val overtooth = Overtooth.get(context)
    private val legacy = LegacyHeadsetMic(context)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    @Volatile var phase = Phase.IDLE; private set
    @Volatile var kind = Kind.ECHO; private set
    @Volatile var mode = Mode.OVERTOOTH; private set
    @Volatile var micState = MicState.IDLE; private set
    @Volatile var micSource = MicSource.EARBUD; private set
    @Volatile var micError: OvertoothError? = null; private set
    @Volatile var end: CallLink.End? = null; private set
    @Volatile var hostAddress: String? = null; private set
    @Volatile var muted = false; private set
    @Volatile var legacyFailed = false; private set
    /** True after an echo call was refused because the sound would come out of the phone speaker. */
    @Volatile var echoNeedsHeadset = false; private set
    /** Peak levels since the last read, 0..1: this side's microphone and the far end's voice. */
    @Volatile private var micPeak = 0f
    @Volatile private var voicePeak = 0f

    private var mic: OvertoothMic? = null
    private var link: CallLink? = null
    private var output: VoiceOutput? = null
    private var device: OvertoothDevice? = null
    private var latency = LatencyMode.BALANCED
    private var voiceVolume = 0.9f
    /** For tests with an earbud that asks its user to approve each connection (the Raspberry Pi prototype). 0: SDK default. */
    var connectTimeoutMs = 0L

    // microphone PCM is cut into 20 ms frames for the far end
    private val frame = ShortArray(FRAME)
    private var filled = 0
    // echo: one second of frames
    private val echo = Array(ECHO_FRAMES) { ShortArray(FRAME) }
    private var echoAt = 0

    private fun changed() {
        main.post(onChanged)
    }

    /** Receives every block of microphone PCM from the SDK, whatever the source. Audio thread. */
    private val micSink = MicAudioListener { pcm, count, info ->
        var peak = 0
        for (i in 0 until count) peak = max(peak, abs(pcm[i].toInt()))
        micPeak = max(micPeak, peak / 32768f)
        if (info.sampleRate() != RATE) return@MicAudioListener
        var at = 0
        while (at < count) {
            val n = minOf(count - at, FRAME - filled)
            System.arraycopy(pcm, at, frame, filled, n)
            filled += n
            at += n
            if (filled == FRAME) {
                filled = 0
                if (muted) frame.fill(0)
                when (kind) {
                    Kind.ECHO -> {
                        val delayed = echo[echoAt]
                        output?.offer(delayed.copyOf())        // what was said a second ago
                        System.arraycopy(frame, 0, delayed, 0, FRAME)
                        echoAt = (echoAt + 1) % ECHO_FRAMES
                    }
                    else -> link?.sendVoice(frame)
                }
            }
        }
    }

    /**
     * Starts a call.
     *
     * @param device     the headset to take the microphone from, or null for the phone microphone
     * @param latency    delay against steadiness, passed to the SDK
     * @param address    for [Kind.JOIN], the hosting phone's "ip:port"
     */
    fun start(kind: Kind, device: OvertoothDevice?, latency: LatencyMode, address: Pair<String, Int>? = null) {
        if (phase != Phase.IDLE && phase != Phase.ENDED) return
        // An echo call on the phone speaker would feed the returning voice back into the microphone, once a second, for ever.
        echoNeedsHeadset = kind == Kind.ECHO && !overtooth.headsetOutputPresent()
        if (echoNeedsHeadset) return changed()
        this.kind = kind
        this.device = device
        this.latency = latency
        end = null
        micError = null
        legacyFailed = false
        muted = false
        filled = 0
        echo.forEach { it.fill(0) }
        phase = Phase.CONNECTING
        output = VoiceOutput(mode == Mode.LEGACY, voiceVolume) { voicePeak = max(voicePeak, it) }
        when (kind) {
            Kind.ECHO -> Unit
            Kind.HOST, Kind.JOIN -> {
                val l = CallLink({ OpusVoice() }, RATE, 20, object : CallLink.Listener {
                    override fun onState(state: CallLink.State, end: CallLink.End?) {
                        android.util.Log.i("ShowcaseCall", "link " + state + (end?.let { " " + it } ?: ""))
                        when (state) {
                            CallLink.State.WAITING -> phase = Phase.WAITING_FOR_PEER
                            CallLink.State.CONNECTED -> phase = Phase.ACTIVE
                            CallLink.State.ENDED -> main.post { finish(end) }
                            else -> Unit
                        }
                        changed()
                    }

                    override fun onVoice(pcm: ShortArray, count: Int) {
                        output?.offer(pcm.copyOf(count))
                    }
                })
                link = l
                try {
                    if (kind == Kind.HOST) {
                        val port = l.host(CallLink.DEFAULT_PORT)
                        hostAddress = localAddress()?.let { "$it:$port" }
                    } else {
                        val (host, port) = address ?: return finish(CallLink.End.NETWORK_ERROR)
                        Thread({
                            try {
                                l.join(InetAddress.getByName(host), port)
                            } catch (e: Exception) {
                                main.post { finish(CallLink.End.NETWORK_ERROR) }
                            }
                        }, "call-join").start()
                    }
                } catch (e: Exception) {
                    return finish(CallLink.End.NETWORK_ERROR)
                }
            }
        }
        startMic()
        changed()
    }

    /** The whole of the SDK integration: open a microphone on the device, listen for state and PCM, start. */
    private fun startMic() {
        if (mode == Mode.LEGACY) {
            try {
                legacy.start(micSink)
                micState = MicState.ACTIVE
                micSource = MicSource.LEGACY_HEADSET
                micError = null
                if (kind == Kind.ECHO) phase = Phase.ACTIVE
            } catch (e: OvertoothException) {
                legacyFailed = true                            // no hands-free headset: stay on Overtooth
                mode = Mode.OVERTOOTH
                output?.close()
                output = VoiceOutput(false, voiceVolume) { voicePeak = max(voicePeak, it) }
                startMic()
            }
            return
        }
        val m = overtooth.openMicrophone(device, micOptions(latency, connectTimeoutMs))
        m.addListener { state, source, error ->
            micState = state
            micSource = source
            micError = error
            if (state == MicState.ACTIVE && kind == Kind.ECHO && phase == Phase.CONNECTING) phase = Phase.ACTIVE
            changed()
        }
        m.addAudioListener(micSink)
        m.start()
        mic = m
    }

    private fun stopMic() {
        mic?.stop()
        mic = null
        legacy.stop()
        micState = MicState.IDLE
    }

    /** Switches between Overtooth and the conventional hands-free link while the call goes on. */
    fun setMode(next: Mode) {
        if (next == mode) return
        mode = next
        legacyFailed = false
        if (phase == Phase.IDLE || phase == Phase.ENDED) return changed()
        stopMic()
        output?.close()
        output = VoiceOutput(mode == Mode.LEGACY, voiceVolume) { voicePeak = max(voicePeak, it) }
        startMic()
        changed()
    }

    fun setMuted(value: Boolean) {
        muted = value
        changed()
    }

    /** 0..1. Only the far end's voice: the music has its own volume. */
    fun setVoiceVolume(value: Float) {
        voiceVolume = value.coerceIn(0f, 1f)
        output?.setVolume(voiceVolume)
    }

    fun voiceVolume() = voiceVolume

    fun hangUp() = finish(CallLink.End.HUNG_UP)

    private fun finish(reason: CallLink.End?) {
        if (phase == Phase.IDLE || phase == Phase.ENDED) return
        link?.stats()?.let {
            android.util.Log.i("ShowcaseCall", "ended=" + reason + " kind=" + kind + " sent=" + it.sent + " received=" + it.received + " concealed=" + it.concealed + " hold_ms=" + it.holdMs)
        }
        phase = Phase.ENDED
        end = reason
        link?.hangUp()
        link = null
        stopMic()
        output?.close()
        output = null
        hostAddress = null
        if (reason == CallLink.End.HUNG_UP) phase = Phase.IDLE
        changed()
    }

    /** Clears the "call ended" notice. */
    fun acknowledgeEnd() {
        if (phase == Phase.ENDED) {
            phase = Phase.IDLE
            changed()
        }
    }

    /** Figures of the earbud link from the SDK, or null when the earbud microphone is not in use. */
    fun quality(): MicQuality? {
        val m = mic ?: return null
        return if (mode == Mode.OVERTOOTH && micSource == MicSource.EARBUD) m.quality() else null
    }

    fun legacyHeadsetPresent() = legacy.headsetPresent()

    /** Peak levels since the last call (microphone, far-end voice), 0..1; reading resets them. */
    fun takeLevels(): Pair<Float, Float> {
        val out = micPeak to voicePeak
        micPeak = 0f
        voicePeak = 0f
        return out
    }

    fun release() {
        finish(CallLink.End.HUNG_UP)
    }

    /** This phone's address on the local network, or null without one. */
    private fun localAddress(): String? = try {
        NetworkInterface.getNetworkInterfaces().asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.asSequence() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { it.isSiteLocalAddress }?.hostAddress
    } catch (e: Exception) {
        null
    }

    /** Opus for the call between two phones, with the SDK's own libopus: 16 kHz, 24 kbit/s, 20 ms. */
    private class OpusVoice : VoiceCodec {
        private val encoder = OpusCodec.Encoder(RATE, 24_000, false)
        private val decoder = OpusCodec.Decoder(RATE)
        override fun encode(pcm: ShortArray, samples: Int) = encoder.encode(pcm, samples)
        override fun decode(packet: ByteArray?, out: ShortArray, samples: Int) = decoder.decode(packet, out, samples)
        override fun close() {
            encoder.close()
            decoder.close()
        }
    }

    /**
     * Plays the far end's voice. With Overtooth it is media, like the music, and so stays on the stereo link. In the
     * conventional mode it is call audio, which is what sends it down the hands-free link.
     */
    private class VoiceOutput(callAudio: Boolean, volume: Float, private val onLevel: (Float) -> Unit) {
        private val queue = ArrayBlockingQueue<ShortArray>(25)
        private val track: AudioTrack
        @Volatile private var open = true
        private val thread: Thread

        init {
            val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(if (callAudio) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
                )
                .setBufferSizeInBytes(max(min, RATE / 1000 * 2 * 80))
                .setTransferMode(AudioTrack.MODE_STREAM).build()
            track.setVolume(volume)
            track.play()
            thread = Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
                try {
                    while (open) {
                        val block = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        var peak = 0
                        for (v in block) peak = max(peak, abs(v.toInt()))
                        onLevel(peak / 32768f)
                        track.write(block, 0, block.size)
                    }
                } catch (ignored: InterruptedException) {
                    // closing
                } catch (ignored: IllegalStateException) {
                    // the track was released under us while closing
                }
            }, "showcase-voice-out").apply { isDaemon = true; start() }
        }

        /** Never blocks the caller: if the output is behind, the oldest waiting block is dropped. */
        fun offer(block: ShortArray) {
            if (!open) return
            while (!queue.offer(block)) queue.poll()
        }

        fun setVolume(value: Float) {
            if (open) track.setVolume(value)
        }

        fun close() {
            if (!open) return
            open = false
            thread.interrupt()
            try {
                thread.join(300)
            } catch (ignored: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            try {
                track.stop()
            } catch (ignored: IllegalStateException) {
                // already stopped
            }
            track.release()
        }
    }

    companion object {
        /**
         * The microphone options for a call. [connectTimeoutOverrideMs] is the test remote control's value; 0 keeps the
         * SDK's defaults. (Inside `MicOptions().apply { }` a bare `connectTimeoutMs` means the option, not the engine's
         * value: that slip made every call without the override set a timeout of 0, which the SDK rejects.)
         */
        fun micOptions(latency: LatencyMode, connectTimeoutOverrideMs: Long): MicOptions {
            val o = MicOptions()
            o.latency = latency
            // in a call, a gap of several seconds while the earbud link is reopened is worse than the phone microphone:
            // carry on with the phone microphone at once and return to the earbud when it is back (SDK 0.4.0)
            o.bridgeWhileReconnecting = true
            if (connectTimeoutOverrideMs > 0) {
                o.connectTimeoutMs = connectTimeoutOverrideMs
                o.reconnectTimeoutMs = connectTimeoutOverrideMs
                o.approvalTimeoutMs = maxOf(o.approvalTimeoutMs, connectTimeoutOverrideMs)
            }
            return o
        }

        const val RATE = 16_000
        private const val FRAME = RATE / 50                    // 20 ms
        private const val ECHO_FRAMES = 50                     // one second
    }
}
