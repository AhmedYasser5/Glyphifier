package dev.glyphifier.app.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSpeedTest {

    private fun animation(vararg delays: Int) =
        GlyphAnimation(delays.size, ByteArray(delays.size * Matrix.SIZE), delays)

    @Test
    fun `normal speed leaves the gif's own timing alone`() {
        assertEquals(100, PlaybackSpeed.scale(100, PlaybackSpeed.NORMAL))
        assertEquals(500, animation(100, 200, 200).totalDurationMs(PlaybackSpeed.NORMAL))
    }

    @Test
    fun `doubling the speed halves the delays and the loop`() {
        assertEquals(50, PlaybackSpeed.scale(100, 200))
        assertEquals(250, animation(100, 200, 200).totalDurationMs(200))
    }

    @Test
    fun `halving the speed doubles them`() {
        assertEquals(200, PlaybackSpeed.scale(100, 50))
        assertEquals(1000, animation(100, 200, 200).totalDurationMs(50))
    }

    @Test
    fun `speeds outside the supported range are clamped rather than rejected`() {
        assertEquals(PlaybackSpeed.MIN, PlaybackSpeed.clamp(0))
        assertEquals(PlaybackSpeed.MIN, PlaybackSpeed.clamp(-100))
        assertEquals(PlaybackSpeed.MAX, PlaybackSpeed.clamp(10_000))
    }

    @Test
    fun `a scaled delay never reaches zero`() {
        // A 0ms delay would spin the playback loop without ever yielding, pinning a core with
        // the screen off — the exact situation the wake lock makes expensive.
        assertTrue(PlaybackSpeed.scale(1, PlaybackSpeed.MAX) >= 1)
        assertTrue(PlaybackSpeed.scale(0, PlaybackSpeed.MAX) >= 1)
    }

    @Test
    fun `speed does not touch the stored frames`() {
        // Speed is a playback parameter, so the sidecar keeps the GIF's real timing and changing
        // the speed never needs a rebake.
        val a = animation(100, 200)
        a.totalDurationMs(400)
        assertArrayEquals(intArrayOf(100, 200), a.delaysMs)
    }

    private fun assertArrayEquals(expected: IntArray, actual: IntArray) =
        assertTrue("expected ${expected.toList()}, got ${actual.toList()}", expected.contentEquals(actual))
}
