package com.toolx.app.tools.image

/** Meme caption layout. Pure: text measuring is passed in, so it's unit-tested. */
internal object MemeOps {

    /** Lines to draw at [size]; each line takes [LINE] × size. */
    data class Caption(val lines: List<String>, val size: Float) {
        val height get() = lines.size * size * LINE
    }

    const val LINE = 1.12f

    /**
     * Wraps [text] to [maxWidth] at [size], shrinking until it fits [maxHeight] and no single
     * word sticks out. [widthAt1] is the width of a string at text size 1. Typed line breaks stay.
     */
    fun fit(text: String, maxWidth: Float, maxHeight: Float, size: Float, widthAt1: (String) -> Float): Caption {
        val paragraphs = text.trim().lines().map { p -> p.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } }
        if (paragraphs.all { it.isEmpty() }) return Caption(emptyList(), size)
        val longest = paragraphs.flatten().maxOf(widthAt1)
        var s = if (longest * size > maxWidth) maxWidth / longest else size
        while (true) {
            val lines = paragraphs.flatMap { wrap(it, maxWidth / s, widthAt1) }
            val c = Caption(lines, s)
            if (c.height <= maxHeight || s < 1f) return c
            s *= 0.94f
        }
    }

    private fun wrap(words: List<String>, width: Float, widthAt1: (String) -> Float): List<String> {
        if (words.isEmpty()) return listOf("")
        val out = mutableListOf<String>()
        var line = words[0]
        for (w in words.drop(1)) {
            val longer = "$line $w"
            if (widthAt1(longer) <= width) line = longer else { out += line; line = w }
        }
        return out + line
    }
}
