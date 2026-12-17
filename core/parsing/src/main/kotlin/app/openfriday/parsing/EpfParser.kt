package app.openfriday.parsing

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Reads EPF balances from EPFO's SMS and from the member passbook PDF. Each PF account is keyed by the last four
 * digits of its member ID, which both the SMS (masked) and the passbook show.
 */
object EpfParser {

    sealed interface Sms { val key: String }

    /** A monthly credit SMS: the passbook balance after this month's contribution. */
    data class Balance(override val key: String, val balancePaise: Long, val contributionPaise: Long?, val dueMonth: YearMonth?) : Sms

    /** The yearly interest SMS: [interestPaise] credited for the year ending [asOf], leaving [closingPaise]. */
    data class Interest(override val key: String, val interestPaise: Long, val closingPaise: Long, val asOf: LocalDate) : Sms

    data class Passbook(
        val key: String,
        val memberId: String,
        val establishment: String?,
        val balancePaise: Long,
        val asOf: LocalDate,
        /** Employee + employer contributions since the last closing balance. */
        val contributionsPaise: Long,
    )

    fun isEpfoSender(sender: String) = sender.uppercase().contains("EPFO")

    private val balanceRe = Regex("passbook balance against\\s+(\\S+?)\\s+is\\s+Rs\\.?\\s*([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val contribRe = Regex("Contribution of\\s+Rs\\.?\\s*([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val dueMonthRe = Regex("due month\\s+([A-Za-z]{3})[-\\s]?(\\d{2,4})", RegexOption.IGNORE_CASE)
    private val interestRe = Regex("PF interest of\\s+(?:Rs\\.?\\s*)?([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val memberInBracketsRe = Regex("\\(([A-Z0-9*]{6,})\\)")
    private val closingRe = Regex("CB on\\s+(\\d{1,2})[-\\s]?([A-Za-z]{3})[-\\s]?(\\d{4})\\s+is\\s+(?:Rs\\.?\\s*)?([\\d,]+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)

    /** Returns null for anything that isn't an EPF balance (OTPs, Aadhaar face authentication, KYC notices…). */
    fun parseSms(sender: String, body: String): Sms? {
        if (!isEpfoSender(sender)) return null
        balanceRe.find(body)?.let { m ->
            val key = last4(m.groupValues[1]) ?: return null
            val bal = Money.parseToPaise(m.groupValues[2]) ?: return null
            val contrib = contribRe.find(body)?.let { Money.parseToPaise(it.groupValues[1]) }
            val due = dueMonthRe.find(body)?.let { month(it.groupValues[1], it.groupValues[2]) }
            return Balance(key, bal, contrib, due)
        }
        val interest = interestRe.find(body) ?: return null
        val cb = closingRe.find(body) ?: return null
        val key = memberInBracketsRe.find(body)?.let { last4(it.groupValues[1]) } ?: return null
        val date = runCatching {
            LocalDate.of(cb.groupValues[3].toInt(), monthNum(cb.groupValues[2]) ?: return null, cb.groupValues[1].toInt())
        }.getOrNull() ?: return null
        return Interest(
            key = key,
            interestPaise = Money.parseToPaise(interest.groupValues[1]) ?: return null,
            closingPaise = Money.parseToPaise(cb.groupValues[4]) ?: return null,
            asOf = date,
        )
    }

    // ---- Passbook PDF ----

    private val memberIdRe = Regex("\\b([A-Z]{5}\\d{10,17})\\b")
    private val establishmentRe = Regex("Establishment\\s*(?:ID)?\\s*/\\s*Name\\s*:?\\s*[A-Z]{5}\\d+\\s*/\\s*([^\\n]+)", RegexOption.IGNORE_CASE)
    private val amount = "[\\d,]+(?:\\.\\d+)?"
    private val closingLineRe = Regex(
        "(?:Closing Balance as on|OB Int\\.? Updated upto)\\s*(\\d{2})/(\\d{2})/(\\d{4})\\s+($amount)\\s+($amount)\\s+($amount)",
        RegexOption.IGNORE_CASE,
    )
    private val contribRowRe = Regex(
        "Cont\\.?\\s*For\\s*Due-?\\s*Month\\s*(\\d{2})(\\d{4})\\s+($amount)\\s+($amount)\\s+($amount)\\s+($amount)\\s+($amount)",
        RegexOption.IGNORE_CASE,
    )

    /** True when the text looks like an EPFO member passbook. */
    fun looksLikePassbook(text: String): Boolean {
        val t = text.lowercase()
        return ("due-month" in t || "due month" in t || "closing balance as on" in t) &&
            ("provident fund" in t || "epf" in t || "member id" in t || "uan" in t)
    }

    /**
     * Balance = employee + employer share of the last closing (or opening) balance, plus the employee + employer share of
     * every monthly contribution after it. The pension (EPS) column isn't the member's balance, so it is left out.
     */
    fun parsePassbook(text: String): Passbook? {
        val flat = text.replace(Regex("\\s+"), " ")
        // The establishment ID has the same shape but is shorter; the member ID adds the account number.
        val memberId = memberIdRe.findAll(flat).map { it.groupValues[1] }.maxByOrNull { it.length } ?: return null
        val key = last4(memberId) ?: return null
        val closings = closingLineRe.findAll(flat).toList()
        val last = closings.lastOrNull()
        var base = 0L
        var asOf: LocalDate? = null
        var from = 0
        if (last != null) {
            val g = last.groupValues
            base = (Money.parseToPaise(g[4]) ?: 0) + (Money.parseToPaise(g[5]) ?: 0)
            asOf = runCatching { LocalDate.of(g[3].toInt(), g[2].toInt(), g[1].toInt()) }.getOrNull()
            from = last.range.last
        }
        var contrib = 0L
        for (m in contribRowRe.findAll(flat, from)) {
            val g = m.groupValues
            // wages EPF, wages EPS, employee share, employer share, pension
            contrib += (Money.parseToPaise(g[5]) ?: 0) + (Money.parseToPaise(g[6]) ?: 0)
            val due = runCatching { YearMonth.of(g[2].toInt(), g[1].toInt()).atEndOfMonth() }.getOrNull()
            if (due != null && (asOf == null || due.isAfter(asOf))) asOf = due
        }
        if (last == null && contrib == 0L) return null
        val est = establishmentRe.find(text)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }?.take(60)
        return Passbook(key, memberId, est, base + contrib, asOf ?: return null, contrib)
    }

    private fun last4(id: String): String? = Regex("\\d").findAll(id).map { it.value }.toList().takeLast(4)
        .takeIf { it.size == 4 }?.joinToString("")

    private fun monthNum(mon: String): Int? = runCatching {
        java.time.Month.from(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH).parse(mon.lowercase().replaceFirstChar { it.uppercase() })).value
    }.getOrNull()

    private fun month(mon: String, yr: String): YearMonth? {
        val m = monthNum(mon) ?: return null
        val y = yr.toIntOrNull()?.let { if (it < 100) 2000 + it else it } ?: return null
        return runCatching { YearMonth.of(y, m) }.getOrNull()
    }
}
