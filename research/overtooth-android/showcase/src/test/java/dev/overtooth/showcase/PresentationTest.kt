package dev.overtooth.showcase

import dev.overtooth.core.OvertoothError
import dev.overtooth.sdk.MicSource
import dev.overtooth.sdk.MicState
import dev.overtooth.sdk.OvertoothDevice
import dev.overtooth.showcase.call.CallEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the screens say about the connection, errors and link figures. Run on the build machine. */
class PresentationTest {
    private val earbud = OvertoothDevice("Overtooth Dev", "earbud-1", OvertoothDevice.Support.LISTED, true)
    private val headset = OvertoothDevice("Some Buds", "headset-2", OvertoothDevice.Support.NOT_LISTED, true)
    private val ready = UiState(permissionsGranted = true, devices = listOf(earbud), selectedAddress = earbud.address)
    private fun inCall(mic: MicState, source: MicSource = MicSource.EARBUD, error: OvertoothError? = null, connecting: Int = 0) =
        ready.copy(phase = CallEngine.Phase.ACTIVE, micState = mic, micSource = source, micError = error, connectingSeconds = connecting)

    @Test
    fun theStatusLineFollowsTheCall() {
        assertEquals(Status.NEEDS_PERMISSION, status(UiState()))
        assertEquals(Status.BLUETOOTH_OFF, status(ready.copy(unavailable = OvertoothError.BLUETOOTH_UNAVAILABLE)))
        assertEquals(Status.READY_OVERTOOTH, status(ready))
        assertEquals(Status.READY_ORDINARY, status(ready.copy(devices = listOf(headset), selectedAddress = headset.address)))
        assertEquals(Status.NO_DEVICE, status(ready.copy(phoneMicOnly = true)))
        assertEquals(Status.CONNECTING, status(inCall(MicState.CONNECTING, connecting = 3)))
        assertEquals(Status.OVERTOOTH, status(inCall(MicState.ACTIVE)))
        assertEquals(Status.PHONE_MIC, status(inCall(MicState.ACTIVE, MicSource.PHONE, OvertoothError.LINK_LOST)))
        assertEquals(Status.RECONNECTING, status(inCall(MicState.RECONNECTING)))
        assertEquals(Status.FAILED, status(inCall(MicState.FAILED, error = OvertoothError.FALLBACK_FAILED)))
        assertEquals(Status.LEGACY, status(inCall(MicState.ACTIVE).copy(mode = CallEngine.Mode.LEGACY)))
        assertEquals(Status.READY_OVERTOOTH, status(inCall(MicState.ACTIVE).copy(phase = CallEngine.Phase.ENDED)))
    }

    @Test
    fun aLongConnectToADeviceThatIsThereSuggestsAnApproval() {
        assertEquals(Status.CONNECTING, status(inCall(MicState.CONNECTING, connecting = APPROVAL_HINT_AFTER_S - 1)))
        assertEquals(Status.AWAITING_APPROVAL, status(inCall(MicState.CONNECTING, connecting = APPROVAL_HINT_AFTER_S)))
        // a device that is not connected for audio is just slow or gone, not asking for anything
        val away = earbud.let { OvertoothDevice(it.name, it.address, it.support, false) }
        val s = inCall(MicState.CONNECTING, connecting = 20).copy(devices = listOf(away))
        assertEquals(Status.CONNECTING, status(s))
    }

    @Test
    fun everyErrorHasARemedyOrSaysWhyNot() {
        for (e in OvertoothError.values()) {
            val final = remedy(e, final = true)
            val standingIn = remedy(e, final = false)
            // while the phone microphone stands in, the SDK retries by itself: "try again" would only interrupt it
            assertNotEquals("$e while standing in", Remedy.TRY_AGAIN, standingIn)
            if (final == Remedy.NONE) throw AssertionError("$e leaves the person with nothing to do when the microphone gave up")
        }
        assertEquals(Remedy.OPEN_BLUETOOTH_SETTINGS, remedy(OvertoothError.BLUETOOTH_UNAVAILABLE, false))
        assertEquals(Remedy.GRANT_PERMISSIONS, remedy(OvertoothError.PERMISSION_MISSING, true))
        assertEquals(Remedy.CHOOSE_DEVICE, remedy(OvertoothError.SERVICE_NOT_FOUND, false))
        assertEquals(Remedy.TRY_AGAIN, remedy(OvertoothError.CONNECT_FAILED, true))
    }

    @Test
    fun linkFiguresInWords() {
        assertEquals(DelayBand.QUICK, delayBand(61.0))         // the Showcase on a real phone, 2026-12-01
        assertEquals(DelayBand.QUICK, delayBand(Double.NaN))
        assertEquals(DelayBand.SLIGHT, delayBand(100.0))
        assertEquals(DelayBand.NOTICEABLE, delayBand(150.0))
        assertEquals(GapBand.RARE, gapBand(1.0))
        assertEquals(GapBand.RARE, gapBand(0.99))
        assertEquals(GapBand.OCCASIONAL, gapBand(0.97))
        assertEquals(GapBand.FREQUENT, gapBand(0.80))
    }

    @Test
    fun theHelpCardOnlyAppearsWhenItAddsSomething() {
        // seen on the emulator 2026-12-02: no earbud chosen, yet the card said "this device does not support Overtooth"
        val noDevice = inCall(MicState.ACTIVE, MicSource.PHONE, OvertoothError.SERVICE_NOT_FOUND).copy(phoneMicOnly = true)
        assertEquals(null, help(noDevice))
        // an ordinary headset: the stage already says so
        assertEquals(null, help(inCall(MicState.ACTIVE, MicSource.PHONE, OvertoothError.SERVICE_NOT_FOUND)))
        // standing in while the SDK retries by itself: nothing to press
        assertEquals(null, help(inCall(MicState.ACTIVE, MicSource.PHONE, OvertoothError.LINK_LOST)))
        // standing in for a reason the person can fix
        assertEquals(Remedy.OPEN_BLUETOOTH_SETTINGS, help(inCall(MicState.ACTIVE, MicSource.PHONE, OvertoothError.BLUETOOTH_UNAVAILABLE))?.remedy)
        // gave up: always a card, "try again" only where the app can start the same call by itself
        assertEquals(Remedy.TRY_AGAIN, help(inCall(MicState.FAILED, error = OvertoothError.CONNECT_FAILED))?.remedy)
        val hosted = inCall(MicState.FAILED, error = OvertoothError.CONNECT_FAILED).copy(kind = CallEngine.Kind.HOST)
        assertEquals(Remedy.NONE, help(hosted)?.remedy)
        assertEquals(true, help(inCall(MicState.CONNECTING, connecting = 9))?.awaitingApproval)
        assertEquals(null, help(inCall(MicState.ACTIVE)))
        assertEquals(null, help(ready))
    }

    /** The options every call opens the microphone with must pass the SDK's own check (2026-12-02: they did not). */
    @Test
    fun callMicrophoneOptionsAreAccepted() {
        val validate = dev.overtooth.sdk.MicOptions::class.java.getDeclaredMethod("validate").apply { isAccessible = true }
        for (latency in dev.overtooth.sdk.LatencyMode.values()) {
            for (override in listOf(0L, 1_000L, 5_000L, 45_000L)) {
                val o = CallEngine.micOptions(latency, override)
                validate.invoke(o)                                   // throws if the SDK would refuse them
                assertEquals(latency, o.latency)
                assertTrue("a call bridges the reconnection with the phone microphone", o.bridgeWhileReconnecting)
                assertEquals(if (override > 0) override else 8_000L, o.connectTimeoutMs)
            }
        }
    }

    @Test
    fun callClock() {
        assertEquals("0:00", clock(0))
        assertEquals("0:09", clock(9))
        assertEquals("10:05", clock(605))
        assertEquals("1:00:00", clock(3600))
        assertEquals("0:00", clock(-3))
    }
}
