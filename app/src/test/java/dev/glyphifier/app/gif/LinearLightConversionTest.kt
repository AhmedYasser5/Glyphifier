package dev.glyphifier.app.gif

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Pins down the conversion formula itself, on synthetic images whose correct answer is known
 * analytically — which the bundled GIF cannot give us.
 *
 * These are the assertions that would have caught the original formula: averaging in sRGB space,
 * bilinear sampling instead of a box filter, and Rec. 601 coefficients on sRGB primaries.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LinearLightConversionTest {

    private fun bitmap(width: Int, height: Int, pixel: (Int, Int) -> Int): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) for (x in 0 until width) bmp.setPixel(x, y, pixel(x, y))
        return bmp
    }

    private fun luminance(width: Int, height: Int, pixel: (Int, Int) -> Int): ByteArray =
        GifToMatrix.toLuminance(bitmap(width, height, pixel))

    private fun ByteArray.at(index: Int): Int = this[index].toInt() and 0xFF

    @Test
    fun `a black and white checkerboard averages to mid-grey, not to a dark smear`() {
        // The gamma trap, in its purest form. Half the light of white is 0.5 in linear terms,
        // which encodes to sRGB 188 — NOT 128. Averaging the raw bytes gives 128, which is only
        // about 22% of the light it should be, and is why downscaled GIFs came out muddy.
        val checker = luminance(100, 100) { x, y ->
            if ((x + y) % 2 == 0) Color.WHITE else Color.BLACK
        }

        checker.forEachIndexed { index, _ ->
            val value = checker.at(index)
            assertTrue("cell $index was $value, expected ~188 (linear mid-grey)", abs(value - 188) <= 3)
        }
    }

    @Test
    fun `pure green is weighted by Rec 709, not Rec 601`() {
        // 709 puts green at 0.7152 of luminance; 601 puts it at 0.587. Encoded to sRGB those are
        // clearly distinct, so this test tells the two coefficient sets apart.
        val green = luminance(50, 50) { _, _ -> Color.GREEN }.at(0)

        val expected709 = encode(0.7152)
        val expected601 = encode(0.587)
        assertTrue(
            "green read $green; expected ~$expected709 for Rec.709, not ~$expected601 for Rec.601",
            abs(green - expected709) <= 2,
        )
    }

    @Test
    fun `a single bright pixel in a large source survives the downscale`() {
        // Bilinear sampling of a 250x250 source into 25 cells reads about four pixels per cell
        // and can miss this entirely. A box filter always includes it, at 1/100th weight.
        val lit = luminance(250, 250) { x, y ->
            if (x == 5 && y == 5) Color.WHITE else Color.BLACK
        }

        assertTrue("the lit pixel was dropped by the downscale", lit.at(0) > 0)
        // ...and nowhere else lights up, so it was not smeared across the panel either.
        assertEquals(1, lit.count { (it.toInt() and 0xFF) > 0 })
    }

    @Test
    fun `each cell is the mean of its own region, not of its neighbours`() {
        // Left half white, right half black. Each cell spans 10 source columns, so the boundary
        // at x=125 falls through the middle of cell 12 — which must therefore come out at the
        // linear half-way point, while its neighbours stay fully lit and fully dark.
        val split = luminance(250, 250) { x, _ -> if (x < 125) Color.WHITE else Color.BLACK }

        for (cell in 0 until Matrix.WIDTH) {
            val value = split.at(cell)
            when {
                cell < 12 -> assertEquals("cell $cell should be fully lit", 255, value)
                cell == 12 -> assertTrue(
                    "the straddling cell was $value, expected ~188 (half the light, not half the byte)",
                    abs(value - 188) <= 2,
                )
                else -> assertEquals("cell $cell should be fully dark", 0, value)
            }
        }
    }

    @Test
    fun `transparency reads as unlit, because that is what the panel shows`() {
        val transparent = luminance(50, 50) { _, _ -> Color.TRANSPARENT }
        assertTrue("transparent pixels should be dark", transparent.all { it.toInt() == 0 })

        // Half-transparent white composites to half the light of white, over an unlit panel.
        val half = luminance(50, 50) { _, _ -> Color.argb(128, 255, 255, 255) }.at(0)
        assertTrue("half-alpha white read $half, expected ~${encode(128 / 255.0)}",
            abs(half - encode(128 / 255.0)) <= 2)
    }

    @Test
    fun `a source smaller than the panel fills every cell rather than leaving holes`() {
        // 3x3 upscaled to 25x25: every destination cell must find a source pixel to sample.
        val tiny = luminance(3, 3) { _, _ -> Color.WHITE }
        assertEquals("every cell should be lit", Matrix.SIZE, tiny.count { it.toInt() != 0 })
    }

    @Test
    fun `white and black map to the ends of the range`() {
        assertEquals(255, luminance(40, 40) { _, _ -> Color.WHITE }.at(0))
        assertEquals(0, luminance(40, 40) { _, _ -> Color.BLACK }.at(0))
    }

    /** Linear light -> sRGB byte, mirroring what the conversion stores. */
    private fun encode(linear: Double): Int {
        val encoded =
            if (linear <= 0.0031308) 12.92 * linear
            else 1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055
        return Math.round(encoded * 255.0).toInt()
    }
}
