package app.openfriday.parsing

/** Turns raw payee text ("SWIGGY LIMITED", "swiggy@hdfcbank", "ACH*NETFLIX") into a display name and a stable key. */
object MerchantNormalizer {
    private val noiseWords = setOf(
        "pvt", "private", "ltd", "limited", "llp", "inc", "india", "in", "co", "the",
        "upi", "pos", "ecom", "payment", "payments", "paytm", "razorpay", "billdesk", "ach", "nach",
        "si", "mandate", "autopay", "www", "com", "online",
    )
    private val keepWhenOnly = setOf("india", "online")

    fun displayName(raw: String?, upiId: String? = null): String? {
        var text = raw?.trim().orEmpty()
        if (text.isEmpty() && upiId != null) text = upiId.substringBefore('@')
        if (text.contains('@') && !text.contains(' ')) text = text.substringBefore('@')
        if (text.contains('*')) text = text.substringAfterLast('*')
        text = text.replace(Regex("[_./-]+"), " ")
            .replace(Regex("\\b\\d{4,}\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isEmpty()) return null
        val words = text.split(' ')
        val filtered = words.filter { it.lowercase() !in noiseWords }
        val allCaps = text.none { it.isLowerCase() }
        val chosen = filtered.ifEmpty { words.filter { it.lowercase() in keepWhenOnly }.ifEmpty { words } }
        val name = chosen.joinToString(" ") { w ->
            if (!allCaps && w.length <= 3 && w.all { it.isUpperCase() || it.isDigit() } && w.any { it.isLetter() } && w.length > 1) w
            else w.lowercase().replaceFirstChar { it.titlecase() }
        }.trim()
        return tidy(name).ifEmpty { null }
    }

    /**
     * Drops message words that sometimes trail a payee in mandate SMS ("Spotify P For Retrieval" → "Spotify")
     * and a cut-off last letter. Also used on names saved before this existed.
     */
    fun tidy(name: String): String {
        var t = name.replace(Regex("(?i)\\s+(?:for|towards)\\s+(?:retrieval|mandate|recurring|subscription|payment|autopay|auto ?debit|debit|execution)\\b.*$"), "").trim()
        // Company suffixes, often cut short by the bank ("Airtel Bank Limi").
        t = t.replace(Regex("(?i)(?:\\s+(?:pvt|private|ltd|limited|limite?|limi|lim|llp|inc)\\.?)+$"), "").trim()
        if (t.contains(' ')) t = t.replace(Regex("\\s+\\p{L}$"), "").trim()
        return t.ifEmpty { name }
    }

    /** Lowercase letters and digits only, used to match rules and group spending. */
    fun key(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }
}
