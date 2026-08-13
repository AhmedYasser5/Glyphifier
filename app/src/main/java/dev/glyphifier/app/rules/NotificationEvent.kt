package dev.glyphifier.app.rules

/**
 * The parts of a posted notification that rules can match on.
 *
 * Deliberately a plain data class rather than a `StatusBarNotification`: it keeps
 * [RuleMatcher] free of Android types so the matching logic is unit-testable on the JVM.
 */
data class NotificationEvent(
    /** `StatusBarNotification.key` — stable across re-posts of the same notification. */
    val key: String,
    val packageName: String,
    val title: String? = null,
    val text: String? = null,
    /** `Notification.category`, e.g. `call`, `msg`. */
    val category: String? = null,
    val isOngoing: Boolean = false,
    val isGroupSummary: Boolean = false,
    /**
     * Whether a call notification is still *ringing*, as opposed to connected.
     *
     * Dialers update the ringing notification in place when you answer — same key, no longer
     * ringing — so this is what distinguishes "ringing now" from "call in progress". Without it a
     * call rule keeps animating for the whole conversation. See [CallState.isRinging] for how it
     * is derived, and why a full-screen intent alone is not enough.
     */
    val isRinging: Boolean = false,
) {
    /**
     * Title and body joined, as written. Regex matching runs against this.
     *
     * Lazy because most notifications never reach a text-matching rule — a rule set of only
     * call and app rules should not pay for string work on every notification the phone posts.
     */
    val rawText: String by lazy(LazyThreadSafetyMode.NONE) {
        listOfNotNull(title, text).joinToString(" ")
    }

    /**
     * Haystack for plain substring matching, lowercased once rather than per rule.
     * Regex uses [rawText] instead — lowercasing here would break patterns like `[A-Z]`.
     */
    val searchableText: String by lazy(LazyThreadSafetyMode.NONE) { rawText.lowercase() }

    val isCall: Boolean get() = category == CATEGORY_CALL

    companion object {
        /** `Notification.CATEGORY_CALL`, inlined to keep this file Android-free. */
        const val CATEGORY_CALL = "call"
    }
}
