package dev.glyphifier.app.glyph

import android.util.Log
import com.nothing.ketchum.GlyphMatrixManager

/**
 * Where a rendered frame goes.
 *
 * The SDK has two mutually exclusive write paths and picking the wrong one is silent
 * failure, so the choice is isolated here and [GlyphPlayer] stays agnostic. The
 * notification pipeline will reuse [AppFrameSink] unchanged.
 */
fun interface MatrixSink {
    fun push(frame: IntArray)
}

private const val TAG = "Glyphifier"

/**
 * Writes via `setMatrixFrame` — correct from inside a Glyph Toy service, where this
 * service currently owns the panel.
 */
class ToyFrameSink(private val manager: GlyphMatrixManager) : MatrixSink {
    override fun push(frame: IntArray) {
        try {
            manager.setMatrixFrame(frame)
        } catch (e: Exception) {
            Log.e(TAG, "setMatrixFrame failed", e)
        }
    }
}

/**
 * Writes via `setAppMatrixFrame` — the app-driven path, which coexists with whatever
 * Glyph Toy is active instead of fighting it.
 *
 * Requires system build 20250801 or newer; on older builds the calls are rejected.
 */
class AppFrameSink(private val manager: GlyphMatrixManager) : MatrixSink {
    override fun push(frame: IntArray) {
        try {
            manager.setAppMatrixFrame(frame)
        } catch (e: Exception) {
            Log.e(TAG, "setAppMatrixFrame failed", e)
        }
    }
}
