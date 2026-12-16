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

class SplitIntentsTest {
    private fun p(s: String) = RuleParser.parse(s, "Friday")

    @Test fun split() {
        assertEquals(Intent.Split(120000, listOf("ravi", "anu"), "dinner"), p("split 1200 with Ravi and Anu for dinner"))
        assertEquals(Intent.Split(50000, listOf("kiran"), null), p("Friday split ₹500 with kiran"))
        assertEquals(Intent.WhoOwes, p("who owes me money"))
        assertEquals(Intent.BillsDue, p("how much do i owe on my credit card bill"))
    }
}

class Batch3IntentsTest {
    private fun p(s: String) = RuleParser.parse(s, "Friday")

    @Test fun priceAlerts() {
        assertEquals(Intent.PriceAlert("nifty", "DROP_PCT_DAY", 2.0), p("alert me when nifty drops 2%"))
        assertEquals(Intent.PriceAlert("gold", "ABOVE", 7500.0), p("notify me if gold goes above ₹7,500"))
        assertEquals(Intent.PriceAlert("bitcoin", "BELOW", 5000000.0), p("tell me when bitcoin falls below 50,00,000"))
        assertEquals(Intent.ListPriceAlerts, p("my price alerts"))
        assertEquals(Intent.Goals, p("how are my goals doing"))
    }
}

class WebSearchIntentTest {
    private fun p(s: String) = RuleParser.parse(s, "Friday")

    @Test fun webSearch() {
        assertEquals(Intent.WebSearch("ipl auction date"), p("search the web for IPL auction date"))
        assertEquals(Intent.WebSearch("best biryani in koramangala"), p("google best biryani in Koramangala"))
        assertEquals(Intent.WebSearch("petrol price in bangalore"), p("look up petrol price in Bangalore"))
        assertEquals(Intent.WebSearch("the new iphone launch"), p("check the new iphone launch on the internet"))
    }
}
