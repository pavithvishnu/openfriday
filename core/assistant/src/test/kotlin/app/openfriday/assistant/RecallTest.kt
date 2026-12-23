package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RecallTest {
    private val today = LocalDate.of(2026, 12, 23) // Wednesday
    private fun q(s: String) = RecallQuery.parse(s, today)
    private fun day(d: Int, m: Int = 11) = LocalDate.of(2026, m, d)

    @Test fun trips() {
        assertEquals(RecallQuery.Trip("bangalore"), q("what happened during my last trip to bangalore?"))
        assertEquals(RecallQuery.Trip("goa"), q("tell me about my goa trip"))
        assertEquals(RecallQuery.Trip("goa", true), q("how much did i spend on my last trip to goa"))
        assertEquals(RecallQuery.Trip("goa", true), q("how much did i spend on my goa trip"))
        assertEquals(RecallQuery.Trip(null), q("what happened on my last trip"))
        assertEquals(RecallQuery.Trip("chennai"), q("when did i last visit chennai"))
        assertNull(q("when is my trip to goa")); assertNull(q("show my trips"))
    }

    @Test fun periods() {
        assertEquals(day(12, 12), (q("what did i do on 12 december") as RecallQuery.Period).from)
        assertEquals(day(19, 12), (q("what happened last weekend") as RecallQuery.Period).from)
        assertEquals(LocalDate.of(2025, 12, 30), (q("what happened on december 30") as RecallQuery.Period).from)
        assertEquals(day(22, 12), (q("what did i do yesterday") as RecallQuery.Period).to)
        assertEquals(day(30), (q("what happened in november") as RecallQuery.Period).to)
        assertNull(q("what happened in the match")); assertNull(q("what happened in 1947"))
    }

    @Test fun subjects() {
        assertEquals(RecallQuery.Subject("ravi"), q("what do you know about ravi"))
        assertEquals(RecallQuery.Subject("ravi", true), q("when did i last meet ravi"))
        assertNull(q("what do you know about me"))
    }

    private val graph = LifeGraph(listOf(
        LifeNode("t1", NodeKind.TRIP, "Flight 6E 123", day(10), from = "Chennai", to = "Bengaluru"),
        LifeNode("t2", NodeKind.TRIP, "Flight 6E 456", day(13), from = "BLR", to = "Chennai"),
        LifeNode("e1", NodeKind.EXPENSE, "Cafe", day(11), amountPaise = 45_000),
        LifeNode("e2", NodeKind.EXPENSE, "Bangalore Bakery", day(2, 12), amountPaise = 10_000),
        LifeNode("e3", NodeKind.EXPENSE, "Rent", day(1), amountPaise = 9_00_000),
        LifeNode("c1", NodeKind.EVENT, "Dinner with Ravi", day(12)),
        LifeNode("j1", NodeKind.JOURNAL, "Long day", day(12), text = "Met Ravi at the office"),
        LifeNode("p1", NodeKind.PERSON, "Ravi"),
        LifeNode("g1", NodeKind.EXPENSE, "Hotel", day(20, 10), amountPaise = 5_00_000, tag = "goa-trip"),
    ))

    @Test fun joinsATripAcrossSourcesAndSpellings() {
        val t = graph.lastTrip("bangalore", today)!!
        assertEquals(day(10), t.start); assertEquals(day(13), t.end)
        assertEquals(setOf("t1", "t2", "e1", "c1", "j1"), t.nodes.map { it.id }.toSet())
        assertEquals("Bengaluru", t.place)
    }

    @Test fun aShopNameIsNotATrip() = assertNull(LifeGraph(listOf(LifeNode("e", NodeKind.EXPENSE, "Goa Sweets", day(1)))).lastTrip("goa", today))

    @Test fun taggedExpensesMakeATrip() = assertEquals(day(20, 10), graph.lastTrip("goa", today)!!.start)

    @Test fun latestTripAnywhereSkipsHome() = assertEquals("Bengaluru", graph.lastTrip(null, today, "Chennai")!!.place)

    @Test fun peopleConnectToWhatMentionsThem() {
        assertEquals(setOf("p1", "c1", "j1"), graph.about("ravi").map { it.id }.toSet())
        assertTrue(graph.neighbours("p1").any { it.id == "c1" })
    }

    @Test fun wording() {
        val t = RecallText.trip(graph.lastTrip("bangalore", today)!!, false) { "Rs ${it / 100}" }
        assertTrue(t, t.startsWith("Your last trip to Bengaluru was 10 to 13 Nov 2026. You spent Rs 450 at Cafe."))
        assertTrue(t, "Dinner with Ravi (12 Nov)" in t && "I took the dates from your bookings" in t)
        assertEquals("I have nothing saved for yesterday.", RecallText.period("yesterday", emptyList()) { "" })
        assertNull(RecallText.subject("zed", emptyList(), false, today) { "" })
    }
}
