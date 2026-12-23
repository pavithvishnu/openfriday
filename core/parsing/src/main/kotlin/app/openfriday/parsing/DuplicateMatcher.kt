package app.openfriday.parsing

/** Decides whether two captures (for example an SMS and a Google Pay notification) are one payment. */
object DuplicateMatcher {
    const val CROSS_SOURCE_WINDOW_MS = 20 * 60 * 1000L
    const val SAME_SOURCE_WINDOW_MS = 60 * 1000L

    data class Capture(
        val amountPaise: Long,
        val direction: Direction,
        val occurredAt: Long,
        val source: CaptureSource,
        val refNo: String?,
        val last4: String?,
    )

    fun isSamePayment(a: Capture, b: Capture): Boolean {
        if (a.amountPaise != b.amountPaise || a.direction != b.direction) return false
        if (a.source == CaptureSource.MANUAL || b.source == CaptureSource.MANUAL) return false
        val refA = a.refNo?.takeIf { it.isNotBlank() }
        val refB = b.refNo?.takeIf { it.isNotBlank() }
        if (refA != null && refB != null) return refsMatch(refA, refB)
        val gap = kotlin.math.abs(a.occurredAt - b.occurredAt)
        if (a.source == b.source) return gap <= SAME_SOURCE_WINDOW_MS && last4Compatible(a.last4, b.last4)
        return gap <= CROSS_SOURCE_WINDOW_MS && last4Compatible(a.last4, b.last4)
    }

    /** Banks sometimes print the last 6-9 digits of a 12 digit UPI reference. */
    internal fun refsMatch(a: String, b: String): Boolean =
        a == b || (minOf(a.length, b.length) >= 6 && (a.endsWith(b) || b.endsWith(a)))

    private fun last4Compatible(a: String?, b: String?): Boolean =
        a == null || b == null || a.endsWith(b) || b.endsWith(a)
}
