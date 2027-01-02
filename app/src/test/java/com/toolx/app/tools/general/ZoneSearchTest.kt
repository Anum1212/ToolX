package com.toolx.app.tools.general

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoneSearchTest {
    private val places = listOf(
        ZonePlace("Asia/Karachi", "Karachi", "Pakistan", setOf("pk", "pak")),
        ZonePlace("America/New_York", "New York", "United States", setOf("us", "usa")),
        ZonePlace("Europe/London", "London", "United Kingdom", setOf("gb", "gbr")),
        ZonePlace("Asia/Dubai", "Dubai", "United Arab Emirates", setOf("ae", "are")),
    )
    private fun find(q: String) = searchZones(q, places).map { it.city }

    @Test fun byCountryCityAndShortName() {
        assertEquals(listOf("Karachi"), find("pakistan"))
        assertEquals(listOf("New York"), find("new y"))
        assertEquals(listOf("New York"), find("USA"))
        assertEquals(listOf("London"), find("uk"))
        assertEquals(listOf("Dubai"), find("UAE"))
        assertEquals(listOf("New York", "London", "Dubai"), find("united"))
        assertEquals(4, find(" ").size)
        assertEquals(emptyList<String>(), find("atlantis"))
    }
}
