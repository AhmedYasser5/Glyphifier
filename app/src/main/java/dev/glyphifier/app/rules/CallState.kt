package dev.glyphifier.app.rules

/**
 * Decides whether a call notification is ringing *right now*, as opposed to answered, missed or
 * ended.
 *
 * Android-free on purpose, like [RuleMatcher] and [NotificationGate]: the listener reads three
 * plain values off the `Notification` and the decision itself unit-tests on the JVM. It used to
 * live as a private extension inside the listener, where the only way to test it was Robolectric —
 * and it shipped broken for exactly as long as that made it awkward to cover.
 */
object CallState {

    /** `Notification.CallStyle.CALL_TYPE_INCOMING`, inlined to keep this file Android-free. */
    const val CALL_TYPE_INCOMING = 1

    /** What `extras.getInt` should be defaulted to: absent from anything that is not `CallStyle`. */
    const val CALL_TYPE_UNSET = 0

    /** `Notification.CallStyle.CALL_TYPE_ONGOING` — answered, in progress, or just ended. */
    const val CALL_TYPE_ONGOING = 2

    /** `AudioManager.MODE_RINGTONE`. */
    const val AUDIO_MODE_RINGTONE = 1

    /** Passed when the audio mode could not be read, so it decides nothing either way. */
    const val AUDIO_MODE_UNKNOWN = -1

    /**
     * @param category `Notification.category`; only `call` can ring.
     * @param hasFullScreenIntent whether `Notification.fullScreenIntent` survived to the listener.
     * @param callType `Notification.EXTRA_CALL_TYPE`, or [CALL_TYPE_UNSET] when not `CallStyle`.
     * @param audioMode `AudioManager.getMode()`, or [AUDIO_MODE_UNKNOWN].
     *
     * Two signals, because neither is reliable alone. A full-screen intent is the obvious one — a
     * ringing call is the canonical reason to have one — but the framework **strips** it when the
     * posting app lacks `USE_FULL_SCREEN_INTENT`, restricted since Android 14 and revocable per
     * app. A listener then reads null on a call that is audibly ringing, which is precisely what
     * silently disabled every call rule for WhatsApp: the guard downstream returns before matching
     * runs, so not even a "no rule matched" line is logged. The tell is on the system side —
     * `cmd appops get <pkg> USE_FULL_SCREEN_INTENT` reporting a `rejectTime`.
     *
     * `CallStyle` states it outright rather than by proxy, and is what modern call notifications
     * use. The cheap field is still checked first. Answered, ongoing and ended calls report
     * `CALL_TYPE_ONGOING`, so they stay false and cannot start playback — only end one.
     *
     * **The audio mode is the third signal, and it is the only one some dialers give.** A real
     * incoming call from `com.hb.dialer.free`, the phone's *default* dialer, was measured posting
     * `category=call` with `fullscreenIntent=null`, no `CallStyle`, and — because it reuses one
     * `ongoing_call` channel for ringing and answered alike — nothing in the notification that
     * separates the two except its action *titles* ("Answer", "Decline"). Those are localised, so
     * matching them would work in English and nowhere else. `AudioManager.getMode()` is
     * `MODE_RINGTONE` for exactly the interval a call rings, needs no permission, and is set by the
     * platform rather than the app, so it does not care which dialer is installed.
     *
     * It is deliberately the *last* signal. It describes the phone, not this notification, so on
     * its own it would call every `category=call` post ringing while any call rings — including the
     * "Call ended" update that arrives moments later. `CALL_TYPE_ONGOING` therefore short-circuits
     * ahead of it: an app that states its call is ongoing is believed over the ambient mode.
     */
    fun isRinging(
        category: String?,
        hasFullScreenIntent: Boolean,
        callType: Int,
        audioMode: Int = AUDIO_MODE_UNKNOWN,
    ): Boolean {
        if (category != NotificationEvent.CATEGORY_CALL) return false
        if (callType == CALL_TYPE_ONGOING) return false
        return hasFullScreenIntent ||
            callType == CALL_TYPE_INCOMING ||
            audioMode == AUDIO_MODE_RINGTONE
    }
}
