package dev.glyphifier.app.rules

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure logic — no Robolectric needed, which is the point of extracting it.
 *
 * Every case here corresponds to something observed on a real device, because this decision has
 * now been wrong in both directions: once too permissive (a "Call ended" notification started a
 * 60-second animation) and once too strict (every WhatsApp call was ignored).
 */
class CallStateTest {

    private companion object {
        /** `Notification.CallStyle.CALL_TYPE_ONGOING`. */
        const val CALL_TYPE_ONGOING = 2

        /** `Notification.CallStyle.CALL_TYPE_SCREENING`. */
        const val CALL_TYPE_SCREENING = 3
    }

    @Test
    fun `a full-screen intent on a call means ringing`() {
        assertTrue(
            CallState.isRinging(
                category = NotificationEvent.CATEGORY_CALL,
                hasFullScreenIntent = true,
                callType = CallState.CALL_TYPE_UNSET,
            )
        )
    }

    @Test
    fun `a CallStyle incoming call rings even with no full-screen intent`() {
        // The regression this whole extraction exists for. Android strips fullScreenIntent when the
        // posting app lacks USE_FULL_SCREEN_INTENT, so WhatsApp's ringing calls arrived with none
        // and were silently ignored.
        assertTrue(
            CallState.isRinging(
                category = NotificationEvent.CATEGORY_CALL,
                hasFullScreenIntent = false,
                callType = CallState.CALL_TYPE_INCOMING,
            )
        )
    }

    @Test
    fun `an ongoing call is not ringing`() {
        // Answering does not remove the notification, it updates it in place. If this returned true
        // the panel would animate for the entire conversation.
        assertFalse(
            CallState.isRinging(
                category = NotificationEvent.CATEGORY_CALL,
                hasFullScreenIntent = false,
                callType = CALL_TYPE_ONGOING,
            )
        )
    }

    @Test
    fun `a call notification carrying neither signal is not ringing`() {
        // "Call ended", missed calls and the in-call notification are all category=call. One of
        // them was observed starting a 60-second playback.
        assertFalse(
            CallState.isRinging(
                category = NotificationEvent.CATEGORY_CALL,
                hasFullScreenIntent = false,
                callType = CallState.CALL_TYPE_UNSET,
            )
        )
    }

    @Test
    fun `call screening is not ringing`() {
        assertFalse(
            CallState.isRinging(
                category = NotificationEvent.CATEGORY_CALL,
                hasFullScreenIntent = false,
                callType = CALL_TYPE_SCREENING,
            )
        )
    }

    @Test
    fun `a non-call notification never rings, whatever else it carries`() {
        // A media notification may legitimately hold a full-screen intent; it is not a call.
        assertFalse(
            CallState.isRinging(
                category = "msg",
                hasFullScreenIntent = true,
                callType = CallState.CALL_TYPE_INCOMING,
            )
        )
        assertFalse(
            CallState.isRinging(
                category = null,
                hasFullScreenIntent = true,
                callType = CallState.CALL_TYPE_INCOMING,
            )
        )
    }

    @Test
    fun `a dialer offering neither signal rings on the audio mode alone`() {
        // com.hb.dialer.free, measured as the phone's default dialer: category=call,
        // fullscreenIntent=null, no CallStyle, and one `ongoing_call` channel reused for ringing
        // and answered alike. Its only in-notification tell is the localised "Answer" action title.
        assertTrue(
            CallState.isRinging(
                category = "call",
                hasFullScreenIntent = false,
                callType = CallState.CALL_TYPE_UNSET,
                audioMode = CallState.AUDIO_MODE_RINGTONE,
            )
        )
    }

    @Test
    fun `an app stating the call is ongoing is believed over the audio mode`() {
        // The "Call ended" update lands while the mode can still read MODE_RINGTONE. Without this
        // short-circuit the ambient mode would restart playback on the notification that should
        // stop it — the exact bug the not-ringing guard exists to prevent.
        assertFalse(
            CallState.isRinging(
                category = "call",
                hasFullScreenIntent = false,
                callType = CallState.CALL_TYPE_ONGOING,
                audioMode = CallState.AUDIO_MODE_RINGTONE,
            )
        )
    }

    @Test
    fun `an unreadable audio mode decides nothing`() {
        assertFalse(
            CallState.isRinging(
                category = "call",
                hasFullScreenIntent = false,
                callType = CallState.CALL_TYPE_UNSET,
                audioMode = CallState.AUDIO_MODE_UNKNOWN,
            )
        )
    }

    @Test
    fun `a non-call notification never rings on the audio mode either`() {
        // The mode describes the phone, not this notification: while any call rings, every other
        // notification would otherwise look like a ringing call.
        assertFalse(
            CallState.isRinging(
                category = "msg",
                hasFullScreenIntent = false,
                callType = CallState.CALL_TYPE_UNSET,
                audioMode = CallState.AUDIO_MODE_RINGTONE,
            )
        )
    }
}
