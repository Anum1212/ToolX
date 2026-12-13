package com.toolx.app.tools.calc

/**
 * Clock time ↔ minutes after midnight (pure, unit-tested): "9am" → 540, "9:30 pm" → 1290,
 * and back, with the working shown as short sentences.
 */
internal object ClockMinutes {

    const val DAY = 1440L

    data class Result(val minutes: Long, val steps: List<String>) {
        val days get() = minutes / DAY
        private val inDay get() = (minutes % DAY).toInt()
        val hour24 get() = inDay / 60
        val minute get() = inDay % 60
        val label24 get() = "%02d:%02d".format(hour24, minute)
        val label12 get() = "%d:%02d %s".format(if (hour24 % 12 == 0) 12 else hour24 % 12, minute, if (hour24 < 12) "AM" else "PM")
    }

    private val ampmRe = Regex("""^(\d{1,2})(?:[:.](\d{2}))?\s*([ap])\.?\s*(?:m\.?)?$""", RegexOption.IGNORE_CASE)
    private val h24Re = Regex("""^(\d{1,2})(?:[:.h](\d{2}))?$""", RegexOption.IGNORE_CASE)
    private val compactRe = Regex("""^(\d{1,2})(\d{2})$""")

    /** Minutes after midnight for "9am", "9:30 pm", "12 AM", "21:15", "2130", "noon", "midnight"; null if not a time. */
    fun toMinutes(text: String): Result? {
        val s = text.trim()
        when (s.lowercase()) {
            "noon", "midday" -> return toMinutes("12pm")
            "midnight" -> return toMinutes("12am")
        }
        val steps = mutableListOf<String>()
        val h: Int
        val m: Int
        val am = ampmRe.matchEntire(s)
        if (am != null) {
            val hh = am.groupValues[1].toInt()
            m = am.groupValues[2].ifEmpty { "0" }.toInt()
            if (hh !in 1..12 || m > 59) return null
            val pm = am.groupValues[3].equals("p", ignoreCase = true)
            h = when {
                !pm && hh == 12 -> { steps += "12 AM is midnight, the start of the day, so the hour is 0."; 0 }
                !pm -> { steps += "Morning (AM) hours stay as they are: hour $hh."; hh }
                hh == 12 -> { steps += "12 PM is noon, so the hour is 12."; 12 }
                else -> { steps += "Afternoon and evening (PM) hours get 12 added: $hh + 12 = ${hh + 12}."; hh + 12 }
            }
        } else {
            val g = (h24Re.matchEntire(s) ?: compactRe.matchEntire(s)) ?: return null
            h = g.groupValues[1].toInt()
            m = g.groupValues[2].ifEmpty { "0" }.toInt()
            if (m > 59 || h > 24 || (h == 24 && m > 0)) return null
            steps += if (h == 24) "24:00 is the end of the day (the next midnight)." else "In 24-hour time the hour is $h."
        }
        val hourMinutes = h * 60L
        steps += "Each hour has 60 minutes: $h × 60 = $hourMinutes."
        if (m > 0) steps += "Add the $m minute${if (m == 1) "" else "s"}: $hourMinutes + $m = ${hourMinutes + m}."
        return Result(hourMinutes + m, steps)
    }

    /** The clock time [minutes] after midnight; past 1,440 it rolls into the next day(s). */
    fun toClock(minutes: Long): Result? {
        if (minutes < 0) return null
        val steps = mutableListOf<String>()
        val days = minutes / DAY
        val rest = minutes % DAY
        if (days > 0) {
            steps += "A day has 24 × 60 = 1,440 minutes. $minutes = $days × 1,440 + $rest, so that's $days day${if (days > 1) "s" else ""} and $rest minutes."
        }
        val h = rest / 60
        val m = rest % 60
        steps += "Divide by 60 to get hours: $rest ÷ 60 = $h remainder $m, so $h hour${if (h == 1L) "" else "s"} and $m minute${if (m == 1L) "" else "s"}: %02d:%02d in 24-hour time.".format(h, m)
        steps += when {
            h == 0L -> "Hour 0 is midnight, written as 12 AM."
            h < 12 -> "Hours before 12 are morning: AM."
            h == 12L -> "Hour 12 is noon: 12 PM."
            else -> "From 13 on, take away 12 for the 12-hour clock: $h − 12 = ${h - 12}, PM."
        }
        return Result(minutes, steps)
    }
}
