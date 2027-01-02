package com.toolx.app.tools.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ImageFunTest {
    private fun grey(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v

    // ---------- sketch ----------

    @Test fun flatAreasBecomePaperAndEdgesBecomeLines() {
        val w = 60; val h = 20
        val px = IntArray(w * h) { if (it % w < 30) grey(60) else grey(200) }
        val out = SketchOps.sketch(px, w, h, 3, 0f, false)
        assertEquals("far from the edge: white, even in the dark half", grey(255), out[10 * w + 5])
        assertEquals(grey(255), out[10 * w + 55])
        assertTrue("dark side of the edge is drawn", (out[10 * w + 29] and 255) < 160)
        val darker = SketchOps.sketch(px, w, h, 3, 1f, false)
        assertTrue((darker[10 * w + 29] and 255) < (out[10 * w + 29] and 255))
    }

    @Test fun sketchTreatsTransparentAsPaperAndKeepsHue() {
        assertEquals(grey(255), SketchOps.sketch(IntArray(100), 10, 10, 2, 0.5f, false)[50])
        val red = SketchOps.sketch(IntArray(100) { 0xFFFF0000.toInt() }, 10, 10, 2, 0f, true)[50]
        assertEquals(255, (red shr 16) and 255)
        assertEquals("paler, 45% towards white", 114, red and 255)
    }

    // ---------- meme ----------

    /** A fixed-width "font": every character is half the text size wide. */
    private val mono: (String) -> Float = { it.length * 0.5f }

    @Test fun captionsWrapAndShrink() {
        assertEquals(listOf("ONE DOES", "NOT SIMPLY"), MemeOps.fit("ONE DOES NOT SIMPLY", 100f, 500f, 20f, mono).lines)
        val long = MemeOps.fit("INCOMPREHENSIBILITIES", 100f, 500f, 20f, mono)
        assertTrue("a long word shrinks to fit", mono(long.lines.single()) * long.size <= 100.01f)
        val tall = MemeOps.fit(List(60) { "WORD" }.joinToString(" "), 200f, 80f, 40f, mono)
        assertTrue(tall.height <= 80f)
        assertEquals(60, tall.lines.sumOf { it.split(" ").size })
        assertEquals(listOf("A", "B"), MemeOps.fit("A\nB", 100f, 500f, 20f, mono).lines)
        assertTrue(MemeOps.fit("  \n ", 100f, 500f, 20f, mono).lines.isEmpty())
    }

    // ---------- stitching ----------

    private val w = 96

    /** A page of [h] rows: "text lines" of random blocks with blank gaps between them. */
    private fun page(h: Int, seed: Int): IntArray {
        val r = Random(seed)
        val px = IntArray(w * h) { grey(250) }
        var y = 6
        while (y + 8 < h) {
            var cells = IntArray(0)
            for (yy in y until y + 8) {
                if ((yy - y) % 2 == 0) cells = IntArray(w / 4) { if (r.nextInt(3) == 0) 40 + r.nextInt(150) else 250 }
                for (x in 0 until w) px[yy * w + x] = grey(cells[x / 4])
            }
            y += 14 + r.nextInt(6)
        }
        return px
    }

    /** What the phone shows at [scroll]: a fixed 20-row header and 16-row footer around the page. */
    private fun shot(page: IntArray, scroll: Int, h: Int, clock: Int): IntArray = IntArray(w * h) { i ->
        val y = i / w; val x = i % w
        when {
            y < 20 -> grey(if (x < 12) clock else 90)
            y >= h - 16 -> grey(if (x / 8 % 2 == 0) 30 else 120)
            x >= w - 3 -> grey((y * 7 + scroll) % 255) // scrollbar
            else -> page[(y - 20 + scroll) * w + x]
        }
    }

    @Test fun overlapIsFoundDespiteFixedBarsClockAndScrollbar() {
        val page = page(700, 1)
        val h = 300
        val scroll = 173
        val a = StitchOps.rows(shot(page, 0, h, 10), w, h)
        val b = StitchOps.rows(shot(page, scroll, h, 200), w, h)
        val j = StitchOps.join(a, b)
        assertNotNull(j)
        assertEquals("moved by exactly the scroll distance", scroll, j!!.cutA - j.startB)
        assertTrue("cut inside the page, past the header", j.startB in 20 until h - 16)
        // The joined picture shows every page row once and both bars once.
        val pieces = StitchOps.plan(listOf(h, h), listOf(j))
        assertEquals(h + scroll, pieces.sumOf { it.bottom - it.top })
        assertEquals(StitchOps.Piece(0, 0, j.cutA), pieces[0])
        assertEquals(StitchOps.Piece(1, j.startB, h), pieces[1])
    }

    @Test fun differentPagesAreNotJoined() {
        val h = 300
        assertNull(StitchOps.join(StitchOps.rows(shot(page(700, 1), 0, h, 10), w, h), StitchOps.rows(shot(page(700, 2), 0, h, 10), w, h)))
        val blank = StitchOps.rows(IntArray(w * h) { grey(255) }, w, h)
        assertNull("blank rows alone don't count as an overlap", StitchOps.join(blank, blank))
        assertEquals(listOf(StitchOps.Piece(0, 0, 300), StitchOps.Piece(1, 0, 200)), StitchOps.plan(listOf(300, 200), listOf(null)))
    }
}
