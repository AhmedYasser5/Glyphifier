package dev.glyphifier.app.gif

import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * How the panel's drive level is decided.
 *
 * **An app cannot override the system Glyph brightness.** The whole SDK surface is
 * `setMatrixFrame`/`setAppMatrixFrame(int[])`, `closeAppMatrix`, `setGlyphMatrixTimeout` and
 * `turnOff` — there is no brightness call anywhere in it. The system scales whatever values we
 * send, so everything here can only ever dim *relative to* the user's system setting. There is no
 * mode that brightens past it, and adding one would be a control that silently does nothing.
 */
@kotlinx.serialization.Serializable
enum class BrightnessMode {
    /** Send the full range and let the system's own Glyph brightness decide. No app-side dimming. */
    SYSTEM,

    /**
     * Normalise the GIF to a consistent perceived level, then scale that by the room's light.
     *
     * Two independent corrections. The content term stops a dark GIF and a blown-out one landing
     * at wildly different intensities; the ambient term dims the panel in a dark room. See
     * [Brightness].
     */
    AUTO,

    /** A fixed level, chosen by the user. Still scaled by the system setting underneath. */
    FIXED,
}

/** The maths behind [BrightnessMode.AUTO]. */
object Brightness {

    /**
     * Mean output level the content term aims for, out of 255.
     *
     * Deliberately targets the *mean* rather than the peak, because the peak is already handled:
     * auto-levels stretches the white point to full drive, so peak-normalising would be a no-op
     * whenever it is on. Mean targeting is the part that survives — a mostly-dark GIF with one
     * bright highlight peaks at full drive but reads as dim, and this is what lifts it.
     */
    const val TARGET_MEAN = 76

    /**
     * Ceiling on the content term.
     *
     * The correction is a *gain*, not a ceiling, because a ceiling can only ever dim — it would
     * pull a blown-out GIF down but leave a dark one exactly as dark, which is the opposite of
     * evening out intensity. Allowing gain above 1 lifts dark GIFs, at the cost of clipping their
     * highlights; this bound stops a nearly-black GIF being amplified into a white rectangle.
     */
    const val MAX_GAIN = 4f

    /** Floor on the content term, so a blown-out GIF is not crushed to nothing. */
    const val MIN_GAIN = 0.1f

    /**
     * How far the ambient term is allowed to dim.
     *
     * A floor rather than zero for two reasons. A pitch-dark room should still show the animation
     * — that is the point of the panel — and on any phone without a rear light sensor this falls
     * back to the front-facing one, which reads near-zero when the phone is face down and the
     * panel is most visible. The floor bounds how wrong that fallback can go.
     */
    const val MIN_AMBIENT_SCALE = 0.35f

    /** Lux at or above which no dimming is applied — roughly a bright indoor room. */
    const val FULL_SCALE_LUX = 400f

    /**
     * Maps a light-sensor reading to a dimming factor in [MIN_AMBIENT_SCALE]..1.
     *
     * Logarithmic because perceived brightness is: the step from 1 to 10 lux matters far more
     * than the step from 1000 to 1010. A null reading — no sensor, or none arrived in time —
     * means "do not adapt" rather than "dark", so a missing sensor cannot dim the panel.
     */
    fun ambientScale(lux: Float?): Float {
        if (lux == null || lux.isNaN() || lux < 0f) return 1f
        if (lux >= FULL_SCALE_LUX) return 1f
        val fraction = ln(1f + lux) / ln(1f + FULL_SCALE_LUX)
        return (MIN_AMBIENT_SCALE + (1f - MIN_AMBIENT_SCALE) * fraction)
            .coerceIn(MIN_AMBIENT_SCALE, 1f)
    }

    /**
     * The gain that brings [meanAtUnityGain] to [TARGET_MEAN].
     *
     * Output scales linearly with gain — in grayscale it multiplies every value, and under a
     * threshold it scales the "on" value — so one measurement at unity is enough to solve for it
     * directly, with no search.
     *
     * A frame that is essentially off gets no correction rather than an enormous one: there is no
     * signal there to lift, only noise.
     */
    fun contentGain(meanAtUnityGain: Double): Float {
        if (meanAtUnityGain <= 1.0) return 1f
        return (TARGET_MEAN / meanAtUnityGain).toFloat().coerceIn(MIN_GAIN, MAX_GAIN)
    }
}
