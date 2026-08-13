package dev.glyphifier.app.gif

import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Turns one imported picture into a different-looking glyph for every app and contact.
 *
 * The synthetic patterns in [GlyphPatterns] give every app an identity but they are nobody's
 * picture. This keeps the identity and makes it *yours*: pick one photo or GIF, and each app gets
 * a deterministic variation of it — the same variation forever, so it stays learnable.
 *
 * **The seeded modulation is the load-bearing part, not decoration.** Rotation and mirroring alone
 * were tried on paper and rejected: at 25x25 monochrome, four rotations and a flip of one photo
 * read as "the same photo, tilted", which is not an identity you can pick out at a glance. The
 * same photo *rippling* versus *sweeping* versus *pulsing* is obvious. So the picture is
 * multiplied by [PatternField]'s field, and geometry is the secondary distinction.
 */
object GlyphVariations {

    /** Never lets the field dim the picture past this, so it stays recognisable throughout. */
    private const val FLOOR = 0.30f

    /** As [GlyphPatterns.CACHE_BUDGET_BYTES] — a variant is ~15KB, so this holds a phone's worth. */
    private const val CACHE_BUDGET_BYTES = 512 * 1024

    private val cache = object : LinkedHashMap<String, GlyphAnimation>(8, 0.75f, true) {}
    private var cacheBytes = 0

    /**
     * The variation of [source] for [key], generated once and reused.
     *
     * Seeded from both ids so that changing the source picture re-rolls every app's variation —
     * a new picture should look like a new set, not the old set wearing a different image.
     */
    @Synchronized
    fun variantFor(source: GlyphAnimation, sourceId: String, key: String): GlyphAnimation {
        if (source.isEmpty) return GlyphAnimation.EMPTY
        val cacheKey = "$sourceId|$key"
        cache[cacheKey]?.let { return it }

        val generated = build(source, PatternField.seedOf(cacheKey))
        if (generated.byteSize <= CACHE_BUDGET_BYTES) {
            cache[cacheKey] = generated
            cacheBytes += generated.byteSize
            val iterator = cache.entries.iterator()
            while (cacheBytes > CACHE_BUDGET_BYTES && iterator.hasNext()) {
                val eldest = iterator.next()
                iterator.remove()
                cacheBytes -= eldest.value.byteSize
            }
        }
        return generated
    }

    /**
     * A fresh variation of [source] every time, ignoring the key.
     *
     * The opt-in non-seeded mode. Not cached, for the same reason [GlyphPatterns.randomAnimation]
     * is not: there is no key a value meant to differ every call could be stored under.
     */
    fun randomVariantFor(source: GlyphAnimation): GlyphAnimation {
        if (source.isEmpty) return GlyphAnimation.EMPTY
        return build(source, Random.Default.nextLong())
    }

    /** Test seam, and the way to drop variants when the source changes. */
    @Synchronized
    fun clearCache() {
        cache.clear()
        cacheBytes = 0
    }

    private fun build(source: GlyphAnimation, seed: Long): GlyphAnimation {
        val field = PatternField.fieldFor(seed)
        val random = SeedBits(seed)

        val permutation = permutationFor(random.nextInt(4), random.nextBoolean())
        val reversed = random.nextBoolean()
        val phase = random.nextInt(source.frameCount.coerceAtLeast(1))

        // A still photo has no motion of its own, and it is the likeliest thing someone picks —
        // so the variation has to supply the animation rather than assume the source brought it.
        val frames = maxOf(source.frameCount, GlyphPatterns.FRAMES)
        val luma = ByteArray(frames * Matrix.SIZE)

        for (frame in 0 until frames) {
            val t = frame.toFloat() / frames
            val step = if (reversed) frames - 1 - frame else frame
            val sourceFrame = (step + phase) % source.frameCount
            val sourceBase = sourceFrame * Matrix.SIZE
            val base = frame * Matrix.SIZE

            for (i in 0 until Matrix.SIZE) {
                val x = i % Matrix.WIDTH
                val y = i / Matrix.WIDTH
                val nx = (x - GlyphPatterns.CENTRE) / GlyphPatterns.CENTRE
                val ny = (y - GlyphPatterns.CENTRE) / GlyphPatterns.CENTRE

                val picture = source.luma[sourceBase + permutation[i]].toInt() and 0xFF
                val gain = FLOOR + (1f - FLOOR) * field(nx, ny, t).coerceIn(0f, 1f)
                luma[base + i] = (picture * gain).roundToInt().coerceIn(0, 255).toByte()
            }
        }

        return GlyphAnimation(frames, luma, delaysFor(source, frames))
    }

    /**
     * Source timing stretched to the new length, or the generator's own when there is none.
     *
     * A one-frame still carries a 1000ms delay from `GifToMatrix`, which would hold each frame of
     * a 24-frame variation for a second — so a still falls back to [GlyphPatterns.FRAME_MS], and
     * an animation keeps its own rhythm by cycling its delays.
     */
    private fun delaysFor(source: GlyphAnimation, frames: Int): IntArray =
        if (source.frameCount <= 1) {
            IntArray(frames) { GlyphPatterns.FRAME_MS }
        } else {
            IntArray(frames) { source.delaysMs[it % source.frameCount] }
        }

    /**
     * Index map for one of the eight square symmetries, applied as a lookup rather than per pixel.
     *
     * The panel is square, so a quarter turn is exact — no resampling and nothing to blur, which
     * matters at 25x25 where a single cell is a visible feature.
     */
    private fun permutationFor(quarterTurns: Int, mirrored: Boolean): IntArray {
        val map = IntArray(Matrix.SIZE)
        val last = Matrix.WIDTH - 1
        for (i in 0 until Matrix.SIZE) {
            var x = i % Matrix.WIDTH
            var y = i / Matrix.WIDTH
            if (mirrored) x = last - x
            repeat(quarterTurns) {
                val rotatedX = last - y
                y = x
                x = rotatedX
            }
            map[i] = y * Matrix.WIDTH + x
        }
        return map
    }

    /**
     * A few draws off the seed, separate from the one [PatternField.fieldFor] consumes.
     *
     * Its own generator rather than sharing one: the field's draw order is pinned by
     * `GlyphPatternsGoldenTest` and must not shift because this file wanted another number.
     */
    private class SeedBits(seed: Long) {
        private var state = seed xor 0x5DEECE66DL

        private fun next(): Long {
            state += -0x61c8864680b583ebL
            var z = state
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return z xor (z ushr 31)
        }

        fun nextInt(bound: Int): Int = ((next() ushr 1) % bound).toInt()
        fun nextBoolean(): Boolean = next() and 1L == 1L
    }
}
