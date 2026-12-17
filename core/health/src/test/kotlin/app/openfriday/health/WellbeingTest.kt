package app.openfriday.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class WellbeingTest {
    private val mon = LocalDate.of(2026, 12, 14) // Monday

    @Test fun dailyStreakSurvivesUnfinishedToday() {
        val done = setOf(mon, mon.plusDays(1), mon.plusDays(2))
        assertEquals(3, Habits.streak(done, emptySet(), mon.plusDays(3)))
        assertEquals(4, Habits.streak(done + mon.plusDays(3), emptySet(), mon.plusDays(3)))
        assertEquals(0, Habits.streak(done, emptySet(), mon.plusDays(5)))
    }

    @Test fun weekdayHabitSkipsOffDays() {
        // Mon, Wed, Fri habit done on Fri 12th and Mon 15th... use dates around mon
        val done = setOf(mon.minusDays(3), mon) // Fri, Mon
        assertEquals(2, Habits.streak(done, setOf(1, 3, 5), mon.plusDays(1)))
        assertEquals(2, Habits.best(done, setOf(1, 3, 5)))
    }

    @Test fun cyclePrediction() {
        val p = CycleMath.predict(listOf(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 29), LocalDate.of(2026, 10, 28), LocalDate.of(2026, 11, 26)), LocalDate.of(2026, 12, 17))!!
        assertEquals(29, p.averageLength) // (28 + 29 + 29) / 3 rounds to 29
        assertEquals(LocalDate.of(2026, 12, 25), p.next)
        assertNull(CycleMath.predict(emptyList(), LocalDate.now()))
    }

    @Test fun moodNeedsEnoughDays() {
        val days = (0 until 8).map { MoodInsights.Day(mon.plusDays(it.toLong()), mood = if (it % 2 == 0) 4.0 else 2.0, energy = null, sleepMin = if (it % 2 == 0) 480 else 300, steps = null) }
        val l = MoodInsights.lines(days, 420, 8000)
        assertEquals(1, l.size)
        assertEquals("Your mood averages 4.0 when you sleep 7h 0m or more, against 2.0 when you sleep less.", l[0])
    }
}
