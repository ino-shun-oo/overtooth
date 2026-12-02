package dev.overtooth.showcase.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

/** The surface every section sits on. */
@Composable
fun Card(modifier: Modifier = Modifier, border: Color = showcase.cardBorder, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, border),
    ) {
        Column(Modifier.padding(20.dp), content = content)
    }
}

@Composable
fun SectionTitle(text: String, icon: ImageVector? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = showcase.textSoft, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke()
    }
}

/** A small rounded label. */
@Composable
fun Badge(text: String, color: Color, filled: Boolean = false) {
    val background = if (filled) color else color.copy(alpha = 0.14f)
    val foreground = if (filled) MaterialTheme.colorScheme.surface else color
    Text(
        text, style = MaterialTheme.typography.labelSmall, color = foreground, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(background).padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

/** A level bar: 0..1, eased so that it reads as a meter and not as flicker. */
@Composable
fun LevelBar(level: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val shown by animateFloatAsState(level.coerceIn(0f, 1f), tween(180), label = "level")
    Box(modifier.height(height).clip(RoundedCornerShape(50)).background(showcase.track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(max(0.001f, shown)).clip(RoundedCornerShape(50)).background(color))
    }
}

/** Left and right, one above the other: stereo is two different bars; mono is two bars that move together. */
@Composable
fun StereoMeter(left: Float, right: Float, leftLabel: String, rightLabel: String, mono: Boolean) {
    val c = showcase
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(leftLabel, style = MaterialTheme.typography.labelMedium, color = c.textSoft, modifier = Modifier.width(22.dp))
            LevelBar(left, if (mono) c.legacy else c.left, Modifier.weight(1f))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(rightLabel, style = MaterialTheme.typography.labelMedium, color = c.textSoft, modifier = Modifier.width(22.dp))
            LevelBar(right, if (mono) c.legacy else c.right, Modifier.weight(1f))
        }
    }
}

@Composable
fun VolumeRow(icon: ImageVector, label: String, value: Float, color: Color, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Text("${(value * 100).toInt()}", style = MaterialTheme.typography.labelLarge, color = showcase.textSoft)
            }
            Slider(
                value = value, onValueChange = onChange,
                colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color, inactiveTrackColor = showcase.track),
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
    }
}

/** Two or three choices side by side; exactly one is on. */
@Composable
fun <V> Segmented(options: List<Pair<V, String>>, selected: V, onSelect: (V) -> Unit, modifier: Modifier = Modifier, colorOf: @Composable (V) -> Color = { MaterialTheme.colorScheme.primary }) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(showcase.track).padding(4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((value, label) in options) {
            val on = value == selected
            val color = colorOf(value)
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (on) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, color.copy(alpha = 0.6f), RoundedCornerShape(12.dp)) else Modifier)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(value) }
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    color = if (on) color else showcase.textSoft,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

/** A large round button with an icon: play, call, hang up. */
@Composable
fun RoundAction(icon: ImageVector, label: String, color: Color, onColor: Color, size: Dp = 64.dp, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(if (enabled) color else showcase.track)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) onColor else showcase.textSoft, modifier = Modifier.size(size * 0.45f))
    }
}

/** A number with its name underneath: the unit of the quality screen. */
@Composable
fun Metric(label: String, value: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier.semantics(mergeDescendants = true) { }) {
        Text(value, style = MaterialTheme.typography.headlineSmall, color = color, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = showcase.textSoft, maxLines = 2)
    }
}

/** The score as an open ring. */
@Composable
fun ScoreRing(score: Int?, color: Color, modifier: Modifier = Modifier, description: String = "") {
    val sweep by animateFloatAsState(((score ?: 0) / 100f).coerceIn(0f, 1f), tween(500), label = "score")
    val track = showcase.track
    Box(modifier.clearAndSetSemantics { if (description.isNotEmpty()) contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(132.dp)) {
            val stroke = Stroke(width = 12.dp.toPx(), cap = StrokeCap.Round)
            val inset = stroke.width / 2
            val area = Size(size.width - stroke.width, size.height - stroke.width)
            drawArc(track, 135f, 270f, false, Offset(inset, inset), area, style = stroke)
            if (score != null) drawArc(color, 135f, 270f * sweep, false, Offset(inset, inset), area, style = stroke)
        }
        Text(score?.toString() ?: "–", style = MaterialTheme.typography.displayMedium, color = if (score == null) showcase.textSoft else color)
    }
}

/** A line of the last minute. `ceiling` is the value at the top of the chart (it grows if the data exceeds it). */
@Composable
fun Sparkline(values: List<Float>, color: Color, ceiling: Float, modifier: Modifier = Modifier, description: String = "") {
    val grid = showcase.track
    Canvas(modifier.fillMaxWidth().height(72.dp).semantics { if (description.isNotEmpty()) contentDescription = description }) {
        val top = max(ceiling, (values.maxOrNull() ?: 0f) * 1.1f)
        for (i in 0..2) {
            val y = size.height * i / 2f
            drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
        }
        if (values.size < 2) return@Canvas
        val step = size.width / 59f
        val start = size.width - step * (values.size - 1)
        val line = Path()
        values.forEachIndexed { i, v ->
            val x = start + i * step
            val y = size.height * (1 - (v / top).coerceIn(0f, 1f))
            if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(size.width, size.height)
            lineTo(start, size.height)
            close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent)))
        drawPath(line, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** A row that shows three shares of a whole as one bar: original, concealed, silent. */
@Composable
fun ShareBar(original: Float, concealed: Float, silent: Float) {
    val c = showcase
    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(50)).background(c.track)) {
        if (original > 0f) Box(Modifier.weight(max(0.0001f, original)).fillMaxHeight().background(c.good))
        if (concealed > 0f) Box(Modifier.weight(max(0.0001f, concealed)).fillMaxHeight().background(c.fair))
        if (silent > 0f) Box(Modifier.weight(max(0.0001f, silent)).fillMaxHeight().background(c.poor))
    }
}

@Composable
fun Dot(color: Color, size: Dp = 8.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color))
}
