package dev.glyphifier.app.gif

import kotlin.math.pow
import kotlin.math.roundToInt

/** How much of the panel's range the conversion is allowed to reclaim. See [LevelStats]. */
@kotlinx.serialization.Serializable
enum class AutoLevels {
    /** Use the baked luminance as-is. */
    OFF,

    /**
     * One stretch for the whole animation.
     *
     * The default, and the safe one: because every frame is mapped identically, relative
     * brightness between frames is preserved exactly — a fade still fades, a flash still flashes.
     */
    GLOBAL,

    /**
     * Re-measure the range for each frame.
     *
     * Recovers far more contrast from GIFs whose exposure swings mid-loop, at the cost of
     * flattening deliberate brightness changes. Endpoints are temporally smoothed so this does
     * not flicker, but a fade to black will hold its contrast rather than fading.
     */
    ADAPTIVE,
}

/**
 * The 4x4 Bayer threshold map.
 *
 * Ordered dithering rather than error diffusion (Floyd–Steinberg, Atkinson) on purpose. Error
 * diffusion carries its error along a scan line, so a small change between two frames reroutes
 * the error across the whole image and the result *boils* — pixels churning frame to frame in
 * areas that never changed. A Bayer map is fixed to cell position, so a static region renders
 * identically every frame and stays still. It also costs nothing per frame, and 625 cells is far
 * too small a canvas for diffusion to have room to work anyway.
 */
object Dither {

    /** Distinct threshold levels the 4x4 map provides. */
    const val LEVELS = 16

    private val MATRIX = intArrayOf(
        0, 8, 2, 10,
        12, 4, 14, 6,
        3, 11, 1, 9,
        15, 7, 13, 5,
    )

    /** Threshold level 0..15 for each of the 625 cells, tiled from [MATRIX]. */
    val LEVEL_FOR_CELL: ByteArray = ByteArray(Matrix.SIZE) { i ->
        val x = i % Matrix.WIDTH
        val y = i / Matrix.WIDTH
        MATRIX[(y and 3) * 4 + (x and 3)].toByte()
    }
}

/**
 * The complete luminance -> panel-brightness mapping for one animation: auto-levels, then the
 * user's look, then optional dithering.
 *
 * Still a lookup table, which is the architectural point — changing how a GIF looks must never
 * mean decoding it again. With dithering off it is the same 256-entry table as before; with
 * dithering on it is [Dither.LEVELS] such tables laid end to end, indexed by the cell's position
 * in the Bayer map.
 *
 * Not thread-safe: [tableFor] caches the last frame it built, so each consumer builds its own.
 */
class ToneMap(
    private val options: MatrixRenderOptions,
    private val stats: LevelStats,
    /**
     * Room-light dimming factor for [BrightnessMode.AUTO], from [Brightness.ambientScale].
     *
     * 1 means "do not adapt" — the default, so any caller that has no sensor reading (the toy, a
     * unit test, a device with no light sensor) simply gets the content term on its own.
     */
    private val ambientScale: Float = 1f,
) {
    /** 1 when every cell shares one table, [Dither.LEVELS] when dithering is active. */
    val ditherLevels: Int =
        if (options.dither && options.threshold != null) Dither.LEVELS else 1

    /** Endpoints for the whole animation, falling back to identity when there is no range to win. */
    private val globalBlack: Int
    private val globalWhite: Int

    init {
        val useGlobal = options.autoLevels != AutoLevels.OFF &&
            stats.globalWhite - stats.globalBlack >= LevelStats.MIN_SPAN
        globalBlack = if (useGlobal) stats.globalBlack else 0
        globalWhite = if (useGlobal) stats.globalWhite else 255
    }

    /**
     * The output multiplier every table is built with. 1 is the image untouched.
     *
     * Resolved once from the whole animation, so it cannot flicker frame to frame the way a
     * per-frame level would. May exceed 1 in [BrightnessMode.AUTO], which lifts a dark GIF and
     * clips its highlights.
     */
    val gain: Float = resolveGain()

    private val globalTable: IntArray = buildTable(globalBlack, globalWhite)

    private fun resolveGain(): Float = when (options.brightnessMode) {
        // Full range out; the system's own Glyph brightness is the only thing dimming it.
        BrightnessMode.SYSTEM -> 1f
        BrightnessMode.FIXED -> options.brightness.coerceIn(0, 255) / 255f
        BrightnessMode.AUTO ->
            Brightness.contentGain(meanOutputAtUnityGain()) * ambientScale
    }

    /**
     * Mean panel output this animation would produce untouched.
     *
     * Measured against the histogram rather than the frames, and without dithering — the dithered
     * and undithered images have the same average by construction, so probing the plain table is
     * both cheaper and equivalent.
     */
    private fun meanOutputAtUnityGain(): Double {
        val probe = buildTable(globalBlack, globalWhite, gain = 1f, levels = 1)
        var sum = 0.0
        var count = 0L
        for (value in 0..255) {
            val n = stats.histogram[value]
            if (n == 0) continue
            sum += probe[value].toDouble() * n
            count += n
        }
        // No histogram — an empty animation, or a look that never asked for one. Do not adapt.
        return if (count == 0L) -1.0 else sum / count
    }

    private var cachedFrame = -1
    private var cachedTable: IntArray = globalTable

    /**
     * Table for [frameIndex], sized `ditherLevels * 256`.
     *
     * Playback walks frames in order, so a one-entry cache is enough to make the adaptive mode
     * cost one table rebuild per frame rather than one per cell.
     */
    fun tableFor(frameIndex: Int): IntArray {
        if (options.autoLevels != AutoLevels.ADAPTIVE) return globalTable
        if (frameIndex == cachedFrame) return cachedTable

        val black = stats.blackAt(frameIndex)
        val white = stats.whiteAt(frameIndex)
        // A frame with no contrast of its own — a fade-out, a blank gap — borrows the whole
        // animation's range instead of having its noise amplified to full brightness.
        val table = if (white - black >= LevelStats.MIN_SPAN) buildTable(black, white) else globalTable

        cachedFrame = frameIndex
        cachedTable = table
        return table
    }

    private fun buildTable(
        black: Int,
        white: Int,
        gain: Float = this.gain,
        levels: Int = ditherLevels,
    ): IntArray {
        val span = (white - black).coerceAtLeast(1).toFloat()
        val threshold = options.threshold
        // Under a threshold the gain scales the single "on" value rather than a range.
        val onValue = (255f * gain).roundToInt().coerceIn(0, 255)

        return IntArray(levels * 256) { index ->
            val level = index / 256
            val raw = index % 256

            // Auto-levels first: it is a statement about the source's range, so the look's gamma
            // and threshold should act on the stretched image, not the original.
            val stretched = ((raw - black) * 255f / span).coerceIn(0f, 255f)
            val luma = if (options.invert) 255f - stretched else stretched

            val value = if (threshold != null) {
                // Ordered dithering shifts each cell's threshold by its place in the Bayer map,
                // spreading one hard cut into 16 and turning flat regions into patterns that read
                // as intermediate brightness. Centred on the user's threshold, so the slider still
                // moves the whole image lighter or darker.
                val cut = if (levels > 1) {
                    threshold + ((level + 0.5f) / levels - 0.5f) * 255f
                } else {
                    threshold.toFloat()
                }
                if (luma >= cut) onValue else 0
            } else {
                ((luma / 255f).pow(options.gamma) * 255f * gain).roundToInt()
            }
            value.coerceIn(0, 255)
        }
    }
}
