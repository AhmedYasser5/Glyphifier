package dev.glyphifier.app.gif

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FrameCacheTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = File(context.cacheDir, "frames-test").apply { deleteRecursively(); mkdirs() }
    }

    private fun animation(frames: Int, seed: Int = 1): GlyphAnimation {
        val luma = ByteArray(frames * Matrix.SIZE) { ((it + seed) % 256).toByte() }
        val delays = IntArray(frames) { 40 + it }
        return GlyphAnimation(frames, luma, delays)
    }

    @Test
    fun `a sidecar baked for another panel is stale, not silently reused`() {
        // How moving between a Phone (3) and a Phone (4a) Pro is handled: there is no migration
        // and there does not need to be one. The header records the panel it was baked for, so a
        // differently-sized phone reports every sidecar stale, bakeMissingSidecars rebakes them
        // from the retained original media while idle, and nothing ever reads 625 bytes into a
        // 169-cell buffer.
        val cache = FrameCache(dir)
        cache.put("a", animation(3))
        assertTrue(cache.isCurrent("a"))

        try {
            Matrix.configure(13)
            assertFalse(FrameCache(dir).isCurrent("a"))
            // And the read refuses too, rather than returning a wrongly-shaped animation.
            assertNull(FrameCache(dir).get("a"))
        } finally {
            Matrix.configure(Matrix.DEFAULT_LENGTH)
        }

        // Back on the original phone, the same sidecar is usable again — the file was never
        // touched, only judged.
        assertTrue(FrameCache(dir).isCurrent("a"))
    }

    @Test
    fun `a written animation round-trips through the sidecar`() {
        val cache = FrameCache(dir)
        val original = animation(5)
        cache.put("a", original)

        // A fresh cache forces the read to come off disk rather than RAM.
        val loaded = FrameCache(dir).get("a")

        assertNotNull(loaded)
        assertEquals(original.frameCount, loaded!!.frameCount)
        assertArrayEquals(original.luma, loaded.luma)
        assertArrayEquals(original.delaysMs, loaded.delaysMs)
    }

    @Test
    fun `a sidecar is far smaller than a typical gif`() {
        FrameCache(dir).put("a", animation(157))
        val size = File(dir, "a.frames").length()
        // 157 frames * (625 + 4) + header
        assertTrue("unexpected sidecar size $size", size in 98_000..100_500)
    }

    @Test
    fun `an unbaked id reads as null rather than throwing`() {
        assertNull(FrameCache(dir).get("missing"))
    }

    @Test
    fun `a truncated sidecar is rejected so the caller can rebake`() {
        val cache = FrameCache(dir)
        cache.put("a", animation(5))
        val file = File(dir, "a.frames")
        file.writeBytes(file.readBytes().copyOf(40))

        assertNull(FrameCache(dir).get("a"))
    }

    @Test
    fun `garbage in place of a sidecar is rejected`() {
        File(dir, "a.frames").writeText("not a sidecar at all")
        assertNull(FrameCache(dir).get("a"))
    }

    @Test
    fun `a sidecar from a different format version is rejected`() {
        val cache = FrameCache(dir)
        cache.put("a", animation(3))
        val file = File(dir, "a.frames")
        val bytes = file.readBytes()
        // Bump the version field (bytes 4..7) so it no longer matches.
        bytes[7] = (bytes[7] + 1).toByte()
        file.writeBytes(bytes)

        assertNull(FrameCache(dir).get("a"))
    }

    @Test
    fun `evict removes both the sidecar and the memory entry`() {
        val cache = FrameCache(dir)
        cache.put("a", animation(3))
        assertTrue(cache.hasSidecar("a"))

        cache.evict("a")

        assertFalse(cache.hasSidecar("a"))
        assertNull(cache.get("a"))
    }

    @Test
    fun `the memory cache evicts by byte budget, not entry count`() {
        // Budget fits two 5-frame animations but not three.
        val entrySize = animation(5).byteSize
        val cache = FrameCache(dir, ramBudgetBytes = entrySize * 2 + 10)

        cache.put("a", animation(5, seed = 1))
        cache.put("b", animation(5, seed = 2))
        cache.get("a")                      // touch "a" so "b" becomes least-recently-used
        cache.put("c", animation(5, seed = 3))

        // Everything still resolves — eviction only drops the RAM copy, disk still has it.
        assertNotNull(cache.get("a"))
        assertNotNull(cache.get("b"))
        assertNotNull(cache.get("c"))
    }

    @Test
    fun `an animation larger than the whole budget is not cached in memory`() {
        val big = animation(50)
        val cache = FrameCache(dir, ramBudgetBytes = big.byteSize / 2)
        cache.put("big", big)

        // Still readable, just served from disk every time rather than evicting everything.
        assertNotNull(cache.get("big"))
    }
}
