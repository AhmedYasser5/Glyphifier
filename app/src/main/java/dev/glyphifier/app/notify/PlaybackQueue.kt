package dev.glyphifier.app.notify

/**
 * What is waiting to be shown on the panel, in the order it will be shown.
 *
 * The panel shows one thing at a time, and the coordinator used to resolve that by *preempting*:
 * a new notification cancelled whatever was playing, except during a ringing call, when it was
 * dropped instead. Both halves lose information. A message arriving during a call was never shown
 * at all, and a message arriving during another message truncated it — so two notifications a
 * second apart produced one visible glyph and a stutter.
 *
 * Queueing shows both, one after the other. Nothing is preempted, which also makes "a ringing call
 * is never interrupted" fall out for free rather than needing a rule of its own.
 *
 * Generic over the payload and taking its clock as a parameter, so the ordering, de-duplication
 * and expiry rules unit-test on the JVM with no Android types and no real time passing — the same
 * reason `RuleMatcher` and `PanelConflicts` are shaped this way.
 */
class PlaybackQueue<T>(private val now: () -> Long) {

    data class Entry<T>(
        val key: String,
        val isCall: Boolean,
        val item: T,
        val enqueuedAt: Long,
    )

    private val entries = ArrayDeque<Entry<T>>()

    val size: Int get() = entries.size

    val isEmpty: Boolean get() = entries.isEmpty()

    /**
     * Adds [item], or replaces an existing entry for [key].
     *
     * Replacing **in place** rather than re-adding is what keeps a re-posted notification from
     * walking to the back of the queue every time it updates. Apps re-post constantly — progress
     * bars, edited messages, a call notification refreshing while it rings — and a rule with a
     * `WhileOngoing` duration deliberately bypasses the listener's cooldown, so those re-posts
     * arrive here rather than being filtered upstream. The newest payload wins, since it carries
     * the current title and options.
     *
     * "Newest wins" is right for a re-post but wrong when the two payloads were chosen by different
     * means, so [replaces] gets a veto. The caller uses it to stop a generated fallback overwriting
     * a queued rule: one notification can be decided twice, and the *better-informed* decision
     * should win rather than the later one. See [PlaybackSource]. Default is the old behaviour.
     *
     * Calls are inserted ahead of anything that is not a call, and behind calls already waiting.
     * A call rings for a bounded few seconds and is worthless once missed, whereas a message is
     * equally interesting a moment later. This never cuts what is *already playing* — the panel
     * finishes its current item first, which is what makes two overlapping notifications read as
     * two glyphs rather than one interrupted one.
     */
    fun offer(
        key: String,
        isCall: Boolean,
        item: T,
        replaces: (existing: T, incoming: T) -> Boolean = { _, _ -> true },
    ) {
        val at = now()
        val existing = entries.indexOfFirst { it.key == key }
        if (existing >= 0) {
            if (!replaces(entries[existing].item, item)) return
            entries[existing] = entries[existing].copy(item = item, isCall = isCall)
            return
        }

        val entry = Entry(key, isCall, item, at)
        if (!isCall) {
            entries.addLast(entry)
        } else {
            val insertAt = entries.indexOfFirst { !it.isCall }
            if (insertAt < 0) entries.addLast(entry) else entries.add(insertAt, entry)
        }
        trim()
    }

    /**
     * Removes and returns the next entry, discarding any that waited too long.
     *
     * Expiry is checked on the way out rather than on a timer: a glyph for a notification from a
     * minute ago is noise, not information, and the panel would otherwise work through a backlog
     * long after the phone went quiet. Calls expire faster still — see [STALE_CALL_MS].
     */
    fun poll(): Entry<T>? {
        val at = now()
        while (true) {
            val head = entries.removeFirstOrNull() ?: return null
            val limit = if (head.isCall) STALE_CALL_MS else STALE_MS
            if (at - head.enqueuedAt <= limit) return head
        }
    }

    /** Drops any entry for [key]; used when its notification is removed or its call ends. */
    fun remove(key: String) {
        entries.removeAll { it.key == key }
    }

    fun clear() = entries.clear()

    /**
     * Keeps the queue bounded, dropping the *oldest non-call* entry when it overflows.
     *
     * A burst — a group chat catching up, an app posting per-item notifications — would otherwise
     * hold the panel for minutes and turn a glance into a queue of stale news. Calls survive
     * trimming because they are the entries worth waiting for, and their own expiry is short.
     */
    private fun trim() {
        while (entries.size > MAX_ENTRIES) {
            val victim = entries.indexOfFirst { !it.isCall }
            if (victim < 0) {
                entries.removeFirst()
            } else {
                entries.removeAt(victim)
            }
        }
    }

    companion object {
        /** Past this, a queued glyph is reporting news the user has already seen on the screen. */
        const val STALE_MS = 30_000L

        /**
         * Calls are worth showing only while they might still be ringing. A call glyph that
         * surfaces after the caller gave up is actively misleading — it looks like a live call.
         */
        const val STALE_CALL_MS = 10_000L

        const val MAX_ENTRIES = 6
    }
}
