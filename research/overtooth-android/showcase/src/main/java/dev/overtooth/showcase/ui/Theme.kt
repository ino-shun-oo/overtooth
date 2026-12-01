package dev.overtooth.showcase.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.overtooth.showcase.R

/** LINE Seed JP: one family for Japanese and Latin, so the two languages look like one product. */
val LineSeed = FontFamily(
    Font(R.font.line_seed_jp_regular, FontWeight.Normal),
    Font(R.font.line_seed_jp_bold, FontWeight.Bold),
    Font(R.font.line_seed_jp_extrabold, FontWeight.ExtraBold),
)

/** Colours with a meaning in this app, beyond what Material's scheme names. */
@Immutable
data class ShowcaseColors(
    val overtooth: Color,          // the Overtooth state: stereo kept
    val overtoothSoft: Color,
    val legacy: Color,             // the conventional hands-free state
    val legacySoft: Color,
    val phone: Color,              // fallback: the phone microphone
    val good: Color,
    val fair: Color,
    val poor: Color,
    val left: Color,               // the two ears
    val right: Color,
    val cardBorder: Color,
    val track: Color,              // empty part of meters and sliders
    val textSoft: Color,
) {
    val accent: Brush get() = Brush.linearGradient(listOf(left, right))
}

private val Dark = ShowcaseColors(
    overtooth = Color(0xFF4FE3C1), overtoothSoft = Color(0x334FE3C1),
    legacy = Color(0xFFFFB454), legacySoft = Color(0x33FFB454),
    phone = Color(0xFF8FA8FF),
    good = Color(0xFF4FE3C1), fair = Color(0xFFFFD166), poor = Color(0xFFFF6B6B),
    left = Color(0xFF4FE3C1), right = Color(0xFF6C8CFF),
    cardBorder = Color(0xFF232C3D), track = Color(0xFF1E2636), textSoft = Color(0xFF97A3B8),
)

private val Light = ShowcaseColors(
    overtooth = Color(0xFF0B9E86), overtoothSoft = Color(0x220B9E86),
    legacy = Color(0xFFC77700), legacySoft = Color(0x22C77700),
    phone = Color(0xFF3F5BD9),
    good = Color(0xFF0B9E86), fair = Color(0xFFB98900), poor = Color(0xFFD64545),
    left = Color(0xFF0B9E86), right = Color(0xFF3F5BD9),
    cardBorder = Color(0xFFE2E6EE), track = Color(0xFFE8ECF3), textSoft = Color(0xFF5E6A7E),
)

val LocalShowcaseColors = staticCompositionLocalOf { Dark }

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4FE3C1), onPrimary = Color(0xFF00201A),
    secondary = Color(0xFF6C8CFF), onSecondary = Color(0xFF0A1433),
    background = Color(0xFF0A0D14), onBackground = Color(0xFFE9EDF5),
    surface = Color(0xFF121722), onSurface = Color(0xFFE9EDF5),
    surfaceVariant = Color(0xFF1A2130), onSurfaceVariant = Color(0xFF97A3B8),
    outline = Color(0xFF2A3447), error = Color(0xFFFF6B6B), onError = Color(0xFF2B0000),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0B9E86), onPrimary = Color.White,
    secondary = Color(0xFF3F5BD9), onSecondary = Color.White,
    background = Color(0xFFF5F7FB), onBackground = Color(0xFF111827),
    surface = Color.White, onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFEEF1F6), onSurfaceVariant = Color(0xFF5E6A7E),
    outline = Color(0xFFD5DBE6), error = Color(0xFFD64545), onError = Color.White,
)

private fun style(size: Int, line: Int, weight: FontWeight, spacing: Double = 0.0) = TextStyle(
    fontFamily = LineSeed, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp,
)

private val Type = Typography(
    displayLarge = style(56, 60, FontWeight.ExtraBold, -1.0),
    displayMedium = style(40, 44, FontWeight.ExtraBold, -0.5),
    displaySmall = style(32, 38, FontWeight.ExtraBold, -0.25),
    headlineMedium = style(24, 32, FontWeight.Bold),
    headlineSmall = style(20, 28, FontWeight.Bold),
    titleLarge = style(18, 26, FontWeight.Bold),
    titleMedium = style(16, 24, FontWeight.Bold),
    titleSmall = style(14, 20, FontWeight.Bold),
    bodyLarge = style(16, 26, FontWeight.Normal),
    bodyMedium = style(14, 22, FontWeight.Normal),
    bodySmall = style(12, 18, FontWeight.Normal),
    labelLarge = style(14, 20, FontWeight.Bold),
    labelMedium = style(12, 16, FontWeight.Bold, 0.2),
    labelSmall = style(11, 14, FontWeight.Bold, 0.4),
)

@Composable
fun ShowcaseTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    CompositionLocalProvider(LocalShowcaseColors provides if (dark) Dark else Light) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, typography = Type, content = content)
    }
}

val showcase: ShowcaseColors
    @Composable get() = LocalShowcaseColors.current
