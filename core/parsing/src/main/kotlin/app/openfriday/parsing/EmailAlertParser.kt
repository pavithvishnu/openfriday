package app.openfriday.parsing

/**
 * Reads bank transaction alert emails (HDFC, ICICI, Canara). Since January 2027 banks no longer SMS payments of ₹500
 * or less, but the email alerts keep coming, so these fill the gap. The useful sentence is cut out of the email and
 * read with the SMS rules; footers (fraud warnings, OTP advice, offers) are dropped first so they don't confuse them.
 */
object EmailAlertParser {
    private val opt = setOf(RegexOption.IGNORE_CASE)

    /** Gmail search for alert mails from the supported banks. */
    const val GMAIL_QUERY =
        "from:(hdfcbank.net OR hdfcbank.bank.in OR hdfcbank.com OR icicibank.com OR icicibank.bank.in OR " +
            "canarabank.com OR canarabank.in OR canarabank.bank.in)"

    fun bankOf(from: String): Bank? {
        val domain = from.substringAfterLast('@').substringBefore('>').trim().lowercase()
        return when {
            "hdfcbank" in domain -> Bank.HDFC
            "icicibank" in domain -> Bank.ICICI
            "canarabank" in domain -> Bank.CANARA
            else -> null
        }
    }

    private val txnVerb = Regex(
        "\\b(debited|credited|spent|withdrawn|paid|transferred|received|has been used|was used|reversed|refunded)\\b", opt,
    )
    private val amount = Regex("(?:₹|Rs\\.?|INR)\\s*[0-9]", opt)
    private val noise = Regex(
        "\\b(otp|password|\\bpin\\b|did not|didn't|not (?:done|authori[sz]ed|initiated) by you|report|never share|fraud|" +
            "block|call us|customer care|disclaimer|unsubscribe|offer|confidential|do not reply|kyc|helpline)\\b",
        opt,
    )

    fun parse(from: String, subject: String?, body: String, receivedAt: Long): ParsedTransaction? {
        val bank = bankOf(from) ?: return null
        val core = coreText(htmlToText(body)) ?: subject?.takeIf { txnVerb.containsMatchIn(it) && amount.containsMatchIn(it) }
            ?: return null
        val r = SmsParser.parse(bank.name, core, receivedAt) as? SmsParseResult.Transaction ?: return null
        return r.tx.copy(source = CaptureSource.EMAIL, origin = "email", bank = r.tx.bank ?: bank)
    }

    /** The sentence that reports the payment, plus up to two after it (reference number, balance). */
    fun coreText(text: String): String? {
        val chunks = text.split(Regex("\\n+|(?<=\\.)\\s+(?=[A-Z])"))
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
        val start = chunks.indexOfFirst { txnVerb.containsMatchIn(it) && amount.containsMatchIn(it) && !noise.containsMatchIn(it) }
        if (start < 0) return null
        return (listOf(chunks[start]) + chunks.drop(start + 1).take(2).filterNot { noise.containsMatchIn(it) })
            .joinToString(" ")
            .take(600)
    }

    fun htmlToText(html: String): String {
        if (!html.contains('<')) return html
        return html
            .replace(Regex("(?is)<(style|script|head)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?i)<br\\s*/?>|</(p|div|tr|li|h[1-6]|table)>"), "\n")
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("&nbsp;|&#160;", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("&#8377;|&#x20b9;", RegexOption.IGNORE_CASE), "₹")
            .replace("&amp;", "&").replace("&rsquo;", "'").replace("&#39;", "'").replace("&quot;", "\"")
            .replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
    }
}
