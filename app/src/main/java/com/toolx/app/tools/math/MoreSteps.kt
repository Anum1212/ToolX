package com.toolx.app.tools.math

import com.toolx.app.ui.common.fmt
import java.math.BigDecimal
import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Worked steps for the fraction simplifier, decimal to fraction, powers and roots
 * (pure, unit-tested). Results use the same [FracSolution] shape as [FractionSteps].
 */
object MoreSteps {

    private val eq = Term.Text("=")
    private fun t(s: String) = Term.Text(s)
    private fun f(n: BigInteger, d: BigInteger) = Term.Frac(n.toString(), d.toString())
    private fun f(r: Rational) = f(r.num, r.den)
    private val TEN = BigInteger.TEN
    private val ONE = BigInteger.ONE

    // ---------- shared helpers ----------

    private val SUP = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵',
        '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹', '-' to '⁻',
    )

    /** "12" → "¹²", "-3" → "⁻³". */
    fun sup(s: String): String = s.map { SUP[it] ?: it }.joinToString("")

    /** √, ∛, ∜, then ⁵√… */
    fun rootSymbol(n: Int): String = when (n) { 2 -> "√"; 3 -> "∛"; 4 -> "∜"; else -> sup(n.toString()) + "√" }

    /** Prime factors with repeats, smallest first; null above 10¹² (too slow to show by trial division). */
    fun primeFactors(n: BigInteger): List<BigInteger>? {
        if (n.signum() <= 0 || n > BigInteger.valueOf(1_000_000_000_000L)) return null
        var x = n.toLong()
        val out = mutableListOf<BigInteger>()
        var p = 2L
        while (p * p <= x) {
            while (x % p == 0L) { out += BigInteger.valueOf(p); x /= p }
            p += if (p == 2L) 1 else 2
        }
        if (x > 1) out += BigInteger.valueOf(x)
        return out
    }

    /** "2 × 2 × 3", or "2⁵ × 3²" when there are many factors. */
    fun factorText(fs: List<BigInteger>): String {
        if (fs.isEmpty()) return "1"
        if (fs.size <= 10) return fs.joinToString(" × ")
        return fs.groupingBy { it }.eachCount().entries.joinToString(" × ") { (p, e) -> if (e == 1) "$p" else "$p${sup(e.toString())}" }
    }

    /** Exact decimal of n/d, with a repeating block in brackets: 1/6 → "0.1(6)"; cut with "…" past [maxDigits]. */
    fun repeatingDecimal(n: BigInteger, d: BigInteger, maxDigits: Int = 40): String {
        require(d.signum() != 0)
        val neg = (n.signum() < 0) != (d.signum() < 0) && n.signum() != 0
        val a = n.abs(); val b = d.abs()
        val whole = a / b
        var r = a % b
        if (r.signum() == 0) return (if (neg) "-" else "") + whole
        val digits = StringBuilder()
        val seen = HashMap<BigInteger, Int>()
        while (r.signum() != 0 && r !in seen && digits.length < maxDigits) {
            seen[r] = digits.length
            r *= TEN
            digits.append(r / b)
            r %= b
        }
        val frac = when {
            r.signum() == 0 -> digits.toString()
            r in seen -> { val i = seen.getValue(r); digits.substring(0, i) + "(" + digits.substring(i) + ")" }
            else -> "$digits…"
        }
        return (if (neg) "-" else "") + whole + "." + frac
    }

    private fun extras(r: Rational): List<Pair<String, String>> = buildList {
        add("As a fraction" to "${r.num}/${r.den}")
        if (r.num.abs() > r.den && !r.isWhole) {
            val sign = if (r.num.signum() < 0) "-" else ""
            add("Mixed number" to "$sign${r.num.abs() / r.den} ${r.num.abs() % r.den}/${r.den}")
        }
        val dec = repeatingDecimal(r.num, r.den)
        add("As a decimal" to dec + if ('(' in dec) "  (brackets repeat)" else "")
        add("As a percent" to repeatingDecimal(r.num * BigInteger.valueOf(100), r.den, 12) + "%")
    }

    /** Finds the GCF of |n| and d (prime factors, or Euclid for big numbers) and divides it out. */
    private fun reduce(n: BigInteger, d: BigInteger, steps: MutableList<FracStep>): Rational {
        val a = n.abs()
        val g = a.gcd(d)
        if (a.signum() == 0) return Rational(BigInteger.ZERO, ONE)
        val fa = primeFactors(a)
        val fd = primeFactors(d)
        if (fa != null && fd != null) {
            val rest = fd.toMutableList()
            val shared = fa.filter { rest.remove(it) }
            steps += FracStep(
                "Find the greatest common factor (GCF) of $a and $d: split both into prime factors and pick out the ones they share.",
                lines = listOf(
                    "$a = ${if (a == ONE) "1 (no prime factors)" else factorText(fa)}",
                    "$d = ${if (d == ONE) "1 (no prime factors)" else factorText(fd)}",
                    if (shared.isEmpty()) "They share no prime factor, so the GCF is 1."
                    else "Shared: ${factorText(shared)}" + (if (shared.size > 1) " = $g" else "") + ", so the GCF is $g.",
                ),
            )
        } else {
            val lines = mutableListOf<String>()
            var x = a.max(d); var y = a.min(d)
            while (y.signum() != 0) {
                lines += "$x = ${x / y} × $y + ${x % y}"
                val r = x % y; x = y; y = r
            }
            lines += "The last remainder before 0 is $g, so the GCF is $g."
            steps += FracStep(
                "Find the greatest common factor (GCF) of $a and $d with Euclid's method: divide the bigger by the smaller, then the divisor by the remainder, until the remainder is 0.",
                lines = lines,
            )
        }
        if (g == ONE) {
            steps += FracStep("The GCF is 1, so $n/$d is already in its simplest form.")
            return Rational(n, d)
        }
        val s = Rational(n / g, d / g)
        steps += FracStep("Divide the top and the bottom by $g.", listOf(listOf(f(n, d), eq, Term.Frac("$n ÷ $g", "$d ÷ $g"), eq, f(s))))
        return s
    }

    /** The answer as a whole number, proper fraction or mixed number (adding the step for the last two cases). */
    private fun finish(s: Rational, steps: MutableList<FracStep>): Chain = when {
        s.num.signum() == 0 -> listOf(t("0"))
        s.isWhole -> {
            steps += FracStep("The bottom is 1, so it's the whole number ${s.num}.")
            listOf(t(s.num.toString()))
        }
        s.num.abs() > s.den -> {
            val w = s.num.abs() / s.den
            val r = s.num.abs() % s.den
            val mixed = Term.Mixed((if (s.num.signum() < 0) "-" else "") + w, r.toString(), s.den.toString())
            steps += FracStep(
                "The top is bigger than the bottom, so it can also be written as a mixed number: ${s.num.abs()} ÷ ${s.den} = $w remainder $r.",
                listOf(listOf(f(s), eq, mixed)),
            )
            listOf(f(s), eq, mixed)
        }
        else -> listOf(f(s))
    }

    // ---------- fraction simplifier ----------

    /** Simplifies num/den with every step; null if den is 0. */
    fun simplify(num: BigInteger, den: BigInteger): FracSolution? {
        if (den.signum() == 0) return null
        val steps = mutableListOf<FracStep>()
        var n = num; var d = den
        if (d.signum() < 0) {
            n = n.negate(); d = d.negate()
            steps += FracStep("A minus sign on the bottom can move to the top.", listOf(listOf(f(num, den), eq, f(n, d))))
        }
        if (n.signum() == 0) {
            steps += FracStep("0 divided by any number is 0.")
            return FracSolution(steps, listOf(t("0")), listOf("As a decimal" to "0"))
        }
        val s = reduce(n, d, steps)
        return FracSolution(steps, finish(s, steps), extras(s))
    }

    // ---------- decimal to fraction ----------

    /** A typed decimal: whole part, digits after the point and an optional repeating block, e.g. 0.1(6). */
    data class DecimalInput(val negative: Boolean, val whole: String, val frac: String, val repeat: String) {
        val shown: String get() = buildString {
            if (negative) append('-')
            append(whole.ifEmpty { "0" })
            if (frac.isNotEmpty() || repeat.isNotEmpty()) append('.')
            append(frac)
            if (repeat.isNotEmpty()) { append(repeat.repeat(if (repeat.length == 1) 3 else 2)); append('…') }
        }
    }

    private val decRe = Regex("""^\s*(-)?\s*(\d*)(?:[.,](\d*)(?:\((\d+)\))?)?\s*$""")

    /** "0.75", "-2.5", ".125", "0.(3)", "1.2(45)"; null if not understood. */
    fun parseDecimal(s: String): DecimalInput? {
        val m = decRe.matchEntire(s) ?: return null
        val (neg, w, fr, rep) = m.destructured
        if (w.isEmpty() && fr.isEmpty() && rep.isEmpty()) return null
        return DecimalInput(neg.isNotEmpty(), w, fr, rep)
    }

    fun decimalToFraction(d: DecimalInput): FracSolution {
        val steps = mutableListOf<FracStep>()
        val sign = if (d.negative) BigInteger.ONE.negate() else ONE
        val whole = d.whole.ifEmpty { "0" }
        val n: BigInteger
        val den: BigInteger
        if (d.repeat.isEmpty()) {
            val k = d.frac.length
            n = BigInteger(whole + d.frac) * sign
            den = TEN.pow(k)
            if (k == 0) {
                steps += FracStep("A whole number is itself over 1.", listOf(listOf(t(d.shown), eq, f(n, den))))
            } else {
                steps += FracStep(
                    "${d.shown} has $k digit${if (k > 1) "s" else ""} after the decimal point, so write the digits over 1 followed by $k zero${if (k > 1) "s" else ""}: $den.",
                    listOf(listOf(t(d.shown), eq, f(n, den))),
                )
            }
        } else {
            val k = d.frac.length
            val r = d.repeat.length
            val big = TEN.pow(k + r)
            val small = TEN.pow(k)
            val a = BigInteger(whole + d.frac + d.repeat)
            val b = BigInteger(whole + d.frac)
            val expansion = whole + d.frac + d.repeat.repeat(4 + 6 / r)
            fun shifted(m: Int): String {
                val ip = expansion.substring(0, whole.length + m).trimStart('0').ifEmpty { "0" }
                val shownDigits = maxOf(0, k - m) + maxOf(3, r * 2)
                return ip + "." + expansion.substring(whole.length + m, whole.length + m + shownDigits) + "…"
            }
            val x = shifted(0)
            steps += FracStep(
                "Call the number x. The block ${d.repeat} repeats forever.",
                lines = listOf("x = $x"),
            )
            steps += FracStep(
                "Multiply by $big so one full block moves in front of the point" +
                    (if (k > 0) ", and by $small so only the repeating part is behind it." else ". Below it, write x itself."),
                lines = listOf("${big}x = ${shifted(k + r)}", if (k > 0) "${small}x = ${shifted(k)}" else "x = $x"),
            )
            val diff = a - b
            val dd = big - small
            steps += FracStep(
                "Subtract the second line from the first: the endless tails are identical, so they cancel.",
                lines = listOf("${dd}x = $a − $b = $diff"),
            )
            n = diff * sign
            den = dd
            steps += FracStep("Divide both sides by $dd.", listOf(listOf(t(if (d.negative) "-x" else "x"), eq, f(n, den))))
        }
        val s = reduce(n, den, steps)
        return FracSolution(steps, finish(s, steps), extras(s))
    }

    // ---------- powers ----------

    /** A base as typed: a decimal (incl. whole numbers) or a fraction. */
    sealed interface Num {
        data class Dec(val v: BigDecimal) : Num
        data class Frac(val v: Rational) : Num
    }

    fun parseNum(s: String): Num? {
        if ('/' in s) return FractionSteps.parse(s)?.value()?.let { Num.Frac(it) }
        return s.trim().replace(',', '.').toBigDecimalOrNull()?.let { Num.Dec(it) }
    }

    /** "3", "-2", "1/2", "0.5" → exponent as a fraction. */
    fun parseExponent(s: String): Rational? = when (val n = parseNum(s)) {
        is Num.Frac -> n.v
        is Num.Dec -> ratOf(n.v)
        null -> null
    }

    private fun ratOf(bd: BigDecimal): Rational {
        val scale = bd.scale()
        val r = if (scale > 0) Rational(bd.unscaledValue(), TEN.pow(scale)) else Rational(bd.toBigIntegerExact(), ONE)
        val g = r.num.abs().gcd(r.den).max(ONE)
        return Rational(r.num / g, r.den / g)
    }

    private fun plain(bd: BigDecimal) = bd.stripTrailingZeros().toPlainString().let { if (it.startsWith("-")) "($it)" else it }

    /** Rough size of the exact answer in digits, to avoid building huge numbers. */
    private fun digitsEstimate(n: Num, exp: Int): Double {
        val mag = when (n) {
            is Num.Dec -> n.v.precision().toDouble()
            is Num.Frac -> maxOf(n.v.num.abs().toString().length, n.v.den.toString().length).toDouble()
        }
        return mag * exp
    }

    private const val MAX_EXACT_DIGITS = 20_000

    /** x^exp with every step; null when there is no real answer (0 to a negative power, even root of a negative). */
    fun power(baseText: String, base: Num, exp: Rational): FracSolution? {
        val steps = mutableListOf<FracStep>()
        val bt = baseText.trim().let { if (it.startsWith("-") || '/' in it) "($it)" else it }
        val isZero = when (base) { is Num.Dec -> base.v.signum() == 0; is Num.Frac -> base.v.num.signum() == 0 }
        val negBase = when (base) { is Num.Dec -> base.v.signum() < 0; is Num.Frac -> base.v.num.signum() < 0 }
        val expText = if (exp.isWhole) sup(exp.num.toString()) else "^(${exp.num}/${exp.den})"

        if (exp.num.signum() == 0) {
            if (isZero) {
                steps += FracStep("0⁰ has no single agreed value; calculators and most textbooks use 1.")
            } else {
                steps += FracStep("Any number except 0 raised to the power 0 is 1.", listOf(listOf(t("$bt⁰"), eq, t("1"))))
            }
            return FracSolution(steps, listOf(t("1")), listOf("As a decimal" to "1"))
        }
        if (isZero && exp.num.signum() < 0) return null
        if (negBase && !exp.isWhole && exp.den.testBit(0).not()) return null

        val positive = Rational(exp.num.abs(), exp.den)
        if (exp.num.signum() < 0) {
            val posText = if (positive.isWhole) sup(positive.num.toString()) else "^(${positive.num}/${positive.den})"
            steps += FracStep(
                "A negative exponent means 1 divided by the same power with a positive exponent.",
                listOf(listOf(t("$bt$expText"), eq, Term.Frac("1", "$bt$posText"))),
            )
        }

        // Work out the positive power.
        val value: Rational? // exact when possible
        var approx: Double? = null
        var bigNote: String? = null
        if (positive.isWhole) {
            val n = positive.num.toInt().takeIf { positive.num.bitLength() < 31 }
            if (n == null || digitsEstimate(base, n) > MAX_EXACT_DIGITS) {
                value = null
                steps += FracStep("That's ${positive.num} copies of $bt multiplied together: too many digits to write out, so here is its size.")
            } else when (base) {
                is Num.Dec -> {
                    val b = base.v
                    if (n <= 10) steps += FracStep(
                        "The exponent says how many times to multiply $bt by itself.",
                        lines = listOf("$bt${sup(n.toString())} = " + List(n) { plain(b) }.joinToString(" × ")),
                    )
                    var p = b
                    val lines = mutableListOf<String>()
                    for (i in 2..n) {
                        val next = p.multiply(b)
                        val line = "${plain(p)} × ${plain(b)} = ${plain(next)}"
                        if (line.length > 90 || lines.size >= 20) { lines += "… and so on until $bt has been used $n times."; p = b.pow(n); break }
                        lines += line
                        p = next
                    }
                    if (lines.isNotEmpty()) steps += FracStep("Multiply one at a time.", lines = lines)
                    value = ratOf(p)
                    if (exp.num.signum() > 0) bigNote = p.stripTrailingZeros().toPlainString()
                }
                is Num.Frac -> {
                    val a = base.v.num.pow(n)
                    val d = base.v.den.pow(n)
                    steps += FracStep(
                        "To raise a fraction to a power, raise the top and the bottom separately.",
                        listOf(listOf(t("$bt${sup(n.toString())}"), eq, Term.Frac("${paren(base.v.num)}${sup(n.toString())}", "${base.v.den}${sup(n.toString())}"), eq, f(a, d))),
                    )
                    value = Rational(a, d)
                }
            }
        } else {
            // p/q: the q-th root, then the p-th power.
            val p = positive.num.toInt()
            val q = positive.den.toInt()
            steps += FracStep(
                "A fractional exponent ${positive.num}/${positive.den} means: take the ${ordinal(q)} root, then raise it to the power ${positive.num}.",
                listOf(listOf(t("$bt^(${positive.num}/${positive.den})"), eq, t("(${rootSymbol(q)}$bt)${sup(p.toString())}"))),
            )
            val whole = (base as? Num.Dec)?.v?.takeIf { it.stripTrailingZeros().scale() <= 0 }?.toBigIntegerExact()
            val root = whole?.let { rootValue(it, q) }
            if (root != null && p <= 1000 && root.abs().toString().length * p <= MAX_EXACT_DIGITS) {
                steps += FracStep("${rootSymbol(q)}$whole = $root, because $root${sup(q.toString())} = $whole.")
                val v = root.pow(p)
                if (p > 1) steps += FracStep("Now raise $root to the power $p.", lines = listOf("${paren(root)}${sup(p.toString())} = $v"))
                value = Rational(v, ONE)
            } else {
                value = null
                val sd = when (base) { is Num.Dec -> base.v.toDouble(); is Num.Frac -> base.v.num.toDouble() / base.v.den.toDouble() }
                val r = if (sd < 0) -abs(sd).pow(1.0 / q) else sd.pow(1.0 / q)
                approx = r.pow(p)
                steps += FracStep(
                    "$bt isn't a perfect ${ordinal(q)} power, so the root is a never-ending decimal.",
                    lines = listOf("${rootSymbol(q)}$bt ≈ ${fmt(r)}", "≈ ${fmt(r)}${sup(p.toString())} ≈ ${fmt(approx)}"),
                )
            }
        }

        val sd = when (base) { is Num.Dec -> base.v.toDouble(); is Num.Frac -> base.v.num.toDouble() / base.v.den.toDouble() }
        if (value == null && approx == null) {
            // Too big to write: show it as m × 10^e.
            val e = exp.num.toDouble() / exp.den.toDouble()
            val log = e * log10(abs(sd))
            val ex = floor(log)
            val mant = 10.0.pow(log - ex) * (if (sd < 0 && exp.isWhole && exp.num.testBit(0)) -1 else 1)
            val s = "${fmt(mant, 6)} × 10${sup(ex.toLong().toString())}"
            return FracSolution(steps, listOf(t("≈ $s")), listOf("About" to "$s (${(ex.toLong() + 1)} digits before the point)"))
        }
        if (value == null) {
            val a = if (exp.num.signum() < 0) 1 / approx!! else approx!!
            if (exp.num.signum() < 0) steps += FracStep("Now divide 1 by that.", lines = listOf("1 ÷ ${fmt(approx)} ≈ ${fmt(a)}"))
            return FracSolution(steps, listOf(t("≈ ${fmt(a)}")), listOf("As a decimal" to "≈ ${fmt(a)}"))
        }

        val result = if (exp.num.signum() < 0) {
            val inv = Rational(if (value.num.signum() < 0) value.den.negate() else value.den, value.num.abs())
            steps += FracStep("Now put that under 1.", listOf(listOf(Term.Frac("1", rationalText(value)), eq, f(inv))))
            inv
        } else value
        val g = result.num.abs().gcd(result.den).max(ONE)
        val simple = Rational(result.num / g, result.den / g)
        if (g > ONE) steps += FracStep("Simplify by dividing the top and the bottom by $g.", listOf(listOf(f(result), eq, f(simple))))

        val exact = when {
            bigNote != null -> bigNote
            simple.isWhole -> simple.num.toString()
            else -> null
        }
        val answer: Chain = when {
            exact != null && exact.length > 40 -> listOf(t("${exact.trimStart('-').length} digits"))
            exact != null -> listOf(t(exact))
            else -> listOf(f(simple))
        }
        val extra = buildList {
            if (!simple.isWhole) add("As a fraction" to "${simple.num}/${simple.den}")
            if (exact == null || exact.length <= 40) add("As a decimal" to repeatingDecimal(simple.num, simple.den))
            if (exact != null && exact.length > 40) add("Digits" to exact.trimStart('-').length.toString())
        }
        return FracSolution(steps, answer, extra, longValue = exact?.takeIf { it.length > 40 })
    }

    private fun rationalText(r: Rational) = if (r.isWhole) r.num.toString() else "${r.num}/${r.den}"

    private fun paren(v: BigInteger) = if (v.signum() < 0) "($v)" else v.toString()

    fun ordinal(n: Int): String = when (n) {
        2 -> "square"; 3 -> "cube"
        else -> "$n" + when { n % 100 in 11..13 -> "th"; n % 10 == 1 -> "st"; n % 10 == 2 -> "nd"; n % 10 == 3 -> "rd"; else -> "th" }
    }

    /** The exact integer [n]-th root of [x], or null if there isn't one. */
    fun rootValue(x: BigInteger, n: Int): BigInteger? {
        if (x.signum() < 0) return if (n % 2 == 1) rootValue(x.negate(), n)?.negate() else null
        if (x.signum() == 0) return BigInteger.ZERO
        // Newton's method on integers.
        var r = BigInteger.ONE.shiftLeft(x.bitLength() / n + 1)
        while (true) {
            val next = (r * BigInteger.valueOf((n - 1).toLong()) + x / r.pow(n - 1)) / BigInteger.valueOf(n.toLong())
            if (next >= r) break
            r = next
        }
        return r.takeIf { it.pow(n) == x }
    }

    // ---------- roots ----------

    private fun groupName(n: Int) = when (n) { 2 -> "pairs"; 3 -> "threes"; else -> "groups of $n" }

    /** ⁿ√x for a whole number, simplified (√72 = 6√2) with every step; null for an even root of a negative. */
    fun root(x: BigInteger, n: Int): FracSolution? {
        require(n >= 2)
        if (x.signum() < 0 && n % 2 == 0) return null
        val steps = mutableListOf<FracStep>()
        val sym = rootSymbol(n)
        val neg = x.signum() < 0
        val a = x.abs()
        val sign = if (neg) "-" else ""
        if (neg) steps += FracStep("An odd root of a negative number is negative: work out $sym$a, then put the minus sign back.")
        val approx = (if (neg) -1 else 1) * a.toDouble().pow(1.0 / n)
        if (a <= ONE) {
            steps += FracStep("$a${sup(n.toString())} = $a, so $sym$a = $a.")
            return FracSolution(steps, listOf(t("$sign$a")), listOf("As a decimal" to "$sign$a"))
        }
        val fs = primeFactors(a)
        if (fs == null) {
            val exact = rootValue(a, n)
            steps += if (exact != null) FracStep("$exact${sup(n.toString())} = $a, so $sym$a = $exact.")
            else FracStep("$a is too big to split into prime factors here, so only its value is shown.")
            return FracSolution(steps, listOf(t(exact?.let { "$sign$it" } ?: "≈ ${fmt(approx)}")), listOf("As a decimal" to (exact?.let { "$sign$it" } ?: "≈ ${fmt(approx)}")))
        }
        val counts = fs.groupingBy { it }.eachCount()
        steps += FracStep("Split $a into prime factors.", lines = listOf("$a = ${factorText(fs)}"))
        var out = ONE
        var inside = ONE
        val grouped = mutableListOf<String>()
        val outParts = mutableListOf<String>()
        for ((p, e) in counts) {
            repeat(e / n) { grouped += "(" + List(n) { p.toString() }.joinToString(" × ") + ")"; outParts += p.toString() }
            repeat(e % n) { grouped += p.toString() }
            out *= p.pow(e / n)
            inside *= p.pow(e % n)
        }
        steps += FracStep(
            "Group equal factors in ${groupName(n)}. Each full group comes out of the root as one factor; the rest stays inside.",
            lines = listOf(
                "$a = ${grouped.joinToString(" × ")}",
                if (outParts.isEmpty()) "There are no full ${groupName(n)}, so nothing comes out."
                else "Out: ${outParts.joinToString(" × ")}${if (outParts.size > 1) " = $out" else ""}" +
                    (if (inside == ONE) "   Nothing left inside." else "   Left inside: $inside"),
            ),
        )
        val answer = when {
            inside == ONE -> "$sign$out"
            out == ONE -> "$sign$sym$inside"
            else -> "$sign$out$sym$inside"
        }
        steps += FracStep(
            when {
                inside == ONE -> "$a is a perfect ${ordinal(n)}, so the root is a whole number."
                out == ONE -> "No factor comes out, so $sym$a can't be simplified."
                else -> "Write what came out in front of the root."
            },
            listOf(listOf(t("$sign$sym$a"), eq, t(answer))),
        )
        return FracSolution(steps, listOf(t(answer)), listOf("As a decimal" to if (inside == ONE) "$sign$out" else "≈ ${fmt(approx)}"))
    }
}

