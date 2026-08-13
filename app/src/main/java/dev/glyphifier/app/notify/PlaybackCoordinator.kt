package dev.glyphifier.app.notify

import android.content.Context
import android.os.PowerManager
import android.util.Log
import dev.glyphifier.app.gif.GlyphAnimation
import dev.glyphifier.app.gif.Brightness
import dev.glyphifier.app.gif.BrightnessMode
import dev.glyphifier.app.gif.MatrixRenderOptions
import dev.glyphifier.app.glyph.AmbientLight
import dev.glyphifier.app.glyph.AppMatrixController
import dev.glyphifier.app.rules.GlyphifierSettings
import dev.glyphifier.app.rules.PlaybackDuration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Serialises matrix playback for the notification listener.
 *
 * The panel shows one thing at a time, so this decides what happens when notifications overlap.
 * It also owns two resources that must not outlive a playback: the wake lock (the CPU would
 * otherwise sleep and stall the animation with the screen off) and the Glyph binding, which is
 * taken per playback rather than held while the phone is idle.
 */
class PlaybackCoordinator(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val controller = AppMatrixController(context, scope)
    private val power = context.getSystemService(PowerManager::class.java)
    private val settings = GlyphifierSettings(context)
    private val mutex = Mutex()

    /**
     * Read fresh each time rather than cached, because the switch is flipped in the UI while this
     * object lives in the notification listener — a cached copy would go stale the moment the two
     * disagree.
     */
    private val glyphEnabled: Boolean get() = settings.glyphEnabled

    private var job: Job? = null

    /** Pending playbacks. Guarded by [mutex] like everything else here. */
    private val queue = PlaybackQueue<Pending>(now = System::currentTimeMillis)

    /** Set while the drain loop is running, so a new arrival does not start a second one. */
    private var draining = false

    /** The single playback currently on the panel, cancellable without ending the queue. */
    private var current: Job? = null

    /** Whether what is playing came from the Test button rather than a rule; see [stopRules]. */
    private var currentIsTest = false

    /**
     * Where the playback on the panel came from, so a late rule can take over from a fallback.
     * Null when nothing is playing, or when what is playing is a test. See [PlaybackSource].
     */
    private var currentSource: PlaybackSource? = null

    /**
     * Held for as long as this object lives — `SharedPreferences` keeps only a weak reference, so
     * a listener left to the garbage collector stops firing at an unpredictable point.
     */
    private val killSwitchWatcher = settings.watchKillSwitches(
        onGlyphDisabled = {
            Log.d(TAG, "glyph output switched off; stopping everything")
            stop()
        },
        onRulesDisabled = {
            Log.d(TAG, "rules switched off; stopping rule playback")
            stopRules()
        },
    )

    /** What the drain loop needs to run one queued playback. */
    private data class Pending(
        val animation: GlyphAnimation,
        val options: MatrixRenderOptions,
        val duration: PlaybackDuration,
        val source: PlaybackSource,
    )

    /**
     * Whether [incoming] may overwrite [existing] in the queue under one key.
     *
     * The newest payload normally wins — it carries the current title and options. The exception is
     * a fallback landing on a key a rule already answered, which is the same race [play] handles for
     * the item on the panel, caught one step earlier while it is still waiting its turn.
     */
    private fun replaces(existing: Pending, incoming: Pending): Boolean =
        !existing.source.supersedes(incoming.source)

    /**
     * Notification key of the playing animation, when it runs until that notification clears.
     * Volatile because [isOngoing] is read straight from the listener's callback thread.
     */
    @Volatile
    private var ongoingKey: String? = null

    /**
     * Key of whatever is on the panel right now, ongoing or not.
     *
     * Distinct from [ongoingKey], which is only set for `WhileOngoing` durations. This one exists
     * so a re-post of the notification already playing is ignored rather than queued behind
     * itself — a `WhileOngoing` rule bypasses the listener's cooldown, so those re-posts do reach
     * here, and queueing them would replay the same glyph the moment it finished.
     */
    @Volatile
    private var playingKey: String? = null

    /** Whether [key] is the notification currently holding the panel. */
    fun isOngoing(key: String): Boolean = ongoingKey == key

    /** The listener is going away: abandon the queue as well as what is playing. */
    fun release() {
        settings.unwatch(killSwitchWatcher)
        job?.cancel()
        current?.cancel()
        queue.clear()
        draining = false
    }

    /**
     * Queues [animation] to play for [duration].
     *
     * Nothing is preempted. Two notifications arriving together are shown one after the other
     * rather than the second replacing the first, and a message arriving during a ringing call
     * waits for it instead of being discarded — which is what used to happen, so the message was
     * never seen at all. `PlaybackQueue` decides the order; "a ringing call is never interrupted"
     * then needs no rule of its own, because nothing interrupts anything.
     *
     * The single exception is [source], and it is not a hole in that rule: it applies only within
     * **one** key, where there is no second event to interrupt — just one notification whose
     * decision was superseded by information that arrived after it posted. A rule replaces the
     * fallback playing for its own key; nothing else replaces anything. See [PlaybackSource].
     */
    fun play(
        animation: GlyphAnimation,
        options: MatrixRenderOptions,
        duration: PlaybackDuration,
        key: String,
        isCall: Boolean,
        source: PlaybackSource,
    ) {
        if (animation.isEmpty) return
        if (!glyphEnabled) {
            Log.d(TAG, "glyph output is off; not playing $key")
            return
        }

        scope.launch {
            mutex.withLock {
                val pending = Pending(animation, options, duration, source)
                if (playingKey == key && !source.supersedes(currentSource)) {
                    // Already on the panel; a re-post must not queue it behind itself.
                    return@withLock
                }
                queue.offer(key, isCall, pending, ::replaces)

                if (playingKey == key) {
                    // A rule for the notification the fallback is showing. Cancel that one item —
                    // the drain loop survives a cancelled playback and picks up what we just
                    // queued, so this is a swap rather than a restart, and anything waiting behind
                    // it is untouched.
                    Log.d(TAG, "$key matched a rule after its fallback started; swapping")
                    current?.cancel()
                    return@withLock
                }

                Log.d(TAG, "queued $key (${queue.size} waiting)")
                if (!draining) {
                    draining = true
                    job = scope.launch { drain() }
                }
            }
        }
    }

    /**
     * Plays queued items one at a time until nothing is left.
     *
     * Each playback runs as its own child job that this loop `join()`s. That separation is the
     * point: cancelling the *item* — a call being answered, its notification cleared — has to end
     * that one glyph without tearing down the queue behind it, and `join` returns normally when
     * its job is cancelled, so the loop simply moves on. Cancelling the drain job itself is what
     * stops everything, which is what [stop] and [release] want.
     *
     * The lock is taken to step between items and never held across a playback, which runs for
     * seconds while the listener thread needs to keep calling in.
     */
    private suspend fun drain() {
        while (true) {
            val entry = mutex.withLock {
                queue.poll().also { if (it == null) draining = false }
            } ?: return

            val (animation, options, duration, source) = entry.item
            val millis = durationMillis(duration, animation, options.speedPercent)

            val playback = scope.launch { runPlayback(animation, options, millis) }
            mutex.withLock {
                current = playback
                currentIsTest = false
                currentSource = source
                playingKey = entry.key
                ongoingKey = if (duration is PlaybackDuration.WhileOngoing) entry.key else null
            }
            Log.d(TAG, "playing ${animation.frameCount} frames for ${millis}ms (${entry.key})")

            playback.join()

            mutex.withLock {
                if (current === playback) {
                    current = null
                    currentSource = null
                }
                if (playingKey == entry.key) playingKey = null
                if (ongoingKey == entry.key) ongoingKey = null
            }
        }
    }

    /**
     * Plays immediately regardless of gating — used by the "Test" button in the rule editor.
     *
     * [onFinished] fires whether playback ran out or was stopped, so the UI can drop back from
     * "Stop" to "Test" either way.
     */
    fun playTest(
        animation: GlyphAnimation,
        options: MatrixRenderOptions,
        millis: Long,
        onFinished: () -> Unit = {},
    ) {
        if (animation.isEmpty || !glyphEnabled) {
            // onFinished still fires, so the Test button drops back out of its "Stop" state
            // rather than sitting there waiting for a playback that will never start.
            if (!glyphEnabled) Log.d(TAG, "glyph output is off; not running the test")
            onFinished()
            return
        }
        scope.launch {
            mutex.withLock {
                // A deliberate tap outranks the queue: clear it rather than making the user wait
                // out a backlog to see the rule they are editing.
                queue.clear()
                job?.cancel()
                current?.cancel()
                draining = false
                ongoingKey = null
                playingKey = null
                currentIsTest = true
                currentSource = null
                job = scope.launch {
                    try {
                        runPlayback(animation, options, millis)
                    } finally {
                        currentIsTest = false
                        onFinished()
                    }
                }
                current = job
            }
        }
    }

    /**
     * One playback, owning the binding and the wake lock for exactly its duration.
     *
     * Both are released in `finally` so a cancelled playback — a preempting notification, a call
     * being answered, the service shutting down — cannot leak either.
     */
    private suspend fun runPlayback(
        animation: GlyphAnimation,
        options: MatrixRenderOptions,
        millis: Long,
    ) {
        val ready = CompletableDeferred<Unit>()
        controller.connect { ready.complete(Unit) }
        try {
            withTimeoutOrNull(CONNECT_TIMEOUT_MS) { ready.await() }
            if (!controller.isConnected) {
                Log.w(TAG, "glyph service did not connect in time; skipping playback")
                return
            }

            // Only pay for a sensor read when the look actually adapts to the room.
            val ambientScale = if (options.brightnessMode == BrightnessMode.AUTO) {
                Brightness.ambientScale(AmbientLight.read(context))
            } else {
                1f
            }

            val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_TAG)
            wakeLock.acquire(millis + WAKE_SLACK_MS)
            try {
                controller.playFor(animation, options, millis, ambientScale)
            } finally {
                if (wakeLock.isHeld) wakeLock.release()
            }
        } finally {
            controller.release()
        }
    }

    /** Called when a notification is removed. */
    fun onNotificationRemoved(key: String) = endOngoing(key)

    /**
     * Ends playback if [key] is the notification currently holding the panel.
     *
     * Driven both by removal and — for calls — by the notification being updated to a
     * no-longer-ringing state, which is the signal that actually matters there.
     */
    fun endOngoing(key: String) {
        scope.launch {
            mutex.withLock {
                // Drop it from the queue whether or not it is the one playing: a call that ended
                // while waiting its turn must not surface afterwards looking live.
                queue.remove(key)
                if (ongoingKey != key) return@withLock
                Log.d(TAG, "ongoing $key ended; stopping")
                // Only this item. The drain loop survives and moves to whatever is behind it —
                // a message that arrived during the call is still worth showing.
                current?.cancel()
                controller.stop()
                ongoingKey = null
            }
        }
    }

    /**
     * Stops whatever is playing and abandons anything queued behind it.
     *
     * This is what "Use the Glyph Matrix" off has to mean: not "stop starting new ones" but
     * *stop now*, including the animation already on the panel. Cancelling the playback is not
     * enough on its own — the last frame it pushed would stay lit — so the panel is cleared too.
     */
    fun stop() {
        scope.launch {
            mutex.withLock {
                queue.clear()
                job?.cancel()
                current?.cancel()
                controller.stop()
                draining = false
                ongoingKey = null
                playingKey = null
                currentIsTest = false
                currentSource = null
            }
        }
    }

    /**
     * Stops rule-driven playback, leaving a Test-button preview alone.
     *
     * "Rules" off is the narrower switch: it means stop reacting to notifications, not stop using
     * the panel. Someone editing a rule with the preview running should not have it yanked because
     * they toggled the other switch, so a test survives — which is the only playback here that did
     * not come from a notification.
     */
    fun stopRules() {
        scope.launch {
            mutex.withLock {
                queue.clear()
                if (currentIsTest) return@withLock
                job?.cancel()
                current?.cancel()
                controller.stop()
                draining = false
                ongoingKey = null
                playingKey = null
                currentSource = null
            }
        }
    }

    private fun durationMillis(
        duration: PlaybackDuration,
        animation: GlyphAnimation,
        speedPercent: Int,
    ): Long =
        PlaybackDuration.millisFor(duration, animation.totalDurationMs(speedPercent))

    private companion object {
        private const val TAG = "GlyphNotify"
        private const val WAKE_TAG = "Glyphifier:playback"
        private const val WAKE_SLACK_MS = 1_000L
        /**
         * How long to wait for Nothing's Glyph service to bind before giving up.
         *
         * Was 3s, which silently dropped playbacks. Measured on a real incoming call: the rule
         * matched, the panel was free, and the binding had been torn down 21 seconds earlier — a
         * *cold* bind, which did not complete inside 3s and the playback was skipped outright.
         * A warm binding connects immediately, so this only ever bites the first event after an
         * idle period, which is precisely the case that matters most.
         *
         * The cost of waiting is bounded and small: the wake lock is already held, and a call
         * rings for far longer than this. The cost of being too tight is losing the event
         * entirely.
         */
        private const val CONNECT_TIMEOUT_MS = 8_000L
    }
}
