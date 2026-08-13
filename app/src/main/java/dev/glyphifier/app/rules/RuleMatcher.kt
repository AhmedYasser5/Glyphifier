package dev.glyphifier.app.rules

/**
 * Picks which rule, if any, should fire for a notification.
 *
 * Matching is by **specificity**, not list position, so the user never has to drag rules into
 * the right order: a catch-all rule cannot accidentally shadow the call rule just because it
 * was created first. Within one specificity tier, earlier rules win.
 */
object RuleMatcher {

    /**
     * Lower sorts first. Chosen so a more precise description of a notification always beats
     * a vaguer one.
     */
    private fun specificity(trigger: Trigger): Int = when (trigger) {
        // "when Alice calls" must beat the generic "when anyone calls". Read through `callers`,
        // which drops blanks — a rule holding nothing but whitespace counts as generic, so it
        // cannot outrank a real named one while matching every call.
        is Trigger.IncomingCall -> if (trigger.callers.isNotEmpty()) 0 else 1

        is Trigger.Keyword -> when {
            trigger.keywords.isNotEmpty() && trigger.packageNames.isNotEmpty() -> 2 // text in an app
            trigger.keywords.isNotEmpty() -> 3                                      // text anywhere
            else -> 4                                                               // whole apps
        }

        is Trigger.App -> 4
        is Trigger.Any -> 5
    }

    fun match(event: NotificationEvent, rules: List<Rule>): Rule? =
        rules.asSequence()
            .filter { it.enabled }
            .filter { matches(it.trigger, event) }
            .minByOrNull { specificity(it.trigger) }

    fun matches(trigger: Trigger, event: NotificationEvent): Boolean = when (trigger) {
        is Trigger.IncomingCall -> {
            val callers = trigger.callers
            // `any`, where the Keyword branch below uses `all` — and the disagreement is the
            // point, not an oversight. A notification holds many words, so listing two of them
            // means "both appear"; a call has one caller, so listing two people means "either of
            // them" and an `all` rule could never fire.
            //
            // No callers means "any caller", not "matches everything by accident".
            event.isCall && when {
                callers.isEmpty() -> true
                // Regex reads the raw text, plain reads the lowercased one — the same split the
                // Keyword branch makes, because a pattern carries its own case rules and
                // lowercasing the haystack first would break \p{Lu} and friends.
                trigger.isRegex -> callers.any { matchesRegex(it, event.rawText) }
                else -> callers.any { event.searchableText.contains(it.lowercase()) }
            }
        }

        is Trigger.App -> trigger.packageName == event.packageName

        is Trigger.Keyword -> {
            val apps = trigger.packageNames
            val appOk = apps.isEmpty() || event.packageName in apps
            val patterns = trigger.keywords
            when {
                !appOk -> false
                // No text but apps named: match everything those apps post.
                patterns.isEmpty() -> apps.isNotEmpty()
                // Every keyword must appear, in any order — "all of these words", which is what
                // someone typing two words into a filter means. Order-independence is the point:
                // requiring them adjacent would make a two-word rule fail on the same notification
                // with the words either side of a name.
                trigger.isRegex -> patterns.all { matchesRegex(it, event.rawText) }
                else -> patterns.all { event.searchableText.contains(it.lowercase()) }
            }
        }

        is Trigger.Any -> true
    }

    /**
     * Compiled patterns are cached: [matches] runs for every rule on every notification, and
     * recompiling the same pattern each time is pure waste on a busy phone.
     */
    private val regexCache = HashMap<String, Regex?>()

    /** Returns false for an unparseable pattern rather than throwing into the listener. */
    private fun matchesRegex(pattern: String, text: String): Boolean {
        val regex = synchronized(regexCache) {
            regexCache.getOrPut(pattern) {
                try {
                    Regex(pattern, RegexOption.IGNORE_CASE)
                } catch (e: Exception) {
                    null
                }
            }
        } ?: return false
        return regex.containsMatchIn(text)
    }

    /** Whether a pattern compiles — used by the editor to flag a bad one before saving. */
    fun isValidRegex(pattern: String): Boolean = try {
        Regex(pattern)
        true
    } catch (e: Exception) {
        false
    }
}
