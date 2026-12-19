package app.openfriday.parsing

import java.time.LocalDate

/**
 * Finds things that expire in an SMS or email: insurance policies, PUC certificates, vehicle service, licences,
 * passports, and a low FASTag or wallet balance. Pure text rules, no network.
 */
object RenewalDetector {
    sealed interface Hint

    /** [kind] is INSURANCE, PUC, VEHICLE_SERVICE, LICENCE, PASSPORT, SUBSCRIPTION or OTHER. */
    data class Renewal(val title: String, val kind: String, val dueDate: LocalDate, val amountPaise: Long? = null) : Hint

    /** A prepaid balance that ran low, like FASTag after a toll. */
    data class LowBalance(val wallet: String, val balancePaise: Long) : Hint

    /** FASTag and toll wallets warn below this. */
    const val LOW_BALANCE_PAISE = 300_00L

    private const val MON = "(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"
    private val dateRegex = Regex(
        "\\b(\\d{1,2}[-/]\\d{1,2}[-/]\\d{2,4}|\\d{1,2}[- ]$MON[-, ]+\\d{2,4}|\\d{4}-\\d{2}-\\d{2})\\b",
        RegexOption.IGNORE_CASE,
    )

    private val expiryWords = Regex(
        "expir(?:es?|ing|y|ed)|due for renewal|renewal (?:is )?due|due on|valid (?:till|upto|up to|until)|validity (?:till|upto|up to|ends?)|" +
            "lapse|renew (?:it |your policy )?(?:by|before|on)|ends? on|will end",
        RegexOption.IGNORE_CASE,
    )
    private val insurance = Regex("\\b(?:policy|insurance|insur|premium)\\b", RegexOption.IGNORE_CASE)
    private val puc = Regex("\\bPUCC?\\b|pollution under control", RegexOption.IGNORE_CASE)
    private val service = Regex("\\b(?:service|servicing)\\b.{0,40}\\bdue\\b|\\bdue\\b.{0,30}\\bservic", RegexOption.IGNORE_CASE)
    private val licence = Regex("driving licen[cs]e|\\bDL\\b", RegexOption.IGNORE_CASE)
    private val passport = Regex("\\bpassport\\b", RegexOption.IGNORE_CASE)
    private val subscription = Regex("subscription|membership|\\bplan\\b|\\bpack\\b", RegexOption.IGNORE_CASE)
    private val noise = Regex(
        "\\bOTP\\b|one time password|\\bcredit card\\b.{0,40}\\bdue\\b|total (?:amt|amount) due|min(?:imum)? (?:amt|amount) due|" +
            "\\bEMI\\b|card ending|\\bloan\\b|offer|cashback|coupon|voucher|points? (?:will )?expir|reward",
        RegexOption.IGNORE_CASE,
    )
    private val vehicle = Regex("\\b(?:vehicle|car|bike|two[- ]wheeler|motor)\\b", RegexOption.IGNORE_CASE)
    private val health = Regex("\\b(?:health|medi(?:claim|cal))\\b", RegexOption.IGNORE_CASE)
    private val life = Regex("\\b(?:life|term)\\b", RegexOption.IGNORE_CASE)
    private val regNo = Regex("\\b([A-Z]{2}[ -]?\\d{1,2}[ -]?[A-Z]{1,3}[ -]?\\d{3,4})\\b")

    private val fastag = Regex("fastag|\\bNETC\\b|toll", RegexOption.IGNORE_CASE)
    private val balance = Regex(
        "(?:avl\\.?|available|current|wallet|tag|fastag|remaining|updated)\\s*(?:bal(?:ance)?|amount)\\.?\\s*(?:is\\s*|:\\s*|of\\s*)?(?:Rs\\.?|INR|₹)\\s*(-?[\\d,]+(?:\\.\\d{1,2})?)",
        RegexOption.IGNORE_CASE,
    )
    private val lowBalanceWords = Regex("low balance|balance is low|insufficient balance|recharge (?:your|now)", RegexOption.IGNORE_CASE)

    private val insurers = linkedMapOf(
        "hdfcergo|hdfc ergo" to "HDFC ERGO", "icicilombard|icici lombard" to "ICICI Lombard", "starhealth|star health" to "Star Health",
        "niva|nivabupa|max ?bupa" to "Niva Bupa", "careins|care health" to "Care Health", "bajaj ?allianz|bajajgen" to "Bajaj Allianz",
        "tataaig|tata aig" to "Tata AIG", "acko" to "Acko", "digit" to "Digit", "lic|licind" to "LIC", "sbigen|sbi general" to "SBI General",
        "hdfclife|hdfc life" to "HDFC Life", "iprulife|icici pru" to "ICICI Prudential", "maxlife|max life" to "Max Life",
        "relgen|reliance general" to "Reliance General", "policybazaar|pbazar" to "Policybazaar", "newindia|new india" to "New India",
    ).mapKeys { Regex("\\b(?:${it.key})", RegexOption.IGNORE_CASE) }

    fun detect(sender: String, body: String, received: LocalDate): Hint? {
        val text = body.replace(Regex("\\s+"), " ")
        lowBalance(text)?.let { return it }
        if (noise.containsMatchIn(text)) return null
        val kind = when {
            puc.containsMatchIn(text) -> "PUC"
            service.containsMatchIn(text) && vehicle.containsMatchIn(text) -> "VEHICLE_SERVICE"
            insurance.containsMatchIn(text) -> "INSURANCE"
            licence.containsMatchIn(text) && expiryWords.containsMatchIn(text) -> "LICENCE"
            passport.containsMatchIn(text) && expiryWords.containsMatchIn(text) -> "PASSPORT"
            subscription.containsMatchIn(text) && expiryWords.containsMatchIn(text) -> "SUBSCRIPTION"
            else -> return null
        }
        if (kind != "VEHICLE_SERVICE" && !expiryWords.containsMatchIn(text)) return null
        val due = dueDate(text, received) ?: return null
        val amount = Regex("(?:premium|amount|amt)\\s*(?:of|:|is)?\\s*(?:Rs\\.?|INR|₹)\\s*([\\d,]+(?:\\.\\d{1,2})?)", RegexOption.IGNORE_CASE)
            .find(text)?.let { Money.parseToPaise(it.groupValues[1]) }
        return Renewal(title(kind, sender, text), kind, due, amount)
    }

    /** The first date after an expiry word, or else the first plausible future date anywhere. */
    private fun dueDate(text: String, received: LocalDate): LocalDate? {
        val ok = { d: LocalDate -> !d.isBefore(received) && d.isBefore(received.plusYears(3)) }
        val anchor = expiryWords.find(text)?.range?.first
        val dates = dateRegex.findAll(text).mapNotNull { m -> parseDate(m.value)?.let { m.range.first to it } }.toList()
        if (anchor != null) dates.firstOrNull { it.first >= anchor && ok(it.second) }?.let { return it.second }
        return dates.map { it.second }.firstOrNull(ok)
    }

    private fun parseDate(raw: String): LocalDate? =
        if (Regex("\\d{4}-\\d{2}-\\d{2}").matches(raw)) runCatching { LocalDate.parse(raw) }.getOrNull()
        else DateParser.parse(raw.replace(Regex("(?i)sept"), "Sep"))

    private fun title(kind: String, sender: String, text: String): String {
        val insurer = insurers.entries.firstOrNull { it.key.containsMatchIn(sender) || it.key.containsMatchIn(text) }?.value
        val reg = regNo.find(text)?.groupValues?.get(1)?.replace(Regex("[ -]"), "")
        return when (kind) {
            "PUC" -> "PUC" + (reg?.let { " $it" } ?: "")
            "VEHICLE_SERVICE" -> "Vehicle service" + (reg?.let { " $it" } ?: "")
            "INSURANCE" -> {
                val type = when {
                    vehicle.containsMatchIn(text) || reg != null -> "Vehicle insurance"
                    health.containsMatchIn(text) -> "Health insurance"
                    life.containsMatchIn(text) -> "Life insurance"
                    else -> "Insurance"
                }
                listOfNotNull(insurer, type, reg).joinToString(" ")
            }
            "LICENCE" -> "Driving licence"
            "PASSPORT" -> "Passport"
            else -> "Subscription"
        }
    }

    private fun lowBalance(text: String): LowBalance? {
        if (!fastag.containsMatchIn(text)) return null
        val bal = balance.findAll(text).lastOrNull()?.let { Money.parseToPaise(it.groupValues[1]) }
        return when {
            bal != null && bal < LOW_BALANCE_PAISE -> LowBalance("FASTag", bal)
            bal == null && lowBalanceWords.containsMatchIn(text) -> LowBalance("FASTag", 0)
            else -> null
        }
    }
}
