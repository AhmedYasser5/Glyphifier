package dev.glyphifier.app.glyph

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log

/**
 * Reads the device state [PanelConflicts] decides on.
 *
 * Nothing here is written back — the app warns and links to Settings rather than editing the user's
 * sound configuration — and nothing here needs a permission. But "no permission" is **not** the same
 * as "always readable", which a previous version of this comment claimed and which shipped a crash.
 *
 * Since Android 12 a settings key falls into one of three groups:
 * - a public `@Readable` constant — always fine. `Settings.System.RINGTONE` and `NOTIFICATION_SOUND`
 *   are these.
 * - a name the framework has never heard of — also fine, and it is why Nothing's own
 *   `nt_generative_*`, `led_*` and `Separate_Ringtones` read without trouble on a Phone (3) and
 *   simply return the default on anyone else's phone.
 * - a framework-known key marked `@hide` — **refused**, and refused by throwing `SecurityException`
 *   at the call site rather than returning null. `ringtone_sim2` is one of these.
 *
 * There is no way to ask which group a key is in, so every read here is guarded and so is
 * [detect] itself. This class is advisory: it exists to explain why a rule looks broken, and it must
 * never be able to *be* the reason. It was called from `MainViewModel`'s constructor, so one refused
 * key took the whole app down before it drew a frame.
 */
class PanelConflictReader(context: Context) {

    private val resolver = context.contentResolver
    private val ownPackage = context.packageName

    fun detect(): List<PanelConflict> = try {
        PanelConflicts.detect(
            ringtoneUri = string(Settings.System.RINGTONE),
            notificationSoundUri = string(Settings.System.NOTIFICATION_SOUND),
            generativeRingtone = secureFlag(KEY_GENERATIVE_RINGTONE),
            generativeNotification = secureFlag(KEY_GENERATIVE_NOTIFICATION),
            ringtoneSoundOnly = globalFlag(KEY_RINGTONE_SOUND_ONLY),
            notificationSoundOnly = globalFlag(KEY_NOTIFICATION_SOUND_ONLY),
            rivalPackages = rivalGlyphListeners(),
            ringtoneUriSim2 = if (separateRingtones) string(KEY_RINGTONE_SIM2) else null,
            generativeRingtoneSim2 = separateRingtones && secureFlag(KEY_GENERATIVE_RINGTONE_SIM2),
        )
    } catch (e: Exception) {
        // Reporting nothing is the right failure: "we could not check" must read as a quiet Setup
        // screen, never as a crash and never as an invented conflict.
        Log.w(TAG, "could not read the panel conflict settings", e)
        emptyList()
    }

    /**
     * Whether the two SIMs have their own ringtones, in which case the second one must be read too.
     *
     * Off by default, so a single-SIM phone reads nothing extra and behaves exactly as before.
     */
    private val separateRingtones: Boolean
        get() = globalFlag(KEY_SEPARATE_RINGTONES)

    /** `Settings.System` string, or null if this build refuses the key. */
    private fun string(key: String): String? = read { Settings.System.getString(resolver, key) }

    /**
     * Runs [read], turning a refusal into "unknown".
     *
     * Catching broadly on purpose. `SecurityException` is the documented refusal, but this runs on
     * OEM builds whose settings provider is not the stock one, and the only acceptable outcome for
     * a diagnostic is that it stays quiet.
     */
    private fun <T> read(read: () -> T?): T? = try {
        read()
    } catch (e: Exception) {
        Log.d(TAG, "settings read refused", e)
        null
    }

    /**
     * Other apps holding notification access that look like Glyph apps.
     *
     * Matched on the string `glyph` appearing in the package or the listener class, which is a
     * heuristic rather than a registry — there is no way to ask an app whether it drives the
     * matrix. It is a good heuristic in practice: it catches `com.nothing.glyphnotification`,
     * `com.anand.glyphgiftoy`, `com.pauwma.glyphmuseum` and `com.pauwma.glyphbeat`, all of which
     * were found competing with this app on the developer's own phone and none of which showed up
     * in any system log, because they write through `setAppMatrixFrame` exactly as we do.
     *
     * A false positive costs the user one line of text they can ignore; a false negative costs
     * them an evening. Biased accordingly.
     */
    fun rivalGlyphListeners(): List<String> {
        val enabled = read { Settings.Secure.getString(resolver, ENABLED_NOTIFICATION_LISTENERS) }
            ?: return emptyList()
        return enabled.split(':')
            .mapNotNull { ComponentName.unflattenFromString(it) }
            .filter { it.packageName != ownPackage }
            .filter { it.packageName.contains(GLYPH, true) || it.className.contains(GLYPH, true) }
            .map { it.packageName }
            .distinct()
    }

    private fun secureFlag(key: String) = read { Settings.Secure.getInt(resolver, key, 0) } == 1

    private fun globalFlag(key: String) = read { Settings.Global.getInt(resolver, key, 0) } == 1

    private companion object {
        private const val TAG = "Glyphifier"
        private const val GLYPH = "glyph"

        /** `Settings.Secure.ENABLED_NOTIFICATION_LISTENERS` is hidden, so it is named directly. */
        private const val ENABLED_NOTIFICATION_LISTENERS = "enabled_notification_listeners"

        private const val KEY_GENERATIVE_RINGTONE = "nt_generative_ringtone_enable"
        private const val KEY_GENERATIVE_NOTIFICATION = "nt_generative_notification_enable"

        /**
         * The second SIM's ringtone — **which this app is not allowed to read.**
         *
         * The reasoning still holds: `Settings.System.RINGTONE` speaks only for SIM 1, and on a
         * dual-SIM Phone (3) with `Separate_Ringtones` on, a call arriving on SIM 2 plays
         * `ringtone_sim2` with its own `nt_generative_ringtone_enable_sim2`. The call that started
         * this whole investigation was "Incoming call via SIM 2", and both of the developer's SIMs
         * happened to hold the same sound, which hid the gap.
         *
         * But `ringtone_sim2` is a framework-known `@hide` key, so reading it throws
         * `SecurityException` — it shipped, and crashed the app on launch. It is kept, behind the
         * guard in [read], for three reasons: the refusal is per-build and this may be readable
         * elsewhere; `PanelConflicts` handles the pair correctly and is tested; and deleting it
         * would erase the record and invite someone to add it again as a missing feature.
         *
         * **The user-visible consequence is that the ringtone conflict speaks for SIM 1 only**, and
         * the Setup copy has to say so rather than implying it checked "your ringtone".
         *
         * There is no `led_default_ringtone_sound_mode_sim2` — the generative Sound-only mode is
         * global — so the same flag governs both.
         */
        private const val KEY_RINGTONE_SIM2 = "ringtone_sim2"
        private const val KEY_GENERATIVE_RINGTONE_SIM2 = "nt_generative_ringtone_enable_sim2"
        private const val KEY_SEPARATE_RINGTONES = "Separate_Ringtones"

        /**
         * The *global* Sound-only switches, which is what NtAudioGlyphServiceImpl reads as
         * `RingSoundOnly`/`NotiSoundOnly`. They govern generated sounds, where the per-URI
         * `soundOnly` parameter does not exist.
         */
        private const val KEY_RINGTONE_SOUND_ONLY = "led_default_ringtone_sound_mode"
        private const val KEY_NOTIFICATION_SOUND_ONLY = "led_notification_mode"

        // `Settings.Global.led_effect_call_enalbe` (Nothing's typo) was read here once, as a
        // "Nothing's call glyph is on" conflict. It is dead on the Phone (3): a grep of every jar
        // and apk on the device finds it only in framework.jar, where the constant is declared,
        // and SettingsProvider.apk, which holds its default. Nothing reads it — not SystemUI, not
        // NothingSettings, not services.jar, not nt-services.jar. It is a Phone (1)/(2) leftover
        // from when the Glyph strips lit for calls, and reporting it sent the user to a switch
        // that changes nothing. The real call gate is Telecom's own `soundOnly` check; see
        // PanelConflicts.carriesGlyph.
    }
}
