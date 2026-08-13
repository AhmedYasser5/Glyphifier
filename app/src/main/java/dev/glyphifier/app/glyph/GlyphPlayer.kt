package dev.glyphifier.app.glyph

import dev.glyphifier.app.gif.FrameSchedule
import dev.glyphifier.app.gif.GlyphAnimation
import dev.glyphifier.app.gif.Matrix
import dev.glyphifier.app.gif.PlaybackSpeed
import dev.glyphifier.app.gif.ToneMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plays a baked [GlyphAnimation] to a [MatrixSink].
 *
 * Following the shape of Nothing's AnimationDemoService: the loop runs off the main thread, but
 * every SDK write is marshalled onto the main dispatcher.
 */
class GlyphPlayer(private val scope: CoroutineScope) {

    private var job: Job? = null

    /** Reused across every frame so playback allocates nothing per push. */
    private val scratch = IntArray(Matrix.SIZE)
    private val previous = IntArray(Matrix.SIZE)

    val isPlaying: Boolean get() = job?.isActive == true

    /**
     * Starts playback, replacing anything already running.
     *
     * @param toneMap how luminance becomes panel brightness; see `MatrixRenderOptions.toneMapFor`.
     * @param loop when false the animation plays once and leaves the last frame up.
     * @param speedPercent playback rate relative to the GIF's declared timing; see [PlaybackSpeed].
     */
    fun play(
        animation: GlyphAnimation,
        toneMap: ToneMap,
        sink: MatrixSink,
        loop: Boolean = true,
        speedPercent: Int = PlaybackSpeed.NORMAL,
    ) {
        stop()
        if (animation.isEmpty) return

        // Speed is applied here rather than to the stored delays, so the sidecar keeps the GIF's
        // real timing and a speed change needs no rebake. The ~25fps ceiling coalesces frames
        // rather than stretching them, which is what keeps the wall-clock timing correct — see
        // FrameSchedule, which the on-screen previews share so they cannot drift from this.
        val schedule = FrameSchedule.of(animation.delaysMs, speedPercent, MIN_FRAME_MS)
        if (schedule.isEmpty) return

        job = scope.launch(Dispatchers.Default) {
            var hasPrevious = false
            do {
                for (step in 0 until schedule.size) {
                    if (!isActive) return@launch

                    animation.renderInto(schedule.frames[step], toneMap, scratch)

                    // GIFs commonly hold a static region across several frames, and re-sending an
                    // identical frame is a wasted IPC round trip.
                    //
                    // This used to re-assert the frame on a timer as well, to take the panel back
                    // from whoever wrote over us. That was built on a misreading: the writer that
                    // beats us is the system's audio-driven light path, which holds priority for
                    // the whole ringtone rather than winning a race on the last write. Pushing
                    // more often does not beat it, it just loses more often. See PanelConflicts.
                    if (!hasPrevious || !scratch.contentEquals(previous)) {
                        // Safe to hand the buffer over: withContext suspends until the SDK call
                        // returns, so it is fully consumed before the next frame overwrites it.
                        withContext(Dispatchers.Main) { sink.push(scratch) }
                        scratch.copyInto(previous)
                        hasPrevious = true
                    }

                    delay(schedule.holdsMs[step].toLong())
                }
            } while (loop && isActive)
        }
    }

    /** Stops playback. Leaves whatever frame was last pushed on the panel. */
    fun stop() {
        job?.cancel()
        job = null
    }

    private companion object {
        /** ~25fps ceiling. */
        private const val MIN_FRAME_MS = 40
    }
}
