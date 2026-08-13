package dev.glyphifier.app.glyph

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * One-shot read of the ambient light sensor, for [dev.glyphifier.app.gif.BrightnessMode.AUTO].
 *
 * Deliberately a single reading taken just before a playback rather than a registered listener.
 * This app idles at 0% battery precisely because it holds nothing open, and a notification's
 * animation is over in seconds — there is nothing for a continuous subscription to track.
 *
 * Every failure path returns null, which callers treat as "do not adapt" rather than "dark":
 * a phone with no light sensor, or one whose sensor is slow to report, must not end up with a
 * dimmed panel because of it.
 *
 * **Prefers the rear light sensor.** The Phone (3) carries one (`qti.sensor.light_back`) alongside
 * the usual front-facing one, and it is the right one to ask: it sits on the same face as the
 * matrix. Reading the front sensor instead would dim the panel exactly when it is most visible,
 * because a face-down phone puts the front sensor against the desk. The rear sensor is a vendor
 * type rather than [Sensor.TYPE_LIGHT], so it has to be found by string type; where it does not
 * exist the front sensor is still a reasonable approximation, and
 * [dev.glyphifier.app.gif.Brightness.MIN_AMBIENT_SCALE] bounds how wrong that can go.
 */
object AmbientLight {

    private const val TAG = "Glyphifier"

    /** Vendor string type of the rear-facing ambient light sensor. */
    private const val REAR_LIGHT_TYPE = "qti.sensor.light_back"

    /**
     * How long to wait for a reading.
     *
     * Short on purpose: this sits between a notification arriving and the panel lighting up, so
     * a slow sensor must cost a barely-visible delay rather than a missed alert.
     */
    private const val TIMEOUT_MS = 250L

    /** Current illuminance in lux, or null if unavailable within [TIMEOUT_MS]. */
    suspend fun read(context: Context): Float? {
        val manager = context.getSystemService(SensorManager::class.java) ?: return null
        val sensor = rearLightSensor(manager)
            ?: manager.getDefaultSensor(Sensor.TYPE_LIGHT)
            ?: run {
                Log.d(TAG, "No ambient light sensor; auto brightness will not adapt to the room")
                return null
            }

        val lux = withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        // Unregister first: the sensor keeps firing, and resuming twice throws.
                        manager.unregisterListener(this)
                        if (continuation.isActive) continuation.resume(event.values.firstOrNull())
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                // Also unregisters on timeout, which cancels this coroutine.
                continuation.invokeOnCancellation { manager.unregisterListener(listener) }
                manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST)
            }
        }

        // Logged because a silently-null reading and a genuinely dark room look identical from
        // the outside, and they mean opposite things: one adapts, the other deliberately does not.
        Log.d(TAG, "Ambient: ${lux ?: "no reading"} lux from ${sensor.name}")
        return lux
    }

    /**
     * The rear-facing light sensor, if this phone has one.
     *
     * Matched on string type because it is a vendor sensor with no constant in the framework, so
     * `getDefaultSensor` cannot reach it. Returning null here is not a failure — the caller falls
     * back to the front-facing sensor.
     */
    private fun rearLightSensor(manager: SensorManager): Sensor? =
        manager.getSensorList(Sensor.TYPE_ALL).firstOrNull { it.stringType == REAR_LIGHT_TYPE }
}
