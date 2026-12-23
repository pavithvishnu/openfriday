package app.openfriday.parsing

/**
 * Reads Indian bank transaction SMS (HDFC, ICICI, Canara first, with a generic fallback for others).
 * Only the extracted fields leave this class; the message body is not stored.
 */
object SmsParser {
    private val autopayRegex = Regex(
        "mandate|\\bN?ACH\\b|autopay|auto[- ]?debit|standing instruction|\\bSI\\b|\\bUMRN\\b|e-?NACH|recurring payment",
        RegexOption.IGNORE_CASE,
    )

    private val opt = setOf(RegexOption.IGNORE_CASE)

    private val otpRegex = Regex("\\bOTP\\b|one[- ]time password|verification code|\\bcode is\\b", opt)
    private val failedRegex = Regex("\\b(failed|declined|unsuccessful|rejected|could not be processed)\\b", opt)
    private val requestRegex = Regex("\\b(has requested|collect request|requested money|request of)\\b", opt)
    private val futureRegex = Regex("\\b(will be debited|will be deducted|will be credited|is scheduled|due for debit|upcoming|is expected|expected to|cashback processing)\\b", opt)
    /** Bank notices with an amount that aren't payments: mandate set up or cancelled, call-backs. */
    private val noticeRegex = Regex(
        "\\b(cancel+ed|revoked|paused|tried reaching|tried to reach|activated|registered|has been set up|standing instruction|mandate (?:created|set))\\b", opt,
    )
    /** Receipts from billers (Jio, Airtel, insurers) and bill reminders: the bank's own SMS is the real record. */
    private val billerRegex = Regex(
        "received payment|payment of .{0,140}?(?:has been )?received|receipt of|receipt no|is updated against|" +
            "credit card has been (?:successfully )?processed|\\byour bill\\b|\\bpay by\\b|\\bis due\\b|\\bdue by\\b|\\bdue on\\b",
        opt,
    )
    private val promoRegex = Regex("\\b(pre-?approved|offer|eligible|apply now|click here|win|cashback up to|loan of up to)\\b", opt)

    /** Words that make an unknown sender's message worth a human look: it talks about an account, card or transfer. */
    private val bankishRegex = Regex("\\b(a/?c|acct|account|card|upi|neft|imps|rtgs|debited|credited|withdrawn|avl\\.? ?bal|available balance)\\b", opt)

    /** TRAI sender ids end in -P (promotional), -S (service), -T (transactional), -G (government). */
    private fun isPromotionalSender(sender: String) = Regex("-P$", RegexOption.IGNORE_CASE).containsMatchIn(sender.trim())

    private val statementRegex = Regex("(statement|total (amount )?due|amt due|payment due|bill (is )?generated)", opt)

    private val debitWords = Regex(
        "\\b(debited|deducted|spent|paid|sent|withdrawn|withdrawal|purchase|debit(ed)? for|txn of|used at|transferred)\\b|\\bDr\\.?\\s+(?:INR|Rs)|\\btxn\\s+(?:Rs|INR)|UPI-?Mandate:\\s*For\\b|\\bthrough auto debit\\b", opt,
    )
    private val creditWords = Regex(
        "\\b(credited|received|deposited|refund(ed)?|reversed|reversal|added to|reloaded with)\\b", opt,
    )

    private val last4Patterns = listOf(
        Regex("(?:a/c|acct|account|ac)\\.?\\s*(?:no\\.?)?\\s*(?:ending\\s*(?:with)?)?\\s*[:\\-]?\\s*[xX*]*\\s*(\\d{3,4})\\b", opt),
        Regex("card\\s*(?:no\\.?)?\\s*(?:ending\\s*(?:with)?)?\\s*[:\\-]?\\s*[xX*]*\\s*(\\d{4})\\b", opt),
        Regex("\\b[xX*]{2,}(\\d{3,4})\\b"),
        Regex("\\d[xX*]{2,}(\\d{4})\\b"),
    )

    private val refPatterns = listOf(
        Regex("(?:UPI\\s*Ref(?:erence)?(?:\\s*No\\.?)?|IMPS\\s*Ref(?:\\s*no\\.?)?|Ref(?:erence)?(?:\\s*No\\.?)?|RRN|UTR(?:\\s*No\\.?)?|Txn\\s*(?:ID|No\\.?)?)\\s*[:.\\-]?\\s*(\\d{6,18})", opt),
        Regex("UPI\\s*[:/\\-]\\s*(\\d{9,18})", opt),
        Regex("(?<![\\d])(\\d{12})(?![\\d])"),
    )

    private val upiIdRegex = Regex("\\b([a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,})\\b")

    private val counterpartyPatterns: List<Regex> = listOf(
        // Canara: towards UPI/434512345678/SWIGGY.
        Regex("towards\\s+UPI/\\d+/([^.\\n]+?)(?:\\.\\s|\\.$|\\s+Total|$)", opt),
        // Info: UPI-SWIGGY-..., Info: ACH*NETFLIX, Info NEFT-ACME CORP.
        Regex("Info\\s*:?\\s*([^\\n]+?)(?:\\.\\s|\\. *Avl|\\.$|$)", opt),
        // HDFC salary: for NEFT Cr-CITI0000001-ACME LTD-NAME-REF.Avl
        Regex("for\\s+(?:NEFT|IMPS|RTGS)\\s*Cr-[A-Z]{4}0[A-Z0-9]{6}-([^-.]+)", opt),
        // HDFC auto-debit: towards BAJAJ FINANCE UMRN: ...
        Regex("towards\\s+([A-Za-z][A-Za-z0-9 &'*_-]*?)\\s*(?:\\s(?:UMRN|UMN|Ref|RRN)\\b|\\.\\s|\\.$|$)", opt),
        // HDFC deposit: for NEFT Cr-XXXX-JOHN DOE.Avl
        Regex("for\\s+(?:NEFT|IMPS|RTGS)[^.]*-([A-Za-z][A-Za-z .&']+?)\\.", opt),
        // ICICI: ; SWIGGY credited.
        Regex(";\\s*([A-Za-z0-9][A-Za-z0-9 .&'_*-]*?)\\s+credited", opt),
        // HDFC: To SWIGGY \n On 14/12/26 ; Canara: to SWIGGY, UPI Ref
        Regex("\\bTo\\s*:?\\s+([A-Za-z0-9][A-Za-z0-9 .&'@_*-]*?)\\s*(?:\\n|\\bOn\\b|\\bRef\\b|,|;|\\.\\s|\\s\\d{1,2}/\\d{1,2}/\\d{2,4}|$)", opt),
        // Card spends: At AMAZON PAY INDIA On ...
        Regex("\\bat:?\\s+([A-Za-z][A-Za-z0-9 .&'*_-]*?)\\s*(?:\\bon\\b|\\bvia\\b|\\.\\s|\\.?\\s*Avl|\\bBal|\\bRef|$)", opt),
        // ICICI card: on 14-Dec-26 on AMAZON. Avl Limit
        Regex("\\bon\\s+\\d{1,2}[-/ ][A-Za-z0-9]{2,3}[-/ ]\\d{2,4}\\s+on\\s+([A-Za-z][A-Za-z0-9 .&'*_-]*?)\\.", opt),
        // Credits: from JOHN DOE.
        Regex("\\bfrom\\s+([A-Za-z][A-Za-z0-9 .&'_-]*?)\\s*(?:\\.|\\bUPI\\b|\\(|\\bon\\b|\\bvia\\b|$)", opt),
        // ICICI: debited from ICICI Bank Acc XX123 on 15-Dec-26 MIN*RAZ Wixco. Bal
        Regex("\\bon\\s+\\d{1,2}-[A-Za-z]{3}-\\d{2,4}\\s+([A-Za-z][A-Za-z0-9 .&'*_-]*?)\\.(?:\\s|[A-Z]|$)", opt),
    )

    private val selfTransferRegex =
        Regex("\\b(self|own account|towards your (?:hdfc bank |icici bank |canara bank )?credit card|credited to your (?:credit )?card|towards (?:\\w+ ){0,3}credit card account|card payment received|payment (?:of .{1,25} )?(?:has been )?received (?:towards|on) your)", opt)

    private val cardRefundRegex = Regex("\\b(refund(ed)?|revers(ed|al)|cashback|reward|merchant|cancel+ed|waive[dr]?)\\b", opt)

    fun parse(sender: String, body: String, receivedAt: Long): SmsParseResult {
        val text = body.trim()
        if (otpRegex.containsMatchIn(text)) return SmsParseResult.Ignored("otp")
        if (requestRegex.containsMatchIn(text)) return SmsParseResult.Ignored("request")
        if (failedRegex.containsMatchIn(text)) return SmsParseResult.Ignored("failed")

        if (isPromotionalSender(sender)) return SmsParseResult.Ignored("promotional sender")
        val bank = BankDetector.detect(sender, text)
        if (bank == null && billerRegex.containsMatchIn(text) && !statementRegex.containsMatchIn(text)) return SmsParseResult.Ignored("biller receipt")
        val amounts = AmountExtractor.findAll(text)
        if (amounts.isEmpty()) return SmsParseResult.Ignored("no amount")

        if (statementRegex.containsMatchIn(text) && Regex("card", opt).containsMatchIn(text) &&
            !Regex("\\b(debited|spent|credited)\\b", opt).containsMatchIn(text)
        ) {
            parseStatement(text, bank)?.let { return SmsParseResult.Statement(it) }
        }
        if (futureRegex.containsMatchIn(text)) return SmsParseResult.Ignored("future debit")

        val debitAt = debitWords.find(text)?.range?.first
        val creditAt = creditWords.find(text)?.range?.first
        val direction = when {
            debitAt == null && creditAt == null -> null
            creditAt == null -> Direction.DEBIT
            debitAt == null -> Direction.CREDIT
            debitAt < creditAt -> Direction.DEBIT
            else -> Direction.CREDIT
        }
        val amount = AmountExtractor.transactionAmount(text)
        if (direction == null || amount == null) {
            if (promoRegex.containsMatchIn(text)) return SmsParseResult.Ignored("promotion")
            if (noticeRegex.containsMatchIn(text)) return SmsParseResult.Ignored("notice")
            // Only banking messages we couldn't read go to "Not parsed"; shop, telecom and delivery texts are ignored.
            return if (bank != null || (BankDetector.looksLikeBusinessSender(sender) && bankishRegex.containsMatchIn(text))) {
                SmsParseResult.Unrecognized
            } else {
                SmsParseResult.Ignored("not a bank message")
            }
        }
        if (bank == null && promoRegex.containsMatchIn(text)) return SmsParseResult.Ignored("promotion")

        val instrument = instrumentOf(text)
        val counterparty = counterpartyOf(text)
        // Money put on a credit card is the bill being paid, unless it came back from a shop.
        val cardBillPaid = direction == Direction.CREDIT && instrument == InstrumentType.CREDIT_CARD && bank != null &&
            (counterparty == null || SelfTransfers.isCardBill(counterparty)) && !cardRefundRegex.containsMatchIn(text)
        val upiId = upiIdRegex.findAll(text).map { it.groupValues[1] }
            .firstOrNull { !it.contains("hdfcbank.com", true) }
        return SmsParseResult.Transaction(
            ParsedTransaction(
                amountPaise = amount,
                direction = direction,
                bank = bank,
                instrument = instrument,
                last4 = last4Of(text),
                counterparty = counterparty,
                upiId = upiId,
                refNo = refOf(text),
                balancePaise = AmountExtractor.balance(text)?.takeIf { instrument == InstrumentType.BANK_ACCOUNT },
                occurredAt = receivedAt,
                source = CaptureSource.SMS,
                origin = sender,
                selfTransferHint = cardBillPaid || selfTransferRegex.containsMatchIn(text),
                autopay = autopayRegex.containsMatchIn(text),
                otherLast4 = otherLast4Of(text),
            ),
        )
    }

    private fun instrumentOf(text: String): InstrumentType {
        val lower = text.lowercase()
        return when {
            "wallet" in lower || "prepaid card" in lower || "food" in lower && "card" in lower -> InstrumentType.WALLET
            "debit card" in lower || "block dc" in lower -> InstrumentType.DEBIT_CARD
            "block cc" in lower -> InstrumentType.CREDIT_CARD
            Regex("\\bcard\\b").containsMatchIn(lower) && Regex("\\b(withdrawn|atm)\\b").containsMatchIn(lower) -> InstrumentType.DEBIT_CARD
            "credit card" in lower -> InstrumentType.CREDIT_CARD
            Regex("\\bcard\\b").containsMatchIn(lower) -> InstrumentType.CREDIT_CARD
            else -> InstrumentType.BANK_ACCOUNT
        }
    }

    internal fun last4Of(text: String): String? {
        for (p in last4Patterns) {
            val m = p.find(text) ?: continue
            return m.groupValues[1]
        }
        return null
    }

    private val accountRegex = Regex("\\b(?:a/c|acct|account)\\.?\\s*(?:no\\.?\\s*)?(?:ending\\s*(?:with\\s*)?)?[:\\-]?\\s*[xX*]*(\\d{3,4})\\b", opt)

    /** The second account a message names, if it names two different ones. */
    internal fun otherLast4Of(text: String): String? {
        val first = last4Of(text) ?: return null
        return accountRegex.findAll(text).map { it.groupValues[1] }.firstOrNull { !it.endsWith(first) && !first.endsWith(it) }
    }

    internal fun refOf(text: String): String? {
        for (p in refPatterns) {
            val m = p.find(text) ?: continue
            return m.groupValues[1]
        }
        return null
    }

    private val badCounterparty = Regex(
        "^(your|you|a/c|ac|acct|account|the|bank|beneficiary|self|vpa|card|xx|rs|inr|convert|call|emi)\\b", opt,
    )

    private val ownBankRegex = Regex("(HDFC|ICICI|Canara)\\s*Bank\\s*(A/c|Acct|XX|\\*|Card)|\\bXX\\d{3,4}\\b", opt)

    internal fun counterpartyOf(text: String): String? {
        for (p in counterpartyPatterns) {
            for (m in p.findAll(text)) {
                var value = m.groupValues[1].trim().trimEnd('.', ',', ';', '-')
                if (p.pattern.startsWith("Info")) value = cleanInfo(value)
                if (value.length < 2 || value.all { it.isDigit() || it == ' ' }) continue
                if (badCounterparty.containsMatchIn(value)) continue
                if (ownBankRegex.containsMatchIn(value)) continue
                if (Regex("^(on|at|from|to|towards|for|is|was)\\s", opt).containsMatchIn(value)) continue
                if (value.contains('*') && !value.contains('@')) value = value.substringAfterLast('*').trim().ifEmpty { continue }
                return value
            }
        }
        return null
    }

    /** "UPI-SWIGGY-swiggy@hdfcbank-HDFC0000001-434512345678-PAYMENT" -> "SWIGGY"; "ACH*NETFLIX" -> "NETFLIX". */
    private fun cleanInfo(info: String): String {
        if (info.contains('*')) return info.substringAfterLast('*').trim()
        val parts = info.split('-', '/').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size <= 1) return info
        val skip = Regex("^(ACH\\s*D?|NACH|UPI|NEFT|IMPS|RTGS|Cr|Dr|POS|ECOM|ATM|X+\\d*|[A-Z]{4}0[A-Z0-9]{6}|\\d+|PAYMENT|.+@.+)$", opt)
        return parts.firstOrNull { !skip.matches(it) } ?: info
    }

    private val totalDueRegex =
        Regex("(?:total\\s*(?:amount\\s*)?due|amt\\s*due|total\\s*amt\\s*due|statement\\s*amount)\\s*(?:of|is|:|-)?\\s*(?:Rs\\.?|INR|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", opt)
    private val minDueRegex =
        Regex("(?:min(?:imum)?\\.?\\s*(?:amount\\s*)?due|min\\s*amt\\s*due)\\s*(?:of|is|:|-)?\\s*(?:Rs\\.?|INR|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", opt)
    private val dueDateRegex =
        Regex("(?:due\\s*(?:date|by|on)?)\\s*(?:is|:|-)?\\s*(\\d{1,2}[-/ ](?:\\d{1,2}|[A-Za-z]{3,9})[-/ ,]*\\d{2,4})", opt)

    private fun parseStatement(text: String, bank: Bank?): CardStatement? {
        val total = totalDueRegex.find(text)?.groupValues?.get(1)?.let(Money::parseToPaise)
            ?: AmountExtractor.findAll(text).firstOrNull { !it.isBalance }?.paise
            ?: return null
        val min = minDueRegex.find(text)?.groupValues?.get(1)?.let(Money::parseToPaise)
        val due = dueDateRegex.find(text)?.groupValues?.get(1)?.let(DateParser::parseToEpochMillis)
        return CardStatement(bank, last4Of(text), total, min, due)
    }
}
