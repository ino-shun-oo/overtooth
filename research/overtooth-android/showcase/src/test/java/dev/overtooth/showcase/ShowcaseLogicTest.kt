package dev.overtooth.showcase

import dev.overtooth.showcase.audio.DemoTrack
import dev.overtooth.showcase.call.CallLink
import dev.overtooth.showcase.call.VoiceCodec
import dev.overtooth.showcase.i18n.Lang
import dev.overtooth.showcase.i18n.T
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The parts of the Showcase that need no phone: the demo track, the call link, the texts. Run on the build machine. */
class ShowcaseLogicTest {

    // ---------------------------------------------------------------- demo track

    private val track: ShortArray by lazy { DemoTrack.render() }

    /** Energy of one channel at one frequency over a stretch of the track (Goertzel-like, direct sum). */
    private fun energyAt(samples: ShortArray, channel: Int, hz: Double, from: Int, count: Int): Double {
        var re = 0.0
        var im = 0.0
        for (k in 0 until count) {
            val v = samples[2 * (from + k) + channel] / 32768.0
            val a = 2 * PI * hz * k / DemoTrack.SAMPLE_RATE
            re += v * cos(a)
            im += v * sin(a)
        }
        return (re * re + im * im) / count
    }

    @Test
    fun demoTrackIsStereoLoudEnoughAndNeverClips() {
        assertEquals(DemoTrack.SAMPLE_RATE * DemoTrack.SECONDS * 2, track.size)
        var peak = 0
        var sumL = 0.0
        var sumR = 0.0
        var sumDiff = 0.0
        for (i in 0 until track.size / 2) {
            val l = track[2 * i].toInt()
            val r = track[2 * i + 1].toInt()
            peak = maxOf(peak, abs(l), abs(r))
            sumL += l.toDouble() * l
            sumR += r.toDouble() * r
            sumDiff += (l - r).toDouble() * (l - r)
        }
        val n = track.size / 2
        assertTrue("peak $peak leaves headroom", peak in 20000..28000)
        val rmsL = sqrt(sumL / n)
        val rmsR = sqrt(sumR / n)
        assertTrue("both channels carry sound: $rmsL $rmsR", rmsL > 1500 && rmsR > 1500)
        assertTrue("channels are balanced", abs(rmsL - rmsR) / rmsL < 0.25)
        // the difference between the ears is a large part of the signal: this is what a mono link throws away
        assertTrue("side energy ${sqrt(sumDiff / n)} against $rmsL", sqrt(sumDiff / n) > 0.5 * rmsL)
    }

    @Test
    fun pluckedNotesAlternateBetweenTheEars() {
        val (l, r) = DemoTrack.envelope(track)
        assertEquals(DemoTrack.SECONDS * 1000 / DemoTrack.ENVELOPE_MS, l.size)
        var leftLouder = 0
        var rightLouder = 0
        for (i in l.indices) {
            if (l[i] > r[i] * 1.15f) leftLouder++
            if (r[i] > l[i] * 1.15f) rightLouder++
        }
        assertTrue("left-heavy moments $leftLouder, right-heavy $rightLouder", leftLouder > 60 && rightLouder > 60)
        assertTrue(l.all { it in 0f..1f } && r.all { it in 0f..1f })
    }

    @Test
    fun theLoopJoinsWithoutAClick() {
        val n = track.size / 2
        var worstInside = 0
        for (i in n / 2 until n / 2 + 4000) worstInside = maxOf(worstInside, abs(track[2 * i] - track[2 * i - 2]))
        val seam = abs(track[0] - track[2 * (n - 1)])
        assertTrue("step at the seam $seam against $worstInside inside", seam <= worstInside * 3 + 600)
    }

    @Test
    fun handsFreeSimulationIsMonoAndBandLimited() {
        val sim = DemoTrack.handsFreeSimulation(track, 7000.0)
        assertEquals(track.size, sim.size)
        for (i in 0 until sim.size / 2 step 97) assertEquals(sim[2 * i], sim[2 * i + 1])
        val from = DemoTrack.SAMPLE_RATE * 3
        val count = DemoTrack.SAMPLE_RATE / 2
        // a plucked harmonic region well above the edge is all but gone; the body of the music is kept
        val highBefore = (9000..14000 step 500).sumOf { energyAt(track, 0, it.toDouble(), from, count) + energyAt(track, 1, it.toDouble(), from, count) }
        val highAfter = (9000..14000 step 500).sumOf { 2 * energyAt(sim, 0, it.toDouble(), from, count) }
        val lowBefore = (200..2000 step 100).sumOf { energyAt(track, 0, it.toDouble(), from, count) + energyAt(track, 1, it.toDouble(), from, count) }
        val lowAfter = (200..2000 step 100).sumOf { 2 * energyAt(sim, 0, it.toDouble(), from, count) }
        assertTrue("above the edge: $highAfter of $highBefore", highAfter < highBefore * 0.02 + 1e-9)
        assertTrue("below the edge: $lowAfter of $lowBefore", lowAfter > lowBefore * 0.2)
    }

    @Test
    fun wavFileHasACorrectHeader() {
        val file = File.createTempFile("overtooth-demo", ".wav")
        try {
            val short = track.copyOf(48000 * 2)
            DemoTrack.writeWav(file, short)
            val bytes = file.readBytes()
            assertEquals(44 + short.size * 2, bytes.size)
            assertEquals("RIFF", String(bytes, 0, 4))
            assertEquals("WAVE", String(bytes, 8, 4))
            assertEquals(2, bytes[22].toInt())                               // channels
            assertEquals(48000, (bytes[24].toInt() and 0xFF) or ((bytes[25].toInt() and 0xFF) shl 8))
            assertEquals(16, bytes[34].toInt())
        } finally {
            file.delete()
        }
    }

    private fun levelBytes(levels: Pair<FloatArray, FloatArray>): ByteArray {
        val buffer = java.nio.ByteBuffer.allocate(4 + levels.first.size * 8)
        buffer.putInt(levels.first.size)
        levels.first.forEach { buffer.putFloat(it) }
        levels.second.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    /** Used by tools/make_demo_assets.py: with OVERTOOTH_DEMO_OUT set, writes the files the app bundles. */
    @Test
    fun writeDemoFilesWhenAsked() {
        val out = System.getenv("OVERTOOTH_DEMO_OUT") ?: return
        val dir = File(out).apply { mkdirs() }
        DemoTrack.writeWav(File(dir, "demo_stereo.wav"), track)
        DemoTrack.writeWav(File(dir, "demo_handsfree.wav"), DemoTrack.handsFreeSimulation(track))
        File(dir, "demo_levels.bin").writeBytes(levelBytes(DemoTrack.envelope(track)))
    }

    @Test
    fun bundledDemoMatchesTheGenerator() {
        val raw = File("src/main/res/raw")
        val levels = File(raw, "demo_levels.dat")
        assertTrue("run tools/make_demo_assets.py: ${levels.absolutePath} is missing", levels.exists())
        assertTrue(File(raw, "demo_stereo.flac").length() > 100_000)
        assertTrue(File(raw, "demo_handsfree.flac").length() > 50_000)
        // the envelope is derived from every sample of the track: if it matches, the bundled audio is this track
        assertTrue("the bundled demo is out of date: run tools/make_demo_assets.py",
            levels.readBytes().contentEquals(levelBytes(DemoTrack.envelope(track))))
    }

    // ---------------------------------------------------------------- call link

    /** A stand-in codec: a frame travels as its first sample. Concealment gives -1. */
    private class MarkerCodec : VoiceCodec {
        override fun encode(pcm: ShortArray, samples: Int): ByteArray = byteArrayOf(pcm[0].toByte(), (pcm[0].toInt() shr 8).toByte())
        override fun decode(packet: ByteArray?, out: ShortArray, samples: Int): Int {
            val v: Short = if (packet == null) -1 else ((packet[0].toInt() and 0xFF) or (packet[1].toInt() shl 8)).toShort()
            out.fill(v, 0, samples)
            return samples
        }

        override fun close() {}
    }

    private class Side : CallLink.Listener {
        val states = CopyOnWriteArrayList<String>()
        val heard = CopyOnWriteArrayList<Short>()
        val samples = AtomicLong()
        override fun onState(state: CallLink.State, end: CallLink.End?) {
            states.add(if (end == null) state.name else "${state.name}/${end.name}")
        }

        override fun onVoice(pcm: ShortArray, count: Int) {
            samples.addAndGet(count.toLong())
            if (heard.isEmpty() || heard.last() != pcm[count / 2]) heard.add(pcm[count / 2])
        }

        fun await(entry: String, millis: Long): Boolean {
            val end = System.currentTimeMillis() + millis
            while (System.currentTimeMillis() < end) {
                if (states.contains(entry)) return true
                Thread.sleep(10)
            }
            return false
        }
    }

    private fun talk(link: CallLink, marker: Int, frames: Int) {
        // paced against the clock, like a microphone: a plain sleep(20) lasts 31 ms on Windows and would starve the far end
        val pcm = ShortArray(link.samplesPerFrame)
        var due = System.nanoTime()
        for (f in 0 until frames) {
            pcm.fill((marker + f).toShort())
            link.sendVoice(pcm)
            due += 20_000_000L
            while (System.nanoTime() < due) Thread.sleep(1)
        }
    }

    @Test
    fun twoPhonesHearEachOtherAndHangUp() {
        val a = Side()
        val b = Side()
        val host = CallLink({ MarkerCodec() }, listener = a)
        val guest = CallLink({ MarkerCodec() }, listener = b)
        val port = host.host(0)
        assertEquals(CallLink.State.WAITING, host.state)
        guest.join(InetAddress.getLoopbackAddress(), port)
        assertTrue("host connected", a.await("CONNECTED", 3000))
        assertTrue("guest connected", b.await("CONNECTED", 3000))

        val t1 = Thread { talk(host, 1000, 60) }
        val t2 = Thread { talk(guest, 5000, 60) }
        t1.start(); t2.start(); t1.join(); t2.join()
        Thread.sleep(300)
        // each side heard the other's markers, in order, nearly all of them
        val fromHost = b.heard.filter { it in 1000..1059 }
        val fromGuest = a.heard.filter { it in 5000..5059 }
        assertTrue("guest heard ${fromHost.size} of 60", fromHost.size >= 50)
        assertTrue("host heard ${fromGuest.size} of 60", fromGuest.size >= 50)
        assertEquals(fromHost.sorted(), fromHost)
        assertEquals(fromGuest.sorted(), fromGuest)
        assertTrue(host.stats().sent >= 60 && host.stats().received >= 50)

        guest.hangUp()
        assertTrue("host is told", a.await("ENDED/PEER_HUNG_UP", 2000))
        assertTrue(b.states.contains("ENDED/HUNG_UP"))
        host.hangUp()                                                        // harmless after the end
        assertEquals(CallLink.State.ENDED, host.state)
    }

    /**
     * How long a frame takes from one link to the other on one machine: the playout hold of the receiving side plus
     * thread scheduling. No network, no codec delay (the stand-in codec has none), no audio device.
     */
    @Test
    fun delayBetweenTwoLinksOnOneMachine() {
        val sentAt = java.util.concurrent.ConcurrentHashMap<Short, Long>()
        val delays = CopyOnWriteArrayList<Double>()
        val listener = object : CallLink.Listener {
            override fun onState(state: CallLink.State, end: CallLink.End?) {}
            override fun onVoice(pcm: ShortArray, count: Int) {
                val t = sentAt.remove(pcm[count / 2]) ?: return
                delays.add((System.nanoTime() - t) / 1e6)
            }
        }
        val a = Side()
        val host = CallLink({ MarkerCodec() }, listener = a)
        val guest = CallLink({ MarkerCodec() }, listener = listener)
        guest.join(InetAddress.getLoopbackAddress(), host.host(0))
        assertTrue(a.await("CONNECTED", 3000))
        val pcm = ShortArray(host.samplesPerFrame)
        var due = System.nanoTime()
        for (f in 0 until 500) {                                           // ten seconds
            val marker = (1000 + f).toShort()
            pcm.fill(marker)
            sentAt[marker] = System.nanoTime()
            host.sendVoice(pcm)
            due += 20_000_000L
            while (System.nanoTime() < due) Thread.sleep(1)
        }
        Thread.sleep(300)
        // the guest never spoke: the call must have survived on its keep-alives alone
        assertEquals(CallLink.State.CONNECTED, host.state)
        assertTrue("received ${guest.stats().received} of 500", guest.stats().received > 480)
        host.hangUp()
        guest.hangUp()
        val settled = delays.drop(delays.size / 3).sorted()               // after the hold has settled
        assertTrue("frames timed: ${settled.size}", settled.size > 200)
        val median = settled[settled.size / 2]
        val p95 = settled[(settled.size * 0.95).toInt()]
        println("CALL_DELAY_ONE_MACHINE median_ms=%.1f p95_ms=%.1f frames=%d".format(java.util.Locale.US, median, p95, settled.size))
        assertTrue("median $median ms", median < 80.0)
        assertTrue("p95 $p95 ms", p95 < 120.0)
    }

    @Test
    fun aPeerThatVanishesEndsTheCall() {
        val a = Side()
        val b = Side()
        val host = CallLink({ MarkerCodec() }, listener = a)
        val port = host.host(0)
        // a guest that says hello and then disappears without a goodbye: a raw socket
        java.net.DatagramSocket().use { raw ->
            val hello = byteArrayOf('O'.code.toByte(), 'T'.code.toByte(), 'C'.code.toByte(), '1'.code.toByte(), 1, 0, 0, 0)
            raw.send(java.net.DatagramPacket(hello, hello.size, InetAddress.getLoopbackAddress(), port))
            assertTrue(a.await("CONNECTED", 2000))
        }
        assertTrue("silence is noticed", a.await("ENDED/PEER_SILENT", 8000))
        assertNotNull(b)
    }

    @Test
    fun strangersAndJunkAreIgnored() {
        val a = Side()
        val host = CallLink({ MarkerCodec() }, listener = a)
        val port = host.host(0)
        // a second host on the same port falls back to a free one instead of failing
        val other = CallLink({ MarkerCodec() }, listener = Side())
        assertTrue(other.host(port) != port)
        other.hangUp()
        java.net.DatagramSocket().use { raw ->
            val junk = "hello there".toByteArray()
            raw.send(java.net.DatagramPacket(junk, junk.size, InetAddress.getLoopbackAddress(), port))
            Thread.sleep(200)
            assertEquals(CallLink.State.WAITING, host.state)
        }
        host.hangUp()
        assertTrue(a.states.contains("ENDED/HUNG_UP"))
    }

    @Test
    fun addressesAreParsedStrictly() {
        assertEquals("192.168.1.20" to 47600, CallLink.parseAddress("192.168.1.20"))
        assertEquals("10.0.0.5" to 5000, CallLink.parseAddress(" 10.0.0.5:5000 "))
        assertNull(CallLink.parseAddress(""))
        assertNull(CallLink.parseAddress("192.168.1"))
        assertNull(CallLink.parseAddress("192.168.1.300"))
        assertNull(CallLink.parseAddress("192.168.1.20:99999"))
        assertNull(CallLink.parseAddress("example.com:80"))
    }

    // ---------------------------------------------------------------- texts

    @Test
    fun everyTextExistsInBothLanguagesWithTheSamePlaceholders() {
        for (t in T.values()) {
            assertTrue("${t.name} ja", t.get(Lang.JA).isNotBlank())
            assertTrue("${t.name} en", t.get(Lang.EN).isNotBlank())
            val ja = Regex("%s").findAll(t.ja).count()
            val en = Regex("%s").findAll(t.en).count()
            assertEquals("${t.name} placeholders", ja, en)
        }
        // texts that are not names or units must actually differ between the languages
        val same = T.values().filter { it.ja == it.en }.map { it.name }.toSet()
        val allowed = setOf("AppName", "ModeOvertooth", "LangJa", "LangEn", "Ms", "Percent", "Kbps", "Ppm")
        assertEquals(emptySet<String>(), same - allowed)
    }
}
