package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class ItemPriceIntentsTest {
    private fun p(s: String) = RuleParser.parse(s, "Friday")

    @Test fun track() {
        assertEquals(Intent.TrackPrice("Dell XPS 13 9345"), p("Track the price of the Dell XPS 13 9345"))
        assertEquals(Intent.TrackPrice("dell xps 13", 8000000), p("track price of dell xps 13 until it's below ₹80,000"))
        assertEquals(Intent.TrackPrice("Sony WH-1000XM6", 2500000), p("watch the price of a Sony WH-1000XM6 and tell me when it drops below 25000"))
    }

    @Test fun ask() {
        assertEquals(Intent.ItemPrice(null), p("what prices am I tracking?"))
        assertEquals(Intent.ItemPrice("dell xps"), p("when is the best time to buy the Dell XPS"))
        assertEquals(Intent.ItemPrice("dell xps"), p("should I buy the Dell XPS now or wait?"))
        assertEquals(Intent.ItemPrice("dell xps"), p("price history of dell xps"))
        assertEquals(Intent.ItemPrice("dell xps"), p("when did the price of Dell XPS go up"))
        assertEquals(Intent.ItemPrice("dell xps"), p("best offers on the dell xps"))
    }

    @Test fun leavesOtherQuestionsAlone() {
        assertEquals(Intent.ListPriceAlerts, p("my price alerts"))
        assertEquals(Intent.PriceAlert("dell xps", "BELOW", 80000.0), p("alert me when dell xps goes below 80,000"))
        assertEquals(Intent.Afford(8000000, "laptop"), p("can I afford a ₹80k laptop this month?"))
        assert(p("best time to buy gold") !is Intent.ItemPrice)
        assert(p("track my order") !is Intent.TrackPrice)
    }
}
