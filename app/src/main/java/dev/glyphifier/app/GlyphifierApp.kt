package dev.glyphifier.app

import android.app.Application
import android.util.Log
import dev.glyphifier.app.gif.Matrix
import dev.glyphifier.app.glyph.GlyphDevice

/**
 * Exists for one job: fix the panel geometry before anything can read it.
 *
 * [Matrix] used to be compile-time constants. It is now resolved from the hardware, and three
 * separate things start this process — the Activity, the notification listener and the Glyph Toy,
 * each of which the system may launch first and none of which is guaranteed to have run. Doing it
 * in all three would be three chances to forget one; `Application.onCreate` is the single point
 * that is guaranteed to run before any of them.
 *
 * Deliberately the only thing here. An `Application` is a tempting place to hang initialisation
 * that then runs on every cold start whether it is needed or not, and this app's whole disposition
 * is to hold nothing open and do nothing until a notification arrives.
 */
class GlyphifierApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val device = GlyphDevice.kind
        Matrix.configure(device.matrixLength)
        Log.d(TAG, "device=${device.label} matrix=${Matrix.WIDTH}x${Matrix.HEIGHT}")
    }

    private companion object {
        private const val TAG = "Glyphifier"
    }
}
