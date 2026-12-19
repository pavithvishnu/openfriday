package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Test

class AffordabilityTest {
    private fun pic(cash: Long?, due: Long = 2_000_000, typical: Long = 6_000_000, goals: Long = 1_000_000, budget: Long? = null, spent: Long = 3_000_000) =
        Affordability.Picture(cash, spent, typical, due, goals, budget, dayOfMonth = 16, daysInMonth = 30)

    @Test fun plentyOfCashSaysYes() {
        // ₹3L cash − ₹20k due − ₹30k usual (15 of 30 days of ₹60k) − ₹10k goals − ₹6k cushion = ₹2.34L safe.
        val v = Affordability.check(8_000_000, pic(30_000_000))
        assertEquals(Affordability.Level.YES, v.level)
        assertEquals(23_400_000L, v.safePaise)
    }

    @Test fun eatingIntoTheCushionIsTight() {
        val v = Affordability.check(2_600_000, pic(9_000_000))
        // safe = 90k − 20k − 30k − 10k − 6k (wait: cushion max(5k, 6k)=6k) = 24k; 26k ≤ 24k + 6k.
        assertEquals(2_400_000L, v.safePaise)
        assertEquals(Affordability.Level.TIGHT, v.level)
    }

    @Test fun tooMuchSaysNo() = assertEquals(Affordability.Level.NO, Affordability.check(8_000_000, pic(9_000_000)).level)

    @Test fun noBalancesIsUnknown() = assertEquals(Affordability.Level.UNKNOWN, Affordability.check(1_000_00, pic(null)).level)

    @Test fun overBudgetMakesItTight() {
        val v = Affordability.check(1_000_000, pic(30_000_000, budget = 3_500_000))
        assertEquals(Affordability.Level.TIGHT, v.level)
        assertEquals(-500_000L, v.budgetAfterPaise)
    }
}
