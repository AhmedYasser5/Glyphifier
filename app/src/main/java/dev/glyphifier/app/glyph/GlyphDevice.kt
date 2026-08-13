package dev.glyphifier.app.glyph

import android.util.Log
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph

/**
 * Which Nothing phone this is, and therefore what the app can do on it.
 *
 * Read out of `glyph-matrix-sdk-2.0.aar` with `javap` rather than from memory, because the naming
 * is a trap. The SDK knows ten devices and **only two of them have a matrix** — those two are
 * also the only ones carrying a `_MATRIX_LENGTH`, where the rest have a channel `_SIZE`:
 *
 * | Constant | Model | Panel |
 * |---|---|---|
 * | `DEVICE_23112` | `A024` — Phone (3) | 25x25 matrix |
 * | `DEVICE_25111p` | `A069P` — Phone (4a) Pro | 13x13 matrix |
 * | `DEVICE_25111` | `A069` — Phone (4a) | 6-channel Glyph strip |
 * | `DEVICE_25131` | Phone (4b) | Glyph strip |
 * | `DEVICE_20111/22111/23111/23113/24111` | A063/A065/A142/A142P/A059 | strips, 15–36 channels |
 *
 * **The base Phone (4a) is not a smaller Phone (4a) Pro** — it has no matrix at all, and
 * `Common.getDeviceMatrixLength()` returns 0 for it. A phone with Glyph strips cannot display
 * anything this app produces, and saying so plainly is the point of [Kind.GLYPH_STRIPS]: it is
 * the case most likely to be mistaken for the app being broken.
 *
 * Registering the wrong constant is the failure this exists to prevent. `register()` returns
 * without throwing and every subsequent frame push is a silent no-op, so it looks exactly like a
 * working app in front of a dead panel.
 */
object GlyphDevice {

    enum class Kind(val label: String, val matrixLength: Int) {
        PHONE_3("Phone (3)", 25),
        PHONE_4A_PRO("Phone (4a) Pro", 13),

        /** A Nothing phone, but one whose Glyph Interface is light strips rather than a matrix. */
        GLYPH_STRIPS("Glyph strips, no matrix", 0),

        /** Not a Nothing phone, or one newer than this SDK. */
        UNSUPPORTED("Unsupported", 0),
    }

    /**
     * Resolved once. The hardware cannot change under a running process, and the SDK reads
     * `Build.MODEL`, so re-asking would only cost time.
     */
    val kind: Kind by lazy { detect() }

    val hasMatrix: Boolean get() = kind.matrixLength > 0

    /**
     * The constant to pass to `register()`, or null when this phone has no matrix.
     *
     * Null means **do not register at all**, rather than registering something and hoping.
     */
    val sdkDevice: String?
        get() = when (kind) {
            Kind.PHONE_3 -> Glyph.DEVICE_23112
            Kind.PHONE_4A_PRO -> Glyph.DEVICE_25111p
            else -> null
        }

    private fun detect(): Kind = try {
        when {
            Common.is23112() -> Kind.PHONE_3
            Common.is25111p() -> Kind.PHONE_4A_PRO
            // Every other `is*` the SDK offers is a strip phone. Checked after the two matrix
            // devices because `is25111()` is true for the base Phone (4a), whose Pro sibling is a
            // *different* check — getting that order wrong would call a matrix phone strip-only.
            Common.is20111() || Common.is22111() || Common.is23111() ||
                Common.is24111() || Common.is23113() || Common.is25111() -> Kind.GLYPH_STRIPS

            else -> Kind.UNSUPPORTED
        }
    } catch (e: Throwable) {
        // The SDK is a vendor jar reading system properties. It has no business taking the app
        // down, and a wrong answer here only ever means "no panel" — which is already a state the
        // whole app handles.
        Log.w(TAG, "could not identify the device; assuming no Glyph Matrix", e)
        Kind.UNSUPPORTED
    }

    private const val TAG = "Glyphifier"
}
