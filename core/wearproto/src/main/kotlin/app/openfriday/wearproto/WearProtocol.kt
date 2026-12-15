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
    const val KEY_JSON = "json"
}

@Serializable
data class WatchCategory(val id: Long, val name: String)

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
