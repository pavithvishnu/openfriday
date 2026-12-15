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
        return name.ifEmpty { null }
    }

    /** Lowercase letters and digits only, used to match rules and group spending. */
    fun key(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }
}
