package com.toolx.app.tools.math

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class MoreStepsTest {

    private fun bi(n: Long) = BigInteger.valueOf(n)
    private fun text(c: Chain) = c.joinToString(" ") {
        when (it) {
            is Term.Text -> it.text
            is Term.Frac -> "${it.num}/${it.den}"
            is Term.Mixed -> "${it.whole} ${it.num}/${it.den}"
        }
    }
    private fun FracSolution.fraction() = extra.toMap()["As a fraction"]
    private fun FracSolution.allLines() = steps.flatMap { it.lines + it.title }

    @Test fun simplifiesWithTheGcfFromPrimeFactors() {
        val s = MoreSteps.simplify(bi(48), bi(36))!!
        assertEquals("4/3 = 1 1/3", text(s.answer))
        assertTrue(s.allLines().contains("48 = 2 × 2 × 2 × 2 × 3"))
        assertTrue(s.allLines().contains("36 = 2 × 2 × 3 × 3"))
        assertTrue(s.allLines().any { it.startsWith("Shared: 2 × 2 × 3 = 12") })
        assertEquals("-1/2", MoreSteps.simplify(bi(3), bi(-6))!!.fraction())
        assertEquals("5", text(MoreSteps.simplify(bi(35), bi(7))!!.answer))
        assertEquals("0", text(MoreSteps.simplify(bi(0), bi(9))!!.answer))
        assertNull(MoreSteps.simplify(bi(1), bi(0)))
    }

    @Test fun alreadySimplestSaysSo() {
        val s = MoreSteps.simplify(bi(7), bi(13))!!
        assertEquals("7/13", text(s.answer))
        assertTrue(s.allLines().any { "already in its simplest form" in it })
    }

    @Test fun bigNumbersUseEuclid() {
        val k = BigInteger("123456789012345")
        val s = MoreSteps.simplify(k * bi(2), k * bi(3))!!
        assertEquals("2/3", s.fraction())
        assertTrue(s.allLines().any { "Euclid" in it })
        assertTrue(s.allLines().any { it == "The last remainder before 0 is $k, so the GCF is $k." })
    }

    @Test fun repeatingDecimals() {
        assertEquals("0.1(6)", MoreSteps.repeatingDecimal(bi(1), bi(6)))
        assertEquals("0.(142857)", MoreSteps.repeatingDecimal(bi(1), bi(7)))
        assertEquals("3.(142857)", MoreSteps.repeatingDecimal(bi(22), bi(7)))
        assertEquals("0.375", MoreSteps.repeatingDecimal(bi(3), bi(8)))
        assertEquals("-0.(3)", MoreSteps.repeatingDecimal(bi(-1), bi(3)))
        assertEquals("4", MoreSteps.repeatingDecimal(bi(8), bi(2)))
    }

    private fun dec(s: String) = MoreSteps.decimalToFraction(MoreSteps.parseDecimal(s)!!)

    @Test fun decimalsBecomeFractions() {
        assertEquals("3/4", dec("0.75").fraction())
        assertEquals("5/2", dec("2.5").fraction())
        assertEquals("5/2 = 2 1/2", text(dec("2.5").answer))
        assertEquals("-1/8", dec("-0.125").fraction())
        assertEquals("1/8", dec(".125").fraction())
        assertEquals("3/1", dec("3").fraction())
        assertTrue(dec("0.75").allLines().any { "over 1 followed by 2 zeros: 100" in it })
        assertNull(MoreSteps.parseDecimal("1.2.3"))
        assertNull(MoreSteps.parseDecimal("abc"))
    }

    @Test fun repeatingDecimalsUseTheTenXTrick() {
        assertEquals("1/3", dec("0.(3)").fraction())
        assertEquals("1/6", dec("0.1(6)").fraction())
        // 1.2454545… = 1 + 243/990 = 137/110
        assertEquals("137/110", dec("1.2(45)").fraction())
        assertEquals("1", text(dec("0.(9)").answer))
        val lines = dec("0.1(6)").allLines()
        assertTrue(lines.contains("x = 0.1666…"))
        assertTrue(lines.contains("100x = 16.666…"))
        assertTrue(lines.contains("10x = 1.666…"))
        assertTrue(lines.contains("90x = 16 − 1 = 15"))
    }

    private fun pow(base: String, exp: String) = MoreSteps.power(base, MoreSteps.parseNum(base)!!, MoreSteps.parseExponent(exp)!!)

    @Test fun wholeAndFractionPowers() {
        val s = pow("2", "5")!!
        assertEquals("32", text(s.answer))
        assertTrue(s.allLines().contains("2⁵ = 2 × 2 × 2 × 2 × 2"))
        assertTrue(s.allLines().contains("16 × 2 = 32"))
        assertEquals("8/27", text(pow("2/3", "3")!!.answer))
        assertEquals("2.25", text(pow("1.5", "2")!!.answer))
        assertEquals("-27", text(pow("-3", "3")!!.answer))
        assertEquals("1", text(pow("5", "0")!!.answer))
        assertEquals("1267650600228229401496703205376", text(pow("2", "100")!!.answer))
    }

    @Test fun negativeAndFractionalExponents() {
        assertEquals("1/8", text(pow("2", "-3")!!.answer))
        assertEquals("0.01", pow("10", "-2")!!.extra.toMap()["As a decimal"])
        assertEquals("9/4", text(pow("2/3", "-2")!!.answer))
        assertEquals("2", text(pow("8", "1/3")!!.answer))
        assertEquals("8", text(pow("16", "3/4")!!.answer))
        assertEquals("3", text(pow("9", "0.5")!!.answer))
        assertEquals("-2", text(pow("-8", "1/3")!!.answer))
        assertEquals("≈ 1.4142135624", text(pow("2", "1/2")!!.answer))
        assertNull(pow("-4", "1/2"))
        assertNull(pow("0", "-1"))
    }

    @Test fun hugePowersAreShortened() {
        val s = pow("2", "200")!!
        assertEquals("61 digits", text(s.answer))
        assertEquals(BigInteger.TWO.pow(200).toString(), s.longValue)
        // 2^1,000,000 has 301,030 digits: shown as m × 10^e only.
        assertTrue(text(pow("2", "1000000")!!.answer).startsWith("≈ 9.90065"))
        assertTrue(text(pow("2", "1000000")!!.answer).endsWith("10³⁰¹⁰²⁹"))
    }

    @Test fun rootsAreSimplified() {
        val s = MoreSteps.root(bi(72), 2)!!
        assertEquals("6√2", text(s.answer))
        assertTrue(s.allLines().contains("72 = (2 × 2) × 2 × (3 × 3)"))
        assertEquals("5√2", text(MoreSteps.root(bi(50), 2)!!.answer))
        assertEquals("√7", text(MoreSteps.root(bi(7), 2)!!.answer))
        assertEquals("12", text(MoreSteps.root(bi(144), 2)!!.answer))
        assertEquals("3", text(MoreSteps.root(bi(27), 3)!!.answer))
        assertEquals("-3", text(MoreSteps.root(bi(-27), 3)!!.answer))
        assertEquals("2∛3", text(MoreSteps.root(bi(24), 3)!!.answer))
        assertEquals("100", text(MoreSteps.root(bi(1_000_000), 3)!!.answer))
        assertNull(MoreSteps.root(bi(-4), 2))
        assertEquals(BigInteger("123456789"), MoreSteps.rootValue(BigInteger("123456789").pow(2), 2))
        assertNull(MoreSteps.rootValue(bi(17), 2))
    }

    @Test fun superscriptsAndNames() {
        assertEquals("⁻¹²", MoreSteps.sup("-12"))
        assertEquals("⁵√", MoreSteps.rootSymbol(5))
        assertEquals("cube", MoreSteps.ordinal(3))
        assertEquals("4th", MoreSteps.ordinal(4))
        assertEquals("2⁹ × 3²", MoreSteps.factorText(List(9) { bi(2) } + List(2) { bi(3) }))
        assertEquals("2 × 2 × 3", MoreSteps.factorText(listOf(bi(2), bi(2), bi(3))))
    }
}
