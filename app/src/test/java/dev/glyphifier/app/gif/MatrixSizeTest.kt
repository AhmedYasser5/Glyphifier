package dev.glyphifier.app.gif

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The second panel size, which no one here can hold in their hand.
 *
 * The Phone (4a) Pro's matrix is 13x13 against the Phone (3)'s 25x25, and this app was written
 * when there was only one size. These tests cannot prove anything renders *well* at 13 — that
 * needs the hardware — but they can prove the pipeline is genuinely size-driven rather than
 * accidentally working because every number happened to be 25.
 *
 * Everything here restores the default afterwards. [Matrix] is process-wide on purpose (a phone has
 * one panel), so a test that changed it and walked away would silently re-size every test that ran
 * after it.
 */
class MatrixSizeTest {

    @Before
    fun setUp() = GlyphPatterns.clearCache()

    @After
    fun tearDown() {
        Matrix.configure(Matrix.DEFAULT_LENGTH)
        // The pattern cache keys on the glyph key alone, which is correct in production because
        // the panel cannot change under a running process — but not across tests.
        GlyphPatterns.clearCache()
    }

    @Test
    fun `an unknown device falls back to the Phone 3 size`() {
        // getDeviceMatrixLength returns 0 for every Nothing phone with strips instead of a matrix,
        // and for anything the SDK does not recognise. Zero must not reach the pipeline: it would
        // mean a zero-length buffer and a divide by zero on the first bake. Falling back also
        // keeps the app usable as a previewer on an emulator, which is where it is often run.
        Matrix.configure(0)
        assertEquals(25, Matrix.WIDTH)
        assertEquals(625, Matrix.SIZE)

        Matrix.configure(-1)
        assertEquals(25, Matrix.WIDTH)
    }

    @Test
    fun `size drives width height and cell count together`() {
        Matrix.configure(13)
        assertEquals(13, Matrix.WIDTH)
        assertEquals(13, Matrix.HEIGHT)
        assertEquals(169, Matrix.SIZE)
    }

    @Test
    fun `a generated pattern fills whatever panel it is drawn for`() {
        Matrix.configure(13)
        val animation = GlyphPatterns.animationFor("com.whatsapp")

        assertEquals(GlyphPatterns.FRAMES, animation.frameCount)
        assertEquals(GlyphPatterns.FRAMES * 169, animation.luma.size)
        // Not a blank panel: the field is defined in normalised coordinates, so it should light
        // the smaller grid just as it does the larger one.
        assertTrue(animation.luma.any { it != 0.toByte() })
    }

    @Test
    fun `a pattern is still deterministic at the smaller size`() {
        // The promise the whole feature rests on — one app, one glyph, forever — has to hold per
        // device, not only on the Phone (3).
        Matrix.configure(13)
        val first = GlyphPatterns.animationFor("com.slack")
        GlyphPatterns.clearCache()
        val second = GlyphPatterns.animationFor("com.slack")
        assertTrue(first.luma.contentEquals(second.luma))
    }

    @Test
    fun `the family a key resolves to does not depend on the panel size`() {
        // The family is drawn from the seed, which knows nothing about geometry. If this ever
        // failed it would mean the size had leaked into PatternField, and an app's identity would
        // change when it moved phones.
        val onPhone3 = GlyphPatterns.familyOf("com.whatsapp")
        Matrix.configure(13)
        assertEquals(onPhone3, GlyphPatterns.familyOf("com.whatsapp"))
    }

    @Test
    fun `the two panels do not produce the same bytes`() {
        // Sanity on the test itself as much as the code: if these matched, the size would not be
        // reaching the rasteriser and every assertion above would be passing for the wrong reason.
        val big = GlyphPatterns.animationFor("com.whatsapp").luma.size
        GlyphPatterns.clearCache()
        Matrix.configure(13)
        val small = GlyphPatterns.animationFor("com.whatsapp").luma.size
        assertNotEquals(big, small)
    }
}
