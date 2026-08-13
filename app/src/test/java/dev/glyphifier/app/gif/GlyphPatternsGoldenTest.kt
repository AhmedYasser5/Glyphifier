package dev.glyphifier.app.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test

/**
 * Pins the *exact bytes* the generator produces for known keys.
 *
 * `GlyphPatternsTest` proves the generator is self-consistent — that one key generates the same
 * thing twice — which is a different claim and a much weaker one. It passes just as happily after
 * a change that re-rolls every glyph in the world, because it compares two fresh generations
 * against each other rather than against anything recorded.
 *
 * That matters here more than it usually would. The whole promise of the feature is that a glyph
 * is learnable: the same app looks the same forever, across updates and reinstalls. Anything that
 * shifts the seed, the draw order off it, the `Params` ranges, the frame count or timing, or the
 * family maths breaks that promise for every existing user, silently and irreversibly — there is
 * no migration for "your glyphs are different now".
 *
 * So these values are deliberately opaque. **If one of these fails, the answer is almost never to
 * update the number.** Work out which constant moved and whether re-rolling every user's glyphs is
 * genuinely intended; if it is, update them in the same commit and say so in the message.
 */
class GlyphPatternsGoldenTest {

    @Before
    fun setUp() = GlyphPatterns.clearCache()

    /**
     * FNV-1a over the whole animation. Compared instead of the raw 15,000 bytes because a failure
     * message full of byte arrays helps nobody, and any single changed cell moves the digest.
     */
    private fun digest(animation: GlyphAnimation): Long {
        var hash = -0x340d631b7bdddcdbL
        for (byte in animation.luma) {
            hash = hash xor (byte.toLong() and 0xFF)
            hash *= 0x100000001B3L
        }
        for (delay in animation.delaysMs) {
            hash = hash xor delay.toLong()
            hash *= 0x100000001B3L
        }
        return hash
    }

    @Test
    fun `known keys still resolve to the same pattern family`() {
        // The family is the first draw off the seed, so it moves if the seed or the draw order
        // moves — this catches the cheapest possible mistake before the pixels are even compared.
        assertEquals("PULSE", GlyphPatterns.familyOf("com.whatsapp"))
        assertEquals("RIPPLE", GlyphPatterns.familyOf("com.slack"))
        assertEquals("BARS", GlyphPatterns.familyOf("com.google.android.gm"))
        assertEquals("SPIRAL", GlyphPatterns.familyOf("com.whatsapp|mum"))
        assertEquals("SPIRAL", GlyphPatterns.familyOf("com.whatsapp|boss"))
        assertEquals("ORBIT", GlyphPatterns.familyOf(""))
    }

    @Test
    fun `known keys still generate byte-identical animations`() {
        assertEquals(8607154074341334896L, digest(GlyphPatterns.animationFor("com.whatsapp")))
        assertEquals(197794647779097357L, digest(GlyphPatterns.animationFor("com.slack")))
        assertEquals(5294901557883710303L, digest(GlyphPatterns.animationFor("com.google.android.gm")))
        assertEquals(-9132556215335122387L, digest(GlyphPatterns.animationFor("com.whatsapp|mum")))
        assertEquals(2394427746367540518L, digest(GlyphPatterns.animationFor("com.whatsapp|boss")))
        assertEquals(-7893289131267235100L, digest(GlyphPatterns.animationFor("")))
    }

    @Test
    fun `two keys sharing a family still generate different animations`() {
        // "mum" and "boss" both land on SPIRAL. The family is only the first draw off the seed —
        // everything after it is the seeded Params, so sharing a family must not mean sharing a
        // glyph. Worth pinning, because a bug that collapsed Params to defaults would leave the
        // family assertions above green and quietly give every SPIRAL app one identical pattern.
        assertEquals("SPIRAL", GlyphPatterns.familyOf("com.whatsapp|mum"))
        assertEquals("SPIRAL", GlyphPatterns.familyOf("com.whatsapp|boss"))
        assertNotEquals(
            digest(GlyphPatterns.animationFor("com.whatsapp|mum")),
            digest(GlyphPatterns.animationFor("com.whatsapp|boss")),
        )
    }

    @Test
    fun `the shape of a generated animation is unchanged`() {
        // Frame count and timing are part of the identity too: 24 frames at 66ms is what the
        // player and the ~25fps ceiling were tuned against.
        val animation = GlyphPatterns.animationFor("com.whatsapp")
        assertEquals(24, animation.frameCount)
        assertEquals(24 * Matrix.SIZE, animation.luma.size)
        assertEquals(66, animation.delaysMs.first())
    }
}
