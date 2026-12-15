package app.openfriday.parsing

/** Finds rupee amounts in text and tells a transaction amount from a balance or limit. */
internal object AmountExtractor {
    private val amountRegex =
        Regex("(?:Rs\\.?|INR|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
    private val balanceContext =
        Regex("(bal|balance|avl|available|limit|lmt)[^0-9]{0,25}$", RegexOption.IGNORE_CASE)
    private val dueContext = Regex("(due|minimum|min\\.?)[^0-9]{0,25}$", RegexOption.IGNORE_CASE)

    data class Found(val paise: Long, val start: Int, val isBalance: Boolean, val isDue: Boolean)

    fun findAll(text: String): List<Found> = amountRegex.findAll(text).mapNotNull { m ->
        val paise = Money.parseToPaise(m.groupValues[1]) ?: return@mapNotNull null
        val before = text.substring(maxOf(0, m.range.first - 30), m.range.first)
        Found(paise, m.range.first, balanceContext.containsMatchIn(before), dueContext.containsMatchIn(before))
    }.toList()

    fun transactionAmount(text: String): Long? =
        findAll(text).firstOrNull { !it.isBalance && it.paise > 0 }?.paise

    fun balance(text: String): Long? = findAll(text).firstOrNull { it.isBalance }?.paise
}
