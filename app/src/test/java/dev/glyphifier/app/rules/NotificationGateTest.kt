package dev.glyphifier.app.rules

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationGateTest {

    private val own = "dev.glyphifier.app"

    private fun event(
        pkg: String = "com.whatsapp",
        category: String? = null,
        groupSummary: Boolean = false,
    ) = NotificationEvent(
        key = "k|$pkg",
        packageName = pkg,
        category = category,
        isGroupSummary = groupSummary,
    )

    private fun gate(
        event: NotificationEvent,
        rulesEnabled: Boolean = true,
        screenOffOnly: Boolean = true,
        screenOn: Boolean = false,
        saverEnabled: Boolean = false,
        saverOn: Boolean = false,
        glyphEnabled: Boolean = true,
    ) = NotificationGate.evaluate(
        event, own, rulesEnabled, screenOffOnly, screenOn, saverEnabled, saverOn, glyphEnabled,
    )

    private fun call(groupSummary: Boolean = false) =
        event(category = NotificationEvent.CATEGORY_CALL, groupSummary = groupSummary)

    @Test
    fun `allowed with the screen off`() {
        assertEquals(GateResult.ALLOW, gate(event()))
    }

    @Test
    fun `our own notifications never loop back`() {
        assertEquals(GateResult.OWN_NOTIFICATION, gate(event(pkg = own)))
    }

    @Test
    fun `group summaries are skipped`() {
        assertEquals(GateResult.GROUP_SUMMARY, gate(event(groupSummary = true)))
    }

    @Test
    fun `the master switch wins`() {
        assertEquals(GateResult.RULES_DISABLED, gate(event(), rulesEnabled = false))
        assertEquals(GateResult.RULES_DISABLED, gate(call(), rulesEnabled = false))
    }

    @Test
    fun `a normal notification is suppressed while the screen is on`() {
        assertEquals(GateResult.SCREEN_ON, gate(event(), screenOn = true))
    }

    @Test
    fun `a call is allowed even with the screen on`() {
        // The whole point: a ringing call turns the screen on before we get here, so applying
        // the screen-off rule to calls would silence them.
        assertEquals(GateResult.ALLOW, gate(call(), screenOn = true))
    }

    @Test
    fun `turning the screen-off rule off allows everything`() {
        assertEquals(GateResult.ALLOW, gate(event(), screenOffOnly = false, screenOn = true))
    }

    @Test
    fun `a call posted as a group summary is still a call`() {
        // WhatsApp, Telegram and Signal post their incoming-call notification *as* a group
        // summary — `groupKey=call_notification_group` with FLAG_GROUP_SUMMARY set. Skipping
        // every summary made call rules impossible for exactly the apps this feature exists to
        // cover, and it failed silently: the notification was dropped before anything logged it.
        assertEquals(GateResult.ALLOW, gate(call(groupSummary = true)))
        assertEquals(GateResult.ALLOW, gate(call(groupSummary = true), screenOn = true))
    }

    @Test
    fun `the summary skip still applies to everything that is not a call`() {
        // The exemption is for calls only; the "3 new messages" umbrella is still noise.
        assertEquals(GateResult.GROUP_SUMMARY, gate(event(groupSummary = true)))
    }

    @Test
    fun `our own notifications win even when they are calls`() {
        assertEquals(
            GateResult.OWN_NOTIFICATION,
            gate(event(pkg = own, category = NotificationEvent.CATEGORY_CALL), screenOn = true),
        )
    }

    @Test
    fun `battery saver pauses everything, calls included`() {
        // Unlike the screen-off rule, this is an explicit "conserve power" signal from the user.
        assertEquals(GateResult.BATTERY_SAVER, gate(event(), saverEnabled = true, saverOn = true))
        assertEquals(GateResult.BATTERY_SAVER, gate(call(), saverEnabled = true, saverOn = true))
    }

    @Test
    fun `switching the glyph off stops everything, calls included`() {
        // Wider than the rules switch: this one says the app may not light the panel at all.
        assertEquals(GateResult.GLYPH_DISABLED, gate(event(), glyphEnabled = false))
        assertEquals(GateResult.GLYPH_DISABLED, gate(call(), glyphEnabled = false))
        // ...and the call exemption from the screen-off rule cannot rescue it either.
        assertEquals(
            GateResult.GLYPH_DISABLED,
            gate(call(), glyphEnabled = false, screenOn = true),
        )
    }

    @Test
    fun `the glyph switch outranks the rules switch`() {
        // Both off must report the wider reason, or the log sends you looking at the wrong toggle.
        assertEquals(
            GateResult.GLYPH_DISABLED,
            gate(event(), glyphEnabled = false, rulesEnabled = false),
        )
    }

    @Test
    fun `the glyph switch still yields to the checks that come before it`() {
        // Our own notifications and group summaries are dropped for reasons that have nothing to
        // do with user settings, so they must keep reporting their own cause.
        assertEquals(GateResult.OWN_NOTIFICATION, gate(event(pkg = own), glyphEnabled = false))
        assertEquals(
            GateResult.GROUP_SUMMARY,
            gate(event(groupSummary = true), glyphEnabled = false),
        )
    }

    @Test
    fun `leaving the glyph switch on changes nothing`() {
        assertEquals(GateResult.ALLOW, gate(event(), glyphEnabled = true))
        assertEquals(GateResult.RULES_DISABLED, gate(event(), rulesEnabled = false))
    }

    @Test
    fun `battery saver is ignored when the setting is off`() {
        assertEquals(GateResult.ALLOW, gate(event(), saverEnabled = false, saverOn = true))
    }

    @Test
    fun `the setting does nothing while battery saver is off`() {
        assertEquals(GateResult.ALLOW, gate(event(), saverEnabled = true, saverOn = false))
    }
}
