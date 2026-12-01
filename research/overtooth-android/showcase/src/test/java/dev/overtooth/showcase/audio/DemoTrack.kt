package dev.overtooth.showcase.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The music the Showcase plays out of the box: a 32-second stereo loop made by this code, so the app ships no
 * recording made by anyone else. It is written to make stereo obvious on headphones: the plucked notes jump from
 * one ear to the other and the pad drifts slowly across.
 *
 * It runs on the build machine, not on the phone: tools/make_demo_assets.py renders it into res/raw, and a unit
 * test keeps the bundled files and this code in step. That is why it lives with the tests.
 */
object DemoTrack {
    const val SAMPLE_RATE = 48_000
    const val SECONDS = 32
    /** Length of one slot of the level envelope, ms. */
    const val ENVELOPE_MS = 50

    private const val BPM = 120.0
    private val beat = 60.0 / BPM

    /** Am7, Fmaj7, Cmaj7, G6 as MIDI notes; each chord lasts two bars. */
    private val chords = listOf(
        intArrayOf(57, 60, 64, 67),      // A  C  E  G
        intArrayOf(53, 57, 60, 64),      // F  A  C  E
        intArrayOf(48, 52, 55, 59),      // C  E  G  B
        intArrayOf(55, 59, 62, 64),      // G  B  D  E
    )

    private fun hz(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    // Sine by table: the track needs about forty million of them, and the library call is the whole cost of rendering.
    private const val TABLE = 16384
    private val sineTable = FloatArray(TABLE + 1) { sin(2 * PI * it / TABLE).toFloat() }

    private fun fsin(x: Double): Double {
        val turns = x * (1 / (2 * PI))
        val position = (turns - Math.floor(turns)) * TABLE
        val index = position.toInt()
        val part = position - index
        return sineTable[index] + (sineTable[index + 1] - sineTable[index]) * part
    }

    private fun fcos(x: Double): Double = fsin(x + PI / 2)

    /** The loop, interleaved stereo, 16 bit. Deterministic: the same samples every time. */
    fun render(): ShortArray {
        // The loop is eight bars played twice, so eight bars are rendered and written out twice.
        val n = SAMPLE_RATE * SECONDS / 2
        val left = DoubleArray(n)
        val right = DoubleArray(n)
        val rng = Random(20261201)
        val bar = beat * 4
        val bars = (SECONDS / 2 / bar).toInt()               // 8

        for (b in 0 until bars) {
            val chord = chords[(b / 2) % chords.size]
            val t0 = b * bar
            // pad: four detuned sines per note, drifting across the stereo field once every eight bars
            for ((k, note) in chord.withIndex()) {
                val f = hz(note)
                addTone(left, right, t0, bar, f, 0.045, attack = 0.35, release = 0.6, wrap = n) { t ->
                    0.5 + 0.45 * fsin(2 * PI * (t / (bar * 8)) + k * 0.9)
                }
                addTone(left, right, t0, bar, f * 1.003, 0.03, attack = 0.5, release = 0.6, wrap = n) { t ->
                    0.5 - 0.45 * fsin(2 * PI * (t / (bar * 8)) + k * 0.9)
                }
            }
            // bass: root, centred
            addTone(left, right, t0, bar, hz(chord[0] - 12), 0.16, attack = 0.02, release = 0.25, wrap = n) { 0.5 }
            // plucks: eighth notes, hard left then hard right
            for (e in 0 until 8) {
                val note = chord[intArrayOf(0, 2, 1, 3, 2, 1, 3, 2)[e]] + 12
                val pan = if (e % 2 == 0) 0.04 else 0.96
                addPluck(left, right, t0 + e * beat / 2, hz(note), 0.22, pan, n)
            }
            // a high answer every second bar, drifting from right to left
            if (b % 2 == 1) {
                for (e in 0 until 4) {
                    val note = chord[3 - e] + 24
                    addPluck(left, right, t0 + bar / 2 + e * beat / 2, hz(note), 0.12, 0.9 - e * 0.27, n)
                }
            }
            // kick on every beat (centre), a soft tick between beats (alternating sides)
            for (q in 0 until 4) {
                addKick(left, right, t0 + q * beat, n)
                addTick(left, right, t0 + q * beat + beat / 2, if (q % 2 == 0) 0.25 else 0.75, rng, n)
            }
        }

        var peak = 1e-9
        for (i in 0 until n) peak = max(peak, max(abs(left[i]), abs(right[i])))
        val gain = 0.82 / peak                               // headroom: never clips, leaves room for a voice on top
        val out = ShortArray(n * 4)
        for (i in 0 until n) {
            val l = (left[i] * gain * 32767).toInt().toShort()
            val r = (right[i] * gain * 32767).toInt().toShort()
            out[2 * i] = l
            out[2 * i + 1] = r
            out[2 * (i + n)] = l
            out[2 * (i + n) + 1] = r
        }
        return out
    }

    /** Equal-power pan; `pan` 0 = left, 1 = right. Notes that run past the end wrap to the start, so the loop is seamless. */
    private inline fun mix(left: DoubleArray, right: DoubleArray, index: Int, wrap: Int, value: Double, pan: Double) {
        val i = ((index % wrap) + wrap) % wrap
        left[i] += value * fcos(pan * PI / 2)
        right[i] += value * fsin(pan * PI / 2)
    }

    private inline fun addTone(left: DoubleArray, right: DoubleArray, start: Double, length: Double, f: Double, level: Double,
                               attack: Double, release: Double, wrap: Int, pan: (Double) -> Double) {
        val first = (start * SAMPLE_RATE).toInt()
        val count = ((length + release) * SAMPLE_RATE).toInt()
        for (k in 0 until count) {
            val t = k.toDouble() / SAMPLE_RATE
            val env = min(1.0, t / attack) * if (t > length) max(0.0, 1 - (t - length) / release) else 1.0
            val v = (fsin(2 * PI * f * t) + 0.3 * fsin(2 * PI * 2 * f * t) + 0.12 * fsin(2 * PI * 3 * f * t)) * level * env
            mix(left, right, first + k, wrap, v, pan(start + t))
        }
    }

    private fun addPluck(left: DoubleArray, right: DoubleArray, start: Double, f: Double, level: Double, pan: Double, wrap: Int) {
        val first = (start * SAMPLE_RATE).toInt()
        val count = (0.6 * SAMPLE_RATE).toInt()
        for (k in 0 until count) {
            val t = k.toDouble() / SAMPLE_RATE
            val env = min(1.0, t / 0.004) * exp(-t * 7.0)
            val bright = exp(-t * 18.0)
            val v = (fsin(2 * PI * f * t) + bright * (0.5 * fsin(2 * PI * 2 * f * t) + 0.35 * fsin(2 * PI * 3 * f * t)
                    + 0.2 * fsin(2 * PI * 5 * f * t))) * level * env
            mix(left, right, first + k, wrap, v, pan)
        }
    }

    private fun addKick(left: DoubleArray, right: DoubleArray, start: Double, wrap: Int) {
        val first = (start * SAMPLE_RATE).toInt()
        val count = (0.22 * SAMPLE_RATE).toInt()
        var phase = 0.0
        for (k in 0 until count) {
            val t = k.toDouble() / SAMPLE_RATE
            val f = 48 + 90 * exp(-t * 28)
            phase += 2 * PI * f / SAMPLE_RATE
            mix(left, right, first + k, wrap, fsin(phase) * 0.32 * exp(-t * 13), 0.5)
        }
    }

    private fun addTick(left: DoubleArray, right: DoubleArray, start: Double, pan: Double, rng: Random, wrap: Int) {
        val first = (start * SAMPLE_RATE).toInt()
        val count = (0.05 * SAMPLE_RATE).toInt()
        var previous = 0.0
        for (k in 0 until count) {
            val t = k.toDouble() / SAMPLE_RATE
            val noise = rng.nextDouble() * 2 - 1
            val high = noise - previous                      // first difference: keeps the top of the spectrum
            previous = noise
            mix(left, right, first + k, wrap, high * 0.05 * exp(-t * 90), pan)
        }
    }

    /**
     * What the same music would be reduced to on a hands-free link, as a simulation for comparison: both channels
     * summed to one, and everything above `cutoffHz` removed (about 7 kHz for wide-band hands-free, 3.4 kHz for the
     * older narrow-band). It reproduces the loss of stereo and of bandwidth only, not the coding noise of a real link.
     */
    fun handsFreeSimulation(stereo: ShortArray, cutoffHz: Double = 7000.0): ShortArray {
        val n = stereo.size / 2
        var x = DoubleArray(n) { (stereo[2 * it] + stereo[2 * it + 1]) / 2.0 }
        repeat(4) { x = lowPass(x, cutoffHz) }               // four second-order sections: a steep edge
        val out = ShortArray(n * 2)
        for (i in 0 until n) {
            val v = x[i].coerceIn(-32768.0, 32767.0).toInt().toShort()
            out[2 * i] = v
            out[2 * i + 1] = v
        }
        return out
    }

    /** One second-order Butterworth low-pass section. */
    private fun lowPass(x: DoubleArray, cutoffHz: Double): DoubleArray {
        val w = 2 * PI * cutoffHz / SAMPLE_RATE
        val alpha = sin(w) / (2 * sqrt(0.5))
        val b0 = (1 - cos(w)) / 2
        val b1 = 1 - cos(w)
        val a0 = 1 + alpha
        val a1 = -2 * cos(w)
        val a2 = 1 - alpha
        val y = DoubleArray(x.size)
        var x1 = 0.0; var x2 = 0.0; var y1 = 0.0; var y2 = 0.0
        for (i in x.indices) {
            val v = (b0 * x[i] + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2) / a0
            x2 = x1; x1 = x[i]; y2 = y1; y1 = v
            y[i] = v
        }
        return y
    }

    /** Level of each channel in slots of [ENVELOPE_MS], 0..1 (RMS against full scale, lifted a little for display). */
    fun envelope(stereo: ShortArray): Pair<FloatArray, FloatArray> {
        val per = SAMPLE_RATE * ENVELOPE_MS / 1000
        val slots = stereo.size / 2 / per
        val l = FloatArray(slots)
        val r = FloatArray(slots)
        for (s in 0 until slots) {
            var sumL = 0.0
            var sumR = 0.0
            for (i in s * per until (s + 1) * per) {
                val a = stereo[2 * i] / 32768.0
                val b = stereo[2 * i + 1] / 32768.0
                sumL += a * a
                sumR += b * b
            }
            l[s] = min(1.0, sqrt(sumL / per) * 3.2).toFloat()
            r[s] = min(1.0, sqrt(sumR / per) * 3.2).toFloat()
        }
        return l to r
    }

    /** Writes interleaved stereo 16-bit PCM as a WAV file. */
    fun writeWav(file: File, stereo: ShortArray) {
        val data = ByteBuffer.allocate(stereo.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        data.asShortBuffer().put(stereo)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + stereo.size * 2).put("WAVE".toByteArray())
        header.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(SAMPLE_RATE)
            .putInt(SAMPLE_RATE * 4).putShort(4).putShort(16)
        header.put("data".toByteArray()).putInt(stereo.size * 2)
        val tmp = File(file.parentFile, file.name + ".tmp")
        RandomAccessFile(tmp, "rw").use {
            it.setLength(0)
            it.write(header.array())
            it.write(data.array())
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
