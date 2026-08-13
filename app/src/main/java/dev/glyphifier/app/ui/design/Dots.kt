package dev.glyphifier.app.ui.design

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The one mark this interface is made of.
 *
 * Every primitive here draws the same thing the panel draws: round-capped points on a fixed pitch,
 * batched by brightness. That is not a stylistic tic — the app owns exactly one drawing idea, and
 * spending it everywhere is what makes the chrome look like it came off the same device as the
 * output. It also keeps the icon set free: nothing here needs `material-icons`, which is a whole
 * artifact for a handful of glyphs.
 *
 * All three take their varying input as a lambda or a plain value read inside the draw block, for
 * the same reason [MatrixPreview] does — a meter that moves under a dragging
 * finger must invalidate draw, never composition.
 */

/** Brightness steps, matching the panel's own bucketing. */
private const val LEVELS = 8

/**
 * A horizontal run of dots, used where a divider would otherwise go.
 *
 * A hairline is the obvious answer and the wrong one here: it is the only straight continuous line
 * in an interface built entirely from discrete points, so it reads as imported. Dots at the section
 * pitch separate just as well and belong.
 */
@Composable
internal fun DotRule(
    modifier: Modifier = Modifier,
    color: Color = Ink.texture,
    pitch: Dp = 6.dp,
    dotSize: Dp = 2.dp,
) {
    Spacer(
        modifier
            .fillMaxWidth()
            .height(dotSize)
            .drawWithCache {
                val step = pitch.toPx()
                val count = (size.width / step).toInt().coerceAtLeast(1)
                val cy = size.height / 2f
                val centers = List(count) { Offset(it * step + step / 2f, cy) }
                val stroke = dotSize.toPx()

                onDrawBehind {
                    drawPoints(
                        points = centers,
                        pointMode = PointMode.Points,
                        color = color,
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
    )
}

/**
 * A [DotRule] with a pulse of light travelling out from a point to both ends.
 *
 * This is the destination bar's response to being tapped, and it replaced a burst on the icon
 * itself. The icon version was wrong in a way worth recording: it drew the eye to the thing you had
 * just deliberately looked at and touched, which is the one place on screen that needs no help
 * being found. Moving the motion to the rule above the bar means the feedback runs *across* the
 * whole width — the interface acknowledging the change rather than the button congratulating you
 * for pressing it.
 *
 * [originFraction] is where the pulse starts, 0..1 across the width, so it leaves from under the
 * destination you chose. [progress] runs 0..1 once per change and is read in the draw block, so a
 * sweep never recomposes the bar.
 */
@Composable
internal fun SweepingDotRule(
    progress: () -> Float,
    originFraction: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = Ink.texture,
    litColor: Color = Ink.ramp[7],
    pitch: Dp = 6.dp,
    dotSize: Dp = 2.dp,
) {
    Spacer(
        modifier
            .fillMaxWidth()
            .height(dotSize)
            .drawWithCache {
                val step = pitch.toPx()
                val count = (size.width / step).toInt().coerceAtLeast(1)
                val cy = size.height / 2f
                val centers = List(count) { Offset(it * step + step / 2f, cy) }
                val stroke = dotSize.toPx()
                // The pulse is a band, not a hard edge: dots brighten as the front reaches them and
                // fade behind it, which is what makes it read as light travelling rather than as a
                // region switching on.
                val trail = size.width * 0.22f
                val buckets = Array(LEVELS) { ArrayList<Offset>(count) }

                onDrawBehind {
                    drawPoints(
                        points = centers,
                        pointMode = PointMode.Points,
                        color = color,
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )

                    val t = progress()
                    if (t <= 0f || t >= 1f) return@onDrawBehind

                    val origin = originFraction() * size.width
                    val reach = maxOf(origin, size.width - origin)
                    // Overshoot by the trail so the band leaves the screen entirely rather than
                    // stranding a lit clump at the ends when the animation finishes.
                    val front = t * (reach + trail)

                    buckets.forEach { it.clear() }
                    centers.forEach { p ->
                        val age = front - kotlin.math.abs(p.x - origin)
                        if (age < 0f || age > trail) return@forEach
                        val intensity = 1f - age / trail
                        buckets[(intensity * LEVELS).toInt().coerceIn(0, LEVELS - 1)].add(p)
                    }
                    buckets.forEachIndexed { level, points ->
                        if (points.isEmpty()) return@forEachIndexed
                        drawPoints(
                            points = points,
                            pointMode = PointMode.Points,
                            color = lerp(color, litColor, (level + 1f) / LEVELS),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
    )
}

/**
 * An icon rendered as a tiny glyph matrix.
 *
 * [pattern] is a square grid, row-major, whitespace ignored so it can be written as one string per
 * row in source. `.` is an unlit cell, `#` is full brightness, and `1`–`8` are the intermediate
 * rungs of [Ink.ramp] — the same eight the panel has, so an icon can carry a gradient without
 * inventing a shade the hardware could not show.
 *
 * Five by five is the working size. Below that a shape stops being legible; above it the icon
 * starts competing with the real panel preview for attention.
 */
@Composable
internal fun DotGlyph(
    pattern: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    highlight: Color = Ink.ramp[7],
    /** Per-cell phase digits from [DotGlyphSpec.traces]; null draws the glyph at rest. */
    trace: String? = null,
    /** 0..1 once per activation. Read in the draw block, so tracing never recomposes the bar. */
    progress: () -> Float = { 0f },
) {
    Spacer(
        modifier
            .aspectRatio(1f)
            .drawWithCache {
                val cells = pattern.filterNot(Char::isWhitespace)
                val grid = sqrt(cells.length.toFloat()).roundToInt().coerceAtLeast(1)
                val cell = size.width / grid
                val stroke = cell * 0.68f

                // Bucketed once, at cache time: an icon's pattern never changes while it is on
                // screen, so there is nothing to recompute per frame.
                val buckets = Array(LEVELS) { ArrayList<Offset>() }
                cells.forEachIndexed { i, char ->
                    val level = when (char) {
                        '.' -> 0
                        '#' -> LEVELS
                        in '1'..'8' -> char - '0'
                        else -> 0
                    }
                    if (level == 0) return@forEachIndexed
                    val x = i % grid
                    val y = i / grid
                    buckets[level - 1].add(Offset(x * cell + cell / 2f, y * cell + cell / 2f))
                }
                // Phase per cell, and the reusable band the wavefront lights as it passes.
                val phases = trace?.filterNot(Char::isWhitespace)
                val maxPhase = phases?.filter { it.isDigit() }?.maxOfOrNull { it - '0' } ?: 0
                val lit = ArrayList<Offset>(cells.length)

                onDrawBehind {
                    buckets.forEachIndexed { level, points ->
                        if (points.isEmpty()) return@forEachIndexed
                        drawPoints(
                            points = points,
                            pointMode = PointMode.Points,
                            color = color.copy(
                                alpha = color.alpha * (level + 1f) / LEVELS
                            ),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }

                    if (phases == null) return@onDrawBehind
                    val t = progress()
                    if (t <= 0f || t >= 1f) return@onDrawBehind

                    // One phase of trail, so a cell glows briefly after the front passes rather
                    // than blinking — a hard on/off front reads as flicker at this size.
                    val trail = 1.2f
                    val front = t * (maxPhase + trail)

                    lit.clear()
                    phases.forEachIndexed { i, ch ->
                        if (!ch.isDigit()) return@forEachIndexed
                        val age = front - (ch - '0')
                        if (age < 0f || age > trail) return@forEachIndexed
                        val x = i % grid
                        val y = i / grid
                        lit.add(Offset(x * cell + cell / 2f, y * cell + cell / 2f))
                    }
                    if (lit.isEmpty()) return@onDrawBehind
                    drawPoints(
                        points = lit,
                        pointMode = PointMode.Points,
                        color = highlight,
                        strokeWidth = stroke * 1.15f,
                        cap = StrokeCap.Round,
                    )
                }
            }
    )
}

/**
 * A run of dots that fills left-to-right with a value.
 *
 * This is the slider track and the read-out for anything scalar. Quantising a continuous value into
 * discrete dots is honest rather than lossy: every number these sliders set ends up as a cell
 * brightness or a frame delay on a grid of exactly this kind, so showing it as lit cells says what
 * the number *is* in a way a filled bar does not.
 *
 * [fraction] is a lambda so a drag invalidates only the draw phase.
 */
@Composable
internal fun DotMeter(
    fraction: () -> Float,
    modifier: Modifier = Modifier,
    litColor: Color = Ink.ramp[6],
    unlitColor: Color = Ink.unlit,
    pitch: Dp = 9.dp,
    dotSize: Dp = 4.dp,
) {
    Spacer(
        modifier
            .fillMaxWidth()
            .height(dotSize)
            .drawWithCache {
                val step = pitch.toPx()
                val count = (size.width / step).toInt().coerceAtLeast(1)
                val cy = size.height / 2f
                // Centred as a run rather than pinned left, so the track's ends sit evenly inside
                // the row whatever width it lands at.
                val inset = (size.width - count * step) / 2f
                val centers = List(count) { Offset(inset + it * step + step / 2f, cy) }
                val stroke = dotSize.toPx()

                onDrawBehind {
                    drawPoints(
                        points = centers,
                        pointMode = PointMode.Points,
                        color = unlitColor,
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                    val lit = (fraction().coerceIn(0f, 1f) * count).roundToInt()
                    if (lit <= 0) return@onDrawBehind
                    drawPoints(
                        points = centers.subList(0, lit),
                        pointMode = PointMode.Points,
                        color = litColor,
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
    )
}

/**
 * The five-by-five glyphs the destination bar uses.
 *
 * Each says what its screen is *about* rather than borrowing a generic pictogram: the panel is a
 * lit frame, media is a stack of them, rules are two paths converging on one, and playback is a
 * brightness ramp. At this size a shape has to be readable from its silhouette alone, so all four
 * are built from full-brightness cells except the ramp, which is the one place a gradient carries
 * the meaning.
 */
/**
 * A nav glyph: the shape, and the ways light can travel through it.
 *
 * [traces] give each cell a *phase* — a digit saying when the wavefront reaches it — with `.` for
 * cells the light skips. More than one trace means the glyph animates differently each time, which
 * is the whole point for a fork: the light should pick a branch, and picking the same branch every
 * time would make it decoration rather than a fork.
 */
internal class DotGlyphSpec(val pattern: String, val traces: List<String>)

/**
 * The five-by-five glyphs the destination bar uses.
 *
 * Each says what its screen is *about* rather than borrowing a generic pictogram, and each lights
 * in a way that says the same thing again: the stack fills along its own diagonal, the faders run
 * left to right, and the fork lights from its stem and takes one branch.
 */
internal object DotGlyphs {

    /**
     * Two overlapping frames: a stack of things to play.
     *
     * The cell at row 2, column 4 is load-bearing. Without it the glyph is 180-degree rotationally
     * symmetric everywhere *except* that one point, and the eye reads a near-symmetric shape with a
     * single gap as a rendering fault rather than as a design.
     */
    val MEDIA = DotGlyphSpec(
        pattern =
            ".####" +
            ".#..#" +
            "#####" +
            "#..#." +
            "####.",
        traces = listOf(
            // Fills along the stack's own offset, bottom-left to top-right.
            ".2334" +
            ".2..3" +
            "11223" +
            "0..2." +
            "0011."
        ),
    )

    /** Two paths converging on one: what decides when it plays. */
    val RULES = DotGlyphSpec(
        pattern =
            "#...#" +
            "#...#" +
            ".#.#." +
            "..#.." +
            "..#..",
        traces = listOf(
            // Up the stem, then left.
            "4...." +
            "3...." +
            ".2..." +
            "..1.." +
            "..0..",
            // Up the stem, then right.
            "....4" +
            "....3" +
            "...2." +
            "..1.." +
            "..0..",
        ),
    )

    /**
     * Three faders, each with its knob somewhere different.
     *
     * The dim cells are the travel and the bright one is the setting — the same lit-against-unlit
     * reading the sliders themselves use, so the icon is a small picture of what the screen holds.
     */
    val SETUP = DotGlyphSpec(
        pattern =
            "28222" +
            "....." +
            "22282" +
            "....." +
            "22822",
        traces = listOf(
            // Light runs along all three tracks at once, the way a value is set.
            "01234" +
            "....." +
            "01234" +
            "....." +
            "01234"
        ),
    )
}
