package app.openfriday.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class CoachTest {
    @Test fun sleepAdvice() {
        val d = LocalDate.of(2026, 12, 1)
        val nights = (0 until 7).map { i ->
            SleepCoach.Night(d.plusDays(i.toLong()), bedtimeMin = if (i % 2 == 0) -30 else 75, wakeMin = 7 * 60, sleepMin = 380, deepMin = 30, remMin = 80, awakeMin = 20)
        }
        val a = SleepCoach.advise(nights, 450)
        assertEquals(LocalTime.of(23, 15), a.suggestedBedtime)
        assertTrue(a.tips.any { it.startsWith("You're averaging 6h 20m") })
        assertTrue(a.tips.any { it.startsWith("Your bedtime moves around") })
        assertTrue(a.tips.any { it.startsWith("Deep sleep is low") })
        assertEquals(-30, SleepCoach.clockMin(LocalTime.of(23, 30)))
    }

    @Test fun streaks() {
        val t = LocalDate.of(2026, 12, 17) // Thursday
        val days = setOf(t.minusDays(1), t.minusDays(2), t.minusDays(3), t.minusDays(10), t.minusDays(11), t.minusDays(12), t.minusDays(13))
        val s = Streaks.compute(days, t)
        assertEquals(3, s.current); assertEquals(4, s.best); assertEquals(3, s.thisWeek)
    }

    @Test fun labValues() {
        val text = """
            LIPID PROFILE
            Total Cholesterol      212   mg/dL   <200
            HDL Cholesterol        38    mg/dL   >40
            LDL Cholesterol        141   mg/dL
            VLDL Cholesterol       33
            Triglycerides          165   mg/dL
            Glucose Fasting (FBS)  104 mg/dL 70-100
            HbA1c                  5.9 %
            TSH                    2.31 µIU/mL
        """.trimIndent()
        val v = LabReport.parse(text)
        assertEquals(212.0, v[LabReport.Test.CHOLESTEROL]!!, 0.0)
        assertEquals(38.0, v[LabReport.Test.HDL]!!, 0.0)
        assertEquals(141.0, v[LabReport.Test.LDL]!!, 0.0)
        assertEquals(165.0, v[LabReport.Test.TRIGLYCERIDES]!!, 0.0)
        assertEquals(104.0, v[LabReport.Test.FASTING_GLUCOSE]!!, 0.0)
        assertEquals(5.9, v[LabReport.Test.HBA1C]!!, 0.0)
        assertEquals(2.31, v[LabReport.Test.TSH]!!, 0.0)
        assertEquals("high", LabReport.flag(LabReport.Test.CHOLESTEROL, 212.0))
    }
}
