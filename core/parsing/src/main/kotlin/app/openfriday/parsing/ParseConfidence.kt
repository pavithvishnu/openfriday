package app.openfriday.parsing

/**
 * How sure Friday is about a parsed payment. Unclear ones go to "Payments to check" instead of straight into
 * spending, so a misread message can't quietly skew totals or balances.
 */
object ParseConfidence {
    /** Why a payment looks unclear; empty when it's fine to add. */
    fun doubts(p: ParsedTransaction): List<String> = if (p.source !in captured) emptyList() else buildList {
        val fromMessage = p.source == CaptureSource.SMS || p.source == CaptureSource.EMAIL
        if (fromMessage && p.bank == null && p.last4 == null && p.upiId == null) add("no bank or account named")
        if (p.counterparty.isNullOrBlank() && p.refNo == null && p.upiId == null && p.last4 == null) add("no payee, reference or account")
        if (p.bank == null && p.amountPaise >= 5_000_000) add("large amount from a sender that isn't a known bank")
        if (p.amountPaise <= 0) add("no amount")
        // App notifications carry offers with big numbers; a large one needs an account or card number to count.
        if (p.source == CaptureSource.NOTIFICATION && p.amountPaise >= 5_000_000 && p.last4 == null) add("large amount from an app notification with no account named")
    }

    /** Only automatic captures are checked; things the user typed or imported are trusted. */
    private val captured = setOf(CaptureSource.SMS, CaptureSource.EMAIL, CaptureSource.NOTIFICATION)

    fun isClear(p: ParsedTransaction) = doubts(p).isEmpty()
}
