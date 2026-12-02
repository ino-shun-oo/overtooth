package dev.overtooth.showcase.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.overtooth.showcase.Remedy
import dev.overtooth.showcase.Status
import dev.overtooth.showcase.UiState
import dev.overtooth.showcase.call.CallEngine
import dev.overtooth.showcase.i18n.T
import dev.overtooth.showcase.i18n.tr
import dev.overtooth.showcase.help
import dev.overtooth.showcase.status
import dev.overtooth.sdk.MicSource
import dev.overtooth.sdk.MicState

@Composable
private fun statusColor(s: Status): Color {
    val c = showcase
    return when (s) {
        Status.OVERTOOTH, Status.READY_OVERTOOTH, Status.CONNECTING, Status.AWAITING_APPROVAL -> c.overtooth
        Status.PHONE_MIC -> c.phone
        Status.LEGACY -> c.legacy
        Status.RECONNECTING, Status.NEEDS_PERMISSION, Status.BLUETOOTH_OFF -> c.fair
        Status.FAILED -> c.poor
        Status.NO_DEVICE, Status.READY_ORDINARY, Status.READY_UNKNOWN -> c.textSoft
    }
}

@Composable
private fun statusText(s: Status, state: UiState): String {
    val name = state.selectedDevice?.name ?: ""
    return when (s) {
        Status.NEEDS_PERMISSION -> tr(T.StNeedsPermission)
        Status.BLUETOOTH_OFF -> tr(T.StBluetoothOff)
        Status.NO_DEVICE -> tr(T.StNoDevice)
        Status.READY_OVERTOOTH -> tr(T.StReadyOvertooth, name)
        Status.READY_ORDINARY -> tr(T.StReadyOrdinary, name)
        Status.READY_UNKNOWN -> tr(T.StReadyUnknown, name)
        Status.CONNECTING -> tr(T.StConnecting, name)
        Status.AWAITING_APPROVAL -> tr(T.StAwaitingApproval, name)
        Status.RECONNECTING -> tr(T.StReconnecting)
        Status.OVERTOOTH -> tr(T.StOvertooth, name)
        Status.PHONE_MIC -> tr(T.StPhoneMic)
        Status.LEGACY -> tr(T.StLegacy, name)
        Status.FAILED -> tr(T.StFailed)
    }
}

/**
 * One line under the name that always says where the microphone stands and with which earbud. Tapping it opens the
 * devices screen, where that can be changed. The sentence under the stage is what TalkBack announces on a change, so
 * this line is not a live region (it would say the same thing twice).
 */
@Composable
fun StatusPill(state: UiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val s = status(state)
    val target = statusColor(s)
    val color by animateColorAsState(target, tween(400), label = "statusColor")
    val text = statusText(s, state)          // read once by TalkBack: the row merges its text, and says it opens the devices screen
    val open = tr(T.StOpenDevices)
    val pulse by rememberInfiniteTransition(label = "statusPulse").animateFloat(
        1f, 0.25f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "statusPulseValue",
    )
    Row(
        modifier.widthIn(max = 520.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.10f)).border(1.dp, color.copy(alpha = 0.28f), RoundedCornerShape(50))
            .clickable(role = Role.Button, onClickLabel = open, onClick = onClick)
            .padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).alpha(if (s.busy) pulse else 1f).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(4.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = color.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
    }
}

/** Everything the help card can ask the app to do. */
class HelpActions(
    val openBluetoothSettings: () -> Unit,
    val grant: () -> Unit,
    val chooseDevice: () -> Unit,
    val retry: () -> Unit,
)

/**
 * When something stands in the way, a card that says what happened and offers the one thing to do about it. Shown
 * during a call: when the microphone gave up, when the phone microphone stands in for a reason the person can fix,
 * and when a device seems to wait for an approval.
 */
@Composable
fun HelpCard(state: UiState, actions: HelpActions) {
    val c = showcase
    val h = help(state) ?: return
    if (h.awaitingApproval) {
        HelpSurface(c.overtooth) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.HourglassTop, contentDescription = null, tint = c.overtooth, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(tr(T.ApprovalHint), style = MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }
    val error = h.error ?: return
    val final = h.final
    val standingIn = !final
    val r = h.remedy
    val color = if (final) c.poor else c.fair
    HelpSurface(color) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.Info, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(errorText(error), style = MaterialTheme.typography.bodyMedium)
                if (standingIn) {
                    Spacer(Modifier.padding(top = 4.dp))
                    Text(tr(T.RemedyWhilePhone), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
                }
            }
        }
        if (r != Remedy.NONE) {
            Spacer(Modifier.padding(top = 10.dp))
            Button(
                onClick = when (r) {
                    Remedy.OPEN_BLUETOOTH_SETTINGS -> actions.openBluetoothSettings
                    Remedy.GRANT_PERMISSIONS -> actions.grant
                    Remedy.CHOOSE_DEVICE -> actions.chooseDevice
                    else -> actions.retry
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(tr(when (r) {
                    Remedy.OPEN_BLUETOOTH_SETTINGS -> T.RemedyBluetooth
                    Remedy.GRANT_PERMISSIONS -> T.RemedyGrant
                    Remedy.CHOOSE_DEVICE -> T.RemedyChoose
                    else -> T.RemedyRetry
                }))
            }
        }
    }
}

@Composable
private fun HelpSurface(color: Color, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.30f), RoundedCornerShape(18.dp)).padding(14.dp),
        content = content,
    )
}
