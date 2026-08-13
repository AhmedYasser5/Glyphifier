package dev.glyphifier.app.gif

/** What kind of media a file holds, decided by its contents. */
enum class MediaKind { GIF, STILL, VIDEO, UNSUPPORTED }

/**
 * Identifies media by magic number.
 *
 * By content, never by file extension or the MIME type the picker claimed — both are assertions
 * someone else made about the bytes, and the photo picker hands back `content://` URIs whose
 * extension means nothing at all.
 *
 * An allowlist rather than "whatever the platform declines to decode": that definition is not one
 * we control, it shifts with OS version and codec, and it is untestable here because Robolectric's
 * decoder shadows happily accept arbitrary bytes. Adding a format means adding its signature.
 */
object SourceFormat {

    fun classify(bytes: ByteArray): MediaKind {
        if (bytes.size < 12) return MediaKind.UNSUPPORTED

        fun at(offset: Int, vararg expected: Int): Boolean =
            expected.withIndex().all { (i, b) -> bytes[offset + i].toInt() and 0xFF == b }

        fun ascii(offset: Int, text: String): Boolean =
            text.indices.all { bytes[offset + it].toInt().toChar() == text[it] }

        return when {
            ascii(0, "GIF8") -> MediaKind.GIF

            at(0, 0x89, 0x50, 0x4E, 0x47) -> MediaKind.STILL           // PNG
            at(0, 0xFF, 0xD8, 0xFF) -> MediaKind.STILL                 // JPEG
            ascii(0, "BM") -> MediaKind.STILL                          // BMP

            // RIFF containers declare what they hold in the second four bytes.
            ascii(0, "RIFF") && ascii(8, "WEBP") -> MediaKind.STILL
            ascii(0, "RIFF") && ascii(8, "AVI ") -> MediaKind.VIDEO

            at(0, 0x1A, 0x45, 0xDF, 0xA3) -> MediaKind.VIDEO           // Matroska / WebM

            // ISO-BMFF covers both HEIF stills and MP4 video, and they are told apart only by the
            // brand that follows "ftyp". Getting this wrong sends an MP4 to the image decoder,
            // which rejects it — a video that silently refuses to import.
            ascii(4, "ftyp") -> if (isHeifBrand(bytes)) MediaKind.STILL else MediaKind.VIDEO

            else -> MediaKind.UNSUPPORTED
        }
    }

    /** ISO-BMFF brands that mean "this holds an image", not a movie. */
    private val HEIF_BRANDS = setOf(
        "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs",
        "mif1", "msf1", "avif", "avis",
    )

    private fun isHeifBrand(bytes: ByteArray): Boolean {
        val brand = String(CharArray(4) { bytes[8 + it].toInt().toChar() })
        return brand in HEIF_BRANDS
    }
}
