package app.openfriday.finance

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GoalBehindTest {
    private val start = LocalDate.of(2026, 1, 1)
    private val end = LocalDate.of(2026, 12, 31)
    private fun behind(have: Long, today: LocalDate, date: LocalDate? = end) =
        GoalMath.fallingBehind(GoalMath.pace(have, 12_00_000_00, start, date, today), 12_00_000_00, start, today)

    @Test fun wellBehind() = assertTrue(behind(2_00_000_00, LocalDate.of(2026, 7, 1)))
    @Test fun onTrackOrSlightlyBehind() { assertFalse(behind(6_00_000_00, LocalDate.of(2026, 7, 1))); assertFalse(behind(5_80_000_00, LocalDate.of(2026, 7, 1))) }
    @Test fun newOrUndatedGoalsAreLeftAlone() { assertFalse(behind(0, LocalDate.of(2026, 1, 10))); assertFalse(behind(0, LocalDate.of(2026, 7, 1), null)) }
}
