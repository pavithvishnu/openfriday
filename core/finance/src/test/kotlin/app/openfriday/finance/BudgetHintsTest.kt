package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BudgetHintsTest {
    @Test fun roundsTheAverageUp() {
        assertEquals(120_000L, BudgetHints.suggest(listOf(100_000, 110_000, 125_000))) // ₹1,116.67 -> ₹1,200
        assertEquals(1_250_000L, BudgetHints.suggest(listOf(1_200_000, 1_210_000, 1_230_000)))
        assertEquals(500_000L, BudgetHints.suggest(listOf(500_000, 500_000, 500_000)))
    }

    @Test fun aQuietMonthLowersIt() = assertEquals(200_000L, BudgetHints.suggest(listOf(300_000, 0, 300_000)))

    @Test fun needsTwoMonths() {
        assertNull(BudgetHints.suggest(listOf(0, 0, 900_000)))
        assertNull(BudgetHints.suggest(emptyList()))
    }
}
