package dev.glyphifier.app.notify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic — no Robolectric, and no real time passing. */
class PlaybackQueueTest {

    private var clock = 0L
    private val queue = PlaybackQueue<String>(now = { clock })

    private fun drain(): List<String> = buildList {
        while (true) add(queue.poll()?.item ?: break)
    }

    @Test
    fun `two notifications are both shown, in order`() {
        // The whole point. Before this, the second one either truncated the first or was dropped.
        queue.offer("a", isCall = false, item = "message")
        queue.offer("b", isCall = false, item = "email")
        assertEquals(listOf("message", "email"), drain())
    }

    @Test
    fun `a call jumps ahead of waiting messages but not ahead of earlier calls`() {
        queue.offer("m1", isCall = false, item = "message")
        queue.offer("m2", isCall = false, item = "email")
        queue.offer("c1", isCall = true, item = "call one")
        queue.offer("c2", isCall = true, item = "call two")
        // A call is worthless once missed; a message reads the same a moment later.
        assertEquals(listOf("call one", "call two", "message", "email"), drain())
    }

    @Test
    fun `a re-post updates in place instead of walking to the back`() {
        // Apps re-post constantly, and a WhileOngoing rule bypasses the listener's cooldown, so
        // these arrive here. Re-adding would let a chatty notification starve everything behind it.
        queue.offer("a", isCall = false, item = "first")
        queue.offer("b", isCall = false, item = "second")
        queue.offer("a", isCall = false, item = "first updated")

        assertEquals(2, queue.size)
        assertEquals(listOf("first updated", "second"), drain())
    }

    @Test
    fun `a vetoed re-post leaves the queued entry alone`() {
        // The coordinator's use: a generated fallback must not overwrite a rule waiting its turn.
        // Newest-wins is right for a re-post and wrong when the two were decided by different
        // means, which is why offer takes a veto rather than always trusting the later payload.
        val keepRules = { existing: String, _: String -> existing != "rule" }

        queue.offer("a", isCall = true, item = "rule")
        queue.offer("a", isCall = true, item = "fallback", replaces = keepRules)
        assertEquals(listOf("rule"), drain())
    }

    @Test
    fun `the veto does not block the replacement it exists to allow`() {
        val keepRules = { existing: String, _: String -> existing != "rule" }

        queue.offer("a", isCall = true, item = "fallback")
        queue.offer("a", isCall = true, item = "rule", replaces = keepRules)
        assertEquals(1, queue.size)
        assertEquals(listOf("rule"), drain())
    }

    @Test
    fun `a stale entry is dropped rather than shown late`() {
        queue.offer("a", isCall = false, item = "old news")
        queue.offer("b", isCall = false, item = "fresh")
        clock = PlaybackQueue.STALE_MS + 1
        queue.offer("c", isCall = false, item = "newest")

        // Both originals aged out together; only the one queued at the new time survives.
        assertEquals(listOf("newest"), drain())
    }

    @Test
    fun `a call expires sooner than a message`() {
        queue.offer("call", isCall = true, item = "ring")
        clock = PlaybackQueue.STALE_CALL_MS + 1

        // Past its ring, a call glyph looks like a live call that is not there.
        assertNull(queue.poll())

        clock = 0
        queue.offer("msg", isCall = false, item = "text")
        clock = PlaybackQueue.STALE_CALL_MS + 1
        assertEquals("text", queue.poll()?.item)
    }

    @Test
    fun `a burst is bounded, and drops the oldest message rather than a call`() {
        queue.offer("call", isCall = true, item = "ring")
        repeat(PlaybackQueue.MAX_ENTRIES + 3) { queue.offer("m$it", isCall = false, item = "m$it") }

        assertEquals(PlaybackQueue.MAX_ENTRIES, queue.size)
        val drained = drain()
        assertEquals("ring", drained.first())
        // The survivors are the newest messages: the oldest were dropped, not the newest refused.
        assertTrue(drained.contains("m${PlaybackQueue.MAX_ENTRIES + 2}"))
        assertTrue(!drained.contains("m0"))
    }

    @Test
    fun `removing a key drops it from anywhere in the queue`() {
        queue.offer("a", isCall = false, item = "one")
        queue.offer("b", isCall = false, item = "two")
        queue.offer("c", isCall = false, item = "three")
        queue.remove("b")
        assertEquals(listOf("one", "three"), drain())
    }

    @Test
    fun `an emptied queue reports itself empty`() {
        assertTrue(queue.isEmpty)
        queue.offer("a", isCall = false, item = "one")
        assertTrue(!queue.isEmpty)
        queue.clear()
        assertTrue(queue.isEmpty)
        assertNull(queue.poll())
    }
}
