package dev.glyphifier.app.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The panel, mounted.
 *
 * [MatrixPreview] draws the cells and nothing else — deliberately, since its whole design is about
 * costing as little per frame as possible. The bezel, the caption and the black field it sits on
 * are this composable's job, so the two call sites stop repeating a four-modifier chain that had
 * already drifted apart between them (12dp radius and 8dp padding on one, 12dp and 6dp on the
 * other).
 *
 * Black rather than the app background: the panel's unlit state *is* black, and the surround has to
 * be the same or the preview reads as a picture of a panel rather than the panel.
 *
 * [pixels] stays a lambda all the way down. Taking an `IntArray` here would recompose this whole
 * subtree on every frame and undo the reason [MatrixPreview] is written the way it is.
 */
@Composable
internal fun MatrixStage(
    pixels: () -> IntArray?,
    columns: Int,
    rows: Int,
    modifier: Modifier = Modifier,
    caption: String? = null,
) {
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Color.Black)
                .border(1.dp, MaterialTheme.colorScheme.outline, shape)
                .padding(10.dp)
        ) {
            MatrixPreview(
                pixels = pixels,
                columns = columns,
                rows = rows,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (caption != null) {
            Text(
                caption.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
