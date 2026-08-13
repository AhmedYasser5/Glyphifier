package dev.glyphifier.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.glyphifier.app.gif.GifEntry
import dev.glyphifier.app.ui.design.SelectTag

/**
 * Pick one imported item, or none.
 *
 * Two settings need exactly this — the Glyph Toy's picture on Setup, and the source the generated
 * glyphs are built from on Rules — and both used to be expressed as an *action on an item* over on
 * the Media screen ("Use as toy", "Use as source"). That was backwards twice over: it put a
 * setting's control somewhere other than the setting, and it meant the only way to see what was
 * currently chosen was to scan a list for a tick.
 *
 * [noneLabel] is a real option rather than an absence, because "no source" and "the bundled sample"
 * are both meaningful choices that need to be selectable, not just escapable.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MediaChoice(
    gifs: List<GifEntry>,
    selectedId: String?,
    noneLabel: String,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SelectTag(
            label = noneLabel,
            selected = selectedId == null,
            onClick = { onSelect(null) },
        )
        gifs.forEach { gif ->
            SelectTag(
                label = gif.name,
                selected = selectedId == gif.id,
                onClick = { onSelect(gif.id) },
            )
        }
    }

    if (gifs.isEmpty()) {
        Text(
            "Nothing imported yet — add something on the Media screen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
