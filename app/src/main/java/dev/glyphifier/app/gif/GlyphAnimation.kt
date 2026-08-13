package dev.glyphifier.app.gif

/**
 * Geometry of the Glyph Matrix this phone has.
 *
 * A square single-channel grid; each cell is a brightness value in 0..255. There are two sizes in
 * the SDK — **25x25 on the Phone (3)** (`A024`) and **13x13 on the Phone (4a) Pro** (`A069P`) — so
 * this is resolved at startup rather than compiled in, which is what it used to be.
 *
 * **A mutable global, deliberately.** The alternative is threading a size through `GifToMatrix`,
 * `FrameCache`, `LevelStats`, `ToneMap`, `GlyphPatterns`, `GlyphVariations` and the player, and it
 * would be the same value everywhere in every one of them: a phone has one panel and it does not
 * change while the process lives. [configure] is called once, from the `Application`, before any
 * component runs.
 *
 * The default is the Phone (3) size and it is what any *unknown* device gets, including emulators
 * and non-Nothing phones. That keeps the app usable as a previewer everywhere and means the
 * behaviour on every device that worked before is byte-for-byte what it was.
 *
 * Note nothing needs to change downstream when this differs: sidecars record their own width and
 * height and [FrameCache.isCurrent] rejects a mismatch, so moving between devices simply reports
 * every sidecar stale and rebakes from the retained original media.
 */
object Matrix {

    /** The Phone (3), and the fallback for anything unrecognised. */
    const val DEFAULT_LENGTH = 25

    @Volatile
    private var side = DEFAULT_LENGTH

    val WIDTH: Int get() = side
    val HEIGHT: Int get() = side
    val SIZE: Int get() = side * side

    /**
     * Sets the panel size for this process.
     *
     * A length of 0 means "no matrix, or a device the SDK does not know" — `getDeviceMatrixLength`
     * returns exactly that for every Nothing phone with Glyph *strips* rather than a matrix. Such a
     * phone cannot show any of this, but the app still has to run and preview, so it falls back
     * rather than producing a zero-sized buffer that would divide by zero on the first bake.
     */
    fun configure(length: Int) {
        side = if (length > 0) length else DEFAULT_LENGTH
    }
}

/**
 * Per-GIF playback rate, as a percentage of the GIF's own declared timing.
 *
 * Applied to frame delays at playback rather than baked into the sidecar, so changing the speed
 * costs nothing and the stored frames stay the GIF's ground truth.
 */
object PlaybackSpeed {
    const val NORMAL = 100
    const val MIN = 25
    const val MAX = 400

    fun clamp(percent: Int): Int = percent.coerceIn(MIN, MAX)

    /** [delayMs] scaled by [percent]; never returns 0, which would spin the playback loop. */
    fun scale(delayMs: Int, percent: Int): Int =
        (delayMs.toLong() * NORMAL / clamp(percent)).toInt().coerceAtLeast(1)
}

/**
 * A GIF reduced to matrix frames, holding **raw luminance** with no look applied.
 *
 * Storage is one byte per cell rather than an `Int`, which is 4x less memory (625 vs 2500 bytes
 * per frame) and is what makes caching whole animations affordable. Brightness, gamma, threshold
 * and invert are applied at render time through a 256-entry lookup table, so changing them costs
 * a table rebuild rather than re-decoding the GIF.
 */
class GlyphAnimation(
    val frameCount: Int,
    /** `frameCount * Matrix.SIZE` luminance values, frame-major. Unsigned 0..255. */
    val luma: ByteArray,
    val delaysMs: IntArray,
) {
    init {
        require(luma.size == frameCount * Matrix.SIZE) {
            "Expected ${frameCount * Matrix.SIZE} luminance bytes, got ${luma.size}"
        }
        require(delaysMs.size == frameCount) {
            "Expected $frameCount delays, got ${delaysMs.size}"
        }
    }

    val isEmpty: Boolean get() = frameCount == 0
    val totalDurationMs: Int get() = delaysMs.sum()

    /**
     * Where this animation's content sits in the 0..255 range, for auto-levels.
     *
     * Lazy because it is a full histogram pass over every frame, and it is wasted work for anyone
     * rendering with [AutoLevels.OFF].
     */
    val stats: LevelStats by lazy { LevelStats.of(frameCount, luma) }

    /** Approximate heap cost, used to bound the in-memory cache by bytes rather than entries. */
    val byteSize: Int get() = luma.size + delaysMs.size * Int.SIZE_BYTES

    /** Loop length once [speedPercent] is applied; 100 is the GIF's own timing. */
    fun totalDurationMs(speedPercent: Int): Int =
        (totalDurationMs.toLong() * 100 / PlaybackSpeed.clamp(speedPercent)).toInt()

    /**
     * Renders frame [index] into [out] through [toneMap].
     *
     * Takes a caller-supplied buffer so playback can reuse one array for every frame instead of
     * allocating 625 ints per push.
     */
    fun renderInto(index: Int, toneMap: ToneMap, out: IntArray) {
        require(out.size == Matrix.SIZE) { "Output buffer must be ${Matrix.SIZE}" }
        val table = toneMap.tableFor(index)
        val base = index * Matrix.SIZE
        if (toneMap.ditherLevels == 1) {
            for (i in 0 until Matrix.SIZE) {
                out[i] = table[luma[base + i].toInt() and 0xFF]
            }
        } else {
            // Dithering makes the mapping depend on where the cell sits in the Bayer map, so the
            // table is indexed by that level as well as by the luminance.
            for (i in 0 until Matrix.SIZE) {
                val level = Dither.LEVEL_FOR_CELL[i].toInt()
                out[i] = table[level * 256 + (luma[base + i].toInt() and 0xFF)]
            }
        }
    }

    /** Renders through a plain look table — no auto-levels, no dithering. */
    fun renderInto(index: Int, lut: IntArray, out: IntArray) {
        require(out.size == Matrix.SIZE) { "Output buffer must be ${Matrix.SIZE}" }
        val base = index * Matrix.SIZE
        for (i in 0 until Matrix.SIZE) {
            out[i] = lut[luma[base + i].toInt() and 0xFF]
        }
    }

    /** Allocating convenience for previews and tests; playback should use [renderInto]. */
    fun frame(index: Int, toneMap: ToneMap): IntArray =
        IntArray(Matrix.SIZE).also { renderInto(index, toneMap, it) }

    /** Allocating convenience for previews and tests; playback should use [renderInto]. */
    fun frame(index: Int, lut: IntArray): IntArray =
        IntArray(Matrix.SIZE).also { renderInto(index, lut, it) }

    companion object {
        val EMPTY = GlyphAnimation(0, ByteArray(0), IntArray(0))
    }
}
