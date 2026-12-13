package com.toolx.app.tools.calc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockMinutesTest {

    private fun min(s: String) = ClockMinutes.toMinutes(s)?.minutes

    @Test fun clockTimesCountFromMidnight() {
        assertEquals(540L, min("9am"))
        assertEquals(540L, min("9 AM"))
        assertEquals(570L, min("9:30am"))
        assertEquals(1290L, min("9:30 pm"))
        assertEquals(1290L, min("9.30p.m."))
        assertEquals(0L, min("12am"))
        assertEquals(15L, min("12:15 AM"))
        assertEquals(720L, min("12pm"))
        assertEquals(720L, min("noon"))
        assertEquals(0L, min("midnight"))
        assertEquals(1439L, min("11:59pm"))
    }

    @Test fun twentyFourHourTimes() {
        assertEquals(1275L, min("21:15"))
        assertEquals(1290L, min("2130"))
        assertEquals(570L, min("930"))
        assertEquals(540L, min("9"))
        assertEquals(1440L, min("24:00"))
    }

    @Test fun nonsenseIsRejected() {
        assertNull(min("13pm"))
        assertNull(min("0am"))
        assertNull(min("9:75"))
        assertNull(min("25:00"))
        assertNull(min("24:30"))
        assertNull(min("nine"))
    }

    @Test fun stepsExplainTheSum() {
        val r = ClockMinutes.toMinutes("9:30 pm")!!
        assertTrue(r.steps.any { "9 + 12 = 21" in it })
        assertTrue(r.steps.any { "21 × 60 = 1260" in it })
        assertTrue(r.steps.any { "1260 + 30 = 1290" in it })
    }

    @Test fun minutesBackToClockTime() {
        assertEquals("9:30 AM", ClockMinutes.toClock(570)!!.label12)
        assertEquals("12:00 AM", ClockMinutes.toClock(0)!!.label12)
        assertEquals("12:00 PM", ClockMinutes.toClock(720)!!.label12)
        assertEquals("11:59 PM", ClockMinutes.toClock(1439)!!.label12)
        assertEquals("21:30", ClockMinutes.toClock(1290)!!.label24)
        val next = ClockMinutes.toClock(1500)!!
        assertEquals(1L, next.days)
        assertEquals("1:00 AM", next.label12)
        assertTrue(next.steps.first().contains("1500 = 1 × 1,440 + 60"))
        assertNull(ClockMinutes.toClock(-5))
    }

    @Test fun roundTrip() {
        for (m in 0L until 1440L) assertEquals(m, min(ClockMinutes.toClock(m)!!.label12))
    }
}
