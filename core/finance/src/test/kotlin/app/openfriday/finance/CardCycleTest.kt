package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class CardCycleTest {
    private val hdfc = CardCycle.Card("HDFC", statementDay = 10, dueDay = 30, rewardPct = 1.0)
    private val icici = CardCycle.Card("ICICI", statementDay = 25, dueDay = 12, rewardPct = 2.0)

    @Test fun planAroundStatement() {
        val p = CardCycle.plan(hdfc, LocalDate.of(2026, 12, 16))
        assertEquals(LocalDate.of(2027, 1, 10), p.nextStatement)
        assertEquals(LocalDate.of(2026, 12, 10), p.lastStatement)
        assertEquals(LocalDate.of(2026, 12, 30), p.nextDue)
        assertEquals(45L, p.interestFreeDays) // paid on 30 Jan
    }

    @Test fun dueInFollowingMonth() {
        val p = CardCycle.plan(icici, LocalDate.of(2026, 12, 16))
        assertEquals(LocalDate.of(2026, 12, 25), p.nextStatement)
        assertEquals(LocalDate.of(2027, 1, 12), CardCycle.dueAfter(p.nextStatement, 12))
        assertEquals(27L, p.interestFreeDays)
        assertEquals("HDFC", CardCycle.bestToday(listOf(icici, hdfc), LocalDate.of(2026, 12, 16)).first().card.name)
    }

    @Test fun shortMonths() {
        assertEquals(LocalDate.of(2027, 2, 28), CardCycle.statementOnOrAfter(LocalDate.of(2027, 2, 1), 31))
    }
}
