package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ContextRoundTest {
    private fun p(s: String) = RuleParser.parse(s)

    @Test fun affordQuestions() {
        assertEquals(Intent.Afford(null, "laptop"), p("Can I afford a new laptop this month?"))
        assertEquals(Intent.Afford(8_000_000, "laptop"), p("can i afford a laptop for 80k"))
        assertEquals(Intent.Afford(4_500_000, "phone"), p("can I buy a ₹45,000 phone now"))
        assertEquals(Intent.Afford(15_000_000, "bike"), p("can I afford a 1.5 lakh bike"))
        assertEquals(Intent.Afford(null, null), p("how much can I safely spend this month"))
        assertEquals(Intent.Afford(null, "trip to goa"), p("do I have enough money for a trip to goa"))
    }

    @Test fun choresAreNotAffordQuestions() {
        assertFalse(p("can I get a cab") is Intent.Afford)
        assertFalse(p("can I buy milk on blinkit") is Intent.Afford)
    }

    @Test fun refersBackToEarlierChats() {
        assertTrue(ChatRecall.refersBack("What about the second option we discussed last week?"))
        assertTrue(ChatRecall.refersBack("what was that recipe you suggested yesterday"))
        assertTrue(ChatRecall.refersBack("remember what we talked about for the trip"))
        assertFalse(ChatRecall.refersBack("what's the weather tomorrow"))
        assertFalse(ChatRecall.refersBack("how much did I spend last week"))
    }

    @Test fun windows() {
        val today = LocalDate.of(2026, 12, 19) // a Saturday
        assertEquals(today.minusDays(1)..today.minusDays(1), ChatRecall.window("you said yesterday", today))
        assertEquals(LocalDate.of(2026, 12, 6)..LocalDate.of(2026, 12, 16), ChatRecall.window("we discussed last week", today))
        assertEquals(LocalDate.of(2026, 12, 14)..LocalDate.of(2026, 12, 14), ChatRecall.window("what you told me on monday", today))
        assertNull(ChatRecall.window("the option we discussed", today))
    }

    @Test fun scoring() {
        val q = "what about the second laptop option we discussed"
        assertTrue(ChatRecall.score(q, "Here are three laptops under 80k: MacBook Air, ThinkPad E14, ASUS Zenbook") > 0.5)
        assertEquals(0.0, ChatRecall.score(q, "It will rain in Chennai tomorrow"), 0.0)
    }
}
