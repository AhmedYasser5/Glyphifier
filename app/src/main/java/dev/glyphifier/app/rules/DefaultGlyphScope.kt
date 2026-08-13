package dev.glyphifier.app.rules

/**
 * When a generated glyph is allowed to fire for something no rule matched.
 *
 * Was a single boolean, which made the feature all-or-nothing: on meant every notification from
 * every app lit the panel, which is a different attention and power profile than most people want.
 *
 * @param calls ringing calls, whichever app they came from.
 * @param notifications everything that is not a call.
 * @param excludedPackages apps that get no generated glyph at all, calls included; see
 *   [DefaultGlyphPolicy].
 */
data class DefaultGlyphScope(
    val calls: Boolean = false,
    val notifications: Boolean = false,
    val excludedPackages: Set<String> = emptySet(),
) {
    /** Nothing can fire. Worth checking before doing any work, and before showing the app list. */
    val isOff: Boolean get() = !calls && !notifications
}

/**
 * Decides whether an unmatched notification gets a generated glyph.
 *
 * Android-free so it unit-tests on the JVM, like [RuleMatcher], [NotificationGate] and
 * [CallState].
 *
 * **Per-SIM scoping was asked for and is not possible.** Nothing tells a notification listener
 * which SIM a call arrived on: `SubscriptionManager` and `TelephonyManager` need
 * `READ_PHONE_STATE` and even then describe the *device's* SIMs rather than the call in hand, and
 * the per-call `PhoneAccountHandle` reaches only an `InCallService`, which means being the default
 * dialer. The one permission-free signal is whatever the dialer happens to write into the
 * notification text, which is dialer-specific and localised — the same objection [CallState]
 * records about matching "Answer"/"Decline" action titles. So calls are one switch.
 */
object DefaultGlyphPolicy {

    /**
     * **The exclusion list applies to calls as well as notifications.**
     *
     * It used to cover notifications only, and that carried a standing comment saying the omission
     * was deliberate: a call's generated glyph is already losing the panel to the ringtone light
     * for as long as the sound plays — light 103 at ordinal 10023 against this app's 123 at 10016 —
     * so excluding an app's calls would mostly exclude something invisible anyway.
     *
     * The premise is false for the setup this app actively recommends. Turning on **Sound only**
     * stops the ringtone light opening at all, which is the entire point of the ringtone conflict
     * on the Setup screen; on a phone that has taken that advice — including the developer's, where
     * `led_default_ringtone_sound_mode=1` — call glyphs do get the panel and are worth being able
     * to skip. The old reasoning described a phone that had ignored the app's own instructions.
     *
     * So the check is hoisted out of the notification branch and applies to both. It still cannot
     * *enable* anything: an excluded package is skipped regardless, and a non-excluded one still
     * needs its scope switch.
     */
    fun allows(scope: DefaultGlyphScope, event: NotificationEvent): Boolean =
        event.packageName !in scope.excludedPackages &&
            if (event.isCall) scope.calls else scope.notifications
}
