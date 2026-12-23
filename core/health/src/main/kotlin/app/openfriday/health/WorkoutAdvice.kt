package app.openfriday.health

/** "Should I work out today?" from sleep, resting heart rate and recent training. General guidance, not medical advice. */
object WorkoutAdvice {
    enum class Level { GO, EASY, REST, UNKNOWN }
    data class Advice(val level: Level, val reasons: List<String>)

    /** [workoutsInARow] = days up to yesterday with a workout. */
    fun decide(sleepMin: Int?, sleepGoalMin: Int, restingHr: Int?, baselineHr: Double?, workoutsInARow: Int, daysSinceWorkout: Int?): Advice {
        if (sleepMin == null && restingHr == null && daysSinceWorkout == null) return Advice(Level.UNKNOWN, emptyList())
        val why = mutableListOf<String>()
        var strain = 0
        sleepMin?.let {
            when {
                it < 300 -> { strain += 2; why += "you slept only ${formatMinutes(it)}" }
                it < minOf(390, sleepGoalMin) -> { strain += 1; why += "you slept ${formatMinutes(it)}, less than your goal" }
                else -> why += "you slept ${formatMinutes(it)}"
            }
        }
        if (restingHr != null && baselineHr != null) {
            val up = restingHr - baselineHr
            when {
                up >= 8 -> { strain += 2; why += "your resting heart rate is ${up.toInt()} above usual" }
                up >= 4 -> { strain += 1; why += "your resting heart rate is a little up" }
                else -> why += "your resting heart rate is normal"
            }
        }
        if (workoutsInARow >= 3) { strain += 1; why += "you've trained $workoutsInARow days in a row" }
        else if (daysSinceWorkout != null && daysSinceWorkout >= 3) why += "your last workout was $daysSinceWorkout days ago"
        return Advice(when { strain >= 3 -> Level.REST; strain >= 1 -> Level.EASY; else -> Level.GO }, why)
    }
}
