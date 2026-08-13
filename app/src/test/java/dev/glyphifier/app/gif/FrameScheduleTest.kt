package dev.glyphifier.app.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins that a frame-rate ceiling drops frames instead of slowing the animation down.
 *
 * The bug this exists to prevent is silent and only visible side by side: the previews used to
 * floor each frame's delay, so any GIF running faster than the floor played at the floor's speed
 * while the panel played at the speed the user set. Nothing failed; the slider just stopped
 * doing anything on screen.
 */
class FrameScheduleTest {

    @Test
    fun `speed shortens the loop even when frames fall under the floor`() {
        // 12 frames at 70ms — the shape the panel previews were wrong on.
        val delays = IntArray(12) { 70 }

        val normal = FrameSchedule.of(delays, PlaybackSpeed.NORMAL, MIN)
        val double = FrameSchedule.of(delays, 200, MIN)

        assertEquals(840, normal.totalMs)
        // 35ms a frame is under the 66ms floor, which is exactly the case that used to floor back
        // up to the original timing. Halving the loop is the whole point of the setting.
        assertEquals(420, double.totalMs)
    }

    @Test
    fun `the floor drops frames rather than stretching them`() {
        val delays = IntArray(12) { 70 }
        val double = FrameSchedule.of(delays, 200, MIN)

        // Every hold is at or above the floor...
        assertTrue(double.holdsMs.all { it >= MIN })
        // ...which it can only manage by showing fewer frames than the animation has.
        assertTrue(double.size < delays.size)
    }

    @Test
    fun `a slower speed needs no coalescing at all`() {
        val delays = IntArray(12) { 70 }
        val half = FrameSchedule.of(delays, 50, MIN)

        assertEquals(delays.size, half.size)
        assertEquals(1680, half.totalMs)
    }

    @Test
    fun `the last frame is always shown`() {
        // Every frame is far under the floor, so a naive filter would emit nothing.
        val schedule = FrameSchedule.of(intArrayOf(10, 10, 10), PlaybackSpeed.NORMAL, MIN)

        assertTrue(schedule.size >= 1)
        assertEquals(2, schedule.frames.last())
        // Time is conserved: the dropped frames handed their delay to the one that survived.
        assertEquals(30, schedule.totalMs)
    }

    @Test
    fun `a lower ceiling changes the frame count but never the duration`() {
        val delays = intArrayOf(40, 40, 40, 40, 40, 40)

        val panel = FrameSchedule.of(delays, PlaybackSpeed.NORMAL, 40)
        val preview = FrameSchedule.of(delays, PlaybackSpeed.NORMAL, 66)

        // This is the contract the previews rely on: the preview is allowed to show less, but it
        // must take the same time doing it, or it stops being a preview of the panel.
        assertEquals(panel.totalMs, preview.totalMs)
        assertTrue(preview.size < panel.size)
    }

    @Test
    fun `an empty animation yields an empty schedule`() {
        val schedule = FrameSchedule.of(IntArray(0), PlaybackSpeed.NORMAL, MIN)

        assertTrue(schedule.isEmpty)
        assertEquals(0, schedule.totalMs)
    }

    private companion object {
        /** The previews' ~15fps ceiling. */
        private const val MIN = 66
    }
}
