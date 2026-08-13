package dev.glyphifier.app.gif

import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * Two-level cache of baked animations: a versioned sidecar file per GIF, and a small in-memory
 * LRU on top.
 *
 * The point is that a notification must never trigger GIF decoding. Decoding happens once at
 * import; from then on playback reads ~99 KB of luminance instead of re-decoding megabytes.
 */
class FrameCache(private val dir: File, private val ramBudgetBytes: Int = DEFAULT_RAM_BUDGET) {

    /**
     * Access-ordered so the eldest entry is the least recently *used*, not merely the oldest.
     * Guarded by `this` — the listener and the UI both reach it.
     */
    private val ram = object : LinkedHashMap<String, GlyphAnimation>(8, 0.75f, true) {}
    private var ramBytes = 0

    private fun sidecar(id: String) = File(dir, "$id.frames")

    /** Baked animation for [id] from RAM or disk, or null when it has not been baked yet. */
    @Synchronized
    fun get(id: String): GlyphAnimation? {
        ram[id]?.let { return it }
        val fromDisk = readSidecar(id) ?: return null
        putInRam(id, fromDisk)
        return fromDisk
    }

    /** Persists [animation] and keeps it hot in RAM. */
    @Synchronized
    fun put(id: String, animation: GlyphAnimation) {
        writeSidecar(id, animation)
        putInRam(id, animation)
    }

    @Synchronized
    fun evict(id: String) {
        ram.remove(id)?.let { ramBytes -= it.byteSize }
        sidecar(id).delete()
    }

    @Synchronized
    fun hasSidecar(id: String): Boolean = sidecar(id).exists()

    /**
     * Whether [id] has a sidecar this build can actually use.
     *
     * Existence is not enough: a sidecar written by an older format version reads back as null and
     * silently costs a full GIF decode on first use. Backfill needs to know the difference, so
     * that decode happens while the phone is idle rather than while it is ringing. Reads only the
     * 20-byte header.
     */
    @Synchronized
    fun isCurrent(id: String): Boolean {
        val file = sidecar(id)
        if (!file.exists()) return false
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                input.readInt() == MAGIC &&
                    input.readInt() == VERSION &&
                    input.readInt() == Matrix.WIDTH &&
                    input.readInt() == Matrix.HEIGHT
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun putInRam(id: String, animation: GlyphAnimation) {
        // An animation larger than the whole budget would evict everything and still not fit.
        if (animation.byteSize > ramBudgetBytes) return

        ram.remove(id)?.let { ramBytes -= it.byteSize }
        ram[id] = animation
        ramBytes += animation.byteSize

        val iterator = ram.entries.iterator()
        while (ramBytes > ramBudgetBytes && iterator.hasNext()) {
            val eldest = iterator.next()
            iterator.remove()
            ramBytes -= eldest.value.byteSize
        }
    }

    /**
     * Returns null for anything unreadable — missing, truncated, or written by a different
     * format version. Callers re-bake from the GIF in that case, so a bad sidecar is a slow
     * path rather than a crash.
     */
    private fun readSidecar(id: String): GlyphAnimation? {
        val file = sidecar(id)
        if (!file.exists()) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != MAGIC) return null
                if (input.readInt() != VERSION) {
                    Log.d(TAG, "Sidecar $id has an old format; will rebake")
                    return null
                }
                val width = input.readInt()
                val height = input.readInt()
                if (width != Matrix.WIDTH || height != Matrix.HEIGHT) return null

                val frameCount = input.readInt()
                if (frameCount <= 0 || frameCount > MAX_FRAMES) return null

                val delays = IntArray(frameCount)
                val luma = ByteArray(frameCount * Matrix.SIZE)
                for (i in 0 until frameCount) {
                    delays[i] = input.readInt()
                    input.readFully(luma, i * Matrix.SIZE, Matrix.SIZE)
                }
                GlyphAnimation(frameCount, luma, delays)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Sidecar $id unreadable; will rebake", e)
            null
        }
    }

    private fun writeSidecar(id: String, animation: GlyphAnimation) {
        if (animation.isEmpty) return
        val file = sidecar(id)
        // Write beside the target and rename, so an interrupted write cannot leave a
        // half-written sidecar that reads as valid.
        val temp = File(dir, "$id.frames.tmp")
        try {
            DataOutputStream(temp.outputStream().buffered()).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeInt(Matrix.WIDTH)
                out.writeInt(Matrix.HEIGHT)
                out.writeInt(animation.frameCount)
                for (i in 0 until animation.frameCount) {
                    out.writeInt(animation.delaysMs[i])
                    out.write(animation.luma, i * Matrix.SIZE, Matrix.SIZE)
                }
            }
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            Log.d(TAG, "Baked $id: ${animation.frameCount} frames, ${file.length()} bytes")
        } catch (e: Exception) {
            Log.e(TAG, "Could not write sidecar for $id", e)
            temp.delete()
        }
    }

    private companion object {
        private const val TAG = "Glyphifier"

        /** "GLYF" */
        private const val MAGIC = 0x474C5946

        /**
         * Bump this whenever the *meaning* of the stored luminance changes, not just the layout.
         *
         * v2 is the linear-light conversion. The bytes are laid out exactly as v1 laid them out,
         * so nothing here needed changing — but a v1 sidecar holds values produced by the old
         * gamma-space average, and silently mixing the two would leave already-imported GIFs
         * looking muddy forever. Rejecting them makes [GifLibrary] rebake from the original GIF.
         */
        private const val VERSION = 2

        /** Sanity bound so a corrupt header cannot make us allocate gigabytes. */
        private const val MAX_FRAMES = 20_000

        /** ~40 animations at 99 KB each; eviction is by real size, not a guessed count. */
        private const val DEFAULT_RAM_BUDGET = 4 * 1024 * 1024
    }
}
