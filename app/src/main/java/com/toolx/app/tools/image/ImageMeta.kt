package com.toolx.app.tools.image

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.math.roundToInt

/**
 * Removes hidden data from JPG, PNG and WebP files by rebuilding the file from the parts a
 * viewer needs and leaving everything else out. The picture's own compressed bytes are copied
 * untouched, so nothing is re-encoded. Pure, so it's unit-tested.
 *
 * It keeps a short list of known-harmless parts rather than dropping known-private ones, so
 * metadata this code has never heard of goes too.
 */
internal object ImageMeta {

    enum class Kind { JPEG, PNG, WEBP }

    /** Something removed (or found), e.g. "EXIF" with its size in the file. */
    data class Part(val name: String, val bytes: Int)

    class Stripped(val bytes: ByteArray, val removed: List<Part>)

    const val EXIF = "EXIF (camera, date, location)"
    const val XMP = "XMP (editing history, author)"
    const val IPTC = "IPTC / Photoshop info"
    const val TEXT = "Text notes"
    const val TRAILER = "Extra data after the picture"
    const val OTHER = "Other app data"
    const val CREDENTIALS = "Content credentials"

    fun kindOf(b: ByteArray): Kind? = when {
        b.size > 3 && u8(b, 0) == 0xFF && u8(b, 1) == 0xD8 && u8(b, 2) == 0xFF -> Kind.JPEG
        b.size > 8 && PNG_SIGNATURE.indices.all { b[it] == PNG_SIGNATURE[it] } -> Kind.PNG
        b.size > 12 && ascii(b, 0, 4) == "RIFF" && ascii(b, 8, 4) == "WEBP" -> Kind.WEBP
        else -> null
    }

    /**
     * [b] without its metadata. [orientation] is the EXIF orientation (1–8): phones store
     * portrait photos sideways plus this one number, so unless it's 1 it's written back on its
     * own; otherwise the cleaned photo would show up turned.
     */
    fun strip(b: ByteArray, orientation: Int = 1): Stripped {
        val keep = orientation.takeIf { it in 2..8 }
        return when (kindOf(b)) {
            Kind.JPEG -> jpeg(b, keep)
            Kind.PNG -> png(b, keep)
            Kind.WEBP -> webp(b, keep)
            null -> throw IllegalArgumentException("Only JPG, PNG and WebP can be cleaned without re-encoding")
        }
    }

    // ---------- JPEG ----------

    private fun jpeg(b: ByteArray, orientation: Int?): Stripped {
        val out = ByteArrayOutputStream(b.size)
        val removed = Removed()
        out.write(b, 0, 2)
        var orientationDone = orientation == null
        fun writeOrientation() {
            if (orientationDone) return
            val data = EXIF_PREFIX + orientationTiff(orientation!!)
            out.write(0xFF); out.write(0xE1)
            out.write((data.size + 2) shr 8); out.write((data.size + 2) and 0xFF)
            out.write(data)
            orientationDone = true
        }
        var i = 2
        while (i < b.size) {
            if (u8(b, i) != 0xFF) damaged()
            while (i + 1 < b.size && u8(b, i + 1) == 0xFF) i++ // fill bytes
            if (i + 1 >= b.size) break
            val m = u8(b, i + 1)
            if (m == 0xD9) { // end of image
                out.write(b, i, 2)
                i += 2
                if (i < b.size) removed.add(TRAILER, b.size - i)
                break
            }
            if (m == 0x01 || m in 0xD0..0xD7) { out.write(b, i, 2); i += 2; continue }
            if (i + 4 > b.size) damaged()
            val len = (u8(b, i + 2) shl 8) or u8(b, i + 3)
            val end = i + 2 + len
            if (len < 2 || end > b.size) damaged()
            val why = jpegSegment(b, i + 4, end, m)
            if (why == null) {
                if (m != 0xE0) writeOrientation() // right after the JFIF header, as the spec wants
                out.write(b, i, end - i)
            } else if (!(why == EXIF && isOrientationOnly(b, i + 4 + EXIF_PREFIX.size, end))) {
                removed.add(why, end - i)
            }
            i = end
            if (m == 0xDA) { // the compressed picture runs until the next real marker
                val start = i
                while (i + 1 < b.size && !(u8(b, i) == 0xFF && u8(b, i + 1).let { it != 0 && it != 0xFF && it !in 0xD0..0xD7 })) i++
                if (i + 1 >= b.size) i = b.size // cut-off file: keep what's there
                out.write(b, start, i - start)
            }
        }
        return Stripped(out.toByteArray(), removed.list())
    }

    /** Null to keep the segment, or the name of what it is. */
    private fun jpegSegment(b: ByteArray, from: Int, to: Int, marker: Int): String? {
        fun starts(s: String) = to - from >= s.length && ascii(b, from, s.length) == s
        return when (marker) {
            0xE0 -> if (starts("JFIF")) null else OTHER // JFXX holds a thumbnail
            0xE1 -> if (starts("Exif")) EXIF else if (starts("http://ns.adobe.com/")) XMP else OTHER
            0xE2 -> if (starts("ICC_PROFILE")) null else OTHER // colour profile; MPF lists extra pictures
            0xEB -> CREDENTIALS
            0xED -> IPTC
            0xEE -> if (starts("Adobe")) null else OTHER // needed to decode the colours
            in 0xE3..0xEF -> OTHER
            0xFE -> TEXT
            else -> null // tables, frame headers, scans
        }
    }

    // ---------- PNG ----------

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Picture, colour, transparency, density and animation chunks. */
    private val PNG_KEEP = setOf(
        "IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "cICP", "mDCV", "cLLI",
        "sBIT", "bKGD", "hIST", "pHYs", "sPLT", "acTL", "fcTL", "fdAT",
    )

    private fun png(b: ByteArray, orientation: Int?): Stripped {
        val out = ByteArrayOutputStream(b.size)
        val removed = Removed()
        out.write(b, 0, 8)
        var i = 8
        while (i < b.size) {
            if (i + 12 > b.size) damaged()
            val len = be32(b, i)
            val type = ascii(b, i + 4, 4)
            if (len < 0 || len > b.size - i - 12) damaged()
            val end = i + 12 + len
            if (type in PNG_KEEP) {
                out.write(b, i, end - i)
                if (type == "IHDR" && orientation != null) out.write(pngChunk("eXIf", orientationTiff(orientation)))
            } else if (!(type == "eXIf" && isOrientationOnly(b, i + 8, end - 4))) {
                removed.add(
                    when (type) {
                        "eXIf" -> EXIF
                        "iTXt" -> if (len >= 17 && ascii(b, i + 8, 17) == "XML:com.adobe.xmp") XMP else TEXT
                        "tEXt", "zTXt" -> TEXT
                        "caBX" -> CREDENTIALS
                        else -> OTHER
                    },
                    end - i,
                )
            }
            i = end
            if (type == "IEND") { if (i < b.size) removed.add(TRAILER, b.size - i); break }
        }
        return Stripped(out.toByteArray(), removed.list())
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val body = type.toByteArray(Charsets.ISO_8859_1) + data
        val crc = CRC32().apply { update(body) }.value.toInt()
        return bytesBe(data.size) + body + bytesBe(crc)
    }

    // ---------- WebP ----------

    private val WEBP_KEEP = setOf("VP8 ", "VP8L", "VP8X", "ALPH", "ANIM", "ANMF", "ICCP")
    private const val FLAG_EXIF = 0x08
    private const val FLAG_XMP = 0x04

    private fun webp(b: ByteArray, orientation: Int?): Stripped {
        val body = ByteArrayOutputStream(b.size)
        val removed = Removed()
        val riffEnd = (8L + (le32(b, 4).toLong() and 0xFFFFFFFFL)).coerceAtMost(b.size.toLong()).toInt()
        var extended = false
        var i = 12
        while (i + 8 <= riffEnd) {
            val type = ascii(b, i, 4)
            val len = le32(b, i + 4)
            if (len < 0 || len > riffEnd - i - 8) damaged()
            val end = minOf(i + 8 + len + (len and 1), riffEnd) // chunks are padded to even sizes
            if (type in WEBP_KEEP) {
                val chunk = b.copyOfRange(i, end)
                if (type == "VP8X") {
                    extended = true
                    var flags = u8(chunk, 8) and (FLAG_EXIF or FLAG_XMP).inv()
                    if (orientation != null) flags = flags or FLAG_EXIF
                    chunk[8] = flags.toByte()
                }
                body.write(chunk)
                if ((end - i) and 1 == 1) body.write(0)
            } else if (!(type == "EXIF" && isOrientationOnly(b, i + 8, i + 8 + len))) {
                removed.add(when (type) { "EXIF" -> EXIF; "XMP " -> XMP; "C2PA" -> CREDENTIALS; else -> OTHER }, end - i)
            }
            i = end
        }
        if (riffEnd < b.size) removed.add(TRAILER, b.size - riffEnd)
        if (orientation != null && extended) {
            val tiff = orientationTiff(orientation)
            body.write("EXIF".toByteArray(Charsets.ISO_8859_1)); body.write(bytesLe(tiff.size)); body.write(tiff)
        }
        val payload = body.toByteArray()
        val head = "RIFF".toByteArray(Charsets.ISO_8859_1) + bytesLe(payload.size + 4) + "WEBP".toByteArray(Charsets.ISO_8859_1)
        return Stripped(head + payload, removed.list())
    }

    // ---------- the orientation-only EXIF block ----------

    private val EXIF_PREFIX = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0, 0) // "Exif\0\0"

    /** The smallest valid EXIF block: one directory with one entry, the orientation. */
    fun orientationTiff(orientation: Int): ByteArray = byteArrayOf(
        0x4D, 0x4D, 0, 0x2A, 0, 0, 0, 8, // big-endian, first directory at byte 8
        0, 1, // one entry
        0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, orientation.toByte(), 0, 0,
        0, 0, 0, 0, // no more directories
    )

    /** True for a block written by [orientationTiff]: cleaning a clean photo should find nothing. */
    private fun isOrientationOnly(b: ByteArray, from: Int, to: Int): Boolean {
        if (to - from != 26) return false
        val want = orientationTiff(u8(b, from + 19))
        return want.indices.all { b[from + it] == want[it] }
    }

    // ---------- display helpers ----------

    /** 0.008 → "1/125 s", 2.5 → "2.5 s". */
    fun shutter(seconds: Double): String = when {
        seconds <= 0 -> "—"
        seconds < 0.3 -> "1/${(1 / seconds).roundToInt()} s"
        else -> "%.1f".format(java.util.Locale.US, seconds).removeSuffix(".0") + " s"
    }

    /** 51.507351, -0.127758 → "51.507351° N, 0.127758° W". */
    fun coordinates(lat: Double, lon: Double): String =
        "%.6f° %s, %.6f° %s".format(java.util.Locale.US, kotlin.math.abs(lat), if (lat < 0) "S" else "N", kotlin.math.abs(lon), if (lon < 0) "W" else "E")

    // ---------- bytes ----------

    private class Removed {
        private val sizes = LinkedHashMap<String, Int>()
        fun add(name: String, bytes: Int) { sizes[name] = (sizes[name] ?: 0) + bytes }
        fun list() = sizes.map { Part(it.key, it.value) }
    }

    private fun damaged(): Nothing = throw IllegalArgumentException("This picture file looks damaged")
    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun ascii(b: ByteArray, i: Int, n: Int) = String(b, i, n, Charsets.ISO_8859_1)
    private fun be32(b: ByteArray, i: Int) = (u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3)
    private fun le32(b: ByteArray, i: Int) = (u8(b, i + 3) shl 24) or (u8(b, i + 2) shl 16) or (u8(b, i + 1) shl 8) or u8(b, i)
    private fun bytesBe(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun bytesLe(v: Int) = bytesBe(v).reversedArray()
}
