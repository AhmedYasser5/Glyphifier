package dev.glyphifier.app.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The generated per-app glyphs.
 *
 * Determinism is the property under test more than anything else: the whole point is a pattern you
 * can *learn*, so "Slack" must look identical today, after a reinstall, and on another phone.
 */
class GlyphPatternsTest {

    @Before
    fun setUp() = GlyphPatterns.clearCache()

    private fun fresh(key: String): GlyphAnimation {
        GlyphPatterns.clearCache()
        return GlyphPatterns.animationFor(key)
    }

    @Test
    fun `the same key always generates exactly the same animation`() {
        // Not merely equal-looking: byte-identical, across cache clears.
        val a = fresh("com.slack")
        val b = fresh("com.slack")

        assertEquals(a.frameCount, b.frameCount)
        assertTrue("same key must give identical frames", a.luma.contentEquals(b.luma))
        assertTrue(a.delaysMs.contentEquals(b.delaysMs))
    }

    @Test
    fun `different apps get different patterns`() {
        val keys = listOf(
            "com.whatsapp", "com.slack", "com.google.android.gm",
            "org.telegram.messenger", "com.instagram.android",
        )
        val rendered = keys.map { fresh(it).luma.toList() }
        assertEquals("every app should look different", keys.size, rendered.distinct().size)
    }

    @Test
    fun `similar package names do not collide`() {
        // Google's packages share long prefixes, which is exactly where a weak hash clusters.
        val a = fresh("com.google.android.gm")
        val b = fresh("com.google.android.apps.messaging")
        val c = fresh("com.google.android.youtube")

        assertNotEquals(a.luma.toList(), b.luma.toList())
        assertNotEquals(b.luma.toList(), c.luma.toList())
        assertNotEquals(a.luma.toList(), c.luma.toList())
    }

    @Test
    fun `two contacts in the same app look different`() {
        val mum = fresh(GlyphPatterns.keyFor("com.whatsapp", "Mum"))
        val boss = fresh(GlyphPatterns.keyFor("com.whatsapp", "Boss"))
        val app = fresh(GlyphPatterns.keyFor("com.whatsapp", null))

        assertNotEquals(mum.luma.toList(), boss.luma.toList())
        assertNotEquals(mum.luma.toList(), app.luma.toList())
    }

    @Test
    fun `a contact keeps one glyph as the message count changes`() {
        // Messengers decorate the title on the second message. Without normalising, the same
        // person would hand you a different pattern mid-conversation.
        val plain = GlyphPatterns.keyFor("com.whatsapp", "Mum")
        assertEquals(plain, GlyphPatterns.keyFor("com.whatsapp", "Mum (3 messages)"))
        assertEquals(plain, GlyphPatterns.keyFor("com.whatsapp", "Mum (2)"))
        assertEquals(plain, GlyphPatterns.keyFor("com.whatsapp", "  mum  "))
        assertEquals(plain, GlyphPatterns.keyFor("com.whatsapp", "Mum: 4 new messages"))
    }

    @Test
    fun `different people still differ after normalising`() {
        assertNotEquals(
            GlyphPatterns.keyFor("com.whatsapp", "Mum"),
            GlyphPatterns.keyFor("com.whatsapp", "Mohamed"),
        )
    }

    @Test
    fun `a blank or missing title falls back to the app itself`() {
        val app = GlyphPatterns.keyFor("com.whatsapp", null)
        assertEquals(app, GlyphPatterns.keyFor("com.whatsapp", ""))
        assertEquals(app, GlyphPatterns.keyFor("com.whatsapp", "   "))
        assertEquals(app, GlyphPatterns.keyFor("com.whatsapp", "!!!"))
    }

    @Test
    fun `every generated animation is a valid full-size loop`() {
        listOf("a", "com.whatsapp", "com.x|Mum", "", "🙂").forEach { key ->
            val animation = GlyphPatterns.animationFor(key)
            assertTrue("$key: needs multiple frames", animation.frameCount > 1)
            assertEquals(animation.frameCount * Matrix.SIZE, animation.luma.size)
            assertEquals(animation.frameCount, animation.delaysMs.size)
            assertTrue("$key: delays must be positive", animation.delaysMs.all { it > 0 })
        }
    }

    @Test
    fun `generated patterns stay under the player's frame-rate ceiling`() {
        val animation = GlyphPatterns.animationFor("com.whatsapp")
        assertTrue(
            "generating faster than the panel can show wastes work",
            animation.delaysMs.all { it >= 40 },
        )
    }

    @Test
    fun `patterns actually light the panel and are not a flat wash`() {
        listOf("com.whatsapp", "com.slack", "com.google.android.gm", "org.telegram.messenger")
            .forEach { key ->
                val animation = GlyphPatterns.animationFor(key)
                val values = animation.luma.map { it.toInt() and 0xFF }
                assertTrue("$key: nothing is lit", values.any { it > 40 })
                assertTrue("$key: nothing is dark, so there is no shape", values.any { it < 40 })
            }
    }

    @Test
    fun `patterns move rather than holding one still frame`() {
        listOf("com.whatsapp", "com.slack", "com.google.android.gm").forEach { key ->
            val animation = GlyphPatterns.animationFor(key)
            val frames = (0 until animation.frameCount).map { f ->
                animation.luma.copyOfRange(f * Matrix.SIZE, (f + 1) * Matrix.SIZE).toList()
            }
            assertTrue("$key: every frame is identical, so it is really a still", frames.distinct().size > 1)
        }
    }

    @Test
    fun `the cache returns the same instance without regenerating`() {
        val first = GlyphPatterns.animationFor("com.whatsapp")
        val second = GlyphPatterns.animationFor("com.whatsapp")
        assertTrue("a cache hit should hand back the same object", first === second)
    }

    @Test
    fun `pattern families are spread evenly across realistic package names`() {
        // Eyeballing eight samples once showed five of them as stripes, which is far too unlikely
        // to be chance — FNV-1a avalanches weakly and real package names differ only in the tail,
        // so the family draw was correlated. This pins the fix.
        val keys = (1..300).map { "com.example.app$it" } +
            (1..100).map { "com.google.android.apps.service$it" }
        val counts = keys.groupingBy { GlyphPatterns.familyOf(it) }.eachCount()

        assertEquals("every family should be reachable", 6, counts.size)
        val expected = keys.size / 6.0
        counts.forEach { (family, n) ->
            assertTrue(
                "$family got $n of ${keys.size}, expected around ${expected.toInt()}",
                n > expected * 0.6 && n < expected * 1.4,
            )
        }
    }
}
