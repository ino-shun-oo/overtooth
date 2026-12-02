package dev.overtooth.showcase.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicNone
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.overtooth.core.OvertoothError
import dev.overtooth.sdk.MicQuality
import dev.overtooth.sdk.MicSource
import dev.overtooth.sdk.MicState
import dev.overtooth.showcase.UiState
import dev.overtooth.showcase.clock
import dev.overtooth.showcase.audio.MusicPlayer
import dev.overtooth.showcase.call.CallEngine
import dev.overtooth.showcase.call.CallLink
import dev.overtooth.showcase.i18n.T
import dev.overtooth.showcase.i18n.tr
import java.util.Locale

/** Everything the first screen can ask the app to do. */
class ExperienceActions(
    val toggleMusic: () -> Unit,
    val chooseTrack: () -> Unit,
    val useDemoTrack: () -> Unit,
    val setMusicVolume: (Float) -> Unit,
    val setVoiceVolume: (Float) -> Unit,
    val setVariant: (MusicPlayer.Variant) -> Unit,
    val startCall: (CallEngine.Kind, Pair<String, Int>?) -> Unit,
    val hangUp: () -> Unit,
    val acknowledgeEnd: () -> Unit,
    val setMuted: (Boolean) -> Unit,
    val setMode: (CallEngine.Mode) -> Unit,
    val grant: () -> Unit,
    val openQuality: () -> Unit,
    val help: HelpActions,
)

@Composable
fun errorText(error: OvertoothError): String = tr(
    when (error) {
        OvertoothError.BLUETOOTH_UNAVAILABLE -> T.ErrBluetooth
        OvertoothError.PERMISSION_MISSING -> T.ErrPermission
        OvertoothError.DEVICE_NOT_PAIRED -> T.ErrNotPaired
        OvertoothError.SERVICE_NOT_FOUND -> T.ErrNoService
        OvertoothError.CONNECT_FAILED -> T.ErrConnect
        OvertoothError.PROTOCOL_ERROR -> T.ErrProtocol
        OvertoothError.NO_COMMON_CODEC -> T.ErrCodec
        OvertoothError.LINK_LOST -> T.ErrLinkLost
        OvertoothError.DECODER_FAILED -> T.ErrDecoder
        OvertoothError.FALLBACK_FAILED -> T.ErrFallback
        OvertoothError.INTERNAL -> T.ErrInternal
    }
)

/** What the stage and its caption show for a state: one place decides, so picture and words never disagree. */
private class Scene(val title: String, val body: String, val color: Color, val micOn: Boolean, val busy: Boolean)

@Composable
private fun scene(state: UiState): Scene {
    val c = showcase
    val legacy = state.mode == CallEngine.Mode.LEGACY && state.inCall
    return when {
        // the simulation is not stereo: the caption must not say it is
        !state.inCall && state.musicPlaying && state.musicVariant == MusicPlayer.Variant.HANDS_FREE_SIMULATION ->
            Scene(tr(T.StageSimulated), tr(T.StageSimulatedBody), c.legacy, false, false)
        !state.inCall -> Scene(
            tr(if (state.musicPlaying) T.StagePlaying else T.StageIdle),
            tr(if (state.musicPlaying) T.StagePlayingBody else T.StageIdleBody), if (state.musicPlaying) c.overtooth else c.textSoft, false, false,
        )
        legacy -> Scene(tr(T.HeroLegacy), tr(T.HeroLegacyBody), c.legacy, true, false)
        state.micState == MicState.FAILED -> Scene(tr(T.HeroFailed), "", c.poor, false, false)   // the reason and what to do: HelpCard
        state.micState == MicState.RECONNECTING -> Scene(tr(T.HeroReconnecting), tr(T.ErrLinkLost), c.fair, false, true)
        state.micState != MicState.ACTIVE -> Scene(tr(T.HeroConnecting), "", c.overtooth, false, true)
        state.micSource == MicSource.PHONE -> Scene(
            tr(T.HeroPhoneMic),
            when {
                state.selectedDevice == null -> tr(T.HeroPhoneMicNoDevice)
                state.micError == OvertoothError.SERVICE_NOT_FOUND || state.micError == null -> tr(T.HeroPhoneMicBody)
                else -> tr(T.HeroPhoneMicLost)
            },
            c.phone, true, false,
        )
        else -> Scene(tr(T.HeroOvertooth), tr(T.HeroOvertoothBody), c.overtooth, true, false)
    }
}

/**
 * The first screen. On a phone held upright, one column: the stage and the two things to do, then the cards. On a
 * wide screen (a tablet, or a phone on its side) the stage stays in view on the left and the cards go to the right.
 */
@Composable
fun ExperienceScreen(state: UiState, actions: ExperienceActions, twoPane: Boolean = false) {
    if (twoPane) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.weight(1f)) { ExperienceStage(state, actions) }
            Column(Modifier.weight(1f)) {
                ExperienceActionsBlock(state, actions)        // the two things to do stay at the top, in view
                Spacer(Modifier.height(16.dp))
                ExperienceCards(state, actions, first = true)
            }
        }
    } else {
        Column {
            ExperienceStage(state, actions)
            Spacer(Modifier.height(20.dp))
            ExperienceActionsBlock(state, actions)
            ExperienceCards(state, actions, first = false)
        }
    }
}

@Composable
private fun ExperienceCards(state: UiState, actions: ExperienceActions, first: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = if (first) 0.dp else 16.dp)) {
        CompareCard(state, actions)
        MixerCard(state, actions)
        TwoPhonesCard(state, actions)
    }
}

@Composable
private fun ExperienceStage(state: UiState, actions: ExperienceActions) {
    val c = showcase
    val legacyLive = state.mode == CallEngine.Mode.LEGACY && state.inCall
    val scene = scene(state)
    val mono = state.musicVariant == MusicPlayer.Variant.HANDS_FREE_SIMULATION || legacyLive
    val stageDescription = listOfNotNull(
        scene.title,
        if (state.musicPlaying) tr(if (mono) T.StageMono else T.StageStereo) else null,
        if (scene.micOn && !state.muted) tr(T.StageMicOn) else null,
    ).joinToString(". ")
    Column {
        if (!state.permissionsGranted) {
            PermissionCard(actions.grant)
            Spacer(Modifier.height(16.dp))
        }

        // ---- the picture: two ears and a microphone
        Stage(
            left = state.levelLeft, right = state.levelRight,
            mono = state.musicVariant == MusicPlayer.Variant.HANDS_FREE_SIMULATION,
            levelsKnown = state.levelsKnown && !legacyLive,       // what a headset plays in the conventional mode cannot be seen from here
            micOn = scene.micOn, micLevel = if (state.muted) 0f else state.micLevel * 1.6f, busy = scene.busy,
            accent = scene.color,
            micIcon = when {
                !state.inCall -> Icons.Rounded.MicNone
                state.muted -> Icons.Rounded.MicOff
                state.micSource == MicSource.PHONE && scene.micOn -> Icons.Rounded.PhoneAndroid
                else -> Icons.Rounded.Mic
            },
            description = stageDescription,
        )
        StageCaption(scene.title, scene.body, scene.color)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            when {
                legacyLive -> Badge(tr(T.CallChannel), c.legacy)
                state.musicVariant == MusicPlayer.Variant.HANDS_FREE_SIMULATION -> {
                    Badge("MONO", c.legacy)
                    Spacer(Modifier.width(8.dp))
                    Badge(tr(T.Simulated), c.legacy)
                }
                else -> Badge("STEREO", c.overtooth)
            }
            val q = state.quality
            if (q != null && q.isMeasured && !q.delayMs().isNaN()) {
                Spacer(Modifier.width(8.dp))
                Badge(tr(T.Ms, String.format(Locale.US, "%.0f", q.delayMs())), scene.color)
            }
        }
    }
}

@Composable
private fun ExperienceActionsBlock(state: UiState, actions: ExperienceActions) {
    val c = showcase
    Column {
        // ---- the two things to do, side by side
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionTile(
                icon = if (state.musicPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                title = tr(T.Music),
                subtitle = if (state.musicPlaying) (state.pickedName ?: tr(T.DemoTrackName)) else tr(T.TilePlayHint),
                color = c.left, onColor = Color(0xFF00201A), active = state.musicPlaying,
                step = if (!state.everPlayed) 1 else null,
                modifier = Modifier.weight(1f).fillMaxHeight(), onClick = actions.toggleMusic,
            )
            if (state.inCall) {
                ActionTile(
                    icon = Icons.Rounded.CallEnd, title = tr(T.HangUp),
                    subtitle = tr(when (state.phase) {
                        CallEngine.Phase.ACTIVE -> if (state.kind == CallEngine.Kind.ECHO) T.EchoTime else T.CallTime
                        CallEngine.Phase.WAITING_FOR_PEER -> T.WaitingForPeer
                        else -> T.CallConnecting
                    }, clock(state.callSeconds)),
                    color = c.poor, onColor = Color.White, active = true, step = null,
                    modifier = Modifier.weight(1f).fillMaxHeight(), onClick = actions.hangUp,
                )
            } else {
                ActionTile(
                    icon = Icons.Rounded.Call, title = tr(T.EchoCall), subtitle = tr(T.TileEchoHint),
                    color = c.right, onColor = Color.White, active = false,
                    step = if (!state.everCalled) 2 else null, enabled = state.permissionsGranted,
                    modifier = Modifier.weight(1f).fillMaxHeight(), onClick = { actions.startCall(CallEngine.Kind.ECHO, null) },
                )
            }
        }

        AnimatedVisibility(state.echoNeedsHeadset && !state.inCall, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Text(
                tr(T.EchoNeedsHeadset), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.fair.copy(alpha = 0.14f)).padding(14.dp),
            )
        }
        AnimatedVisibility(
            state.phase == CallEngine.Phase.ENDED && state.callEnd != null && state.callEnd != CallLink.End.HUNG_UP,
            enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut(),
        ) {
            Row(
                Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.fair.copy(alpha = 0.14f)).padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    tr(when (state.callEnd) {
                        CallLink.End.PEER_HUNG_UP -> T.CallEndedPeer
                        CallLink.End.PEER_SILENT -> T.CallEndedSilent
                        else -> T.CallEndedNetwork
                    }),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = actions.acknowledgeEnd) { Text("OK") }
            }
        }

        // ---- what stands in the way, and the one thing to do about it
        HelpCard(state, actions.help)

        // ---- while a call is on: who is speaking, mute, and how the link is doing
        AnimatedVisibility(state.inCall, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(top = 12.dp)) { InCallCard(state, actions) }
        }
    }
}

@Composable
fun PermissionCard(grant: () -> Unit) {
    Card(border = showcase.fair.copy(alpha = 0.5f)) {
        Text(tr(T.PermissionTitle), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(tr(T.PermissionBody), style = MaterialTheme.typography.bodyMedium, color = showcase.textSoft)
        Spacer(Modifier.height(14.dp))
        Button(onClick = grant, shape = RoundedCornerShape(14.dp)) { Text(tr(T.Grant)) }
    }
}

@Composable
private fun InCallCard(state: UiState, actions: ExperienceActions) {
    val c = showcase
    Card {
        VoiceMeter(if (state.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, tr(T.YourVoice), if (state.muted) 0f else state.micLevel * 1.6f, c.left)
        Spacer(Modifier.height(12.dp))
        VoiceMeter(
            Icons.Rounded.RecordVoiceOver, tr(if (state.kind == CallEngine.Kind.ECHO) T.EchoVoice else T.TheirVoice),
            state.voiceLevel * 1.6f, c.right,
        )
        if (state.kind == CallEngine.Kind.HOST && state.phase == CallEngine.Phase.WAITING_FOR_PEER) {
            Spacer(Modifier.height(18.dp))
            Text(tr(T.YourAddress), style = MaterialTheme.typography.labelMedium, color = c.textSoft)
            Spacer(Modifier.height(4.dp))
            Text(state.hostAddress ?: tr(T.NoWifiAddress), style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { actions.setMuted(!state.muted) }, shape = RoundedCornerShape(14.dp)) {
                Icon(if (state.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr(if (state.muted) T.Unmute else T.Mute))
            }
            Spacer(Modifier.weight(1f))
            val q = state.quality
            if (q != null && q.isMeasured) {
                val color = when (q.level()) {
                    MicQuality.Level.GOOD -> c.good
                    MicQuality.Level.FAIR -> c.fair
                    MicQuality.Level.POOR -> c.poor
                    else -> c.textSoft
                }
                Row(
                    Modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = actions.openQuality).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Dot(color)
                    Spacer(Modifier.width(8.dp))
                    Text(tr(T.Score) + " " + q.score(), style = MaterialTheme.typography.labelLarge, color = color)
                }
            }
        }
    }
}

@Composable
private fun CompareCard(state: UiState, actions: ExperienceActions) {
    val c = showcase
    Card {
        SectionTitle(tr(T.Compare), Icons.AutoMirrored.Rounded.CompareArrows) { Badge(tr(T.Simulated), c.legacy) }
        Spacer(Modifier.height(6.dp))
        Text(tr(T.CompareBody), style = MaterialTheme.typography.bodyMedium, color = c.textSoft)
        Spacer(Modifier.height(14.dp))
        Segmented(
            options = listOf(MusicPlayer.Variant.STEREO to tr(T.SimStereo), MusicPlayer.Variant.HANDS_FREE_SIMULATION to tr(T.SimLegacy)),
            selected = state.musicVariant, onSelect = actions.setVariant,
            colorOf = { if (it == MusicPlayer.Variant.STEREO) c.overtooth else c.legacy },
        )
        Spacer(Modifier.height(8.dp))
        Text(tr(T.SimCompareBody), style = MaterialTheme.typography.bodySmall, color = c.textSoft)

        // the real switch: only where a headset with the hands-free profile is connected, and only during a call
        AnimatedVisibility(state.legacyHeadsetPresent && state.inCall) {
            Column(Modifier.padding(top = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(T.LegacyLive), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Badge(tr(T.RealSwitch), c.overtooth)
                }
                Spacer(Modifier.height(10.dp))
                Segmented(
                    options = listOf(CallEngine.Mode.OVERTOOTH to tr(T.ModeOvertooth), CallEngine.Mode.LEGACY to tr(T.ModeLegacy)),
                    selected = state.mode, onSelect = actions.setMode,
                    colorOf = { if (it == CallEngine.Mode.LEGACY) c.legacy else c.overtooth },
                )
                if (state.mode == CallEngine.Mode.LEGACY) {
                    Spacer(Modifier.height(8.dp))
                    Text(tr(T.LegacyListen), style = MaterialTheme.typography.bodySmall, color = c.legacy)
                }
            }
        }
    }
}

@Composable
private fun MixerCard(state: UiState, actions: ExperienceActions) {
    Card {
        SectionTitle(tr(T.Mixer), Icons.Rounded.Tune)
        Spacer(Modifier.height(6.dp))
        SlimSlider(Icons.Rounded.MusicNote, tr(T.MusicVolume), state.musicVolume, showcase.left, actions.setMusicVolume)
        SlimSlider(Icons.Rounded.RecordVoiceOver, tr(T.VoiceVolume), state.voiceVolume, showcase.right, actions.setVoiceVolume)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = actions.chooseTrack) {
                Icon(Icons.Rounded.LibraryMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(tr(T.ChooseTrack))
            }
            if (state.pickedName != null) TextButton(onClick = actions.useDemoTrack) { Text(tr(T.UseDemoTrack)) }
        }
    }
}

/** The call between two phones: tucked away until wanted, because most people try the app with one phone. */
@Composable
private fun TwoPhonesCard(state: UiState, actions: ExperienceActions) {
    val c = showcase
    var open by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    var badAddress by rememberSaveable { mutableStateOf(false) }
    Card {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Groups, contentDescription = null, tint = c.textSoft, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(tr(T.LanCall), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(tr(T.LanCallBody), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
            }
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = c.textSoft)
        }
        AnimatedVisibility(open && !state.inCall) {
            Column(Modifier.padding(top = 14.dp)) {
                OutlinedTextField(
                    value = address, onValueChange = { address = it; badAddress = false }, singleLine = true,
                    label = { Text(tr(T.PeerAddress), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    placeholder = { Text("192.168.1.20:47600", color = c.textSoft) },
                    isError = badAddress, supportingText = if (badAddress) ({ Text(tr(T.BadAddress)) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { actions.startCall(CallEngine.Kind.HOST, null) }, enabled = state.permissionsGranted,
                        shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text(tr(T.HostCall)) }
                    Button(
                        onClick = {
                            val parsed = CallLink.parseAddress(address)
                            if (parsed == null) badAddress = true else actions.startCall(CallEngine.Kind.JOIN, parsed)
                        },
                        enabled = state.permissionsGranted, shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary, contentColor = MaterialTheme.colorScheme.onSecondary),
                        modifier = Modifier.weight(1f).height(48.dp),
                    ) { Text(tr(T.JoinCall)) }
                }
                Spacer(Modifier.height(8.dp))
                Text(tr(T.LanNotice), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
            }
        }
    }
}
