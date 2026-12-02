package dev.overtooth.showcase

import dev.overtooth.core.OvertoothError
import dev.overtooth.sdk.MicSource
import dev.overtooth.sdk.MicState
import dev.overtooth.sdk.OvertoothDevice
import dev.overtooth.showcase.call.CallEngine

/**
 * The decisions behind what the screens say, kept apart from the drawing so that they can be tested on the build
 * machine: which connection state to show, what a person can do about an error, and how to put the link figures
 * into words.
 */

/** The connection, as one line at the top of every screen. */
enum class Status(val busy: Boolean = false) {
    NEEDS_PERMISSION,
    BLUETOOTH_OFF,
    NO_DEVICE,              // no earbud chosen or connected: the phone microphone would be used
    READY_OVERTOOTH,        // an earbud that offers Overtooth is chosen
    READY_ORDINARY,         // an earbud that does not offer Overtooth (the phone microphone will stand in)
    READY_UNKNOWN,          // the phone does not remember what the earbud offers
    CONNECTING(busy = true),
    AWAITING_APPROVAL(busy = true),   // connecting for a long time to a device that is there: it may be asking to approve
    RECONNECTING(busy = true),
    OVERTOOTH,
    PHONE_MIC,
    LEGACY,
    FAILED,
}

/** Seconds of connecting after which the app suggests that the device may be waiting for an approval. */
const val APPROVAL_HINT_AFTER_S = 8

fun status(s: UiState): Status = when {
    !s.permissionsGranted -> Status.NEEDS_PERMISSION
    s.unavailable == OvertoothError.BLUETOOTH_UNAVAILABLE -> Status.BLUETOOTH_OFF
    s.inCall && s.mode == CallEngine.Mode.LEGACY -> Status.LEGACY
    s.inCall && s.micState == MicState.FAILED -> Status.FAILED
    s.inCall && s.micState == MicState.RECONNECTING -> Status.RECONNECTING
    s.inCall && s.micState == MicState.ACTIVE -> if (s.micSource == MicSource.EARBUD) Status.OVERTOOTH else Status.PHONE_MIC
    s.inCall && (s.micState == MicState.CONNECTING || s.micState == MicState.IDLE) ->
        if (s.connectingSeconds >= APPROVAL_HINT_AFTER_S && s.selectedDevice?.audioConnected == true) Status.AWAITING_APPROVAL
        else Status.CONNECTING
    else -> when (s.selectedDevice?.support) {
        null -> Status.NO_DEVICE
        OvertoothDevice.Support.LISTED -> Status.READY_OVERTOOTH
        OvertoothDevice.Support.NOT_LISTED -> Status.READY_ORDINARY
        OvertoothDevice.Support.UNKNOWN -> Status.READY_UNKNOWN
    }
}

/** What a person can do about an error, offered as one button next to it. */
enum class Remedy { OPEN_BLUETOOTH_SETTINGS, GRANT_PERMISSIONS, CHOOSE_DEVICE, TRY_AGAIN, NONE }

/**
 * The remedy for an error. [final] is true when the microphone gave up (FAILED); while the phone microphone stands
 * in, the SDK keeps retrying the earbud by itself, so "try again" is not offered then.
 */
fun remedy(error: OvertoothError, final: Boolean): Remedy = when (error) {
    OvertoothError.BLUETOOTH_UNAVAILABLE -> Remedy.OPEN_BLUETOOTH_SETTINGS
    OvertoothError.PERMISSION_MISSING, OvertoothError.FALLBACK_FAILED -> Remedy.GRANT_PERMISSIONS
    OvertoothError.DEVICE_NOT_PAIRED, OvertoothError.SERVICE_NOT_FOUND -> Remedy.CHOOSE_DEVICE
    OvertoothError.CONNECT_FAILED, OvertoothError.LINK_LOST, OvertoothError.PROTOCOL_ERROR,
    OvertoothError.NO_COMMON_CODEC, OvertoothError.DECODER_FAILED, OvertoothError.INTERNAL -> if (final) Remedy.TRY_AGAIN else Remedy.NONE
}

/**
 * How long the voice takes, in words. The bands follow the usual guidance for conversation (ITU-T G.114: up to
 * 150 ms one way goes unnoticed by most people); the microphone delay shown here is one part of that way.
 */
enum class DelayBand { QUICK, SLIGHT, NOTICEABLE }

fun delayBand(delayMs: Double): DelayBand = when {
    delayMs.isNaN() || delayMs < 100 -> DelayBand.QUICK
    delayMs < 150 -> DelayBand.SLIGHT
    else -> DelayBand.NOTICEABLE
}

/** How often sound had to be filled in or was missing, in words. [originalShare] is 0..1. */
enum class GapBand { RARE, OCCASIONAL, FREQUENT }

fun gapBand(originalShare: Double): GapBand = when {
    originalShare.isNaN() || originalShare >= 0.99 -> GapBand.RARE
    originalShare >= 0.95 -> GapBand.OCCASIONAL
    else -> GapBand.FREQUENT
}

/** A call's length as m:ss, or h:mm:ss after an hour. */
fun clock(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** What the help card shows: the error, what to do about it, and whether the microphone gave up. */
data class Help(val error: OvertoothError?, val remedy: Remedy, val final: Boolean, val awaitingApproval: Boolean = false)

/**
 * Whether the help card appears, and with what. It appears when the microphone gave up, when a device seems to wait
 * for an approval, and when the phone microphone stands in for a reason the person can fix. It stays away when the
 * stage already says everything: no earbud chosen, or an earbud that simply is not an Overtooth one.
 */
fun help(s: UiState): Help? {
    if (status(s) == Status.AWAITING_APPROVAL) return Help(null, Remedy.NONE, final = false, awaitingApproval = true)
    if (!s.inCall || s.mode == CallEngine.Mode.LEGACY) return null
    val error = s.micError ?: return null
    val final = s.micState == MicState.FAILED
    val standingIn = s.micState == MicState.ACTIVE && s.micSource == MicSource.PHONE
    if (final) {
        val r = remedy(error, true)
        return Help(error, if (r == Remedy.TRY_AGAIN && s.kind != CallEngine.Kind.ECHO) Remedy.NONE else r, final = true)
    }
    if (!standingIn || s.selectedDevice == null || error == OvertoothError.SERVICE_NOT_FOUND) return null
    val r = remedy(error, false)
    return if (r == Remedy.NONE) null else Help(error, r, final = false)
}
