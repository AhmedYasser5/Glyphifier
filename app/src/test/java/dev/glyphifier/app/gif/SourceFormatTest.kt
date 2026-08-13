package dev.glyphifier.app.gif

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Media identification, on synthetic headers.
 *
 * Pure JVM: no Robolectric, and deliberately not dependent on any decoder actually accepting the
 * bytes — the point of classifying by magic number is that it does not vary with the platform.
 */
class SourceFormatTest {

    /** A header with [signature] at offset 0, padded to a plausible length. */
    private fun header(vararg bytes: Int): ByteArray =
        ByteArray(32) { i -> if (i < bytes.size) bytes[i].toByte() else 0 }

    private fun ascii(text: String, padTo: Int = 32): ByteArray =
        ByteArray(padTo) { i -> if (i < text.length) text[i].code.toByte() else 0 }

    /** An ISO-BMFF header: a box length, "ftyp", then the brand. */
    private fun isoBmff(brand: String): ByteArray {
        val out = ByteArray(32)
        listOf(0, 0, 0, 0x20).forEachIndexed { i, b -> out[i] = b.toByte() }
        "ftyp".forEachIndexed { i, c -> out[4 + i] = c.code.toByte() }
        brand.forEachIndexed { i, c -> out[8 + i] = c.code.toByte() }
        return out
    }

    @Test
    fun `gifs are recognised`() {
        assertEquals(MediaKind.GIF, SourceFormat.classify(ascii("GIF89a")))
        assertEquals(MediaKind.GIF, SourceFormat.classify(ascii("GIF87a")))
    }

    @Test
    fun `common still formats are recognised`() {
        assertEquals(MediaKind.STILL, SourceFormat.classify(header(0x89, 0x50, 0x4E, 0x47)))
        assertEquals(MediaKind.STILL, SourceFormat.classify(header(0xFF, 0xD8, 0xFF)))
        assertEquals(MediaKind.STILL, SourceFormat.classify(ascii("BM")))
    }

    @Test
    fun `riff containers are told apart by what they declare`() {
        // WebP and AVI share the RIFF wrapper and differ only in the second four bytes.
        val webp = ascii("RIFF").also { "WEBP".forEachIndexed { i, c -> it[8 + i] = c.code.toByte() } }
        val avi = ascii("RIFF").also { "AVI ".forEachIndexed { i, c -> it[8 + i] = c.code.toByte() } }

        assertEquals(MediaKind.STILL, SourceFormat.classify(webp))
        assertEquals(MediaKind.VIDEO, SourceFormat.classify(avi))
    }

    @Test
    fun `mp4 and heic are told apart by brand, not by ftyp alone`() {
        // The trap: both are ISO-BMFF and both begin with "ftyp". Treating every ftyp file as an
        // image sends an MP4 to the image decoder, which rejects it — a video that silently
        // refuses to import for no visible reason.
        assertEquals(MediaKind.VIDEO, SourceFormat.classify(isoBmff("isom")))
        assertEquals(MediaKind.VIDEO, SourceFormat.classify(isoBmff("mp42")))
        assertEquals(MediaKind.VIDEO, SourceFormat.classify(isoBmff("3gp4")))
        assertEquals(MediaKind.VIDEO, SourceFormat.classify(isoBmff("qt  ")))

        assertEquals(MediaKind.STILL, SourceFormat.classify(isoBmff("heic")))
        assertEquals(MediaKind.STILL, SourceFormat.classify(isoBmff("heix")))
        assertEquals(MediaKind.STILL, SourceFormat.classify(isoBmff("mif1")))
        assertEquals(MediaKind.STILL, SourceFormat.classify(isoBmff("avif")))
    }

    @Test
    fun `matroska and webm are video`() {
        assertEquals(MediaKind.VIDEO, SourceFormat.classify(header(0x1A, 0x45, 0xDF, 0xA3)))
    }

    @Test
    fun `anything unrecognised is rejected rather than guessed at`() {
        assertEquals(MediaKind.UNSUPPORTED, SourceFormat.classify(ascii("not media at all")))
        assertEquals(MediaKind.UNSUPPORTED, SourceFormat.classify(ByteArray(32)))
        assertEquals(MediaKind.UNSUPPORTED, SourceFormat.classify("%PDF-1.7".toByteArray()))
    }

    @Test
    fun `a file too short to hold a signature is rejected without reading past its end`() {
        assertEquals(MediaKind.UNSUPPORTED, SourceFormat.classify(ByteArray(0)))
        assertEquals(MediaKind.UNSUPPORTED, SourceFormat.classify("GIF".toByteArray()))
        assertEquals(MediaKind.UNSUPPORTED, SourceFormat.classify(ByteArray(11)))
    }
}
