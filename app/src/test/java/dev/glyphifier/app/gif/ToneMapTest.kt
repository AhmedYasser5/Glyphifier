package dev.glyphifier.app.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Auto-levels and dithering, as pure JVM tests — no Bitmap, no Robolectric.
 *
 * The bias throughout is towards asserting the things that would otherwise fail silently on the
 * panel: a stretch that an outlier quietly cancels, per-frame normalisation that flickers, a
 * fade that stops fading.
 */
class ToneMapTest {

    /** An animation whose every cell in frame `f` has luminance `value(f)`. */
    private fun flat(vararg values: Int): GlyphAnimation {
        val luma = ByteArray(values.size * Matrix.SIZE)
        values.forEachIndexed { frame, value ->
            java.util.Arrays.fill(luma, frame * Matrix.SIZE, (frame + 1) * Matrix.SIZE, value.toByte())
        }
        return GlyphAnimation(values.size, luma, IntArray(values.size) { 40 })
    }

    /** One frame with a gradient from [low] to [high] across its 625 cells. */
    private fun gradient(low: Int, high: Int, frames: Int = 1): GlyphAnimation {
        val luma = ByteArray(frames * Matrix.SIZE)
        for (f in 0 until frames) {
            for (i in 0 until Matrix.SIZE) {
                luma[f * Matrix.SIZE + i] = (low + (high - low) * i / (Matrix.SIZE - 1)).toByte()
            }
        }
        return GlyphAnimation(frames, luma, IntArray(frames) { 40 })
    }

    private fun render(animation: GlyphAnimation, options: MatrixRenderOptions, frame: Int = 0) =
        animation.frame(frame, options.toneMapFor(animation))

    @Test
    fun `a low-contrast gif is stretched to fill the panel's range`() {
        // Content living between 60 and 180 wastes more than half the panel. That is the whole
        // point of auto-levels.
        val animation = gradient(60, 180)

        val off = render(animation, MatrixRenderOptions(autoLevels = AutoLevels.OFF))
        val on = render(animation, MatrixRenderOptions(autoLevels = AutoLevels.GLOBAL))

        assertTrue("without auto-levels the range should stay narrow", off.max() - off.min() < 130)
        assertTrue("with auto-levels the range should open up", on.max() - on.min() > 240)
    }

    @Test
    fun `a single stray bright pixel does not cancel the stretch`() {
        // Using min/max instead of percentiles, this one pixel would pin the white point at 255
        // and the stretch would do nothing at all.
        val animation = gradient(60, 180)
        animation.luma[0] = 255.toByte()

        val rendered = render(animation, MatrixRenderOptions(autoLevels = AutoLevels.GLOBAL))
        assertTrue("the outlier cancelled the stretch", rendered.max() - rendered.min() > 240)
    }

    @Test
    fun `global mode maps every frame identically, so a fade still fades`() {
        // Three frames at descending brightness. Per-frame normalisation would render all three
        // the same; the whole-GIF stretch must keep them distinct and in order.
        val animation = flat(200, 120, 40)
        val options = MatrixRenderOptions(autoLevels = AutoLevels.GLOBAL)

        val bright = render(animation, options, 0)[0]
        val mid = render(animation, options, 1)[0]
        val dark = render(animation, options, 2)[0]

        assertTrue("a fade must stay a fade: $bright, $mid, $dark", bright > mid && mid > dark)
    }

    @Test
    fun `a flat frame is not amplified into noise`() {
        // A frame with no contrast of its own — a blank gap, a fade-out — has nothing to recover,
        // and stretching its 1-value span would blow it up to full brightness.
        val animation = flat(30, 31, 30)
        val rendered = render(animation, MatrixRenderOptions(autoLevels = AutoLevels.ADAPTIVE), 0)

        assertTrue("a flat frame was amplified to ${rendered[0]}", rendered[0] < 128)
    }

    @Test
    fun `auto-levels off leaves the mapping exactly as the plain look table`() {
        val animation = gradient(60, 180)
        val options = MatrixRenderOptions(autoLevels = AutoLevels.OFF)

        val viaToneMap = animation.frame(0, options.toneMapFor(animation))
        val viaLut = animation.frame(0, options.toLut())

        assertTrue(viaToneMap.contentEquals(viaLut))
    }

    @Test
    fun `percentile endpoints ignore the outermost two percent`() {
        val animation = gradient(0, 255)
        val stats = animation.stats

        // 2% of 625 cells is about 12, and the gradient rises ~0.41 per cell.
        assertTrue("black point ${stats.globalBlack} should sit just above 0", stats.globalBlack in 1..12)
        assertTrue("white point ${stats.globalWhite} should sit just below 255", stats.globalWhite in 243..254)
    }

    @Test
    fun `per-frame endpoints are smoothed, so one odd frame cannot make the panel flicker`() {
        // A steady sequence with one bright frame dropped in. Normalising each frame in isolation
        // would make the endpoint jump on that frame alone, which reads as a flicker.
        val luma = ByteArray(5 * Matrix.SIZE)
        for (f in 0 until 5) {
            val high = if (f == 2) 250 else 150
            for (i in 0 until Matrix.SIZE) {
                luma[f * Matrix.SIZE + i] = (20 + (high - 20) * i / (Matrix.SIZE - 1)).toByte()
            }
        }
        val animation = GlyphAnimation(5, luma, IntArray(5) { 40 })
        val stats = animation.stats

        val spike = stats.whiteAt(2)
        val neighbour = stats.whiteAt(1)
        assertTrue(
            "the spike frame ($spike) should be pulled towards its neighbours ($neighbour)",
            spike - neighbour < 60,
        )
        // ...and the neighbours must have been dragged up by it, which is what smoothing means.
        assertTrue("neighbouring frames should absorb some of the spike", neighbour > 150)
    }

    @Test
    fun `smoothing has no warm-up ramp at frame zero, because animations loop`() {
        // Seeding the filter from zero would leave frame 0 visibly wrong every time playback
        // wrapped around. A steady sequence must produce steady endpoints throughout.
        val animation = gradient(40, 200, frames = 6)
        val stats = animation.stats

        val first = stats.whiteAt(0)
        val middle = stats.whiteAt(3)
        assertTrue("frame 0 ($first) drifted from the steady state ($middle)", abs(first - middle) <= 1)
    }

    @Test
    fun `threshold without dither gives one hard cut across the whole panel`() {
        val animation = gradient(0, 255)
        val options = MatrixRenderOptions(
            threshold = 128, brightness = 200, autoLevels = AutoLevels.OFF, dither = false,
            brightnessMode = BrightnessMode.FIXED,
        )

        val rendered = render(animation, options)
        assertTrue("expected only 0 and 200", rendered.all { it == 0 || it == 200 })
        assertEquals(1, options.toneMapFor(animation).ditherLevels)
    }

    @Test
    fun `dither keeps output binary but varies the cut by cell position`() {
        val animation = gradient(0, 255)
        val options = MatrixRenderOptions(
            threshold = 128, brightness = 200, autoLevels = AutoLevels.OFF, dither = true,
            brightnessMode = BrightnessMode.FIXED,
        )
        val toneMap = options.toneMapFor(animation)

        assertEquals(Dither.LEVELS, toneMap.ditherLevels)

        val rendered = animation.frame(0, toneMap)
        assertTrue("output must stay 1-bit", rendered.all { it == 0 || it == 200 })

        // The same luminance must resolve differently depending on the cell's Bayer level —
        // that is exactly what turns a flat region into an apparent shade.
        val table = toneMap.tableFor(0)
        val darkest = table[0 * 256 + 128]
        val brightest = table[15 * 256 + 128]
        assertNotEquals("dithering did not vary the threshold by cell", darkest, brightest)
    }

    @Test
    fun `dither preserves a mid-grey region that a plain threshold would erase`() {
        // A flat 40% grey sits below a 128 threshold, so undithered it goes completely dark and
        // the region disappears. Dithered, part of it must light up.
        val animation = flat(102)
        val plain = render(
            animation,
            MatrixRenderOptions(threshold = 128, autoLevels = AutoLevels.OFF, dither = false),
        )
        val dithered = render(
            animation,
            MatrixRenderOptions(threshold = 128, autoLevels = AutoLevels.OFF, dither = true),
        )

        assertEquals("a plain threshold erases this region", 0, plain.count { it > 0 })
        assertTrue("dithering should keep part of it lit", dithered.count { it > 0 } > 0)
        assertTrue("...but not all of it", dithered.count { it > 0 } < Matrix.SIZE)
    }

    @Test
    fun `dither is inert without a threshold, since the panel is already 8-bit`() {
        val animation = gradient(0, 255)
        val options = MatrixRenderOptions(threshold = null, dither = true, autoLevels = AutoLevels.OFF)

        assertEquals(1, options.toneMapFor(animation).ditherLevels)
    }
}
