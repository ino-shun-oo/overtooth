package dev.overtooth.showcase

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.overtooth.core.OvertoothError
import dev.overtooth.sdk.LatencyMode
import dev.overtooth.sdk.MicQuality
import dev.overtooth.sdk.MicSource
import dev.overtooth.sdk.MicState
import dev.overtooth.sdk.Overtooth
import dev.overtooth.sdk.OvertoothDevice
import dev.overtooth.showcase.audio.MusicPlayer
import dev.overtooth.showcase.call.CallEngine
import dev.overtooth.showcase.call.CallLink
import dev.overtooth.showcase.i18n.Lang
import dev.overtooth.showcase.i18n.systemLang
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Everything the screens show, as one immutable value. */
data class UiState(
    val lang: Lang = Lang.EN,
    val langChoice: String = "system",
    val permissionsGranted: Boolean = false,
    val unavailable: OvertoothError? = null,
    // music
    val musicPlaying: Boolean = false,
    val musicVolume: Float = 0.8f,
    val musicVariant: MusicPlayer.Variant = MusicPlayer.Variant.STEREO,
    val pickedName: String? = null,
    val levelLeft: Float = 0f,
    val levelRight: Float = 0f,
    val levelsKnown: Boolean = true,
    // call
    val phase: CallEngine.Phase = CallEngine.Phase.IDLE,
    val kind: CallEngine.Kind = CallEngine.Kind.ECHO,
    val mode: CallEngine.Mode = CallEngine.Mode.OVERTOOTH,
    val micState: MicState = MicState.IDLE,
    val micSource: MicSource = MicSource.EARBUD,
    val micError: OvertoothError? = null,
    val callEnd: CallLink.End? = null,
    val hostAddress: String? = null,
    val muted: Boolean = false,
    val voiceVolume: Float = 0.9f,
    val micLevel: Float = 0f,
    val voiceLevel: Float = 0f,
    val legacyHeadsetPresent: Boolean = false,
    val legacyFailed: Boolean = false,
    val echoNeedsHeadset: Boolean = false,
    val callSeconds: Int = 0,            // since the call became active
    val connectingSeconds: Int = 0,      // since the microphone started connecting to the earbud (0 when not connecting)
    // quality
    val quality: MicQuality? = null,
    val delayHistory: List<Float> = emptyList(),
    val lossHistory: List<Float> = emptyList(),
    // devices
    val devices: List<OvertoothDevice> = emptyList(),
    val selectedAddress: String? = null,
    val phoneMicOnly: Boolean = false,
    val latency: LatencyMode = LatencyMode.BALANCED,
    val everPlayed: Boolean = false,
    val everCalled: Boolean = false,
) {
    val inCall: Boolean get() = phase == CallEngine.Phase.CONNECTING || phase == CallEngine.Phase.WAITING_FOR_PEER || phase == CallEngine.Phase.ACTIVE
    /** The headset the microphone is taken from: the chosen one, else the connected one, else the only Overtooth one. */
    val selectedDevice: OvertoothDevice? get() = if (phoneMicOnly) null else devices.firstOrNull { it.address == selectedAddress }
        ?: devices.firstOrNull { it.audioConnected }
        ?: devices.singleOrNull { it.support == OvertoothDevice.Support.LISTED }
}

class ShowcaseViewModel(app: Application) : AndroidViewModel(app) {
    private val overtooth = Overtooth.get(app)
    private val prefs = app.getSharedPreferences("showcase", Context.MODE_PRIVATE)
    private val music = MusicPlayer(app) { sync() }
    private val call = CallEngine(app) { sync() }
    private val delays = ArrayDeque<Float>()
    private val losses = ArrayDeque<Float>()
    private var historyTick = 0
    private var activeSinceMs = 0L
    private var connectingSinceMs = 0L

    var state by mutableStateOf(UiState())
        private set
    /** A tab the test remote control asked for (debug builds). */
    var tabRequest by mutableStateOf<Int?>(null)
        private set
    private val debuggable = (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    init {
        val langChoice = prefs.getString("lang", "system") ?: "system"
        val latency = runCatching { LatencyMode.valueOf(prefs.getString("preference", "BALANCED")!!) }
            .getOrDefault(LatencyMode.BALANCED)
        state = state.copy(
            langChoice = langChoice, lang = langOf(langChoice), latency = latency,
            everPlayed = prefs.getBoolean("everPlayed", false), everCalled = prefs.getBoolean("everCalled", false),
            selectedAddress = prefs.getString("device", null), phoneMicOnly = prefs.getBoolean("phoneMicOnly", false),
            musicVolume = prefs.getFloat("musicVolume", 0.8f), voiceVolume = prefs.getFloat("voiceVolume", 0.9f),
        )
        if (debuggable) android.util.Log.i("ShowcaseState", "build=" + app.packageManager.getPackageInfo(app.packageName, 0).versionName)
        music.setVolume(state.musicVolume)
        call.setVoiceVolume(state.voiceVolume)
        refreshDevices()
        viewModelScope.launch {
            var n = 0
            while (isActive) {
                tickLevels()                                   // the stage follows the music: about sixteen times a second
                if (n++ % 4 == 0) tick()                       // link figures and the rest: four times a second
                delay(60)
            }
        }
    }

    private fun langOf(choice: String) = when (choice) {
        "ja" -> Lang.JA
        "en" -> Lang.EN
        else -> systemLang()
    }

    /** Copies what the engines know into the state the screens read. Main thread. */
    private fun sync() {
        state = state.copy(
            musicPlaying = music.playing, musicVariant = music.variant, pickedName = music.pickedName,
            phase = call.phase, kind = call.kind, mode = call.mode, micState = call.micState, micSource = call.micSource,
            micError = call.micError, callEnd = call.end, hostAddress = call.hostAddress, muted = call.muted,
            legacyFailed = call.legacyFailed, echoNeedsHeadset = call.echoNeedsHeadset,
        )
    }

    private fun tickLevels() {
        val levels = music.levels()
        val left = levels?.first ?: 0f
        val right = levels?.second ?: 0f
        if (left != state.levelLeft || right != state.levelRight || (levels != null) != state.levelsKnown) {
            state = state.copy(levelLeft = left, levelRight = right, levelsKnown = levels != null)
        }
    }

    private fun tick() {
        val (mic, voice) = call.takeLevels()
        val q = if (state.inCall) call.quality() else null
        historyTick++
        if (debuggable && historyTick % 8 == 0) {                 // every two seconds, for tests read over adb
            android.util.Log.i("ShowcaseState", "phase=" + state.phase + " mic=" + state.micState + "/" + state.micSource +
                " reason=" + state.micError + " music=" + state.musicPlaying + " variant=" + state.musicVariant +
                " device=" + (state.selectedDevice?.name ?: "phone") + " devices=" + state.devices.joinToString("|") { it.name + ":" + it.support + (if (it.audioConnected) ":audio" else "") } +
                (if (q != null && q.isMeasured) " delay_ms=%.1f p95_ms=%.1f buffer_ms=%.1f original=%.4f concealed=%.4f silent=%.4f frame_ms=%d score=%d rtt_ms=%.1f ppm=%.0f".format(java.util.Locale.US,
                    q.delayMs(), q.delayP95Ms(), q.bufferMs(), q.originalShare(), q.concealedShare(), q.silentShare(), q.frameMs(), q.score(), q.roundTripMs(), q.clockCorrectionPpm()) else " quality=none") +
                " mic_level=%.3f voice_level=%.3f".format(java.util.Locale.US, mic, voice))
        }
        if (historyTick % 4 == 0) {                            // one point a second, sixty kept
            if (q != null && q.isMeasured && !q.delayMs().isNaN()) {
                delays.addLast(q.delayMs().toFloat())
                losses.addLast(((1 - q.originalShare()) * 100).toFloat())
            } else if (delays.isNotEmpty() && !state.inCall) {
                delays.clear()
                losses.clear()
            }
            while (delays.size > 60) delays.removeFirst()
            while (losses.size > 60) losses.removeFirst()
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (state.phase == CallEngine.Phase.ACTIVE) { if (activeSinceMs == 0L) activeSinceMs = now } else activeSinceMs = 0L
        val connecting = state.inCall && state.mode == CallEngine.Mode.OVERTOOTH &&
            (state.micState == dev.overtooth.sdk.MicState.CONNECTING || state.micState == dev.overtooth.sdk.MicState.IDLE)
        if (connecting) { if (connectingSinceMs == 0L) connectingSinceMs = now } else connectingSinceMs = 0L
        state = state.copy(
            callSeconds = if (activeSinceMs == 0L) 0 else ((now - activeSinceMs) / 1000).toInt(),
            connectingSeconds = if (connectingSinceMs == 0L) 0 else ((now - connectingSinceMs) / 1000).toInt(),
            micLevel = mic, voiceLevel = voice, quality = q,
            delayHistory = delays.toList(), lossHistory = losses.toList(),
            legacyHeadsetPresent = if (historyTick % 8 == 0) call.legacyHeadsetPresent() else state.legacyHeadsetPresent,
        )
    }

    // ---------------------------------------------------------------- actions

    fun onPermissions() {
        state = state.copy(permissionsGranted = overtooth.hasPermissions())
        refreshDevices()
    }

    fun refreshDevices() {
        state = state.copy(
            permissionsGranted = overtooth.hasPermissions(),
            unavailable = overtooth.unavailableReason(),
            devices = overtooth.devices(),
            legacyHeadsetPresent = call.legacyHeadsetPresent(),
        )
    }

    fun toggleMusic() {
        music.toggle()
        if (!state.everPlayed) {
            prefs.edit().putBoolean("everPlayed", true).apply()
            state = state.copy(everPlayed = true)
        }
    }

    fun setMusicVolume(value: Float) {
        music.setVolume(value)
        prefs.edit().putFloat("musicVolume", value).apply()
        state = state.copy(musicVolume = value)
    }

    fun setVoiceVolume(value: Float) {
        call.setVoiceVolume(value)
        prefs.edit().putFloat("voiceVolume", value).apply()
        state = state.copy(voiceVolume = value)
    }

    fun setMusicVariant(variant: MusicPlayer.Variant) = music.setVariant(variant)

    fun pickTrack(uri: Uri?) {
        if (uri == null) return music.pick(null, null)
        val app = getApplication<Application>()
        var name: String? = null
        runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0)
            }
        }
        music.pick(uri, name ?: "—")
    }

    fun startCall(kind: CallEngine.Kind, address: Pair<String, Int>? = null) {
        refreshDevices()
        delays.clear()
        losses.clear()
        call.start(kind, state.selectedDevice, state.latency, address)
        if (!state.everCalled && call.phase != CallEngine.Phase.IDLE) {
            prefs.edit().putBoolean("everCalled", true).apply()
            state = state.copy(everCalled = true)
        }
    }

    fun hangUp() = call.hangUp()

    /** Ends a call whose microphone gave up and starts the same kind again (the echo call; others need the peer). */
    fun retryCall() {
        if (state.kind != CallEngine.Kind.ECHO) return
        call.hangUp()
        startCall(CallEngine.Kind.ECHO)
    }

    fun acknowledgeEnd() = call.acknowledgeEnd()

    fun setMuted(value: Boolean) = call.setMuted(value)

    fun setMode(mode: CallEngine.Mode) = call.setMode(mode)

    fun setConnectTimeout(ms: Long) {
        call.connectTimeoutMs = ms
    }

    fun requestTab(tab: Int) {
        tabRequest = tab
    }

    /** Selects the first paired device whose name contains [part]; "phone" selects the phone microphone. */
    fun selectDeviceNamed(part: String) {
        refreshDevices()
        if (part.equals("phone", ignoreCase = true)) return selectDevice(null)
        state.devices.firstOrNull { it.name.contains(part, ignoreCase = true) }?.let { selectDevice(it.address) }
    }

    fun selectDevice(address: String?) {
        prefs.edit().putString("device", address).putBoolean("phoneMicOnly", address == null).apply()
        state = state.copy(selectedAddress = address, phoneMicOnly = address == null)
    }

    fun setLatency(latency: LatencyMode) {
        prefs.edit().putString("preference", latency.name).apply()
        state = state.copy(latency = latency)
    }

    fun setLanguage(choice: String) {
        prefs.edit().putString("lang", choice).apply()
        state = state.copy(langChoice = choice, lang = langOf(choice))
    }

    override fun onCleared() {
        call.release()
        music.release()
    }
}
