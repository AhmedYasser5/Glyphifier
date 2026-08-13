package dev.glyphifier.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.glyphifier.app.gif.GifEntry
import dev.glyphifier.app.rules.AppInfo
import dev.glyphifier.app.rules.PlaybackDuration
import dev.glyphifier.app.rules.Rule
import dev.glyphifier.app.rules.RuleMatcher
import dev.glyphifier.app.rules.Trigger
import dev.glyphifier.app.ui.design.Choice
import dev.glyphifier.app.ui.design.ChoiceRow
import dev.glyphifier.app.ui.design.DescribedSetting
import dev.glyphifier.app.ui.design.DotRule
import dev.glyphifier.app.ui.design.GlyphTextField
import dev.glyphifier.app.ui.design.Panel
import dev.glyphifier.app.ui.design.PrimaryButton
import dev.glyphifier.app.ui.design.QuietButton
import dev.glyphifier.app.ui.design.ScreenHeader
import dev.glyphifier.app.ui.design.SelectTag
import dev.glyphifier.app.ui.design.ToggleRow

/**
 * Editor for a single rule: what triggers it, which media, and for how long.
 *
 * A full screen rather than the bottom sheet it was. The form runs to three sections, one of which
 * hosts an app picker with its own scrolling list — a scrolling list inside a scrolling sheet
 * inside a partially-covered screen, with the keyboard taking half of what was left. On a phone the
 * sheet's usable height was a few hundred dp and the Save button was below all of it.
 *
 * State still lives in the caller's view model, so every edit is a `rule.copy(...)` sent back up.
 * Save is pinned to the bottom instead of being the last thing in the scroll, because a form you
 * cannot commit without scrolling to the end is a form people abandon halfway.
 */
@Composable
internal fun RuleEditorScreen(
    rule: Rule,
    gifs: List<GifEntry>,
    apps: List<AppInfo>,
    /** Read as a lambda inside the draw block, so a new frame never recomposes the editor. */
    previewFrame: () -> IntArray?,
    onChange: (Rule) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    // The sheet gave back-to-dismiss for free; a full screen has to ask for it. Without this, back
    // leaves the editor open and exits the app instead.
    BackHandler(onBack = onDismiss)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
    ) {
        // No imePadding() here. It used to be, and combined with the Save bar's own
        // navigationBarsPadding() below it counted the navigation bar twice while the keyboard was
        // open — tapping a field lifted the content a whole nav bar higher than the keyboard.
        // The bottom inset is applied once, at the bottom-most element, as the union of the two.
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 12.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ScreenHeader(
                    title = "Rule",
                    trailing = { QuietButton("Cancel", onClick = onDismiss) },
                )

                GlyphTextField(
                    value = rule.name,
                    onValueChange = { onChange(rule.copy(name = it)) },
                    label = "Name (optional)",
                )

                Panel(title = "When") {
                    ChoiceRow {
                        Choice("Call", rule.trigger is Trigger.IncomingCall) {
                            onChange(rule.copy(trigger = Trigger.IncomingCall()))
                        }
                        Choice("App or text", rule.trigger is Trigger.Keyword) {
                            onChange(rule.copy(trigger = Trigger.Keyword()))
                        }
                        // "Anything" read as a third parallel option rather than the fallback,
                        // which invited the reasonable-but-wrong conclusion that an empty "App or
                        // text" rule does the same thing. It does not: that one matches nothing,
                        // and it would sit a specificity tier *above* this one if it did.
                        Choice("Everything else", rule.trigger is Trigger.Any) {
                            onChange(rule.copy(trigger = Trigger.Any))
                        }
                    }

                    when (val trigger = rule.trigger) {
                        is Trigger.IncomingCall -> {
                            // "Leave empty for any caller" moved out of the field's label, which
                            // is now the label of one row in a list rather than of the whole
                            // setting, and so is the wrong place to describe the empty case.
                            DescribedSetting(
                                label = "From",
                                labelStyle = MaterialTheme.typography.bodyMedium,
                                description =
                                    "Add one caller or several — the rule fires when any one of " +
                                        "them rings. Leave the list empty to match every call.\n\n" +
                                        "Each is matched against the caller as the notification " +
                                        "shows them: a contact name, or the number if they are " +
                                        "not in your contacts. Part of the name is enough, " +
                                        "matching ignores case, and it is checked against both " +
                                        "the title and the body because dialers disagree on " +
                                        "which one holds the name.",
                            )

                            // The system contacts picker, which needs **no permission at all**.
                            // ACTION_PICK hands back a URI carrying its own read grant for the one
                            // contact the user chose, so the app never holds READ_CONTACTS and
                            // never sees the address book. The note in Rule.kt that contact lookup
                            // would cost that permission is true of *querying* contacts, not of
                            // letting the user pick one.
                            val context = LocalContext.current
                            val pickContact = rememberLauncherForActivityResult(
                                ActivityResultContracts.PickContact()
                            ) { uri ->
                                val name = uri?.let { displayNameOf(context, it) } ?: return@rememberLauncherForActivityResult
                                if (!trigger.callers.any { it.equals(name, true) }) {
                                    onChange(
                                        rule.copy(
                                            trigger = trigger.copy(
                                                names = trigger.callers + name,
                                                caller = null,
                                            )
                                        )
                                    )
                                }
                            }

                            StringListEditor(
                                values = trigger.callers,
                                firstLabel = "Who is calling",
                                nextLabel = "Add another caller",
                                onChange = { updated ->
                                    // Written to `names`, legacy field cleared — same as the
                                    // keyword editor below, so an old single-caller rule folds
                                    // into the list the first time it is touched.
                                    onChange(
                                        rule.copy(
                                            trigger = trigger.copy(names = updated, caller = null)
                                        )
                                    )
                                },
                                // Any-of, and the wording has to say so: the keyword editor's
                                // footer says the opposite for the same-looking control.
                                validate = if (trigger.isRegex) {
                                    { if (RuleMatcher.isValidRegex(it)) null else "not a valid pattern" }
                                } else {
                                    null
                                },
                                footer = { count ->
                                    "Any one of these $count callers fires the rule."
                                        .takeIf { count > 1 }
                                },
                            )

                            // Typing a name is still the primary path — a caller may not be in the
                            // contacts at all, which is exactly when a rule matches the number.
                            QuietButton(
                                "Pick from contacts",
                                onClick = { pickContact.launch(null) },
                            )

                            ToggleRow(
                                "Regex",
                                REGEX_EXPLAINS,
                                trigger.isRegex,
                            ) { wanted ->
                                onChange(rule.copy(trigger = trigger.copy(isRegex = wanted)))
                            }
                        }

                        is Trigger.Keyword -> {
                            DescribedSetting(
                                label = "Keywords",
                                labelStyle = MaterialTheme.typography.bodyMedium,
                                description =
                                    "Add as many as you like. All of them must appear somewhere " +
                                        "in the notification's title or body, in any order — so " +
                                        "\"deploy\" plus \"failed\" catches both \"deploy of api " +
                                        "failed\" and \"failed to deploy\".\n\n" +
                                        "Matching ignores case. Leave the list empty to match " +
                                        "every notification from the apps you pick below.",
                            )

                            StringListEditor(
                                values = trigger.keywords,
                                firstLabel = if (trigger.isRegex) {
                                    "Add a pattern"
                                } else {
                                    "Text to look for"
                                },
                                nextLabel = if (trigger.isRegex) {
                                    "Add a pattern"
                                } else {
                                    "Add another keyword"
                                },
                                onChange = { updated ->
                                    // Written to `texts`, and the legacy single field cleared, so
                                    // the rule stops carrying two sources of truth once edited.
                                    onChange(
                                        rule.copy(
                                            trigger = trigger.copy(texts = updated, text = "")
                                        )
                                    )
                                },
                                validate = if (trigger.isRegex) {
                                    { if (RuleMatcher.isValidRegex(it)) null else "not a valid pattern" }
                                } else {
                                    null
                                },
                                footer = { count ->
                                    "All $count must appear in the notification, in any order."
                                        .takeIf { count > 1 }
                                },
                            )

                            ToggleRow(
                                "Regex",
                                REGEX_EXPLAINS,
                                trigger.isRegex,
                            ) { wanted ->
                                // Off is always allowed, so a rule that arrived with regex on —
                                // restored from an export, or written by the paid build — can
                                // always be turned back into a plain-text one.
                                onChange(rule.copy(trigger = trigger.copy(isRegex = wanted)))
                            }

                            DescribedSetting(
                                label = "Apps",
                                labelStyle = MaterialTheme.typography.bodyMedium,
                                description = if (trigger.keywords.isEmpty()) {
                                    "With no keywords above, this rule matches everything the " +
                                        "picked apps post. Pick at least one, or the rule can " +
                                        "never fire."
                                } else {
                                    "Optionally limit the keywords to certain apps. Leave all " +
                                        "unpicked and they match any app."
                                },
                                content = {
                                    AppPicker(
                                        apps = apps,
                                        selected = trigger.packageNames,
                                    ) { picked ->
                                        onChange(
                                            rule.copy(
                                                trigger = trigger.copy(packageNames = picked)
                                            )
                                        )
                                    }
                                },
                            )
                        }

                        is Trigger.Any -> Text(
                            ANY_TRIGGER_EXPLAINS,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        else -> Unit
                    }
                }

                Panel(title = "Show") {
                    if (gifs.isEmpty()) {
                        Text(
                            "Nothing imported yet — add something on the Media screen first.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    // Rendered exactly as the panel will render it — same tone map, same speed — so
                    // picking by name is not the only way to tell two items apart.
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PanelStage(
                            pixels = previewFrame,
                            modifier = Modifier.widthIn(max = 200.dp),
                        )
                    }

                    // The rule separates the preview from the list it belongs to, so it only earns
                    // its place when there is a list. With nothing imported it was a divider with
                    // nothing on the far side of it.
                    if (gifs.isNotEmpty()) {
                        DotRule()
                        gifs.forEach { gif ->
                            SelectTag(
                                label = gif.name,
                                selected = rule.gifId == gif.id,
                                onClick = { onChange(rule.copy(gifId = gif.id)) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                Panel(title = "For how long") {
                    DescribedSetting(
                        label = "Length",
                        labelStyle = MaterialTheme.typography.bodyMedium,
                        // Describes the *chosen* mode: with three of them, "how long does this
                        // play" has no single answer until you know which one is on.
                        description = when (rule.duration) {
                            is PlaybackDuration.Seconds ->
                                "A fixed wall-clock time, however long the media itself is. It " +
                                    "loops to fill the time, or is cut short if it is longer."
                            is PlaybackDuration.Loops -> LOOPS_EXPLAINS
                            is PlaybackDuration.WhileOngoing -> ONGOING_EXPLAINS
                        },
                        content = {
                            ChoiceRow {
                                Choice("Seconds", rule.duration is PlaybackDuration.Seconds) {
                                    // 0 renders as an empty field; saveEditing refuses to save it.
                                    onChange(rule.copy(duration = PlaybackDuration.Seconds(0)))
                                }
                                Choice("Loops", rule.duration is PlaybackDuration.Loops) {
                                    // 0 renders empty, same as Seconds; saveEditing refuses it.
                                    onChange(rule.copy(duration = PlaybackDuration.Loops(0)))
                                }
                                Choice(
                                    "While it lasts",
                                    rule.duration is PlaybackDuration.WhileOngoing,
                                ) {
                                    onChange(rule.copy(duration = PlaybackDuration.WhileOngoing))
                                }
                            }
                        },
                    )

                    when (val duration = rule.duration) {
                        is PlaybackDuration.Seconds -> NumberField(
                            label = "Seconds",
                            value = duration.value,
                            // A real bound, not a pricing one: every playback is capped at
                            // PlaybackDuration.MAX_PLAYBACK_MS, so the editor must not offer
                            // more than it honours.
                            range = 1..PlaybackDuration.MAX_SECONDS,
                        ) { onChange(rule.copy(duration = PlaybackDuration.Seconds(it))) }

                        is PlaybackDuration.Loops -> NumberField(
                            label = "Loops",
                            value = duration.count,
                            range = 1..100,
                        ) { onChange(rule.copy(duration = PlaybackDuration.Loops(it))) }

                        is PlaybackDuration.WhileOngoing -> Unit
                    }
                }
            }

            // Pinned, not scrolled past. The bar carries the dot rule as its edge so it reads as
            // part of the page rather than a floating slab dropped on top of it.
            Column(
                Modifier
                    .fillMaxWidth()
                    // union, not both: it takes the larger of the keyboard and the navigation bar
                    // rather than stacking them, and pushing this row up is what shrinks the
                    // scrolling area above it so a focused field lands just clear of the keyboard.
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                DotRule()
                PrimaryButton("Save rule", onClick = onSave, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * Numeric entry for a duration.
 *
 * Keeps its own text state so the field can be empty or mid-edit without the value snapping
 * back — committing only when the input parses and is in range. Out-of-range input is shown as
 * an error rather than silently clamped, so a typed 300 does not quietly become 120.
 */
/**
 * A whole number within [range].
 *
 * A [value] of 0 means "not entered yet" and shows an empty field. A new rule starts there rather
 * than pre-filled, because a number the app chose looks like a number you chose — and on a build
 * whose ceiling *is* the default, pre-filling it presents the maximum as if it were a suggestion.
 *
 * [onRefused] fires for a parseable number above the ceiling, which is the only way the caller can
 * tell a deliberate "I want 30 seconds" from a half-typed one. Below-range and unparseable input
 * just shows the error, since every number starts out too small while you are typing it.
 */
@Composable
private fun NumberField(
    label: String,
    value: Int,
    range: IntRange,
    onRefused: (Int) -> Unit = {},
    onChange: (Int) -> Unit,
) {
    var text by remember(value) { mutableStateOf(if (value > 0) value.toString() else "") }
    val parsed = text.toIntOrNull()
    val isError = text.isNotEmpty() && (parsed == null || parsed !in range)

    GlyphTextField(
        value = text,
        onValueChange = { input ->
            // Digits only: the keyboard type is a hint, not a guarantee.
            text = input.filter { it.isDigit() }.take(3)
            val entered = text.toIntOrNull()
            when {
                entered == null -> Unit
                entered in range -> onChange(entered)
                entered > range.last -> onRefused(entered)
            }
        },
        label = label,
        isError = isError,
        supportingText = "${range.first}–${range.last}",
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

/**
 * Builds a list of strings a rule matches on — keywords for a text rule, names for a call rule.
 *
 * A list rather than one field because a single box cannot express "either of these" or "both of
 * these": typing two words into one box searches for them adjacent and in that order, which fails
 * on the same notification with a name between them. Each entry is held separately and order never
 * matters.
 *
 * One editor for both, rather than a keyword one and a near-identical caller copy. Everything that
 * differs between them is text — the labels and the [footer] — except validation, which the regex
 * mode needs and callers do not; that is why [validate] is nullable rather than a boolean flag.
 * This file already carries two notes about copies drifting from their originals.
 *
 * The pending entry is local state, committed on the Add button or the keyboard's Done. Committing
 * on every keystroke instead would rewrite the rule — and restart the editor's preview — for each
 * letter typed.
 *
 * @param validate returns an error message for an unacceptable entry, or null when it is fine.
 *   Applied both to what is being typed and to entries already in the list, since a rule can be
 *   switched into regex mode after its entries were added as plain text.
 * @param footer explains what having several entries means. It differs by *quantifier* — keywords
 *   are all-of, callers are any-of — which is the one thing a shared editor must not assume.
 */
@Composable
private fun StringListEditor(
    values: List<String>,
    firstLabel: String,
    nextLabel: String,
    onChange: (List<String>) -> Unit,
    validate: ((String) -> String?)? = null,
    footer: (Int) -> String? = { null },
) {
    var pending by rememberSaveable { mutableStateOf("") }
    val trimmed = pending.trim()
    val duplicate = trimmed.isNotEmpty() && values.any { it.equals(trimmed, true) }
    val pendingError = trimmed.takeIf { it.isNotEmpty() }?.let { validate?.invoke(it) }
    val canAdd = trimmed.isNotEmpty() && !duplicate && pendingError == null

    fun commit() {
        if (!canAdd) return
        onChange(values + trimmed)
        pending = ""
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { value ->
            val invalid = validate?.invoke(value)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (invalid != null) "$value — $invalid" else value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (invalid != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.weight(1f),
                )
                QuietButton("Remove", onClick = { onChange(values - value) })
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphTextField(
                value = pending,
                onValueChange = { pending = it },
                label = if (values.isEmpty()) firstLabel else nextLabel,
                isError = duplicate || pendingError != null,
                supportingText = when {
                    duplicate -> "Already in the list."
                    // validate's message is phrased to sit after a dash on a list row
                    // ("deploy( — not a valid pattern"), so it needs a capital here.
                    else -> pendingError?.replaceFirstChar { it.uppercase() }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { commit() }),
                modifier = Modifier.weight(1f),
            )
            QuietButton("Add", onClick = ::commit, enabled = canAdd)
        }

        footer(values.size)?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Descriptions for the three options whose text is otherwise only visible while they are selected.
 *
 * Named constants because each is now needed twice — once by the control's own description and once
 * by the dialog raised when a build refuses it — and this file already carries two notes about
 * copies drifting from their originals.
 *
 * The "capped at a minute" figure tracks `PlaybackDuration.MAX_PLAYBACK_MS`. If that constant moves,
 * this sentence moves with it.
 */
private const val ANY_TRIGGER_EXPLAINS =
    "Tried last, after every other rule. It fires for whatever nothing " +
    "else matched — so it can never shadow a more specific rule, " +
    "whichever order you created them in."

private const val LOOPS_EXPLAINS =
    "A number of passes through the media, so the length follows " +
    "whatever you picked. Counted against the sped-up loop, not " +
    "the original — three loops at 2x runs for three loops' worth, not six. " +
    "Capped at a minute like every other length."

private const val ONGOING_EXPLAINS =
    "Plays until the notification goes away — so a call rule stops " +
    "when you answer or reject it. Capped at a minute, so a " +
    "notification that never clears cannot hold the panel forever."

/**
 * Shared by the Regex toggle's own description and the dialog raised when a build refuses it.
 *
 * Same reason as the three constants above: the text is needed twice, and a copy is what drifts.
 */
private const val REGEX_EXPLAINS =
    "Each entry becomes a pattern instead of plain text, case-insensitive and matched " +
        "anywhere in the title or body. For example: (?:build|deploy)\\s+failed\n\n" +
        "All of them still have to match. A pattern that does not parse stops the whole rule " +
        "rather than being skipped, so it cannot quietly widen to whatever the others match."

/**
 * The display name behind a contact URI handed back by the picker.
 *
 * Queried through the one-shot read grant that came with the URI, so this works with no
 * `READ_CONTACTS` permission and can see nothing but the contact the user chose. Returns null on
 * anything unexpected rather than throwing: this runs on a result callback, and a picker that
 * crashes the editor is worse than one that quietly adds nothing.
 */
private fun displayNameOf(context: android.content.Context, uri: android.net.Uri): String? = try {
    context.contentResolver.query(
        uri,
        arrayOf(android.provider.ContactsContract.Contacts.DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() } else null
    }
} catch (e: Exception) {
    null
}
