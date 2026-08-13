package dev.glyphifier.app.gif

import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Generates a distinct animation for any app or contact, without needing anything imported.
 *
 * The point is coverage: a library of a handful of GIFs cannot give a hundred installed apps a
 * recognisable identity each, but a generator can. Every app gets its own pattern the first time
 * it ever notifies.
 *
 * **Deterministic, despite the name.** The same key always produces exactly the same animation —
 * on every launch, after a reinstall, on another phone. That is the entire value: a glyph you can
 * learn. Re-rolling per notification would make the panel varied and useless. [animationFor] never
 * calls `Random`; the seed comes from a hash of the key and drives a fixed PRNG in [PatternField].
 *
 * [randomAnimation] is the deliberate exception, and is opt-in from the Setup tab — see its note.
 */
object GlyphPatterns {

    /** Frames per generated loop. Enough for smooth motion at [FRAME_MS] without a large sidecar. */
    internal const val FRAMES = 24

    /** ~15fps, matching the rest of the app and staying under GlyphPlayer's ~25fps ceiling. */
    internal const val FRAME_MS = 66

    /**
     * Bound on the in-memory cache. Generation is cheap (24 x 625 cells of float maths) but not
     * free, and a busy phone re-notifies from the same handful of apps constantly.
     */
    internal const val CACHE_BUDGET_BYTES = 512 * 1024

    private val cache = object : LinkedHashMap<String, GlyphAnimation>(8, 0.75f, true) {}
    private var cacheBytes = 0

    /**
     * Stable identity for what notified.
     *
     * Includes the sender so two people in the same messenger look different, which is most of
     * the value of a per-contact glyph. The title is normalised first because messaging apps
     * decorate it with counts — "Mum" becomes "Mum (3 messages)" on the second one, and an
     * un-normalised key would hand the same person a different glyph mid-conversation.
     */
    fun keyFor(packageName: String, title: String?): String {
        val sender = title?.let(::normaliseTitle)?.takeIf { it.isNotEmpty() }
        return if (sender == null) packageName else "$packageName|$sender"
    }

    private fun normaliseTitle(title: String): String = title
        .lowercase()
        .replace(COUNT_SUFFIX, "")
        .replace(NON_WORD, " ")
        .trim()
        .replace(RUNS_OF_SPACE, " ")

    /** Trailing "(3)", "(3 messages)", ": 3 new messages" and friends. */
    private val COUNT_SUFFIX =
        Regex("""\s*[(\[]\s*\d+[^)\]]*[)\]]\s*$|\s*:\s*\d+\s+\w+.*$""")
    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")
    private val RUNS_OF_SPACE = Regex("""\s{2,}""")

    /** The animation for [key], generated once and then reused. */
    @Synchronized
    fun animationFor(key: String): GlyphAnimation {
        cache[key]?.let { return it }
        val generated = rasterise(PatternField.seedOf(key))
        if (generated.byteSize <= CACHE_BUDGET_BYTES) {
            cache[key] = generated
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
     * A fresh pattern every time, ignoring the key entirely.
     *
     * The exact opposite of what the rest of this file is for, and offered anyway because "learn
     * which app it is from the glyph" is a preference, not a law — some people want the panel to
     * be a surprise. It is off by default, and the Setup tab says plainly what is being given up.
     *
     * Not cached: caching a value that is meant to differ every call would defeat the point, and
     * there is no key to cache it under. Generation is ~15k cells of float maths, already paid on
     * a cache miss today, and defaults are rate-limited well below the frequency where that
     * matters.
     */
    fun randomAnimation(): GlyphAnimation = rasterise(Random.Default.nextLong())

    /** Test seam: which pattern family [key] resolves to, for distribution tests. */
    internal fun familyOf(key: String): String =
        PatternField.familyNameOf(PatternField.seedOf(key))

    /** Test seam, and a way to drop patterns if the generator ever changes. */
    @Synchronized
    fun clearCache() {
        cache.clear()
        cacheBytes = 0
    }

    /** Draws [PatternField]'s field at full brightness across the panel. */
    private fun rasterise(seed: Long): GlyphAnimation {
        val field = PatternField.fieldFor(seed)

        val luma = ByteArray(FRAMES * Matrix.SIZE)
        for (frame in 0 until FRAMES) {
            val t = frame.toFloat() / FRAMES
            val base = frame * Matrix.SIZE
            for (i in 0 until Matrix.SIZE) {
                val x = i % Matrix.WIDTH
                val y = i / Matrix.WIDTH
                // Normalised to -1..1 so every pattern is written against the same geometry.
                val nx = (x - CENTRE) / CENTRE
                val ny = (y - CENTRE) / CENTRE
                val value = field(nx, ny, t).coerceIn(0f, 1f)
                luma[base + i] = (value * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return GlyphAnimation(FRAMES, luma, IntArray(FRAMES) { FRAME_MS })
    }

    internal const val CENTRE = 12f
}
