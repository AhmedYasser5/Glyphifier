package dev.glyphifier.app.notify

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the direction, which is the whole content of this type.
 *
 * An inverted `supersedes` compiles, passes every other test, and produces the exact symptom it
 * exists to fix — the fallback taking the panel from a rule — so it is worth stating outright.
 */
class PlaybackSourceTest {

    @Test
    fun `a rule takes over from a fallback`() {
        // The bug this exists for: the fallback started 57 ms before the contact name resolved.
        assertTrue(PlaybackSource.RULE.supersedes(PlaybackSource.GENERATED))
    }

    @Test
    fun `a fallback never takes over from a rule`() {
        assertFalse(PlaybackSource.GENERATED.supersedes(PlaybackSource.RULE))
    }

    @Test
    fun `the same source twice is a re-post, not a replacement`() {
        // Otherwise every WhileOngoing re-post would restart its own glyph, which is the stutter
        // the playingKey check exists to prevent.
        assertFalse(PlaybackSource.RULE.supersedes(PlaybackSource.RULE))
        assertFalse(PlaybackSource.GENERATED.supersedes(PlaybackSource.GENERATED))
    }

    @Test
    fun `nothing playing is not something to supersede`() {
        assertFalse(PlaybackSource.RULE.supersedes(null))
        assertFalse(PlaybackSource.GENERATED.supersedes(null))
    }
}
