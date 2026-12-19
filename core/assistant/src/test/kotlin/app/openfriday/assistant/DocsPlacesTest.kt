package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocsPlacesTest {
    private val now = java.time.LocalDateTime.of(2026, 12, 16, 10, 0)
    private fun p(s: String) = RuleParser.parse(s, "Friday", now)

    @Test fun parsesDocQuestions() {
        assertTrue(p("what's my PAN") is Intent.DocLookup)
        assertTrue(p("show my car insurance policy number") is Intent.DocLookup)
        assertTrue(p("what is my vehicle number") is Intent.DocLookup)
        assertTrue(p("any renewals coming up") !is Intent.DocLookup)
    }

    @Test fun parsesPlaceReminders() {
        assertEquals(Intent.PlaceRemind("buy milk", "store"), p("remind me to buy milk when I'm near the store"))
        assertEquals(Intent.PlaceRemind("call mom", "office", leaving = true), p("remind me to call mom when I leave office"))
        assertEquals(Intent.SavePlace("office"), p("save this place as office"))
        assertTrue(p("remind me to call mom at 6 pm") is Intent.Remind)
    }

    @Test fun findsFields() {
        val docs = listOf(
            DocFacts.Doc("PAN card", "INCOME TAX DEPARTMENT\nGOVT. OF INDIA\nPermanent Account Number\nABCDE1234F\nName RAVI"),
            DocFacts.Doc("Car insurance", "Tata AIG\nPolicy No: 3184/2345/6789/00/000\nVehicle Reg No KA 05 MN 1234\nPeriod of Insurance 12/01/2026 to 11/01/2027"),
        )
        assertEquals("ABCDE1234F", DocFacts.answer("what's my pan", docs).value)
        assertEquals("3184/2345/6789/00/000", DocFacts.answer("my car insurance policy number", docs).value)
        assertEquals("KA 05 MN 1234", DocFacts.answer("what is my vehicle number", docs).value)
        assertEquals("11/01/2027", DocFacts.answer("when does my insurance expire", docs).value)
    }
}
