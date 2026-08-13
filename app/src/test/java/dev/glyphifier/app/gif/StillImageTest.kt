package dev.glyphifier.app.gif

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import android.content.Context
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Still photos, which reach the panel through the same pipeline as GIFs.
 *
 * The point of the design is that a still is just a one-frame animation, so most of these assert
 * that nothing downstream has to know the difference.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StillImageTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var library: GifLibrary

    @Before
    fun setUp() {
        File(context.filesDir, "gifs").deleteRecursively()
        GifLibrary.clearCaches()
        library = GifLibrary(context)
    }

    /** A solid-colour still in [format], as encoded bytes. */
    private fun still(
        color: Int = Color.WHITE,
        width: Int = 64,
        height: Int = 64,
        format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return ByteArrayOutputStream().also { bitmap.compress(format, 100, it) }.toByteArray()
    }

    private fun uriFor(bytes: ByteArray, name: String): Uri =
        Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(bytes) })

    @Test
    fun `a png bakes to a single frame`() {
        val animation = GifToMatrix.bake(still())

        assertEquals(1, animation.frameCount)
        assertEquals(Matrix.SIZE, animation.luma.size)
    }

    @Test
    fun `a jpeg bakes too`() {
        val animation = GifToMatrix.bake(still(format = Bitmap.CompressFormat.JPEG))
        assertEquals(1, animation.frameCount)
    }

    @Test
    fun `a still gets a real frame delay, not zero`() {
        // Zero would make "3 loops" an instant flash, and would spin the playback loop.
        val animation = GifToMatrix.bake(still())

        assertTrue("a still needs a usable loop length", animation.totalDurationMs >= 500)
        assertTrue(animation.delaysMs.single() > 0)
    }

    @Test
    fun `a white still lights the whole panel and a black one lights none of it`() {
        val lut = MatrixRenderOptions(autoLevels = AutoLevels.OFF).toLut()

        val white = GifToMatrix.bake(still(Color.WHITE)).frame(0, lut)
        val black = GifToMatrix.bake(still(Color.BLACK)).frame(0, lut)

        assertTrue("white should be fully lit", white.all { it == 255 })
        assertTrue("black should be fully dark", black.all { it == 0 })
    }

    @Test
    fun `a still goes through the same conversion as a gif frame`() {
        // Mid-grey in sRGB is not half the light, so the same linear-light handling has to apply
        // here as it does to GIF frames.
        val grey = GifToMatrix.bake(still(Color.rgb(128, 128, 128)))
        val value = grey.luma[0].toInt() and 0xFF

        assertEquals("a still must not bypass the linear-light path", 128, value)
    }

    @Test
    fun `a large photo is bounded rather than decoded whole`() {
        // A full-size decode of a many-megapixel photo would be hundreds of MB of ARGB.
        val animation = GifToMatrix.bake(still(width = 4000, height = 3000))

        assertEquals(1, animation.frameCount)
        assertEquals(Matrix.SIZE, animation.luma.size)
    }

    @Test
    fun `a non-square photo still fills every cell`() {
        val animation = GifToMatrix.bake(still(width = 800, height = 200))
        assertEquals(Matrix.SIZE, animation.luma.size)
    }

    @Test
    fun `importing a photo works exactly like importing a gif`() {
        val entry = library.import(uriFor(still(), "photo.png")).getOrThrow()

        assertEquals(listOf("photo.png"), library.list().map { it.name })
        assertEquals(1, library.animation(entry.id).frameCount)
        // Baked at import like everything else, so no notification ever decodes it.
        assertTrue(File(context.filesDir, "gifs/${entry.id}.frames").exists())
    }

    @Test
    fun `photos and gifs coexist in one library`() {
        val gif = library.import(gifUri()).getOrThrow()
        val photo = library.import(uriFor(still(), "photo.png")).getOrThrow()

        assertTrue("the GIF should still animate", library.animation(gif.id).frameCount > 1)
        assertEquals(1, library.animation(photo.id).frameCount)
    }

    @Test
    fun `a still carries its own settings just as a gif does`() {
        val entry = library.import(uriFor(still(), "photo.png")).getOrThrow()
        library.setOptions(entry.id, MatrixRenderOptions(brightness = 64, speedPercent = 200))
        GifLibrary.clearCaches()

        val options = GifLibrary(context).optionsFor(entry.id)
        assertEquals(64, options?.brightness)
        assertEquals(200, options?.speedPercent)
    }

    @Test
    fun `garbage is still rejected rather than imported as a blank image`() {
        val junk = uriFor("this is not an image at all".toByteArray(), "junk.png")
        assertTrue(library.import(junk).isFailure)
        assertTrue(library.list().isEmpty())
    }

    @Test
    fun `an empty file is rejected`() {
        assertTrue(library.import(uriFor(ByteArray(0), "empty.png")).isFailure)
    }

    @Test
    fun `a still resolves options through the same chain as a gif`() {
        val entry = library.import(uriFor(still(), "photo.png")).getOrThrow()
        assertNull("no settings of its own means it follows the defaults", library.optionsFor(entry.id))
    }

    private fun gifUri(): Uri {
        val file = File(context.cacheDir, "sample.gif")
        context.assets.open(GifAssets.DEFAULT_ASSET).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        return Uri.fromFile(file)
    }
}
