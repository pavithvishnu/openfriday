package app.openfriday.health

import org.junit.Assert.assertEquals
import org.junit.Test

class WeeklySummaryTest {
    @Test fun comparesWeeks() {
        val week = List(7) { WeeklySummary.Day(if (it < 4) 9000L else 6000L, 420, 60) }
        val before = List(7) { WeeklySummary.Day(6000L, 450, 62) }
        val l = WeeklySummary.summarize(week, before, 8000, 450)
        assertEquals("7,714 a day · goal hit 4 of 7 days", l[0].value)
        assertEquals("▲ 29% vs last week", l[0].change)
        assertEquals("▼ 30 min vs last week", l[1].change)
        assertEquals(false, l[1].good)
        assertEquals("▼ 2 bpm vs last week", l[2].change)
        assertEquals(true, l[2].good)
    }
}
