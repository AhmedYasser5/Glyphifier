package dev.glyphifier.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.glyphifier.app.gif.VideoToMatrix
import dev.glyphifier.app.ui.design.DescribedSetting
import dev.glyphifier.app.ui.design.DotRule
import dev.glyphifier.app.ui.design.Ink
import dev.glyphifier.app.ui.design.Panel
import dev.glyphifier.app.ui.design.PanelTone
import dev.glyphifier.app.ui.design.PrimaryButton
import dev.glyphifier.app.ui.design.QuietButton
import dev.glyphifier.app.ui.design.SecondaryButton
import dev.glyphifier.app.ui.design.SelectTag

/**
 * Everything about the thing you are going to put on the panel: what it is, and how it looks.
 *
 * The preview is *pinned*, and that is the whole point of this screen. These controls existed on a
 * separate screen from the preview they change, so every adjustment meant navigating away to see
 * its effect and back again to make the next one — and the library that decides *which* item you
 * are adjusting was on a third screen. Picking, seeing and tuning is one activity, so it is one
 * screen, and the thing you are judging never leaves the top of it.
 *
 * The strip under the preview is what replaced that round trip: tap an item and the preview is
 * already showing it. Import lives at the end of the same strip, because "add another" belongs
 * where "choose one" is.
 */
@Composable
internal fun MediaScreen(
    state: MainUiState,
    previewFrame: () -> IntArray?,
    actions: MainActions,
    onOpenSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selected = state.gifs.firstOrNull { it.id == state.selectedGifId }

    Column(modifier.fillMaxSize()) {
        // Pinned. Everything below this scrolls under it.
        Column(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            blockerNotice(state)?.let { notice ->
                BlockerBanner(
                    message = notice.message,
                    blocking = notice.blocking,
                    onClick = onOpenSetup,
                )
            }

            // Preview and action side by side rather than stacked. Stacked, the pinned block ran
            // to well over half the screen and left a porthole for the controls it exists to
            // support — which is the same mistake as putting them on another screen, just less
            // obvious. At this width a cell is still about 5dp, which is legible enough to judge a
            // tone curve by, and that is all this has to be.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelStage(pixels = previewFrame, modifier = Modifier.width(132.dp))
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        // A still is baked as a one-frame animation with a real 1000 ms delay, so
                        // that nothing downstream needs to know it is not a GIF — but "1 FRAMES ·
                        // 1000 MS" reports that internal choice as though the user made it.
                        if (state.frameCount == 1) {
                            "STILL"
                        } else {
                            "${state.frameCount} FRAMES · ${state.durationMs} MS"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PrimaryButton(
                        text = if (state.isPlayingOnMatrix) "Stop" else "Play",
                        onClick = actions.onTogglePlayback,
                        enabled = state.isConnected && state.frameCount > 0,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            MediaStrip(state = state, actions = actions)

            DotRule()
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 14.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Panel(title = "Supported media", tone = PanelTone.Outline) {
                DescribedSetting(
                    label = "What you can import",
                    labelStyle = MaterialTheme.typography.bodyMedium,
                    // Said "the panel is capped near that anyway", which reads as 15 being the
                    // panel's ceiling. It is not: GlyphPlayer coalesces above ~25fps, and 15 is
                    // deliberately under that so import does not decode frames the player would
                    // then throw away.
                    description =
                        "GIFs, photos and videos. A video keeps its first " +
                            "${VideoToMatrix.MAX_DURATION_MS / 1000} seconds, sampled at " +
                            "${VideoToMatrix.SAMPLE_FPS} fps \u2014 comfortably more than a 25x25 " +
                            "panel can show. Everything is converted once, on import, so playback " +
                            "never decodes.",
                )
            }

            state.message?.let { message ->
                Panel(title = "Import failed", tone = PanelTone.Alert) {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }

            if (state.gifs.isEmpty()) {
                Panel(title = "Nothing imported", tone = PanelTone.Outline) {
                    Text(
                        "The bundled sample is playing above. Import a GIF, a photo or a short " +
                            "video and it will appear in the strip.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (selected != null) {
                Panel(title = "Selected") {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            selected.name,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (state.toyGifId == selected.id) RoleTag("Toy")
                        if (state.defaultGlyphSourceId == selected.id) RoleTag("Template")
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // The way back from "this item has its own settings". Everything on this
                        // screen edits the item, so the first slider you touch forks it from the
                        // defaults — without this there would be no undoing that.
                        QuietButton(
                            "Reset to defaults",
                            onClick = actions.onResetItemOptions,
                            enabled = state.hasCustomOptions,
                        )
                        Box(Modifier.weight(1f))
                        QuietButton(
                            "Delete",
                            onClick = { actions.onDeleteGif(selected.id) },
                            destructive = true,
                        )
                    }
                }
            }

            RenderControls(
                options = state.options,
                onChange = actions.onItemOptionsChange,
                timingTitle = if (selected != null) "Timing \u2014 ${selected.name}" else "Timing",
                gainPercent = state.effectiveGainPercent,
                ambientLux = state.ambientLux,
            )

        }
    }
}

/**
 * The library, as one horizontal run.
 *
 * A row rather than the stacked cards this replaced, because the list is no longer the screen — it
 * is the selector for everything below it, and a full-width card per item pushed the controls off
 * the bottom. Import sits at the end of the same run: "add another" belongs where "choose one" is.
 */
@Composable
private fun MediaStrip(
    state: MainUiState,
    actions: MainActions,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(vertical = 2.dp),
    ) {
        items(state.gifs, key = { it.id }) { gif ->
            SelectTag(
                label = gif.name,
                selected = state.selectedGifId == gif.id,
                onClick = { actions.onSelectGif(gif.id) },
            )
        }
        item {
            SecondaryButton(
                text = if (state.isImporting) "Loading…" else "+ Import",
                onClick = actions.onPickGif,
                enabled = !state.isImporting,
            )
        }
    }
}

/**
 * Says that something is stopping output, on the screen you are actually looking at.
 *
 * Setup is a screen you visit once, so a blocker that only lives there is a blocker nobody sees.
 * This is the compromise: the detail and the fix stay on Setup, and the fact that there *is* one
 * follows you to the screen where you are trying to make something play.
 */
/**
 * [blocking] is what decides whether this gets the accent.
 *
 * Only one of the three things this can report actually stops the app working, and painting all of
 * them red spends the loudest thing in the palette on "something else *may* take the panel" —
 * which is advisory, and true on a perfectly healthy phone. A red border across the top of the main
 * screen for that is the visual equivalent of crying wolf, and it makes the case that matters
 * indistinguishable from the case that does not.
 */
@Composable
private fun BlockerBanner(message: String, blocking: Boolean, onClick: () -> Unit) {
    val shape = MaterialTheme.shapes.small
    // Red stops you, amber tells you. Both were needed: drawn in the neutral grey, an advisory
    // read as ordinary text nobody had to act on, and drawn in red it read as breakage.
    val tint = if (blocking) MaterialTheme.colorScheme.primary else Ink.warn
    val edge = tint

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, edge, shape)
            .clickable(onClick = onClick, role = Role.Button)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            modifier = Modifier.weight(1f),
        )
        Text("SETUP ›", style = MaterialTheme.typography.labelSmall, color = tint)
    }
}

private data class BlockerNotice(val message: String, val blocking: Boolean)

/**
 * The one thing most worth saying, or nothing.
 *
 * Ordered by how completely each stops the app working: without notification access no rule can
 * ever fire, a battery restriction only delays them, and a conflict merely means something else may
 * win the panel. Showing all three at once would turn a banner into a second screen.
 */
private fun blockerNotice(state: MainUiState): BlockerNotice? = when {
    // First, because it is the most complete blocker there is: with this off nothing lights at
    // all — no rule, no Toy, and not the Play button either. Play is already disabled in that
    // state, since the binding is dropped and `isConnected` goes false, but a greyed-out button
    // with nothing saying why reads as the app being broken. This is the sentence it was missing.
    !state.glyphEnabled ->
        BlockerNotice("Glyph Matrix is off", blocking = true)
    !state.notificationAccess ->
        BlockerNotice("Notification access needed", blocking = true)
    !state.batteryUnrestricted ->
        BlockerNotice("Rules may be delayed in the background", blocking = false)
    state.conflicts.isNotEmpty() ->
        BlockerNotice("Something else may take the panel", blocking = false)
    else -> null
}

/** A mark saying what an item is being used for. Never a control — the buttons below are. */
@Composable
private fun RoleTag(label: String) {
    Box(
        Modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = Ink.ramp[5],
        )
    }
}
