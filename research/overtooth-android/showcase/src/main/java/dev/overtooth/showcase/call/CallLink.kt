package dev.overtooth.showcase.call

import dev.overtooth.core.PlayoutEngine
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicLong

/** A voice codec for one direction of one call. */
interface VoiceCodec {
    /** Encodes exactly one frame; null if it failed. */
    fun encode(pcm: ShortArray, samples: Int): ByteArray?

    /** Decodes one packet into `out`, or conceals a missing one when `packet` is null. Returns samples written. */
    fun decode(packet: ByteArray?, out: ShortArray, samples: Int): Int

    fun close()
}

/**
 * A two-way voice link between two phones on the same network, for the Showcase call: UDP, one codec frame per
 * packet, the SDK's playout engine on the receiving side.
 *
 * It is a demonstration link, not a telephone service: there is no server, no encryption and no authentication.
 * Use it on a network you trust. One side hosts (and shows its address), the other joins.
 *
 * Packet: "OTC1", type, 0, sequence (16 bit, little endian), payload.
 * Pure Kotlin (no Android), so the unit tests run two links against each other on one machine.
 */
class CallLink(
    private val codecs: () -> VoiceCodec,
    private val sampleRate: Int = 16_000,
    private val frameMs: Int = 20,
    private val listener: Listener,
) {
    enum class State { IDLE, WAITING, CONNECTED, ENDED }
    enum class End { HUNG_UP, PEER_HUNG_UP, PEER_SILENT, NETWORK_ERROR }

    interface Listener {
        fun onState(state: State, end: End?)

        /** Far-end voice, mono 16 bit at the link's sample rate, about one frame per call. On the link's own thread. */
        fun onVoice(pcm: ShortArray, count: Int)
    }

    class Stats(val sent: Long, val received: Long, val concealed: Long, val holdMs: Double)

    private val frameSamples = sampleRate * frameMs / 1000
    private var socket: DatagramSocket? = null
    @Volatile private var peer: SocketAddress? = null
    @Volatile var state = State.IDLE
        private set
    @Volatile private var lastHeardNs = 0L
    @Volatile private var lastSentNs = 0L
    private val sent = AtomicLong()
    private val received = AtomicLong()
    private var sendSeq = 0
    private var encoder: VoiceCodec? = null
    @Volatile private var engine: PlayoutEngine? = null
    private var receiver: Thread? = null
    private var playout: Thread? = null
    private val sendLock = Any()

    /** Opens a port and waits for the other phone. Returns the port (0 picks a free one). */
    fun host(port: Int = 0): Int {
        val s = try {
            DatagramSocket(port)
        } catch (e: SocketException) {
            DatagramSocket(0)                                  // the usual port is taken: any free one
        }
        open(s)
        setState(State.WAITING, null)
        return s.localPort
    }

    /** Calls a phone that is hosting. */
    fun join(address: InetAddress, port: Int) {
        val s = DatagramSocket()
        peer = InetSocketAddress(address, port)
        open(s)
        setState(State.WAITING, null)
        send(HELLO, 0, EMPTY)
    }

    private fun open(s: DatagramSocket) {
        check(state == State.IDLE) { "a call link is used once" }
        s.soTimeout = 250
        socket = s
        encoder = codecs()
        lastHeardNs = System.nanoTime()
        receiver = Thread({ receive(s) }, "call-receive").apply { isDaemon = true; start() }
    }

    private fun setState(next: State, end: End?) {
        if (state == State.ENDED) return
        state = next
        try {
            listener.onState(next, end)
        } catch (ignored: RuntimeException) {
            // the app's listener must not take the link down
        }
    }

    private fun send(type: Int, seq: Int, payload: ByteArray) {
        val to = peer ?: return
        val s = socket ?: return
        val data = ByteArray(HEADER + payload.size)
        MAGIC.copyInto(data)
        data[4] = type.toByte()
        data[6] = seq.toByte()
        data[7] = (seq shr 8).toByte()
        payload.copyInto(data, HEADER)
        try {
            synchronized(sendLock) { s.send(DatagramPacket(data, data.size, to)) }
            lastSentNs = System.nanoTime()
        } catch (e: Exception) {
            // a send that fails is a lost packet; a dead network shows up as silence from the peer
        }
    }

    /** Sends one frame of this side's voice ([frameSamples] samples). Call it once per frame, from one thread. */
    fun sendVoice(pcm: ShortArray) {
        if (state != State.CONNECTED) return
        val packet = encoder?.encode(pcm, frameSamples) ?: return
        send(AUDIO, sendSeq, packet)
        sendSeq = (sendSeq + 1) and 0xFFFF
        sent.incrementAndGet()
    }

    val samplesPerFrame: Int get() = frameSamples

    private fun receive(s: DatagramSocket) {
        val buffer = ByteArray(1500)
        var nextHello = 0L
        while (state != State.ENDED) {
            val now = System.nanoTime()
            if (state == State.WAITING && peer != null && now >= nextHello) {     // joining: knock until answered
                send(HELLO, 0, EMPTY)
                nextHello = now + 300_000_000L
            }
            if (state == State.CONNECTED && now - lastHeardNs > SILENT_NS) {
                finish(End.PEER_SILENT)
                return
            }
            // A side that is not sending voice must still be heard from, or the other side takes it for gone.
            // (It used to say so only when it received nothing itself, which is exactly when nobody is listening.)
            if (state == State.CONNECTED && now - lastSentNs > KEEPALIVE_NS) send(KEEPALIVE, 0, EMPTY)
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                s.receive(packet)
            } catch (e: SocketTimeoutException) {
                continue
            } catch (e: SocketException) {
                if (state != State.ENDED) finish(End.NETWORK_ERROR)
                return
            }
            if (packet.length < HEADER || !MAGIC.indices.all { buffer[it] == MAGIC[it] }) continue
            val from = packet.socketAddress
            val type = buffer[4].toInt()
            if (peer != null && from != peer) continue        // one peer per link: ignore everyone else
            when (type) {
                HELLO -> {
                    if (peer == null) peer = from
                    send(HELLO_ACK, 0, EMPTY)
                    connected()
                }
                HELLO_ACK -> connected()
                AUDIO -> {
                    connected()
                    val seq = (buffer[6].toInt() and 0xFF) or ((buffer[7].toInt() and 0xFF) shl 8)
                    engine?.offer(seq, buffer.copyOfRange(HEADER, packet.length), System.nanoTime())
                    received.incrementAndGet()
                }
                BYE -> {
                    finish(End.PEER_HUNG_UP)
                    return
                }
            }
            lastHeardNs = System.nanoTime()
        }
    }

    private fun connected() {
        if (state != State.WAITING) return
        val settings = PlayoutEngine.Settings().apply {
            frameMs = this@CallLink.frameMs
            initialHoldMs = 60.0
        }
        engine = PlayoutEngine(settings, null)
        playout = Thread({ play() }, "call-playout").apply { isDaemon = true; start() }
        lastHeardNs = System.nanoTime()
        setState(State.CONNECTED, null)
    }

    private fun play() {
        val decoder = codecs()
        val pcm = ShortArray(frameSamples)
        val block = ShortArray(frameSamples * 2 + 8)
        var previous: Short = 0
        var frac = 0.0
        try {
            val e = engine ?: return
            while (state == State.CONNECTED && !e.started()) Thread.sleep(5)
            while (state == State.CONNECTED) {
                val wait = e.dueNs() - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
                val slot = e.next(System.nanoTime())
                val got = decoder.decode(if (slot.kind == PlayoutEngine.Kind.ORIGINAL) slot.packet else null, pcm, frameSamples)
                if (got < 0 || slot.kind == PlayoutEngine.Kind.SILENCE) pcm.fill(0)
                // stretch the frame to its tick, as the SDK does for the earbud microphone
                var pos = frac
                var count = 0
                while (pos < frameSamples && count < block.size) {
                    val whole = pos.toInt()
                    val part = pos - whole
                    val a = if (whole == 0) previous.toInt() else pcm[whole - 1].toInt()
                    val b = pcm[whole].toInt()
                    block[count++] = Math.round(a + (b - a) * part).toInt().toShort()
                    pos += slot.ratio
                }
                frac = pos - frameSamples
                previous = pcm[frameSamples - 1]
                listener.onVoice(block, count)
            }
        } catch (ignored: InterruptedException) {
            // the call is ending
        } finally {
            decoder.close()
        }
    }

    private fun finish(end: End, closeSocket: Boolean = true) {
        if (state == State.ENDED) return
        setState(State.ENDED, end)
        state = State.ENDED
        playout?.interrupt()
        if (closeSocket) socket?.close()
        encoder?.close()
    }

    /** Ends the call from this side. Safe to call more than once. */
    fun hangUp() {
        if (state == State.ENDED) return
        val sayGoodbye = state == State.CONNECTED
        finish(End.HUNG_UP, closeSocket = false)
        // The goodbye goes out from a thread of its own: this may be called from a user-interface thread, where
        // Android forbids network calls (and the failure would be silent, leaving the other phone waiting).
        Thread({
            if (sayGoodbye) repeat(3) { send(BYE, 0, EMPTY) }               // UDP: say it three times
            socket?.close()
        }, "call-goodbye").apply { isDaemon = true; start() }
    }

    fun stats(): Stats {
        val s = engine?.stats()
        return Stats(sent.get(), received.get(), (s?.concealed ?: 0) + (s?.silence ?: 0), s?.holdMs ?: Double.NaN)
    }

    companion object {
        private val MAGIC = byteArrayOf('O'.code.toByte(), 'T'.code.toByte(), 'C'.code.toByte(), '1'.code.toByte())
        private const val HEADER = 8
        private const val HELLO = 1
        private const val HELLO_ACK = 2
        private const val AUDIO = 3
        private const val BYE = 4
        private const val KEEPALIVE = 5
        private const val SILENT_NS = 5_000_000_000L
        private const val KEEPALIVE_NS = 1_000_000_000L
        private val EMPTY = ByteArray(0)
        const val DEFAULT_PORT = 47_600

        /** Parses "192.168.1.20:47600" or "192.168.1.20" (default port). Null if it is not an address. */
        fun parseAddress(text: String): Pair<String, Int>? {
            val t = text.trim()
            if (t.isEmpty()) return null
            val host = t.substringBefore(':')
            val port = if (t.contains(':')) t.substringAfter(':').toIntOrNull() ?: return null else DEFAULT_PORT
            if (port !in 1..65535) return null
            val parts = host.split('.')
            if (parts.size != 4 || parts.any { (it.toIntOrNull() ?: -1) !in 0..255 }) return null
            return host to port
        }
    }
}
