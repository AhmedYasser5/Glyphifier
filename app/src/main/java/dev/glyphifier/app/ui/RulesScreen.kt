package dev.glyphifier.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.glyphifier.app.rules.AppInfo
import dev.glyphifier.app.rules.PlaybackDuration
import dev.glyphifier.app.rules.Rule
import dev.glyphifier.app.rules.Trigger
import dev.glyphifier.app.ui.design.DescribedSetting
import dev.glyphifier.app.ui.design.DotRule
import dev.glyphifier.app.ui.design.GlyphSwitch
import dev.glyphifier.app.ui.design.Panel
import dev.glyphifier.app.ui.design.PanelTone
import dev.glyphifier.app.ui.design.QuietButton
import dev.glyphifier.app.ui.design.ScreenHeader
import dev.glyphifier.app.ui.design.SecondaryButton
import dev.glyphifier.app.ui.design.ToggleRow

/**
 * Every rule, read top to bottom as one decision table.
 *
 * The screen now ends where the matching does. Rules are matched by specificity rather than list
 * order, and the last thing tried is the generated default for anything nothing caught — which used
 * to live on the other tab, four cards away from the rules it is the fallback for. Putting it here,
 * last, titled "Everything else", makes the page say what the matcher does. The behaviour switches
 * moved up for the same reason: "no rule fires at all" belongs above the rules, not on a different
 * screen from them.
 */
@Composable
internal fun RulesScreen(
    state: MainUiState,
    rulesState: RulesUiState,
    actions: MainActions,
    ruleActions: RulesActions,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 12.dp,
            bottom = 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            ScreenHeader(
                title = "Rules",
                subtitle = "The most specific match wins, whatever the order here.",
                trailing = { SecondaryButton("Add rule", onClick = ruleActions.onAdd) },
            )
        }

        item {
            Panel(title = "When rules may fire") {
                ToggleRow(
                    "Enabled",
                    "Turn this off and no rule fires — anything already playing stops too. " +
                        "Narrower than the Glyph Matrix switch in Setup, which gives " +
                        "up the panel entirely.",
                    state.rulesEnabled,
                    actions.onRulesEnabledChange,
                )

                ToggleRow(
                    "Screen off only",
                    "The matrix is on the back of the phone, so it is only worth animating " +
                        "when you are not looking at the screen. Calls are always shown — a " +
                        "ringing call turns the screen on, so this setting would otherwise " +
                        "silence them.",
                    state.screenOffOnly,
                    actions.onScreenOffOnlyChange,
                )

                ToggleRow(
                    "Battery saver",
                    "On: while Android's battery saver is active, no rule fires — calls " +
                        "included — until you come off it.\n\n" +
                        "It follows a decision you have already made rather than adding a " +
                        "threshold of its own. Android defers background work in that mode " +
                        "anyway, so a glyph would often arrive late or not at all; stopping is " +
                        "more predictable than firing unreliably. Turn it off if you would " +
                        "rather have glyphs whatever the battery is doing.",
                    state.pauseInBatterySaver,
                    actions.onPauseInBatterySaverChange,
                )
            }
        }

        if (rulesState.rules.isEmpty()) {
            item {
                Panel(title = "No rules yet", tone = PanelTone.Outline) {
                    Text(
                        "Add one to play something on the panel when a call comes in, or when an " +
                            "app notifies you.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        items(rulesState.rules, key = { it.id }) { rule ->
            RuleRow(
                rule = rule,
                gifName = rulesState.gifs.firstOrNull { it.id == rule.gifId }?.name
                    ?: "Bundled sample",
                apps = rulesState.apps,
                isTesting = rulesState.testingRuleId == rule.id,
                onEdit = { ruleActions.onEdit(rule) },
                onDelete = { ruleActions.onDelete(rule.id) },
                onToggle = { ruleActions.onToggle(rule.id, it) },
                onTest = { ruleActions.onTest(rule) },
                onStopTest = ruleActions.onStopTest,
            )
        }

        rulesState.message?.let { message ->
            item {
                Panel(title = "Not saved", tone = PanelTone.Alert) {
                    Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item { DefaultGlyphPanel(state, actions) }
    }
}

/**
 * One rule, as a row of its own facts.
 *
 * Trigger and media are set as read-outs rather than sentences in the body face: they are the two
 * things you scan a list of rules for, and lining their values up in one column means comparing
 * eight rules is one downward glance instead of eight sentences to parse.
 */
@Composable
private fun RuleRow(
    rule: Rule,
    gifName: String,
    apps: List<AppInfo>,
    isTesting: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onTest: () -> Unit,
    onStopTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                rule.name,
                style = MaterialTheme.typography.titleMedium,
                color = if (rule.enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f),
            )
            GlyphSwitch(checked = rule.enabled, onCheckedChange = onToggle)
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FactLine("When", describeTrigger(rule.trigger, apps))
            FactLine("Show", "$gifName · ${describeDuration(rule.duration)}")
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isTesting) {
                QuietButton("Stop test", onClick = onStopTest)
            } else {
                QuietButton("Test", onClick = onTest)
            }
            QuietButton("Edit", onClick = onEdit)
            Box(Modifier.weight(1f))
            QuietButton("Delete", onClick = onDelete, destructive = true)
        }
    }
}

/**
 * A fixed-width marker and the fact it names.
 *
 * The marker column is a fixed width rather than wrapped to its text so both lines start at the
 * same x, which is what lets a list of rules be compared by running your eye down one column. The
 * value stays in the body face — these are sentences, and monospace at label size makes a wrapped
 * sentence hard work for no gain.
 */
@Composable
private fun FactLine(marker: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            marker.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(46.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * What plays when nothing above matched.
 *
 * Its own panel rather than more rows under the behaviour switches: that panel was already three
 * toggles deep, and this is five controls about one idea. Scoping came from the feature being
 * all-or-nothing — on meant every notification from every app lit the panel.
 */
@Composable
private fun DefaultGlyphPanel(state: MainUiState, actions: MainActions) {
    val scope = state.defaultGlyphScope

    Panel(title = "Everything else") {
        Text(
            // "glyph", not "pattern": with a Template set these are variations of your own
            // picture, and only the default case is an abstract pattern.
            "A generated glyph for anything no rule above matched. Your rules always win.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        DotRule()

        ToggleRow(
            "Calls",
            "Any ringing call, from the dialer or an app.\n\n" +
                "Worth knowing: while a ringtone is playing, the system's own glyph outranks " +
                "this app, so a call's pattern often only appears once the ringing stops. " +
                "Silencing that app's ringtone is what fixes it.",
            scope.calls,
        ) { wanted ->
            actions.onDefaultGlyphScopeChange(scope.copy(calls = wanted))
        }

        ToggleRow(
            "Notifications",
            "Everything that is not a call. This is the one that turns a few glyphs a day " +
                "into a lot of them, so the skip list below is worth using.",
            scope.notifications,
        ) { wanted ->
            actions.onDefaultGlyphScopeChange(scope.copy(notifications = wanted))
        }

        // The picker lives here now rather than as a "Use as source" action on each media item.
        // This is the setting; the item list was only ever a way of reaching it, and reaching a
        // setting from somewhere other than the setting is how you end up unable to tell what is
        // currently chosen without hunting for a tick.
        DescribedSetting(
            label = "Made from",
            labelStyle = MaterialTheme.typography.bodyMedium,
            description =
                "By default these are abstract patterns — ripples, sweeps, spirals. Pick " +
                    "something you imported instead and each app gets its own variation of " +
                    "it: rotated, mirrored, and animated differently, so they stay tellable " +
                    "apart while all being recognisably your picture.\n\n" +
                    "Whatever you pick is marked Template on the Media screen.",
            // No trailing read-out: the picker below is always visible and already shows what is
            // chosen. It was there when "Made from" was a value you could only change elsewhere.
            content = {
                MediaChoice(
                    gifs = state.gifs,
                    selectedId = state.defaultGlyphSourceId,
                    noneLabel = "Patterns",
                    onSelect = actions.onDefaultGlyphSourceChange,
                )
            },
        )

        ToggleRow(
            "Surprise me",
            "Draws a fresh glyph every time instead of one per app.\n\n" +
                "This gives up the point of the feature: normally an app's glyph never " +
                "changes, so you learn what it means and can read the panel without picking " +
                "the phone up. On, the panel is varied and tells you nothing.",
            state.defaultGlyphsRandom,
        ) { wanted ->
            actions.onDefaultGlyphsRandomChange(wanted)
        }

        // Shown whenever *either* scope is on, not just notifications — the list covers calls now,
        // so hiding it with notifications off would hide the only way to skip a call.
        if (!scope.isOff) {
            DescribedSetting(
                label = "Skip these apps",
                labelStyle = MaterialTheme.typography.bodyMedium,
                description =
                    "They get no generated glyph — calls and notifications both. Rules you " +
                        "wrote for them still fire.",
                content = {
                    AppPicker(
                        apps = state.apps,
                        selected = scope.excludedPackages.toList(),
                        emptyLabel = "No apps skipped",
                        searchLabel = "Search apps to skip",
                    ) { picked ->
                        actions.onDefaultGlyphScopeChange(
                            scope.copy(excludedPackages = picked.toSet())
                        )
                    }
                },
            )
        }
    }
}

fun describeTrigger(trigger: Trigger, apps: List<AppInfo>): String = when (trigger) {
    // Joined with "or", where the keyword branch below joins with "+". The connective is carrying
    // the semantics: any-of for callers, all-of for keywords.
    is Trigger.IncomingCall -> trigger.callers
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" or ") { if (trigger.isRegex) "/$it/" else "\"$it\"" }
        ?.let { "When $it calls" }
        ?: "When any call comes in"
    is Trigger.App -> "When ${appLabel(trigger.packageName, apps)} notifies"

    is Trigger.Keyword -> {
        val where = trigger.packageNames.takeIf { it.isNotEmpty() }?.let { appNames(it, apps) }
        // The derived list, not the legacy `text` field. The editor writes keywords to `texts` and
        // clears `text`, so reading `text` here described every rule written since as incomplete.
        val what = trigger.keywords.takeIf { it.isNotEmpty() }?.let { keywords ->
            val quoted = keywords.joinToString(" + ") { if (trigger.isRegex) "/$it/" else "\"$it\"" }
            if (trigger.isRegex) "matches $quoted" else "mentions $quoted"
        }
        when {
            where != null && what != null -> "When $where $what"
            where != null -> "When $where notifies"
            what != null -> "When any notification $what"
            else -> "Incomplete rule — add text or pick an app"
        }
    }

    is Trigger.Any -> "Everything no other rule matched"
}

/** Names the apps, collapsing a long list so a rule stays one readable line. */
private fun appNames(packages: List<String>, apps: List<AppInfo>): String = when {
    packages.size <= 3 -> packages.joinToString(", ") { appLabel(it, apps) }
    else -> "${packages.size} apps"
}

fun describeDuration(duration: PlaybackDuration): String = when (duration) {
    is PlaybackDuration.Seconds -> "${duration.value}s"
    is PlaybackDuration.Loops -> "${duration.count} loop${if (duration.count == 1) "" else "s"}"
    is PlaybackDuration.WhileOngoing -> "while it lasts"
}

private fun appLabel(packageName: String, apps: List<AppInfo>): String =
    apps.firstOrNull { it.packageName == packageName }?.label ?: packageName
