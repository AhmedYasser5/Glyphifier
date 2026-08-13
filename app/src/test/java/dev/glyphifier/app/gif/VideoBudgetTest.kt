package dev.glyphifier.app.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How much of a video is kept, and at what rate.
 *
 * The decode itself needs real hardware, but the budget maths decides sidecar size and import
 * time, and getting it wrong is the difference between a 94 KB sidecar and a 1.7 MB one.
 */
class VideoBudgetTest {

    @Test
    fun `sampling stays under the player's frame-rate ceiling`() {
        // Sampling faster than the panel can display decodes frames GlyphPlayer then coalesces
        // away — paid for twice, in import time and in sidecar size.
        assertTrue(
            "sampling at ${VideoToMatrix.SAMPLE_FPS}fps exceeds the ~25fps playback cap",
            VideoToMatrix.frameDelayMs >= 40,
        )
    }

    @Test
    fun `a short video keeps all of itself`() {
        assertFalse(VideoToMatrix.isTruncated(3_000))
        assertEquals(45, VideoToMatrix.frameCountFor(3_000))
    }

    @Test
    fun `a long video is capped rather than baked whole`() {
        assertTrue(VideoToMatrix.isTruncated(180_000))
        // Three minutes must not become 2700 frames.
        assertEquals(
            VideoToMatrix.frameCountFor(VideoToMatrix.MAX_DURATION_MS),
            VideoToMatrix.frameCountFor(180_000),
        )
    }

    @Test
    fun `the cap bounds the sidecar to something reasonable`() {
        val frames = VideoToMatrix.frameCountFor(Long.MAX_VALUE / 2)
        val sidecarBytes = 20 + frames * (4 + Matrix.SIZE)
        assertTrue("a capped video should stay well under 200 KB, got $sidecarBytes",
            sidecarBytes < 200_000)
    }

    @Test
    fun `a video right at the cap is not reported as truncated`() {
        assertFalse(VideoToMatrix.isTruncated(VideoToMatrix.MAX_DURATION_MS))
        assertTrue(VideoToMatrix.isTruncated(VideoToMatrix.MAX_DURATION_MS + 1))
    }

    @Test
    fun `a zero-length video yields nothing rather than one black frame`() {
        assertEquals(0, VideoToMatrix.frameCountFor(0))
        assertEquals(0, VideoToMatrix.frameCountFor(-1))
    }

    @Test
    fun `a video shorter than one frame interval still yields a frame`() {
        // A 30ms clip is real; rounding it to zero frames would reject a valid file.
        assertEquals(1, VideoToMatrix.frameCountFor(30))
    }
}
