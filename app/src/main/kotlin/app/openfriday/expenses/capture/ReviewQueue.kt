package app.openfriday.expenses.capture

import app.openfriday.core.security.SecureStore
import app.openfriday.parsing.Bank
import app.openfriday.parsing.CaptureSource
import app.openfriday.parsing.Direction
import app.openfriday.parsing.InstrumentType
import app.openfriday.parsing.ParsedTransaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** One unclear payment waiting for the user: the parsed fields only (no message text), Keystore-encrypted. */
@Serializable
data class ReviewItem(
    val id: Long, val amountPaise: Long, val direction: String, val bank: String?, val instrument: String, val last4: String?,
    val counterparty: String?, val upiId: String?, val refNo: String?, val balancePaise: Long?, val occurredAt: Long,
    val source: String, val origin: String, val selfTransferHint: Boolean, val autopay: Boolean, val doubts: List<String>,
    val otherLast4: String? = null,
) {
    fun toParsed() = ParsedTransaction(
        amountPaise, Direction.valueOf(direction), bank?.let { runCatching { Bank.valueOf(it) }.getOrNull() },
        InstrumentType.valueOf(instrument), last4, counterparty, upiId, refNo, balancePaise, occurredAt,
        CaptureSource.valueOf(source), origin, selfTransferHint, autopay, otherLast4,
    )
}

/** "Payments to check": payments parsed with low confidence are held here instead of going into spending. */
@Singleton
class ReviewQueue @Inject constructor(private val store: SecureStore) {
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<ReviewItem>> = _items

    private fun load() = runCatching { store.list(KEY, ReviewItem.serializer()) }.getOrDefault(emptyList())

    fun hold(p: ParsedTransaction, doubts: List<String>) {
        _items.value = store.update(KEY, ReviewItem.serializer()) { list ->
            if (list.any { it.amountPaise == p.amountPaise && it.direction == p.direction.name && kotlin.math.abs(it.occurredAt - p.occurredAt) < 60_000 }) list
            else (listOf(
                ReviewItem(
                    System.nanoTime(), p.amountPaise, p.direction.name, p.bank?.name, p.instrument.name, p.last4, p.counterparty, p.upiId,
                    p.refNo, p.balancePaise, p.occurredAt, p.source.name, p.origin, p.selfTransferHint, p.autopay, doubts, p.otherLast4,
                ),
            ) + list).take(MAX)
        }
    }

    fun remove(id: Long): ReviewItem? {
        var removed: ReviewItem? = null
        _items.value = store.update(KEY, ReviewItem.serializer()) { list -> removed = list.firstOrNull { it.id == id }; list.filterNot { it.id == id } }
        return removed
    }

    companion object { private const val KEY = "review_queue"; private const val MAX = 200 }
}
