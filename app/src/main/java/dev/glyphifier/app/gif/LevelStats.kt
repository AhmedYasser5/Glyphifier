package dev.glyphifier.app.gif

import kotlin.math.roundToInt

/**
 * Where an animation's content actually sits inside the 0..255 luminance range — per frame, and
 * across the whole loop.
 *
 * This is what makes the conversion *dynamic*. A 25x25 panel has 625 cells and no colour, so
 * contrast is the only thing carrying the image. A GIF whose content lives between luminance 60
 * and 180 is throwing away more than half the panel's range for nothing, and the fix is to
 * measure the range and stretch it — see [ToneMap].
 *
 * Two details matter more than the idea:
 *
 * - **Percentiles, not min/max.** A single stray bright pixel (a highlight, a compression
 *   artefact) would pin the white point at 255 and cancel the whole stretch. Taking the
 *   [LOW_PERCENTILE]/[HIGH_PERCENTILE] points instead lets a small number of outliers clip,
 *   which is what you want.
 * - **Temporal smoothing.** Normalising each frame in isolation makes the animation flicker as
 *   bright or dark objects enter and leave — the same problem FFmpeg's `normalize` filter solves
 *   with a rolling average over previous frames. [smooth] does the equivalent here.
 *
 * Derived from the baked luminance rather than stored, so the sidecar format stays simple. The
 * whole pass is one histogram over ~98 KB and only runs if auto-levels is actually switched on.
 */
class LevelStats(
    val globalBlack: Int,
    val globalWhite: Int,
    private val frameBlack: ByteArray,
    private val frameWhite: ByteArray,
    /**
     * Luminance histogram over every frame, 256 buckets.
     *
     * Kept rather than discarded because [BrightnessMode.AUTO] needs the animation's *mean output*
     * to solve for its drive level, and a histogram answers that for any candidate mapping in 256
     * multiplies — far cheaper than re-walking ~98 KB of frames.
     */
    val histogram: IntArray = IntArray(256),
) {
    fun blackAt(frame: Int): Int = frameBlack.getOrNull(frame)?.toInt()?.and(0xFF) ?: globalBlack

    fun whiteAt(frame: Int): Int = frameWhite.getOrNull(frame)?.toInt()?.and(0xFF) ?: globalWhite

    companion object {
        /** Fraction of pixels allowed to clip at each end, so outliers cannot cancel the stretch. */
        const val LOW_PERCENTILE = 0.02f
        const val HIGH_PERCENTILE = 0.98f

        /**
         * Narrowest range worth stretching.
         *
         * A nearly-flat frame — a fade to black, a blank gap between scenes — has no contrast to
         * recover, and stretching it would amplify dithering noise into a full-brightness mess.
         * Below this the stretch is skipped rather than applied.
         */
        const val MIN_SPAN = 24

        /** EMA weight for the new frame. Lower means steadier endpoints and slower response. */
        private const val SMOOTHING = 0.25f

        /** Identity: no stretch, used for empty animations. */
        val EMPTY = LevelStats(0, 255, ByteArray(0), ByteArray(0))

        fun of(frameCount: Int, luma: ByteArray): LevelStats {
            if (frameCount == 0) return EMPTY

            val global = IntArray(256)
            val black = IntArray(frameCount)
            val white = IntArray(frameCount)
            val histogram = IntArray(256)

            for (frame in 0 until frameCount) {
                histogram.fill(0)
                val base = frame * Matrix.SIZE
                for (i in 0 until Matrix.SIZE) {
                    val value = luma[base + i].toInt() and 0xFF
                    histogram[value]++
                    global[value]++
                }
                black[frame] = percentile(histogram, Matrix.SIZE, LOW_PERCENTILE)
                white[frame] = percentile(histogram, Matrix.SIZE, HIGH_PERCENTILE)
            }

            smooth(black)
            smooth(white)

            val total = frameCount * Matrix.SIZE
            return LevelStats(
                globalBlack = percentile(global, total, LOW_PERCENTILE),
                globalWhite = percentile(global, total, HIGH_PERCENTILE),
                frameBlack = ByteArray(frameCount) { black[it].toByte() },
                frameWhite = ByteArray(frameCount) { white[it].toByte() },
                histogram = global,
            )
        }

        /** The luminance below which [fraction] of the pixels in [histogram] fall. */
        private fun percentile(histogram: IntArray, total: Int, fraction: Float): Int {
            if (total <= 0) return 0
            val target = (total * fraction).toInt().coerceIn(0, total - 1)
            var seen = 0
            for (value in 0..255) {
                seen += histogram[value]
                if (seen > target) return value
            }
            return 255
        }

        /**
         * Smooths an endpoint sequence in place, forward then backward.
         *
         * Two things are deliberate. Running the filter in both directions cancels the phase lag
         * a one-way rolling average introduces, so a fade still starts exactly where the GIF says
         * it does. And each pass is seeded from the opposite end of the sequence, because the
         * animation loops — seeding from zero would leave a visible settling ramp every time
         * playback wrapped around to frame 0.
         */
        private fun smooth(values: IntArray) {
            if (values.size < 3) return
            val smoothed = FloatArray(values.size) { values[it].toFloat() }

            var accumulator = smoothed[smoothed.size - 1]
            for (i in smoothed.indices) {
                accumulator += SMOOTHING * (smoothed[i] - accumulator)
                smoothed[i] = accumulator
            }

            accumulator = smoothed[0]
            for (i in smoothed.indices.reversed()) {
                accumulator += SMOOTHING * (smoothed[i] - accumulator)
                smoothed[i] = accumulator
            }

            for (i in values.indices) values[i] = smoothed[i].roundToInt().coerceIn(0, 255)
        }
    }
}
