package dev.glyphifier.app.gif

/**
 * Which frames to show and how long to hold each, once speed and a frame-rate ceiling are applied.
 *
 * This exists because the panel and the on-screen previews have **different** frame-rate ceilings —
 * ~25fps for the hardware, ~15fps for a preview that must not cost more CPU than the thing it is
 * previewing — and the obvious way to apply a ceiling is wrong. Flooring each frame's delay
 * (`delay.coerceAtLeast(floor)`) does not cap the rate, it *slows the animation down*: every frame
 * under the floor is stretched up to it, so a 70ms GIF at 2x renders 35ms delays that all round back
 * up to 66ms and play at the original speed. That is exactly what the previews did, which made the
 * speed slider look dead on screen while working on the hardware.
 *
 * Coalescing is the correct reading of a rate cap: frames that fall under the floor are *dropped*
 * and their time handed to the frame that does get shown, so the loop still takes the wall-clock
 * time the speed asked for. A preview then shows fewer frames than the panel — which is fine and
 * invisible — but for the same duration, which is the part anyone can see.
 *
 * Both consumers build one of these from the same function, so a change to the pacing cannot reach
 * one and miss the other. It is a plain value over `IntArray`s with no Android types, so it unit
 * tests on the JVM.
 */
class FrameSchedule private constructor(
    /** Indices into the animation's frames, in the order they are shown. */
    val frames: IntArray,
    /** How long to hold `frames[i]`, already scaled by speed. Parallel to [frames]. */
    val holdsMs: IntArray,
) {
    val size: Int get() = frames.size

    val isEmpty: Boolean get() = frames.isEmpty()

    /** Total wall-clock length of one pass. Independent of the floor, which is the whole point. */
    val totalMs: Int get() = holdsMs.sum()

    companion object {
        /**
         * Pacing for [delaysMs] at [speedPercent], showing no more than one frame per [minFrameMs].
         *
         * The last frame is always shown even if it falls under the floor, so a short animation
         * never collapses to nothing and a loop always ends where it began.
         */
        fun of(delaysMs: IntArray, speedPercent: Int, minFrameMs: Int): FrameSchedule {
            if (delaysMs.isEmpty()) return FrameSchedule(IntArray(0), IntArray(0))

            val frames = ArrayList<Int>(delaysMs.size)
            val holds = ArrayList<Int>(delaysMs.size)
            val last = delaysMs.size - 1

            var pending = 0
            for (i in delaysMs.indices) {
                pending += PlaybackSpeed.scale(delaysMs[i], speedPercent)
                // Under the floor and not the last frame: fold this frame's time into the next one
                // rather than showing it. `pending` is what keeps the total honest.
                if (pending < minFrameMs && i != last) continue
                frames += i
                holds += pending
                pending = 0
            }
            return FrameSchedule(frames.toIntArray(), holds.toIntArray())
        }
    }
}
