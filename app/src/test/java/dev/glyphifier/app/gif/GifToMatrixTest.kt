package dev.glyphifier.app.gif

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Exercises the GIF -> matrix pipeline on the JVM, so pipeline bugs surface without a
 * Phone (3) attached. Robolectric supplies the real Bitmap/asset implementations.
 *
 * Pinned to API 36: compileSdk tracks the newest AndroidX requirement, which runs ahead
 * of the Android images Robolectric ships.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GifToMatrixTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun bake(): GlyphAnimation =
        context.assets.open(GifAssets.DEFAULT_ASSET).use { GifToMatrix.bake(it) }

    /** All frames rendered through [options], as the panel would receive them. */
    private fun rendered(options: MatrixRenderOptions = MatrixRenderOptions()): List<IntArray> {
        val animation = bake()
        val lut = options.toLut()
        return (0 until animation.frameCount).map { animation.frame(it, lut) }
    }

    @Test
    fun `bundled gif bakes to multiple frames`() {
        val animation = bake()
        assertTrue("expected an animated GIF", animation.frameCount > 1)
        assertTrue("expected a non-zero loop duration", animation.totalDurationMs > 0)
    }

    @Test
    fun `every frame is a full 25x25 panel of valid brightness values`() {
        val animation = bake()
        assertEquals(animation.frameCount * Matrix.SIZE, animation.luma.size)
        rendered().forEachIndexed { index, frame ->
            assertEquals("frame $index size", Matrix.SIZE, frame.size)
            frame.forEach { value ->
                assertTrue("frame $index value $value out of range", value in 0..255)
            }
        }
        animation.delaysMs.forEach { assertTrue("delay must be positive", it > 0) }
    }

    @Test
    fun `brightness caps the maximum output value`() {
        val max = rendered(MatrixRenderOptions(brightness = 64)).flatMap { it.asIterable() }.max()
        assertTrue("max $max should not exceed the requested brightness", max <= 64)
    }

    @Test
    fun `threshold produces a strictly two-value image`() {
        val distinct = rendered(MatrixRenderOptions(brightness = 200, threshold = 128))
            .flatMap { it.asIterable() }.distinct().sorted()
        assertTrue("expected only 0 and 200, got $distinct", distinct.all { it == 0 || it == 200 })
    }

    @Test
    fun `the animation actually lights pixels`() {
        val lit = rendered().sumOf { frame -> frame.count { it > 0 } }
        assertTrue("no pixels were lit; the pipeline produced a blank animation", lit > 0)
    }

    @Test
    fun `baked luminance is independent of render options`() {
        // The whole point of baking raw luminance: changing the look must not need a re-bake.
        val a = bake()
        val b = bake()
        assertTrue(a.luma.contentEquals(b.luma))
    }

    @Test
    fun `invert flips the lookup table end to end`() {
        val normal = MatrixRenderOptions().toLut()
        val inverted = MatrixRenderOptions(invert = true).toLut()
        assertEquals(normal[0], inverted[255])
        assertEquals(normal[255], inverted[0])
    }

    @Test
    fun `gamma above one darkens midtones and below one lifts them`() {
        val mid = 128
        val linear = MatrixRenderOptions(gamma = 1.0f).toLut()[mid]
        val crushed = MatrixRenderOptions(gamma = 2.0f).toLut()[mid]
        val lifted = MatrixRenderOptions(gamma = 0.5f).toLut()[mid]

        assertTrue("gamma 2.0 should darken: $crushed vs $linear", crushed < linear)
        assertTrue("gamma 0.5 should lift: $lifted vs $linear", lifted > linear)
    }
}
