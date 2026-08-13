package dev.glyphifier.app.ui.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/**
 * A switch with its explanation behind the row's "i".
 *
 * Neither overload takes a `modifier`, and that is deliberate rather than an oversight. A setting
 * row is always the full width of the panel it sits in — that alignment is what lets the badges
 * form a single column down the screen — so there is nothing for a caller to decide. Keeping
 * `onCheckedChange` in last position also means both the trailing-lambda and the plain
 * method-reference call styles work, which is how the twenty-odd call sites are actually written.
 */
@Composable
internal fun ToggleRow(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) = DescribedSetting(
    label = label,
    description = description,
    trailing = {
        GlyphSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            // The label is a sibling `Text`, so without this the switch has no accessible name —
            // a screen reader reads out "switch, on" with no indication of what it switches. It is
            // also what lets a test address the control rather than the words next to it.
            modifier = Modifier.semantics { contentDescription = label },
        )
    },
)

/** A switch with nothing to explain. */
@Composable
internal fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        GlyphSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.semantics { contentDescription = label },
        )
        // Holds the badge column open so a row without an explanation still lines up with the rows
        // around it. Two overloads that indent differently is what made the first pass look untidy.
        Box(Modifier.size(BADGE_TOUCH_SIZE))
    }
}

/**
 * A labelled setting whose explanation is hidden behind an "i" at the row's trailing edge.
 *
 * Every setting used to carry its paragraph underneath. That is worth reading once and is scenery
 * afterwards — on the Playback screen it pushed the controls themselves off the screen. One wrapper
 * rather than a variant per control, so the badge lands in the same column on every row.
 *
 * [trailing] is whatever sits on the right of the label — a switch, a slider's value. [content] is
 * anything below it, like the slider or a row of choices.
 *
 * The expanded flag is `rememberSaveable` and still not hoisted. Not hoisted because it is
 * throwaway view state nothing outside the row cares about; saveable because losing it on a
 * rotation means the paragraph you were halfway through reading vanishes, which is the one moment
 * it is not throwaway.
 */
@Composable
internal fun DescribedSetting(
    label: String,
    description: String,
    modifier: Modifier = Modifier,
    labelStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    trailing: @Composable () -> Unit = {},
    content: @Composable () -> Unit = {},
) {
    var expanded by rememberSaveable(label) { mutableStateOf(false) }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = labelStyle, modifier = Modifier.weight(1f))
            trailing()
            InfoBadge(expanded = expanded, label = label) { expanded = !expanded }
        }

        content()

        // Animated because the paragraphs here are long enough that an instant appearance shoves
        // every row below it down the screen with no indication of where the new text came from.
        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DotRule()
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // Held clear of the badge column, so the paragraph forms a measured column
                    // rather than running the full width of a panel it is subordinate to.
                    modifier = Modifier.padding(end = BADGE_TOUCH_SIZE),
                )
            }
        }
    }
}

private val BADGE_TOUCH_SIZE = 24.dp

/**
 * The "i" that reveals a setting's explanation.
 *
 * Drawn rather than imported: `material-icons` is a whole artifact for one glyph, and this app
 * already renders its own primitives. Expanding lights it instead of turning it red — it repeats on
 * every row, and at the accent colour a screenful read as a column of alerts. Lit-versus-unlit is
 * also the only state signal the panel itself has, so it is the one this interface uses too.
 */
@Composable
private fun InfoBadge(expanded: Boolean, label: String, onClick: () -> Unit) {
    val colour = if (expanded) Ink.ramp[7] else MaterialTheme.colorScheme.onSurfaceVariant
    IconButton(onClick = onClick, modifier = Modifier.size(BADGE_TOUCH_SIZE)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .border(1.dp, colour.copy(alpha = 0.6f), CircleShape)
                .semantics {
                    contentDescription =
                        if (expanded) "Hide what $label does" else "What does $label do?"
                },
        ) {
            Text("i", style = MaterialTheme.typography.labelSmall, color = colour)
        }
    }
}
