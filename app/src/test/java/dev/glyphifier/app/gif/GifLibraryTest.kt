package dev.glyphifier.app.gif

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GifLibraryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var library: GifLibrary

    @Before
    fun setUp() {
        File(context.filesDir, "gifs").deleteRecursively()
        GifLibrary.clearCaches()
        context.getSharedPreferences("glyphifier", Context.MODE_PRIVATE).edit().clear().commit()
        library = GifLibrary(context)
    }

    private fun sampleUri(name: String = "picked.gif"): Uri {
        val file = File(context.cacheDir, name)
        context.assets.open(GifAssets.DEFAULT_ASSET).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return Uri.fromFile(file)
    }

    @Test
    fun `starts empty and falls back to the bundled sample`() {
        assertTrue(library.list().isEmpty())
        assertTrue(library.animation(null).frameCount > 1)
    }

    @Test
    fun `imported gifs accumulate and keep distinct ids`() {
        val a = library.import(sampleUri("a.gif")).getOrThrow()
        val b = library.import(sampleUri("b.gif")).getOrThrow()

        assertEquals(listOf("a.gif", "b.gif"), library.list().map { it.name })
        assertTrue(a.id != b.id)
        assertTrue(library.animation(a.id).frameCount > 1)
    }

    @Test
    fun `a non-gif is rejected and the library is untouched`() {
        library.import(sampleUri("good.gif")).getOrThrow()
        val junk = File(context.cacheDir, "bad.gif").apply { writeText("not a gif") }

        assertTrue(library.import(Uri.fromFile(junk)).isFailure)
        assertEquals(listOf("good.gif"), library.list().map { it.name })
    }

    @Test
    fun `delete removes the entry and its file`() {
        val entry = library.import(sampleUri()).getOrThrow()
        library.delete(entry.id)

        assertTrue(library.list().isEmpty())
        assertTrue(File(context.filesDir, "gifs/${entry.id}.gif").exists().not())
    }

    @Test
    fun `a rule pointing at a deleted gif still renders the sample`() {
        val entry = library.import(sampleUri()).getOrThrow()
        library.delete(entry.id)

        assertTrue(library.animation(entry.id).frameCount > 1)
    }

    @Test
    fun `rename updates the entry`() {
        val entry = library.import(sampleUri()).getOrThrow()
        library.rename(entry.id, "Cat")
        assertEquals("Cat", library.get(entry.id)?.name)
    }

    @Test
    fun `a v1 current-gif is adopted into the library rather than lost`() {
        // Recreate exactly what v1 left behind.
        val dir = File(context.filesDir, "gifs").apply { mkdirs() }
        context.assets.open(GifAssets.DEFAULT_ASSET).use { input ->
            File(dir, "current.gif").outputStream().use { input.copyTo(it) }
        }
        context.getSharedPreferences("glyphifier", Context.MODE_PRIVATE)
            .edit().putString("gif_name", "glyph_animation_cat.gif").commit()

        val entries = GifLibrary(context).list()

        assertEquals(1, entries.size)
        assertEquals("glyph_animation_cat.gif", entries.single().name)
        assertTrue(File(dir, "current.gif").exists().not())
        assertNotNull(GifLibrary(context).get(entries.single().id))
    }

    @Test
    fun `a baked sidecar is written on import so playback never decodes`() {
        val entry = library.import(sampleUri()).getOrThrow()
        assertTrue(File(context.filesDir, "gifs/${entry.id}.frames").exists())
    }

    @Test
    fun `backfill bakes sidecars for gifs imported before they existed`() {
        val entry = library.import(sampleUri()).getOrThrow()
        File(context.filesDir, "gifs/${entry.id}.frames").delete()
        GifLibrary.clearCaches()

        GifLibrary(context).bakeMissingSidecars()

        assertTrue(File(context.filesDir, "gifs/${entry.id}.frames").exists())
    }

    @Test
    fun `backfill rebakes a sidecar left behind by an older format version`() {
        // The trap this guards: a stale sidecar exists, so an existence check would skip it, and
        // the rebake would instead land on the first notification after the upgrade — decoding a
        // multi-megabyte GIF while the phone is ringing.
        val entry = library.import(sampleUri()).getOrThrow()
        val sidecar = File(context.filesDir, "gifs/${entry.id}.frames")
        val stale = sidecar.readBytes().also { it[7] = (it[7] - 1).toByte() }
        sidecar.writeBytes(stale)
        GifLibrary.clearCaches()

        GifLibrary(context).bakeMissingSidecars()

        assertFalse("the stale sidecar was left in place", sidecar.readBytes().contentEquals(stale))
        assertTrue(GifLibrary(context).animation(entry.id).frameCount > 1)
    }

    @Test
    fun `a gif imported before speeds existed defaults to its own timing`() {
        val entry = library.import(sampleUri()).getOrThrow()
        // Exactly what an older index.json looks like: no speed and no options at all.
        File(context.filesDir, "gifs/index.json")
            .writeText("""[{"id":"${entry.id}","name":"${entry.name}"}]""")
        GifLibrary.clearCaches()

        val reloaded = GifLibrary(context)
        assertNull("no settings of its own means it follows the defaults", reloaded.optionsFor(entry.id))
    }

    @Test
    fun `a legacy per-gif speed is folded into that gif's own settings`() {
        // Speed used to live beside the entry and was always per-GIF. Dropping the field would
        // let ignoreUnknownKeys discard it silently, quietly resetting a GIF the user had sped up.
        val entry = library.import(sampleUri()).getOrThrow()
        File(context.filesDir, "gifs/index.json")
            .writeText("""[{"id":"${entry.id}","name":"${entry.name}","speedPercent":250}]""")
        GifLibrary.clearCaches()

        assertEquals(250, GifLibrary(context).optionsFor(entry.id)?.speedPercent)
    }

    @Test
    fun `a legacy speed migrates alongside a look the gif already had`() {
        val entry = library.import(sampleUri()).getOrThrow()
        File(context.filesDir, "gifs/index.json").writeText(
            """[{"id":"${entry.id}","name":"${entry.name}","speedPercent":50,""" +
                """"options":{"brightness":64}}]"""
        )
        GifLibrary.clearCaches()

        val options = GifLibrary(context).optionsFor(entry.id)
        assertEquals("the speed must not clobber the stored look", 64, options?.brightness)
        assertEquals(50, options?.speedPercent)
    }

    @Test
    fun `a legacy speed sitting at the default does not invent settings`() {
        // 100 was no preference at all, so it must not promote the GIF to "custom settings".
        val entry = library.import(sampleUri()).getOrThrow()
        File(context.filesDir, "gifs/index.json")
            .writeText("""[{"id":"${entry.id}","name":"${entry.name}","speedPercent":100}]""")
        GifLibrary.clearCaches()

        assertNull(GifLibrary(context).optionsFor(entry.id))
    }

    @Test
    fun `speed now follows the same per-gif or default scoping as the look`() {
        val a = library.import(sampleUri("a.gif")).getOrThrow()
        val b = library.import(sampleUri("b.gif")).getOrThrow()

        library.setOptions(a.id, MatrixRenderOptions(speedPercent = 200, brightness = 64))
        GifLibrary.clearCaches()

        val reloaded = GifLibrary(context)
        assertEquals(200, reloaded.optionsFor(a.id)?.speedPercent)
        assertNull("the other GIF keeps following the defaults", reloaded.optionsFor(b.id))
    }

    @Test
    fun `a gif follows the shared defaults until it is given its own look`() {
        val entry = library.import(sampleUri()).getOrThrow()
        assertNull("a fresh GIF should have no look of its own", library.optionsFor(entry.id))
    }

    @Test
    fun `per-gif options survive a reload and do not leak to other gifs`() {
        val a = library.import(sampleUri("a.gif")).getOrThrow()
        val b = library.import(sampleUri("b.gif")).getOrThrow()

        library.setOptions(a.id, MatrixRenderOptions(brightness = 64, threshold = 90, dither = true))
        GifLibrary.clearCaches()

        val reloaded = GifLibrary(context)
        val loaded = reloaded.optionsFor(a.id)
        assertEquals(64, loaded?.brightness)
        assertEquals(90, loaded?.threshold)
        assertEquals(true, loaded?.dither)
        assertNull("the other GIF should be untouched", reloaded.optionsFor(b.id))
    }

    @Test
    fun `clearing a gif's options puts it back on the shared defaults`() {
        val entry = library.import(sampleUri()).getOrThrow()
        library.setOptions(entry.id, MatrixRenderOptions(brightness = 32))
        assertNotNull(library.optionsFor(entry.id))

        library.setOptions(entry.id, null)

        assertNull(library.optionsFor(entry.id))
    }

    @Test
    fun `a gif imported before per-gif looks existed follows the defaults`() {
        val entry = library.import(sampleUri()).getOrThrow()
        // Exactly what an older index.json looks like: neither speed nor options.
        File(context.filesDir, "gifs/index.json")
            .writeText("""[{"id":"${entry.id}","name":"${entry.name}"}]""")
        GifLibrary.clearCaches()

        val reloaded = GifLibrary(context)
        assertNull(reloaded.optionsFor(entry.id))
        assertEquals(entry.name, reloaded.get(entry.id)?.name)
    }

    @Test
    fun `the look resolves most-specific-first - rule, then gif, then defaults`() {
        // The chain is written out at each playback site (listener, rule test, toy). Getting the
        // order wrong there fails silently — the panel just renders with the wrong look.
        val entry = library.import(sampleUri()).getOrThrow()
        val settings = GifSettings(context)
        settings.options = MatrixRenderOptions(brightness = 10)

        fun resolve(ruleOptions: MatrixRenderOptions?) =
            ruleOptions ?: library.optionsFor(entry.id) ?: settings.options

        assertEquals("falls back to the defaults", 10, resolve(null).brightness)

        library.setOptions(entry.id, MatrixRenderOptions(brightness = 20))
        assertEquals("the GIF's own look beats the defaults", 20, resolve(null).brightness)

        assertEquals(
            "a rule override beats the GIF's own look",
            30,
            resolve(MatrixRenderOptions(brightness = 30)).brightness,
        )
    }

    @Test
    fun `the cached index still sees an options change written through it`() {
        // Same trap as the speed cache: brightness 255 -> 254 changes neither mtime granularity
        // nor length, so the write has to invalidate explicitly.
        val entry = library.import(sampleUri()).getOrThrow()
        library.setOptions(entry.id, MatrixRenderOptions(brightness = 255))
        assertEquals(255, library.optionsFor(entry.id)?.brightness)

        library.setOptions(entry.id, MatrixRenderOptions(brightness = 254))

        assertEquals(254, library.optionsFor(entry.id)?.brightness)
    }
}
