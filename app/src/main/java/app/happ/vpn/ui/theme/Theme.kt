package app.happ.vpn.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Flat violet-blue palette. Deep indigo background, one saturated accent, hairlines instead of
 * elevation: no glow, no blur, no drop shadows.
 *
 * The names stayed `Mono.*` on purpose — every screen refers to them, so the whole app re-skins
 * from here. `White` is the text colour, `Black` the window background, `Surface` a card.
 */
object Mono {
    val Black = Color(0xFF0A0918)
    val Surface = Color(0xFF15132B)
    val White = Color(0xFFEDEBFF)
    val Gray = Color(0xFF9A93C4)

    val Line = Color(0xFF2E2957)
    val LineSoft = Color(0xFF201C3D)
    val Pressed = Color(0xFF1C1938)

    /** Violet-blue accent: primary buttons, selected rows, switches, live indicators. */
    val Accent = Color(0xFF7C6CFF)

    /** Cooler half of the accent, for the second half of a pair (SOCKS vs HTTP, ping vs name). */
    val Accent2 = Color(0xFF4C8DFF)

    /** Text sitting on [Accent]. */
    val OnAccent = Color(0xFF0A0918)

    /** Slightly lifted accent fill (selected row, pressed chip). */
    val AccentSoft = Color(0xFF241F4A)

    /** Unavailable / failed state. */
    val Danger = Color(0xFFFF6B8A)

    /**
     * Global type scale. The strict-mono layout ran over on narrow phones — labels were being
     * ellipsised away — so every size in the app goes through [MonoSize] and shrinks together.
     */
    const val TYPE_SCALE = 0.84f
}

/** Scaled font size; never below 8 sp, so it stays readable on the smallest screens. */
fun MonoSize(base: Int): TextUnit = (base * Mono.TYPE_SCALE).roundToInt().coerceIn(8, 48).sp

fun MonoSize(base: Float): TextUnit = (base * Mono.TYPE_SCALE).roundToInt().coerceIn(8, 48).sp

private val MonoScheme = darkColorScheme(
    primary = Mono.Accent,
    onPrimary = Mono.OnAccent,
    primaryContainer = Mono.AccentSoft,
    onPrimaryContainer = Mono.White,
    secondary = Mono.Accent2,
    onSecondary = Mono.OnAccent,
    secondaryContainer = Mono.Surface,
    onSecondaryContainer = Mono.Gray,
    tertiary = Mono.Accent2,
    onTertiary = Mono.OnAccent,
    background = Mono.Black,
    onBackground = Mono.White,
    surface = Mono.Black,
    onSurface = Mono.White,
    surfaceVariant = Mono.Surface,
    onSurfaceVariant = Mono.Gray,
    outline = Mono.Line,
    outlineVariant = Mono.LineSoft,
    error = Mono.Danger,
    onError = Mono.Black,
    scrim = Mono.Black
)

private val MonoTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = MonoSize(40),
        letterSpacing = 2.sp,
        color = Mono.White
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = MonoSize(15),
        letterSpacing = 0.4.sp,
        color = Mono.White
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = MonoSize(14),
        letterSpacing = 0.2.sp,
        color = Mono.White
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = MonoSize(12),
        letterSpacing = 0.2.sp,
        color = Mono.Gray
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = MonoSize(11),
        letterSpacing = 1.sp,
        color = Mono.Gray
    )
)

private val MonoShapes = Shapes(
    extraSmall = RoundedCornerShape(0.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(10.dp)
)

@Composable
fun HappTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MonoScheme,
        typography = MonoTypography,
        shapes = MonoShapes,
        content = content
    )
}
