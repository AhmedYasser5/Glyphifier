package dev.glyphifier.app.gif

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * One GIF held in the library. [id] is what a rule stores.
 *
 * @param options this GIF's own settings, or null to follow the shared defaults. A dark GIF needs
 *   lifting whichever rule plays it, and a threshold tuned for one GIF's contrast usually ruins
 *   another's. Defaulted, so an older `index.json` still loads.
 * @param speedPercent **legacy**, from when speed was always per-GIF and could not follow the
 *   shared defaults. Never set on new entries; [GifLibrary.list] folds it into [options] on load.
 *   It stays in the model because dropping it would make `ignoreUnknownKeys` discard it silently,
 *   quietly resetting a GIF the user had already slowed down or sped up.
 */
@Serializable
data class GifEntry(
    val id: String,
    val name: String,
    val options: MatrixRenderOptions? = null,
    val speedPercent: Int? = null,
)

/**
 * The collection of GIFs the user has imported.
 *
 * GIFs are copied into internal storage rather than referenced by `content://` URI, because the
 * notification listener and the Glyph Toy hold no read grant for a URI the Activity was given.
 *
 * Frames are **baked once at import** into a sidecar via [FrameCache]; nothing on the
 * notification path decodes a GIF. The original file is kept only so frames can be rebuilt if
 * the sidecar format changes.
 */
class GifLibrary(private val context: Context) {

    private val dir: File
        get() = File(context.filesDir, "gifs").apply { mkdirs() }

    private val indexFile: File get() = File(dir, "index.json")

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private val frames: FrameCache get() = cacheFor(dir)

    private fun fileFor(id: String) = File(dir, "$id.gif")

    fun list(): List<GifEntry> {
        migrateLegacySingleGifIfNeeded()
        val file = indexFile
        if (!file.exists()) return emptyList()

        // Cached against the file's own stamp: the notification path reads the index to find a
        // GIF's speed, and re-parsing JSON for every notification is work for nothing.
        val stamp = file.lastModified() to file.length()
        cached[file.absolutePath]?.let { (cachedStamp, entries) ->
            if (cachedStamp == stamp) return entries
        }

        return try {
            json.decodeFromString<List<GifEntry>>(file.readText())
                .filter { fileFor(it.id).exists() }
                .map(::migrate)
                .also { cached[file.absolutePath] = stamp to it }
        } catch (e: Exception) {
            Log.e(TAG, "GIF index unreadable", e)
            emptyList()
        }
    }

    /**
     * Folds a legacy per-GIF [GifEntry.speedPercent] into [GifEntry.options].
     *
     * A GIF that carried a non-default speed necessarily gains its own options object, because
     * that is now the only place a speed can live — which also means it shows up as "settings just
     * for this GIF" in the UI. That is the honest outcome: it *did* have a setting of its own.
     * Migrating in memory is enough for correctness; the next write persists the new shape.
     */
    private fun migrate(entry: GifEntry): GifEntry {
        val legacy = entry.speedPercent ?: return entry
        val speed = PlaybackSpeed.clamp(legacy)
        // A legacy entry sitting at the default had no real preference to preserve.
        if (speed == PlaybackSpeed.NORMAL && entry.options == null) {
            return entry.copy(speedPercent = null)
        }
        val base = entry.options ?: MatrixRenderOptions()
        return entry.copy(options = base.copy(speedPercent = speed), speedPercent = null)
    }

    fun get(id: String): GifEntry? = list().firstOrNull { it.id == id }

    /**
     * This GIF's own settings, or null when it follows the shared defaults.
     *
     * Callers resolve the full chain themselves — rule override, then this, then
     * [GifSettings.options] — so the order stays visible at each playback site rather than being
     * buried here where the global settings are not in reach.
     */
    fun optionsFor(id: String?): MatrixRenderOptions? = id?.let { get(it) }?.options

    /** Sets this GIF's own settings, or clears it back to the shared defaults with null. */
    fun setOptions(id: String, options: MatrixRenderOptions?) = writeIndex(
        list().map { if (it.id == id) it.copy(options = options) else it }
    )

    private fun writeIndex(entries: List<GifEntry>) {
        try {
            indexFile.writeText(json.encodeToString(entries))
            cached.remove(indexFile.absolutePath)
        } catch (e: Exception) {
            Log.e(TAG, "Could not write GIF index", e)
        }
    }

    /**
     * Copies the GIF behind [uri] into the library and bakes its frames.
     *
     * The bytes are decoded before anything is written, so a broken or non-animated file is
     * rejected without disturbing the library — and that same decode is what gets persisted,
     * so validation costs nothing extra.
     */
    fun import(uri: Uri): Result<GifEntry> {
        val bytes = try {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            Log.e(TAG, "Could not read $uri", e)
            null
        } ?: return Result.failure(IllegalArgumentException("Could not read that file."))

        val baked = GifToMatrix.bake(bytes)
        if (baked.isEmpty) {
            return Result.failure(IllegalArgumentException("That file is not an image or video we can read."))
        }

        return try {
            val entry = GifEntry(id = UUID.randomUUID().toString(), name = displayNameOf(uri))
            fileFor(entry.id).writeBytes(bytes)
            frames.put(entry.id, baked)
            writeIndex(list() + entry)
            Log.d(TAG, "Imported GIF ${entry.name} as ${entry.id}")
            Result.success(entry)
        } catch (e: Exception) {
            Log.e(TAG, "Could not save imported GIF", e)
            Result.failure(IllegalStateException("Could not save that file."))
        }
    }

    fun delete(id: String) {
        fileFor(id).delete()
        frames.evict(id)
        writeIndex(list().filterNot { it.id == id })
    }

    fun rename(id: String, name: String) =
        writeIndex(list().map { if (it.id == id) it.copy(name = name) else it })

    /**
     * Baked frames for [id], falling back to the bundled sample when [id] is unknown — so a rule
     * pointing at a deleted GIF still shows something rather than nothing.
     *
     * Bakes on demand for GIFs imported before sidecars existed, then persists the result so it
     * only ever happens once.
     */
    fun animation(id: String?): GlyphAnimation {
        if (id != null) {
            frames.get(id)?.let { return it }
            val source = fileFor(id)
            if (source.exists()) {
                val baked = try {
                    GifToMatrix.bake(source.readBytes())
                } catch (e: Exception) {
                    Log.e(TAG, "Could not bake $id", e)
                    GlyphAnimation.EMPTY
                }
                if (!baked.isEmpty) {
                    frames.put(id, baked)
                    return baked
                }
            }
        }
        return sampleAnimation()
    }

    /**
     * Bakes any library GIF whose sidecar is missing or written by an older format. Safe to call
     * repeatedly.
     *
     * Checking the version and not just existence is what keeps a format bump — like v2's
     * linear-light conversion — from charging the first notification after an upgrade for a full
     * GIF decode.
     */
    fun bakeMissingSidecars() {
        list().forEach { entry ->
            if (!frames.isCurrent(entry.id)) {
                Log.d(TAG, "Backfilling sidecar for ${entry.name}")
                animation(entry.id)
            }
        }
    }

    private fun sampleAnimation(): GlyphAnimation {
        frames.get(SAMPLE_ID)?.let { return it }
        val baked = try {
            context.assets.open(GifAssets.DEFAULT_ASSET).use { GifToMatrix.bake(it) }
        } catch (e: Exception) {
            Log.e(TAG, "Could not bake the bundled sample", e)
            GlyphAnimation.EMPTY
        }
        if (!baked.isEmpty) frames.put(SAMPLE_ID, baked)
        return baked
    }

    /**
     * Adopts v1's `current.gif` as a library entry on first run, so an already-imported GIF
     * survives the upgrade instead of silently disappearing.
     */
    private fun migrateLegacySingleGifIfNeeded() {
        val legacy = File(dir, "current.gif")
        if (!legacy.exists() || indexFile.exists()) return

        val name = context.getSharedPreferences("glyphifier", Context.MODE_PRIVATE)
            .getString("gif_name", null) ?: "Imported GIF"
        val entry = GifEntry(id = UUID.randomUUID().toString(), name = name)
        try {
            legacy.copyTo(fileFor(entry.id), overwrite = true)
            legacy.delete()
            writeIndex(listOf(entry))
            Log.d(TAG, "Migrated legacy current.gif to library entry ${entry.id}")
        } catch (e: Exception) {
            Log.e(TAG, "Could not migrate legacy GIF", e)
        }
    }

    /** Last-resort label shown in the library, so it must not assume the file was a GIF. */
    private fun displayNameOf(uri: Uri): String =
        queryDisplayName(uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "Imported file"

    private fun queryDisplayName(uri: Uri): String? = try {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor: Cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    } catch (e: Exception) {
        Log.w(TAG, "Could not read display name for $uri", e)
        null
    }

    companion object {
        private const val TAG = "Glyphifier"
        private const val SAMPLE_ID = "__bundled_sample__"

        /**
         * One cache per storage directory, shared across the several [GifLibrary] instances the
         * app creates (view models, listener, toy). Without this each would keep its own copy of
         * the same frames in RAM.
         */
        private val caches = HashMap<String, FrameCache>()

        /**
         * Parsed `index.json` per directory, keyed by the file's (mtime, length).
         *
         * Concurrent because the listener and the UI live in one process and both read it. The
         * stamp alone is not quite enough — an mtime has second granularity on some filesystems,
         * and changing a speed does not change the file's length — so [writeIndex] also drops the
         * entry explicitly.
         */
        private val cached =
            java.util.concurrent.ConcurrentHashMap<String, Pair<Pair<Long, Long>, List<GifEntry>>>()

        @Synchronized
        private fun cacheFor(dir: File): FrameCache =
            caches.getOrPut(dir.absolutePath) { FrameCache(dir) }

        /** Test seam: drops the shared caches so each test starts clean. */
        @Synchronized
        fun clearCaches() {
            caches.clear()
            cached.clear()
        }
    }
}
