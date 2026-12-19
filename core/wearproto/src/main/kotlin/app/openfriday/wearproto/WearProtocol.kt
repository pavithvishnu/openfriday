package app.openfriday.wearproto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Paths and payloads shared by the phone app and the Galaxy Watch app over the Wearable Data Layer. */
object WearPaths {
    /** DataItem the phone keeps up to date with a [WatchSummary]. */
    const val SUMMARY = "/openfriday/summary"
    /** Message from the watch: a [QuickExpense] to save. */
    const val ADD_EXPENSE = "/openfriday/expense/add"
    /** Message from the watch asking the phone to refresh the summary now. */
    const val REQUEST_SYNC = "/openfriday/sync"
    /** Message from the phone back to the watch: a short confirmation text. */
    const val ACK = "/openfriday/ack"
    /** Message from the watch: device id to toggle (UTF-8). */
    const val HOME_TOGGLE = "/openfriday/home/toggle"
    /** Message from the watch: scene id to run (UTF-8). */
    const val HOME_SCENE = "/openfriday/home/scene"
    /** Message from the watch: a question for the assistant (UTF-8); the phone answers on [ANSWER]. */
    const val ASK = "/openfriday/ask"
    const val ANSWER = "/openfriday/answer"
    /** Message from the watch: habit id (UTF-8) to tick or untick for today. */
    const val HABIT_TOGGLE = "/openfriday/habit/toggle"
    const val KEY_JSON = "json"
}

@Serializable
data class WatchCategory(val id: Long, val name: String)

@Serializable
data class WatchDevice(val id: String, val name: String, val on: Boolean?, val state: String)

@Serializable
data class WatchScene(val id: String, val name: String)

@Serializable
data class WatchHabit(val id: Long, val name: String, val streak: Int, val doneToday: Boolean, val dueToday: Boolean = true)

@Serializable
data class WatchSummary(
    val updatedAt: Long,
    val hideAmounts: Boolean = false,
    val spentTodayPaise: Long = 0,
    val monthSpentPaise: Long = 0,
    /** Null when no overall budget is set. */
    val monthBudgetPaise: Long? = null,
    val nextBillName: String? = null,
    val nextBillPaise: Long? = null,
    /** Epoch millis. */
    val nextBillDue: Long? = null,
    val netWorthPaise: Long? = null,
    val netWorthDayChangePaise: Long? = null,
    val steps: Long? = null,
    val stepsGoal: Long = 8000,
    val sleepMinutes: Int? = null,
    val restingHr: Int? = null,
    val categories: List<WatchCategory> = emptyList(),
    val devices: List<WatchDevice> = emptyList(),
    val scenes: List<WatchScene> = emptyList(),
    /** Short lines for the next day: events, reminders and renewals, soonest first. */
    val upNext: List<String> = emptyList(),
    val habits: List<WatchHabit> = emptyList(),
) {
    val budgetLeftPaise: Long? get() = monthBudgetPaise?.let { it - monthSpentPaise }
}

@Serializable
data class QuickExpense(val amountPaise: Long, val categoryId: Long?, val note: String? = null, val at: Long)

val WearJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Compact rupee text for small watch surfaces: ₹850, ₹12.4K, ₹3.2L, ₹1.1Cr. */
fun compactRupees(paise: Long, hide: Boolean = false): String {
    if (hide) return "₹•••"
    val r = paise / 100.0
    val a = kotlin.math.abs(r)
    val sign = if (r < 0) "-" else ""
    val body = when {
        a >= 1_00_00_000 -> "%.1fCr".format(a / 1_00_00_000)
        a >= 1_00_000 -> "%.1fL".format(a / 1_00_000)
        a >= 10_000 -> "%.1fK".format(a / 1_000)
        else -> "%,.0f".format(a)
    }
    return "$sign₹$body"
}
