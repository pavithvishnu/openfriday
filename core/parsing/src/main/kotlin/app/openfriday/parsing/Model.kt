package app.openfriday.parsing

enum class Direction { DEBIT, CREDIT }

enum class Bank(val displayName: String) {
    HDFC("HDFC Bank"),
    ICICI("ICICI Bank"),
    CANARA("Canara Bank"),
    OTHER("Other bank"),
}

enum class InstrumentType { BANK_ACCOUNT, CREDIT_CARD, DEBIT_CARD, WALLET, UPI_APP }

enum class CaptureSource { SMS, NOTIFICATION, MANUAL, RECEIPT, IMPORT, EMAIL }

/** Fields pulled out of one bank SMS or payment notification. Raw text is never kept here. */
data class ParsedTransaction(
    val amountPaise: Long,
    val direction: Direction,
    val bank: Bank?,
    val instrument: InstrumentType,
    /** Last 4 digits of the account or card, when the message names one. */
    val last4: String?,
    /** Merchant name, payee/payer name or UPI ID, as written in the message. */
    val counterparty: String?,
    val upiId: String?,
    val refNo: String?,
    val balancePaise: Long?,
    val occurredAt: Long,
    val source: CaptureSource,
    /** Package name of the app that posted the notification, or SMS sender id. */
    val origin: String,
    /** True when the message itself says this is a self transfer. */
    val selfTransferHint: Boolean = false,
    /** True for UPI AutoPay, NACH/ACH, e-mandate and standing instruction debits. */
    val autopay: Boolean = false,
    /** Last digits of the account on the other side ("sent from A/c XX1234 to A/c XX5678"), when named. */
    val otherLast4: String? = null,
)

/** A credit card statement or bill reminder SMS. */
data class CardStatement(
    val bank: Bank?,
    val last4: String?,
    val totalDuePaise: Long,
    val minDuePaise: Long?,
    /** Due date as epoch millis at local midnight, if found. */
    val dueDate: Long?,
)

sealed interface SmsParseResult {
    data class Transaction(val tx: ParsedTransaction) : SmsParseResult
    data class Statement(val statement: CardStatement) : SmsParseResult
    /** Skipped on purpose: OTPs, promotions, failed or declined payments, requests. */
    data class Ignored(val reason: String) : SmsParseResult
    /** Looks like a transaction but could not be read. Goes to the "not parsed" inbox. */
    data object Unrecognized : SmsParseResult
}
