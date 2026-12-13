package com.toolx.app.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Natural-language search against the real tool list. */
class ToolSearchTest {

    private fun top(query: String) = ToolRegistry.search(query, null).firstOrNull()?.title
    private fun titles(query: String) = ToolRegistry.search(query, null).map { it.title }

    @Test fun theUsersOwnExamples() {
        assertEquals("Remove background", top("remove back image"))
        assertEquals("Reverse video", top("video backward"))
    }

    @Test fun everydayWordsFindTheRightTool() {
        mapOf(
            "play video backwards" to "Reverse video",
            "song backwards" to "Reverse audio",
            "make photo smaller" to "Compress & convert",
            "shrink video" to "Compress video",
            "stitch clips" to "Merge",
            "remove background from my selfie" to "Remove background",
            "cut out person" to "Remove background",
            "remove background noise" to "Noise reduction",
            "delete sound from video" to "Mute",
            "get audio from video" to "Extract audio",
            "slow motion" to "Speed",
            "make video louder" to "Volume",
            "smaller pdf" to "Compress PDF",
            "combine pdf" to "Merge PDF",
            "pdf to picture" to "PDF to JPG",
            "blur face in photo" to "Blur & pixelate",
            "id photo" to "Passport photo",
            "mirror image" to "Rotate & flip",
            "change photo format" to "Compress & convert",
            "scan barcode" to "QR scanner",
            "strip trackers" to "Clean link",
            "lock pdf" to "Protect PDF",
            "torch" to "Flashlight",
            "count words" to "Text counter",
            "long division" to "Division with steps",
            "long work divide" to "Division with steps",
            "9am to minutes" to "Clock time ↔ minutes",
            "minutes to clock time" to "Clock time ↔ minutes",
            "simplify fraction" to "Fraction simplifier with steps",
            "square root" to "Exponents with steps",
            "power of a number" to "Exponents with steps",
            "decimal to fraction" to "Decimal to fraction with steps",
        ).forEach { (query, expected) -> assertEquals(query, expected, top(query)) }
    }

    @Test fun typosAreForgiven() {
        assertEquals("Reverse video", top("revrese video"))
        assertEquals("Remove background", top("backgrund"))
    }

    @Test fun fillerAndUnknownWordsAreIgnored() {
        assertEquals(titles("trim video"), titles("how to trim my video"))
        assertEquals("Remove background", top("remove the ugly background"))
        assertTrue(titles("zzzz qqqq").isEmpty())
    }

    @Test fun everyKnownWordMustStillMatch() {
        // "strip" alone matches Mute ("Remove the audio track") through "remove", but "trackers" doesn't.
        assertEquals(listOf("Clean link"), titles("strip trackers"))
        assertFalse("Trim audio" in titles("extract audio from video").take(1))
    }

    @Test fun synonymsMatchWholeWordsOnly() {
        // "photo" → "pic", which must not match "pick" in the random tools.
        assertTrue(titles("photo").none { ToolRegistry.all.first { t -> t.title == it }.category == ToolCategory.RANDOM })
    }

    @Test fun stemmingAndTypoDistance() {
        assertEquals(ToolSearch.stem("videos"), ToolSearch.stem("video"))
        assertEquals("backward", ToolSearch.stem("backwards"))
        assertEquals("compress", ToolSearch.stem("compress"))
        assertEquals(1, ToolSearch.typoDistance("revrese", "reverse"))
        assertEquals(1, ToolSearch.typoDistance("backgrund", "background"))
        assertEquals(2, ToolSearch.typoDistance("convert", "compress"))
    }
}
