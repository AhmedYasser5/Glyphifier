package dev.glyphifier.app.gif

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.util.Log
import com.bumptech.glide.gifdecoder.GifDecoder
import com.bumptech.glide.gifdecoder.GifHeaderParser
import com.bumptech.glide.gifdecoder.StandardGifDecoder
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Tunables for squeezing a GIF into a 25x25 monochrome grid.
 *
 * Legibility is the hard part at this resolution, so these are exposed in the UI. Everything here
 * is a pure remap of a 0..255 luminance value, which is why it is applied through a [ToneMap] at
 * render time rather than baked into the decoded frames — changing the look must not mean
 * decoding again.
 *
 * @param brightnessMode how the panel's drive level is decided; see [BrightnessMode]. Note that
 *   none of these can exceed the *system* Glyph brightness — no SDK call exists for that.
 * @param brightness the fixed drive level, 0..255. Used only by [BrightnessMode.FIXED]; the other
 *   modes compute their own. Kept as a plain field so an older stored value still round-trips.
 * @param gamma <1 lifts midtones (brighter), >1 crushes them (more contrast).
 * @param threshold if set, snap each pixel to on/off at this luminance (0..255). Often
 *   far more readable than grayscale on a panel this small.
 * @param invert swap dark and light — useful for GIFs drawn dark-on-white.
 * @param autoLevels how much of the panel's range to reclaim; see [AutoLevels].
 * @param dither spread [threshold]'s hard cut across a Bayer map so gradients survive it. Has no
 *   effect without a threshold — the panel is 8-bit per cell, so grayscale needs no dithering.
 * @param speedPercent playback rate against the GIF's declared timing; see [PlaybackSpeed]. Timing
 *   rather than look, so it is the odd one out here — but it lives with the rest so it inherits the
 *   same rule -> GIF -> defaults resolution instead of needing a second mechanism that scopes
 *   almost, but not quite, the same way.
 */
@kotlinx.serialization.Serializable
data class MatrixRenderOptions(
    val brightness: Int = 255,
    val gamma: Float = 1.0f,
    val threshold: Int? = null,
    val invert: Boolean = false,
    val autoLevels: AutoLevels = AutoLevels.GLOBAL,
    val dither: Boolean = false,
    val brightnessMode: BrightnessMode = BrightnessMode.SYSTEM,
    val speedPercent: Int = PlaybackSpeed.NORMAL,
) {
    /** Whether this look needs the animation measured at all. */
    private val needsStats: Boolean
        get() = autoLevels != AutoLevels.OFF || brightnessMode == BrightnessMode.AUTO

    /**
     * Builds the mapping for [animation], measuring it when auto-levels or auto brightness needs
     * it. Measuring is skipped entirely otherwise — it is a full histogram pass over every frame.
     *
     * Each consumer should build its own — a [ToneMap] caches the last frame it rendered.
     *
     * @param ambientScale room-light dimming for [BrightnessMode.AUTO]; 1 means do not adapt.
     */
    fun toneMapFor(animation: GlyphAnimation, ambientScale: Float = 1f): ToneMap = ToneMap(
        this,
        if (needsStats) animation.stats else LevelStats.EMPTY,
        ambientScale,
    )

    /**
     * The look on its own, as a plain 256-entry table: no auto-levels, no dithering, and a fixed
     * drive level rather than a measured one.
     *
     * Kept because it is the whole mapping whenever those are off, and because it makes the
     * brightness/gamma/threshold/invert maths directly testable without an animation to hand.
     */
    fun toLut(): IntArray = ToneMap(
        copy(
            autoLevels = AutoLevels.OFF,
            dither = false,
            brightnessMode = BrightnessMode.FIXED,
        ),
        LevelStats.EMPTY,
    ).tableFor(0)
}

/**
 * Decodes an animated GIF into [GlyphAnimation] frames of raw luminance.
 *
 * Uses Glide's standalone pure-Java GIF decoder, which gives us both the per-frame bitmap and
 * the per-frame delay — neither of which `ImageDecoder`/`AnimatedImageDrawable` exposes.
 *
 * This is the expensive step, so it runs **once at import** and the result is persisted by
 * [FrameCache]. Nothing on the notification path should call it.
 */
object GifToMatrix {

    private const val TAG = "Glyphifier"

    /** Frame delay used when a GIF declares 0 (browsers clamp these the same way). */
    private const val MIN_FRAME_DELAY_MS = 20

    fun bake(input: InputStream): GlyphAnimation = bake(input.readBytes())

    /**
     * Bakes any supported image — animated GIF or still photo — into matrix frames.
     *
     * Dispatches on what the bytes actually are rather than on a file extension or the MIME type
     * the picker claimed, because neither is trustworthy: the photo picker hands back
     * `content://` URIs whose extension means nothing, and a file's declared type and contents
     * disagree often enough to matter.
     */
    fun bake(bytes: ByteArray): GlyphAnimation = when (SourceFormat.classify(bytes)) {
        MediaKind.GIF -> bakeGif(bytes)
        MediaKind.STILL -> bakeStill(bytes)
        MediaKind.VIDEO -> VideoToMatrix.bake(bytes)
        MediaKind.UNSUPPORTED -> {
            Log.w(TAG, "Not a recognised image or video; rejecting")
            GlyphAnimation.EMPTY
        }
    }

    private fun bakeGif(bytes: ByteArray): GlyphAnimation {
        val header = GifHeaderParser().setData(bytes).parseHeader()
        if (header.status != GifDecoder.STATUS_OK) {
            Log.w(TAG, "GIF header parse failed, status=${header.status}")
            return GlyphAnimation.EMPTY
        }

        val decoder = StandardGifDecoder(SimpleBitmapProvider, header, java.nio.ByteBuffer.wrap(bytes))
        decoder.setDefaultBitmapConfig(Bitmap.Config.ARGB_8888)

        val luma = ArrayList<ByteArray>(decoder.frameCount)
        val delays = ArrayList<Int>(decoder.frameCount)
        // Every frame of a GIF shares the canvas size, so the pixel buffer is allocated once
        // rather than per frame — on a 157-frame GIF that is 157 megabyte-scale allocations saved.
        var pixels = IntArray(0)

        decoder.resetFrameIndex()
        repeat(decoder.frameCount) {
            decoder.advance()
            val bitmap = decoder.nextFrame
            if (bitmap == null) {
                Log.w(TAG, "GIF frame ${decoder.currentFrameIndex} decoded to null, skipping")
                return@repeat
            }
            val needed = bitmap.width * bitmap.height
            if (pixels.size < needed) pixels = IntArray(needed)

            luma += toLuminance(bitmap, pixels)
            delays += decoder.nextDelay.coerceAtLeast(MIN_FRAME_DELAY_MS)
        }
        decoder.clear()

        if (luma.isEmpty()) return GlyphAnimation.EMPTY

        val packed = ByteArray(luma.size * Matrix.SIZE)
        luma.forEachIndexed { i, frame -> frame.copyInto(packed, i * Matrix.SIZE) }

        Log.d(TAG, "Baked GIF: ${luma.size} frames from ${header.width}x${header.height}")
        return GlyphAnimation(luma.size, packed, delays.toIntArray())
    }

    /**
     * Bakes a still photo — JPEG, PNG, WebP, HEIF — into a single-frame animation.
     *
     * The frame is given a real delay rather than zero, so a still is just an animation with one
     * frame everywhere downstream: "3 loops" means three seconds, the player's duplicate-frame
     * check collapses it to a single SDK call, and nothing else needs to know it is not a GIF.
     *
     * Decoded through [ImageDecoder] rather than `BitmapFactory` for two reasons that both show up
     * on real camera photos: it applies the EXIF orientation, so a portrait shot is not rendered
     * on its side, and it reads HEIF, which is what a Phone (3) camera produces by default.
     */
    private fun bakeStill(bytes: ByteArray): GlyphAnimation {
        val bitmap = decodeStill(bytes) ?: return GlyphAnimation.EMPTY
        return try {
            GlyphAnimation(1, toLuminance(bitmap), intArrayOf(STILL_FRAME_MS))
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeStill(bytes: ByteArray): Bitmap? {
        try {
            val source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                // getPixels needs a software bitmap; the default may hand back a hardware one.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > MAX_STILL_EDGE) {
                    decoder.setTargetSampleSize(sampleSizeFor(longest))
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "ImageDecoder could not read this; trying BitmapFactory", e)
        }
        // Fallback for anything ImageDecoder rejects. Loses the EXIF rotation, but a rotated
        // image beats no image.
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = sampleSizeFor(maxOf(bounds.outWidth, bounds.outHeight))
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } catch (e: Exception) {
            Log.w(TAG, "Could not decode this as a still image", e)
            null
        }
    }

    /**
     * Power-of-two subsample that brings the longest edge under [MAX_STILL_EDGE].
     *
     * Only bounds memory — a 48-megapixel photo decoded whole would be nearly 200 MB of ARGB.
     * The subsample averages in gamma space, which is the very error [toLuminance] exists to
     * avoid, but it is doing at most an 8x reduction while the linear-light box filter still does
     * the remaining ~40x. Reversing that split is what would actually look wrong.
     */
    private fun sampleSizeFor(longestEdge: Int): Int {
        var sample = 1
        while (longestEdge / (sample * 2) >= MAX_STILL_EDGE) sample *= 2
        return sample
    }

    /**
     * How long one "loop" of a still lasts. Only visible through loop-counted rule durations,
     * where it makes "3 loops" mean three seconds rather than an instant flash.
     */
    private const val STILL_FRAME_MS = 1_000

    /** Longest edge a still is decoded to before the box filter takes it down to 25x25. */
    private const val MAX_STILL_EDGE = 1_024

    /** Convenience for tests and one-off calls; [bake] reuses one buffer across frames. */
    fun toLuminance(source: Bitmap): ByteArray =
        toLuminance(source, IntArray(source.width * source.height))

    /**
     * Reduces one frame to 25x25 luminance, in linear light.
     *
     * Three things here are deliberate, and all three were wrong in the first version:
     *
     * **Averaging happens in linear light, not in sRGB.** A JPEG or GIF byte is not proportional
     * to light — it is roughly light^(1/2.2). Averaging those bytes and calling the result a
     * midpoint is the classic gamma scaling error: a checkerboard of black and white averages to
     * 128, which is barely a fifth of the light it should be, so the whole image comes out muddy
     * and dark. Going through [srgbToLinear] first and re-encoding after makes the average mean
     * what it claims to.
     *
     * **It is a box filter over every source pixel, not a bilinear sample.** Reducing a 480-pixel
     * GIF to 25 cells is a 19x reduction, where bilinear filtering reads about four of the ~370
     * source pixels behind each cell and discards the rest. That is aliasing, and at this
     * resolution it is the difference between legible and noise. Each destination cell here is the
     * true mean of its whole source region.
     *
     * **Rec. 709 coefficients, not Rec. 601.** 601's weights were derived for SDTV primaries;
     * sRGB — which is what a GIF's palette is — uses 709's. Green in particular is weighted 0.7152
     * rather than 0.587.
     *
     * Transparency is composited against black in linear light, since an unlit cell is what "no
     * pixel here" looks like on the panel.
     *
     * @param pixels scratch buffer, at least `source.width * source.height` long.
     */
    fun toLuminance(source: Bitmap, pixels: IntArray): ByteArray {
        val width = source.width
        val height = source.height
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        val out = ByteArray(Matrix.SIZE)
        for (cellY in 0 until Matrix.HEIGHT) {
            val y0 = cellY * height / Matrix.HEIGHT
            // At least one row even when the source is shorter than the panel, which would
            // otherwise leave whole cells with no samples at all.
            val y1 = ((cellY + 1) * height / Matrix.HEIGHT).coerceAtLeast(y0 + 1).coerceAtMost(height)

            for (cellX in 0 until Matrix.WIDTH) {
                val x0 = cellX * width / Matrix.WIDTH
                val x1 = ((cellX + 1) * width / Matrix.WIDTH).coerceAtLeast(x0 + 1).coerceAtMost(width)

                var sum = 0.0
                var samples = 0
                for (y in y0 until y1) {
                    val row = y * width
                    for (x in x0 until x1) {
                        val pixel = pixels[row + x]
                        val alpha = (pixel ushr 24) and 0xFF
                        val r = SRGB_TO_LINEAR[(pixel ushr 16) and 0xFF]
                        val g = SRGB_TO_LINEAR[(pixel ushr 8) and 0xFF]
                        val b = SRGB_TO_LINEAR[pixel and 0xFF]
                        sum += (R_709 * r + G_709 * g + B_709 * b) * (alpha / 255.0)
                        samples++
                    }
                }
                val mean = if (samples > 0) sum / samples else 0.0
                out[cellY * Matrix.WIDTH + cellX] = linearToSrgbByte(mean).toByte()
            }
        }
        return out
    }

    /** Rec. 709 luminance coefficients, which are the ones sRGB's primaries imply. */
    private const val R_709 = 0.2126
    private const val G_709 = 0.7152
    private const val B_709 = 0.0722

    /** sRGB byte -> linear light. Precomputed; the alternative is a `pow` per channel per pixel. */
    private val SRGB_TO_LINEAR = DoubleArray(256) { i ->
        val c = i / 255.0
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }

    /**
     * Linear light -> an sRGB-encoded byte.
     *
     * Stored perceptually rather than linearly because eight bits of linear light waste almost
     * all their precision on highlights the eye cannot separate, and crush the shadows where a
     * dim panel does most of its work. It also keeps the gamma, threshold and brightness controls
     * operating on the same kind of value they always did.
     */
    private fun linearToSrgbByte(linear: Double): Int {
        val clamped = linear.coerceIn(0.0, 1.0)
        val encoded =
            if (clamped <= 0.0031308) 12.92 * clamped
            else 1.055 * clamped.pow(1.0 / 2.4) - 0.055
        return (encoded * 255.0).roundToInt().coerceIn(0, 255)
    }

    /** Allocation-per-call provider; frames are decoded once, so pooling buys nothing. */
    private object SimpleBitmapProvider : GifDecoder.BitmapProvider {
        override fun obtain(width: Int, height: Int, config: Bitmap.Config): Bitmap =
            Bitmap.createBitmap(width, height, config)

        override fun release(bitmap: Bitmap) = bitmap.recycle()
        override fun obtainByteArray(size: Int): ByteArray = ByteArray(size)
        override fun release(bytes: ByteArray) = Unit
        override fun obtainIntArray(size: Int): IntArray = IntArray(size)
        override fun release(array: IntArray) = Unit
    }
}
