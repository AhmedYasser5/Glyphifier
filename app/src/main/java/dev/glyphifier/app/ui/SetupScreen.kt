package dev.glyphifier.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.glyphifier.app.glyph.GlyphDevice
import dev.glyphifier.app.glyph.PanelConflict
import dev.glyphifier.app.ui.design.DescribedSetting
import dev.glyphifier.app.ui.design.Panel
import dev.glyphifier.app.ui.design.PanelTone
import dev.glyphifier.app.ui.design.SectionHeading
import dev.glyphifier.app.ui.design.ScreenHeader
import dev.glyphifier.app.ui.design.SecondaryButton
import dev.glyphifier.app.ui.design.StatusLine
import dev.glyphifier.app.ui.design.ToggleRow

/**
 * Whether output can reach the hardware at all, and what to do when it cannot.
 *
 * This is the screen you visit once and then forget, which is exactly why nothing belonging to the
 * working loop lives here any more — the preview and the play button moved to Media, where the
 * things they respond to are. What is left is the standing state of the phone: is this the right
 * device, is the service bound, is anything blocking or outranking us.
 *
 * Because it is rarely opened, Media raises a banner whenever something here needs attention. A
 * blocker that only announces itself on a screen nobody visits is not announced.
 */
@Composable
internal fun SetupScreen(
    state: MainUiState,
    actions: MainActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val hasMatrix = state.device.matrixLength > 0
        ScreenHeader(
            title = "Setup",
            subtitle = when (state.device) {
                GlyphDevice.Kind.PHONE_3, GlyphDevice.Kind.PHONE_4A_PRO ->
                    "Nothing ${state.device.label}"
                // Named separately from "unsupported" because it is the case most likely to be
                // read as the app being broken: this *is* a Nothing phone, the Glyph Interface
                // does work, and none of it is a matrix we can draw on.
                GlyphDevice.Kind.GLYPH_STRIPS ->
                    "This phone's Glyph Interface is light strips, not a matrix"
                GlyphDevice.Kind.UNSUPPORTED ->
                    "No Glyph Matrix — nothing here will light up"
            },
        )

        Panel(title = "Output") {
            StatusLine(
                label = "Device",
                value = state.device.label,
                lit = hasMatrix,
            )
            if (hasMatrix) {
                StatusLine(
                    label = "Panel",
                    value = "${state.device.matrixLength} × ${state.device.matrixLength}",
                    lit = true,
                )
            }
            StatusLine(
                label = "Service",
                value = when {
                    !state.glyphEnabled -> "Released"
                    state.isConnected -> "Connected"
                    else -> "Not connected"
                },
                lit = state.glyphEnabled && state.isConnected,
            )

            ToggleRow(
                "Glyph Matrix",
                if (state.glyphEnabled) {
                    "Off releases the connection to Nothing's Glyph service and stops this app " +
                        "lighting the panel at all — rules, tests and the Glyph Toy included, and " +
                        "whatever is playing right now."
                } else {
                    "Off. Nothing in this app will light the panel, including your call rules."
                },
                state.glyphEnabled,
                actions.onGlyphEnabledChange,
            )
        }

        // Below the switch, not above it. What is *wrong* only means something once you know what
        // is on: with these at the top, the first thing on the screen was a paragraph about a
        // ringtone before you had seen whether the app was even enabled.
        if (!state.notificationAccess) {
            NotificationAccessPanel(actions.onGrantNotificationAccess)
        }

        if (!state.batteryUnrestricted) {
            BatteryExemptionPanel(actions.onRequestBatteryExemption)
        }

        if (state.conflicts.isNotEmpty()) {
            PanelConflictPanel(state.conflicts, state.rivalGlyphApps, actions.onOpenPanelSetting)
        }

        // Sits with the conflicts because it *is* one — the undetectable kind. It is deliberately
        // outside the panel above, which only renders when something is detectably wrong, and this
        // is never detectable and always true. Behind the badge like everything else, because a
        // permanent paragraph is the thing this whole pass was undoing.
        DescribedSetting(
            label = "Calls from other apps",
            labelStyle = MaterialTheme.typography.bodyMedium,
            description =
                "Any app that plays its own ringtone rather than using the phone's — WhatsApp, " +
                    "Telegram, Signal, Messenger, Teams, a work dialer, anything. The system " +
                    "lights the panel from the sound itself, so the Sound only switch does not " +
                    "reach it and neither does anything here.\n\n" +
                    "Silence the ringtone inside that app and your rule gets the panel for the " +
                    "whole call; vibration still works, and some apps let you set it per chat. " +
                    "Otherwise your glyph plays once the ringing stops.",
        )

        // The Toy's picture is a property of the phone, not of any one item, so it is set once
        // here rather than being an action attached to a row in a list you scroll past.
        SectionHeading(
            title = "Glyph Toy",
            description = "What the Toy plays once it is the selected Glyph Toy — it starts on " +
                "its own, and long-pressing the Glyph button pauses and resumes it. Choose the " +
                "Toy in Settings → Glyph Interface → Glyph Toys.",
        )
        MediaChoice(
            gifs = state.gifs,
            selectedId = state.toyGifId,
            noneLabel = "Bundled sample",
            onSelect = actions.onSetToyGif,
        )

        // The defaults live here because Media is now unambiguously the per-item screen. Two scopes
        // sharing one set of controls is what made the old "Per-item settings" switch necessary,
        // and what made it possible to edit the wrong one without noticing.
        SectionHeading(
            title = "Default look",
            description = "Used by anything that has not been tuned on the Media screen, and by " +
                "generated glyphs. Tuning one item there never changes these.",
        )
        RenderControls(
            options = state.defaultOptions,
            onChange = actions.onDefaultOptionsChange,
            ambientLux = state.ambientLux,
        )

    }
}

@Composable
private fun NotificationAccessPanel(onGrant: () -> Unit) {
    // The one genuine blocker, so it is the one panel allowed to use red — as an edge rather than
    // a filled slab, which is the whole point of the palette.
    Panel(title = "Notification access needed", tone = PanelTone.Alert) {
        Text(
            "Without it Glyphifier never sees your notifications, so no rule can fire.",
            style = MaterialTheme.typography.bodySmall,
        )
        SecondaryButton("Open settings", onClick = onGrant)
    }
}

/**
 * Asks for battery-optimisation exemption, and says what the app actually does with it.
 *
 * "Unrestricted" reads like "may run whenever it likes", so the honest reassurance matters more
 * than the ask: there is no polling and no timer here. The listener is bound by the system and
 * sleeps until a notification arrives; the only work is decoding a rule and pushing frames for a
 * few seconds. Without the exemption the phone is free to defer or freeze that, and a glyph that
 * plays a minute after the notification is worse than none.
 */
@Composable
private fun BatteryExemptionPanel(onRequest: () -> Unit) {
    Panel(title = "Let it run in the background", tone = PanelTone.Warn) {
        Text(
            "Android may delay or freeze this app while the phone is idle, which is exactly " +
                "when a glyph is worth seeing — so a rule can fire late, or not at all.",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "It costs very little. Nothing runs on a timer and nothing is polled: the app " +
                "sleeps until a notification arrives, then works for the few seconds it takes " +
                "to play. Battery saver still pauses it if you leave that setting on.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SecondaryButton("Allow unrestricted", onClick = onRequest)
    }
}

/**
 * Names whatever else on the phone is going to take the panel.
 *
 * Nothing here can be fixed from inside the app — the settings are system-owned, and there is no
 * priority API to out-rank anyone with. But finding these by hand took an evening of `logcat`, and
 * the symptom is always the same: a rule that appears to do nothing at all. Saying so plainly is
 * the entire point, so this is outlined rather than red: nothing is broken, something is just
 * louder than us.
 */
@Composable
private fun PanelConflictPanel(
    conflicts: List<PanelConflict>,
    rivals: List<String>,
    onOpenSetting: (PanelConflict) -> Unit,
) {
    Panel(title = "Something else may take the panel", tone = PanelTone.Warn) {
        conflicts.forEach { conflict ->
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(conflict.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    conflict.explanationWith(rivals),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Per conflict rather than one button for the panel, because each lands on a
                // different screen — and the notification one is four levels deep, which is
                // exactly the instruction people give up on halfway through.
                // Named, not trailing: SecondaryButton's last parameter is `enabled`, so a
                // trailing lambda binds there and fails with a type error about Boolean.
                SecondaryButton(conflict.action, onClick = { onOpenSetting(conflict) })
            }
        }
    }
}

/**
 * What the button under each conflict says. Names the destination, not the verb.
 *
 * Both sound conflicts say "Glyph Interface" because that is genuinely where they land — the
 * screens below it are unexported or permission-guarded. The label must not promise a screen the
 * button cannot reach; the explanation above it carries the remaining steps.
 */
private val PanelConflict.action: String
    get() = when (this) {
        PanelConflict.RIVAL_APP -> "Notification access"
        else -> "Glyph Interface"
    }

private val PanelConflict.title: String
    get() = when (this) {
        PanelConflict.RIVAL_APP -> "Another Glyph app can use the panel"
        PanelConflict.RINGTONE_GLYPH -> "Your ringtone carries a Glyph pattern"
        PanelConflict.NOTIFICATION_SOUND_GLYPH -> "Your notification sound carries a Glyph pattern"
    }

/**
 * What each conflict means, given the apps actually found.
 *
 * A function rather than a property because the rival case must name what it found. "Another Glyph
 * app is listening" read as an accusation about something unknown and present-tense, when what is
 * actually detected is *notification access granted* — and on the developer's own phone the app it
 * had found was Nothing's own Glyph Notification service, not a third-party rival at all.
 */
private fun PanelConflict.explanationWith(rivals: List<String>): String =
    when (this) {
        PanelConflict.RIVAL_APP -> {
            val named = when {
                rivals.isEmpty() -> "Another app"
                rivals.size == 1 -> rivals.single()
                else -> rivals.joinToString(", ")
            }
            "$named has notification access and drives the matrix through the same route this " +
                "app does. That does not mean it is doing so right now — but when it does, " +
                "whichever writes last wins, so results look random. Nothing's own Glyph " +
                "Notifications counts here too, and turning it off is a setting rather than an " +
                "uninstall."
        }

        PanelConflict.RINGTONE_GLYPH ->
            "It plays on the panel for as long as the phone rings, and it outranks this app — so " +
                "a call rule's media only appears once the ringing stops. From the button below: " +
                "Ringtones, then Sound only. That keeps the ringtone audible and only stops the " +
                "lights; you do not need to leave Generative sounds. Check any per-contact " +
                "ringtone too, since the one set on a contact is used instead of this — and this " +
                "reads your main SIM, so a second SIM with its own ringtone is not covered."

        PanelConflict.NOTIFICATION_SOUND_GLYPH ->
            "It plays on the panel alongside the sound. Same idea as the ringtone, but a separate " +
                "switch on its own screen — changing the ringtone's does nothing here. From the " +
                "button below: Notifications, then Default sound engine, then Sound only."
    }
