package app.openfriday.parsing

/** Works out which bank sent a message, from the SMS sender id (e.g. "VM-HDFCBK-S") or the body. */
object BankDetector {
    private val senderPatterns = listOf(
        Regex("HDFC", RegexOption.IGNORE_CASE) to Bank.HDFC,
        Regex("ICICI", RegexOption.IGNORE_CASE) to Bank.ICICI,
        Regex("CANBNK|CANARA|CNRB", RegexOption.IGNORE_CASE) to Bank.CANARA,
    )
    private val bodyPatterns = listOf(
        Regex("HDFC\\s*Bank", RegexOption.IGNORE_CASE) to Bank.HDFC,
        Regex("ICICI\\s*Bank", RegexOption.IGNORE_CASE) to Bank.ICICI,
        Regex("Canara\\s*Bank", RegexOption.IGNORE_CASE) to Bank.CANARA,
    )

    /** Sender ids for banks look like XX-ABCDEF; personal numbers are digits. */
    fun looksLikeBusinessSender(sender: String): Boolean =
        !sender.trim().removePrefix("+").all { it.isDigit() || it == ' ' }

    fun detect(sender: String, body: String): Bank? {
        senderPatterns.firstOrNull { it.first.containsMatchIn(sender) }?.let { return it.second }
        bodyPatterns.firstOrNull { it.first.containsMatchIn(body) }?.let { return it.second }
        return null
    }

    /** Bank package names, for bank app notifications. */
    fun fromPackage(pkg: String): Bank? = when {
        pkg.startsWith("com.snapwork.hdfc") || pkg.contains("hdfc", ignoreCase = true) -> Bank.HDFC
        pkg.contains("icici", ignoreCase = true) -> Bank.ICICI
        pkg.contains("canara", ignoreCase = true) || pkg.startsWith("com.canarabank") -> Bank.CANARA
        else -> null
    }
}
