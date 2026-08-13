package dev.glyphifier.app.gif

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The seeded intensity field every generated glyph is drawn from.
 *
 * Extracted out of [GlyphPatterns] so [GlyphVariations] can reuse it: one modulates a picture with
 * the field, the other rasterises the field on its own, and both must draw from the same seed
 * material or two apps could get the same variation.
 *
 * **Nothing in here may change.** Every constant feeds the seed or the maths downstream of it, so
 * a shifted `Params` range, a reordered draw, a new [Family] entry or a tweaked falloff silently
 * re-rolls the glyph of every app on every phone — and the whole value of the feature is that a
 * glyph is learnable, so there is no migration for "yours are different now".
 * `GlyphPatternsGoldenTest` pins the exact bytes for known keys precisely so that this file cannot
 * be refactored by accident.
 */
internal object PatternField {

    /**
     * 64-bit hash of the key.
     *
     * FNV-1a rather than [String.hashCode] — 32 bits over a few hundred apps is a real collision
     * risk, and hashCode's weak avalanche would cluster similar package names onto similar seeds,
     * which is exactly the case here (`com.google.android.*`).
     */
    fun seedOf(key: String): Long {
        var hash = -0x340d631b7bdddcdbL // FNV offset basis
        for (byte in key.toByteArray()) {
            hash = hash xor (byte.toLong() and 0xFF)
            hash *= 0x100000001B3L // FNV prime
        }
        // FNV-1a avalanches weakly, and app package names differ only in their tail — so without
        // a final mix, similar names land on correlated seeds and the first draw off that seed
        // (the pattern family) clusters. Same finaliser SplitMix uses.
        var mixed = hash
        mixed = (mixed xor (mixed ushr 30)) * -0x40a7b892e31b1a47L
        mixed = (mixed xor (mixed ushr 27)) * -0x6b2fb644ecceee15L
        return mixed xor (mixed ushr 31)
    }

    /**
     * The field for [seed]: intensity in 0..1 for a cell at (nx, ny) in -1..1, at time t in 0..1.
     *
     * The family and its parameters are drawn once, here, and captured — so a caller pays the
     * draw once per animation rather than once per cell.
     */
    fun fieldFor(seed: Long): (Float, Float, Float) -> Float {
        val random = SplitMix(seed)
        val family = Family.entries[random.nextInt(Family.entries.size)]
        val params = Params(random)
        return { nx, ny, t -> family.intensity(nx, ny, t, params) }
    }

    /** Which family [seed] resolves to. A test seam, and the cheapest tell that a seed moved. */
    fun familyNameOf(seed: Long): String =
        Family.entries[SplitMix(seed).nextInt(Family.entries.size)].name

    /** Everything a pattern can vary, all drawn from the seed. */
    private class Params(random: SplitMix) {
        val direction = if (random.nextBoolean()) 1f else -1f

        // Kept low and wide on purpose. The panel is 25 cells across, so anything finer than
        // about three cells per feature aliases into shimmer instead of reading as a shape —
        // and the real hardware is 489 LEDs inside that grid, which is coarser still.
        val bands = 1 + random.nextInt(3)              // 1..3 repeats across the panel
        val speed = 1f + random.nextInt(3)             // 1..3 loops per cycle
        val width = 0.32f + random.nextFloat() * 0.26f // feature thickness
        val arms = 1 + random.nextInt(3)               // 1..3 for spirals and sweeps
        val phase = random.nextFloat()
        val tilt = random.nextFloat() * PI.toFloat()
        val count = 2 + random.nextInt(3)              // orbiting dots
    }

    /**
     * Pattern families.
     *
     * Chosen to stay legible on a 25x25 grid: motion and large shapes read, fine detail does not.
     * Each returns intensity in 0..1 for a cell at (nx, ny) at time t in 0..1.
     */
    private enum class Family {
        /** Rings expanding from, or collapsing towards, the centre. */
        RIPPLE {
            override fun intensity(nx: Float, ny: Float, t: Float, p: Params): Float {
                val r = hypot(nx, ny)
                return ridge(r * p.bands - t * p.speed * p.direction, p.width)
            }
        },

        /** A wedge sweeping around like a radar hand. */
        SWEEP {
            override fun intensity(nx: Float, ny: Float, t: Float, p: Params): Float {
                val angle = atan2(ny, nx) / TAU + 0.5f
                val head = (t * p.speed * p.direction + p.phase)
                val delta = wrap(angle * p.arms - head * p.arms)
                val body = ridge(delta, p.width)
                // Fades towards the rim so the centre stays anchored rather than flickering.
                return body * (1f - 0.35f * hypot(nx, ny))
            }
        },

        /** Dots orbiting the centre at different radii and speeds. */
        ORBIT {
            override fun intensity(nx: Float, ny: Float, t: Float, p: Params): Float {
                var total = 0f
                for (k in 0 until p.count) {
                    val radius = 0.35f + 0.22f * k
                    val angle = TAU * (t * (p.speed + k) * p.direction + p.phase + k / p.count.toFloat())
                    val dx = nx - radius * cos(angle)
                    val dy = ny - radius * sin(angle)
                    total += blob(hypot(dx, dy), p.width * 0.8f)
                }
                return total
            }
        },

        /** A ring breathing in and out. */
        PULSE {
            override fun intensity(nx: Float, ny: Float, t: Float, p: Params): Float {
                val r = hypot(nx, ny)
                val target = 0.30f + 0.45f * (0.5f + 0.5f * sin(TAU * (t * p.speed + p.phase)))
                return blob(abs(r - target), p.width * 0.7f)
            }
        },

        /** Stripes scrolling across at a seeded angle. */
        BARS {
            override fun intensity(nx: Float, ny: Float, t: Float, p: Params): Float {
                // Scaled down because the diagonal spans ~1.41, not 1, so the same band count
                // would pack noticeably tighter here than in the radial patterns.
                val projected = (nx * cos(p.tilt) + ny * sin(p.tilt)) * 0.7f
                return ridge(projected * p.bands - t * p.speed * p.direction, p.width)
            }
        },

        /** Spiral arms turning. */
        SPIRAL {
            override fun intensity(nx: Float, ny: Float, t: Float, p: Params): Float {
                val r = hypot(nx, ny)
                val angle = atan2(ny, nx) / TAU + 0.5f
                return ridge(angle * p.arms + r * p.bands - t * p.speed * p.direction, p.width)
            }
        };

        abstract fun intensity(nx: Float, ny: Float, t: Float, p: Params): Float
    }

    private const val TAU = (2.0 * PI).toFloat()

    /** Distance to the nearest whole number, in 0..0.5 — the sawtooth every band pattern rides on. */
    private fun wrap(value: Float): Float {
        val fractional = value - floor(value)
        return if (fractional > 0.5f) 1f - fractional else fractional
    }

    /** A soft repeating band: bright on the ridge line, falling off within [width]. */
    private fun ridge(value: Float, width: Float): Float =
        blob(wrap(value), width * 0.5f)

    /** Gaussian falloff, so edges are soft rather than aliased into hard steps at this size. */
    private fun blob(distance: Float, width: Float): Float {
        val scaled = distance / width.coerceAtLeast(0.01f)
        return exp(-scaled * scaled)
    }

    /**
     * SplitMix64 — small, fast and, crucially, identical everywhere.
     *
     * `kotlin.random.Random` makes no promise that a given seed yields the same sequence across
     * versions, and this has to still produce the same glyph after an app update.
     */
    private class SplitMix(private var state: Long) {
        private fun next(): Long {
            state += -0x61c8864680b583ebL
            var z = state
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return z xor (z ushr 31)
        }

        fun nextInt(bound: Int): Int = ((next() ushr 1) % bound).toInt()
        fun nextBoolean(): Boolean = next() and 1L == 1L
        fun nextFloat(): Float = ((next() ushr 11).toDouble() / (1L shl 53).toDouble()).toFloat()
    }
}
