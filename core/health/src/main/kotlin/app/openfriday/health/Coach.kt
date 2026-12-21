package app.openfriday.health

import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Sleep tips from the watch's sleep data, and a bedtime that fits the user's usual wake-up time. */
object SleepCoach {
    data class Night(val date: LocalDate, val bedtimeMin: Int?, val wakeMin: Int?, val sleepMin: Int?, val deepMin: Int?, val remMin: Int?, val awakeMin: Int?)
    data class Advice(val suggestedBedtime: LocalTime?, val tips: List<String>, val avgSleepMin: Int?, val consistencyMin: Int?)

    /** Minutes after midnight, with times after 6 PM counted as negative so a 11:30 PM bedtime sorts before 1 AM. */
    fun clockMin(t: LocalTime): Int = (t.hour * 60 + t.minute).let { if (it >= 18 * 60) it - 24 * 60 else it }

    fun advise(nights: List<Night>, goalMin: Int): Advice {
        val n = nights.filter { (it.sleepMin ?: 0) > 120 }
        if (n.size < 3) return Advice(null, listOf("Wear your watch to bed for a few nights and tips will show up here."), null, null)
        val avg = n.mapNotNull { it.sleepMin }.average().roundToInt()
        val beds = n.mapNotNull { it.bedtimeMin }
        val wakes = n.mapNotNull { it.wakeMin }
        val spread = if (beds.size >= 3) sd(beds) else null
        val tips = mutableListOf<String>()
        if (avg < goalMin - 20) tips += "You're averaging ${formatMinutes(avg)}, ${formatMinutes(goalMin - avg)} short of your goal. Going to bed earlier is the easiest fix."
        spread?.let { if (it > 45) tips += "Your bedtime moves around by about ${it} minutes. A steady bedtime, even on weekends, helps you fall asleep faster." }
        val deepPct = n.mapNotNull { e -> e.deepMin?.let { d -> e.sleepMin?.takeIf { it > 0 }?.let { d * 100.0 / it } } }.takeIf { it.isNotEmpty() }?.average()
        deepPct?.let { if (it < 12) tips += "Deep sleep is low (${it.roundToInt()}%). Exercise earlier in the day and skip caffeine after 2 PM." }
        val remPct = n.mapNotNull { e -> e.remMin?.let { r -> e.sleepMin?.takeIf { it > 0 }?.let { r * 100.0 / it } } }.takeIf { it.isNotEmpty() }?.average()
        remPct?.let { if (it < 15) tips += "REM sleep is on the low side (${it.roundToInt()}%). Alcohol close to bedtime cuts REM." }
        val awake = n.mapNotNull { it.awakeMin }.takeIf { it.isNotEmpty() }?.average()
        awake?.let { if (it > 45) tips += "You're awake about ${it.roundToInt()} minutes a night. A cooler, darker room and no screens in bed can help." }
        val late = beds.count { it > 60 }
        if (late >= n.size / 2 && late > 0) tips += "You often sleep after 1 AM. Try winding down 30 minutes earlier each week."
        if (tips.isEmpty()) tips += "Sleep looks steady. Keep the same bedtime and you're set."
        val suggested = if (wakes.size >= 3) {
            val wake = wakes.sorted()[wakes.size / 2]
            val bed = ((wake - goalMin - 15) % (24 * 60) + 24 * 60) % (24 * 60)
            LocalTime.of(bed / 60, (bed % 60) / 5 * 5)
        } else null
        return Advice(suggested, tips, avg, spread)
    }

    private fun sd(v: List<Int>): Int { val m = v.average(); return sqrt(v.sumOf { (it - m) * (it - m) } / v.size).roundToInt() }
}

/** Workout streaks: consecutive active days counting back from today (or yesterday, if today isn't done yet). */
object Streaks {
    data class Streak(val current: Int, val best: Int, val thisWeek: Int)

    fun compute(activeDays: Set<LocalDate>, today: LocalDate): Streak {
        var d = if (today in activeDays) today else today.minusDays(1)
        var cur = 0
        while (d in activeDays) { cur++; d = d.minusDays(1) }
        var best = 0; var run = 0; var prev: LocalDate? = null
        activeDays.sorted().forEach { day -> run = if (prev != null && prev!!.plusDays(1) == day) run + 1 else 1; best = maxOf(best, run); prev = day }
        val weekStart = today.minusDays((today.dayOfWeek.value - 1).toLong())
        return Streak(cur, best, activeDays.count { it >= weekStart && it <= today })
    }
}

/** Reads common blood test values from the text of a lab report. */
object LabReport {
    enum class Test(val label: String, val unit: String, val names: List<String>, val low: Double?, val high: Double?) {
        FASTING_GLUCOSE("Fasting glucose", "mg/dL", listOf("fasting blood sugar", "fasting plasma glucose", "glucose fasting", "fbs", "glucose, fasting", "fasting glucose"), 70.0, 100.0),
        PP_GLUCOSE("Post-meal glucose", "mg/dL", listOf("post prandial", "postprandial", "ppbs", "glucose pp"), null, 140.0),
        HBA1C("HbA1c", "%", listOf("hba1c", "glycated haemoglobin", "glycated hemoglobin", "glycosylated"), null, 5.7),
        CHOLESTEROL("Total cholesterol", "mg/dL", listOf("total cholesterol", "cholesterol, total", "cholesterol total", "serum cholesterol"), null, 200.0),
        LDL("LDL", "mg/dL", listOf("ldl cholesterol", "ldl-c", "ldl"), null, 100.0),
        HDL("HDL", "mg/dL", listOf("hdl cholesterol", "hdl-c", "hdl"), 40.0, null),
        TRIGLYCERIDES("Triglycerides", "mg/dL", listOf("triglycerides", "triglyceride"), null, 150.0),
        HEMOGLOBIN("Haemoglobin", "g/dL", listOf("haemoglobin", "hemoglobin", "hb "), 13.0, 17.0),
        TSH("TSH", "µIU/mL", listOf("tsh", "thyroid stimulating"), 0.4, 4.5),
        VITAMIN_D("Vitamin D", "ng/mL", listOf("vitamin d", "25-oh", "25 hydroxy"), 30.0, null),
        B12("Vitamin B12", "pg/mL", listOf("vitamin b12", "b12", "cyanocobalamin"), 200.0, null),
        CREATININE("Creatinine", "mg/dL", listOf("creatinine"), 0.6, 1.3),
        URIC_ACID("Uric acid", "mg/dL", listOf("uric acid"), null, 7.0),
    }

    private val num = Regex("""(?<![\d.])(\d{1,4}(?:\.\d{1,2})?)(?![\d])""")

    fun parse(text: String): Map<Test, Double> {
        val out = linkedMapOf<Test, Double>()
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        lines.forEachIndexed { i, raw ->
            val l = raw.lowercase()
            for (t in Test.entries) {
                if (t in out) continue
                // HDL/LDL lines also say "cholesterol"; only take total cholesterol from a line without them.
                if (t == Test.CHOLESTEROL && (l.contains("hdl") || l.contains("ldl") || l.contains("vldl") || l.contains("ratio"))) continue
                if ((t == Test.LDL || t == Test.HDL) && (l.contains("vldl") || l.contains("ratio"))) continue
                if (t.names.none { l.contains(it) }) continue
                val after = l.substringAfter(t.names.first { l.contains(it) })
                val v = num.find(after)?.value?.toDoubleOrNull() ?: lines.getOrNull(i + 1)?.let { num.find(it)?.value?.toDoubleOrNull() }
                if (v != null && plausible(t, v)) out[t] = v
            }
        }
        return out
    }

    private fun plausible(t: Test, v: Double) = when (t) {
        Test.HBA1C -> v in 3.0..20.0
        Test.HEMOGLOBIN -> v in 3.0..25.0
        Test.TSH -> v in 0.01..100.0
        Test.CREATININE -> v in 0.1..20.0
        Test.URIC_ACID -> v in 1.0..20.0
        else -> v in 5.0..2000.0
    }

    fun flag(t: Test, v: Double): String? = when {
        t.high != null && v > t.high -> "high"
        t.low != null && v < t.low -> "low"
        else -> null
    }

    @Suppress("unused") private fun near(a: Double, b: Double) = abs(a - b) < 1e-9
}
