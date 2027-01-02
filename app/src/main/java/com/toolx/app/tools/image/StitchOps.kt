package com.toolx.app.tools.image

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds where two screenshots of a scrolled page overlap. Pure, so it's unit-tested.
 *
 * Scrolling moves the page by a whole number of pixels while the status bar, title bar and
 * bottom bar stay put. So for some distance d, row y of the second shot equals row y + d of the
 * first, for a long run of rows; the fixed bars never match at d and fall outside the run.
 */
internal object StitchOps {

    private const val BINS = 48
    /** Brightness difference (0..255) still seen as the same; covers JPEG noise. */
    private const val TOLERANCE = 5
    /** Rows of real detail an overlap needs. Blank rows match anything, so they don't count. */
    private const val MIN_DETAIL = 20

    /** A picture reduced to average brightness in [BINS] columns per row. */
    class Rows(val h: Int, val bins: IntArray) {
        /** Rows that differ from the one above: text and edges, not blank space. */
        val detail = BooleanArray(h) { y ->
            y > 0 && (0 until BINS).any { abs(bins[y * BINS + it] - bins[(y - 1) * BINS + it]) > TOLERANCE }
        }
    }

    fun rows(px: IntArray, w: Int, h: Int): Rows {
        val usable = max(1, w * 95 / 100) // the right edge holds the scrollbar
        val bins = IntArray(h * BINS)
        for (y in 0 until h) for (k in 0 until BINS) {
            val x0 = k * usable / BINS
            val x1 = max(x0 + 1, (k + 1) * usable / BINS)
            var sum = 0
            for (x in x0 until x1) { val c = px[y * w + min(x, w - 1)]; sum += ((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114 }
            bins[y * BINS + k] = sum / 1000 / (x1 - x0)
        }
        return Rows(h, bins)
    }

    /** Cut the first picture at row [cutA] and continue with the second from row [startB]. */
    data class Join(val cutA: Int, val startB: Int)

    /** The best join of [a] and then [b], or null if they don't overlap. */
    fun join(a: Rows, b: Rows): Join? {
        var best = 0
        var result: Join? = null
        for (d in 1 until a.h) {
            val rows = min(b.h, a.h - d)
            var start = 0
            var detail = 0
            for (y in 0..rows) {
                if (y < rows && same(a, y + d, b, y)) {
                    if (b.detail[y]) detail++
                } else {
                    if (detail > best) {
                        best = detail
                        val middle = (start + y) / 2 // away from both ends, where bars or shadows begin
                        result = Join(middle + d, middle)
                    }
                    start = y + 1
                    detail = 0
                }
            }
        }
        return result.takeIf { best >= MIN_DETAIL }
    }

    private fun same(a: Rows, ya: Int, b: Rows, yb: Int): Boolean {
        val i = ya * BINS
        val j = yb * BINS
        for (k in 0 until BINS) if (abs(a.bins[i + k] - b.bins[j + k]) > TOLERANCE) return false
        return true
    }

    /** Rows [top] until [bottom] of picture [index]. */
    data class Piece(val index: Int, val top: Int, val bottom: Int)

    /** What to keep of each picture, given the joins between neighbours (null = just stack them). */
    fun plan(heights: List<Int>, joins: List<Join?>): List<Piece> {
        val tops = IntArray(heights.size)
        val bottoms = heights.toIntArray()
        joins.forEachIndexed { i, j ->
            if (j != null && j.cutA > tops[i]) { bottoms[i] = j.cutA; tops[i + 1] = j.startB }
        }
        return heights.indices.map { Piece(it, tops[it], bottoms[it]) }
    }
}
