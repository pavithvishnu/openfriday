package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class Batch2IntentsTest {
    private fun p(s: String) = RuleParser.parse(s, "Friday")

    @Test fun monthReport() {
        assertEquals(Intent.MonthReport(true), p("show my monthly report for last month"))
        assertEquals(Intent.MonthReport(false), p("monthly report"))
        assertEquals(Intent.MonthReport(true), p("how did I do last month"))
    }

    @Test fun renewals() {
        assertEquals(Intent.Renewals, p("when does my car insurance expire"))
        assertEquals(Intent.Renewals, p("any renewals coming up"))
        assertEquals(Intent.BillsDue, p("what bills are due"))
    }
}
