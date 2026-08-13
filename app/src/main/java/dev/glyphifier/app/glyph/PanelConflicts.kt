package dev.glyphifier.app.glyph

/**
 * Something on the phone that will take the Glyph Matrix away from this app.
 *
 * Ordered most- to least-likely to be the reason a rule "did not work", which is also the order
 * they are shown in.
 */
enum class PanelConflict {
    /** Another installed app is also listening to notifications and driving the matrix. */
    RIVAL_APP,

    /** The ringtone carries a Glyph pattern, which outranks us for as long as it plays. */
    RINGTONE_GLYPH,

    /** The notification sound carries a Glyph pattern. */
    NOTIFICATION_SOUND_GLYPH,
}

/**
 * Works out what is competing with us for the panel.
 *
 * **Why this exists.** Diagnosing this by hand took hours of `logcat` and eight real test calls,
 * and every single input below is readable from the app with no permission at all. When a rule
 * silently does nothing the user's reasonable conclusion is that the app is broken — so the app
 * should say what is actually happening instead of leaving them to find it.
 *
 * The decision is deliberately free of Android types, like [dev.glyphifier.app.rules.RuleMatcher]
 * and [dev.glyphifier.app.rules.NotificationGate]; [PanelConflictReader] does the reading.
 *
 * Note that none of these can be *fixed* from here — there is no priority API in the Glyph SDK,
 * and the settings involved are either system-owned or private to another app. Detection and a
 * clear explanation is the whole feature.
 *
 * **Why losing the panel is not a race.** `dumpsys lights` gives every light a fixed `ordinal`,
 * and `NtGlyphServiceImpl.invalidateLightStates` simply selects the live light with the highest
 * one. App frames land on light 123, **ordinal 10016**; the ringtone light is 103 at **10023** and
 * the notification light 102 at **10018**. Both outrank us permanently, and the SDK exposes no way
 * to choose a light. So the only thing that ever helps is stopping the competing light from
 * opening at all — which is exactly what each conflict below describes.
 */
object PanelConflicts {

    /**
     * @param ringtoneUri `Settings.System.RINGTONE`, verbatim.
     * @param notificationSoundUri `Settings.System.NOTIFICATION_SOUND`, verbatim.
     * @param generativeRingtone `Settings.Secure` `nt_generative_ringtone_enable`.
     * @param generativeNotification `Settings.Secure` `nt_generative_notification_enable`.
     * @param ringtoneSoundOnly `Settings.Global` `led_default_ringtone_sound_mode` — the *global*
     *   Sound-only switch, which is what governs a generated ringtone.
     * @param notificationSoundOnly `Settings.Global` `led_notification_mode`, the same for
     *   notification sounds.
     * @param rivalPackages packages other than ours that hold notification access and look like
     *   Glyph apps; see [PanelConflictReader.rivalGlyphListeners].
     *
     * **Generative mode is not itself a conflict**, which an earlier version got wrong and told
     * users to turn off for nothing. Which switch decides depends on the mode, because generative
     * mode *substitutes the sound*: the stored `Settings.System` URI stops being the one played, so
     * its `soundOnly` parameter stops mattering, and the global flag takes over. Both were measured
     * on a device with generative on and the global flag set, where the panel stayed ours.
     */
    fun detect(
        ringtoneUri: String?,
        notificationSoundUri: String?,
        generativeRingtone: Boolean,
        generativeNotification: Boolean,
        ringtoneSoundOnly: Boolean,
        notificationSoundOnly: Boolean,
        rivalPackages: List<String>,
        ringtoneUriSim2: String? = null,
        generativeRingtoneSim2: Boolean = false,
    ): List<PanelConflict> = buildList {
        if (rivalPackages.isNotEmpty()) add(PanelConflict.RIVAL_APP)
        // Either SIM. A dual-SIM phone with `Separate_Ringtones` on stores a second ringtone under
        // its own key with its own generative flag, and checking only the first one speaks for a
        // ringtone that may never play: the call this was diagnosed against arrived on SIM 2. Null
        // and false are the single-SIM case and cannot add a conflict on their own.
        if (playsGlyph(generativeRingtone, ringtoneSoundOnly, ringtoneUri) ||
            playsGlyph(generativeRingtoneSim2, ringtoneSoundOnly, ringtoneUriSim2)
        ) {
            add(PanelConflict.RINGTONE_GLYPH)
        }
        if (playsGlyph(generativeNotification, notificationSoundOnly, notificationSoundUri)) {
            add(PanelConflict.NOTIFICATION_SOUND_GLYPH)
        }
    }

    /**
     * Whether this sound will light the panel, given which mode the phone is in.
     *
     * Generative substitutes a generated sound for the stored one, and generated URIs carry no
     * `soundOnly` parameter at all — so reading the stored URI would always say "glyph plays" and
     * the global Sound-only switch, which is the one that actually works there, would look like it
     * did nothing. Standard mode plays the stored sound, where the parameter is the authority.
     */
    private fun playsGlyph(generative: Boolean, soundOnlyMode: Boolean, uri: String?): Boolean =
        if (generative) !soundOnlyMode else carriesGlyph(uri)

    /**
     * Whether a sound URI will play a Glyph pattern alongside its audio.
     *
     * Nothing encodes this as a `soundOnly` query parameter, written by its own Settings app when
     * you choose "Sound only" for a sound. `soundOnly=1` means audio without lights.
     *
     * **The two sounds are set on two different screens, and saying otherwise sends people to the
     * wrong one.** Verified against `NothingSettings.apk`'s own resources rather than from memory,
     * because every path written here had drifted: *Glyph Interface* → the *"Ringtone &
     * Notifications"* category → **Ringtones** (`nt_glyphs_ringtones_title`) for the ringtone, and
     * **Notifications** (`nt_glyphs_notifications_title`) → *For all apps* → *Default sound* for the
     * notification sound. There is no single switch covering both, and the copy used to claim there
     * was — it pointed the notification conflict at the ringtone screen, where changing anything
     * has no effect on notifications. The labels are also plain "Ringtones" and "Notifications";
     * neither is prefixed "Glyph".
     *
     * **It is honoured by exactly two readers**, which is why it covers the two sounds asked about
     * here and nothing else. `com.nt.server.telecom.glyphs.LedController.startLedRing` computes
     * `isLedEffectEnabled() && !isSoundOnly(uri)` and sends `light_state=off` when false, so a
     * dialer call with `soundOnly=1` never opens light 103 *and keeps its audio*.
     * `NtNotificationManagerServiceImpl.x(Uri)` does the same for notifications. A third-party app
     * that plays its own call ringtone reaches neither: the audio framework spots the track on the
     * ring stream and calls `addAudioLightRequest` directly, a path with no `soundOnly` check at
     * all. That case is not detectable from here and is covered by the Setup tab's standing note.
     *
     * **Absent counts as carrying a glyph**, which is the load-bearing case rather than a
     * defensive default: a *generated* sound URI carries no parameter at all and still plays a
     * pattern. Treating "no parameter" as safe is exactly how the Sound-only switch appeared to do
     * nothing while generative mode was on — the flag was set on a URI the system had already
     * substituted away from.
     *
     * A null or empty URI means silent, which cannot carry a glyph.
     */
    private fun carriesGlyph(uri: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        // Parsed by hand rather than with android.net.Uri to keep this JVM-testable. The parameter
        // is a plain `key=value` in the query, and Nothing writes it without escaping.
        val soundOnly = uri.substringAfter('?', "")
            .split('&')
            .firstOrNull { it.startsWith("$SOUND_ONLY=") }
            ?.substringAfter('=')
        return soundOnly != "1"
    }

    private const val SOUND_ONLY = "soundOnly"
}
