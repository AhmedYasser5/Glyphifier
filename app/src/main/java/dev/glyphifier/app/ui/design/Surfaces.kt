package dev.glyphifier.app.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** How much red a panel is allowed. */
internal enum class PanelTone {
    /** The default. A filled step up from the background with a hairline edge. */
    Surface,

    /** Advisory. Transparent, hairline edge — present but not claiming to be a problem. */
    Outline,

    /**
     * Something you should know about but can still work around: amber edge and amber marker.
     *
     * Distinct from [Alert] because "another app may take the panel" and "no notification access"
     * are not the same news, and drawing both in red taught people to ignore the colour.
     */
    Warn,

    /** A genuine blocker. The only panel that gets the accent, and only as an edge. */
    Alert,
}

/**
 * The app's one container.
 *
 * It replaces a mix of filled `Card` and three differently-bordered `OutlinedCard`s that had each
 * been reached for ad hoc, so the same visual weight was meaning different things on different
 * screens. One container with a [tone] makes the hierarchy legible: a filled panel is content, an
 * outlined one is a note, and a red-edged one is something you cannot proceed past.
 *
 * [title] is a `String` rather than a slot on purpose. It is a design-system primitive whose job is
 * that every section marker in the app is set identically — uppercase, monospace, followed by the
 * dot rule that runs out to the panel edge. Handing callers a composable slot invites exactly the
 * drift this replaces. [trailing] *is* a slot, because what sits opposite the marker genuinely
 * varies: a value, a switch, a button.
 */
@Composable
internal fun Panel(
    modifier: Modifier = Modifier,
    title: String? = null,
    tone: PanelTone = PanelTone.Surface,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    val edge = when (tone) {
        PanelTone.Alert -> MaterialTheme.colorScheme.primary
        PanelTone.Warn -> Ink.warn
        else -> MaterialTheme.colorScheme.outline
    }
    val fill = when (tone) {
        PanelTone.Surface -> MaterialTheme.colorScheme.surface
        else -> Color.Transparent
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill)
            .border(1.dp, edge, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) {
            PanelHeader(
                title = title,
                color = when (tone) {
                    PanelTone.Alert -> MaterialTheme.colorScheme.primary
                    PanelTone.Warn -> Ink.warn
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                trailing = trailing,
            )
        }
        content()
    }
}

/**
 * A section marker: the label, then dots out to the edge.
 *
 * The rule is not decoration — it is what makes an untitled row underneath read as belonging to the
 * marker above it rather than floating. Running it to the panel edge rather than boxing the label
 * keeps the eye moving along the row instead of stopping at a border.
 */
@Composable
private fun PanelHeader(
    title: String,
    color: Color,
    trailing: (@Composable () -> Unit)?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        DotRule(Modifier.weight(1f))
        if (trailing != null) trailing()
    }
}

/**
 * A screen's title, and whatever action belongs to the screen as a whole.
 *
 * Set in the sans face at headline size while every marker below it is monospace, so the two levels
 * never compete: one says where you are, the rest say what things are called.
 */
@Composable
internal fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailing != null) trailing()
    }
}

/**
 * A heading for a group of panels, one level above [Panel]'s marker.
 *
 * Set in the sans face like [ScreenHeader] rather than the monospace marker a panel uses, because
 * it is naming a *section of the screen* rather than a box — and the two need to be tellable apart
 * or the hierarchy flattens. Setup has two of these; they must look identical, which is why this
 * exists rather than each one hand-rolling a Text pair.
 */
@Composable
internal fun SectionHeading(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * One cell, lit or not, standing in for a live state.
 *
 * The same primitive the panel is made of, at the size it appears there — so "connected" is shown
 * with the app's own vocabulary rather than a green tick borrowed from somewhere else. Colour is
 * never the signal here; brightness is, exactly as it is on the hardware.
 */
@Composable
internal fun StatusDot(lit: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(if (lit) Ink.ramp[7] else Ink.unlit)
    )
}

/**
 * A [ReadOut] whose value is also a live state.
 *
 * The dot carries the state and the words name it, so the row survives being read at a glance or
 * read properly — and neither reading depends on telling two colours apart.
 */
@Composable
internal fun StatusLine(
    label: String,
    value: String,
    lit: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DotRule(Modifier.weight(1f))
        StatusDot(lit)
        Text(
            value.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = if (lit) Ink.ramp[7] else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A label with its value on the right, both in the monospace utility face. */
@Composable
internal fun ReadOut(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DotRule(Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelSmall, color = valueColor)
    }
}
