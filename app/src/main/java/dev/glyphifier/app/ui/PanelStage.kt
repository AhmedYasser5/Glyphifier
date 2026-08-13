package dev.glyphifier.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.glyphifier.app.gif.Matrix
import dev.glyphifier.app.ui.design.MatrixStage

/**
 * The seam between the generic dot-panel component and this app's actual panel.
 *
 * `ui.design` is written to know nothing about Glyphifier — no domain imports at all — so that it
 * can be lifted into a module more than one app compiles against. That means the panel's geometry
 * has to be handed to it, and this is the single place that does the handing. Every screen calls
 * this rather than [MatrixStage] directly, so if the grid is ever anything but 25x25 there is one
 * line to change instead of four call sites to find.
 */
@Composable
internal fun PanelStage(
    pixels: () -> IntArray?,
    modifier: Modifier = Modifier,
    caption: String? = null,
) {
    MatrixStage(
        pixels = pixels,
        columns = Matrix.WIDTH,
        rows = Matrix.HEIGHT,
        modifier = modifier,
        caption = caption,
    )
}
