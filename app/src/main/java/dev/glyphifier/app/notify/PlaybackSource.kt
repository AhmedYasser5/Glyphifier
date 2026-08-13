package dev.glyphifier.app.notify

/**
 * Where a playback's media was chosen from, and therefore what it is allowed to replace.
 *
 * The panel shows one thing at a time and nothing is preempted — see [PlaybackQueue]. That rule is
 * about *different* events competing for the panel, and it stays. This is the one exception it does
 * not cover: **the same notification, decided twice.**
 *
 * Dialers post an incoming call more than once under a single key, and the first post can be
 * missing the field a rule matches on. Measured on `com.hb.dialer.free`: the first post carried
 * `title='+971 56 346 9983'`, the contact lookup landed **57 ms** later, and the second post carried
 * `title='Ahmed Ezzat'`. No rule matched the first, so the generated fallback played and owned the
 * key; the rule matched the second and was dropped as a re-post of something already on the panel.
 * The visible result is the "everything else" glyph for a caller who has a rule — which reads as
 * the fallback outranking rules, when in fact a rule simply arrived late with better information.
 *
 * So a playback carries where it came from, and a [RULE] may take over from a [GENERATED] one
 * **for the same key**. A rule beating the fallback is the app's central promise; a contact lookup
 * finishing after the notification posts must not break it.
 */
enum class PlaybackSource {
    /** Matched a rule the user wrote. Always the more specific answer. */
    RULE,

    /** `GlyphPatterns`/`GlyphVariations` — what plays when nothing matched. */
    GENERATED;

    /**
     * Whether this may take the panel from [other], which is already playing or already queued
     * under the same key.
     *
     * Deliberately one-directional and deliberately narrow: only a rule over a fallback. Two rules
     * for one key are the same decision made twice, and a fallback never has anything to add to a
     * key a rule already answered. `null` means nothing is playing, which is not a replacement.
     */
    fun supersedes(other: PlaybackSource?): Boolean = this == RULE && other == GENERATED
}
