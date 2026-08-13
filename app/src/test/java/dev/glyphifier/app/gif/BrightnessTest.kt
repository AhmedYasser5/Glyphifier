package dev.glyphifier.app.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The three brightness modes.
 *
 * Worth stating what none of these can do: **no mode drives the panel above the system Glyph
 * brightness.** The SDK has no brightness call at all, so every value here is scaled by the system
 * setting downstream and these tests are about the app's own contribution only.
 */
class BrightnessTest {

    /** An animation whose every cell in frame `f` has luminance `value(f)`. */
    private fun flat(vararg values: Int): GlyphAnimation {
        val luma = ByteArray(values.size * Matrix.SIZE)
        values.forEachIndexed { frame, value ->
            java.util.Arrays.fill(luma, frame * Matrix.SIZE, (frame + 1) * Matrix.SIZE, value.toByte())
        }
        return GlyphAnimation(values.size, luma, IntArray(values.size) { 40 })
    }

    private fun gainFor(
        animation: GlyphAnimation,
        mode: BrightnessMode,
        brightness: Int = 255,
        ambientScale: Float = 1f,
        autoLevels: AutoLevels = AutoLevels.OFF,
    ) = MatrixRenderOptions(
        brightness = brightness, brightnessMode = mode, autoLevels = autoLevels,
    ).toneMapFor(animation, ambientScale).gain

    /** Mean panel output for a flat GIF of [source] luminance, as actually rendered. */
    private fun meanOutput(
        source: Int,
        mode: BrightnessMode = BrightnessMode.AUTO,
        ambientScale: Float = 1f,
    ): Double {
        val animation = flat(source)
        val options = MatrixRenderOptions(brightnessMode = mode, autoLevels = AutoLevels.OFF)
        return animation.frame(0, options.toneMapFor(animation, ambientScale)).average()
    }

    // --- mode selection -----------------------------------------------------

    @Test
    fun `system mode sends the image untouched`() {
        assertEquals(1f, gainFor(flat(40), BrightnessMode.SYSTEM), 0.001f)
        // ...even with a level left over from a previous mode, which it must ignore.
        assertEquals(1f, gainFor(flat(40), BrightnessMode.SYSTEM, brightness = 60), 0.001f)
    }

    @Test
    fun `fixed mode uses exactly the level it was given`() {
        assertEquals(60f / 255f, gainFor(flat(200), BrightnessMode.FIXED, brightness = 60), 0.001f)
        assertEquals(1f, gainFor(flat(200), BrightnessMode.FIXED, brightness = 999), 0.001f)
        assertEquals(0f, gainFor(flat(200), BrightnessMode.FIXED, brightness = -5), 0.001f)
    }

    @Test
    fun `fixed mode ignores what the gif contains`() {
        // The user asked for a level; a dark GIF must not talk the app out of it.
        val dark = gainFor(flat(30), BrightnessMode.FIXED, brightness = 128)
        val bright = gainFor(flat(240), BrightnessMode.FIXED, brightness = 128)
        assertEquals(dark, bright, 0.0001f)
    }

    // --- the content half of auto -------------------------------------------

    @Test
    fun `auto lifts a dark gif rather than only being able to dim`() {
        // The bug this pins: expressing the correction as a ceiling instead of a gain means a
        // dark GIF cannot be raised at all — a ceiling can only ever scale down.
        val dark = gainFor(flat(40), BrightnessMode.AUTO)
        assertTrue("a dark GIF should be gained up, got $dark", dark > 1f)

        val bright = gainFor(flat(230), BrightnessMode.AUTO)
        assertTrue("a bright GIF should be held back, got $bright", bright < 1f)
    }

    @Test
    fun `auto lands a dark and a bright gif at the same perceived level`() {
        // The whole point: two GIFs of very different exposure should not arrive on the panel at
        // wildly different intensities.
        val dark = meanOutput(40)
        val bright = meanOutput(230)

        assertTrue("dark landed at $dark, bright at $bright", abs(dark - bright) <= 4)
        assertTrue("both should sit near the target", abs(dark - Brightness.TARGET_MEAN) <= 4)
    }

    @Test
    fun `auto does not amplify a near-black gif into a white rectangle`() {
        // A GIF that is almost entirely off has a mean near zero, so an unbounded correction
        // would divide by it and drive every cell to full.
        val gain = gainFor(flat(2), BrightnessMode.AUTO)
        assertTrue("gain $gain should be bounded", gain <= Brightness.MAX_GAIN)
        assertTrue("...and its output should stay dim", meanOutput(2) < 128)
    }

    @Test
    fun `auto leaves a gif already at the target alone`() {
        val gain = gainFor(flat(Brightness.TARGET_MEAN), BrightnessMode.AUTO)
        assertEquals(1f, gain, 0.05f)
    }

    @Test
    fun `auto still levels when auto-contrast has already stretched the peak`() {
        // Auto-levels maps the white point to full drive, so peak-normalising would be a no-op
        // here. Targeting the mean is what keeps this meaningful: a mostly-dark frame with a
        // small bright patch peaks at full but reads dim.
        val luma = ByteArray(Matrix.SIZE) { if (it < 20) 200.toByte() else 10.toByte() }
        val animation = GlyphAnimation(1, luma, intArrayOf(40))

        val gain = gainFor(animation, BrightnessMode.AUTO, autoLevels = AutoLevels.GLOBAL)
        assertTrue("a mostly-dark frame should be gained up, got $gain", gain > 1.5f)
    }

    // --- the ambient half of auto -------------------------------------------

    @Test
    fun `a missing sensor reading means do not adapt, never means dark`() {
        // Returning a dim scale for "unknown" would black out the panel on any phone without a
        // light sensor — a silent failure that looks like the app being broken.
        assertEquals(1f, Brightness.ambientScale(null), 0f)
        assertEquals(1f, Brightness.ambientScale(Float.NaN), 0f)
        assertEquals(1f, Brightness.ambientScale(-1f), 0f)
    }

    @Test
    fun `a bright room applies no dimming`() {
        assertEquals(1f, Brightness.ambientScale(Brightness.FULL_SCALE_LUX), 0f)
        assertEquals(1f, Brightness.ambientScale(50_000f), 0f)
    }

    @Test
    fun `a dark room dims, but never below the floor`() {
        val dark = Brightness.ambientScale(0f)
        assertEquals(Brightness.MIN_AMBIENT_SCALE, dark, 0.001f)
        // The floor exists because the light sensor faces forward while the matrix faces back:
        // a face-down phone reads near-zero lux exactly when the panel is most visible.
        assertTrue("even pitch dark must stay visible", dark > 0.3f)
    }

    @Test
    fun `ambient scaling rises with light and is monotonic`() {
        val scales = listOf(0f, 1f, 10f, 50f, 200f, 400f, 2000f).map { Brightness.ambientScale(it) }
        scales.zipWithNext { a, b -> assertTrue("$a should not exceed $b", a <= b + 0.0001f) }
    }

    @Test
    fun `ambient scaling is logarithmic, so low light resolves finely`() {
        // 1 -> 10 lux is a much bigger perceptual step than 200 -> 400, and the curve should
        // spend its range accordingly.
        val lowStep = Brightness.ambientScale(10f) - Brightness.ambientScale(1f)
        val highStep = Brightness.ambientScale(400f) - Brightness.ambientScale(200f)
        assertTrue("low-light step $lowStep should exceed high-light step $highStep", lowStep > highStep)
    }

    @Test
    fun `ambient dimming multiplies the content level`() {
        val full = gainFor(flat(40), BrightnessMode.AUTO, ambientScale = 1f)
        val half = gainFor(flat(40), BrightnessMode.AUTO, ambientScale = 0.5f)

        assertEquals("a dark room should halve the level", full / 2f, half, 0.01f)
    }

    @Test
    fun `ambient scaling is ignored outside auto mode`() {
        // Only Auto adapts; a fixed level must stay exactly where the user put it whatever the
        // room is doing, and System must keep sending the image untouched.
        assertEquals(
            60f / 255f,
            gainFor(flat(40), BrightnessMode.FIXED, brightness = 60, ambientScale = 0.4f),
            0.001f,
        )
        assertEquals(1f, gainFor(flat(40), BrightnessMode.SYSTEM, ambientScale = 0.4f), 0.001f)
    }
}
