package dev.glyphifier.app.glyph

import android.content.Context
import android.util.Log
import dev.glyphifier.app.gif.GlyphAnimation
import dev.glyphifier.app.gif.MatrixRenderOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay

/**
 * The app-driven render path: plays animations on the matrix without going through a Glyph Toy.
 *
 * Each consumer gets its own player but they all share [GlyphConnection]'s single binding —
 * see the note there on why the SDK cannot be `init()`-ed more than once per process.
 */
class AppMatrixController(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val player = GlyphPlayer(scope)

    val isConnected: Boolean get() = GlyphConnection.isConnected
    val isPlaying: Boolean get() = player.isPlaying

    /** Binds to the Glyph service. [onReady] fires once registration has been attempted. */
    fun connect(onReady: () -> Unit = {}) = GlyphConnection.retain(context, onReady)

    fun play(
        animation: GlyphAnimation,
        options: MatrixRenderOptions,
        loop: Boolean = true,
        ambientScale: Float = 1f,
    ) {
        val target = GlyphConnection.sink
        if (target == null) {
            Log.w(TAG, "play() before service connected; ignoring")
            return
        }
        player.play(
            animation,
            options.toneMapFor(animation, ambientScale),
            target,
            loop,
            options.speedPercent,
        )
    }

    /**
     * Loops [animation] for [millis], then clears the panel.
     *
     * Suspends until playback ends so the caller can hold a wake lock across it.
     */
    suspend fun playFor(
        animation: GlyphAnimation,
        options: MatrixRenderOptions,
        millis: Long,
        ambientScale: Float = 1f,
    ) {
        try {
            play(animation, options, loop = true, ambientScale = ambientScale)
            delay(millis)
        } finally {
            // Must be in a finally: GlyphPlayer runs its own job in the shared scope, so it is
            // a sibling of this coroutine rather than a child. Cancelling the caller does not
            // touch it, and its playback loop is infinite — so skipping this on cancellation
            // leaves the panel animating forever. stop() does not suspend, so it still runs
            // here even though the coroutine is already cancelled.
            stop()
        }
    }

    fun stop() {
        player.stop()
        GlyphConnection.closeAppMatrix()
    }

    /** Releases this consumer's hold on the shared binding, after a short linger. */
    fun release() {
        stop()
        GlyphConnection.release(scope)
    }

    private companion object {
        private const val TAG = "Glyphifier"
    }
}
