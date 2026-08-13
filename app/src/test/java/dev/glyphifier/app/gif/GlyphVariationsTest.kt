package dev.glyphifier.app.gif

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Pure logic — `GlyphAnimation` is Android-free, so the source is built by hand rather than
 * decoded from a real file.
 */
class GlyphVariationsTest {

    @Before
    fun setUp() = GlyphVariations.clearCache()

    /**
     * A deliberately **asymmetric** still: bright in one corner, dark elsewhere.
     *
     * Symmetry would make the whole test suite lie. A centred blob looks identical under every
     * rotation and mirror, so "variants differ" would pass only because of the field modulation
     * and would keep passing if the geometry stopped working entirely.
     */
    private fun asymmetricStill(): GlyphAnimation {
        val luma = ByteArray(Matrix.SIZE)
        for (y in 0 until 8) for (x in 0 until 8) luma[y * Matrix.WIDTH + x] = 255.toByte()
        return GlyphAnimation(1, luma, intArrayOf(1_000))
    }

    private fun movingSource(frames: Int): GlyphAnimation {
        val luma = ByteArray(frames * Matrix.SIZE)
        for (f in 0 until frames) luma[f * Matrix.SIZE + f % Matrix.SIZE] = 255.toByte()
        return GlyphAnimation(frames, luma, IntArray(frames) { 80 })
    }

    @Test
    fun `the same key always builds exactly the same variation`() {
        val source = asymmetricStill()
        val first = GlyphVariations.variantFor(source, "src", "com.whatsapp")
        GlyphVariations.clearCache()
        val second = GlyphVariations.variantFor(source, "src", "com.whatsapp")

        assertArrayEquals(first.luma, second.luma)
        assertArrayEquals(first.delaysMs, second.delaysMs)
    }

    @Test
    fun `different apps get visibly different variations of one picture`() {
        val source = asymmetricStill()
        val keys = listOf(
            "com.whatsapp", "com.slack", "com.google.android.gm", "org.telegram.messenger",
            "com.instagram.android", "com.spotify.music", "com.reddit.frontpage", "com.discord",
            "com.whatsapp|mum", "com.whatsapp|boss", "com.slack|deploys", "com.x|a",
        )
        val rendered = keys.map { GlyphVariations.variantFor(source, "src", it).luma.toList() }
        assertEquals(keys.size, rendered.distinct().size)
    }

    @Test
    fun `changing the source re-rolls every variation`() {
        // Otherwise a new picture would look like the old set wearing a different image.
        val source = asymmetricStill()
        val a = GlyphVariations.variantFor(source, "src-a", "com.whatsapp")
        val b = GlyphVariations.variantFor(source, "src-b", "com.whatsapp")
        assertNotEquals(a.luma.toList(), b.luma.toList())
    }

    @Test
    fun `a still photo comes out animated`() {
        // The likeliest input has no motion of its own, so the variation has to supply it. A
        // still that stayed still would be a fixed frame on the panel for three seconds.
        val variant = GlyphVariations.variantFor(asymmetricStill(), "src", "com.whatsapp")

        assertEquals(GlyphPatterns.FRAMES, variant.frameCount)
        val frames = (0 until variant.frameCount).map { f ->
            variant.luma.copyOfRange(f * Matrix.SIZE, (f + 1) * Matrix.SIZE).toList()
        }
        assertTrue("a still must not stay still", frames.distinct().size > 1)
    }

    @Test
    fun `a still drops the one-second delay it was baked with`() {
        // GifToMatrix gives a still a 1000ms frame so loop-counted rules mean something. Carried
        // into a 24-frame variation that would be 24 seconds of near-freeze.
        val variant = GlyphVariations.variantFor(asymmetricStill(), "src", "com.whatsapp")
        assertTrue(variant.delaysMs.all { it == GlyphPatterns.FRAME_MS })
    }

    @Test
    fun `an animated source keeps its own timing`() {
        val variant = GlyphVariations.variantFor(movingSource(10), "src", "com.whatsapp")
        assertTrue(variant.delaysMs.all { it == 80 })
        assertEquals(variant.frameCount, variant.delaysMs.size)
    }

    @Test
    fun `a source longer than the generator's loop keeps all its frames`() {
        val variant = GlyphVariations.variantFor(movingSource(40), "src", "com.whatsapp")
        assertEquals(40, variant.frameCount)
    }

    @Test
    fun `every delay stays under the player's frame-rate ceiling`() {
        // GlyphPlayer coalesces anything faster than ~25fps, so a shorter delay is wasted work.
        for (key in listOf("a", "com.whatsapp", "com.x|Mum")) {
            val still = GlyphVariations.variantFor(asymmetricStill(), "src", key)
            assertTrue(still.delaysMs.all { it >= 40 })
            val moving = GlyphVariations.variantFor(movingSource(6), "src", key)
            assertTrue(moving.delaysMs.all { it >= 40 })
        }
    }

    @Test
    fun `the picture is never extinguished`() {
        // The field dims the picture to make variants distinguishable; dimming it to nothing
        // would just be the synthetic pattern with extra steps.
        val source = asymmetricStill()
        for (key in listOf("com.whatsapp", "com.slack", "com.x|Mum", "")) {
            val variant = GlyphVariations.variantFor(source, "src", key)
            val brightest = variant.luma.maxOf { it.toInt() and 0xFF }
            assertTrue("$key washed out to $brightest", brightest > 200)
        }
    }

    @Test
    fun `a dark source stays dark`() {
        // The field only ever multiplies, so it cannot invent light the picture did not have.
        val black = GlyphAnimation(1, ByteArray(Matrix.SIZE), intArrayOf(1_000))
        val variant = GlyphVariations.variantFor(black, "src", "com.whatsapp")
        assertTrue(variant.luma.all { (it.toInt() and 0xFF) == 0 })
    }

    @Test
    fun `size invariants hold`() {
        val variant = GlyphVariations.variantFor(movingSource(7), "src", "com.whatsapp")
        assertEquals(variant.frameCount * Matrix.SIZE, variant.luma.size)
        assertEquals(variant.frameCount, variant.delaysMs.size)
    }

    @Test
    fun `an empty source yields an empty variation`() {
        assertTrue(GlyphVariations.variantFor(GlyphAnimation.EMPTY, "src", "k").isEmpty)
        assertTrue(GlyphVariations.randomVariantFor(GlyphAnimation.EMPTY).isEmpty)
    }

    @Test
    fun `the random variant differs from the seeded one and from itself`() {
        val source = asymmetricStill()
        val seeded = GlyphVariations.variantFor(source, "src", "com.whatsapp")
        val rolls = List(8) { GlyphVariations.randomVariantFor(source).luma.toList() }

        // Not a guarantee in principle — 8 draws could collide — but the seed is 64-bit, so a
        // repeat here means the randomness is broken rather than unlucky.
        assertTrue("random mode repeated itself", rolls.distinct().size > 1)
        assertTrue("random mode returned the seeded variant", rolls.none { it == seeded.luma.toList() })
    }
}
