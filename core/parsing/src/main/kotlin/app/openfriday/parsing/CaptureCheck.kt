package app.openfriday.parsing

/**
 * Are small payments still being noticed? Banks are ending SMS alerts for payments up to ₹500, and when that happens
 * nothing fails: the payments just stop showing up. This compares the last two weeks with the six before.
 */
object CaptureCheck {
    const val SMALL_PAISE = 50_000L
    private const val DAY = 86_400_000L

    /** A captured payment; [source] is the way it arrived: SMS, NOTIFICATION or EMAIL. */
    data class Seen(val at: Long, val amountPaise: Long, val source: String)

    enum class State { OK, QUIET, SMS_ONLY, TOO_EARLY }
    data class Result(val state: State, val recent: Int, val bySource: Map<String, Int>)

    fun check(payments: List<Seen>, now: Long, otherSourceOn: Boolean): Result {
        val small = payments.filter { it.amountPaise in 1..SMALL_PAISE && it.source != "MANUAL" && it.source != "RECEIPT" && it.source != "IMPORT" && it.at <= now }
        val recent = small.filter { it.at > now - 14 * DAY }
        val before = small.count { it.at in (now - 56 * DAY)..(now - 14 * DAY) }
        val sources = recent.groupingBy { it.source }.eachCount()
        val state = when {
            // Someone who used to make at least two small payments a week rarely stops altogether.
            recent.isEmpty() && before >= 12 -> State.QUIET
            recent.size >= 3 && sources.keys == setOf("SMS") && !otherSourceOn -> State.SMS_ONLY
            recent.isEmpty() -> State.TOO_EARLY
            else -> State.OK
        }
        return Result(state, recent.size, sources)
    }
}
