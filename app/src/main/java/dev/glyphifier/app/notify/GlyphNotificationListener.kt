package dev.glyphifier.app.notify

import android.app.Notification
import android.media.AudioManager
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import dev.glyphifier.app.BuildConfig
import dev.glyphifier.app.gif.GifLibrary
import dev.glyphifier.app.gif.GifSettings
import dev.glyphifier.app.gif.GlyphAnimation
import dev.glyphifier.app.gif.GlyphPatterns
import dev.glyphifier.app.gif.GlyphVariations
import dev.glyphifier.app.glyph.GlyphConnection
import dev.glyphifier.app.rules.CallState
import dev.glyphifier.app.rules.DefaultGlyphPolicy
import dev.glyphifier.app.rules.GateResult
import dev.glyphifier.app.rules.GlyphifierSettings
import dev.glyphifier.app.rules.NotificationEvent
import dev.glyphifier.app.rules.NotificationGate
import dev.glyphifier.app.rules.PlaybackDuration
import dev.glyphifier.app.rules.RuleMatcher
import dev.glyphifier.app.rules.RuleStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Watches notifications and plays the GIF bound to the first matching rule.
 *
 * Requires "Notification access" in system settings; until that is granted the service is
 * never started, which is why the UI surfaces the un-granted state prominently.
 */
class GlyphNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var settings: GlyphifierSettings
    private lateinit var gifSettings: GifSettings
    private lateinit var library: GifLibrary
    private lateinit var rules: RuleStore
    private lateinit var power: PowerManager
    private var coordinator: PlaybackCoordinator? = null

    /** Last time each notification key fired, to survive re-posts. */
    private val lastFiredAt = HashMap<String, Long>()

    /** Last time a generated default played for a notification; see [playDefaultGlyph]. */
    private var lastDefaultAt = 0L

    /** The same for calls, which get their own floor so a chat cannot swallow a ringing call. */
    private var lastDefaultCallAt = 0L

    override fun onCreate() {
        super.onCreate()
        settings = GlyphifierSettings(this)
        gifSettings = GifSettings(this)
        library = GifLibrary(this)
        rules = RuleStore(this)
        power = getSystemService(PowerManager::class.java)
    }

    override fun onListenerConnected() {
        Log.d(TAG, "listener connected")
        // The system rebinds, so this can run more than once without a disconnect in between.
        // Replacing the coordinator without releasing the old one leaks its preference watcher,
        // which stays registered and keeps acting on kill-switch changes — visible as the stop
        // running twice per toggle, and it would grow by one every rebind.
        coordinator?.release()
        coordinator = PlaybackCoordinator(this, scope)

        // Hold the Glyph binding for as long as the listener lives, rather than taking it around
        // each playback. This service is the app's always-on component, so its lifetime is the
        // right one to tie the binding to: a notification then never waits for a bind, and a cold
        // bind was measured taking longer than a playback was willing to wait. See
        // GlyphConnection.keepWarm for why the idle cost this used to avoid turned out not to
        // exist. Gated on the persisted setting, since "leave my panel alone" must mean not bound.
        if (settings.glyphEnabled) GlyphConnection.keepWarm(this)

        // Bake any GIF still without a sidecar now, so the first call after an upgrade does not
        // pay a multi-hundred-millisecond decode while the phone is ringing.
        scope.launch { library.bakeMissingSidecars() }
    }

    override fun onListenerDisconnected() {
        Log.d(TAG, "listener disconnected")
        GlyphConnection.dropWarm()
        coordinator?.release()
        coordinator = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // Cheap checks against the raw notification first: building a NotificationEvent extracts
        // and joins title and body, and most notifications are dropped before any of that is
        // needed.
        if (sbn.packageName == packageName) return

        val isCall = sbn.notification.category == NotificationEvent.CATEGORY_CALL

        // Group summaries are the "3 new messages" umbrella — worth skipping, *except* for calls,
        // where the summary IS the call. WhatsApp, Telegram and Signal all post their incoming-call
        // notification with `groupKey=call_notification_group` and FLAG_GROUP_SUMMARY set, so
        // dropping every summary made call rules impossible for exactly the apps this feature
        // exists to cover. Verified from the system's own log of the notification's flags.
        if (!isCall && sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        if (!isCall && !passesGlobalGates()) return

        val event = sbn.toEvent()

        if (isCall && BuildConfig.DEBUG) {
            // title/text are where the caller name lives, and dialers disagree on which field —
            // this is how you find the string a rule should match. Debug-only: it concatenates
            // on every call notification.
            Log.d(
                TAG,
                "call posted key=${event.key} ringing=${event.isRinging} " +
                    "audioMode=${audioMode()} fsi=${sbn.notification.fullScreenIntent != null} " +
                    "callType=${sbn.notification.extras.getInt(Notification.EXTRA_CALL_TYPE, -9)} " +
                    "pkg=${event.packageName} title='${event.title}' text='${event.text}'"
            )
        }

        // A ringing call is updated in place when answered or rejected — same key, but no
        // longer ringing. The notification itself lives on for the whole call, so waiting for
        // it to be removed would animate the panel through the entire conversation.
        //
        // A call notification that is not ringing can *end* a playback but must never start one.
        // Dialers post `category=call` for far more than an incoming call — "Call ended", missed
        // calls, the in-call notification — and each of those used to fire an incoming-call rule.
        // A real "Call ended" was observed starting a 60-second playback that only stopped because
        // the notification happened to be removed 80 ms later.
        if (isCall && !event.isRinging) {
            // Unconditional, and a no-op when this call holds nothing. It must also run when the
            // call is merely *queued*: a call that ended while waiting its turn would otherwise
            // still surface, showing a live-looking ring for someone who already gave up.
            // endOngoing logs for itself when it actually stops something.
            coordinator?.endOngoing(event.key)
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "call ${event.key} is not ringing ('${event.title}'); not starting")
            }
            return
        }

        if (!shouldConsider(event)) return

        val loaded = rules.load()
        val rule = RuleMatcher.match(event, loaded)
        if (rule == null) {
            Log.d(TAG, "no rule matched ${event.packageName} (${loaded.size} rules)")
            playDefaultGlyph(event)
            return
        }

        // Re-posts are common (progress updates, edited messages). Without this the panel
        // would restart the GIF every time, which reads as a stutter rather than an alert.
        val now = System.currentTimeMillis()
        val last = lastFiredAt[event.key]
        val ongoing = rule.duration is PlaybackDuration.WhileOngoing
        if (!ongoing && last != null && now - last < COOLDOWN_MS) {
            Log.d(TAG, "within cooldown for ${event.key}; skipping")
            return
        }
        lastFiredAt[event.key] = now
        pruneCooldowns(now)

        scope.launch {
            // Most specific wins: a rule's own override, then the GIF's own look, then the
            // shared defaults.
            val options = rule.options ?: library.optionsFor(rule.gifId) ?: gifSettings.options
            val animation = library.animation(rule.gifId)
            Log.d(TAG, "rule '${rule.name}' matched ${event.packageName}")
            coordinator?.play(
                animation,
                options,
                rule.duration,
                event.key,
                event.isCall,
                PlaybackSource.RULE,
            )
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        lastFiredAt.remove(sbn.key)
        coordinator?.onNotificationRemoved(sbn.key)
    }

    /** Gates that do not need the notification's contents. */
    private fun passesGlobalGates(): Boolean {
        if (!settings.glyphEnabled) return false
        if (!settings.rulesEnabled) return false
        if (settings.pauseInBatterySaver && power.isPowerSaveMode) return false
        return !(settings.screenOffOnly && power.isInteractive)
    }

    private fun shouldConsider(event: NotificationEvent): Boolean {
        val result = NotificationGate.evaluate(
            event = event,
            ownPackage = packageName,
            rulesEnabled = settings.rulesEnabled,
            screenOffOnly = settings.screenOffOnly,
            screenOn = power.isInteractive,
            pauseInBatterySaver = settings.pauseInBatterySaver,
            batterySaverOn = power.isPowerSaveMode,
            glyphEnabled = settings.glyphEnabled,
        )
        if (result != GateResult.ALLOW && result != GateResult.OWN_NOTIFICATION) {
            Log.d(TAG, "skipping ${event.packageName}: $result")
        }
        return result == GateResult.ALLOW
    }

    /**
     * Gives anything with no rule a generated glyph of its own.
     *
     * Rules always win: this only runs once [RuleMatcher] has found nothing, so a rule is simply
     * a more specific answer than the default. Keyed per app *and* per sender, so two people in
     * the same messenger look different.
     *
     * Rate-limited separately from the per-key cooldown. That one stops a single chat re-posting
     * on the panel; this stops the panel becoming a strobe when six apps all notify at once, which
     * a rules-only setup never had to deal with because most notifications matched nothing.
     */
    private fun playDefaultGlyph(event: NotificationEvent) {
        if (!DefaultGlyphPolicy.allows(settings.defaultGlyphScope, event)) return

        // Calls get their own floor rather than sharing the notifications one. With a single
        // global floor, a call arriving seconds after any chat notification was silently
        // swallowed — which, once calls are a scope you can turn on by themselves, reads as the
        // feature simply not working. A ringing call is rate-limited by physics anyway.
        val now = System.currentTimeMillis()
        val last = if (event.isCall) lastDefaultCallAt else lastDefaultAt
        if (now - last < DEFAULT_MIN_INTERVAL_MS) {
            Log.d(TAG, "default glyph rate-limited for ${event.packageName}")
            return
        }
        if (event.isCall) lastDefaultCallAt = now else lastDefaultAt = now

        scope.launch {
            val key = GlyphPatterns.keyFor(event.packageName, event.title)
            val animation = defaultAnimationFor(key)
            Log.d(TAG, "default glyph for '$key'")
            coordinator?.play(
                animation,
                gifSettings.options,
                // A call's glyph lasts as long as the call, the way a call *rule* does — a fixed
                // few seconds told you a call had started but not that it was still ringing, so
                // the panel went dark while the phone did not. Notifications keep the short
                // window: nothing about them is ongoing.
                //
                // Everything this needs is already here, which is why it is one argument: the
                // listener calls endOngoing for every non-ringing call notification, the
                // coordinator tracks ongoingKey, and MAX_PLAYBACK_MS bounds a dialer that never
                // posts the end.
                if (event.isCall) {
                    PlaybackDuration.WhileOngoing
                } else {
                    PlaybackDuration.Seconds(DEFAULT_SECONDS)
                },
                event.key,
                event.isCall,
                PlaybackSource.GENERATED,
            )
        }
    }

    /**
     * The generated animation for [key], honouring the source and randomise settings.
     *
     * Read per playback rather than cached: both are flipped in the UI while this service is
     * running, and the persisted value is the authority at every other entry point too.
     */
    private fun defaultAnimationFor(key: String): GlyphAnimation {
        val sourceId = settings.defaultGlyphSourceId
        val random = settings.defaultGlyphsRandom
        return when {
            sourceId != null && random ->
                GlyphVariations.randomVariantFor(library.animation(sourceId))
            sourceId != null -> GlyphVariations.variantFor(library.animation(sourceId), sourceId, key)
            random -> GlyphPatterns.randomAnimation()
            else -> GlyphPatterns.animationFor(key)
        }
    }

    /** Keeps the cooldown map from growing without bound on a busy phone. */
    private fun pruneCooldowns(now: Long) {
        if (lastFiredAt.size < COOLDOWN_PRUNE_AT) return
        lastFiredAt.entries.removeAll { now - it.value > COOLDOWN_MS * 10 }
    }

    private fun StatusBarNotification.toEvent(): NotificationEvent {
        val extras = notification.extras
        return NotificationEvent(
            key = key,
            packageName = packageName,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            category = notification.category,
            isOngoing = notification.flags and Notification.FLAG_ONGOING_EVENT != 0,
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isRinging = CallState.isRinging(
                category = notification.category,
                hasFullScreenIntent = notification.fullScreenIntent != null,
                callType = extras.getInt(Notification.EXTRA_CALL_TYPE, CallState.CALL_TYPE_UNSET),
                audioMode = audioMode(),
            ),
        )
    }

    /**
     * `AudioManager.getMode()`, or [CallState.AUDIO_MODE_UNKNOWN] if it cannot be read.
     *
     * Read per notification rather than cached: it is the one signal that changes *during* a call,
     * and a stale value would be worse than none. `getMode()` is a cheap binder call to a value the
     * audio service already holds, and this only runs for notifications that reached the event
     * builder, so it is not on the hot path for the ones cheaply rejected earlier.
     */
    private fun audioMode(): Int =
        (getSystemService(AUDIO_SERVICE) as? AudioManager)?.mode ?: CallState.AUDIO_MODE_UNKNOWN

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        /** How long a generated default holds the panel. Short: it fires far more often than a rule. */
        private const val DEFAULT_SECONDS = 3

        /** Floor between generated defaults, so a burst of notifications cannot strobe the panel. */
        private const val DEFAULT_MIN_INTERVAL_MS = 20_000L

        private const val TAG = "GlyphNotify"
        private const val COOLDOWN_MS = 8_000L
        private const val COOLDOWN_PRUNE_AT = 100
    }
}
