package dev.glyphifier.app.ui.design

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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Nothing's own red, and the only hue in the app. */
private val GlyphRed = Color(0xFFD71921)

/**
 * Warm off-white rather than `Color.White`.
 *
 * Pure white on pure black is the highest-contrast pair there is, and it reads as harsh and cheap
 * — the glare is the first thing you notice. A few points of warmth costs nothing in legibility
 * and stops the UI looking like a terminal.
 */
private val Bone = Color(0xFFEDEAE4)
private val BoneDim = Color(0xFF9A958C)

/**
 * The panel's own luminance ramp, reused as the interface's palette.
 *
 * [MatrixPreview] renders a frame by bucketing every lit cell into eight alpha steps of one colour.
 * Those eight steps are the only "colours" the hardware has, so they are the only ones the chrome
 * uses either: dot rules, meters, disabled states and dividers all pick a rung off this ladder
 * rather than introducing a grey of their own. It keeps the UI and the thing it controls made of
 * the same material, and it means a new surface cannot quietly invent a tone that the panel could
 * never show.
 *
 * [unlit] is the resting cell — the same 6% used behind every frame, so an idle control and an idle
 * panel look identical.
 */
internal object Ink {
    /**
     * The one exception to monochrome-plus-red, and it is a semantic one.
     *
     * Red means *stopped*: no notification access, nothing can ever fire. But most of what this app
     * has to report is not that — a battery restriction only delays rules, and another app holding
     * the panel is true on a perfectly healthy phone. Those were drawn in the neutral grey
     * everything else uses, which made them read as ordinary text nobody needed to act on, and red
     * would have been a lie. Amber is the difference between "this is broken" and "know about
     * this", and there is no way to say that in brightness alone.
     */
    val warn = Color(0xFFD9A03C)

    val unlit = Bone.copy(alpha = 0.06f)
    val ramp: List<Color> = List(8) { Bone.copy(alpha = (it + 1f) / 8f) }

    /** The rung dot rules and inactive meters sit on. Low enough to be texture, not content. */
    val texture = ramp[0]
    val hairline = Color(0xFF232323)
}

/**
 * Monochrome with one accent.
 *
 * A gold accent was tried and dropped: red and gold are both warm and close enough on the wheel to
 * compete rather than complement, and gold carries a luxury cue that fights the industrial look
 * black-and-red comes from in the first place. Restraint does the work instead — surfaces separate
 * by a few points of lightness and a hairline outline, never by a fill.
 *
 * Red is rationed harder than it used to be. It is now allowed in exactly three places: the primary
 * action, a genuine blocker, and the selected destination in the bar. It is deliberately *not* used
 * for selected chips, active switches' labels, or section headings — it stays loud because nothing
 * else is shouting.
 *
 * The background is true black rather than the near-black it was. The panel's off state is black,
 * the phone is OLED, and every surface above is defined as a step up from it; starting anywhere
 * else means the darkest thing on screen is lighter than the thing the app is about.
 *
 * `onPrimary` must be set explicitly — overriding `primary` alone leaves the baseline Material
 * purple as the label colour, which is unreadable on red.
 */
private val DarkColors = darkColorScheme(
    primary = GlyphRed,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF2A0A0C),
    onPrimaryContainer = Color(0xFFFFDAD9),

    // Secondary and tertiary are deliberately *not* a second hue. Anything reaching for them gets
    // the neutral surface treatment, so a new card cannot quietly introduce a third colour.
    secondary = BoneDim,
    onSecondary = Color(0xFF141414),
    secondaryContainer = Color(0xFF131313),
    onSecondaryContainer = Bone,

    tertiary = BoneDim,
    onTertiary = Color(0xFF141414),
    tertiaryContainer = Color(0xFF131313),
    onTertiaryContainer = Bone,

    background = Color(0xFF000000),
    onBackground = Bone,
    surface = Color(0xFF0B0B0B),
    onSurface = Bone,
    surfaceVariant = Color(0xFF131313),
    onSurfaceVariant = BoneDim,
    outline = Color(0xFF232323),
    outlineVariant = Color(0xFF171717),

    error = GlyphRed,
    onError = Color.White,
    errorContainer = Color(0xFF2A0A0C),
    onErrorContainer = Color(0xFFFFDAD9),
)

/**
 * Two families, split by job rather than by taste.
 *
 * Monospace carries everything the app *measures* — section markers, button labels, values like
 * `1.00x` and `37 FRAMES`. That is not decoration: those values change under your finger while you
 * drag a slider, and a proportional face re-lays the row out on every step, so the number jitters
 * sideways as you read it. Monospace digits are the same width, so it counts in place. Wide
 * tracking and uppercase at the call site give the markers a plate-etched feel that suits a device
 * whose whole identity is a grid of lights.
 *
 * The system sans carries everything the app *says*. Several settings hide multi-paragraph
 * explanations behind their "i", and monospace prose at that length is genuinely harder to read —
 * the technical look is worth having exactly until it costs comprehension. Line heights are
 * generous for the same reason.
 */
private val Mono = FontFamily.Monospace
private val Sans = FontFamily.Default

private val GlyphTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.01).em,
    ),
    titleLarge = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 21.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = Sans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 19.sp,
    ),

    bodyLarge = TextStyle(fontFamily = Sans, fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontFamily = Sans, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = Sans, fontSize = 13.sp, lineHeight = 19.sp),

    // labelLarge is what Material gives every button, so buttons come out monospace for free.
    labelLarge = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.06.em,
    ),
    // Section markers. Uppercased at the call site rather than here, so the string stays readable
    // in code and a caller that wants sentence case is not fighting the style.
    labelMedium = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.16.em,
    ),
    // Values and meta.
    labelSmall = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.08.em,
    ),
)

/**
 * Small radii, and none of them zero.
 *
 * The panel is a square grid of round dots, so the chrome around it wants corners that read as cut
 * rather than moulded. Zero radius was tried and overshoots — it turns every surface into a plain
 * rectangle and the UI loses the sense of being *made*, which is the opposite of the intent.
 */
private val GlyphShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(14.dp),
)

/**
 * Dark, always.
 *
 * The light scheme this replaces was a two-role stub that nobody had designed, kept only so the app
 * was "not broken" if the system was set to light — which in practice meant most of its surfaces
 * were inherited Material defaults nobody had looked at. Every decision here assumes a black
 * background and a luminance ramp on top of it, so following the system setting would mean shipping
 * a second, undesigned app. Committing means every surface on screen is one somebody chose.
 *
 * [MainActivity] pins the system bars to light icons for the same reason: edge-to-edge over a black
 * background needs them regardless of what the system thinks the theme is.
 */
@Composable
fun GlyphifierTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = GlyphTypography,
        shapes = GlyphShapes,
        content = content,
    )
}
