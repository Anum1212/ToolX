package com.toolx.app.tools.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.CRC32

class ImageMetaTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun s(t: String) = t.toByteArray(Charsets.ISO_8859_1)
    private fun ByteArray.has(t: String) = String(this, Charsets.ISO_8859_1).contains(t)

    private fun seg(marker: Int, data: ByteArray) = b(0xFF, marker, (data.size + 2) shr 8, (data.size + 2) and 255) + data
    private val jfif = seg(0xE0, s("JFIF\u0000") + b(1, 1, 0, 0, 1, 0, 1, 0, 0))
    private val icc = seg(0xE2, s("ICC_PROFILE\u0000") + b(1, 1, 9, 9))
    private val adobe = seg(0xEE, s("Adobe") + b(0, 100, 0, 0, 0, 0, 1))
    private val tables = seg(0xDB, ByteArray(65) { 7 })
    // Scan data with a stuffed FF and a restart marker, which must not end the scan.
    private val scan = seg(0xDA, b(1, 1, 0, 0, 63, 0)) + b(0x12, 0xFF, 0x00, 0x34, 0xFF, 0xD0, 0x56)
    private val soi = b(0xFF, 0xD8)
    private val eoi = b(0xFF, 0xD9)

    @Test fun jpegLosesPrivatePartsAndKeepsThePictureBytes() {
        val dirty = soi + jfif + seg(0xE1, s("Exif\u0000\u0000GPS-HOME")) + seg(0xE1, s("http://ns.adobe.com/xap/1.0/\u0000AUTHOR")) +
            icc + seg(0xE2, s("MPF\u0000x")) + seg(0xED, s("Photoshop 3.0\u0000CITY")) + seg(0xFE, s("COMMENT")) + adobe + tables + scan +
            seg(0xC4, b(1, 2)) + scan + eoi + s("TRAILING-VIDEO")
        val r = ImageMeta.strip(dirty)
        assertArrayEquals(soi + jfif + icc + adobe + tables + scan + seg(0xC4, b(1, 2)) + scan + eoi, r.bytes)
        assertEquals(setOf(ImageMeta.EXIF, ImageMeta.XMP, ImageMeta.OTHER, ImageMeta.IPTC, ImageMeta.TEXT, ImageMeta.TRAILER), r.removed.map { it.name }.toSet())
        assertEquals("every removed byte is accounted for", dirty.size - r.bytes.size, r.removed.sumOf { it.bytes })
    }

    @Test fun turnedPhotosKeepOnlyTheirOrientation() {
        val r = ImageMeta.strip(soi + jfif + seg(0xE1, s("Exif\u0000\u0000GPS-HOME")) + tables + scan + eoi, orientation = 6)
        assertFalse(r.bytes.has("GPS-HOME"))
        assertArrayEquals(soi + jfif + seg(0xE1, s("Exif\u0000\u0000") + ImageMeta.orientationTiff(6)) + tables + scan + eoi, r.bytes)
        // Cleaning the clean copy changes nothing and reports nothing.
        val again = ImageMeta.strip(r.bytes, 6)
        assertTrue(again.removed.isEmpty())
        assertArrayEquals(r.bytes, again.bytes)
    }

    private fun chunk(type: String, data: ByteArray): ByteArray {
        fun be(v: Int) = b(v ushr 24, v ushr 16, v ushr 8, v)
        return be(data.size) + s(type) + data + be(CRC32().apply { update(s(type) + data) }.value.toInt())
    }
    private val pngSig = b(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    @Test fun pngKeepsPictureAndColourOnly() {
        val head = pngSig + chunk("IHDR", ByteArray(13))
        val rest = chunk("iCCP", b(1)) + chunk("tRNS", b(2)) + chunk("IDAT", b(3, 4))
        val end = chunk("IEND", b())
        val r = ImageMeta.strip(
            head + chunk("tEXt", s("parameters\u0000PROMPT")) + chunk("iTXt", s("XML:com.adobe.xmp\u0000AUTHOR")) + chunk("eXIf", s("MM-GPS")) +
                chunk("tIME", ByteArray(7)) + chunk("vpAg", b(1)) + rest + end + s("EXTRA"),
        )
        assertArrayEquals(head + rest + end, r.bytes)
        assertEquals(listOf(ImageMeta.TEXT, ImageMeta.XMP, ImageMeta.EXIF, ImageMeta.OTHER, ImageMeta.TRAILER), r.removed.map { it.name })
        // The orientation chunk gets a valid checksum.
        assertArrayEquals(head + chunk("eXIf", ImageMeta.orientationTiff(8)) + rest + end, ImageMeta.strip(head + rest + end, 8).bytes)
    }

    private fun le(v: Int) = b(v, v ushr 8, v ushr 16, v ushr 24)
    private fun riff(body: ByteArray) = s("RIFF") + le(body.size + 4) + s("WEBP") + body
    private fun wchunk(type: String, d: ByteArray) = s(type) + le(d.size) + d + (if (d.size % 2 == 1) b(0) else b())

    @Test fun webpDropsExifAndXmpAndTheirFlags() {
        val picture = wchunk("ICCP", b(5)) + wchunk("VP8 ", b(1, 2, 3))
        val dirty = riff(wchunk("VP8X", b(0x2C) + ByteArray(9)) + picture + wchunk("EXIF", s("GPS")) + wchunk("XMP ", s("AUTHOR")))
        val r = ImageMeta.strip(dirty)
        assertArrayEquals(riff(wchunk("VP8X", b(0x20) + ByteArray(9)) + picture), r.bytes)
        assertEquals(listOf(ImageMeta.EXIF, ImageMeta.XMP), r.removed.map { it.name })
        val turned = ImageMeta.strip(dirty, 3).bytes
        assertArrayEquals(riff(wchunk("VP8X", b(0x28) + ByteArray(9)) + picture + wchunk("EXIF", ImageMeta.orientationTiff(3))), turned)
    }

    @Test fun otherAndDamagedFiles() {
        assertNull(ImageMeta.kindOf(s("GIF89a and more bytes")))
        assertNull(ImageMeta.kindOf(b()))
        assertThrows(IllegalArgumentException::class.java) { ImageMeta.strip(soi + b(0xFF, 0xE1, 0x7F, 0xFF, 1)) }
        assertThrows(IllegalArgumentException::class.java) { ImageMeta.strip(pngSig + b(0x7F, 0xFF, 0xFF, 0xFF) + s("tEXt") + ByteArray(9)) }
    }

    @Test fun readableValues() {
        assertEquals("1/125 s", ImageMeta.shutter(0.008))
        assertEquals("2.5 s", ImageMeta.shutter(2.5))
        assertEquals("1 s", ImageMeta.shutter(1.0))
        assertEquals("51.507351° N, 0.127758° W", ImageMeta.coordinates(51.507351, -0.127758))
    }
}
