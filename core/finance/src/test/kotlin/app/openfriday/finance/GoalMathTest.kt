package app.openfriday.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GoalMathTest {
    @Test fun paceAndSip() {
        val start = LocalDate.of(2026, 1, 1)
        val p = GoalMath.pace(30_000_00, 100_000_00, start, LocalDate.of(2027, 1, 1), LocalDate.of(2026, 7, 2))
        assertEquals(0.3, p.fraction, 1e-9)
        assertTrue(p.aheadPaise!! < 0) // half the time gone, 30% done
        assertEquals(5L, p.monthsLeft)
        assertTrue(p.monthlyWithReturnPaise!! < p.monthlyNoReturnPaise!!)
        assertEquals(70_000_00L / 5, p.monthlyNoReturnPaise)
    }

    @Test fun milestones() {
        assertEquals(0, GoalMath.milestone(0.2))
        assertEquals(50, GoalMath.milestone(0.74))
        assertEquals(100, GoalMath.milestone(1.0))
    }
}
