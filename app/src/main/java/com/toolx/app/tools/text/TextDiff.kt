package com.toolx.app.tools.text

/** Compares two texts line by line, then word by word inside changed lines. Pure. */
internal object TextDiff {

    enum class Op { SAME, REMOVED, ADDED }

    data class Edit(val op: Op, val a: Int, val b: Int)

    /** One line of the result. [changed] marks the parts that differ from its counterpart. */
    data class Row(val op: Op, val text: String, val oldNumber: Int?, val newNumber: Int?, val changed: List<IntRange> = emptyList())

    data class Result(val rows: List<Row>) {
        val added get() = rows.count { it.op == Op.ADDED }
        val removed get() = rows.count { it.op == Op.REMOVED }
        val same get() = rows.count { it.op == Op.SAME }
    }

    /** Beyond this many differences the middle is shown as replaced, to bound time and memory. */
    private const val MAX_EDITS = 2000

    /** Shortest edit script (Myers 1986) after trimming the common start and end. */
    fun diff(a: List<String>, b: List<String>): List<Edit> {
        var pre = 0
        while (pre < a.size && pre < b.size && a[pre] == b[pre]) pre++
        var post = 0
        while (post < a.size - pre && post < b.size - pre && a[a.size - 1 - post] == b[b.size - 1 - post]) post++
        val out = ArrayList<Edit>()
        for (i in 0 until pre) out += Edit(Op.SAME, i, i)
        out += middle(a.subList(pre, a.size - post), b.subList(pre, b.size - post)).map { Edit(it.op, it.a + pre, it.b + pre) }
        for (i in post downTo 1) out += Edit(Op.SAME, a.size - i, b.size - i)
        return out
    }

    private fun middle(a: List<String>, b: List<String>): List<Edit> {
        val n = a.size
        val m = b.size
        fun replaced() = a.indices.map { Edit(Op.REMOVED, it, 0) } + b.indices.map { Edit(Op.ADDED, n, it) }
        if (n == 0 || m == 0) return replaced()
        val limit = minOf(n + m, MAX_EDITS)
        val v = IntArray(2 * limit + 3)
        val zero = limit + 1
        val trace = ArrayList<IntArray>()
        for (d in 0..limit) {
            trace += v.copyOfRange(zero - d - 1, zero + d + 2) // only what step d can read
            for (k in -d..d step 2) {
                var x = if (k == -d || (k != d && v[zero + k - 1] < v[zero + k + 1])) v[zero + k + 1] else v[zero + k - 1] + 1
                var y = x - k
                while (x < n && y < m && a[x] == b[y]) { x++; y++ }
                v[zero + k] = x
                if (x >= n && y >= m) return backtrack(trace, n, m)
            }
        }
        return replaced()
    }

    private fun backtrack(trace: List<IntArray>, n: Int, m: Int): List<Edit> {
        val out = ArrayList<Edit>()
        var x = n
        var y = m
        for (d in trace.indices.reversed()) {
            val v = trace[d]
            val zero = d + 1
            val k = x - y
            val prevK = if (k == -d || (k != d && v[zero + k - 1] < v[zero + k + 1])) k + 1 else k - 1
            val prevX = v[zero + prevK]
            val prevY = prevX - prevK
            while (x > prevX && y > prevY && x > 0 && y > 0) { x--; y--; out += Edit(Op.SAME, x, y) }
            if (d > 0) {
                if (x == prevX) { y--; out += Edit(Op.ADDED, x, y) } else { x--; out += Edit(Op.REMOVED, x, y) }
            }
        }
        return out.asReversed()
    }

    fun compare(old: String, new: String, ignoreCase: Boolean, ignoreSpaces: Boolean): Result {
        fun key(s: String): String {
            val t = if (ignoreSpaces) s.trim().replace(Regex("\\s+"), " ") else s
            return if (ignoreCase) t.lowercase() else t
        }
        val a = if (old.isEmpty()) emptyList() else old.replace("\r\n", "\n").split("\n")
        val b = if (new.isEmpty()) emptyList() else new.replace("\r\n", "\n").split("\n")
        val edits = diff(a.map(::key), b.map(::key))
        val rows = ArrayList<Row>()
        var i = 0
        while (i < edits.size) {
            if (edits[i].op == Op.SAME) {
                rows += Row(Op.SAME, b[edits[i].b], edits[i].a + 1, edits[i].b + 1)
                i++
                continue
            }
            // A block of changes: removed lines first, then added, each matched to its counterpart.
            val block = edits.subList(i, edits.size).takeWhile { it.op != Op.SAME }
            val gone = block.filter { it.op == Op.REMOVED }
            val come = block.filter { it.op == Op.ADDED }
            val marks = (0 until minOf(gone.size, come.size)).map { wordChanges(a[gone[it].a], b[come[it].b], ::key) }
            gone.forEachIndexed { k, e -> rows += Row(Op.REMOVED, a[e.a], e.a + 1, null, marks.getOrNull(k)?.first.orEmpty()) }
            come.forEachIndexed { k, e -> rows += Row(Op.ADDED, b[e.b], null, e.b + 1, marks.getOrNull(k)?.second.orEmpty()) }
            i += block.size
        }
        return Result(rows)
    }

    private val token = Regex("[\\p{L}\\p{N}_]+|\\s+|.")

    /** Character ranges that differ, or nothing when the lines have little in common. */
    private fun wordChanges(a: String, b: String, key: (String) -> String): Pair<List<IntRange>, List<IntRange>>? {
        val ta = token.findAll(a).toList()
        val tb = token.findAll(b).toList()
        fun tokenKey(s: String) = if (s.isBlank()) s else key(s)
        val edits = diff(ta.map { tokenKey(it.value) }, tb.map { tokenKey(it.value) })
        val kept = edits.filter { it.op == Op.SAME }.sumOf { ta[it.a].value.trim().length }
        if (kept * 3 < maxOf(a.length, b.length)) return null
        return merge(edits.filter { it.op == Op.REMOVED }.map { ta[it.a].range }) to merge(edits.filter { it.op == Op.ADDED }.map { tb[it.b].range })
    }

    private fun merge(ranges: List<IntRange>): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (r in ranges) if (out.isNotEmpty() && out.last().last + 1 == r.first) out[out.lastIndex] = out.last().first..r.last else out += r
        return out
    }

    /** "+ added" / "- removed" lines, for copying. */
    fun asText(r: Result, onlyChanges: Boolean): String = r.rows
        .filter { !onlyChanges || it.op != Op.SAME }
        .joinToString("\n") { when (it.op) { Op.SAME -> "  "; Op.REMOVED -> "- "; Op.ADDED -> "+ " } + it.text }
}
