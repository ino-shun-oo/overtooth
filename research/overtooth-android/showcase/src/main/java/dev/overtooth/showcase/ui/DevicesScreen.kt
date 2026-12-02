package dev.overtooth.showcase.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.overtooth.core.OvertoothError
import dev.overtooth.sdk.LatencyMode
import dev.overtooth.sdk.Overtooth
import dev.overtooth.sdk.OvertoothDevice
import dev.overtooth.showcase.UiState
import dev.overtooth.showcase.i18n.T
import dev.overtooth.showcase.i18n.tr

class DeviceActions(
    val select: (String?) -> Unit,
    val refresh: () -> Unit,
    val openBluetoothSettings: () -> Unit,
    val grant: () -> Unit,
    val setLatency: (LatencyMode) -> Unit,
    val setLanguage: (String) -> Unit,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesScreen(state: UiState, actions: DeviceActions, twoPane: Boolean = false) {
    val c = showcase
    val devicesCard: @Composable () -> Unit = {
        Card {
            SectionTitle(tr(T.PairedDevices), Icons.Rounded.Bluetooth) {
                IconButton(onClick = actions.refresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = tr(T.Refresh), tint = c.textSoft)
                }
            }
            when (state.unavailable) {
                OvertoothError.BLUETOOTH_UNAVAILABLE -> Notice(tr(T.BluetoothOff), c.fair)
                OvertoothError.DECODER_FAILED -> Notice(tr(T.UnsupportedPhone), c.poor)
                else -> Unit
            }
            Spacer(Modifier.height(8.dp))
            if (state.devices.isEmpty()) {
                Text(tr(T.NoDevices), style = MaterialTheme.typography.bodyMedium, color = c.textSoft, modifier = Modifier.padding(vertical = 8.dp))
            }
            val selected = state.selectedDevice
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.selectableGroup()) {
                for (device in state.devices) {
                    val on = selected?.address == device.address
                    DeviceRow(
                        icon = Icons.Rounded.Headphones, name = device.name, on = on, onClick = { actions.select(device.address) },
                    ) {
                        when (device.support) {
                            OvertoothDevice.Support.LISTED -> Badge(tr(T.BadgeOvertooth), c.overtooth, filled = true)
                            OvertoothDevice.Support.NOT_LISTED -> Badge(tr(T.BadgeOrdinary), c.textSoft)
                            OvertoothDevice.Support.UNKNOWN -> Badge(tr(T.BadgeUnknown), c.textSoft)
                        }
                        if (device.audioConnected) Badge(tr(T.BadgePlaying), c.right)
                        if (on) Badge(tr(T.BadgeSelected), c.left)
                    }
                }
                DeviceRow(
                    icon = Icons.Rounded.PhoneAndroid, name = tr(T.PhoneMicOnly), on = state.phoneMicOnly || selected == null,
                    onClick = { actions.select(null) },
                ) {}
            }
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = actions.openBluetoothSettings, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Text(tr(T.OpenBluetoothSettings))
            }
            Spacer(Modifier.height(6.dp))
            Text(tr(T.PairingHint), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
        }
    }
    val settings: @Composable () -> Unit = {
        Card {
            SectionTitle(tr(T.Latency), Icons.Rounded.Timer)
            Spacer(Modifier.height(12.dp))
            Segmented(
                options = listOf(
                    LatencyMode.BALANCED to tr(T.LatencyBalanced),
                    LatencyMode.LOW_LATENCY to tr(T.LatencyLow),
                    LatencyMode.ROBUST to tr(T.LatencyRobust),
                ),
                selected = state.latency, onSelect = actions.setLatency,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                tr(when (state.latency) {
                    LatencyMode.BALANCED -> T.LatencyBalancedBody
                    LatencyMode.LOW_LATENCY -> T.LatencyLowBody
                    LatencyMode.ROBUST -> T.LatencyRobustBody
                }),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text(tr(T.AppliesNextCall), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
        }

        Card {
            SectionTitle(tr(T.Language), Icons.Rounded.Language)
            Spacer(Modifier.height(12.dp))
            Segmented(
                options = listOf("system" to tr(T.LangSystem), "ja" to tr(T.LangJa), "en" to tr(T.LangEn)),
                selected = state.langChoice, onSelect = actions.setLanguage,
            )
        }

        Card {
            SectionTitle(tr(T.About), Icons.Rounded.Info)
            Spacer(Modifier.height(8.dp))
            Text(tr(T.AboutBody, Overtooth.VERSION), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
            // which build this is, as a test report names it (commit and build number)
            val context = androidx.compose.ui.platform.LocalContext.current
            val build = androidx.compose.runtime.remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "" }
            Spacer(Modifier.height(6.dp))
            Text(tr(T.BuildLabel, build), style = MaterialTheme.typography.labelSmall, color = c.textSoft)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (!state.permissionsGranted) PermissionCard(actions.grant)
        if (twoPane) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) { devicesCard() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { settings() }
            }
        } else {
            devicesCard()
            settings()
        }
    }
}

@Composable
private fun Notice(text: String, color: Color) {
    Text(
        text, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.14f)).padding(12.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceRow(icon: ImageVector, name: String, on: Boolean, onClick: () -> Unit, badges: @Composable () -> Unit) {
    val c = showcase
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .border(1.dp, if (on) c.left.copy(alpha = 0.7f) else c.cardBorder, RoundedCornerShape(16.dp))
            .selectable(selected = on, role = Role.RadioButton, onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (on) c.left else c.textSoft, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { badges() }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
            tint = if (on) c.left else c.textSoft, modifier = Modifier.size(22.dp),
        )
    }
}
