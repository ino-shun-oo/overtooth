package dev.overtooth.showcase.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The picture at the top of the app: the two ears as two arcs that follow the music, and the microphone in the middle.
 * It is the whole claim of Overtooth in one glance: when the microphone lights up, the two arcs keep moving apart
 * from each other. In the conventional mode they collapse into one colour and one movement.
 */
@Composable
fun Stage(
    left: Float, right: Float,          // music level per ear, 0..1
    mono: Boolean,                      // the music is (shown as) one channel
    levelsKnown: Boolean,               // false: a picked track, whose levels the app does not know
    micOn: Boolean, micLevel: Float,    // microphone delivering sound, and how loud
    busy: Boolean,                      // connecting or reconnecting
    accent: Color,                      // the colour of the current state
    micIcon: ImageVector,
    description: String,                // what TalkBack says for the picture
    modifier: Modifier = Modifier,
) {
    val c = showcase
    // On a short screen the picture gives way, so that the two things to do stay in view without scrolling.
    val screenHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val tall = screenHeight >= 700
    val stageHeight = when {
        tall -> 236.dp
        screenHeight >= 480 -> 180.dp
        else -> 140.dp                  // a phone on its side
    }
    val l by animateFloatAsState(left.coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessMediumLow), label = "left")
    val r by animateFloatAsState(right.coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessMediumLow), label = "right")
    val voice by animateFloatAsState(if (micOn) micLevel.coerceIn(0f, 1f) else 0f, spring(stiffness = Spring.StiffnessMedium), label = "voice")
    val glow by animateColorAsState(accent, tween(500), label = "accent")
    val leftColor by animateColorAsState(if (mono) c.legacy else c.left, tween(400), label = "leftColor")
    val rightColor by animateColorAsState(if (mono) c.legacy else c.right, tween(400), label = "rightColor")
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Restart), label = "pulseValue",
    )
    val track = c.track
    val surface = MaterialTheme.colorScheme.surface
    val idleInk = c.textSoft

    Box(modifier.fillMaxWidth().height(stageHeight).clearAndSetSemantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().height(stageHeight)) {
            val centre = Offset(size.width / 2, size.height / 2)
            val radius = size.height * 0.40f
            // a soft light in the colour of the state
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.20f), Color.Transparent), centre, radius * 2.1f), radius * 2.1f, centre)

            val stroke = 10.dp.toPx()
            val box = Size(radius * 2, radius * 2)
            val topLeft = Offset(centre.x - radius, centre.y - radius)
            // the resting shape of each ear, then how much of it the music lights up
            drawArc(track, 115f, 130f, false, topLeft, box, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(track, -65f, 130f, false, topLeft, box, style = Stroke(stroke, cap = StrokeCap.Round))
            if (levelsKnown) {
                val ls = 10f + 120f * l
                val rs = 10f + 120f * r
                drawArc(leftColor, 180f - ls / 2, ls, false, topLeft, box, style = Stroke(stroke, cap = StrokeCap.Round))
                drawArc(rightColor, -rs / 2, rs, false, topLeft, box, style = Stroke(stroke, cap = StrokeCap.Round))
                // an outer echo of each ear, fainter, so loud moments read from across the room
                val outer = radius + 18.dp.toPx()
                val outerBox = Size(outer * 2, outer * 2)
                val outerTop = Offset(centre.x - outer, centre.y - outer)
                drawArc(leftColor.copy(alpha = 0.35f * l), 180f - ls * 0.35f, ls * 0.7f, false, outerTop, outerBox, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                drawArc(rightColor.copy(alpha = 0.35f * r), -rs * 0.35f, rs * 0.7f, false, outerTop, outerBox, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
            }

            // the microphone
            val disc = radius * 0.50f
            if (busy) {
                drawCircle(glow.copy(alpha = 0.45f * (1 - pulse)), disc + disc * 0.7f * pulse, centre, style = Stroke(3.dp.toPx()))
            }
            if (micOn) {
                drawCircle(glow.copy(alpha = 0.22f), disc + 6.dp.toPx() + disc * 0.55f * voice, centre)
            }
            drawCircle(surface, disc, centre)
            drawCircle(if (micOn || busy) glow else track, disc, centre, style = Stroke(3.dp.toPx()))
        }
        Icon(micIcon, contentDescription = null, tint = if (micOn || busy) glow else idleInk, modifier = Modifier.size(if (tall) 34.dp else 26.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("L", style = MaterialTheme.typography.labelMedium, color = c.textSoft)
            Text("R", style = MaterialTheme.typography.labelMedium, color = c.textSoft)
        }
    }
}

/** The sentence under the stage. It fades from one state to the next instead of jumping. */
@Composable
fun StageCaption(title: String, body: String, color: Color) {
    AnimatedContent(
        targetState = title to body,
        transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) }, label = "caption",
    ) { (t, b) ->
        // a live region: TalkBack reads out the new state when the connection changes, without the person looking
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t, style = MaterialTheme.typography.headlineSmall, color = color, textAlign = TextAlign.Center)
            if (b.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    b, style = MaterialTheme.typography.bodyMedium, color = showcase.textSoft, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
    }
}

/** One of the two things to do: a large tile with an icon, a name and a line that says what is going on. */
@Composable
fun ActionTile(
    icon: ImageVector, title: String, subtitle: String, color: Color, onColor: Color,
    active: Boolean, step: Int?, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val c = showcase
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(stiffness = Spring.StiffnessMedium), label = "press")
    val fill by animateColorAsState(if (active) color else MaterialTheme.colorScheme.surface, tween(250), label = "fill")
    val ink by animateColorAsState(if (active) onColor else MaterialTheme.colorScheme.onSurface, tween(250), label = "ink")
    Box(
        modifier.scale(scale).clip(RoundedCornerShape(28.dp)).background(fill)
            .then(if (active) Modifier else Modifier.background(color.copy(alpha = 0.07f)))
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$title. $subtitle" }
            .padding(18.dp),
    ) {
        Column(Modifier.clearAndSetSemantics { }) {           // the tile's description says it all, once
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(if (active) onColor.copy(alpha = 0.16f) else color),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = if (active) onColor else MaterialTheme.colorScheme.surface, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.weight(1f))
                if (step != null) {
                    Box(Modifier.size(24.dp).clip(CircleShape).background(c.track), contentAlignment = Alignment.Center) {
                        Text(step.toString(), style = MaterialTheme.typography.labelMedium, color = c.textSoft)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle, style = MaterialTheme.typography.bodySmall, color = if (active) ink.copy(alpha = 0.8f) else c.textSoft,
                maxLines = 2, overflow = TextOverflow.Ellipsis, minLines = 2,
            )
        }
    }
}

/** A volume control drawn thin: a line and a dot, in the colour of what it controls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlimSlider(icon: ImageVector, label: String, value: Float, color: Color, onChange: (Float) -> Unit) {
    val c = showcase
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 84.dp, max = 150.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(8.dp))
        val interaction = remember { MutableInteractionSource() }
        Slider(
            value = value, onValueChange = onChange, interactionSource = interaction,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            thumb = { Box(Modifier.size(18.dp).clip(CircleShape).background(color)) },
            track = { state ->
                SliderDefaults.Track(
                    sliderState = state, modifier = Modifier.height(4.dp),
                    colors = SliderDefaults.colors(activeTrackColor = color, inactiveTrackColor = c.track),
                    drawStopIndicator = null, thumbTrackGapSize = 0.dp, trackInsideCornerSize = 2.dp,
                )
            },
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "${(value * 100).toInt()}", style = MaterialTheme.typography.labelLarge, color = c.textSoft,
            textAlign = TextAlign.End, modifier = Modifier.width(30.dp),
        )
    }
}

/** A thin level meter with a caption in front: who is speaking. */
@Composable
fun VoiceMeter(icon: ImageVector, label: String, level: Float, color: Color, labelWidth: Dp = 112.dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = showcase.textSoft, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = showcase.textSoft, modifier = Modifier.widthIn(min = labelWidth, max = 170.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(8.dp))
        LevelBar(level, color, Modifier.weight(1f), height = 6.dp)
    }
}

/** The name, small, with its mark: two rings that overlap. The stage below is what the eye should land on. */
@Composable
fun Wordmark() {
    val c = showcase
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(width = 30.dp, height = 20.dp)) {
            val r = size.height * 0.36f
            val stroke = Stroke(3.dp.toPx())
            drawCircle(c.left, r, Offset(size.width * 0.36f, size.height / 2), style = stroke)
            drawCircle(c.right, r, Offset(size.width * 0.64f, size.height / 2), style = stroke)
        }
        Spacer(Modifier.width(8.dp))
        Text("overtooth", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.width(8.dp))
        Text("showcase", style = MaterialTheme.typography.titleLarge, color = c.textSoft)
    }
}
