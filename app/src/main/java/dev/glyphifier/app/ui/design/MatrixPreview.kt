package dev.glyphifier.app.ui.design

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap

/** Brightness levels the lit cells are grouped into. */
private const val BUCKETS = 8

/**
 * On-screen mirror of a dot panel, so media can be judged without the hardware to hand.
 * Draws the exact IntArray that gets pushed to the SDK.
 *
 * [columns] and [rows] are parameters rather than the panel's own constants so that nothing in this
 * package depends on the app's domain. Everything here is meant to lift into a shared design module
 * that more than one app compiles against, and a single import of a geometry constant is all it
 * takes to stop that being true. `dev.glyphifier.app.ui.PanelStage` is the seam that binds it back
 * to `Matrix`.
 *
 * Written for cost, because an animating preview used to dominate the app's CPU:
 *
 * - `pixels` is a lambda read inside the draw block, so a new frame invalidates only the draw
 *   phase. Passing the array as a parameter recomposed the whole screen every frame.
 * - Cell centres are computed in [drawWithCache], so they are rebuilt on resize, not per frame.
 * - Cells are drawn with [PointMode.Points] batched into [BUCKETS] brightness groups — about
 *   nine draw calls per frame instead of one per cell, which was 1250.
 */
@Composable
fun MatrixPreview(
    pixels: () -> IntArray?,
    columns: Int,
    rows: Int,
    modifier: Modifier = Modifier,
    ledColor: Color = Color.White,
) {
    Spacer(
        modifier
            .aspectRatio(columns.toFloat() / rows.toFloat())
            .drawWithCache {
                val cellCount = columns * rows
                val cell = size.width / columns
                val radius = cell * 0.38f
                val centers = List(cellCount) { i ->
                    val x = i % columns
                    val y = i / columns
                    Offset(x * cell + cell / 2f, y * cell + cell / 2f)
                }
                val unlit = Color.White.copy(alpha = 0.06f)
                // Reused across frames so drawing allocates nothing steady-state.
                val buckets = Array(BUCKETS) { ArrayList<Offset>(cellCount / 4) }

                onDrawBehind {
                    drawPoints(
                        points = centers,
                        pointMode = PointMode.Points,
                        color = unlit,
                        strokeWidth = radius * 2,
                        cap = StrokeCap.Round,
                    )

                    val frame = pixels() ?: return@onDrawBehind
                    buckets.forEach { it.clear() }
                    for (i in 0 until minOf(frame.size, cellCount)) {
                        val value = frame[i]
                        if (value <= 0) continue
                        buckets[(value * BUCKETS - 1) / 256].add(centers[i])
                    }
                    buckets.forEachIndexed { level, points ->
                        if (points.isEmpty()) return@forEachIndexed
                        drawPoints(
                            points = points,
                            pointMode = PointMode.Points,
                            color = ledColor.copy(alpha = (level + 1f) / BUCKETS),
                            strokeWidth = radius * 2,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
    )
}
