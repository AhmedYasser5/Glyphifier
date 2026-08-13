package dev.glyphifier.app.glyph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure logic — no Robolectric.
 *
 * The URIs here are copied verbatim off a Nothing Phone (3) rather than invented, because the
 * shapes are what make this subtle: the `soundOnly` parameter is absent from generated sounds
 * entirely, and treating absence as "no glyph" is the bug this class exists to avoid.
 */
class PanelConflictsTest {

    private fun detect(
        ringtoneUri: String? = SOUND_ONLY,
        notificationSoundUri: String? = SOUND_ONLY,
        generativeRingtone: Boolean = false,
        generativeNotification: Boolean = false,
        ringtoneSoundOnly: Boolean = false,
        notificationSoundOnly: Boolean = false,
        rivalPackages: List<String> = emptyList(),
        ringtoneUriSim2: String? = null,
        generativeRingtoneSim2: Boolean = false,
    ) = PanelConflicts.detect(
        ringtoneUri, notificationSoundUri, generativeRingtone,
        generativeNotification, ringtoneSoundOnly, notificationSoundOnly, rivalPackages,
        ringtoneUriSim2, generativeRingtoneSim2,
    )

    private companion object {
        /** Real ringtone URI with the Glyph toggle off. */
        const val SOUND_ONLY = "content://media/internal/audio/media/25?title=crossing&soundOnly=1"

        /** The same ringtone with its Glyph pattern still attached. */
        const val WITH_GLYPH = "content://media/internal/audio/media/25?title=crossing&soundOnly=0"

        /** A generated sound. Note it carries no soundOnly parameter at all. */
        const val GENERATED = "content://media/external/audio/media/399?title=gen_noti_2_27"
    }

    @Test
    fun `a fully configured phone reports nothing`() {
        assertEquals(emptyList<PanelConflict>(), detect())
    }

    @Test
    fun `a ringtone carrying a glyph is a conflict`() {
        assertTrue(PanelConflict.RINGTONE_GLYPH in detect(ringtoneUri = WITH_GLYPH))
    }

    @Test
    fun `a generated sound conflicts even though it has no soundOnly parameter`() {
        // The trap. Generative mode substitutes a URI that carries no flag, so "absent" must not
        // be read as "no glyph" — that is how the Sound-only switch appeared to do nothing.
        assertTrue(PanelConflict.RINGTONE_GLYPH in detect(ringtoneUri = GENERATED))
        assertTrue(PanelConflict.NOTIFICATION_SOUND_GLYPH in detect(notificationSoundUri = GENERATED))
    }

    @Test
    fun `generative mode is judged by the global switch, not the stored URI`() {
        // Generative on with Sound only on is a working setup — the panel stays ours, measured on
        // a real call. Reporting it as a conflict sent the user to turn off a feature for nothing.
        assertEquals(
            emptyList<PanelConflict>(),
            detect(
                ringtoneUri = WITH_GLYPH,          // irrelevant: the system substitutes the sound
                notificationSoundUri = WITH_GLYPH,
                generativeRingtone = true,
                generativeNotification = true,
                ringtoneSoundOnly = true,
                notificationSoundOnly = true,
            ),
        )
    }

    @Test
    fun `generative mode without the global switch does conflict`() {
        val conflicts = detect(
            ringtoneUri = SOUND_ONLY,              // says "no glyph", and is not the sound played
            notificationSoundUri = SOUND_ONLY,
            generativeRingtone = true,
            generativeNotification = true,
            ringtoneSoundOnly = false,
            notificationSoundOnly = false,
        )
        assertTrue(PanelConflict.RINGTONE_GLYPH in conflicts)
        assertTrue(PanelConflict.NOTIFICATION_SOUND_GLYPH in conflicts)
    }

    @Test
    fun `the global switch is ignored in standard mode`() {
        // Not generative, so the stored URI is what plays and its parameter is the authority.
        assertTrue(
            PanelConflict.RINGTONE_GLYPH in
                detect(ringtoneUri = WITH_GLYPH, ringtoneSoundOnly = true)
        )
    }

    @Test
    fun `the second SIM's ringtone is checked too`() {
        // A clean SIM 1 proves nothing about the call actually arriving. The call that started
        // this investigation came in "via SIM 2", and only ringtone_sim2 speaks for it.
        assertTrue(
            PanelConflict.RINGTONE_GLYPH in
                detect(ringtoneUri = SOUND_ONLY, ringtoneUriSim2 = WITH_GLYPH)
        )
    }

    @Test
    fun `the second SIM has its own generative flag`() {
        // Generative on SIM 2 only: its stored URI stops being what plays, so the global switch
        // decides — exactly as for SIM 1, and independently of SIM 1's mode.
        assertTrue(
            PanelConflict.RINGTONE_GLYPH in detect(
                ringtoneUri = SOUND_ONLY,
                ringtoneUriSim2 = SOUND_ONLY,
                generativeRingtoneSim2 = true,
                ringtoneSoundOnly = false,
            )
        )
        assertFalse(
            PanelConflict.RINGTONE_GLYPH in detect(
                ringtoneUri = SOUND_ONLY,
                ringtoneUriSim2 = SOUND_ONLY,
                generativeRingtoneSim2 = true,
                ringtoneSoundOnly = true,
            )
        )
    }

    @Test
    fun `a single-SIM phone is unaffected`() {
        // Absent second SIM must never add a conflict of its own.
        assertEquals(
            emptyList<PanelConflict>(),
            detect(ringtoneUriSim2 = null, generativeRingtoneSim2 = false),
        )
    }

    @Test
    fun `a standard Nothing ringtone with its glyph left on is a conflict`() {
        // The Classic case, stated on its own: not generative, a stock Nothing sound, Sound only
        // never switched on. The URI's own parameter is the authority here and says the glyph
        // plays — the global mode flag is not consulted and must not rescue it.
        assertTrue(
            PanelConflict.RINGTONE_GLYPH in detect(
                ringtoneUri = WITH_GLYPH,
                generativeRingtone = false,
                ringtoneSoundOnly = true,
            )
        )
        assertTrue(
            PanelConflict.NOTIFICATION_SOUND_GLYPH in detect(
                notificationSoundUri = WITH_GLYPH,
                generativeNotification = false,
                notificationSoundOnly = true,
            )
        )
    }

    @Test
    fun `a URI with no query at all conflicts`() {
        assertTrue(PanelConflict.RINGTONE_GLYPH in detect(ringtoneUri = "content://media/internal/audio/media/25"))
    }

    @Test
    fun `silence cannot carry a glyph`() {
        assertFalse(PanelConflict.RINGTONE_GLYPH in detect(ringtoneUri = null))
        assertFalse(PanelConflict.RINGTONE_GLYPH in detect(ringtoneUri = ""))
    }

    @Test
    fun `soundOnly is matched as a whole parameter, not a substring`() {
        // Guards against a naive `contains("soundOnly=1")`, and against a different parameter that
        // merely ends in the same characters.
        val decoy = "content://media/internal/audio/media/25?notSoundOnly=1&soundOnly=0"
        assertTrue(PanelConflict.RINGTONE_GLYPH in detect(ringtoneUri = decoy))
    }

    @Test
    fun `rival glyph apps are reported`() {
        assertTrue(PanelConflict.RIVAL_APP in detect(rivalPackages = listOf("com.anand.glyphgiftoy")))
    }

    @Test
    fun `the developer phone's real configuration reports only the rival listener`() {
        // Every value below was read off the device with `adb shell settings get`, so this pins the
        // detector against a known-good real state rather than an invented one. Both sounds are
        // soundOnly=1 and generative is off, so only Nothing's own listener should remain.
        //
        // This case used to also expect CALL_GLYPH, from `Settings.Global.led_effect_call_enalbe`.
        // That was a false positive: the key has no reader anywhere on the Phone (3), so the card
        // was sending the user to a switch that changes nothing. See PanelConflictReader.
        // Generative is on here and the panel still works — verified end to end on a real call,
        // where our light 123 was selected for the whole ring. The global Sound-only switches are
        // what make that true, so a detector that flagged generative would be flatly wrong.
        assertEquals(
            listOf(PanelConflict.RIVAL_APP),
            PanelConflicts.detect(
                ringtoneUri = "content://media/internal/audio/media/25?title=crossing&soundOnly=1",
                notificationSoundUri =
                    "content://0@media/external/audio/media/62425?title=OliveBaboon&soundOnly=1",
                generativeRingtone = true,
                generativeNotification = true,
                ringtoneSoundOnly = true,
                notificationSoundOnly = true,
                rivalPackages = listOf("com.nothing.glyphnotification"),
            ),
        )
    }

    @Test
    fun `conflicts come back most-likely-cause first`() {
        // The order is the order they are shown in, so it is worth pinning.
        val all = detect(
            ringtoneUri = WITH_GLYPH,
            notificationSoundUri = WITH_GLYPH,
            rivalPackages = listOf("com.anand.glyphgiftoy"),
        )
        assertEquals(
            listOf(
                PanelConflict.RIVAL_APP,
                PanelConflict.RINGTONE_GLYPH,
                PanelConflict.NOTIFICATION_SOUND_GLYPH,
            ),
            all,
        )
    }
}
