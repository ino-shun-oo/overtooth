package dev.overtooth.showcase.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import dev.overtooth.showcase.R
import java.nio.ByteBuffer

/**
 * The Showcase's music: the bundled stereo demo loop, or a track the user picks. Played as ordinary media, so on a
 * Bluetooth headset it travels on the stereo link exactly as a music app's sound does. Nothing here knows about
 * Overtooth, which is the point: the music path of an app does not change.
 *
 * The demo loop is rendered on the build machine (tools/make_demo_assets.py) and shipped in res/raw, so it is ready
 * the moment the app opens.
 *
 * Call from the main thread. [onChanged] is called on the main thread whenever something the interface shows changes.
 */
class MusicPlayer(private val context: Context, private val onChanged: () -> Unit) {

    /** What is being played of the demo track: the real thing, or the simulation of a hands-free link. */
    enum class Variant { STEREO, HANDS_FREE_SIMULATION }

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()

    private var player: MediaPlayer? = null
    private var envelopeLeft = FloatArray(0)
    private var envelopeRight = FloatArray(0)
    private var volume = 0.8f
    private var wantPlaying = false

    var playing = false
        private set
    var variant = Variant.STEREO
        private set
    /** Null: the demo track. Otherwise the picked track and its display name. */
    var picked: Uri? = null
        private set
    var pickedName: String? = null
        private set

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            main.post { pause() }
        }
    }
    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes).setOnAudioFocusChangeListener(focusListener).build()

    // When the headset drops (switched off, out of range), Android would carry on through the loudspeaker. Every
    // music app is expected to pause instead.
    private val noisy = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: android.content.Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) main.post { pause() }
        }
    }

    init {
        context.registerReceiver(noisy, android.content.IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        // the level envelope that belongs to the bundled track: left then right, one value per 50 ms
        runCatching {
            val bytes = context.resources.openRawResource(R.raw.demo_levels).use { it.readBytes() }
            val buffer = ByteBuffer.wrap(bytes)
            val slots = buffer.getInt()
            envelopeLeft = FloatArray(slots) { buffer.getFloat() }
            envelopeRight = FloatArray(slots) { buffer.getFloat() }
        }
        load(0)
    }

    private fun load(positionMs: Int) {
        player?.release()
        player = null
        val p = MediaPlayer()
        try {
            p.setAudioAttributes(attributes)
            val uri = picked
            if (uri != null) {
                p.setDataSource(context, uri)
            } else {
                val id = if (variant == Variant.STEREO) R.raw.demo_stereo else R.raw.demo_handsfree
                context.resources.openRawResourceFd(id).use { p.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            }
            p.isLooping = true
            p.prepare()
            p.setVolume(volume, volume)
            if (positionMs > 0) p.seekTo(positionMs % maxOf(1, p.duration))
            player = p
            if (wantPlaying) start()
        } catch (e: Exception) {
            p.release()
            if (picked != null) {                              // an unreadable file: go back to the demo track
                picked = null
                pickedName = null
                load(0)
            }
        }
    }

    private fun start() {
        val p = player ?: return
        if (audio.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
        p.start()
        playing = true
    }

    fun play() {
        wantPlaying = true
        if (!playing) start()
        onChanged()
    }

    fun pause() {
        wantPlaying = false
        val p = player
        if (p != null && playing) p.pause()
        playing = false
        onChanged()
    }

    fun toggle() = if (playing) pause() else play()

    /** 0..1. Only this player's sound: the call voice has its own volume. */
    fun setVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        player?.setVolume(volume, volume)
    }

    /** Switches between the real demo track and the hands-free simulation at the same place in the music. */
    fun setVariant(next: Variant) {
        if (next == variant) return
        variant = next
        if (picked != null) {                                  // the simulation exists for the demo track only
            picked = null
            pickedName = null
        }
        load(player?.currentPosition ?: 0)
        onChanged()
    }

    fun pick(uri: Uri?, name: String?) {
        picked = uri
        pickedName = name
        if (uri != null) variant = Variant.STEREO
        load(0)
        onChanged()
    }

    /**
     * Levels of the left and right channel right now, 0..1, or null when they are not known. They are known for the
     * demo track only, because its envelope ships with it; for a picked track the app does not look into the audio.
     */
    fun levels(): Pair<Float, Float>? {
        val p = player ?: return null
        if (picked != null || envelopeLeft.isEmpty()) return null
        if (!playing) return 0f to 0f
        val slot = (p.currentPosition / ENVELOPE_MS) % envelopeLeft.size
        return if (variant == Variant.STEREO) envelopeLeft[slot] to envelopeRight[slot]
        else ((envelopeLeft[slot] + envelopeRight[slot]) / 2).let { it to it }
    }

    fun release() {
        runCatching { context.unregisterReceiver(noisy) }
        player?.release()
        player = null
        playing = false
        audio.abandonAudioFocusRequest(focusRequest)
    }

    companion object {
        /** Length of one slot of the bundled level envelope, ms (as written by the generator). */
        const val ENVELOPE_MS = 50
    }
}
