package com.toolx.app.tools

import java.util.concurrent.ConcurrentHashMap

/**
 * Natural-language tool search: "remove back image" finds Remove background, "video
 * backward" finds Reverse video, "make photo smaller" finds Compress & convert.
 *
 * Each query word is normalized (lower case, simple stemming), expanded with its synonyms,
 * and matched against the words of a tool's title, keywords, description and category:
 * exactly, as the start of a word ("back" → background), or with one typo for longer words.
 *
 *  - Filler words ("how", "to", "my") are ignored.
 *  - A word that matches no tool at all is ignored too, so one odd word doesn't hide
 *    everything; every remaining word must match.
 *  - Results are ranked by where the words matched: title, then keywords, then the rest.
 */
object ToolSearch {

    private const val TITLE = 4
    private const val KEYWORD = 3
    private const val CATEGORY = 3
    private const val DESCRIPTION = 1

    fun rank(query: String, tools: List<Tool>): List<Tool> {
        val terms = words(query).filter { it !in STOP }.distinct().map(::expand)
        if (terms.isEmpty()) return tools
        val indexed = tools.map { it to index(it) }
        // Words no tool knows about ("ugly", "quickly") don't count.
        val known = terms.filter { term -> indexed.any { (_, ix) -> score(term, ix) > 0 } }
        if (known.isEmpty()) return emptyList()
        // "count words" means typed text; PDF tools come first only when the query mentions PDFs.
        val aboutPdf = known.any { "pdf" in it.alternatives }
        return indexed
            .map { (tool, ix) -> tool to known.map { score(it, ix) } }
            .filter { (_, scores) -> scores.all { it > 0 } }
            // Stable: ties keep registry order.
            .sortedByDescending { (tool, scores) -> scores.sum() - if (tool.category == ToolCategory.PDF && !aboutPdf) PDF_PENALTY else 0 }
            .map { it.first }
    }

    /** Just enough for a keyword match elsewhere to beat a title match on a PDF tool. */
    private const val PDF_PENALTY = 2 * (TITLE - KEYWORD) + 1

    // ---------- Words ----------

    internal fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.map(::stem)

    /** Light English stemming, applied the same way to queries and tool text. */
    internal fun stem(w: String): String = when {
        w.length > 5 && w.endsWith("ing") -> w.dropLast(3)
        w.length > 4 && w.endsWith("ies") -> w.dropLast(3) + "y"
        w.length > 4 && w.endsWith("ed") -> w.dropLast(2)
        w.length > 4 && w.endsWith("es") && w[w.length - 3] in "sxz" -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    private class Index(val title: Set<String>, val keywords: Set<String>, val category: Set<String>, val description: Set<String>)

    private val cache = ConcurrentHashMap<String, Index>()

    private fun index(t: Tool): Index = cache.getOrPut(t.id + '\u0000' + t.title) {
        Index(
            title = words(t.title).toSet(),
            keywords = t.keywords.flatMap(::words).toSet(),
            category = words(t.category.title).toSet(),
            description = words(t.description).toSet(),
        )
    }

    // ---------- Matching ----------

    /** A query word plus its synonyms (all stemmed). */
    private class Term(val word: String, val alternatives: Set<String>)

    private fun expand(w: String) = Term(w, (SYNONYMS[w].orEmpty() + w).toSet())

    /**
     * How well [term] fits [ix]: the best over the fields, where a field counts double for
     * the word as typed and double minus one for a synonym or typo, so "audio from video"
     * ranks Extract audio (category Video) above Trim audio (keyword "clip").
     */
    private fun score(term: Term, ix: Index): Int =
        maxOf(
            fieldScore(term, ix.title, TITLE),
            fieldScore(term, ix.keywords, KEYWORD),
            fieldScore(term, ix.category, CATEGORY),
            fieldScore(term, ix.description, DESCRIPTION),
        )

    private fun fieldScore(term: Term, words: Set<String>, weight: Int): Int = when (matchKind(term, words)) {
        Match.DIRECT -> weight * 2
        Match.LOOSE -> weight * 2 - 1
        Match.NONE -> 0
    }

    private enum class Match { NONE, LOOSE, DIRECT }

    private fun matchKind(term: Term, words: Set<String>): Match {
        var best = Match.NONE
        for (w in words) {
            // The typed word itself, or the start of a longer one ("back" → background).
            if (w == term.word || (term.word.length >= 3 && w.startsWith(term.word))) return Match.DIRECT
            // Synonyms must match whole, or "photo" → "pic" would find "pick". One typo is
            // allowed only for the word actually typed and only for longer words.
            if (w in term.alternatives || (term.word.length >= 5 && w.length >= 5 && typoDistance(term.word, w) <= 1)) best = Match.LOOSE
        }
        return best
    }

    /** Edit distance counting a swap of two neighbouring letters as one edit; stops early above 1. */
    internal fun typoDistance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 1) return 2
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            var rowMin = Int.MAX_VALUE
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var v = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) v = minOf(v, d[i - 2][j - 2] + 1)
                d[i][j] = v
                rowMin = minOf(rowMin, v)
            }
            if (rowMin > 1) return 2
        }
        return d[a.length][b.length]
    }

    // ---------- Vocabulary ----------

    private val STOP = setOf(
        "a", "an", "the", "my", "your", "me", "i", "to", "of", "for", "in", "on", "from", "with", "into", "and",
        "or", "it", "this", "that", "these", "those", "some", "is", "are", "be", "how", "do", "can", "want", "need",
        "please", "make", "tool", "app", "way", "using", "by", "at", "as", "so", "out", "up",
    ).map(::stem).toSet()

    /** Words that mean the same thing when looking for a tool. Each group is matched both ways. */
    private val GROUPS = listOf(
        "reverse backward backwards rewind",
        "remove delete erase strip rid eliminate clear",
        "background bg backdrop",
        "image photo picture pic pics img jpg jpeg png selfie",
        "video clip movie film mp4 footage reel",
        "audio sound music song mp3 recording voice",
        "compress shrink reduce smaller minimize lighter",
        "merge join combine stitch concatenate glue",
        "split divide separate break chop",
        "trim shorten",
        "resize scale enlarge bigger dimension",
        "speed fast faster slow slower slowmo",
        "volume loud louder quiet quieter boost",
        "mute silent silence",
        "flip mirror",
        "convert change transform format",
        "watermark logo stamp",
        "text word words writing letter",
        "pdf document",
        "link url",
        "password passcode",
        "qr barcode",
        "colour color",
        "blur pixelate censor mosaic",
        "noise hiss denoise",
        "extract pull",
        "gif animation animated",
        "calculator calculate calc compute",
        "flashlight torch",
        "signature sign",
        "lock protect encrypt",
        "unlock decrypt",
        "random dice coin",
    )

    private val SYNONYMS: Map<String, Set<String>> = buildMap<String, MutableSet<String>> {
        for (g in GROUPS) {
            val members = g.split(' ').map(::stem).toSet()
            for (m in members) getOrPut(m) { mutableSetOf() } += members
        }
    }
}
