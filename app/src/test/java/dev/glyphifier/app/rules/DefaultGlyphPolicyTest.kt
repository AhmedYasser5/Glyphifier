package dev.glyphifier.app.rules

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic — no Robolectric. */
class DefaultGlyphPolicyTest {

    private fun event(
        packageName: String = "com.slack",
        isCall: Boolean = false,
    ) = NotificationEvent(
        key = "k",
        packageName = packageName,
        title = "Someone",
        text = "Something",
        category = if (isCall) NotificationEvent.CATEGORY_CALL else "msg",
    )

    @Test
    fun `everything off fires nothing`() {
        val scope = DefaultGlyphScope()
        assertTrue(scope.isOff)
        assertFalse(DefaultGlyphPolicy.allows(scope, event()))
        assertFalse(DefaultGlyphPolicy.allows(scope, event(isCall = true)))
    }

    @Test
    fun `calls on does not turn notifications on`() {
        val scope = DefaultGlyphScope(calls = true)
        assertTrue(DefaultGlyphPolicy.allows(scope, event(isCall = true)))
        assertFalse(DefaultGlyphPolicy.allows(scope, event()))
    }

    @Test
    fun `notifications on does not turn calls on`() {
        val scope = DefaultGlyphScope(notifications = true)
        assertTrue(DefaultGlyphPolicy.allows(scope, event()))
        assertFalse(DefaultGlyphPolicy.allows(scope, event(isCall = true)))
    }

    @Test
    fun `an excluded app gets no notification glyph`() {
        val scope = DefaultGlyphScope(
            notifications = true,
            excludedPackages = setOf("com.slack"),
        )
        assertFalse(DefaultGlyphPolicy.allows(scope, event(packageName = "com.slack")))
        assertTrue(DefaultGlyphPolicy.allows(scope, event(packageName = "com.whatsapp")))
    }

    @Test
    fun `an excluded app gets no call glyph either`() {
        // This used to assert the opposite, on the reasoning that a call's glyph is invisible
        // behind the ringtone light anyway. That only holds on a phone which has *not* turned on
        // Sound only — which is the very thing the Setup screen tells people to do, so the app was
        // reasoning from a phone that had ignored its own advice.
        val scope = DefaultGlyphScope(
            calls = true,
            notifications = true,
            excludedPackages = setOf("com.whatsapp"),
        )
        assertFalse(DefaultGlyphPolicy.allows(scope, event("com.whatsapp", isCall = true)))
        assertFalse(DefaultGlyphPolicy.allows(scope, event("com.whatsapp")))
        // ...and only that app.
        assertTrue(DefaultGlyphPolicy.allows(scope, event("com.signal", isCall = true)))
    }

    @Test
    fun `excluding an app cannot switch a scope on`() {
        // The list only ever subtracts. With calls off, an app being absent from the list must not
        // read as permission — that would make the list the thing enabling the feature.
        val scope = DefaultGlyphScope(notifications = true, excludedPackages = setOf("com.slack"))
        assertFalse(DefaultGlyphPolicy.allows(scope, event("com.whatsapp", isCall = true)))
    }

    @Test
    fun `isOff ignores the exclusion list`() {
        // Excluding apps is not a way to turn the feature on, and the UI hides the picker on
        // isOff — if the list counted, the picker would hide itself the moment it was used.
        // RulesScreen gates the picker on !isOff for exactly this reason.
        assertTrue(DefaultGlyphScope(excludedPackages = setOf("com.slack")).isOff)
        assertFalse(DefaultGlyphScope(calls = true).isOff)
        assertFalse(DefaultGlyphScope(notifications = true).isOff)
    }
}
