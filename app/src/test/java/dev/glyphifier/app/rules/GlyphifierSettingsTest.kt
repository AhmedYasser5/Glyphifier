package dev.glyphifier.app.rules

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
class GlyphifierSettingsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        context.getSharedPreferences("glyphifier", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `the glyph is enabled on a fresh install`() {
        assertTrue(GlyphifierSettings(context).glyphEnabled)
    }

    @Test
    fun `an upgrade with no stored value keeps the glyph on`() {
        // Existing users have prefs written before this switch existed. Defaulting it to off
        // would silently kill every rule they already have on the first launch after an update.
        context.getSharedPreferences("glyphifier", Context.MODE_PRIVATE)
            .edit().putBoolean("rules_enabled", true).commit()

        assertTrue(GlyphifierSettings(context).glyphEnabled)
    }

    @Test
    fun `the switch survives a restart`() {
        GlyphifierSettings(context).glyphEnabled = false
        assertFalse(GlyphifierSettings(context).glyphEnabled)

        GlyphifierSettings(context).glyphEnabled = true
        assertTrue(GlyphifierSettings(context).glyphEnabled)
    }

    @Test
    fun `the glyph switch and the rules switch are independent`() {
        // They answer different questions — "leave my panel alone" versus "stop reacting to
        // notifications" — so one must never write through to the other.
        val settings = GlyphifierSettings(context)
        settings.glyphEnabled = false

        assertTrue("turning the glyph off must not disable the rules", settings.rulesEnabled)

        settings.glyphEnabled = true
        settings.rulesEnabled = false

        assertTrue("disabling the rules must not turn the glyph off", settings.glyphEnabled)
    }

    // --- default glyph scope, and the migration off the old single switch ---

    private fun prefs() = context.getSharedPreferences("glyphifier", Context.MODE_PRIVATE)

    @Test
    fun `a fresh install has default glyphs off entirely`() {
        val scope = GlyphifierSettings(context).defaultGlyphScope
        assertFalse(scope.calls)
        assertFalse(scope.notifications)
        assertTrue(scope.isOff)
    }

    @Test
    fun `an upgrade with the old switch on keeps both kinds on`() {
        // The old boolean covered calls and notifications together, so splitting it must not
        // quietly narrow what the user already had turned on.
        prefs().edit().putBoolean("default_glyphs", true).commit()

        val scope = GlyphifierSettings(context).defaultGlyphScope
        assertTrue(scope.calls)
        assertTrue(scope.notifications)
    }

    @Test
    fun `an upgrade with the old switch off stays off`() {
        prefs().edit().putBoolean("default_glyphs", false).commit()

        val scope = GlyphifierSettings(context).defaultGlyphScope
        assertTrue(scope.isOff)
    }

    @Test
    fun `once the new scope is written the old switch is ignored`() {
        // Otherwise turning both new toggles off would spring back on next launch, because the
        // legacy key still says true.
        prefs().edit().putBoolean("default_glyphs", true).commit()
        val settings = GlyphifierSettings(context)

        settings.defaultGlyphScope = DefaultGlyphScope(calls = false, notifications = false)

        assertTrue(GlyphifierSettings(context).defaultGlyphScope.isOff)
    }

    @Test
    fun `a partly-on scope round-trips`() {
        val settings = GlyphifierSettings(context)
        settings.defaultGlyphScope = DefaultGlyphScope(calls = true, notifications = false)

        val read = GlyphifierSettings(context).defaultGlyphScope
        assertTrue(read.calls)
        assertFalse(read.notifications)
    }

    @Test
    fun `excluded packages round-trip and survive a scope change`() {
        val settings = GlyphifierSettings(context)
        settings.defaultGlyphScope = DefaultGlyphScope(
            notifications = true,
            excludedPackages = setOf("com.slack", "com.reddit.frontpage"),
        )

        val read = GlyphifierSettings(context).defaultGlyphScope
        assertEquals(setOf("com.slack", "com.reddit.frontpage"), read.excludedPackages)
    }

    @Test
    fun `the exclusion set handed back is safe to keep`() {
        // SharedPreferences may return its live instance, and a caller that mutated it would
        // corrupt prefs in memory without ever persisting. The setter stores a copy; this pins
        // that reading twice cannot be perturbed by holding on to the first result.
        val settings = GlyphifierSettings(context)
        settings.defaultGlyphScope = DefaultGlyphScope(notifications = true,
            excludedPackages = setOf("com.slack"))

        val first = GlyphifierSettings(context).defaultGlyphScope.excludedPackages
        settings.defaultGlyphScope = DefaultGlyphScope(notifications = true,
            excludedPackages = setOf("com.slack", "com.discord"))

        assertEquals(setOf("com.slack"), first)
        assertEquals(
            setOf("com.slack", "com.discord"),
            GlyphifierSettings(context).defaultGlyphScope.excludedPackages,
        )
    }

    @Test
    fun `the generated glyph source round-trips and clears`() {
        val settings = GlyphifierSettings(context)
        assertNull(settings.defaultGlyphSourceId)

        settings.defaultGlyphSourceId = "abc-123"
        assertEquals("abc-123", GlyphifierSettings(context).defaultGlyphSourceId)

        settings.defaultGlyphSourceId = null
        assertNull(GlyphifierSettings(context).defaultGlyphSourceId)
    }

    @Test
    fun `random mode is off unless asked for`() {
        assertFalse(GlyphifierSettings(context).defaultGlyphsRandom)
        GlyphifierSettings(context).defaultGlyphsRandom = true
        assertTrue(GlyphifierSettings(context).defaultGlyphsRandom)
    }
}
