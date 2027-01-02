package com.toolx.app.tools.text

import com.toolx.app.tools.text.TextDiff.Op
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CompareAndRepeatTest {

    @Test fun shortestEditForTheTextbookExample() {
        // Myers' paper: ABCABBA → CBABAC needs 5 edits.
        val a = "ABCABBA".map { "$it" }; val b = "CBABAC".map { "$it" }
        assertEquals(5, TextDiff.diff(a, b).count { it.op != Op.SAME })
    }

    @Test fun everyDiffRebuildsBothTexts() {
        val r = Random(7)
        repeat(300) {
            val a = List(r.nextInt(12)) { "${r.nextInt(4)}" }
            val b = List(r.nextInt(12)) { "${r.nextInt(4)}" }
            val d = TextDiff.diff(a, b)
            assertEquals(a, d.filter { it.op != Op.ADDED }.map { a[it.a] })
            assertEquals(b, d.filter { it.op != Op.REMOVED }.map { b[it.b] })
            // Compare with the length of the longest common subsequence, worked out separately.
            val lcs = Array(a.size + 1) { IntArray(b.size + 1) }
            for (i in a.indices) for (j in b.indices) lcs[i + 1][j + 1] = if (a[i] == b[j]) lcs[i][j] + 1 else maxOf(lcs[i][j + 1], lcs[i + 1][j])
            assertEquals(lcs[a.size][b.size], d.count { it.op == Op.SAME })
        }
    }

    @Test fun changedWordsAreMarked() {
        val r = TextDiff.compare("one\nthe quick brown fox\nend", "one\nthe quick red fox\nend\nextra", ignoreCase = false, ignoreSpaces = false)
        assertEquals(listOf(Op.SAME, Op.REMOVED, Op.ADDED, Op.SAME, Op.ADDED), r.rows.map { it.op })
        assertEquals("brown", r.rows[1].text.substring(r.rows[1].changed.single()))
        assertEquals("red", r.rows[2].text.substring(r.rows[2].changed.single()))
        assertEquals("  one\n- the quick brown fox\n+ the quick red fox\n  end\n+ extra", TextDiff.asText(r, onlyChanges = false))
        assertEquals(4, r.rows.last().newNumber)
    }

    @Test fun ignoringCaseAndSpacing() {
        assertEquals(0, TextDiff.compare("Hello  World ", "hello world", ignoreCase = true, ignoreSpaces = true).let { it.added + it.removed })
        assertEquals(2, TextDiff.compare("Hello", "hello", ignoreCase = false, ignoreSpaces = true).let { it.added + it.removed })
        assertEquals(1, TextDiff.compare("", "new", ignoreCase = false, ignoreSpaces = false).rows.size)
    }

    @Test fun veryDifferentTextsStillFinish() {
        val a = List(5000) { "a$it" }; val b = List(5000) { "b$it" }
        assertEquals(10000, TextDiff.diff(a, b).size)
    }

    // ---------- repeated words ----------

    @Test fun accidentalDoubles() {
        val s = "I saw the the cat.\nIt was was\nwas big. That theory the theme. Value 10 10."
        val d = RepeatedWords.doubles(s)
        assertEquals(listOf("the the", "was was was"), d.map { it.text })
        assertEquals(listOf(1, 2), d.map { it.line })
        assertEquals("I saw the cat.\nIt was big. That theory the theme. Value 10 10.", RepeatedWords.fixDoubles(s))
    }

    @Test fun doublesThatMayBeRightAreLeftAlone() {
        val s = "I had had enough. The The end."
        assertTrue(RepeatedWords.mayBeMeant(RepeatedWords.doubles(s)[0]))
        assertFalse(RepeatedWords.mayBeMeant(RepeatedWords.doubles(s)[1]))
        assertEquals("I had had enough. The end.", RepeatedWords.fixDoubles(s))
        assertTrue(RepeatedWords.doubles("well-known known can't can").isEmpty())
    }

    @Test fun overusedWords() {
        val s = "Really good. It is really, REALLY good and the the the day"
        assertEquals(listOf("really" to 3), RepeatedWords.overused(s, 3, skipCommon = true).map { it.word to it.times })
        assertEquals(listOf("really", "the"), RepeatedWords.overused(s, 3, skipCommon = false).map { it.word })
        assertEquals(25.0, RepeatedWords.overused(s, 3, true).single().percent, 0.01)
    }
}
