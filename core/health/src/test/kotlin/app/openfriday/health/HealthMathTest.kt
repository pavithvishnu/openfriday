package app.openfriday.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class HealthMathTest {
    @Test fun sleepScoreFullNight() {
        val s = SleepScore.score(SleepNight(totalMin = 450, deepMin = 90, remMin = 100, lightMin = 260, awakeMin = 10))!!
        assertTrue("was $s", s in 90..100)
    }

    @Test fun sleepScoreShortNightWithoutStages() {
        assertEquals(50, SleepScore.score(SleepNight(totalMin = 225)))
        assertNull(SleepScore.score(SleepNight(totalMin = 0)))
    }

    @Test fun sleepScoreRestless() {
        val s = SleepScore.score(SleepNight(totalMin = 360, deepMin = 20, remMin = 30, lightMin = 310, awakeMin = 80))!!
        assertTrue("was $s", s in 40..60)
    }

    @Test fun nightAttribution() {
        assertEquals(LocalDate.of(2026, 12, 15), SleepScore.nightOf(LocalDateTime.of(2026, 12, 15, 7, 0)))
        assertEquals(LocalDate.of(2026, 12, 16), SleepScore.nightOf(LocalDateTime.of(2026, 12, 15, 23, 50)))
    }

    @Test fun readiness() {
        assertEquals("ready for a hard day", Readiness.compute(90, 56, 58.0)!!.text)
        assertEquals("take it easy today", Readiness.compute(45, 66, 58.0)!!.text)
        assertNull(Readiness.compute(null, null, null))
    }

    @Test fun streakAndWeekOverWeek() {
        val today = LocalDate.of(2026, 12, 15)
        val v = (0L until 14L).map { DayValue(today.minusDays(it), if (it < 7) 10_000.0 else 5_000.0) }
        assertEquals(100.0, Trends.weekOverWeekPct(v, today)!!, 0.01)
        assertEquals(7, Trends.streak(v, 8_000.0, today))
        val gap = Trends.daily(listOf(DayValue(today, 1.0)), today.minusDays(2), today)
        assertEquals(3, gap.size)
        assertNull(gap[0].second)
    }

    @Test fun reminderNext() {
        val now = LocalDateTime.of(2026, 12, 18, 22, 0) // Friday 10 PM
        assertEquals(LocalDateTime.of(2026, 12, 21, 21, 0), ReminderSchedule.next(31, LocalTime.of(21, 0), now)) // next Monday
        assertEquals(LocalDateTime.of(2026, 12, 19, 21, 0), ReminderSchedule.next(127, LocalTime.of(21, 0), now))
        assertEquals("Weekdays", ReminderSchedule.describe(31))
        assertNull(ReminderSchedule.next(0, LocalTime.NOON, now))
    }
}
