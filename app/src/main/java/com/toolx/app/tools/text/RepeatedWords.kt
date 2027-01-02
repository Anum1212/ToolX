package com.toolx.app.tools.text

/** Finds overused words and accidental doubles like "the the". Pure. */
internal object RepeatedWords {

    data class Count(val word: String, val times: Int, val percent: Double)

    /** A doubled word: [text] as written, where it is, and some text around it. */
    data class Doubled(val text: String, val line: Int, val range: IntRange)

    private val word = Regex("[\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*")

    // Starts with a letter, so "10 10" in a table isn't reported. Also spans line breaks.
    private val double = Regex("(?<![\\p{L}\\p{N}'’\\-])(\\p{L}[\\p{L}\\p{N}'’]*)(?:\\s+\\1)+(?![\\p{L}\\p{N}'’\\-])", RegexOption.IGNORE_CASE)

    /** Correct often enough that they may be meant: "I had had enough", "I know that that is…". */
    private val sometimesRight = setOf("had", "that", "is", "very", "really", "so", "no", "ha", "bye", "blah")

    private val common = (
        "a an the and or but if then than so as at by for from in into of off on onto out over to up with without about after again before " +
            "i me my mine we us our ours you your yours he him his she her hers it its they them their theirs this that these those who whom whose which what " +
            "am is are was were be been being do does did done have has had having will would shall should can could may might must " +
            "not no nor yes there here when where why how all any both each few more most other some such only own same too very just also because while " +
            "i'm i've i'll i'd you're you've it's he's she's we're we've they're that's there's don't doesn't didn't isn't aren't wasn't weren't can't couldn't won't wouldn't"
        ).split(' ').toSet()

    fun overused(s: String, minTimes: Int, skipCommon: Boolean): List<Count> {
        val words = word.findAll(s).map { it.value.lowercase().replace('’', '\'') }.toList()
        if (words.isEmpty()) return emptyList()
        return words.groupingBy { it }.eachCount()
            .filter { (w, n) -> n >= minTimes && (!skipCommon || (w !in common && w.any(Char::isLetter))) }
            .map { (w, n) -> Count(w, n, n * 100.0 / words.size) }
            .sortedWith(compareByDescending<Count> { it.times }.thenBy { it.word })
    }

    fun doubles(s: String): List<Doubled> = double.findAll(s).map { m ->
        Doubled(m.value.replace(Regex("\\s+"), " "), s.substring(0, m.range.first).count { it == '\n' } + 1, m.range)
    }.toList()

    fun mayBeMeant(d: Doubled) = d.text.substringBefore(' ').lowercase() in sometimesRight

    /** Keeps the first of each double; the ones that may be meant are left alone. */
    fun fixDoubles(s: String): String = double.replace(s) { m ->
        if (m.groupValues[1].lowercase() in sometimesRight) m.value else m.groupValues[1]
    }
}
