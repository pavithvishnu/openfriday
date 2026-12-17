package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PlannersTest {
    @Test fun monthsLeftInFy() {
        assertEquals(4, TaxPlan.monthsLeft(LocalDate.of(2026, 12, 17)))
        assertEquals(12, TaxPlan.monthsLeft(LocalDate.of(2026, 4, 1)))
        assertEquals(1, TaxPlan.monthsLeft(LocalDate.of(2027, 3, 31)))
    }

    @Test fun taxLines() {
        val l = TaxPlan.Line(TaxPlan.Section.C80, 1_00_000_00L, TaxPlan.limit(TaxPlan.Section.C80))
        assertEquals(50_000_00L, l.leftPaise)
        assertTrue(TaxPlan.suggestions(listOf(l), 4).first().contains("₹12,500 a month"))
        assertEquals(15_600_00L, TaxPlan.taxSaved(50_000_00L, 30.0))
    }

    @Test fun fireCorpus() {
        val r = Fire.plan(Fire.Input(age = 30, retireAge = 50, monthlyExpensePaise = 50_000_00L, currentCorpusPaise = 20_00_000_00L, monthlyInvestPaise = 50_000_00L))
        // 6 lakh a year inflated 20 years at 6% = 19.24 lakh; / 3.5% = ~5.5 crore
        assertEquals(5.5e9, r.corpusNeededPaise.toDouble(), 0.05e9)
        assertTrue(r.sipNeededPaise > 0)
        assertTrue(r.fireAge != null)
        val zero = Fire.futureValue(100.0, 0.0, 0.0, 5)
        assertEquals(100.0, zero, 0.001)
    }

    @Test fun overlapGroups() {
        val g = FundOverlap.groups(listOf("UTI Nifty 50 Index Fund Direct Growth", "HDFC Nifty 50 Index Fund", "Parag Parikh Flexi Cap Fund", "Quant Small Cap"))
        assertEquals(1, g.size)
        assertEquals("Nifty 50 index", g[0].category)
    }

    @Test fun ladder() {
        val today = LocalDate.of(2026, 12, 17)
        val q = FdLadder.quarters(listOf(FdLadder.Rung("A", LocalDate.of(2027, 1, 10), 100), FdLadder.Rung("B", LocalDate.of(2027, 2, 1), 300),
            FdLadder.Rung("C", LocalDate.of(2028, 6, 1), 50)), today)
        assertEquals(0L, q[0].totalPaise) // Oct–Dec 2026
        assertEquals(400L, q[1].totalPaise)
        assertTrue(FdLadder.hints(q).any { it.contains("Over half") })
    }
}
