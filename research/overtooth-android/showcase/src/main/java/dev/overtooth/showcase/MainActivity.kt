package dev.overtooth.showcase

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.ui.Alignment
import dev.overtooth.showcase.ui.HelpActions
import dev.overtooth.showcase.ui.StatusPill
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.overtooth.sdk.Overtooth
import dev.overtooth.showcase.i18n.LocalLang
import dev.overtooth.showcase.i18n.T
import dev.overtooth.showcase.i18n.tr
import dev.overtooth.showcase.ui.DeviceActions
import dev.overtooth.showcase.ui.DevicesScreen
import dev.overtooth.showcase.ui.ExperienceActions
import dev.overtooth.showcase.ui.ExperienceScreen
import dev.overtooth.showcase.ui.QualityScreen
import dev.overtooth.showcase.ui.ShowcaseTheme
import dev.overtooth.showcase.ui.Wordmark
import dev.overtooth.showcase.ui.showcase

class MainActivity : ComponentActivity() {
    private val model: ShowcaseViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) remote(intent)
        setContent {
            ShowcaseTheme {
                CompositionLocalProvider(LocalLang provides model.state.lang) { App(model) }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        remote(intent)
    }

    /**
     * Remote control for tests on a phone whose screen cannot be driven from the PC (some phones refuse injected
     * touches). Debug builds only: the activity is exported, and no other app may make a released Showcase open its
     * microphone or a port.
     *     am start -n dev.overtooth.showcase/.MainActivity --es device "Overtooth Dev" --es tab devices
     *     --ez play true|false   --es call echo|host|hangup   --es variant stereo|sim   --es latency balanced|low|robust
     */
    private fun remote(intent: android.content.Intent) {
        val debuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        intent.getStringExtra("device")?.let { model.selectDeviceNamed(it) }
        if (intent.hasExtra("connect_timeout")) model.setConnectTimeout(intent.getIntExtra("connect_timeout", 0).toLong())
        intent.getStringExtra("latency")?.let {
            model.setLatency(when (it) { "low" -> dev.overtooth.sdk.LatencyMode.LOW_LATENCY; "robust" -> dev.overtooth.sdk.LatencyMode.ROBUST; else -> dev.overtooth.sdk.LatencyMode.BALANCED })
        }
        intent.getStringExtra("variant")?.let {
            model.setMusicVariant(if (it == "sim") dev.overtooth.showcase.audio.MusicPlayer.Variant.HANDS_FREE_SIMULATION else dev.overtooth.showcase.audio.MusicPlayer.Variant.STEREO)
        }
        if (intent.hasExtra("play") && intent.getBooleanExtra("play", false) != model.state.musicPlaying) model.toggleMusic()
        when (intent.getStringExtra("call") ?: if (intent.getBooleanExtra("host", false)) "host" else null) {
            "echo" -> model.startCall(dev.overtooth.showcase.call.CallEngine.Kind.ECHO)
            "host" -> model.startCall(dev.overtooth.showcase.call.CallEngine.Kind.HOST)
            "hangup" -> model.hangUp()
        }
        intent.getStringExtra("tab")?.let { model.requestTab(when (it) { "quality" -> 1; "devices" -> 2; else -> 0 }) }
        intent.replaceExtras(android.os.Bundle())
    }

    override fun onResume() {
        super.onResume()
        model.refreshDevices()                                 // the user may have paired something in the settings
    }
}

private val tabs = listOf(
    Icons.Rounded.Headphones to T.TabExperience,
    Icons.Rounded.Insights to T.TabQuality,
    Icons.Rounded.Tune to T.TabDevices,
)

/**
 * The frame around the three screens. On a phone held upright the tabs sit at the bottom. From 600 dp wide (a tablet,
 * a foldable, a phone on its side) they move to a rail on the left, which leaves the height for content; from 720 dp
 * of content the screens lay out in two columns, and past 1200 dp they stop growing so lines stay readable.
 */
@Composable
private fun App(model: ShowcaseViewModel) {
    val state = model.state
    var tab by rememberSaveable { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(model.tabRequest) { model.tabRequest?.let { tab = it } }
    val scrolls = listOf(rememberScrollState(), rememberScrollState(), rememberScrollState())
    val context = androidx.compose.ui.platform.LocalContext.current

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { model.onPermissions() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) model.pickTrack(uri) }
    val grant = { permissions.launch(Overtooth.get(context).requiredPermissions()) }
    val openBluetoothSettings = {
        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    val content: @Composable (Modifier, Boolean) -> Unit = { modifier, wide ->
        BoxWithConstraints(modifier, contentAlignment = Alignment.TopCenter) {
            val twoPane = maxWidth >= 720.dp
            Column(
                Modifier.widthIn(max = 1200.dp).fillMaxSize().verticalScroll(scrolls[tab]).padding(horizontal = if (wide) 24.dp else 16.dp),
            ) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Wordmark()
                    if (twoPane && (state.permissionsGranted || tab == 1)) {
                        Spacer(Modifier.width(16.dp))
                        StatusPill(state, onClick = { tab = 2 }, modifier = Modifier.weight(1f, fill = false))
                    }
                }
                // while the permission card is on screen it says the same thing, larger
                val showPill = state.permissionsGranted || tab == 1
                if (!twoPane && showPill) {
                    Spacer(Modifier.height(10.dp))
                    StatusPill(state, onClick = { tab = 2 })
                }
                Spacer(Modifier.height(if (tab == 0) 4.dp else 18.dp))
                Crossfade(tab, animationSpec = tween(180), label = "tab") { shown ->
                    when (shown) {
                        0 -> ExperienceScreen(
                            state,
                            ExperienceActions(
                                toggleMusic = model::toggleMusic,
                                chooseTrack = { picker.launch(arrayOf("audio/*")) },
                                useDemoTrack = { model.pickTrack(null) },
                                setMusicVolume = model::setMusicVolume,
                                setVoiceVolume = model::setVoiceVolume,
                                setVariant = model::setMusicVariant,
                                startCall = { kind, address -> model.startCall(kind, address) },
                                hangUp = model::hangUp,
                                acknowledgeEnd = model::acknowledgeEnd,
                                setMuted = model::setMuted,
                                setMode = model::setMode,
                                grant = grant,
                                openQuality = { tab = 1 },
                                help = HelpActions(
                                    openBluetoothSettings = openBluetoothSettings, grant = grant,
                                    chooseDevice = { tab = 2 }, retry = model::retryCall,
                                ),
                            ),
                            twoPane = twoPane,
                        )
                        1 -> QualityScreen(state, twoPane = twoPane)
                        else -> DevicesScreen(
                            state,
                            DeviceActions(
                                select = model::selectDevice,
                                refresh = model::refreshDevices,
                                openBluetoothSettings = openBluetoothSettings,
                                grant = grant,
                                setLatency = model::setLatency,
                                setLanguage = model::setLanguage,
                            ),
                            twoPane = twoPane,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (maxWidth >= 600.dp) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)),
                ) {
                    Spacer(Modifier.height(12.dp))
                    tabs.forEachIndexed { index, (icon, label) ->
                        NavigationRailItem(
                            selected = tab == index, onClick = { tab = index },
                            icon = { Icon(icon, contentDescription = null) },
                            label = { Text(tr(label), style = MaterialTheme.typography.labelMedium) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary, selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = showcase.textSoft, unselectedTextColor = showcase.textSoft,
                                indicatorColor = showcase.overtoothSoft,
                            ),
                        )
                    }
                }
                content(
                    Modifier.weight(1f).fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)),
                    true,
                )
            }
        } else {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                bottomBar = {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        tabs.forEachIndexed { index, (icon, label) ->
                            NavigationBarItem(
                                selected = tab == index, onClick = { tab = index },
                                icon = { Icon(icon, contentDescription = null) },
                                label = { Text(tr(label), style = MaterialTheme.typography.labelMedium) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary, selectedTextColor = MaterialTheme.colorScheme.primary,
                                    unselectedIconColor = showcase.textSoft, unselectedTextColor = showcase.textSoft,
                                    indicatorColor = showcase.overtoothSoft,
                                ),
                            )
                        }
                    }
                },
            ) { inner -> content(Modifier.fillMaxSize().padding(inner), false) }
        }
    }
}
