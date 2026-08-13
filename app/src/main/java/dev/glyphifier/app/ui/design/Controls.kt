package dev.glyphifier.app.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * A switch that lights rather than colours.
 *
 * Material's default paints the track with the accent when it is on, which would have put red on
 * roughly twenty rows and left nothing for the things red is meant to mean. Lit-versus-unlit is
 * also the metaphor the whole app runs on: a cell is on or off, and brightness is the only signal
 * the hardware has. So an enabled switch is a lit track with a dark thumb — the same reading as a
 * lit cell — and the accent stays reserved for actions and blockers.
 */
@Composable
internal fun GlyphSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = MaterialTheme.colorScheme.background,
            checkedTrackColor = Ink.ramp[7],
            checkedBorderColor = Ink.ramp[7],
            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            uncheckedBorderColor = MaterialTheme.colorScheme.outline,
        ),
    )
}

/**
 * A slider whose track is the panel.
 *
 * Every value these set becomes a cell brightness or a frame delay on a 25x25 grid of round dots,
 * so the track is a run of the same dots filling left to right. It is the one real risk in this
 * design and it earns its place twice: it says what the number *is* rather than abstracting it into
 * a bar, and it quantises the read-out so a drag reads as steps rather than a continuous smear —
 * which is what the value does downstream anyway.
 *
 * Material's [Slider] still owns the gesture, the keyboard handling and the accessibility
 * semantics; only `track` and `thumb` are replaced. Rolling the whole control by hand would have
 * meant re-implementing all three, and the first thing to break would have been the part nobody
 * sees. The track is inset by half the thumb so the lit run spans exactly the thumb's travel,
 * rather than the two disagreeing by a few dp at the ends.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DotSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val litColor = if (enabled) Ink.ramp[6] else Ink.ramp[2]
    val thumbColor = if (enabled) Ink.ramp[7] else Ink.ramp[3]

    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        track = { sliderState ->
            DotMeter(
                // Read inside the draw block: a drag then invalidates draw, not composition.
                fraction = { (sliderState.value - valueRange.start) / span },
                modifier = Modifier.padding(horizontal = THUMB_SIZE / 2),
                litColor = litColor,
            )
        },
        thumb = {
            Box(
                Modifier
                    .size(THUMB_SIZE)
                    .clip(CircleShape)
                    .background(thumbColor)
            )
        },
    )
}

private val THUMB_SIZE = 12.dp

/**
 * A row of mutually exclusive options.
 *
 * This replaces loose rows of `FilterChip`, which look like independent toggles: three chips side
 * by side say "pick any", and every one of these settings is "pick exactly one". Butting the
 * segments together with a hairline gap between them says it structurally, before the user has to
 * work it out by tapping.
 */
@Composable
internal fun ChoiceRow(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.small
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(shape)
            // The container's own colour shows through the 1dp gaps, so the separators come for
            // free rather than being a second kind of divider.
            .background(MaterialTheme.colorScheme.outline)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        content = content,
    )
}

/**
 * One segment of a [ChoiceRow]. Equal width, so the row reads as a single control.
 *
 * Deliberately has no `modifier` parameter. A segment is not something a caller positions — it is
 * always an equal share of the row it is inside, and that is the whole reason the row reads as one
 * control rather than three buttons. Leaving the parameter off also keeps `onClick` last, so every
 * call site can use the trailing-lambda form.
 */
@Composable
internal fun RowScope.Choice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .background(
                if (selected) MaterialTheme.colorScheme.surfaceVariant
                else MaterialTheme.colorScheme.surface
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.uppercase(),
            // Two lines, tighter tracking, and no ellipsis. A segment label is a fixed phrase the
            // caller cannot shorten at the call site, and clipping one silently is worse than
            // wrapping it: "WHILE IT LASTS" had been rendering as "WHILE IT" for as long as the
            // row has existed, which reads as a different option rather than a truncated one.
            style = MaterialTheme.typography.labelSmall.copy(
                lineHeight = 13.sp,
                letterSpacing = 0.03.em,
            ),
            color = if (selected) Ink.ramp[7] else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/**
 * A standalone selectable label, for lists where any number may be on.
 *
 * Distinct from [Choice] on purpose: these are free-standing and rounded away from their
 * neighbours, so "pick any" and "pick one" never look the same. Material's `FilterChip` grew a
 * leading tick when selected, which at this density read as a second control inside the first.
 */
@Composable
internal fun SelectTag(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.small
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent
            )
            .border(
                width = 1.dp,
                color = if (selected) Ink.ramp[4] else MaterialTheme.colorScheme.outline,
                shape = shape,
            )
            .selectable(selected = selected, role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) Ink.ramp[7] else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/*
 * Three buttons, one shape each, so a screen cannot invent a fourth weight.
 *
 * They take a `String` rather than a content slot deliberately: their whole reason to exist is that
 * every primary action in the app is set identically. Material's own button shape is a full pill,
 * which is not reachable through `Shapes`, so the radius has to be passed here — which is the other
 * reason these are wrappers rather than call-site arguments repeated eight times.
 */

/** The one action a screen is *for*. At most one per screen. */
@Composable
internal fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(46.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Text(text.uppercase())
    }
}

/** Everything else that is still a real action. */
@Composable
internal fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(42.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Text(text.uppercase())
    }
}

/**
 * The one text field.
 *
 * Material's default draws a filled box with a coloured underline; outlined with a hairline edge
 * matches every other surface in the app, and the focused edge lights rather than turning red so
 * typing in a box is not styled like an error. Its label rides the border in the same monospace
 * marker face the panels use, which is what stops a form of these looking like a different app
 * from the screens around it.
 */
@Composable
internal fun GlyphTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        singleLine = true,
        isError = isError,
        supportingText = supportingText?.let { { Text(it, style = MaterialTheme.typography.labelSmall) } },
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        shape = MaterialTheme.shapes.small,
        textStyle = MaterialTheme.typography.bodyMedium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Ink.ramp[4],
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedLabelColor = Ink.ramp[6],
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            cursorColor = MaterialTheme.colorScheme.primary,
        ),
    )
}

/** Inline actions that sit inside a row of content and must not out-weigh it. */
@Composable
internal fun QuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    // Outlined, not bare text. It was a TextButton, which on a dark surface gave "ADD",
    // "REMOVE" and "PICK FROM CONTACTS" nothing to distinguish them from a label — uppercase
    // monospace is the same treatment the read-outs use, so the only cue was that they happened
    // to be tappable. The border is dimmer than [SecondaryButton]'s so the three levels still
    // read in order: filled red, outlined, hairline outlined.
    val edge = if (destructive) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
    }
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 38.dp),
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        contentPadding = ButtonDefaults.TextButtonContentPadding,
        border = BorderStroke(1.dp, edge),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = if (destructive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        ),
    ) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelSmall)
    }
}
