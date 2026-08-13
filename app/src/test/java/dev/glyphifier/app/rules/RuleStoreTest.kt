package dev.glyphifier.app.rules

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.glyphifier.app.gif.MatrixRenderOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RuleStoreTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var store: RuleStore

    @Before
    fun setUp() {
        store = RuleStore(context)
        store.save(emptyList())
    }

    private fun rule(id: String, trigger: Trigger, duration: PlaybackDuration) =
        Rule(id = id, name = "rule $id", trigger = trigger, gifId = "gif", duration = duration)

    @Test
    fun `empty to start`() {
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `every trigger and duration variant survives a round trip`() {
        val rules = listOf(
            rule("a", Trigger.IncomingCall(), PlaybackDuration.WhileOngoing),
            rule("b", Trigger.Keyword(packageNames = listOf("com.whatsapp")), PlaybackDuration.Seconds(7)),
            rule("c", Trigger.Keyword(texts = listOf("urgent"), packageNames = listOf("com.slack")), PlaybackDuration.Loops(3)),
            rule("d", Trigger.Any, PlaybackDuration.Seconds(2)),
        )
        store.save(rules)

        assertEquals(rules, RuleStore(context).load())
    }

    @Test
    fun `per-rule render options round trip`() {
        val options = MatrixRenderOptions(brightness = 80, gamma = 2.2f, threshold = 100, invert = true)
        store.save(listOf(rule("a", Trigger.Any, PlaybackDuration.Seconds(3)).copy(options = options)))

        assertEquals(options, store.load().single().options)
    }

    @Test
    fun `upsert adds then replaces by id`() {
        store.upsert(rule("a", Trigger.Any, PlaybackDuration.Seconds(3)))
        assertEquals(1, store.load().size)

        store.upsert(rule("a", Trigger.IncomingCall(), PlaybackDuration.WhileOngoing))
        assertEquals(1, store.load().size)
        assertEquals(Trigger.IncomingCall(), store.load().single().trigger)
    }

    @Test
    fun `delete and setEnabled target one rule`() {
        store.save(
            listOf(
                rule("a", Trigger.Any, PlaybackDuration.Seconds(3)),
                rule("b", Trigger.IncomingCall(), PlaybackDuration.WhileOngoing),
            )
        )

        store.setEnabled("a", false)
        assertFalse(store.load().first { it.id == "a" }.enabled)
        assertTrue(store.load().first { it.id == "b" }.enabled)

        store.delete("a")
        assertEquals(listOf("b"), store.load().map { it.id })
    }

    @Test
    fun `a corrupt rules file yields an empty list rather than crashing the listener`() {
        context.filesDir.resolve("rules.json").writeText("{ not json at all")
        assertTrue(store.load().isEmpty())
    }

    @Test
    fun `a legacy app rule is rewritten as a keyword rule on load`() {
        // Trigger.App was merged into Keyword. Old files must keep working rather than
        // throwing, which would take the whole rules list with them.
        context.filesDir.resolve("rules.json").writeText(
            """[{"id":"a","name":"WA","trigger":{"type":"app","packageName":"com.whatsapp"},
               "gifId":"g","duration":{"type":"seconds","value":3},"enabled":true}]"""
        )

        val trigger = store.load().single().trigger as Trigger.Keyword
        assertEquals(listOf("com.whatsapp"), trigger.packageNames)
        assertEquals("", trigger.text)
    }

    @Test
    fun `a legacy single-app keyword rule keeps its app after multi-select`() {
        // The old field must not be silently dropped: that would widen the rule from one app
        // to every app without the user touching it.
        context.filesDir.resolve("rules.json").writeText(
            """[{"id":"a","name":"WA","trigger":{"type":"keyword","text":"urgent",
               "packageName":"com.whatsapp"},"gifId":"g",
               "duration":{"type":"seconds","value":3},"enabled":true}]"""
        )

        val trigger = store.load().single().trigger as Trigger.Keyword
        assertEquals(listOf("com.whatsapp"), trigger.packageNames)
        assertNull(trigger.packageName)

        // The single keyword moves to the list the same way the single app does, and the legacy
        // field is cleared so the rule stops carrying two sources of truth.
        assertEquals(listOf("urgent"), trigger.texts)
        assertEquals("", trigger.text)
        assertEquals(listOf("urgent"), trigger.keywords)
    }

    @Test
    fun `a rule written with several keywords survives a save and load`() {
        val saved = Rule(
            id = "m",
            name = "Deploys",
            trigger = Trigger.Keyword(texts = listOf("deploy", "failed")),
            gifId = "g",
            duration = PlaybackDuration.Seconds(3),
        )
        store.save(listOf(saved))

        val trigger = store.load().single().trigger as Trigger.Keyword
        assertEquals(listOf("deploy", "failed"), trigger.texts)
        assertEquals(listOf("deploy", "failed"), trigger.keywords)
    }

    @Test
    fun `a legacy single-caller rule keeps its caller after the list migration`() {
        // Same trap as the single-app rule above: dropping the old field would widen "when Alice
        // calls" into "when anyone calls", silently, on a rule the user never opened.
        context.filesDir.resolve("rules.json").writeText(
            """[{"id":"a","name":"Alice","trigger":{"type":"call","caller":"Alice"},
               "gifId":"g","duration":{"type":"ongoing"},"enabled":true}]"""
        )

        val trigger = store.load().single().trigger as Trigger.IncomingCall
        assertEquals(listOf("Alice"), trigger.names)
        assertNull(trigger.caller)
        assertEquals(listOf("Alice"), trigger.callers)
    }

    @Test
    fun `a call rule with no caller stays generic through the migration`() {
        // "Any call" must not acquire a name out of nowhere, and must not be rewritten at all —
        // migrate returns it unchanged so the load cache is not dropped for nothing.
        context.filesDir.resolve("rules.json").writeText(
            """[{"id":"a","name":"Calls","trigger":{"type":"call"},
               "gifId":"g","duration":{"type":"ongoing"},"enabled":true}]"""
        )

        val trigger = store.load().single().trigger as Trigger.IncomingCall
        assertEquals(emptyList<String>(), trigger.names)
        assertNull(trigger.caller)
        assertEquals(emptyList<String>(), trigger.callers)
    }

    @Test
    fun `a rule written with several callers survives a save and load`() {
        val saved = Rule(
            id = "f",
            name = "Family",
            trigger = Trigger.IncomingCall(names = listOf("Mum", "Dad")),
            gifId = "g",
            duration = PlaybackDuration.WhileOngoing,
        )
        store.save(listOf(saved))

        val trigger = store.load().single().trigger as Trigger.IncomingCall
        assertEquals(listOf("Mum", "Dad"), trigger.names)
        assertEquals(listOf("Mum", "Dad"), trigger.callers)
    }
}
