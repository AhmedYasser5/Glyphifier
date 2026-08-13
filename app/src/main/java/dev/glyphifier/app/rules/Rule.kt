package dev.glyphifier.app.rules

import dev.glyphifier.app.gif.MatrixRenderOptions
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What a notification has to look like for a rule to fire. */
@Serializable
sealed interface Trigger {

    /**
     * An incoming call, optionally from any of several named callers.
     *
     * Matches `Notification.CATEGORY_CALL`, which the system dialer *and* WhatsApp, Telegram
     * and Signal all use for their ringing notifications — so one rule covers every kind of
     * call, with no `READ_PHONE_STATE` permission.
     *
     * **Any of the names, not all of them** — the opposite of [Keyword], which sits a few lines
     * below and requires every entry. A notification contains many words, so "all" is what someone
     * listing two of them means; a call has exactly one caller, so a two-name rule under "all"
     * semantics could never fire. See [RuleMatcher.matches], where the two branches are adjacent
     * and deliberately disagree.
     *
     * @param names case-insensitive substrings of the caller as the notification shows them —
     *   usually a contact name, or the number for unknown callers. Empty matches any caller.
     *   Matched against title *and* body because dialers disagree on which one holds the name:
     *   some use `title = "Alice"`, others `title = "Incoming call", text = "Alice"`.
     *   Substring rather than contact *lookup* keeps this free of `READ_CONTACTS` — matching never
     *   consults the address book, only the text the notification already carries. Note the editor
     *   can still *pick* a name from the contacts picker, which costs no permission either: the
     *   returned URI carries its own one-shot read grant. Picking is not lookup.
     * @param isRegex when true every entry in [names] is a regular expression, matched
     *   case-insensitively anywhere in the notification — the same treatment [Keyword] gives its
     *   texts, and it still takes only *one* of them to match.
     * @param caller **legacy**, from when a rule held one caller. Never set on new rules;
     *   [RuleStore] folds it into [names] on load, and [callers] folds it again at match time.
     *   It stays in the model because a removed field is dropped silently by `ignoreUnknownKeys`,
     *   which would quietly widen "when Alice calls" into "when anyone calls".
     */
    @Serializable
    @SerialName("call")
    data class IncomingCall(
        val names: List<String> = emptyList(),
        val isRegex: Boolean = false,
        val caller: String? = null,
    ) : Trigger {

        /**
         * Every caller this rule fires for, blank entries dropped and the legacy field folded in.
         *
         * Derived rather than migrated-only for the same reason as [Keyword.keywords]: a rule built
         * in code by a test or the editor must behave identically to one `RuleStore` has already
         * normalised. It is also what keeps an all-blank rule scoring as *generic* in
         * [RuleMatcher] rather than outranking a real named one.
         */
        val callers: List<String>
            get() = (names + caller.orEmpty()).map { it.trim() }.filter { it.isNotEmpty() }
                .distinct()
    }

    /**
     * Legacy "any notification from one app" trigger.
     *
     * Superseded by [Keyword] with no text, which expresses the same thing — the app picker was
     * already part of the keyword editor. Kept only so rules written before the merge still
     * deserialize; [RuleStore] rewrites them to [Keyword] on load. Do not offer this in the UI.
     */
    @Serializable
    @SerialName("app")
    data class App(val packageName: String) : Trigger

    /**
     * A notification matched by its text, its source apps, or both.
     *
     * At least one of [text] and [packageNames] must be set. With text and no apps it matches
     * that text anywhere; with apps and no text it matches everything those apps post; with
     * both, the text only counts within those apps.
     *
     * @param texts keywords that must **all** appear, in any order. Empty means "no text
     *   condition", which only matches when [packageNames] is set.
     * @param packageNames apps to match; empty means any app.
     * @param isRegex when true, every entry in [texts] is a regular expression matched
     *   case-insensitively anywhere in the notification. An invalid pattern never matches rather
     *   than throwing — the listener runs in the background where an exception would be invisible.
     * @param text **legacy**, from when a rule held a single keyword. Never set on new rules;
     *   [RuleStore] folds it into [texts] on load, and [keywords] folds it again at match time so
     *   a rule constructed in code behaves the same as one read from disk.
     * @param packageName **legacy**, from when only one app could be selected. Never set on new
     *   rules; [RuleStore] folds it into [packageNames] on load. It stays in the model because
     *   dropping it would make `ignoreUnknownKeys` discard it silently, quietly widening an
     *   existing rule from one app to every app.
     */
    @Serializable
    @SerialName("keyword")
    data class Keyword(
        val texts: List<String> = emptyList(),
        val packageNames: List<String> = emptyList(),
        val isRegex: Boolean = false,
        val text: String = "",
        val packageName: String? = null,
    ) : Trigger {

        /**
         * Every keyword this rule requires, blank entries dropped and the legacy field folded in.
         *
         * Derived rather than migrated-only because [RuleMatcher] must behave identically whether
         * a rule came off disk — where `RuleStore` has already normalised it — or was built in
         * code by a test or the editor. A one-sided migration is how the `packageName` shim grew
         * its own bug the first time.
         */
        val keywords: List<String>
            get() = (texts + text).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        /**
         * True when this rule can never fire, whatever arrives.
         *
         * With no keywords and no apps there is nothing to test a notification against, which
         * [RuleMatcher] already encodes as `patterns.isEmpty() -> apps.isNotEmpty()`. It lives here
         * so the editor can refuse to save such a rule using the *same* definition rather than its
         * own copy — the copy is what drifted: it read the legacy [text] field, which this editor
         * never sets, so a rule with keywords and no apps was rejected with "Enter some text"
         * immediately after some text had been entered.
         */
        val matchesNothing: Boolean get() = keywords.isEmpty() && packageNames.isEmpty()
    }

    /** Anything not caught by a more specific rule. */
    @Serializable
    @SerialName("any")
    data object Any : Trigger
}

/** How long the GIF keeps playing once a rule fires. */
@Serializable
sealed interface PlaybackDuration {

    @Serializable
    @SerialName("seconds")
    data class Seconds(val value: Int) : PlaybackDuration

    /** A fixed number of passes through the GIF; wall-clock depends on the GIF's own length. */
    @Serializable
    @SerialName("loops")
    data class Loops(val count: Int) : PlaybackDuration

    /**
     * Until the triggering notification stops being relevant.
     *
     * This is what makes a call rule behave like a ringer: it plays while the phone rings and
     * stops when the call is answered or rejected. Note that answering does *not* remove a call
     * notification — the dialer updates it in place and it lives for the whole call — so the
     * listener also treats "no longer ringing" as an end signal.
     */
    @Serializable
    @SerialName("ongoing")
    data object WhileOngoing : PlaybackDuration

    companion object {
        /**
         * The longest any single playback may run, whichever duration asked for it.
         *
         * It began as a backstop for [WhileOngoing] alone, in case no end signal ever arrived. That
         * left the other two far looser than the one that was bounded for safety: [Seconds] allowed
         * two minutes, and [Loops] was effectively unbounded — a hundred passes of a ten-second
         * video is over sixteen minutes.
         *
         * A single ceiling because the cost is the same whoever incurs it. `PlaybackCoordinator`
         * holds a `PARTIAL_WAKE_LOCK` for the whole playback and the panel shows one thing at a
         * time, so a long rule keeps the CPU awake and everything queued behind it waiting. A call
         * rings for well under a minute, which is the longest anything here has a reason to run.
         */
        const val MAX_PLAYBACK_MS = 60_000L

        /**
         * How long [duration] should play, given the media's own loop length in milliseconds.
         *
         * Lives here so the notification path and the rule editor's Test button cannot disagree —
         * they had a copy each, and the copies had already drifted apart on the ceiling.
         */
        fun millisFor(duration: PlaybackDuration, loopMs: Int): Long = when (duration) {
            is Seconds -> duration.value.coerceIn(1, MAX_SECONDS) * 1000L
            // Against the sped-up loop, not the media's declared one — otherwise "3 loops" of a
            // GIF played at 2x would run for six loops' worth of wall clock.
            is Loops -> (loopMs.toLong() * duration.count.coerceIn(1, 100))
                .coerceIn(500L, MAX_PLAYBACK_MS)

            is WhileOngoing -> MAX_PLAYBACK_MS
        }

        /** The most [Seconds] can express, in seconds. Follows [MAX_PLAYBACK_MS]. */
        const val MAX_SECONDS = (MAX_PLAYBACK_MS / 1000).toInt()
    }
}

/**
 * One "when X happens, show GIF Y" binding.
 *
 * @param options per-rule render overrides; null means use the global settings.
 */
@Serializable
data class Rule(
    val id: String,
    val name: String,
    val trigger: Trigger,
    val gifId: String,
    val duration: PlaybackDuration = PlaybackDuration.Seconds(5),
    val enabled: Boolean = true,
    val options: MatrixRenderOptions? = null,
)
