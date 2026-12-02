package dev.overtooth.showcase.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.overtooth.sdk.MicQuality
import dev.overtooth.sdk.MicSource
import dev.overtooth.showcase.DelayBand
import dev.overtooth.showcase.GapBand
import dev.overtooth.showcase.UiState
import dev.overtooth.showcase.delayBand
import dev.overtooth.showcase.gapBand
import dev.overtooth.showcase.call.CallEngine
import dev.overtooth.showcase.i18n.T
import dev.overtooth.showcase.i18n.tr
import java.util.Locale

private fun one(value: Double) = if (value.isNaN()) "–" else String.format(Locale.US, "%.0f", value)
private fun tenth(value: Double) = if (value.isNaN()) "–" else String.format(Locale.US, "%.1f", value)

@Composable
fun QualityScreen(state: UiState, twoPane: Boolean = false) {
    val c = showcase
    val q = state.quality
    if (q == null || !q.isMeasured) {
        // Nothing is being measured: say so, and say what will appear, instead of a wall of dashes.
        Card {
            Column(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.Speed, contentDescription = null, tint = c.textSoft, modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(14.dp))
                val waiting = state.inCall && state.mode == CallEngine.Mode.OVERTOOTH && state.micSource == MicSource.EARBUD
                Text(tr(if (waiting) T.QualityUnknown else T.QualityNoLink), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    tr(T.QualityEmptyBody), style = MaterialTheme.typography.bodyMedium, color = c.textSoft, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
        return
    }

    val color = when (q.level()) {
        MicQuality.Level.GOOD -> c.good
        MicQuality.Level.FAIR -> c.fair
        MicQuality.Level.POOR -> c.poor
        MicQuality.Level.UNKNOWN -> c.textSoft
    }
    val summary = tr(when (delayBand(q.delayMs())) {
        DelayBand.QUICK -> T.SummaryQuick
        DelayBand.SLIGHT -> T.SummarySlight
        DelayBand.NOTICEABLE -> T.SummaryNoticeable
    }, one(q.delayMs())) + tr(when (gapBand(q.originalShare())) {
        GapBand.RARE -> T.SummaryRare
        GapBand.OCCASIONAL -> T.SummaryOccasional
        GapBand.FREQUENT -> T.SummaryFrequent
    })
    val headline: @Composable () -> Unit = {
        Card {
            SectionTitle(tr(T.Quality), Icons.Rounded.Speed) { Badge(tr(T.Measured), c.overtooth) }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ScoreRing(q.score(), color, description = tr(T.ScoreOf, q.score()))
                Spacer(Modifier.width(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        tr(when (q.level()) {
                            MicQuality.Level.GOOD -> T.QualityGood
                            MicQuality.Level.FAIR -> T.QualityFair
                            MicQuality.Level.POOR -> T.QualityPoor
                            MicQuality.Level.UNKNOWN -> T.QualityUnknown
                        }),
                        style = MaterialTheme.typography.headlineSmall, color = color,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(tr(T.Codec), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
                    Spacer(Modifier.height(2.dp))
                    Text("Opus 16 kHz · ${q.frameMs()} ms", style = MaterialTheme.typography.titleSmall)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(summary, style = MaterialTheme.typography.bodyLarge)
        }
    }
    val delayCard: @Composable () -> Unit = {
        Card {
            SectionTitle(tr(T.MicDelay), Icons.Rounded.Insights)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                Metric(tr(T.MicDelay), tr(T.Ms, one(q.delayMs())), Modifier.weight(1f), c.left)
                Metric(tr(T.DelayP95), tr(T.Ms, one(q.delayP95Ms())), Modifier.weight(1f))
                Metric(tr(T.Hold), tr(T.Ms, one(q.bufferMs())), Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            Text(tr(T.MicDelayHelp), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
            Spacer(Modifier.height(18.dp))
            val original = q.originalShare().toFloat()
            val silent = q.silentShare().toFloat()
            val concealed = (1f - original - silent).coerceAtLeast(0f)
            ShareBar(original, concealed, silent)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth()) {
                Metric(tr(T.Original), tr(T.Percent, tenth(original * 100.0)), Modifier.weight(1f), c.good)
                Metric(tr(T.Concealed), tr(T.Percent, tenth(concealed * 100.0)), Modifier.weight(1f), c.fair)
                Metric(tr(T.Silent), tr(T.Percent, tenth(silent * 100.0)), Modifier.weight(1f), c.poor)
            }
        }
    }
    val chartCard: @Composable () -> Unit = {
        Card {
            SectionTitle(tr(T.Last60s), Icons.AutoMirrored.Rounded.ShowChart)
            Spacer(Modifier.height(14.dp))
            Text(tr(T.DelayChart), style = MaterialTheme.typography.labelMedium, color = c.textSoft)
            Spacer(Modifier.height(6.dp))
            Sparkline(state.delayHistory, c.left, ceiling = 120f, description = chartWords(tr(T.DelayChart), state.delayHistory, " ms"))
            Spacer(Modifier.height(16.dp))
            Text(tr(T.LossChart), style = MaterialTheme.typography.labelMedium, color = c.textSoft)
            Spacer(Modifier.height(6.dp))
            Sparkline(state.lossHistory, c.fair, ceiling = 5f, description = chartWords(tr(T.LossChart), state.lossHistory, " %"))
        }
    }
    val detailCard: @Composable () -> Unit = {
        Card {
            Row(Modifier.fillMaxWidth()) {
                Metric(tr(T.RoundTrip), tr(T.Ms, tenth(q.roundTripMs())), Modifier.weight(1f))
                Metric(tr(T.Bitrate), tr(T.Kbps, tenth(q.bitrateKbps())), Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                Metric(tr(T.ClockCorrection), tr(T.Ppm, one(q.clockCorrectionPpm())), Modifier.weight(1f))
                Metric(tr(T.Reconnects), q.reconnects().toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Text(tr(T.QualityFootnote), style = MaterialTheme.typography.bodySmall, color = c.textSoft)
        }
    }
    if (twoPane) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { headline(); chartCard() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { delayCard(); detailCard() }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { headline(); delayCard(); chartCard(); detailCard() }
    }
}

/** A chart in words, for TalkBack: its name, the latest and the highest value of the last minute. */
@Composable
private fun chartWords(name: String, values: List<Float>, unit: String): String {
    if (values.isEmpty()) return name
    val f = { v: Float -> String.format(Locale.US, "%.0f", v) + unit }
    return name + ": " + tr(T.ChartSummary, f(values.last()), f(values.max()))
}
