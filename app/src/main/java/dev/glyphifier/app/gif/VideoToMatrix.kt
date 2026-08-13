package dev.glyphifier.app.gif

import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.util.Log
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes a video into [GlyphAnimation] frames.
 *
 * A video is just a GIF with more frames as far as the rest of the app is concerned, so this
 * produces the same shape and everything downstream — rules, per-image settings, the toy, the
 * sidecar — works unchanged.
 *
 * Like GIF decoding this runs **once at import** and the result is persisted by [FrameCache].
 * Nothing on the notification path may decode a video: it is by far the most expensive thing this
 * app can be asked to do.
 */
object VideoToMatrix {

    private const val TAG = "Glyphifier"

    /**
     * Frames sampled per second.
     *
     * Below `GlyphPlayer`'s ~25fps ceiling on purpose. Sampling faster would decode frames the
     * player then coalesces away — paying twice, once in import time and again in sidecar size.
     */
    const val SAMPLE_FPS = 15

    /**
     * How much of a video is kept.
     *
     * A cap has to exist somewhere: a three-minute clip is 2700 frames at this rate, which is a
     * 1.7 MB sidecar and a very long import for something the panel shows for a few seconds. The
     * UI states the limit rather than truncating quietly.
     */
    const val MAX_DURATION_MS = 10_000L

    /** Longest edge each frame is decoded to before the box filter takes it to 25x25. */
    private const val TARGET_EDGE = 480

    val frameDelayMs: Int get() = 1000 / SAMPLE_FPS

    /** Whether [durationMs] would be cut short by [MAX_DURATION_MS]. */
    fun isTruncated(durationMs: Long): Boolean = durationMs > MAX_DURATION_MS

    /** How many frames a video of [durationMs] yields. */
    fun frameCountFor(durationMs: Long): Int {
        val kept = min(durationMs, MAX_DURATION_MS)
        if (kept <= 0) return 0
        return max(1, (kept / frameDelayMs).toInt())
    }

    fun bake(bytes: ByteArray): GlyphAnimation {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(ByteArrayDataSource(bytes))
            bakeFrom(retriever)
        } catch (e: Exception) {
            Log.w(TAG, "Could not read this as a video", e)
            GlyphAnimation.EMPTY
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                Log.w(TAG, "MediaMetadataRetriever.release failed", e)
            }
        }
    }

    private fun bakeFrom(retriever: MediaMetadataRetriever): GlyphAnimation {
        val durationMs = retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()
            ?: return GlyphAnimation.EMPTY

        val frameCount = frameCountFor(durationMs)
        if (frameCount == 0) return GlyphAnimation.EMPTY
        if (isTruncated(durationMs)) {
            Log.d(TAG, "Video is ${durationMs}ms; keeping the first ${MAX_DURATION_MS}ms")
        }

        val (width, height) = targetSize(retriever)
        val packed = ByteArray(frameCount * Matrix.SIZE)
        var pixels = IntArray(0)
        var decoded = 0

        for (i in 0 until frameCount) {
            val timeUs = i.toLong() * frameDelayMs * 1000L
            // OPTION_CLOSEST rather than CLOSEST_SYNC: sync frames can be seconds apart, which
            // would return the same keyframe over and over and bake a still.
            val frame = try {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    width,
                    height,
                )
            } catch (e: Exception) {
                Log.w(TAG, "Could not decode frame at ${timeUs}us", e)
                null
            } ?: continue

            val needed = frame.width * frame.height
            if (pixels.size < needed) pixels = IntArray(needed)
            GifToMatrix.toLuminance(frame, pixels).copyInto(packed, decoded * Matrix.SIZE)
            frame.recycle()
            decoded++
        }

        if (decoded == 0) {
            Log.w(TAG, "No frames could be decoded from this video")
            return GlyphAnimation.EMPTY
        }

        // Frames can fail individually — a corrupt tail, a decoder hiccup — so the buffer is
        // trimmed to what actually decoded rather than left with silent black frames on the end.
        val luma = if (decoded == frameCount) packed else packed.copyOf(decoded * Matrix.SIZE)
        Log.d(TAG, "Baked video: $decoded frames at ${SAMPLE_FPS}fps from ${durationMs}ms")
        return GlyphAnimation(decoded, luma, IntArray(decoded) { frameDelayMs })
    }

    /**
     * Decode size for each frame, preserving aspect and bounded by [TARGET_EDGE].
     *
     * Bounding it matters more here than for a still: a 4K video frame is 33 MB of ARGB and there
     * are a hundred and fifty of them. The scaler works in gamma space, which is the error
     * [GifToMatrix.toLuminance] exists to avoid, so it is left with the smaller share of the
     * reduction while the linear-light box filter still does the final ~19x.
     */
    private fun targetSize(retriever: MediaMetadataRetriever): Pair<Int, Int> {
        val width = retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        if (width <= 0 || height <= 0) return TARGET_EDGE to TARGET_EDGE

        val longest = max(width, height)
        if (longest <= TARGET_EDGE) return width to height
        val scale = TARGET_EDGE.toFloat() / longest
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    /**
     * Feeds the retriever from memory.
     *
     * `MediaMetadataRetriever` has no byte-array entry point, and the alternative — writing the
     * bytes to a temp file — would mean a second copy of a video already held in memory, plus a
     * file to clean up on every failure path.
     */
    private class ByteArrayDataSource(private val bytes: ByteArray) : MediaDataSource() {
        override fun getSize(): Long = bytes.size.toLong()

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0 || position >= bytes.size) return -1
            val length = min(size.toLong(), bytes.size - position).toInt()
            System.arraycopy(bytes, position.toInt(), buffer, offset, length)
            return length
        }

        override fun close() = Unit
    }
}
