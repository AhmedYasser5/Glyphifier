package dev.glyphifier.app.gif

import android.content.Context

/**
 * Global render settings, plus which GIF the Glyph Toy shows.
 *
 * Persisted so the notification listener and the Toy render the same way the in-app preview
 * does — they run in different contexts and cannot ask the UI.
 */
class GifSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var options: MatrixRenderOptions
        get() = MatrixRenderOptions(
            brightness = prefs.getInt(KEY_BRIGHTNESS, 255),
            gamma = prefs.getFloat(KEY_GAMMA, 1.0f),
            threshold = prefs.getInt(KEY_THRESHOLD, NO_THRESHOLD).takeIf { it != NO_THRESHOLD },
            invert = prefs.getBoolean(KEY_INVERT, false),
            autoLevels = readAutoLevels(),
            dither = prefs.getBoolean(KEY_DITHER, false),
            brightnessMode = readBrightnessMode(),
        )
        set(value) {
            prefs.edit()
                .putInt(KEY_BRIGHTNESS, value.brightness)
                .putFloat(KEY_GAMMA, value.gamma)
                .putInt(KEY_THRESHOLD, value.threshold ?: NO_THRESHOLD)
                .putBoolean(KEY_INVERT, value.invert)
                .putString(KEY_AUTO_LEVELS, value.autoLevels.name)
                .putBoolean(KEY_DITHER, value.dither)
                .putString(KEY_BRIGHTNESS_MODE, value.brightnessMode.name)
                .apply()
        }

    /** Falls back to the default rather than throwing if the stored name is not a known mode. */
    private fun readAutoLevels(): AutoLevels {
        val stored = prefs.getString(KEY_AUTO_LEVELS, null) ?: return AutoLevels.GLOBAL
        return AutoLevels.entries.firstOrNull { it.name == stored } ?: AutoLevels.GLOBAL
    }

    /**
     * Reads the brightness mode, inferring one for settings saved before modes existed.
     *
     * Absent means an older build wrote these prefs, where [KEY_BRIGHTNESS] was the only control.
     * A stored 255 was "no dimming", which is exactly [BrightnessMode.SYSTEM]; anything lower was
     * a deliberate choice to dim, which is [BrightnessMode.FIXED]. Defaulting blindly to SYSTEM
     * would silently throw away a brightness the user had already tuned.
     */
    private fun readBrightnessMode(): BrightnessMode {
        val stored = prefs.getString(KEY_BRIGHTNESS_MODE, null)
            ?: return if (prefs.getInt(KEY_BRIGHTNESS, 255) < 255) BrightnessMode.FIXED
            else BrightnessMode.SYSTEM
        return BrightnessMode.entries.firstOrNull { it.name == stored } ?: BrightnessMode.SYSTEM
    }

    /** GIF shown by the Glyph Toy. Null falls back to the bundled sample. */
    var toyGifId: String?
        get() = prefs.getString(KEY_TOY_GIF, null)
        set(value) = prefs.edit().putString(KEY_TOY_GIF, value).apply()

    private companion object {
        private const val PREFS = "glyphifier"
        private const val KEY_BRIGHTNESS = "brightness"
        private const val KEY_GAMMA = "gamma"
        private const val KEY_THRESHOLD = "threshold"
        private const val KEY_INVERT = "invert"
        private const val KEY_AUTO_LEVELS = "auto_levels"
        private const val KEY_DITHER = "dither"
        private const val KEY_BRIGHTNESS_MODE = "brightness_mode"
        private const val KEY_TOY_GIF = "toy_gif_id"

        /** SharedPreferences has no nullable int; -1 stands in for "no threshold". */
        private const val NO_THRESHOLD = -1
    }
}
