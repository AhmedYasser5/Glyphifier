package dev.glyphifier.app.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

/**
 * The one dialog.
 *
 * Material's `AlertDialog` brings its own container colour, its own corner radius and its own
 * button treatment, none of which match anything else here — it would be the only surface in the
 * app that did not look like [Panel]. This is a bare [Dialog] wearing the same clothes: the panel's
 * shape, its hairline edge, a [DotRule] under the title, and the app's own buttons.
 *
 * Domain-free like everything else in this package. It knows about a title, a body and two
 * actions, and nothing about what it is being used to say.
 *
 * @param confirm the primary action's label, or null for a dialog that can only be dismissed.
 */
@Composable
internal fun GlyphDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    confirm: String? = null,
    onConfirm: () -> Unit = {},
    dismissLabel: String = "Close",
) {
    Dialog(onDismissRequest = onDismiss) {
        // A Surface, not a Column with a background — and that is not decoration.
        //
        // A Dialog is its own window, outside the Surface the rest of the app is drawn in, so
        // `LocalContentColor` resets to its default of **black**. Every `Text` here that did not
        // name a colour came out black on a near-black panel and was effectively invisible; the
        // body survived only because it happened to pass `onSurfaceVariant` explicitly. Surface
        // sets the content colour for everything inside, so nothing has to remember to.
        //
        // [Panel] gets away with a plain Column because it is always drawn inside that Surface.
        // Anything in a new window cannot.
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                DotRule()
                Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Stacked, not a right-aligned row. Every button label here is uppercase monospace,
                // which is wide: "GET THE FULL VERSION" beside "CLOSE" overflowed a dialog's width
                // and it was the primary action that got clipped — the one that must never be.
                // Full-width and stacked cannot be trimmed by a longer label or another language.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (confirm != null) {
                        SecondaryButton(
                            confirm,
                            onClick = onConfirm,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    QuietButton(
                        dismissLabel,
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
