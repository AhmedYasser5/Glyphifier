package dev.glyphifier.app.gif

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Persistence of the shared render defaults, with the emphasis on upgrades.
 *
 * A settings migration that goes wrong is invisible — the panel just renders differently one day
 * — so these assert against prefs written exactly the way an older build wrote them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GifSettingsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun prefs() = context.getSharedPreferences("glyphifier", Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        prefs().edit().clear().commit()
    }

    @Test
    fun `a fresh install follows the system glyph brightness`() {
        assertEquals(BrightnessMode.SYSTEM, GifSettings(context).options.brightnessMode)
    }

    @Test
    fun `an upgrade that had dimmed the panel keeps that level`() {
        // Exactly what an older build left behind: a brightness, and no mode key at all.
        // Defaulting blindly to SYSTEM here would throw the user's tuning away and jump the
        // panel to full the first time they opened the app.
        prefs().edit().putInt("brightness", 96).commit()

        val options = GifSettings(context).options
        assertEquals(BrightnessMode.FIXED, options.brightnessMode)
        assertEquals(96, options.brightness)
    }

    @Test
    fun `an upgrade that had never dimmed follows the system`() {
        prefs().edit().putInt("brightness", 255).commit()
        assertEquals(BrightnessMode.SYSTEM, GifSettings(context).options.brightnessMode)
    }

    @Test
    fun `an unrecognised stored mode falls back rather than throwing`() {
        prefs().edit().putString("brightness_mode", "SOMETHING_ELSE").commit()
        assertEquals(BrightnessMode.SYSTEM, GifSettings(context).options.brightnessMode)

        prefs().edit().putString("auto_levels", "NOPE").commit()
        assertEquals(AutoLevels.GLOBAL, GifSettings(context).options.autoLevels)
    }

    @Test
    fun `every option round-trips`() {
        val settings = GifSettings(context)
        val written = MatrixRenderOptions(
            brightness = 111,
            gamma = 1.75f,
            threshold = 140,
            invert = true,
            autoLevels = AutoLevels.ADAPTIVE,
            dither = true,
            brightnessMode = BrightnessMode.AUTO,
        )
        settings.options = written

        assertEquals(written, GifSettings(context).options)
    }

    @Test
    fun `choosing auto does not discard the fixed level behind it`() {
        // Switching to Auto and back must not silently reset the level the user had chosen.
        val settings = GifSettings(context)
        settings.options = MatrixRenderOptions(brightness = 80, brightnessMode = BrightnessMode.FIXED)
        settings.options = settings.options.copy(brightnessMode = BrightnessMode.AUTO)

        val back = GifSettings(context).options.copy(brightnessMode = BrightnessMode.FIXED)
        assertEquals(80, back.brightness)
    }
}
