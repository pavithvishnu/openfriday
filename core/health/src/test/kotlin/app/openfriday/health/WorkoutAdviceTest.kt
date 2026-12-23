package app.openfriday.health

import app.openfriday.health.WorkoutAdvice.Level.*
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkoutAdviceTest {
    private fun level(sleep: Int?, hr: Int?, row: Int = 0) = WorkoutAdvice.decide(sleep, 450, hr, 60.0, row, 1).level
    @Test fun rested() = assertEquals(GO, level(460, 60))
    @Test fun shortNight() = assertEquals(EASY, level(360, 61))
    @Test fun badNightAndHighHeartRate() = assertEquals(REST, level(280, 69))
    @Test fun manyDaysInARow() = assertEquals(EASY, level(460, 60, 4))
    @Test fun nothingKnown() = assertEquals(UNKNOWN, WorkoutAdvice.decide(null, 450, null, null, 0, null).level)
}
