package dev.glyphifier.app.glyph

import android.content.Context
import android.util.Log
import com.nothing.ketchum.GlyphMatrixManager
import dev.glyphifier.app.gif.GifLibrary
import dev.glyphifier.app.gif.GifSettings
import dev.glyphifier.app.gif.GlyphAnimation
import dev.glyphifier.app.gif.MatrixRenderOptions
import dev.glyphifier.app.gif.PlaybackSpeed
import dev.glyphifier.app.gif.ToneMap
import dev.glyphifier.app.rules.GlyphifierSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The Glyph Toy entry: appears in Settings > Glyph Interface > Glyph Toys and loops the
 * bundled GIF while selected.
 *
 * Playback starts as soon as the Toy is selected — the long-press below is an extra control that
 * pauses and resumes it, not the thing that starts it. Documenting it the other way round is how
 * the Setup screen ended up telling people a long-press was required.
 */
class GlyphifierToyService : GlyphMatrixService(TAG) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val player = GlyphPlayer(scope)

    private var sink: MatrixSink? = null
    private var animation: GlyphAnimation = GlyphAnimation.EMPTY
    private var toneMap: ToneMap = MatrixRenderOptions().toneMapFor(GlyphAnimation.EMPTY)

    /** Kept alongside [toneMap] so a long-press can restart playback at the resolved speed. */
    private var speedPercent: Int = PlaybackSpeed.NORMAL

    override fun performOnServiceConnected(context: Context, glyphMatrixManager: GlyphMatrixManager) {
        val frameSink = ToyFrameSink(glyphMatrixManager)
        sink = frameSink

        scope.launch {
            // The toy is started by the system whenever it is the selected Glyph Toy, so the
            // "leave my panel alone" switch has to be honoured here too — this service never goes
            // through GlyphConnection, and gets its manager handed to it by Nothing's base class.
            if (!GlyphifierSettings(context).glyphEnabled) {
                Log.d(TAG, "Glyph output is off; the toy will stay dark")
                frameSink.push(IntArray(dev.glyphifier.app.gif.Matrix.SIZE))
                return@launch
            }

            // Reads the GIF chosen for the Toy, with the render options it was tuned with.
            val settings = GifSettings(context)
            val library = GifLibrary(context)
            animation = library.animation(settings.toyGifId)
            if (animation.isEmpty) {
                Log.e(TAG, "No frames available; nothing to show")
                return@launch
            }
            // The toy has no rule, so the chain is just the GIF's own look then the defaults.
            val options = library.optionsFor(settings.toyGifId) ?: settings.options
            // The toy runs for as long as it is selected, so a reading taken now would be stale
            // within minutes. It gets the content term without the ambient one.
            toneMap = options.toneMapFor(animation)
            speedPercent = options.speedPercent
            Log.d(
                TAG,
                "Playing ${animation.frameCount} frames " +
                    "(${animation.totalDurationMs(speedPercent)}ms loop at $speedPercent%)",
            )
            player.play(animation, toneMap, frameSink, speedPercent = speedPercent)
        }
    }

    override fun onTouchPointLongPress() {
        val frameSink = sink ?: return
        // Checked again here, not just at connect: the toy stays selected for days, so the switch
        // may well have been turned off since this service started.
        if (player.isPlaying || !GlyphifierSettings(this).glyphEnabled) {
            player.stop()
            scope.launch { frameSink.push(IntArray(dev.glyphifier.app.gif.Matrix.SIZE)) }
        } else {
            player.play(animation, toneMap, frameSink, speedPercent = speedPercent)
        }
    }

    override fun performOnServiceDisconnected(context: Context) {
        player.stop()
        scope.cancel()
    }

    private companion object {
        private const val TAG = "GlyphifierToy"
    }
}
