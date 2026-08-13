package dev.glyphifier.app.rules

import android.content.Context
import android.content.SharedPreferences

/** Global switches that gate the notification listener. */
class GlyphifierSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Whether the app may drive the Glyph Matrix at all.
     *
     * Wider than [rulesEnabled], which only silences notification rules: this also stops the
     * Test button, manual playback and the Glyph Toy, and drops the binding to Nothing's system
     * service. It is the switch for "leave my panel alone", where [rulesEnabled] is the switch
     * for "stop reacting to notifications".
     *
     * Checked at each entry point rather than only when the toggle is flipped, so a playback
     * started from another process component cannot slip through between the two.
     */
    var glyphEnabled: Boolean
        get() = prefs.getBoolean(KEY_GLYPH_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_GLYPH_ENABLED, value).apply()

    /**
     * When anything with no matching rule gets a generated glyph of its own.
     *
     * Off by default, and deliberately so: it turns an app that fires a few times a day into one
     * that lights the panel for every notification, which is a different power profile and a
     * different experience. It also only makes sense once nothing else is competing for the panel;
     * see `PanelConflicts` for what that means and how the Setup tab reports it.
     *
     * Read and written whole, the way `GifSettings` handles `MatrixRenderOptions`.
     */
    var defaultGlyphScope: DefaultGlyphScope
        get() = readScope()
        set(value) {
            prefs.edit()
                .putBoolean(KEY_DEFAULT_CALLS, value.calls)
                .putBoolean(KEY_DEFAULT_NOTIFICATIONS, value.notifications)
                // A fresh set, never the one getStringSet handed back: that may be the live
                // instance, and mutating it corrupts the in-memory prefs without persisting.
                .putStringSet(KEY_DEFAULT_EXCLUDED, HashSet(value.excludedPackages))
                .apply()
        }

    /**
     * Splits the old single switch across the two new ones.
     *
     * Absent keys mean an older build wrote these prefs, where one boolean covered calls *and*
     * notifications — so it applies to both, and a user who had the feature on keeps exactly what
     * they had. Writing the scope stamps both keys, so the legacy value is consulted once and
     * never again. `default_glyphs` is left on disk: removing it buys nothing and breaks a
     * downgrade. Same shape as `GifSettings.readBrightnessMode`.
     */
    private fun readScope(): DefaultGlyphScope {
        val excluded = prefs.getStringSet(KEY_DEFAULT_EXCLUDED, null).orEmpty().toSet()
        if (!prefs.contains(KEY_DEFAULT_CALLS) && !prefs.contains(KEY_DEFAULT_NOTIFICATIONS)) {
            val legacy = prefs.getBoolean(KEY_DEFAULT_GLYPHS, false)
            return DefaultGlyphScope(legacy, legacy, excluded)
        }
        return DefaultGlyphScope(
            calls = prefs.getBoolean(KEY_DEFAULT_CALLS, false),
            notifications = prefs.getBoolean(KEY_DEFAULT_NOTIFICATIONS, false),
            excludedPackages = excluded,
        )
    }

    /**
     * Imported media whose per-app variations replace the synthetic patterns, or null for those.
     *
     * A `GifEntry.id`. A stale one is harmless — `GifLibrary.animation` falls back to the bundled
     * sample for an unknown id — but the view model clears it on delete anyway, so the Setup tab
     * does not claim a source that is gone.
     */
    var defaultGlyphSourceId: String?
        get() = prefs.getString(KEY_DEFAULT_SOURCE, null)
        set(value) = prefs.edit().putString(KEY_DEFAULT_SOURCE, value).apply()

    /**
     * When on, generated glyphs are drawn fresh every time instead of per app.
     *
     * The deliberate opposite of what the generator is for: a glyph you can learn is the whole
     * point, and this gives that up for variety. Off by default, and the Setup tab says so
     * plainly rather than presenting it as a neutral choice.
     */
    var defaultGlyphsRandom: Boolean
        get() = prefs.getBoolean(KEY_DEFAULT_RANDOM, false)
        set(value) = prefs.edit().putBoolean(KEY_DEFAULT_RANDOM, value).apply()

    /** Master switch. When off, notifications are ignored entirely. */
    var rulesEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_ENABLED, value).apply()

    /**
     * When true (the default), rules only fire with the screen off.
     *
     * The panel is on the back of the phone, so playing while the user is looking at the screen
     * is wasted — and distracting.
     */
    var screenOffOnly: Boolean
        get() = prefs.getBoolean(KEY_SCREEN_OFF_ONLY, true)
        set(value) = prefs.edit().putBoolean(KEY_SCREEN_OFF_ONLY, value).apply()

    /**
     * When true (the default), rules are suspended while Android's battery saver is on.
     *
     * Riding the system setting rather than a threshold of our own means there is nothing extra
     * to tune, and it follows a decision the user has already made.
     */
    var pauseInBatterySaver: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_IN_SAVER, true)
        set(value) = prefs.edit().putBoolean(KEY_PAUSE_IN_SAVER, value).apply()

    /**
     * Watches for changes to the two kill switches, so a component that is not the UI learns about
     * them.
     *
     * The switches are flipped in the Activity but the thing that has to react — the notification
     * listener's playback — is a different object entirely, started by the system and holding no
     * reference to the UI. Riding the preference change avoids wiring the two together and works
     * regardless of which reads the value first, since the persisted setting is the authority
     * everywhere else too.
     *
     * The caller must hold the returned listener: `SharedPreferences` keeps only a weak reference,
     * so one left to the garbage collector stops firing at an unpredictable point.
     */
    fun watchKillSwitches(
        onGlyphDisabled: () -> Unit,
        onRulesDisabled: () -> Unit,
    ): SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                KEY_GLYPH_ENABLED -> if (!glyphEnabled) onGlyphDisabled()
                KEY_ENABLED -> if (!rulesEnabled) onRulesDisabled()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    fun unwatch(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private companion object {
        private const val PREFS = "glyphifier"
        private const val KEY_GLYPH_ENABLED = "glyph_enabled"
        /** Legacy single switch, still read once by [readScope] to migrate. Do not remove. */
        private const val KEY_DEFAULT_GLYPHS = "default_glyphs"
        private const val KEY_DEFAULT_CALLS = "default_glyphs_calls"
        private const val KEY_DEFAULT_NOTIFICATIONS = "default_glyphs_notifications"
        private const val KEY_DEFAULT_EXCLUDED = "default_glyphs_excluded"
        private const val KEY_DEFAULT_SOURCE = "default_glyph_source"
        private const val KEY_DEFAULT_RANDOM = "default_glyphs_random"
        private const val KEY_ENABLED = "rules_enabled"
        private const val KEY_SCREEN_OFF_ONLY = "screen_off_only"
        private const val KEY_PAUSE_IN_SAVER = "pause_in_battery_saver"
    }
}
