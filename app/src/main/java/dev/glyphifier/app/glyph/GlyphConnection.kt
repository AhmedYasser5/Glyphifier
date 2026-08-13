package dev.glyphifier.app.glyph

import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphMatrixManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The one Glyph binding for the whole process.
 *
 * `GlyphMatrixManager.getInstance()` hands back a process-wide singleton whose `init()` stores a
 * single callback, so a second consumer calling `init()` silently replaces the first one's
 * callback and that consumer never learns it connected. Glyphifier has three consumers in one
 * process — the setup screen, the rule editor's Test button, and the notification listener — so
 * the binding is owned here and shared, with a reference count deciding when to tear it down.
 */
object GlyphConnection {

    private var manager: GlyphMatrixManager? = null
    private var refCount = 0
    private var releaseJob: Job? = null
    private val listeners = mutableListOf<() -> Unit>()

    /**
     * Application context while a baseline reference is held; see [keepWarm].
     *
     * Kept so the baseline can be re-taken when Glyph output is switched back on, which tears the
     * binding down unconditionally.
     */
    private var warmContext: Context? = null

    var isConnected: Boolean = false
        private set

    /** Non-null once [isConnected]; the app-driven write path. */
    var sink: MatrixSink? = null
        private set

    private val callback = object : GlyphMatrixManager.Callback {
        override fun onServiceConnected(name: ComponentName?) {
            val gmm = manager ?: return
            // The device this phone actually is, not a constant. Registering the wrong one returns
            // true-ish and then silently drops every frame, so a phone with no matrix registers
            // nothing at all rather than guessing.
            val device = GlyphDevice.sdkDevice
            val registered = device != null && gmm.register(device)
            if (!registered) {
                Log.e(
                    TAG,
                    "register($device) returned false on ${GlyphDevice.kind.label} — " +
                        "frames will be ignored",
                )
            }
            isConnected = registered
            sink = AppFrameSink(gmm)
            synchronized(listeners) {
                listeners.forEach { it() }
                listeners.clear()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isConnected = false
            sink = null
        }
    }

    /**
     * Whether the app is allowed to bind at all; see `GlyphifierSettings.glyphEnabled`.
     *
     * A backstop rather than the authority. Each entry point checks the persisted setting itself,
     * because this flag lives in a process-wide object that resets to true whenever the process is
     * recreated — and the notification listener can be started by the system long before anything
     * has read preferences.
     */
    @Volatile
    var isEnabled: Boolean = true
        private set

    /**
     * Turns Glyph output on or off for the whole process.
     *
     * Switching off drops the binding immediately rather than waiting for the reference count to
     * fall, since "leave my panel alone" should not wait on a playback that is already running.
     * Anything mid-flight keeps pushing into a torn-down manager, which both sinks already swallow.
     */
    @Synchronized
    fun setEnabled(enabled: Boolean) {
        if (isEnabled == enabled) return
        isEnabled = enabled
        if (enabled) {
            // Switching off resets the count to zero, so a baseline reference taken by keepWarm()
            // is gone by now. Re-take it, or the app would run unbound until the next playback
            // paid for a cold bind — the exact cost keepWarm() exists to avoid.
            warmContext?.let { retain(it) }
            return
        }

        Log.d(TAG, "Glyph output switched off; dropping the binding")
        // Reset rather than decrement: holders are not going to call release() for this, and a
        // stale count would stop the next genuine release from ever tearing down.
        refCount = 0
        releaseJob?.cancel()
        teardown()
    }

    /**
     * Holds one baseline reference for as long as the app is running, so the binding never
     * tears down between events.
     *
     * The linger this replaces assumed a live binding kept Nothing's system service resident for
     * an app that is idle almost all the time. Measured, that is not what happens:
     * `com.nothing.thirdparty`, which hosts `IGlyphService`, was up for over six hours *while this
     * app held no binding at all*. It is resident regardless, so binding to it keeps nothing alive
     * that was not already alive — and our own process is `BFGS` either way, because the system
     * binds the notification listener.
     *
     * What the linger did cost was real. Five seconds after a playback the binding went, and the
     * next notification paid a cold bind — which on a measured incoming call did not complete
     * inside three seconds, so the playback was dropped entirely. Staying bound also stops the
     * `init()`/`unInit()` churn on the SDK's process-wide singleton, which is where that failure
     * came from.
     *
     * Idempotent, and paired with [dropWarm].
     */
    @Synchronized
    fun keepWarm(context: Context) {
        if (warmContext != null) return
        val app = context.applicationContext
        warmContext = app
        retain(app)
    }

    /** Drops the baseline reference. The binding goes once nothing else holds it. */
    @Synchronized
    fun dropWarm() {
        if (warmContext == null) return
        warmContext = null
        release()
    }

    /** Binds if not already bound, and increments the reference count. */
    @Synchronized
    fun retain(context: Context, onReady: () -> Unit = {}) {
        if (!isEnabled) {
            // Fire the callback anyway so callers waiting on "connection attempted" are not left
            // hanging until their timeout; isConnected stays false, which is what they act on.
            Log.d(TAG, "Glyph output is off; not binding")
            onReady()
            return
        }
        refCount++
        // Cancel a pending teardown — a burst of notifications should reuse the live binding.
        releaseJob?.cancel()
        releaseJob = null
        if (isConnected) {
            onReady()
            return
        }
        synchronized(listeners) { listeners += onReady }
        if (manager != null) return

        manager = GlyphMatrixManager.getInstance(context.applicationContext)?.also {
            it.init(callback)
        }
        if (manager == null) Log.e(TAG, "GlyphMatrixManager.getInstance returned null")
    }

    /**
     * Drops a reference. The binding is torn down once nothing holds it, after a short linger.
     *
     * The linger matters: notifications arrive in bursts, and unbinding then immediately
     * rebinding costs more than staying connected for a few seconds. Holding the binding
     * *permanently*, which is what this used to do, kept Nothing's system service bound around
     * the clock for an app that is idle almost all of the time.
     */
    @Synchronized
    fun release(scope: CoroutineScope? = null) {
        refCount = (refCount - 1).coerceAtLeast(0)
        if (refCount > 0) return

        if (scope == null) {
            teardown()
            return
        }
        releaseJob?.cancel()
        releaseJob = scope.launch {
            delay(LINGER_MS)
            synchronized(GlyphConnection) { if (refCount == 0) teardown() }
        }
    }

    private fun teardown() {
        releaseJob = null

        // Clear the panel before letting go of the manager, not after. Dropping the binding stops
        // *new* frames landing but leaves the last one lit, and once `manager` is null there is
        // nothing left to call closeAppMatrix on. Consumers stop their own players, but they do it
        // from coroutines that may not have run yet — this is the one place that is guaranteed to
        // happen before the binding goes, whoever wins that race.
        try {
            manager?.closeAppMatrix()
        } catch (e: Exception) {
            Log.e(TAG, "closeAppMatrix during teardown failed", e)
        }

        manager?.unInit()
        manager = null
        sink = null
        isConnected = false

        // Waiters must be released here, not left to time out. A callback still queued when the
        // binding goes away will otherwise never be called by `onServiceConnected` — the caller
        // burns its whole connect timeout for an answer already known — and, worse, it stays in
        // the list to fire on some later unrelated connection. They are invoked rather than
        // dropped because every caller acts on `isConnected`, which is false by this point, so
        // this reads to them as "connection attempted and failed" immediately.
        val waiting = synchronized(listeners) {
            listeners.toList().also { listeners.clear() }
        }
        waiting.forEach { it() }

        Log.d(TAG, "Glyph service released")
    }

    fun closeAppMatrix() {
        try {
            manager?.closeAppMatrix()
        } catch (e: Exception) {
            Log.e(TAG, "closeAppMatrix failed", e)
        }
    }

    private const val TAG = "Glyphifier"

    /** How long the binding survives after the last user lets go. */
    private const val LINGER_MS = 5_000L
}
