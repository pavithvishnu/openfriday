package app.openfriday.parsing

/** Reads payment notifications from UPI apps, wallets and bank apps. */
object NotificationParser {
    const val GPAY = "com.google.android.apps.nbu.paisa.user"
    const val AMAZON = "in.amazon.mShop.android.shopping"
    const val PHONEPE = "com.phonepe.app"
    const val SAMSUNG_WALLET = "com.samsung.android.spay"

    val upiApps: Map<String, String> = mapOf(
        GPAY to "Google Pay",
        AMAZON to "Amazon Pay",
        PHONEPE to "PhonePe",
        SAMSUNG_WALLET to "Samsung Wallet",
    )

    /** Package names of bank apps whose notifications are read like SMS. */
    val bankApps: Map<String, Bank> = mapOf(
        "com.snapwork.hdfc" to Bank.HDFC,
        "com.hdfcbank.android.now" to Bank.HDFC,
        "com.csam.icici.bank.imobile" to Bank.ICICI,
        "com.canarabank.mobility" to Bank.CANARA,
    )

    fun isSupported(pkg: String): Boolean = pkg in upiApps || pkg in bankApps

    private val opt = setOf(RegexOption.IGNORE_CASE)
    private val ignore = Regex(
        "\\b(request(ed)?|reminder|offer|cashback|reward|scratch|won|failed|declined|pending|processing|" +
            "initiated|otp|due|pay now|will be|expir|cancel+ed|order|shipped|delivered|deal|sale)\\b",
        opt,
    )
    private val promo = Regex(
        "\\b(offer|pre-?approved|eligible|apply|avail|up ?to|win|chance|exclusive|limited|loan of|get a loan|personal loan|" +
            "cashback|reward|celebrate|festive|year end|new year|sale|deal|invest now|insurance|upgrade|explore|discover)\\b",
        opt,
    )
    private val amountRegex = Regex("(?:₹|Rs\\.?|INR)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", opt)
    private val sentYou = Regex("^(.+?)\\s+(?:sent|paid)\\s+you\\b", opt)
    private val creditWords = Regex("\\b(received|credited|sent you|paid you|refund(ed)?|added to)\\b", opt)
    private val debitWords = Regex("\\b(paid|sent|spent|debited|payment of|payment to|paying)\\b", opt)
    private val toRegex = Regex(
        "\\b(?:to|at)\\s+(.+?)(?:\\s+(?:is|was|has|successful(?:ly)?|via|using|on|from|for|of)\\b|[.!,|\\n]|$)", opt,
    )
    private val fromRegex = Regex("\\bfrom\\s+(.+?)(?:\\s+(?:via|on|in|to|is|was|has)\\b|[.!,|\\n]|$)", opt)

    fun parse(pkg: String, title: String?, text: String?, postedAt: Long): ParsedTransaction? {
        val joined = listOfNotNull(title?.trim(), text?.trim()).filter { it.isNotEmpty() }.joinToString(". ")
        if (joined.isEmpty()) return null

        bankApps[pkg]?.let { bank ->
            // Bank apps also post offers ("pre-approved loan up to ₹19,80,000"): those are never payments.
            if (promo.containsMatchIn(joined)) return null
            val result = SmsParser.parse(bank.name, joined, postedAt)
            return (result as? SmsParseResult.Transaction)?.tx?.copy(
                source = CaptureSource.NOTIFICATION,
                origin = pkg,
                bank = bank,
            )
        }
        if (pkg !in upiApps) return null
        if (ignore.containsMatchIn(joined)) return null

        val amount = amountRegex.find(joined)?.groupValues?.get(1)?.let(Money::parseToPaise) ?: return null
        if (amount <= 0) return null

        val sentYouMatch = sentYou.find(joined)
        val direction = when {
            sentYouMatch != null -> Direction.CREDIT
            creditWords.containsMatchIn(joined) && !debitWords.containsMatchIn(joined.replace(creditWords, "")) ->
                Direction.CREDIT
            debitWords.containsMatchIn(joined) -> Direction.DEBIT
            creditWords.containsMatchIn(joined) -> Direction.CREDIT
            else -> return null
        }

        val counterparty = when {
            sentYouMatch != null -> sentYouMatch.groupValues[1]
            direction == Direction.CREDIT -> fromRegex.find(joined)?.groupValues?.get(1)
            else -> toRegex.findAll(joined).map { it.groupValues[1] }.firstOrNull { !it.startsWith("₹") }
        }?.let(::cleanName)

        val upiId = Regex("\\b([a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,})\\b").find(joined)?.groupValues?.get(1)
        val ref = Regex("(?:UPI\\s*(?:Ref|transaction ID|ID)[^0-9]{0,8})(\\d{9,18})", opt).find(joined)?.groupValues?.get(1)

        return ParsedTransaction(
            amountPaise = amount,
            direction = direction,
            bank = null,
            instrument = InstrumentType.UPI_APP,
            last4 = Regex("[xX*•]{2,}\\s?(\\d{4})").find(joined)?.groupValues?.get(1),
            counterparty = counterparty,
            upiId = upiId,
            refNo = ref,
            balancePaise = null,
            occurredAt = postedAt,
            source = CaptureSource.NOTIFICATION,
            origin = pkg,
        )
    }

    private fun cleanName(raw: String): String? {
        val name = raw.replace(amountRegex, "").trim().trimEnd('.', '!', ',').trim()
        return name.takeIf { it.length >= 2 && !it.all(Char::isDigit) }
    }
}
