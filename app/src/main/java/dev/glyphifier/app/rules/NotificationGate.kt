package dev.glyphifier.app.rules

/** Why a notification was not acted on — useful in logs, and makes the gate testable. */
enum class GateResult {
    ALLOW,
    OWN_NOTIFICATION,
    GROUP_SUMMARY,
    GLYPH_DISABLED,
    RULES_DISABLED,
    BATTERY_SAVER,
    SCREEN_ON,
}

/**
 * Decides whether a notification is even worth matching against rules.
 *
 * Kept free of Android types so the ordering and the call exemption can be unit-tested; the
 * listener supplies the screen state.
 */
object NotificationGate {

    fun evaluate(
        event: NotificationEvent,
        ownPackage: String,
        rulesEnabled: Boolean,
        screenOffOnly: Boolean,
        screenOn: Boolean,
        pauseInBatterySaver: Boolean = false,
        batterySaverOn: Boolean = false,
        glyphEnabled: Boolean = true,
    ): GateResult = when {
        event.packageName == ownPackage -> GateResult.OWN_NOTIFICATION

        // Calls are exempt: WhatsApp, Telegram and Signal post their incoming-call notification
        // *as* a group summary (`groupKey=call_notification_group`, FLAG_GROUP_SUMMARY set), so
        // skipping every summary silently made call rules impossible for exactly the apps this
        // feature exists to cover.
        event.isGroupSummary && !event.isCall -> GateResult.GROUP_SUMMARY

        // Ahead of every other switch, including the call exemption: this one says the app may
        // not light the panel at all, so there is nothing a more specific rule could override.
        !glyphEnabled -> GateResult.GLYPH_DISABLED

        !rulesEnabled -> GateResult.RULES_DISABLED

        // Android's battery saver is an explicit "conserve power" signal from the user, so it
        // overrides even calls — unlike the screen-off rule, which calls are exempt from.
        pauseInBatterySaver && batterySaverOn -> GateResult.BATTERY_SAVER

        // Calls are deliberately exempt from the screen-off rule. An incoming call turns the
        // screen on to show the ringing UI, so by the time this runs the screen is almost
        // always on — applying the gate would suppress call rules entirely, or leave them
        // firing only when the notification happened to beat the display waking up.
        screenOffOnly && screenOn && !event.isCall -> GateResult.SCREEN_ON

        else -> GateResult.ALLOW
    }
}
